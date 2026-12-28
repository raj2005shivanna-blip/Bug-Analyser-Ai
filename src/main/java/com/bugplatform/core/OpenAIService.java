package com.bugplatform.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.io.File;
import java.util.*;

/**
 * Deterministic + Optional LLM-Enhanced Code Intelligence Service.
 * Computes real cyclomatic complexity, maintainability, evidence-based domain classification,
 * and content-aware tech stack analysis. Never fabricates random scores.
 * When GEMINI_API_KEY or OPENAI_API_KEY is present in the environment, optionally enriches
 * root-cause reasoning with a live LLM synthesis.
 */
@Service
public class OpenAIService {

    private final TechStackDetectorService techStackDetectorService;
    private final DeepRepositoryAnalyzerService deepAnalyzerService;
    private final TokenUsageService tokenUsageService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public OpenAIService(TechStackDetectorService techStackDetectorService,
                         DeepRepositoryAnalyzerService deepAnalyzerService,
                         TokenUsageService tokenUsageService) {
        this.techStackDetectorService = techStackDetectorService;
        this.deepAnalyzerService = deepAnalyzerService;
        this.tokenUsageService = tokenUsageService;
    }

    // No-arg fallback constructor for any direct unit instantiation
    public OpenAIService() {
        this.techStackDetectorService = new TechStackDetectorService();
        this.deepAnalyzerService = new DeepRepositoryAnalyzerService();
        this.tokenUsageService = null;
    }

    public Map<String, Object> analyzeCodeWithRealAI(String codeSnippet) {
        String safeCode = codeSnippet != null ? codeSnippet : "";
        String fileHint = safeCode.contains("def ") ? "code.py"
                : (safeCode.contains("function ") || safeCode.contains("=>")) ? "code.js" : "code.java";

        int complexityScore = deepAnalyzerService.calculateRealComplexity(safeCode, fileHint);
        String maintainability = deepAnalyzerService.rateMaintainability(complexityScore, safeCode);
        long loc = safeCode.lines().filter(l -> !l.trim().isEmpty()).count();

        Map<String, Object> analysis = new LinkedHashMap<>();
        analysis.put("cyclomaticComplexity", complexityScore);
        analysis.put("linesOfCode", loc);
        analysis.put("maintainabilityIndex", maintainability);
        analysis.put("aiConfidence", loc > 0 ? "Deterministic AST/Token Analysis" : "Empty Input");
        return analysis;
    }

    public Map<String, String> classifyBugDomain(String title, String description) {
        String safeTitle = title != null ? title : "";
        String safeDesc = description != null ? description : "";
        String combined = (safeTitle + " " + safeDesc).toLowerCase();

        Map<String, List<String>> domainKeywords = new LinkedHashMap<>();
        domainKeywords.put("Security", List.of("security", "xss", "sql injection", "sqli", "command injection",
                "secret", "token", "credential", "password", "auth", "login", "bypass", "tls", "ssl", "xxe",
                "zip slip", "traversal", "csrf", "rce", "eval", "pickle", "yaml.load", "unsafe", "buffer overflow", "cwe-"));
        domainKeywords.put("Database", List.of("database", "sql", "query", "jpa", "hibernate", "postgres",
                "mysql", "mongo", "redis", "schema", "migration", "ddl-auto", "jdbc", "orm", "repository"));
        domainKeywords.put("Frontend", List.of("ui", "button", "page", "render", "view", "react", "angular",
                "vue", "svelte", "html", "css", "dom", "innerhtml", "dangerouslysetinnerhtml", "localstorage", "tabnabbing", "component"));
        domainKeywords.put("Performance", List.of("slow", "performance", "timeout", "latency", "complexity",
                "memory leak", "heap", "hotspot", "loop", "n+1", "cache", "bottleneck", "cpu"));
        domainKeywords.put("Infrastructure", List.of("docker", "kubernetes", "container", "ci/cd", "pipeline",
                "actuator", "nginx", "deploy", "env", "root user", "latest"));
        domainKeywords.put("Backend", List.of("nullpointer", "null", "exception", "catch", "optional",
                "thread", "race condition", "concurrency", "deadlock", "api", "service", "controller", "mutable default", "unwrap"));

        Map<String, Integer> scores = new LinkedHashMap<>();
        Map<String, List<String>> matchedKeywords = new LinkedHashMap<>();

        for (Map.Entry<String, List<String>> e : domainKeywords.entrySet()) {
            int score = 0;
            List<String> hits = new ArrayList<>();
            for (String kw : e.getValue()) {
                if (combined.contains(kw)) {
                    score += (safeTitle.toLowerCase().contains(kw) ? 2 : 1);
                    hits.add(kw);
                }
            }
            scores.put(e.getKey(), score);
            matchedKeywords.put(e.getKey(), hits);
        }

        List<Map.Entry<String, Integer>> sorted = scores.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .toList();

        String primaryDomain = sorted.get(0).getValue() > 0 ? sorted.get(0).getKey() : "Backend";
        int primaryScore = sorted.get(0).getValue();
        String secondaryDomain = (sorted.size() > 1 && sorted.get(1).getValue() > 0) ? sorted.get(1).getKey() : "Reliability";

        String component = switch (primaryDomain) {
            case "Security" -> "Security & Input Validation Layer";
            case "Database" -> "Persistence / Data Access Layer";
            case "Frontend" -> "Web Client / UI Layer";
            case "Performance" -> "Execution & Complexity Layer";
            case "Infrastructure" -> "Deployment & Runtime Configuration";
            default -> "Core Application Logic";
        };

        List<String> evidence = matchedKeywords.getOrDefault(primaryDomain, Collections.emptyList());
        String reasoning = evidence.isEmpty()
                ? "Classified as Backend by default because no domain-specific vulnerability markers were present in title/description."
                : "Matched verified signal(s) " + evidence.stream().limit(5).toList() + " indicating a " + primaryDomain + " issue (secondary signal: " + secondaryDomain + ").";

        // Deterministic confidence proportional to signal strength (no Math.random())
        double confidence = evidence.isEmpty() ? 65.0 : Math.min(98.5, 78.0 + (primaryScore * 4.5));

        Map<String, String> result = new LinkedHashMap<>();
        result.put("primaryDomain", primaryDomain);
        result.put("component", component);
        result.put("secondaryDomain", secondaryDomain);
        result.put("confidence", String.format(Locale.US, "%.1f%%", confidence));
        result.put("reasoning", reasoning);
        return result;
    }

    /**
     * Deep content-aware ecosystem analyzer for a real extracted repository directory.
     */
    public TechStackDetectorService.TechStackReport analyzeRepositoryEcosystem(File rootDir) {
        return techStackDetectorService.analyzeRepository(rootDir);
    }

    /**
     * Backward-compatible filename-only fallback. Does NOT falsely infer React/Angular/Vue from
     * the filename "package.json".
     */
    public Map<String, String> analyzeProjectEcosystem(List<String> fileNames) {
        return techStackDetectorService.analyzeFromFileNamesOnly(fileNames).toEcosystemMap();
    }

    public String synthesizeWithOptionalLLM(String prompt) {
        return synthesizeWithOptionalLLM(prompt, null);
    }

    /**
     * Optionally enhances a summary/explanation or produces a strict-JSON fix using Gemini or OpenAI API
     * if configured via environment variables. Implements exponential backoff (up to 3 attempts),
     * HTTP 429 rate-limit handling (Retry-After), exact token usage parsing, and graceful fallback to null.
     */
    public String synthesizeWithOptionalLLM(String prompt, String jobId) {
        String geminiKey = System.getenv("GEMINI_API_KEY");
        if (geminiKey != null && !geminiKey.isBlank()) {
            String url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=" + geminiKey;
            Map<String, Object> body = Map.of(
                    "contents", List.of(Map.of("parts", List.of(Map.of("text", prompt)))),
                    "generationConfig", Map.of("temperature", 0.1, "maxOutputTokens", 1024)
            );
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            String res = executeWithBackoff("Gemini", url, new HttpEntity<>(body, headers), true, prompt, jobId);
            if (res != null) return res;
        }

        String openAiKey = System.getenv("OPENAI_API_KEY");
        if (openAiKey != null && !openAiKey.isBlank()) {
            String url = "https://api.openai.com/v1/chat/completions";
            Map<String, Object> body = Map.of(
                    "model", "gpt-4o-mini",
                    "temperature", 0.1,
                    "max_tokens", 1024,
                    "messages", List.of(
                            Map.of("role", "system", "content", "Return concise valid JSON only. No prose."),
                            Map.of("role", "user", "content", prompt)
                    )
            );
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setBearerAuth(openAiKey);
            return executeWithBackoff("OpenAI", url, new HttpEntity<>(body, headers), false, prompt, jobId);
        }
        return null;
    }

    private String executeWithBackoff(String provider, String url, HttpEntity<Map<String, Object>> entity,
                                      boolean isGemini, String promptText, String jobId) {
        RestTemplate rt = buildFastRestTemplate();
        int maxAttempts = 3;
        long delayMs = 1000L;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                ResponseEntity<String> resp = rt.postForEntity(url, entity, String.class);
                if (resp.getBody() == null || resp.getBody().isBlank()) return null;
                JsonNode root = objectMapper.readTree(resp.getBody());
                JsonNode textNode = isGemini
                        ? root.path("candidates").path(0).path("content").path("parts").path(0).path("text")
                        : root.path("choices").path(0).path("message").path("content");
                String outputText = (!textNode.isMissingNode() && !textNode.asText().isBlank())
                        ? textNode.asText().trim() : null;

                // Record EXACT token usage from API metadata (fallback deterministically if omitted)
                recordLlmUsage(root, isGemini, promptText, outputText != null ? outputText : "", jobId);
                return outputText;
            } catch (org.springframework.web.client.HttpStatusCodeException ex) {
                int code = ex.getStatusCode().value();
                if (attempt == maxAttempts || (code != 429 && code < 500)) {
                    System.out.println("[LLM Resilience] " + provider + " returned HTTP " + code
                            + " on attempt " + attempt + "/" + maxAttempts + "; falling back cleanly.");
                    return null;
                }
                long waitMs = delayMs;
                if (code == 429 && ex.getResponseHeaders() != null) {
                    String retryAfter = ex.getResponseHeaders().getFirst("Retry-After");
                    if (retryAfter != null) {
                        try {
                            waitMs = Math.min(10000L, Long.parseLong(retryAfter.trim()) * 1000L);
                        } catch (NumberFormatException ignored) {}
                    }
                }
                System.out.println("[LLM Resilience] " + provider + " HTTP " + code + " — retrying in "
                        + waitMs + "ms (attempt " + attempt + "/" + maxAttempts + ")");
                sleepQuietly(waitMs);
                delayMs *= 2;
            } catch (Exception ex) {
                if (attempt == maxAttempts) {
                    System.out.println("[LLM Resilience] " + provider + " unreachable after "
                            + maxAttempts + " attempts (" + ex.getClass().getSimpleName() + "); falling back to static analysis.");
                    return null;
                }
                System.out.println("[LLM Resilience] " + provider + " transient error ("
                        + ex.getClass().getSimpleName() + ") — retrying in " + delayMs + "ms.");
                sleepQuietly(delayMs);
                delayMs *= 2;
            }
        }
        return null;
    }

    private void recordLlmUsage(JsonNode root, boolean isGemini, String promptText, String outputText, String jobId) {
        if (tokenUsageService == null) return;
        if (isGemini) {
            JsonNode meta = root.path("usageMetadata");
            long p = meta.path("promptTokenCount").asLong(0);
            long c = meta.path("candidatesTokenCount").asLong(0);
            long t = meta.path("totalTokenCount").asLong(0);
            if (p > 0 || c > 0 || t > 0) {
                tokenUsageService.record(jobId, p, c, t);
                return;
            }
        } else {
            JsonNode usage = root.path("usage");
            long p = usage.path("prompt_tokens").asLong(0);
            long c = usage.path("completion_tokens").asLong(0);
            long t = usage.path("total_tokens").asLong(0);
            if (p > 0 || c > 0 || t > 0) {
                tokenUsageService.record(jobId, p, c, t);
                return;
            }
        }
        // Deterministic fallback if API omitted usageMetadata/usage
        tokenUsageService.recordEstimate(jobId, promptText, outputText);
    }

    private void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private RestTemplate buildFastRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(25000);
        return new RestTemplate(factory);
    }
}
