package com.bugplatform.core;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import java.time.Instant;

/**
 * Persistent H2 record for each completed analysis job, preserving exact
 * prompt/completion/total token usage, defects, and hours saved across browser refreshes.
 */
@Entity
public class AnalysisJobRecord {

    @Id
    private String jobId;
    private String archiveName;
    private String detectedStack;
    private int totalFilesScanned;
    private int filesFixed;
    private int issuesFound;
    private int issuesFixed;
    private long promptTokens;
    private long completionTokens;
    private long totalTokens;
    private double hoursSaved;
    private String status;
    private String completedAt;

    public AnalysisJobRecord() {}

    public AnalysisJobRecord(String jobId, String archiveName, String detectedStack,
                             int totalFilesScanned, int filesFixed, int issuesFound, int issuesFixed,
                             long promptTokens, long completionTokens, long totalTokens,
                             double hoursSaved, String status) {
        this.jobId = jobId;
        this.archiveName = archiveName;
        this.detectedStack = detectedStack;
        this.totalFilesScanned = totalFilesScanned;
        this.filesFixed = filesFixed;
        this.issuesFound = issuesFound;
        this.issuesFixed = issuesFixed;
        this.promptTokens = promptTokens;
        this.completionTokens = completionTokens;
        this.totalTokens = totalTokens;
        this.hoursSaved = hoursSaved;
        this.status = status;
        this.completedAt = Instant.now().toString();
    }

    public String getJobId() { return jobId; }
    public void setJobId(String jobId) { this.jobId = jobId; }
    public String getArchiveName() { return archiveName; }
    public void setArchiveName(String archiveName) { this.archiveName = archiveName; }
    public String getDetectedStack() { return detectedStack; }
    public void setDetectedStack(String detectedStack) { this.detectedStack = detectedStack; }
    public int getTotalFilesScanned() { return totalFilesScanned; }
    public void setTotalFilesScanned(int totalFilesScanned) { this.totalFilesScanned = totalFilesScanned; }
    public int getFilesFixed() { return filesFixed; }
    public void setFilesFixed(int filesFixed) { this.filesFixed = filesFixed; }
    public int getIssuesFound() { return issuesFound; }
    public void setIssuesFound(int issuesFound) { this.issuesFound = issuesFound; }
    public int getIssuesFixed() { return issuesFixed; }
    public void setIssuesFixed(int issuesFixed) { this.issuesFixed = issuesFixed; }
    public long getPromptTokens() { return promptTokens; }
    public void setPromptTokens(long promptTokens) { this.promptTokens = promptTokens; }
    public long getCompletionTokens() { return completionTokens; }
    public void setCompletionTokens(long completionTokens) { this.completionTokens = completionTokens; }
    public long getTotalTokens() { return totalTokens; }
    public void setTotalTokens(long totalTokens) { this.totalTokens = totalTokens; }
    public double getHoursSaved() { return hoursSaved; }
    public void setHoursSaved(double hoursSaved) { this.hoursSaved = hoursSaved; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getCompletedAt() { return completedAt; }
    public void setCompletedAt(String completedAt) { this.completedAt = completedAt; }
}
