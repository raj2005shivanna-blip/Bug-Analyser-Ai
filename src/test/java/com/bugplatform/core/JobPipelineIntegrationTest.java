package com.bugplatform.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
public class JobPipelineIntegrationTest {

    @Autowired
    private ZipWorkspaceService workspaceService;

    @Autowired
    private StackDetectorService stackDetectorService;

    @Autowired
    private MultiStackAnalyzerService multiStackAnalyzerService;

    @Autowired
    private ChangeReportService changeReportService;

    @Test
    @DisplayName("Full 5-part pipeline: multi-stack ZIP, skips vendor/binaries, preserves paths, diffs programmatically, exports ZIP/JSON/PDF")
    void testFullMultiStackJobPipeline() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            // Java Spring Boot + Hibernate
            addEntry(zos, "acme-app-main/backend/pom.xml",
                    "<project><dependencies>"
                    + "<dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-data-jpa</artifactId></dependency>"
                    + "</dependencies></project>");
            addEntry(zos, "acme-app-main/backend/src/main/java/HashUtil.java",
                    "import java.security.MessageDigest;\n"
                    + "public class HashUtil {\n"
                    + "    public MessageDigest md() throws Exception {\n"
                    + "        return MessageDigest.getInstance(\"MD5\");\n"
                    + "    }\n"
                    + "}\n");

            // React + Express
            addEntry(zos, "acme-app-main/frontend/package.json",
                    "{\"dependencies\":{\"react\":\"^18.3.0\",\"express\":\"^4.19.0\"}}");
            addEntry(zos, "acme-app-main/frontend/src/api/client.js",
                    "const https = require('https');\n"
                    + "var agent = new https.Agent({ rejectUnauthorized: false });\n"
                    + "function call() { try { return 1; } catch (e) {} }\n");

            // Python FastAPI
            addEntry(zos, "acme-app-main/ml/requirements.txt", "fastapi==0.111.0\npyyaml==6.0.1\n");
            addEntry(zos, "acme-app-main/ml/routes/config.py",
                    "import yaml\n"
                    + "def load_cfg(raw):\n"
                    + "    return yaml.load(raw)\n");

            // Clean file (NO_ISSUES) — includes PyTorch model.eval() which MUST NOT be falsely flagged!
            addEntry(zos, "acme-app-main/ml/routes/health.py",
                    "def health(model):\n"
                    + "    model.eval()\n"
                    + "    return {'status': 'ok'}\n");

            // Standalone eval(), bare except: pass, and mutable default MUST be fixed!
            addEntry(zos, "acme-app-main/ml/routes/unsafe.py",
                    "def compute(expr, items=[]):\n"
                    + "    try:\n"
                    + "        return eval(expr)\n"
                    + "    except:\n"
                    + "        pass\n");

            // Skipped vendor dirs & binary files
            addEntry(zos, "acme-app-main/frontend/node_modules/pkg/index.js", "eval('bad')");
            addEntry(zos, "acme-app-main/.git/HEAD", "ref: refs/heads/main");
            addEntry(zos, "acme-app-main/backend/target/App.class", "binary");
            addEntry(zos, "acme-app-main/backend/build/out.jar", "binary");
            addEntry(zos, "acme-app-main/frontend/dist/bundle.js", "minified");
            addEntry(zos, "acme-app-main/ml/venv/lib/site.py", "ignored");
            addEntry(zos, "acme-app-main/ml/__pycache__/config.pyc", "binary");
            addEntry(zos, "acme-app-main/.idea/workspace.xml", "<xml/>");
            addEntry(zos, "acme-app-main/.vscode/settings.json", "{}");
            addEntry(zos, "acme-app-main/assets/logo.png", "png");
            addEntry(zos, "acme-app-main/assets/photo.jpg", "jpg");
            addEntry(zos, "acme-app-main/docs/spec.pdf", "pdf");
            addEntry(zos, "acme-app-main/backups/old.zip", "zip");
        }

        MockMultipartFile file = new MockMultipartFile("file", "acme-app-main.zip", "application/zip", baos.toByteArray());
        ZipWorkspaceService.JobWorkspace ws = workspaceService.createWorkspace(file);

        try {
            // Verify workspace paths inside /tmp/bug-analyser/{jobId}/
            assertTrue(ws.getOriginalDir().toString().startsWith("/tmp/bug-analyser/" + ws.getJobId() + "/original"));
            assertTrue(ws.getFixedDir().toString().startsWith("/tmp/bug-analyser/" + ws.getJobId() + "/fixed"));

            // Verify wrapper unwrapped and exact relative paths preserved
            assertTrue(ws.getRelativeFilePaths().contains("backend/src/main/java/HashUtil.java"));
            assertTrue(ws.getRelativeFilePaths().contains("frontend/src/api/client.js"));
            assertTrue(ws.getRelativeFilePaths().contains("ml/routes/config.py"));
            assertFalse(ws.getRelativeFilePaths().stream().anyMatch(p -> p.contains("node_modules") || p.endsWith(".png") || p.endsWith(".jar")));
            assertTrue(ws.getSkippedEntries().size() >= 10);

            // Step 2: Multi-stack detection
            StackDetectorService.StackDetectionResult stack = stackDetectorService.detectStack(ws.getOriginalDir());
            assertTrue(stack.getCombinedStackLabel().contains("Java"));
            assertTrue(stack.getCombinedStackLabel().contains("Spring Boot"));
            assertTrue(stack.getCombinedStackLabel().contains("Hibernate"));
            assertTrue(stack.getCombinedStackLabel().contains("React"));
            assertTrue(stack.getCombinedStackLabel().contains("Express"));
            assertTrue(stack.getCombinedStackLabel().contains("FastAPI"));
            assertTrue(stack.getTotalFilesScanned() >= 4);

            // Step 3: Multi-stack analysis & fix
            Map<String, MultiStackAnalyzerService.FileAnalysisRecord> records =
                    multiStackAnalyzerService.analyzeAndFixWorkspace(ws, stack);
            assertTrue(records.get("backend/src/main/java/HashUtil.java").isFixedWritten());
            assertTrue(records.get("frontend/src/api/client.js").isFixedWritten());
            assertTrue(records.get("ml/routes/config.py").isFixedWritten());
            assertFalse(records.get("ml/routes/health.py").isFixedWritten());

            // Verify /original/ is UNTOUCHED and /fixed/ has updated content
            String origJava = Files.readString(ws.getOriginalDir().resolve("backend/src/main/java/HashUtil.java"));
            String fixedJava = Files.readString(ws.getFixedDir().resolve("backend/src/main/java/HashUtil.java"));
            assertTrue(origJava.contains("\"MD5\""));
            assertTrue(fixedJava.contains("\"SHA-256\""));

            String origPy = Files.readString(ws.getOriginalDir().resolve("ml/routes/config.py"));
            String fixedPy = Files.readString(ws.getFixedDir().resolve("ml/routes/config.py"));
            assertTrue(origPy.contains("yaml.load("));
            assertTrue(fixedPy.contains("yaml.safe_load("));

            // Step 4: Programmatic diff report (java-diff-utils)
            ChangeReportService.JobChangeReport report =
                    changeReportService.buildAndSaveReport(ws, stack, records);
            assertEquals(4, report.getTotalFilesFixed());
            assertTrue(report.getTotalIssuesFound() >= 6);
            assertEquals(report.getTotalIssuesFound(), report.getTotalIssuesResolved());
            assertTrue(report.getHoursSaved() > 0.0, "hoursSaved must be dynamically computed and > 0");
            assertTrue(report.getFixHoursSaved() > 0.0);
            assertTrue(report.getScanHoursSaved() > 0.0);
            assertTrue(report.getChangesByFolder().containsKey("backend/src/main/java/"));
            assertTrue(report.getChangesByFolder().containsKey("frontend/src/api/"));
            assertTrue(report.getChangesByFolder().containsKey("ml/routes/"));

            ChangeReportService.FileChangeEntry unsafePy = report.getChangesByFolder().get("ml/routes/").stream()
                    .filter(e -> e.getFileName().equals("unsafe.py")).findFirst().orElseThrow();
            assertEquals("FIXED", unsafePy.getStatus());
            assertTrue(unsafePy.getUnifiedDiff().contains("ast.literal_eval("));
            assertTrue(unsafePy.getUnifiedDiff().contains("items=None"));
            assertTrue(unsafePy.getIssues().stream().allMatch(MultiStackAnalyzerService.IssueItem::isResolved));

            ChangeReportService.FileChangeEntry pyEntry = report.getChangesByFolder().get("ml/routes/").stream()
                    .filter(e -> e.getFileName().equals("config.py")).findFirst().orElseThrow();
            assertEquals("FIXED", pyEntry.getStatus());
            assertTrue(pyEntry.getLinesChanged().contains(3));
            assertTrue(pyEntry.getUnifiedDiff().contains("-    return yaml.load(raw)"));
            assertTrue(pyEntry.getUnifiedDiff().contains("+    return yaml.safe_load(raw)"));

            ChangeReportService.FileChangeEntry cleanEntry = report.getChangesByFolder().get("ml/routes/").stream()
                    .filter(e -> e.getFileName().equals("health.py")).findFirst().orElseThrow();
            assertEquals("NO_ISSUES", cleanEntry.getStatus(), "PyTorch model.eval() must NOT be flagged!");
            assertTrue(cleanEntry.getUnifiedDiff().isEmpty());

            // Verify downloadable fixed ZIP
            byte[] fixedZip = workspaceService.zipFixedWorkspace(ws.getJobId());
            String downloadedPy = null;
            try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(fixedZip))) {
                ZipEntry e;
                while ((e = zis.getNextEntry()) != null) {
                    if (e.getName().equals("ml/routes/config.py")) {
                        downloadedPy = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                    }
                }
            }
            assertNotNull(downloadedPy);
            assertTrue(downloadedPy.contains("yaml.safe_load(raw)"));

            // Verify JSON & PDF downloads
            byte[] jsonBytes = changeReportService.getReportJsonBytes(ws.getJobId());
            assertTrue(new String(jsonBytes, StandardCharsets.UTF_8).contains(ws.getJobId()));

            byte[] pdfBytes = changeReportService.generatePdfReport(ws.getJobId());
            assertTrue(pdfBytes.length > 200);
            assertTrue(new String(pdfBytes, 0, 5, StandardCharsets.US_ASCII).startsWith("%PDF-"));
        } finally {
            workspaceService.deleteRecursivelyQuietly(ws.getJobRoot());
        }
    }

    @Test
    @DisplayName("Detects Go, Rust, C#, PHP Laravel, Flutter/Dart, C/C++, Vue, Angular, Next.js")
    void testBroadMultiStackDetection() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            addEntry(zos, "go-svc/go.mod", "module example.com/svc\ngo 1.22\n");
            addEntry(zos, "go-svc/main.go", "package main\nfunc main() {}\n");
            addEntry(zos, "rs-svc/Cargo.toml", "[package]\nname='rs'\n");
            addEntry(zos, "rs-svc/src/main.rs", "fn main() {}\n");
            addEntry(zos, "net-svc/App.csproj", "<Project Sdk=\"Microsoft.NET.Sdk.Web\"></Project>");
            addEntry(zos, "net-svc/Program.cs", "class Program {}\n");
            addEntry(zos, "php-app/composer.json", "{\"require\":{\"laravel/framework\":\"^11.0\"}}");
            addEntry(zos, "php-app/index.php", "<?php echo 'hi';");
            addEntry(zos, "mobile/pubspec.yaml", "dependencies:\n  flutter:\n    sdk: flutter\n");
            addEntry(zos, "mobile/main.dart", "void main() {}\n");
            addEntry(zos, "native/CMakeLists.txt", "project(demo)");
            addEntry(zos, "native/main.cpp", "int main() { return 0; }");
            addEntry(zos, "web/package.json", "{\"dependencies\":{\"next\":\"14.2.0\",\"vue\":\"3.4.0\",\"@angular/core\":\"18.0.0\"}}");
        }
        MockMultipartFile file = new MockMultipartFile("file", "polyglot.zip", "application/zip", baos.toByteArray());
        ZipWorkspaceService.JobWorkspace ws = workspaceService.createWorkspace(file);
        try {
            StackDetectorService.StackDetectionResult stack = stackDetectorService.detectStack(ws.getOriginalDir());
            String label = stack.getCombinedStackLabel();
            List<String> expected = List.of("Go", "Rust", "C# / .NET", "Laravel", "Flutter / Dart", "C / C++", "Next.js", "Vue", "Angular");
            for (String token : expected) {
                assertTrue(label.contains(token), "Expected '" + token + "' in detected stack label: " + label);
            }
        } finally {
            workspaceService.deleteRecursivelyQuietly(ws.getJobRoot());
        }
    }

    @Test
    @DisplayName("ZipWorkspaceService strictly blocks Zip-Slip traversal")
    void testStrictZipSlipProtection() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            addEntry(zos, "../../pwned.txt", "malicious");
        }
        MockMultipartFile malicious = new MockMultipartFile("file", "evil.zip", "application/zip", baos.toByteArray());
        assertThrows(SecurityException.class, () -> workspaceService.createWorkspace(malicious));
    }

    private void addEntry(ZipOutputStream zos, String name, String content) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
