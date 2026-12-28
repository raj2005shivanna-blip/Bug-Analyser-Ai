package com.bugplatform.core;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Part 1: Safe ZIP Upload & Isolated Workspace Extraction Service.
 * Extracts uploads into /tmp/bug-analyser/{jobId}/original/ and clones a working copy
 * into /tmp/bug-analyser/{jobId}/fixed/ with strict Zip-Slip protection, skipping
 * non-source directories and binary files while preserving exact relative paths.
 */
@Service
public class ZipWorkspaceService {

    public static final Path BASE_WORKSPACE_ROOT = Paths.get("/tmp/bug-analyser");

    public static final Set<String> SKIPPED_DIRS = Set.of(
            "node_modules", ".git", ".hg", ".svn", "target", "build", "dist", "out",
            ".next", ".nuxt", "venv", ".venv", "__pycache__", ".idea", ".vscode",
            "__macosx", ".gradle", "vendor", "bin", "obj", ".dart_tool"
    );

    public static final Set<String> SKIPPED_EXTENSIONS = Set.of(
            ".jar", ".class", ".png", ".jpg", ".jpeg", ".gif", ".webp", ".ico", ".bmp",
            ".pdf", ".zip", ".tar", ".gz", ".rar", ".7z", ".war", ".ear", ".exe", ".dll",
            ".so", ".dylib", ".pyc", ".pyo", ".o", ".a", ".mp3", ".mp4", ".wav", ".mov",
            ".woff", ".woff2", ".ttf", ".eot", ".db", ".sqlite", ".sqlite3", ".wasm", ".map"
    );

    public static class JobWorkspace {
        private final String jobId;
        private final String originalZipName;
        private final Path jobRoot;
        private final Path originalDir;
        private final Path fixedDir;
        private final List<String> relativeFilePaths;
        private final List<String> skippedEntries;

        public JobWorkspace(String jobId, String originalZipName, Path jobRoot, Path originalDir, Path fixedDir,
                            List<String> relativeFilePaths, List<String> skippedEntries) {
            this.jobId = jobId;
            this.originalZipName = originalZipName;
            this.jobRoot = jobRoot;
            this.originalDir = originalDir;
            this.fixedDir = fixedDir;
            this.relativeFilePaths = relativeFilePaths;
            this.skippedEntries = skippedEntries;
        }

        public String getJobId() { return jobId; }
        public String getOriginalZipName() { return originalZipName; }
        public Path getJobRoot() { return jobRoot; }
        public Path getOriginalDir() { return originalDir; }
        public Path getFixedDir() { return fixedDir; }
        public List<String> getRelativeFilePaths() { return relativeFilePaths; }
        public List<String> getSkippedEntries() { return skippedEntries; }
    }

    /**
     * Safely extracts a MultipartFile ZIP into /tmp/bug-analyser/{jobId}/original/
     * and creates an identical copy at /tmp/bug-analyser/{jobId}/fixed/.
     */
    public JobWorkspace createWorkspace(MultipartFile zipFile) throws IOException {
        if (zipFile == null || zipFile.isEmpty()) {
            throw new IllegalArgumentException("Uploaded ZIP file is empty.");
        }
        String fileName = zipFile.getOriginalFilename() != null ? zipFile.getOriginalFilename() : "project.zip";
        if (!fileName.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new IllegalArgumentException("Please upload a valid .zip file.");
        }
        try (InputStream is = zipFile.getInputStream()) {
            return createWorkspaceFromStream(is, fileName);
        }
    }

    /**
     * Safely extracts a ZIP InputStream into /tmp/bug-analyser/{jobId}/original/ and /fixed/.
     */
    public JobWorkspace createWorkspaceFromStream(InputStream zipInputStream, String originalZipName) throws IOException {
        return createWorkspaceForJob(UUID.randomUUID().toString(), zipInputStream, originalZipName);
    }

    /**
     * Safely extracts a ZIP InputStream using a caller-supplied pre-queued jobId.
     */
    public JobWorkspace createWorkspaceForJob(String jobId, InputStream zipInputStream, String originalZipName) throws IOException {
        validateJobId(jobId);
        Path jobRoot = BASE_WORKSPACE_ROOT.resolve(jobId).toAbsolutePath().normalize();
        Path stagingDir = jobRoot.resolve("_staging").normalize();
        Path originalDir = jobRoot.resolve("original").normalize();
        Path fixedDir = jobRoot.resolve("fixed").normalize();

        Files.createDirectories(stagingDir);
        Files.createDirectories(originalDir);
        Files.createDirectories(fixedDir);

        List<String> skippedEntries = new ArrayList<>();

        // 1. Strict Zip-Slip protected extraction into stagingDir
        try (ZipInputStream zis = new ZipInputStream(zipInputStream)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String rawName = entry.getName().replace('\\', '/');
                if (rawName.isBlank()) {
                    zis.closeEntry();
                    continue;
                }

                // STRICT Zip-Slip guard BEFORE creating any directory or writing any byte
                Path resolved = stagingDir.resolve(rawName).normalize();
                if (!resolved.startsWith(stagingDir)) {
                    throw new SecurityException("Blocked Zip-Slip path traversal entry: " + entry.getName());
                }

                if (shouldSkipEntry(rawName, entry.isDirectory())) {
                    if (!entry.isDirectory()) {
                        skippedEntries.add(rawName);
                    }
                    zis.closeEntry();
                    continue;
                }

                if (entry.isDirectory()) {
                    Files.createDirectories(resolved);
                } else {
                    Path parent = resolved.getParent();
                    if (parent != null) {
                        Files.createDirectories(parent);
                    }
                    try (OutputStream os = Files.newOutputStream(resolved)) {
                        byte[] buf = new byte[8192];
                        int len;
                        while ((len = zis.read(buf)) > 0) {
                            os.write(buf, 0, len);
                        }
                    }
                }
                zis.closeEntry();
            }
        } catch (IOException | SecurityException e) {
            deleteRecursivelyQuietly(jobRoot);
            throw e;
        }

        // 2. Unwrap single top-level wrapper folder (common in GitHub "Download ZIP" archives)
        Path sourceRoot = unwrapSingleWrapperDir(stagingDir);

        // 3. Move/copy clean source tree to original/ and fixed/, preserving exact relative paths
        List<String> relativePaths = copyTreeAndCollectRelativePaths(sourceRoot, originalDir);
        copyTreeAndCollectRelativePaths(originalDir, fixedDir);
        deleteRecursivelyQuietly(stagingDir);

        return new JobWorkspace(jobId, originalZipName, jobRoot, originalDir, fixedDir, relativePaths, skippedEntries);
    }

    /**
     * Resolves an existing job's fixed directory safely (validating jobId format against path traversal).
     */
    public Path getFixedDir(String jobId) {
        validateJobId(jobId);
        return BASE_WORKSPACE_ROOT.resolve(jobId).resolve("fixed").toAbsolutePath().normalize();
    }

    public Path getJobRoot(String jobId) {
        validateJobId(jobId);
        return BASE_WORKSPACE_ROOT.resolve(jobId).toAbsolutePath().normalize();
    }

    public void validateJobId(String jobId) {
        if (jobId == null || !jobId.matches("^[a-fA-F0-9\\-]{8,64}$")) {
            throw new IllegalArgumentException("Invalid jobId format.");
        }
    }

    /**
     * Zips the entire /tmp/bug-analyser/{jobId}/fixed/ directory into a downloadable byte[].
     */
    public byte[] zipFixedWorkspace(String jobId) throws IOException {
        Path fixedDir = getFixedDir(jobId);
        if (!Files.exists(fixedDir) || !Files.isDirectory(fixedDir)) {
            throw new FileNotFoundException("Fixed workspace not found for jobId: " + jobId);
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            Files.walkFileTree(fixedDir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    String entryName = fixedDir.relativize(file).toString().replace('\\', '/');
                    zos.putNextEntry(new ZipEntry(entryName));
                    Files.copy(file, zos);
                    zos.closeEntry();
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        return baos.toByteArray();
    }

    private boolean shouldSkipEntry(String normalizedPath, boolean isDirectory) {
        String lower = normalizedPath.toLowerCase(Locale.ROOT);
        String[] segments = lower.split("/");
        for (int i = 0; i < segments.length; i++) {
            String seg = segments[i];
            if (seg.isEmpty()) continue;
            if (SKIPPED_DIRS.contains(seg)) {
                return true;
            }
            if (seg.equals(".ds_store")) {
                return true;
            }
        }
        if (!isDirectory) {
            String fileName = segments[segments.length - 1];
            int dot = fileName.lastIndexOf('.');
            if (dot >= 0) {
                String ext = fileName.substring(dot);
                if (SKIPPED_EXTENSIONS.contains(ext)) {
                    return true;
                }
            }
        }
        return false;
    }

    private Path unwrapSingleWrapperDir(Path stagingDir) throws IOException {
        List<Path> entries;
        try (var stream = Files.list(stagingDir)) {
            entries = stream.toList();
        }
        if (entries.size() == 1 && Files.isDirectory(entries.get(0))) {
            return entries.get(0);
        }
        return stagingDir;
    }

    private List<String> copyTreeAndCollectRelativePaths(Path source, Path target) throws IOException {
        List<String> relPaths = new ArrayList<>();
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Path rel = source.relativize(dir);
                Files.createDirectories(target.resolve(rel));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path rel = source.relativize(file);
                Path dest = target.resolve(rel);
                if (dest.getParent() != null) Files.createDirectories(dest.getParent());
                Files.copy(file, dest, StandardCopyOption.REPLACE_EXISTING);
                relPaths.add(rel.toString().replace('\\', '/'));
                return FileVisitResult.CONTINUE;
            }
        });
        Collections.sort(relPaths);
        return relPaths;
    }

    public void deleteRecursivelyQuietly(Path path) {
        if (path == null || !Files.exists(path)) return;
        try {
            Files.walkFileTree(path, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    Files.deleteIfExists(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {}
    }
}
