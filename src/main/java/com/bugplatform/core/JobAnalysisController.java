package com.bugplatform.core;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;

/**
 * REST API for the Asynchronous Multi-Stack Deep Analysis Pipeline:
 * - POST /api/jobs/analyze-zip  (async -> returns 202 Accepted + jobId immediately)
 * - POST /api/analyze           (alias for /api/jobs/analyze-zip)
 * - GET  /api/jobs/{jobId}/status          (polling fallback alongside WebSockets)
 * - GET  /api/jobs/{jobId}/report          (verified folder-by-folder JSON report)
 * - GET  /api/jobs/{jobId}/download        (downloadable fixed ZIP)
 * - GET  /api/jobs/{jobId}/report/download (JSON export)
 * - GET  /api/jobs/{jobId}/report/pdf      (PDF export)
 */
@RestController
public class JobAnalysisController {

    private final ZipWorkspaceService workspaceService;
    private final ChangeReportService changeReportService;
    private final JobStatusService jobStatusService;
    private final AsyncJobExecutionService asyncJobExecutionService;

    public JobAnalysisController(ZipWorkspaceService workspaceService,
                                 ChangeReportService changeReportService,
                                 JobStatusService jobStatusService,
                                 AsyncJobExecutionService asyncJobExecutionService) {
        this.workspaceService = workspaceService;
        this.changeReportService = changeReportService;
        this.jobStatusService = jobStatusService;
        this.asyncJobExecutionService = asyncJobExecutionService;
    }

    @PostMapping({"/api/jobs/analyze-zip", "/api/analyze"})
    public ResponseEntity<?> submitAsyncZipAnalysis(@RequestParam("file") MultipartFile file) {
        try {
            if (file == null || file.isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Uploaded ZIP file is empty."));
            }
            String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "project.zip";
            if (!originalName.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                return ResponseEntity.badRequest().body(Map.of("error", "Please upload a valid .zip file."));
            }

            // Persist upload to temp staging BEFORE returning HTTP 202 (Spring deletes MultipartFile after request ends!)
            String jobId = UUID.randomUUID().toString();
            Path uploadsDir = ZipWorkspaceService.BASE_WORKSPACE_ROOT.resolve("_uploads");
            Files.createDirectories(uploadsDir);
            Path stagedZip = uploadsDir.resolve(jobId + ".zip");
            try (var in = file.getInputStream()) {
                Files.copy(in, stagedZip, StandardCopyOption.REPLACE_EXISTING);
            }

            jobStatusService.createQueuedJob(jobId, originalName);
            asyncJobExecutionService.runDeepAnalysisJob(jobId, stagedZip, originalName);

            Map<String, Object> ack = new LinkedHashMap<>();
            ack.put("jobId", jobId);
            ack.put("stage", JobStatusService.JobStage.QUEUED.name());
            ack.put("statusUrl", "/api/jobs/" + jobId + "/status");
            ack.put("reportUrl", "/api/jobs/" + jobId + "/report");
            ack.put("downloadUrl", "/api/jobs/" + jobId + "/download");
            ack.put("wsTopic", "/topic/jobs/" + jobId + "/progress");
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(ack);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/api/jobs/{jobId}/status")
    public ResponseEntity<?> getJobStatus(@PathVariable String jobId) {
        try {
            workspaceService.validateJobId(jobId);
            JobStatusService.JobStatusSnapshot snapshot = jobStatusService.getStatus(jobId);
            if (snapshot == null) {
                return ResponseEntity.notFound().build();
            }
            return ResponseEntity.ok(snapshot);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/api/jobs/{jobId}/report")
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

    @GetMapping("/api/jobs/{jobId}/download")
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

    @GetMapping("/api/jobs/{jobId}/report/download")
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

    @GetMapping("/api/jobs/{jobId}/report/pdf")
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
}
