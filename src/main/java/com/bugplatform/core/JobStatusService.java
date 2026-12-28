package com.bugplatform.core;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Thread-safe job state machine & real-time progress broadcaster.
 * Emits live updates over WebSocket (/topic/jobs/{jobId}/progress and /topic/logs)
 * and backs the polling endpoint GET /api/jobs/{jobId}/status.
 */
@Service
public class JobStatusService {

    public enum JobStage {
        QUEUED,
        EXTRACTING,
        DETECTING_STACK,
        ANALYZING_FILES,
        GENERATING_FIXES,
        VERIFYING_FIXES,
        PACKAGING_REPORT,
        COMPLETED,
        FAILED
    }

    public static class JobStatusSnapshot {
        private final String jobId;
        private final String archiveName;
        private final JobStage stage;
        private final int percentage;
        private final String currentFile;
        private final int processedCount;
        private final int totalFiles;
        private final String message;
        private final String error;
        private final List<String> warnings;
        private final long jobPromptTokens;
        private final long jobCompletionTokens;
        private final long jobTokensUsed;
        private final long totalPromptTokens;
        private final long totalCompletionTokens;
        private final long totalTokensConsumed;
        private final String startedAt;
        private final String updatedAt;
        private final String completedAt;

        public JobStatusSnapshot(String jobId, String archiveName, JobStage stage, int percentage,
                                 String currentFile, int processedCount, int totalFiles,
                                 String message, String error, List<String> warnings,
                                 long jobPromptTokens, long jobCompletionTokens, long jobTokensUsed,
                                 long totalPromptTokens, long totalCompletionTokens, long totalTokensConsumed,
                                 String startedAt, String updatedAt, String completedAt) {
            this.jobId = jobId;
            this.archiveName = archiveName;
            this.stage = stage;
            this.percentage = percentage;
            this.currentFile = currentFile;
            this.processedCount = processedCount;
            this.totalFiles = totalFiles;
            this.message = message;
            this.error = error;
            this.warnings = warnings;
            this.jobPromptTokens = jobPromptTokens;
            this.jobCompletionTokens = jobCompletionTokens;
            this.jobTokensUsed = jobTokensUsed;
            this.totalPromptTokens = totalPromptTokens;
            this.totalCompletionTokens = totalCompletionTokens;
            this.totalTokensConsumed = totalTokensConsumed;
            this.startedAt = startedAt;
            this.updatedAt = updatedAt;
            this.completedAt = completedAt;
        }

        public String getJobId() { return jobId; }
        public String getArchiveName() { return archiveName; }
        public JobStage getStage() { return stage; }
        public int getPercentage() { return percentage; }
        public String getCurrentFile() { return currentFile; }
        public int getProcessedCount() { return processedCount; }
        public int getTotalFiles() { return totalFiles; }
        public String getMessage() { return message; }
        public String getError() { return error; }
        public List<String> getWarnings() { return warnings; }
        public long getJobPromptTokens() { return jobPromptTokens; }
        public long getJobCompletionTokens() { return jobCompletionTokens; }
        public long getJobTokensUsed() { return jobTokensUsed; }
        public long getTotalPromptTokens() { return totalPromptTokens; }
        public long getTotalCompletionTokens() { return totalCompletionTokens; }
        public long getTotalTokensConsumed() { return totalTokensConsumed; }
        public long getTokensConsumed() { return totalTokensConsumed; }
        public long getTotalTokens() { return jobTokensUsed; }
        public String getStartedAt() { return startedAt; }
        public String getUpdatedAt() { return updatedAt; }
        public String getCompletedAt() { return completedAt; }
    }

    private static class MutableJobState {
        final String jobId;
        final String archiveName;
        final String startedAt = Instant.now().toString();
        final List<String> warnings = new CopyOnWriteArrayList<>();
        volatile JobStage stage = JobStage.QUEUED;
        volatile int percentage = 0;
        volatile String currentFile = "";
        volatile int processedCount = 0;
        volatile int totalFiles = 0;
        volatile String message = "Job queued for deep analysis.";
        volatile String error = null;
        volatile String updatedAt = startedAt;
        volatile String completedAt = null;

        MutableJobState(String jobId, String archiveName) {
            this.jobId = jobId;
            this.archiveName = archiveName;
        }

        JobStatusSnapshot snapshot(TokenUsageService.TokenSnapshot jobTok, TokenUsageService.TokenSnapshot totalTok) {
            return new JobStatusSnapshot(
                    jobId, archiveName, stage, percentage, currentFile,
                    processedCount, totalFiles, message, error,
                    new ArrayList<>(warnings),
                    jobTok.promptTokens(), jobTok.completionTokens(), jobTok.totalTokens(),
                    totalTok.promptTokens(), totalTok.completionTokens(), totalTok.totalTokens(),
                    startedAt, updatedAt, completedAt
            );
        }
    }

    private final Map<String, MutableJobState> jobs = new ConcurrentHashMap<>();
    private final SimpMessagingTemplate messagingTemplate;
    private final TokenUsageService tokenUsageService;

    public JobStatusService(SimpMessagingTemplate messagingTemplate, TokenUsageService tokenUsageService) {
        this.messagingTemplate = messagingTemplate;
        this.tokenUsageService = tokenUsageService;
    }

    public JobStatusSnapshot createQueuedJob(String jobId, String archiveName) {
        MutableJobState state = new MutableJobState(jobId, archiveName);
        jobs.put(jobId, state);
        JobStatusSnapshot snap = buildSnapshot(state);
        broadcast(snap);
        return snap;
    }

    public void update(String jobId, JobStage stage, int percentage, String currentFile,
                       int processedCount, int totalFiles, String message) {
        MutableJobState state = jobs.get(jobId);
        if (state == null) return;
        state.stage = stage;
        state.percentage = Math.max(0, Math.min(100, percentage));
        state.currentFile = currentFile != null ? currentFile : "";
        state.processedCount = processedCount;
        state.totalFiles = totalFiles;
        state.message = message != null ? message : "";
        state.updatedAt = Instant.now().toString();
        if (stage == JobStage.COMPLETED || stage == JobStage.FAILED) {
            state.completedAt = state.updatedAt;
        }
        broadcast(buildSnapshot(state));
    }

    public void addWarning(String jobId, String warning) {
        MutableJobState state = jobs.get(jobId);
        if (state == null || warning == null || warning.isBlank()) return;
        state.warnings.add(warning);
        state.updatedAt = Instant.now().toString();
        broadcastLog("[WARNING] " + warning);
    }

    public void markFailed(String jobId, String errorMessage) {
        MutableJobState state = jobs.get(jobId);
        if (state == null) return;
        state.stage = JobStage.FAILED;
        state.error = errorMessage != null ? errorMessage : "Unexpected analysis failure.";
        state.message = "Job failed: " + state.error;
        state.updatedAt = Instant.now().toString();
        state.completedAt = state.updatedAt;
        broadcast(buildSnapshot(state));
        broadcastLog("[ERROR] Job " + jobId + " failed: " + state.error);
    }

    public JobStatusSnapshot getStatus(String jobId) {
        MutableJobState state = jobs.get(jobId);
        return state != null ? buildSnapshot(state) : null;
    }

    private JobStatusSnapshot buildSnapshot(MutableJobState state) {
        return state.snapshot(
                tokenUsageService.getJobUsage(state.jobId),
                tokenUsageService.getCumulativeUsage()
        );
    }

    public List<String> getWarnings(String jobId) {
        MutableJobState state = jobs.get(jobId);
        return state != null ? new ArrayList<>(state.warnings) : Collections.emptyList();
    }

    private void broadcast(JobStatusSnapshot snap) {
        try {
            messagingTemplate.convertAndSend("/topic/jobs/" + snap.getJobId() + "/progress", snap);
        } catch (Exception ignored) {}
    }

    public void broadcastLog(String line) {
        System.out.println(line);
        try {
            messagingTemplate.convertAndSend("/topic/logs", line);
        } catch (Exception ignored) {}
    }
}
