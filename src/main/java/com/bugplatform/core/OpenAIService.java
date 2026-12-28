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
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public OpenAIService(TechStackDetectorService techStackDetectorService,
                         DeepRepositoryAnalyzerService deepAnalyzerService) {
        this.techStackDetectorService = techStackDetectorService;
        this.deepAnalyzerService = deepAnalyzerService;
    }

    // No-arg fallback constructor for any direct unit instantiation
    public OpenAIService() {
        this.techStackDetectorService = new TechStackDetectorService();
        this.deepAnalyzerService = new DeepRepositoryAnalyzerService();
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

    /**
     * Optionally enhances a summary/explanation using Gemini or OpenAI API if configured via
     * environment variables. Returns null cleanly if no API key is configured or the call fails.
     */
    public String synthesizeWithOptionalLLM(String prompt) {
        String geminiKey = System.getenv("GEMINI_API_KEY");
        if (geminiKey != null && !geminiKey.isBlank()) {
            try {
                RestTemplate rt = buildFastRestTemplate();
                String url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=" + geminiKey;
                Map<String, Object> body = Map.of(
                        "contents", List.of(Map.of("parts", List.of(Map.of("text", prompt))))
                );
                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);
                ResponseEntity<String> resp = rt.postForEntity(url, new HttpEntity<>(body, headers), String.class);
                JsonNode root = objectMapper.readTree(resp.getBody());
                JsonNode textNode = root.path("candidates").path(0).path("content").path("parts").path(0).path("text");
                if (!textNode.isMissingNode() && !textNode.asText().isBlank()) {
                    return textNode.asText().trim();
                }
            } catch (Exception ignored) {}
        }

        String openAiKey = System.getenv("OPENAI_API_KEY");
        if (openAiKey != null && !openAiKey.isBlank()) {
            try {
                RestTemplate rt = buildFastRestTemplate();
                String url = "https://api.openai.com/v1/chat/completions";
                Map<String, Object> body = Map.of(
                        "model", "gpt-4o-mini",
                        "temperature", 0.1,
                        "messages", List.of(
                                Map.of("role", "system", "content", "You are a senior principal security & software engineer. Be concise, concrete, and accurate."),
                                Map.of("role", "user", "content", prompt)
                        )
                );
                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);
                headers.setBearerAuth(openAiKey);
                ResponseEntity<String> resp = rt.postForEntity(url, new HttpEntity<>(body, headers), String.class);
                JsonNode root = objectMapper.readTree(resp.getBody());
                JsonNode textNode = root.path("choices").path(0).path("message").path("content");
                if (!textNode.isMissingNode() && !textNode.asText().isBlank()) {
                    return textNode.asText().trim();
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    private RestTemplate buildFastRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(4000);
        factory.setReadTimeout(12000);
        return new RestTemplate(factory);
    }
}
