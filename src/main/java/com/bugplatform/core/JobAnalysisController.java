package com.bugplatform.core;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.*;

/**
 * REST API for the Upgraded Multi-Stack ZIP Analysis Job Pipeline:
 * - POST /api/jobs/analyze-zip
 * - GET  /api/jobs/{jobId}/report
 * - GET  /api/jobs/{jobId}/download
 * - GET  /api/jobs/{jobId}/report/download
 * - GET  /api/jobs/{jobId}/report/pdf
 */
@RestController
@RequestMapping("/api/jobs")
public class JobAnalysisController {

    private final ZipWorkspaceService workspaceService;
    private final StackDetectorService stackDetectorService;
    private final MultiStackAnalyzerService multiStackAnalyzerService;
    private final ChangeReportService changeReportService;
    private final BugRepository bugRepository;
    private final SimpMessagingTemplate messagingTemplate;

    public JobAnalysisController(ZipWorkspaceService workspaceService,
                                 StackDetectorService stackDetectorService,
                                 MultiStackAnalyzerService multiStackAnalyzerService,
                                 ChangeReportService changeReportService,
                                 BugRepository bugRepository,
                                 SimpMessagingTemplate messagingTemplate) {
        this.workspaceService = workspaceService;
        this.stackDetectorService = stackDetectorService;
        this.multiStackAnalyzerService = multiStackAnalyzerService;
        this.changeReportService = changeReportService;
        this.bugRepository = bugRepository;
        this.messagingTemplate = messagingTemplate;
    }

    private void log(String msg) {
        System.out.println(msg);
        try {
            messagingTemplate.convertAndSend("/topic/logs", msg);
        } catch (Exception ignored) {}
    }

    @PostMapping("/analyze-zip")
    public ResponseEntity<?> analyzeZipJob(@RequestParam("file") MultipartFile file) {
        try {
            log("[Job Pipeline] Step 1/4: Extracting ZIP into isolated workspace with Zip-Slip protection...");
            ZipWorkspaceService.JobWorkspace workspace = workspaceService.createWorkspace(file);
            log("[Job Pipeline] Job " + workspace.getJobId() + ": Extracted "
                    + workspace.getRelativeFilePaths().size() + " source file(s), skipped "
                    + workspace.getSkippedEntries().size() + " binary/non-source file(s).");

            log("[Job Pipeline] Step 2/4: Detecting all tech stacks, frameworks & languages...");
            StackDetectorService.StackDetectionResult stack = stackDetectorService.detectStack(workspace.getOriginalDir());
            log("[Job Pipeline] Detected Stack: " + stack.getCombinedStackLabel()
                    + " | Primary Language: " + stack.getPrimaryLanguage()
                    + " | Files Scanned: " + stack.getTotalFilesScanned());

            log("[Job Pipeline] Step 3/4: Running Multi-Stack AST + AI Auto-Fix Pipeline...");
            Map<String, MultiStackAnalyzerService.FileAnalysisRecord> records =
                    multiStackAnalyzerService.analyzeAndFixWorkspace(workspace, stack);

            log("[Job Pipeline] Step 4/4: Running programmatic diff (java-diff-utils) original/ vs fixed/...");
            ChangeReportService.JobChangeReport report =
                    changeReportService.buildAndSaveReport(workspace, stack, records);

            // Sync summary findings into BugRepository so existing analytics/charts continue working seamlessly
            syncToBugRepository(report);

            log("[Success] Job " + report.getJobId() + " complete! Fixed "
                    + report.getTotalFilesFixed() + "/" + report.getTotalFilesScanned()
                    + " files | Issues Resolved: " + report.getTotalIssuesResolved() + "/" + report.getTotalIssuesFound()
                    + " | Hours Saved: " + String.format(Locale.US, "%.1f", report.getHoursSaved()) + " hrs");
            return ResponseEntity.ok(report);
        } catch (SecurityException se) {
            log("[ERROR] Security violation: " + se.getMessage());
            return ResponseEntity.badRequest().body(Map.of("error", se.getMessage()));
        } catch (IllegalArgumentException iae) {
            return ResponseEntity.badRequest().body(Map.of("error", iae.getMessage()));
        } catch (Exception e) {
            log("[ERROR] Job pipeline failed: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/{jobId}/report")
    public ResponseEntity<?> getJobReport(@PathVariable String jobId) {
        try {
            ChangeReportService.JobChangeReport report = changeReportService.getReport(jobId);
            if (report == null) return ResponseEntity.notFound().build();
            return ResponseEntity.ok(report);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/{jobId}/download")
    public ResponseEntity<?> downloadFixedZip(@PathVariable String jobId) {
        try {
            byte[] zipBytes = workspaceService.zipFixedWorkspace(jobId);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"fixed_" + jobId.substring(0, 8) + ".zip\"")
                    .contentType(MediaType.parseMediaType("application/zip"))
                    .body(zipBytes);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (java.io.FileNotFoundException e) {
            return ResponseEntity.notFound().build();
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/{jobId}/report/download")
    public ResponseEntity<?> downloadJsonReport(@PathVariable String jobId) {
        try {
            byte[] jsonBytes = changeReportService.getReportJsonBytes(jobId);
            if (jsonBytes == null) return ResponseEntity.notFound().build();
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"change-report-" + jobId.substring(0, 8) + ".json\"")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(jsonBytes);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/{jobId}/report/pdf")
    public ResponseEntity<?> downloadPdfReport(@PathVariable String jobId) {
        try {
            byte[] pdfBytes = changeReportService.generatePdfReport(jobId);
            if (pdfBytes == null) return ResponseEntity.notFound().build();
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"change-report-" + jobId.substring(0, 8) + ".pdf\"")
                    .contentType(MediaType.APPLICATION_PDF)
                    .body(pdfBytes);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    private void syncToBugRepository(ChangeReportService.JobChangeReport report) {
        bugRepository.deleteAll();
        int count = 0;
        for (ChangeReportService.FileChangeEntry entry : report.getChanges()) {
            if ("SKIPPED".equals(entry.getStatus()) || entry.getIssues().isEmpty()) continue;
            for (MultiStackAnalyzerService.IssueItem iss : entry.getIssues()) {
                if (count >= 15) break;
                BugReport br = new BugReport(
                        iss.getBugType() + " in " + entry.getFileName(),
                        iss.getDescription(),
                        iss.getSeverity()
                );
                br.setFileLocation(entry.getFullRelativePath());
                br.setLineNumber(String.valueOf(iss.getLineStart()));
                br.setRootCause(iss.getBugType());
                br.setDomainReasoning(iss.getFixExplanation());
                br.setTechnicalDomain("Security");
                br.setSecondaryDomain(entry.getLanguage());
                br.setComponentName(entry.getFolderPath());
                br.setStatus("FIXED".equals(entry.getStatus()) ? "RESOLVED (AUTO-PATCHED)" : "OPEN (NEEDS REVIEW)");
                if ("FIXED".equals(entry.getStatus())) {
                    br.setResolvedAt(java.time.LocalDateTime.now().toString());
                }
                br.setOriginalCode(entry.getUnifiedDiff().isBlank() ? entry.getFileName() : entry.getUnifiedDiff());
                br.setPatchedCode(iss.getFixExplanation() != null ? iss.getFixExplanation() : "Verified");
                br.setProjectLanguages(String.join(", ", report.getFileCountByLanguage().keySet()));
                br.setProjectFrontendStack(report.getCombinedStackLabel());
                br.setProjectBackendStack(report.getCombinedStackLabel());
                br.setProjectDatabases(report.getDatabasesAndInfra());
                br.setProjectArchitecture(report.getArchitecturePattern());
                br.setFilesScannedCount(report.getTotalFilesScanned());
                bugRepository.save(br);
                count++;
            }
        }
    }
}
