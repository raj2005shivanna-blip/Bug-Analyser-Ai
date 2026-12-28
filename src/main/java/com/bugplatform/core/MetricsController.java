package com.bugplatform.core;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persisted Dashboard Metrics API.
 * Returns accurate aggregated totals from H2 job records + live in-flight TokenUsageService counters.
 */
@RestController
@RequestMapping("/api/metrics")
public class MetricsController {

    private final AnalysisJobRepository analysisJobRepository;
    private final BugRepository bugRepository;
    private final TokenUsageService tokenUsageService;

    public MetricsController(AnalysisJobRepository analysisJobRepository,
                             BugRepository bugRepository,
                             TokenUsageService tokenUsageService) {
        this.analysisJobRepository = analysisJobRepository;
        this.bugRepository = bugRepository;
        this.tokenUsageService = tokenUsageService;
    }

    @GetMapping("/summary")
    public Map<String, Object> getSummary() {
        List<AnalysisJobRecord> jobs = analysisJobRepository.findAllByOrderByCompletedAtDesc();
        List<BugReport> bugs = bugRepository.findAll();
        TokenUsageService.TokenSnapshot liveTok = tokenUsageService.getCumulativeUsage();

        long dbDefects = jobs.stream().mapToLong(AnalysisJobRecord::getIssuesFound).sum();
        long totalDefects = jobs.isEmpty() ? bugs.size() : Math.max(dbDefects, bugs.size());
        long filesScanned = jobs.stream().mapToLong(AnalysisJobRecord::getTotalFilesScanned).sum();
        long filesFixed = jobs.stream().mapToLong(AnalysisJobRecord::getFilesFixed).sum();
        double hoursSaved = Math.round(jobs.stream().mapToDouble(AnalysisJobRecord::getHoursSaved).sum() * 10.0) / 10.0;

        long fallbackBugTokens = bugs.stream().mapToLong(BugReport::getTokensUsed).sum();
        long effectiveTotalTokens = liveTok.totalTokens() > 0 ? liveTok.totalTokens() : fallbackBugTokens;

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("totalJobs", jobs.size());
        res.put("totalDefects", totalDefects);
        res.put("totalFilesScanned", filesScanned);
        res.put("totalFilesFixed", filesFixed);
        res.put("promptTokens", liveTok.promptTokens());
        res.put("completionTokens", liveTok.completionTokens());
        res.put("tokensConsumed", effectiveTotalTokens);
        res.put("totalTokens", effectiveTotalTokens);
        res.put("hoursSaved", hoursSaved);
        res.put("jobs", jobs);
        return res;
    }
}
