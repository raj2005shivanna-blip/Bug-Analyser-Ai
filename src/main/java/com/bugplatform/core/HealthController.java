package com.bugplatform.core;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import java.util.*;

@Controller
public class HealthController {

    private final BugRepository bugRepository;
    private final GitHubService gitHubService;
    private final OpenAIService openAIService;
    private final GitAutomationService gitAutomationService;
    private final AnalysisJobRepository analysisJobRepository;
    private final TokenUsageService tokenUsageService;

    public HealthController(BugRepository bugRepository, GitHubService gitHubService,
                            OpenAIService openAIService, GitAutomationService gitAutomationService,
                            AnalysisJobRepository analysisJobRepository, TokenUsageService tokenUsageService) {
        this.bugRepository = bugRepository;
        this.gitHubService = gitHubService;
        this.openAIService = openAIService;
        this.gitAutomationService = gitAutomationService;
        this.analysisJobRepository = analysisJobRepository;
        this.tokenUsageService = tokenUsageService;
    }

    @GetMapping("/")
    public String home() {
        return "index.html";
    }

    @ResponseBody
    @GetMapping("/api/bugs")
    public List<BugReport> getAllBugs() {
        return bugRepository.findAll();
    }

    @ResponseBody
    @PostMapping("/api/bugs")
    public BugReport createBug(@RequestBody BugReport newBug) {
        BugReport savedBug = new BugReport(
            newBug.getTitle(),
            newBug.getDescription(),
            newBug.getSeverity()
        );
        Map<String, Object> aiMetrics = openAIService.analyzeCodeWithRealAI(savedBug.getOriginalCode());
        savedBug.setComplexityScore((int) aiMetrics.get("cyclomaticComplexity"));
        savedBug.setMaintainability((String) aiMetrics.get("maintainabilityIndex"));
        
        Map<String, String> classification = openAIService.classifyBugDomain(savedBug.getTitle(), savedBug.getDescription());
        savedBug.setTechnicalDomain(classification.get("primaryDomain"));
        savedBug.setComponentName(classification.get("component"));
        savedBug.setSecondaryDomain(classification.get("secondaryDomain"));
        savedBug.setDomainConfidence(classification.get("confidence"));
        savedBug.setDomainReasoning(classification.get("reasoning"));
        
        return bugRepository.save(savedBug);
    }

    @ResponseBody
    @PostMapping("/api/bugs/{id}/fix")
    public BugReport autoFixAndOpenPR(@PathVariable String id) {
        BugReport bug = bugRepository.findById(id).orElseThrow(() -> new RuntimeException("Bug not found"));
        Map<String, String> prDetails = gitHubService.pushFixAndOpenPR("https://github.com/user/scanned-project", bug.getTitle(), bug.getPatchedCode());
        
        bug.setStatus("RESOLVED & PR MERGED");
        bug.setGithubPrLink(prDetails.get("pullRequestUrl"));
        bug.setResolvedAt(java.time.LocalDateTime.now().toString());
        return bugRepository.save(bug);
    }

    @ResponseBody
    @PostMapping("/api/repo/autofix")
    public ResponseEntity<?> triggerRepoAutofix(@RequestBody Map<String, String> payload) {
        String repoUrl = payload.get("repoUrl");
        if (repoUrl != null) {
            repoUrl = repoUrl.trim().replaceAll("/+$", "");
        }
        if (repoUrl == null || !repoUrl.matches("^https://github\\.com/[\\w.-]+/[\\w.-]+(?:\\.git)?$")) {
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid GitHub repository URL. Expected: https://github.com/owner/repo"));
        }
        bugRepository.deleteAll(); // Clear old executions
        Map<String, Object> result = gitAutomationService.cloneAndFix(repoUrl).join();
        if ("FAILED".equals(result.get("status"))) {
            return ResponseEntity.internalServerError().body(result);
        }
        return ResponseEntity.ok(result);
    }

    @PostMapping("/api/zip/autofix")
    public ResponseEntity<?> triggerZipAutofix(@RequestParam("file") MultipartFile file) {
        if (file.isEmpty() || file.getOriginalFilename() == null || !file.getOriginalFilename().toLowerCase().endsWith(".zip")) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please upload a valid .zip file"));
        }
        try {
            bugRepository.deleteAll(); // Clear old executions
            byte[] fixedZip = gitAutomationService.processAndFixZip(file);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"fixed_" + file.getOriginalFilename() + "\"")
                    .contentType(MediaType.parseMediaType("application/zip"))
                    .body(fixedZip);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @ResponseBody
    @GetMapping("/api/report/summary")
    public Map<String, Object> getAuditReport() {
        List<BugReport> allBugs = bugRepository.findAll();
        List<AnalysisJobRecord> jobs = analysisJobRepository.findAllByOrderByCompletedAtDesc();
        TokenUsageService.TokenSnapshot tok = tokenUsageService.getCumulativeUsage();
        long totalFixed = allBugs.stream().filter(b -> b.getStatus() != null && b.getStatus().contains("RESOLVED")).count();
        long bugTokens = allBugs.stream().mapToLong(BugReport::getTokensUsed).sum();
        long totalTokensConsumed = tok.totalTokens() > 0 ? tok.totalTokens() : bugTokens;
        double totalHours = jobs.isEmpty()
                ? (totalFixed * 1.5)
                : Math.round(jobs.stream().mapToDouble(AnalysisJobRecord::getHoursSaved).sum() * 10.0) / 10.0;
        
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("totalBugsDetected", allBugs.size());
        report.put("totalBugsFixed", totalFixed);
        report.put("successRate", allBugs.isEmpty() ? "0%" : Math.round(((double)totalFixed / allBugs.size()) * 100) + "%");
        report.put("totalTokensConsumed", totalTokensConsumed);
        report.put("promptTokens", tok.promptTokens());
        report.put("completionTokens", tok.completionTokens());
        report.put("estimatedHoursSaved", totalHours + " Hours");
        report.put("auditTimestamp", new Date().toString());
        report.put("fixedDefectsList", allBugs.stream().filter(b -> b.getStatus() != null && b.getStatus().contains("RESOLVED")).map(BugReport::getTitle).toList());
        report.put("jobTokenBreakdown", jobs);
        return report;
    }

    @ResponseBody
    @PostMapping("/api/bugs/clear")
    public Map<String, String> clearBugs() {
        bugRepository.deleteAll();
        analysisJobRepository.deleteAll();
        tokenUsageService.resetAll();
        return Map.of("status", "cleared");
    }
}