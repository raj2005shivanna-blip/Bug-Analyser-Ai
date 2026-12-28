package com.bugplatform.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Part 2: Automatic Multi-Stack Detection Service.
 * Scans an extracted project (including single-wrapper subfolders) for manifest files
 * and source file extensions, returning structured multi-stack intelligence:
 * detectedStacks, primaryLanguage, fileCountByLanguage, totalFilesScanned.
 */
@Service
public class StackDetectorService {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final TechStackDetectorService deepDetector;

    public StackDetectorService(TechStackDetectorService deepDetector) {
        this.deepDetector = deepDetector;
    }

    private static final Map<String, String> EXT_TO_LANG = new LinkedHashMap<>();
    static {
        EXT_TO_LANG.put(".java", "Java");
        EXT_TO_LANG.put(".kt", "Kotlin");
        EXT_TO_LANG.put(".js", "JavaScript");
        EXT_TO_LANG.put(".mjs", "JavaScript");
        EXT_TO_LANG.put(".cjs", "JavaScript");
        EXT_TO_LANG.put(".jsx", "JavaScript");
        EXT_TO_LANG.put(".ts", "TypeScript");
        EXT_TO_LANG.put(".tsx", "TypeScript");
        EXT_TO_LANG.put(".py", "Python");
        EXT_TO_LANG.put(".go", "Go");
        EXT_TO_LANG.put(".rs", "Rust");
        EXT_TO_LANG.put(".cs", "C#");
        EXT_TO_LANG.put(".php", "PHP");
        EXT_TO_LANG.put(".dart", "Dart");
        EXT_TO_LANG.put(".c", "C");
        EXT_TO_LANG.put(".h", "C/C++");
        EXT_TO_LANG.put(".cpp", "C++");
        EXT_TO_LANG.put(".cc", "C++");
        EXT_TO_LANG.put(".hpp", "C++");
        EXT_TO_LANG.put(".rb", "Ruby");
        EXT_TO_LANG.put(".swift", "Swift");
        EXT_TO_LANG.put(".html", "HTML");
        EXT_TO_LANG.put(".htm", "HTML");
        EXT_TO_LANG.put(".css", "CSS");
        EXT_TO_LANG.put(".scss", "SCSS");
        EXT_TO_LANG.put(".sql", "SQL");
        EXT_TO_LANG.put(".vue", "Vue");
        EXT_TO_LANG.put(".svelte", "Svelte");
    }

    public static class StackDetectionResult {
        private final List<String> detectedStacks;
        private final String combinedStackLabel;
        private final String primaryLanguage;
        private final Map<String, Integer> fileCountByLanguage;
        private final int totalFilesScanned;
        private final List<String> detectedManifests;
        private final String architecturePattern;
        private final String databasesAndInfra;

        public StackDetectionResult(List<String> detectedStacks, String combinedStackLabel,
                                    String primaryLanguage, Map<String, Integer> fileCountByLanguage,
                                    int totalFilesScanned, List<String> detectedManifests,
                                    String architecturePattern, String databasesAndInfra) {
            this.detectedStacks = detectedStacks;
            this.combinedStackLabel = combinedStackLabel;
            this.primaryLanguage = primaryLanguage;
            this.fileCountByLanguage = fileCountByLanguage;
            this.totalFilesScanned = totalFilesScanned;
            this.detectedManifests = detectedManifests;
            this.architecturePattern = architecturePattern;
            this.databasesAndInfra = databasesAndInfra;
        }

        public List<String> getDetectedStacks() { return detectedStacks; }
        public String getCombinedStackLabel() { return combinedStackLabel; }
        public String getPrimaryLanguage() { return primaryLanguage; }
        public Map<String, Integer> getFileCountByLanguage() { return fileCountByLanguage; }
        public int getTotalFilesScanned() { return totalFilesScanned; }
        public List<String> getDetectedManifests() { return detectedManifests; }
        public String getArchitecturePattern() { return architecturePattern; }
        public String getDatabasesAndInfra() { return databasesAndInfra; }
    }

    public StackDetectionResult detectStack(Path rootDir) throws IOException {
        if (rootDir == null || !Files.exists(rootDir)) {
            return new StackDetectionResult(List.of("Unknown"), "Unknown", "Unknown",
                    Collections.emptyMap(), 0, Collections.emptyList(), "Unknown", "None Detected");
        }

        // Handle single wrapper folder if caller passes a raw directory
        Path scanRoot = rootDir;
        try (var stream = Files.list(rootDir)) {
            List<Path> children = stream.toList();
            if (children.size() == 1 && Files.isDirectory(children.get(0))) {
                scanRoot = children.get(0);
            }
        }

        Map<String, Integer> fileCountByLang = new LinkedHashMap<>();
        List<String> manifests = new ArrayList<>();
        Set<String> javaFrameworks = new LinkedHashSet<>();
        Set<String> jsFrameworks = new LinkedHashSet<>();
        Set<String> pyFrameworks = new LinkedHashSet<>();
        Set<String> phpFrameworks = new LinkedHashSet<>();
        Set<String> dartFrameworks = new LinkedHashSet<>();
        Set<String> dotnetFrameworks = new LinkedHashSet<>();
        boolean hasJavaManifest = false, hasJsManifest = false, hasPyManifest = false;
        boolean hasGo = false, hasRust = false, hasCsharp = false, hasPhp = false;
        boolean hasDart = false, hasCCpp = false;
        int totalFilesScanned = 0;

        Path finalScanRoot = scanRoot;
        List<Path> allFiles = new ArrayList<>();
        Files.walkFileTree(finalScanRoot, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                String name = dir.getFileName() != null ? dir.getFileName().toString().toLowerCase(Locale.ROOT) : "";
                if (!dir.equals(finalScanRoot) && ZipWorkspaceService.SKIPPED_DIRS.contains(name)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                allFiles.add(file);
                return FileVisitResult.CONTINUE;
            }
        });

        for (Path file : allFiles) {
            String rel = finalScanRoot.relativize(file).toString().replace('\\', '/');
            String name = file.getFileName().toString();
            String lower = name.toLowerCase(Locale.ROOT);

            // Language counting
            String ext = getExtension(lower);
            String lang = EXT_TO_LANG.get(ext);
            if (lang != null) {
                fileCountByLang.merge(lang, 1, Integer::sum);
                totalFilesScanned++;
            }

            // Manifest detection (including nested subfolders for multi-stack monorepos)
            if (lower.equals("pom.xml") || lower.equals("build.gradle") || lower.equals("build.gradle.kts")) {
                hasJavaManifest = true;
                manifests.add(rel);
                String content = safeRead(file);
                if (content.contains("spring-boot") || content.contains("org.springframework.boot")) {
                    javaFrameworks.add("Spring Boot");
                }
                if (content.contains("hibernate") || content.contains("spring-boot-starter-data-jpa")) {
                    javaFrameworks.add("Hibernate");
                }
            } else if (lower.equals("package.json")) {
                hasJsManifest = true;
                manifests.add(rel);
                parseJsManifest(safeRead(file), jsFrameworks);
            } else if (lower.equals("requirements.txt") || lower.equals("pyproject.toml") || lower.equals("pipfile")) {
                hasPyManifest = true;
                manifests.add(rel);
                String content = safeRead(file).toLowerCase(Locale.ROOT);
                if (content.contains("django")) pyFrameworks.add("Django");
                if (content.contains("flask")) pyFrameworks.add("Flask");
                if (content.contains("fastapi")) pyFrameworks.add("FastAPI");
            } else if (lower.equals("manage.py")) {
                hasPyManifest = true;
                manifests.add(rel);
                pyFrameworks.add("Django");
            } else if (lower.equals("go.mod")) {
                hasGo = true;
                manifests.add(rel);
            } else if (lower.equals("cargo.toml")) {
                hasRust = true;
                manifests.add(rel);
            } else if (lower.endsWith(".csproj") || lower.endsWith(".sln")) {
                hasCsharp = true;
                manifests.add(rel);
                String content = safeRead(file).toLowerCase(Locale.ROOT);
                if (content.contains("microsoft.net.sdk.web")) dotnetFrameworks.add("ASP.NET Core");
                if (content.contains("entityframeworkcore")) dotnetFrameworks.add("Entity Framework Core");
            } else if (lower.equals("composer.json")) {
                hasPhp = true;
                manifests.add(rel);
                String content = safeRead(file).toLowerCase(Locale.ROOT);
                if (content.contains("laravel/framework")) phpFrameworks.add("Laravel");
                if (content.contains("symfony/")) phpFrameworks.add("Symfony");
            } else if (lower.equals("pubspec.yaml")) {
                hasDart = true;
                manifests.add(rel);
                String content = safeRead(file).toLowerCase(Locale.ROOT);
                if (content.contains("flutter:")) dartFrameworks.add("Flutter");
            } else if (lower.equals("cmakelists.txt") || lower.equals("makefile")) {
                hasCCpp = true;
                manifests.add(rel);
            }
        }

        // Source-level fallback check for frameworks if no manifest was included in ZIP
        for (Path file : allFiles) {
            String lower = file.getFileName().toString().toLowerCase(Locale.ROOT);
            if (lower.endsWith(".java")) {
                String c = safeRead(file);
                if (c.contains("@SpringBootApplication") || c.contains("org.springframework.boot")) javaFrameworks.add("Spring Boot");
                if (c.contains("jakarta.persistence") || c.contains("org.hibernate")) javaFrameworks.add("Hibernate");
            } else if (lower.endsWith(".py")) {
                String c = safeRead(file);
                if (c.contains("from django") || c.contains("import django")) pyFrameworks.add("Django");
                if (c.contains("from flask") || c.contains("import flask")) pyFrameworks.add("Flask");
                if (c.contains("from fastapi") || c.contains("import fastapi")) pyFrameworks.add("FastAPI");
            } else if (lower.endsWith(".jsx") || lower.endsWith(".tsx")) {
                jsFrameworks.add("React");
            } else if (lower.endsWith(".vue")) {
                jsFrameworks.add("Vue");
            }
        }

        // Build clean human-readable multi-stack badges
        List<String> detectedStacks = new ArrayList<>();
        if (hasJavaManifest || fileCountByLang.containsKey("Java")) {
            detectedStacks.add(formatStack("Java", javaFrameworks));
        }
        if (hasJsManifest || fileCountByLang.containsKey("JavaScript") || fileCountByLang.containsKey("TypeScript") || fileCountByLang.containsKey("Vue")) {
            boolean hasTs = fileCountByLang.containsKey("TypeScript");
            boolean hasJs = fileCountByLang.containsKey("JavaScript");
            String base = hasTs && hasJs ? "JavaScript/TypeScript" : (hasTs ? "TypeScript" : "JavaScript");
            detectedStacks.add(formatStack(base, jsFrameworks));
        }
        if (hasPyManifest || fileCountByLang.containsKey("Python")) {
            detectedStacks.add(formatStack("Python", pyFrameworks));
        }
        if (hasGo || fileCountByLang.containsKey("Go")) {
            detectedStacks.add("Go");
        }
        if (hasRust || fileCountByLang.containsKey("Rust")) {
            detectedStacks.add("Rust");
        }
        if (hasCsharp || fileCountByLang.containsKey("C#")) {
            detectedStacks.add(formatStack("C# / .NET", dotnetFrameworks));
        }
        if (hasPhp || fileCountByLang.containsKey("PHP")) {
            detectedStacks.add(formatStack("PHP", phpFrameworks));
        }
        if (hasDart || fileCountByLang.containsKey("Dart")) {
            detectedStacks.add(dartFrameworks.contains("Flutter") ? "Flutter / Dart" : "Dart");
        }
        if (hasCCpp || fileCountByLang.containsKey("C") || fileCountByLang.containsKey("C++") || fileCountByLang.containsKey("C/C++")) {
            detectedStacks.add("C / C++");
        }
        if (detectedStacks.isEmpty() && fileCountByLang.containsKey("HTML")) {
            detectedStacks.add("HTML / CSS");
        }
        if (detectedStacks.isEmpty()) {
            detectedStacks.add("General Source Project");
        }

        // Sort fileCountByLanguage descending
        Map<String, Integer> sortedCounts = fileCountByLang.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));

        String primaryLanguage = sortedCounts.isEmpty() ? "Unknown" : sortedCounts.keySet().iterator().next();
        String combinedLabel = String.join(" + ", detectedStacks);

        // Reuse deep detector for architecture + DB/infra insights
        TechStackDetectorService.TechStackReport deep = deepDetector.analyzeRepository(finalScanRoot.toFile());

        return new StackDetectionResult(
                detectedStacks,
                combinedLabel,
                primaryLanguage,
                sortedCounts,
                totalFilesScanned,
                manifests,
                deep.getArchitecturePattern(),
                deep.getDatabasesAndInfra()
        );
    }

    public String detectLanguageForFile(String relativePath) {
        String lower = relativePath.toLowerCase(Locale.ROOT);
        String ext = getExtension(lower);
        return EXT_TO_LANG.getOrDefault(ext, "Other");
    }

    private void parseJsManifest(String content, Set<String> jsFrameworks) {
        if (content.isBlank()) return;
        try {
            JsonNode root = objectMapper.readTree(content);
            Set<String> deps = new HashSet<>();
            addKeys(root.get("dependencies"), deps);
            addKeys(root.get("devDependencies"), deps);
            addKeys(root.get("peerDependencies"), deps);

            if (deps.contains("next")) jsFrameworks.add("Next.js");
            if (deps.contains("react")) jsFrameworks.add("React");
            if (deps.contains("express")) jsFrameworks.add("Express");
            if (deps.contains("vue") || deps.contains("nuxt")) jsFrameworks.add("Vue");
            if (deps.contains("@angular/core")) jsFrameworks.add("Angular");
            if (deps.contains("@nestjs/core")) jsFrameworks.add("NestJS");
            if (deps.contains("svelte") || deps.contains("@sveltejs/kit")) jsFrameworks.add("Svelte");
        } catch (Exception ignored) {
            String lower = content.toLowerCase(Locale.ROOT);
            if (lower.contains("\"next\"")) jsFrameworks.add("Next.js");
            if (lower.contains("\"react\"")) jsFrameworks.add("React");
            if (lower.contains("\"express\"")) jsFrameworks.add("Express");
            if (lower.contains("\"vue\"")) jsFrameworks.add("Vue");
            if (lower.contains("\"@angular/core\"")) jsFrameworks.add("Angular");
        }
    }

    private void addKeys(JsonNode obj, Set<String> out) {
        if (obj == null || !obj.isObject()) return;
        obj.fieldNames().forEachRemaining(k -> out.add(k.toLowerCase(Locale.ROOT)));
    }

    private String formatStack(String base, Set<String> frameworks) {
        return frameworks.isEmpty() ? base : base + " (" + String.join(", ", frameworks) + ")";
    }

    private String getExtension(String lowerName) {
        int dot = lowerName.lastIndexOf('.');
        return dot >= 0 ? lowerName.substring(dot) : "";
    }

    private String safeRead(Path file) {
        try {
            if (Files.size(file) > 300_000) return "";
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
