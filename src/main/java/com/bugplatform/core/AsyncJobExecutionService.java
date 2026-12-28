package com.bugplatform.core;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Dedicated Spring @Async executor service for deep multi-stack analysis jobs.
 * Tracks every stage transitions cleanly:
 * QUEUED -> EXTRACTING -> DETECTING_STACK -> ANALYZING_FILES -> GENERATING_FIXES -> VERIFYING_FIXES -> PACKAGING_REPORT -> COMPLETED / FAILED.
 */
@Service
public class AsyncJobExecutionService {

    private final ZipWorkspaceService workspaceService;
    private final StackDetectorService stackDetectorService;
    private final MultiStackAnalyzerService multiStackAnalyzerService;
    private final ChangeReportService changeReportService;
    private final JobStatusService jobStatusService;
    private final BugRepository bugRepository;
    private final AnalysisJobRepository analysisJobRepository;

    public AsyncJobExecutionService(ZipWorkspaceService workspaceService,
                                    StackDetectorService stackDetectorService,
                                    MultiStackAnalyzerService multiStackAnalyzerService,
                                    ChangeReportService changeReportService,
                                    JobStatusService jobStatusService,
                                    BugRepository bugRepository,
                                    AnalysisJobRepository analysisJobRepository) {
        this.workspaceService = workspaceService;
        this.stackDetectorService = stackDetectorService;
        this.multiStackAnalyzerService = multiStackAnalyzerService;
        this.changeReportService = changeReportService;
        this.jobStatusService = jobStatusService;
        this.bugRepository = bugRepository;
        this.analysisJobRepository = analysisJobRepository;
    }

    @Async("deepAnalysisExecutor")
    public void runDeepAnalysisJob(String jobId, Path stagedZipPath, String originalZipName) {
        try {
            // 1. EXTRACTING
            jobStatusService.update(jobId, JobStatusService.JobStage.EXTRACTING, 10,
                    originalZipName, 0, 0, "Safely extracting ZIP archive with Zip-Slip protection...");
            jobStatusService.broadcastLog("[Job " + jobId + "] EXTRACTING: " + originalZipName);

            ZipWorkspaceService.JobWorkspace workspace;
            try (InputStream is = Files.newInputStream(stagedZipPath)) {
                workspace = workspaceService.createWorkspaceForJob(jobId, is, originalZipName);
            } finally {
                Files.deleteIfExists(stagedZipPath);
            }

            int fileCount = workspace.getRelativeFilePaths().size();
            jobStatusService.broadcastLog("[Job " + jobId + "] Extracted " + fileCount
                    + " source file(s), skipped " + workspace.getSkippedEntries().size() + " binary/vendor entries.");

            // 2. DETECTING_STACK
            jobStatusService.update(jobId, JobStatusService.JobStage.DETECTING_STACK, 20,
                    "", 0, fileCount, "Detecting programming languages, frameworks & manifests...");
            StackDetectorService.StackDetectionResult stack = stackDetectorService.detectStack(workspace.getOriginalDir());
            jobStatusService.broadcastLog("[Job " + jobId + "] DETECTED STACK: " + stack.getCombinedStackLabel()
                    + " | Primary: " + stack.getPrimaryLanguage() + " | Files: " + stack.getTotalFilesScanned());

            // 3. Pass 1 (ANALYZING_FILES) + Pass 2 (GENERATING_FIXES -> VERIFYING_FIXES)
            Map<String, MultiStackAnalyzerService.FileAnalysisRecord> records =
                    multiStackAnalyzerService.analyzeAndFixWorkspace(workspace, stack);

            // 4. PACKAGING_REPORT
            jobStatusService.update(jobId, JobStatusService.JobStage.PACKAGING_REPORT, 92,
                    "", fileCount, fileCount, "Running java-diff-utils verification & packaging JSON/PDF reports...");
            List<String> warnings = jobStatusService.getWarnings(jobId);
            ChangeReportService.JobChangeReport report =
                    changeReportService.buildAndSaveReport(workspace, stack, records, warnings);

            // Persist job summary + exact token usage into H2 so page refresh keeps accurate totals
            analysisJobRepository.save(new AnalysisJobRecord(
                    report.getJobId(),
                    report.getOriginalZipName(),
                    report.getCombinedStackLabel(),
                    report.getTotalFilesScanned(),
                    report.getTotalFilesFixed(),
                    report.getTotalIssuesFound(),
                    report.getTotalIssuesResolved(),
                    report.getPromptTokens(),
                    report.getCompletionTokens(),
                    report.getTotalTokens(),
                    report.getHoursSaved(),
                    "COMPLETED"
            ));

            // Sync into BugRepository so legacy dashboard charts remain accurate
            syncToBugRepository(report);

            // Log exact token breakdown at the end of every job for easy verification
            jobStatusService.broadcastLog(String.format(Locale.US,
                    "[Token Usage] Job %s: promptTokens=%d, completionTokens=%d, totalTokens=%d",
                    report.getJobId(), report.getPromptTokens(), report.getCompletionTokens(), report.getTotalTokens()));

            // 5. COMPLETED
            String summaryMsg = String.format(Locale.US,
                    "Completed! Stack: %s | Fixed %d/%d files | Issues Resolved: %d/%d | Hours Saved: %.1f hrs | Tokens: %,d | Warnings: %d",
                    report.getCombinedStackLabel(), report.getTotalFilesFixed(), report.getTotalFilesScanned(),
                    report.getTotalIssuesResolved(), report.getTotalIssuesFound(),
                    report.getHoursSaved(), report.getTotalTokens(), warnings.size());
            jobStatusService.update(jobId, JobStatusService.JobStage.COMPLETED, 100,
                    "", fileCount, fileCount, summaryMsg);
            jobStatusService.broadcastLog("[Success] " + summaryMsg);
        } catch (Exception e) {
            try {
                Files.deleteIfExists(stagedZipPath);
            } catch (Exception ignored) {}
            jobStatusService.markFailed(jobId, e.getMessage());
        }
    }

    private void syncToBugRepository(ChangeReportService.JobChangeReport report) {
        bugRepository.deleteAll();
        int count = 0;
        for (ChangeReportService.FileChangeEntry entry : report.getChanges()) {
            if ("SKIPPED".equals(entry.getStatus()) || entry.getIssues().isEmpty()) continue;
            for (MultiStackAnalyzerService.IssueItem iss : entry.getIssues()) {
                if (count >= 20) break;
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
                br.setTokensUsed(0); // Real LLM tokens are tracked accurately in TokenUsageService & AnalysisJobRecord
                bugRepository.save(br);
                count++;
            }
        }
    }
}
