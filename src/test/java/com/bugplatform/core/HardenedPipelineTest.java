package com.bugplatform.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
public class HardenedPipelineTest {

    @Autowired
    private FixValidationService validationService;

    @Autowired
    private JobStatusService jobStatusService;

    @Autowired
    private ZipWorkspaceService workspaceService;

    @Autowired
    private StackDetectorService stackDetectorService;

    @Autowired
    private ChangeReportService changeReportService;

    @Test
    @DisplayName("Pass 2 Validation Gate verifies Java, JSON, YAML, Python, JS/TS, and rejects truncation")
    void testFixValidationGate() {
        assertTrue(validationService.validate(".java", "class A {}", "public class A { int x = 1; }").valid());
        assertFalse(validationService.validate(".java", "class A {}", "public class A { int x = ;").valid());

        assertTrue(validationService.validate(".json", "{}", "{\"ok\":true}").valid());
        assertFalse(validationService.validate(".json", "{}", "{\"ok\": }").valid());

        assertTrue(validationService.validate(".yml", "a: 1", "a: 1\nb: 2").valid());
        assertFalse(validationService.validate(".yml", "a: 1", "a: [1, 2").valid());

        assertTrue(validationService.validate(".py", "def f():\n    return 1\n", "def f():\n    return (1 + 2)\n").valid());
        assertFalse(validationService.validate(".py", "def f():\n    return 1\n", "def f():\n    return (1 + 2\n").valid());
        assertFalse(validationService.validate(".py", "x = 1", "x = \"unclosed").valid());

        assertTrue(validationService.validate(".js", "function a(){}", "function a() { return { ok: true }; }").valid());
        assertFalse(validationService.validate(".js", "function a(){}", "function a() { return { ok: true ;").valid());

        String bigOriginal = "public class Big {\n" + "    int a = 1;\n".repeat(30) + "}\n";
        assertFalse(validationService.validate(".java", bigOriginal, "class Big {}").valid(), "Must reject truncated patch");
    }

    @Test
    @DisplayName("JobStatusService tracks all granular async states and warnings")
    void testJobStateMachineAndWarnings() {
        String id = "test-job-1234-5678";
        JobStatusService.JobStatusSnapshot s0 = jobStatusService.createQueuedJob(id, "demo.zip");
        assertEquals(JobStatusService.JobStage.QUEUED, s0.getStage());

        jobStatusService.update(id, JobStatusService.JobStage.ANALYZING_FILES, 45, "src/App.java", 3, 10, "Scanning");
        jobStatusService.addWarning(id, "Reverted broken.js: failed syntax check");
        jobStatusService.update(id, JobStatusService.JobStage.COMPLETED, 100, "", 10, 10, "Done");

        JobStatusService.JobStatusSnapshot done = jobStatusService.getStatus(id);
        assertEquals(JobStatusService.JobStage.COMPLETED, done.getStage());
        assertEquals(100, done.getPercentage());
        assertEquals(1, done.getWarnings().size());
        assertNotNull(done.getCompletedAt());
    }

    @Test
    @DisplayName("ChangeReportService refuses to mark unvalidated file as FIXED and calculates deterministic hoursSaved")
    void testValidatedAccountingAndHoursSaved() throws Exception {
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(baos)) {
            zos.putNextEntry(new java.util.zip.ZipEntry("proj/a.py"));
            zos.write("x = yaml.load(d)\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new java.util.zip.ZipEntry("proj/b.js"));
            zos.write("var y = 1;\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        ZipWorkspaceService.JobWorkspace ws = workspaceService.createWorkspaceFromStream(
                new java.io.ByteArrayInputStream(baos.toByteArray()), "proj.zip");
        try {
            // Mutate BOTH files in /fixed/, but mark b.js as validated=false!
            java.nio.file.Files.writeString(ws.getFixedDir().resolve("a.py"), "x = yaml.safe_load(d)\n");
            java.nio.file.Files.writeString(ws.getFixedDir().resolve("b.js"), "let y = 1;\n");

            StackDetectorService.StackDetectionResult stack = stackDetectorService.detectStack(ws.getOriginalDir());
            Map<String, MultiStackAnalyzerService.FileAnalysisRecord> recs = Map.of(
                    "a.py", new MultiStackAnalyzerService.FileAnalysisRecord("a.py", "Python", false, null, true, true,
                            List.of(new MultiStackAnalyzerService.IssueItem("PY-YAML", "CRITICAL", 1, 1, "unsafe yaml", "use safe_load"))),
                    "b.js", new MultiStackAnalyzerService.FileAnalysisRecord("b.js", "JavaScript", false, null, true, false,
                            List.of(new MultiStackAnalyzerService.IssueItem("JS-VAR", "LOW", 1, 1, "var used", "use let")))
            );

            ChangeReportService.JobChangeReport report =
                    changeReportService.buildAndSaveReport(ws, stack, recs, List.of("Skipped unvalidated fix in b.js"));
            assertEquals(1, report.getFilesFixed(), "Only validated diff must count as FIXED");
            assertEquals(2, report.getIssuesFound());
            assertEquals(1, report.getIssuesFixed());
            assertEquals(1.5, report.getFixHoursSaved(), 0.01, "1 CRITICAL fix = 1.5h");
            assertEquals(1, report.getWarnings().size());
        } finally {
            workspaceService.deleteRecursivelyQuietly(ws.getJobRoot());
        }
    }
}
