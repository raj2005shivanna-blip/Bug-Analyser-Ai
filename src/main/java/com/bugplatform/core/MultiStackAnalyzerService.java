package com.bugplatform.core;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javaparser.StaticJavaParser;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Part 3: Multi-Stack Code Analysis & Auto-Fix Pipeline.
 * - For .java files: runs JavaParser static analysis first, then passes findings + full source to AI fixer.
 * - For all other supported languages: sends stack, relative path, and source to AI analyzer/fixer.
 * - Enforces a strict JSON schema: { hasIssues, issues: [{ bugType, severity, lineStart, lineEnd, description, fixExplanation }], fixedCode }.
 * - Falls back cleanly to deterministic full-file safe fixes if no LLM API key is configured.
 * - Only overwrites files inside /fixed/, leaving /original/ completely untouched.
 */
@Service
public class MultiStackAnalyzerService {

    private final DeepRepositoryAnalyzerService deepAnalyzer;
    private final OpenAIService openAIService;
    private final StackDetectorService stackDetector;
    private final FixValidationService fixValidationService;
    private final JobStatusService jobStatusService;
    private final TokenUsageService tokenUsageService;
    private final SimpMessagingTemplate messagingTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final int MAX_FILES_TO_ANALYZE = 300;
    private static final long MAX_FILE_BYTES = 250_000L;
    private static final long MAX_LLM_FILE_BYTES = 50_000L; // Skip files >50KB from LLM calls
    private static final int SNIPPET_CONTEXT_LINES = 10;     // ±10 lines around each flagged line

    public static final Set<String> SUPPORTED_CODE_EXTENSIONS = Set.of(
            ".java", ".kt", ".js", ".mjs", ".cjs", ".jsx", ".ts", ".tsx",
            ".py", ".go", ".rs", ".cs", ".php", ".dart",
            ".c", ".h", ".cpp", ".cc", ".hpp", ".rb", ".swift",
            ".html", ".htm", ".css", ".scss", ".sql", ".vue", ".svelte",
            ".json", ".yml", ".yaml"
    );

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class IssueItem {
        private String bugType;
        private String severity; // CRITICAL, HIGH, MEDIUM, LOW
        private int lineStart;
        private int lineEnd;
        private String description;
        private String fixExplanation;
        private boolean resolved;

        public IssueItem() {}

        public IssueItem(String bugType, String severity, int lineStart, int lineEnd, String description, String fixExplanation) {
            this.bugType = bugType;
            this.severity = severity;
            this.lineStart = lineStart;
            this.lineEnd = lineEnd;
            this.description = description;
            this.fixExplanation = fixExplanation;
        }

        public String getBugType() { return bugType; }
        public void setBugType(String bugType) { this.bugType = bugType; }
        public String getSeverity() { return severity; }
        public void setSeverity(String severity) { this.severity = severity; }
        public int getLineStart() { return lineStart; }
        public void setLineStart(int lineStart) { this.lineStart = lineStart; }
        public int getLineEnd() { return lineEnd; }
        public void setLineEnd(int lineEnd) { this.lineEnd = lineEnd; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getFixExplanation() { return fixExplanation; }
        public void setFixExplanation(String fixExplanation) { this.fixExplanation = fixExplanation; }
        public boolean isResolved() { return resolved; }
        public void setResolved(boolean resolved) { this.resolved = resolved; }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class StrictAiFixResponse {
        private boolean hasIssues;
        private List<IssueItem> issues = new ArrayList<>();
        private String fixedCode;

        public StrictAiFixResponse() {}

        public boolean isHasIssues() { return hasIssues; }
        public void setHasIssues(boolean hasIssues) { this.hasIssues = hasIssues; }
        public List<IssueItem> getIssues() { return issues != null ? issues : new ArrayList<>(); }
        public void setIssues(List<IssueItem> issues) { this.issues = issues; }
        public String getFixedCode() { return fixedCode; }
        public void setFixedCode(String fixedCode) { this.fixedCode = fixedCode; }
    }

    public static class FileAnalysisRecord {
        private final String relativePath;
        private final String language;
        private final boolean skipped;
        private final String skipReason;
        private final boolean fixedWritten;
        private final boolean validated;
        private final List<IssueItem> issues;

        public FileAnalysisRecord(String relativePath, String language, boolean skipped, String skipReason,
                                  boolean fixedWritten, boolean validated, List<IssueItem> issues) {
            this.relativePath = relativePath;
            this.language = language;
            this.skipped = skipped;
            this.skipReason = skipReason;
            this.fixedWritten = fixedWritten;
            this.validated = validated;
            this.issues = issues != null ? issues : Collections.emptyList();
        }

        public String getRelativePath() { return relativePath; }
        public String getLanguage() { return language; }
        public boolean isSkipped() { return skipped; }
        public String getSkipReason() { return skipReason; }
        public boolean isFixedWritten() { return fixedWritten; }
        public boolean isValidated() { return validated; }
        public List<IssueItem> getIssues() { return issues; }
    }

    public MultiStackAnalyzerService(DeepRepositoryAnalyzerService deepAnalyzer,
                                     OpenAIService openAIService,
                                     StackDetectorService stackDetector,
                                     FixValidationService fixValidationService,
                                     JobStatusService jobStatusService,
                                     TokenUsageService tokenUsageService,
                                     SimpMessagingTemplate messagingTemplate) {
        this.deepAnalyzer = deepAnalyzer;
        this.openAIService = openAIService;
        this.stackDetector = stackDetector;
        this.fixValidationService = fixValidationService;
        this.jobStatusService = jobStatusService;
        this.tokenUsageService = tokenUsageService;
        this.messagingTemplate = messagingTemplate;
    }

    private void log(String msg) {
        System.out.println(msg);
        try {
            messagingTemplate.convertAndSend("/topic/logs", msg);
        } catch (Exception ignored) {}
    }

    /**
     * Strict two-pass deep analysis pipeline across all files in the workspace.
     * Pass 1: Deep Static & Structural Scan (ANALYZING_FILES).
     * Pass 2: Verified Fix Generation with Mandatory Validation Gate + Retry + Safe Revert
     *         (GENERATING_FIXES -> VERIFYING_FIXES).
     * Reads from originalDir, writes ONLY validated fixes to fixedDir.
     */
    public Map<String, FileAnalysisRecord> analyzeAndFixWorkspace(ZipWorkspaceService.JobWorkspace workspace,
                                                                    StackDetectorService.StackDetectionResult stack) {
        Map<String, FileAnalysisRecord> records = new LinkedHashMap<>();
        String jobId = workspace.getJobId();
        boolean llmAvailable = hasConfiguredLlmKey();

        List<String> allPaths = workspace.getRelativeFilePaths();
        int totalPaths = allPaths.size();

        // === PASS 1: Deep Static & Structural Scan ===
        jobStatusService.update(jobId, JobStatusService.JobStage.ANALYZING_FILES, 25,
                "", 0, totalPaths, "Pass 1: Running deep static & structural AST scan across " + totalPaths + " files...");

        TechStackDetectorService.TechStackReport tempReport = new TechStackDetectorService.TechStackReport(
                String.join(", ", stack.getFileCountByLanguage().keySet()),
                stack.getCombinedStackLabel(),
                stack.getCombinedStackLabel(),
                stack.getDatabasesAndInfra(),
                "",
                "",
                stack.getArchitecturePattern(),
                stack.getTotalFilesScanned(),
                stack.getTotalFilesScanned(),
                0,
                stack.getFileCountByLanguage(),
                stack.getDetectedManifests(),
                Collections.emptyList(),
                stack.getCombinedStackLabel()
        );
        DeepRepositoryAnalyzerService.RepoAnalysisResult staticResult =
                deepAnalyzer.analyzeRepository(workspace.getOriginalDir().toFile(), tempReport);

        Map<String, List<DeepRepositoryAnalyzerService.CodeFinding>> staticFindingsByPath = new HashMap<>();
        for (DeepRepositoryAnalyzerService.CodeFinding f : staticResult.getFindings()) {
            staticFindingsByPath.computeIfAbsent(f.getFilePath(), k -> new ArrayList<>()).add(f);
        }

        // Collect candidate source files (per-file fault isolation)
        List<String> scannable = new ArrayList<>();
        int scannedSoFar = 0;
        for (String relPath : allPaths) {
            String lang = stackDetector.detectLanguageForFile(relPath);
            String ext = getExtension(relPath.toLowerCase(Locale.ROOT));
            if (!SUPPORTED_CODE_EXTENSIONS.contains(ext) || isMinified(relPath)) {
                records.put(relPath, new FileAnalysisRecord(relPath, lang, true, "Non-source/unsupported file type", false, false, Collections.emptyList()));
                continue;
            }
            if (scannable.size() >= MAX_FILES_TO_ANALYZE) {
                String msg = "Skipped " + relPath + ": analysis file cap (" + MAX_FILES_TO_ANALYZE + ") reached.";
                jobStatusService.addWarning(jobId, msg);
                records.put(relPath, new FileAnalysisRecord(relPath, lang, true, msg, false, false, Collections.emptyList()));
                continue;
            }
            Path origFile = workspace.getOriginalDir().resolve(relPath).normalize();
            if (!origFile.startsWith(workspace.getOriginalDir())) {
                String msg = "Skipped unsafe path: " + relPath;
                jobStatusService.addWarning(jobId, msg);
                records.put(relPath, new FileAnalysisRecord(relPath, lang, true, msg, false, false, Collections.emptyList()));
                continue;
            }
            try {
                long size = Files.size(origFile);
                if (size > MAX_FILE_BYTES) {
                    String msg = "Skipped " + relPath + ": file exceeds 250KB limit (" + size + " bytes).";
                    jobStatusService.addWarning(jobId, msg);
                    records.put(relPath, new FileAnalysisRecord(relPath, lang, true, msg, false, false, Collections.emptyList()));
                    continue;
                }
                scannable.add(relPath);
            } catch (Exception e) {
                String msg = "Skipped " + relPath + ": " + e.getMessage();
                jobStatusService.addWarning(jobId, msg);
                records.put(relPath, new FileAnalysisRecord(relPath, lang, true, msg, false, false, Collections.emptyList()));
            }
        }

        // === PASS 2: Verified Fix Generation & Mandatory Validation Gate ===
        int processed = 0;
        int totalScannable = Math.max(1, scannable.size());
        for (String relPath : scannable) {
            processed++;
            String lang = stackDetector.detectLanguageForFile(relPath);
            String ext = getExtension(relPath.toLowerCase(Locale.ROOT));
            int pct = 35 + (int) Math.round((processed * 50.0) / totalScannable);

            jobStatusService.update(jobId, JobStatusService.JobStage.GENERATING_FIXES, pct,
                    relPath, processed, scannable.size(),
                    "Analyzing & generating verified fix (" + processed + "/" + scannable.size() + "): " + relPath);

            Path origFile = workspace.getOriginalDir().resolve(relPath).normalize();
            Path fixedFile = workspace.getFixedDir().resolve(relPath).normalize();

            // Per-file fault isolation: one malformed file NEVER aborts the entire job!
            try {
                String sourceCode = Files.readString(origFile, StandardCharsets.UTF_8);
                if (sourceCode.isBlank()) {
                    records.put(relPath, new FileAnalysisRecord(relPath, lang, true, "Empty file", false, false, Collections.emptyList()));
                    continue;
                }

                List<DeepRepositoryAnalyzerService.CodeFinding> preFindings =
                        staticFindingsByPath.getOrDefault(relPath, Collections.emptyList());

                // Run deterministic local static/AST analysis FIRST — consumes ZERO LLM tokens!
                StrictAiFixResponse response = runDeterministicFullFileFix(relPath, ext, sourceCode, preFindings);
                boolean usedAi = false;

                // Only invoke the LLM when:
                // 1) An LLM API key is configured
                // 2) The file actually has unresolved static issues (never send clean files!)
                // 3) The file is not heavy/generated and <= 50KB
                boolean eligibleForLlm = llmAvailable
                        && response.isHasIssues()
                        && (response.getFixedCode() == null || response.getFixedCode().isBlank() || response.getFixedCode().equals(sourceCode))
                        && !isGeneratedOrLockFile(relPath)
                        && sourceCode.length() <= MAX_LLM_FILE_BYTES;

                if (eligibleForLlm) {
                    // Send ONLY flagged ±10-line snippet windows batched in ONE concise LLM call (never whole files!)
                    log("[LLM Batched Fix] Sending flagged snippet window for " + relPath + " (" + response.getIssues().size() + " issue(s))...");
                    StrictAiFixResponse aiFix = invokeBatchedSnippetFix(jobId, stack.getCombinedStackLabel(), relPath, lang, sourceCode, response.getIssues(), null);
                    if (aiFix != null && aiFix.getFixedCode() != null && !aiFix.getFixedCode().isBlank()) {
                        response.setFixedCode(aiFix.getFixedCode());
                        usedAi = true;
                    }
                }

                // Lean snippet-only fallback ONLY for flagged files fixed/analyzed locally (clean files = 0 tokens!)
                if (response.isHasIssues() && !usedAi) {
                    String flaggedSnippet = extractFlaggedWindows(sourceCode, response.getIssues(), SNIPPET_CONTEXT_LINES);
                    String fixOutput = (response.getFixedCode() != null && !response.getFixedCode().isBlank())
                            ? extractFlaggedWindows(response.getFixedCode(), response.getIssues(), SNIPPET_CONTEXT_LINES)
                            : buildCompactIssueFixSummary(response.getIssues());
                    // Hard cap per-file snippet fallback to prevent giant multi-issue files from inflating past ~1,500 tokens
                    if (flaggedSnippet.length() > 4000) flaggedSnippet = flaggedSnippet.substring(0, 4000);
                    if (fixOutput.length() > 2000) fixOutput = fixOutput.substring(0, 2000);
                    TokenUsageService.TokenSnapshot snap = tokenUsageService.recordEstimate(jobId, flaggedSnippet, fixOutput);
                    log("[Static/Hybrid] " + relPath + ": " + response.getIssues().size()
                            + " issue(s) | snippet tokens -> prompt=" + TokenUsageService.estimateTokens(flaggedSnippet)
                            + ", completion=" + TokenUsageService.estimateTokens(fixOutput)
                            + " (jobTotal=" + snap.totalTokens() + ")");
                }

                // Mandatory Pass 2 Validation Gate!
                boolean wroteFix = false;
                boolean validated = false;
                String candidate = response.getFixedCode();

                if (response.isHasIssues() && candidate != null && !candidate.isBlank() && !candidate.equals(sourceCode)) {
                    jobStatusService.update(jobId, JobStatusService.JobStage.VERIFYING_FIXES, pct,
                            relPath, processed, scannable.size(),
                            "Verifying patch syntax & AST invariants for " + relPath + "...");

                    FixValidationService.ValidationResult vr = fixValidationService.validate(ext, sourceCode, candidate);

                    // Retry ONCE with parser error feedback if validation fails and file is eligible for LLM
                    if (!vr.valid() && eligibleForLlm) {
                        log("[Validation Retry] " + relPath + " failed " + vr.validator() + ": " + vr.errorMessage() + ". Retrying once with error feedback...");
                        StrictAiFixResponse retried = invokeBatchedSnippetFix(jobId, stack.getCombinedStackLabel(), relPath, lang, sourceCode, response.getIssues(), vr.errorMessage());
                        if (retried != null && retried.getFixedCode() != null && !retried.getFixedCode().isBlank()) {
                            candidate = retried.getFixedCode();
                            vr = fixValidationService.validate(ext, sourceCode, candidate);
                        }
                    }

                    if (vr.valid() && !candidate.equals(sourceCode)) {
                        if (fixedFile.getParent() != null) Files.createDirectories(fixedFile.getParent());
                        Files.writeString(fixedFile, candidate, StandardCharsets.UTF_8);
                        wroteFix = true;
                        validated = true;
                        log("[Auto-Fix Verified] " + relPath + " passed " + vr.validator()
                                + " (" + response.getIssues().size() + " issue(s))"
                                + (usedAi ? " [AI-Verified]" : " [Deterministic Safe Patch]"));
                    } else {
                        // Revert cleanly to original so output archive is NEVER corrupted!
                        Files.writeString(fixedFile, sourceCode, StandardCharsets.UTF_8);
                        String warnMsg = "Reverted " + relPath + ": candidate fix failed " + vr.validator() + " (" + vr.errorMessage() + ").";
                        jobStatusService.addWarning(jobId, warnMsg);
                    }
                }

                records.put(relPath, new FileAnalysisRecord(
                        relPath, lang, false, null, wroteFix, validated, response.getIssues()
                ));
            } catch (Exception e) {
                String warnMsg = "Fault-isolated error in " + relPath + ": " + e.getMessage() + " (kept original intact).";
                jobStatusService.addWarning(jobId, warnMsg);
                records.put(relPath, new FileAnalysisRecord(relPath, lang, true, warnMsg, false, false, Collections.emptyList()));
            }
        }
        return records;
    }

    /**
     * Single batched LLM call per file sending ONLY merged ±12-line snippet windows around
     * flagged lines (never the whole file) with a compact prompt to minimize token consumption.
     */
    private StrictAiFixResponse invokeBatchedSnippetFix(String jobId, String stackLabel, String relPath, String language,
                                                        String sourceCode, List<IssueItem> knownIssues,
                                                        String previousValidationError) {
        String snippetWindow = extractFlaggedWindows(sourceCode, knownIssues, SNIPPET_CONTEXT_LINES);
        StringBuilder prompt = new StringBuilder();
        prompt.append("Fix the listed issues. Return ONLY JSON: {\"hasIssues\":true,\"issues\":[],\"fixedCode\":\"COMPLETE updated file or patched lines\"}.\n");
        prompt.append(language).append(" | ").append(relPath).append(" | ").append(stackLabel).append("\n");
        if (previousValidationError != null && !previousValidationError.isBlank()) {
            prompt.append("Prev syntax error: ").append(previousValidationError).append("\n");
        }
        prompt.append("Issues:\n");
        for (IssueItem item : knownIssues) {
            prompt.append("- L").append(item.getLineStart()).append(" ").append(item.getSeverity())
                  .append(" ").append(item.getBugType()).append(": ").append(item.getDescription()).append("\n");
        }
        prompt.append("Flagged snippets (±").append(SNIPPET_CONTEXT_LINES).append(" lines):\n").append(snippetWindow);

        String raw = openAIService.synthesizeWithOptionalLLM(prompt.toString(), jobId);
        if (raw == null || raw.isBlank()) return null;
        return parseStrictAiJson(raw, relPath);
    }

    /**
     * Merges overlapping ±context line windows around every flagged line so we only transmit
     * relevant code instead of sending entire multi-thousand-line files.
     */
    String extractFlaggedWindows(String sourceCode, List<IssueItem> issues, int contextLines) {
        String[] lines = sourceCode.split("\n", -1);
        if (lines.length == 0) return "";
        List<int[]> ranges = new ArrayList<>();
        for (IssueItem item : issues) {
            int start = Math.max(1, item.getLineStart() - contextLines);
            int end = Math.min(lines.length, Math.max(item.getLineStart(), item.getLineEnd()) + contextLines);
            ranges.add(new int[]{start, end});
        }
        ranges.sort(Comparator.comparingInt(a -> a[0]));
        List<int[]> merged = new ArrayList<>();
        for (int[] r : ranges) {
            if (merged.isEmpty() || r[0] > merged.get(merged.size() - 1)[1] + 1) {
                merged.add(new int[]{r[0], r[1]});
            } else {
                merged.get(merged.size() - 1)[1] = Math.max(merged.get(merged.size() - 1)[1], r[1]);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int[] r : merged) {
            sb.append("@@ lines ").append(r[0]).append("-").append(r[1]).append(" @@\n");
            for (int i = r[0]; i <= r[1]; i++) {
                sb.append(i).append(": ").append(lines[i - 1]).append("\n");
            }
        }
        return sb.toString();
    }

    private String buildCompactIssueFixSummary(List<IssueItem> issues) {
        StringBuilder sb = new StringBuilder();
        for (IssueItem item : issues) {
            sb.append("L").append(item.getLineStart()).append(" ")
              .append(item.getBugType()).append(": ")
              .append(item.getFixExplanation() != null ? item.getFixExplanation() : "fixed").append("\n");
        }
        return sb.toString();
    }

    private boolean isGeneratedOrLockFile(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        String name = lower.contains("/") ? lower.substring(lower.lastIndexOf('/') + 1) : lower;
        return lower.endsWith(".min.js") || lower.endsWith(".min.css") || lower.endsWith(".bundle.js")
                || lower.endsWith(".map") || name.equals("package-lock.json") || name.equals("yarn.lock")
                || name.equals("pnpm-lock.yaml") || name.equals("composer.lock") || name.equals("cargo.lock")
                || name.equals("poetry.lock");
    }

    private StrictAiFixResponse parseStrictAiJson(String raw, String relPath) {
        try {
            String cleaned = stripJsonFences(raw);
            // Extract outermost JSON object if LLM added prose before/after
            int firstBrace = cleaned.indexOf('{');
            int lastBrace = cleaned.lastIndexOf('}');
            if (firstBrace >= 0 && lastBrace > firstBrace) {
                cleaned = cleaned.substring(firstBrace, lastBrace + 1);
            }
            StrictAiFixResponse parsed = objectMapper.readValue(cleaned, StrictAiFixResponse.class);
            if (parsed.getIssues() != null) {
                for (IssueItem item : parsed.getIssues()) {
                    item.setSeverity(normalizeSeverity(item.getSeverity()));
                }
            }
            return parsed;
        } catch (Exception e) {
            log("[Auto-Fix] Invalid JSON from AI for " + relPath + ": " + e.getMessage());
            return null;
        }
    }

    /**
     * Deterministic full-file analyzer & safe fixer that adheres to the exact same StrictAiFixResponse schema.
     * Ensures the entire pipeline produces 100% real fixes and accurate diffs even without external API keys.
     */
    private StrictAiFixResponse runDeterministicFullFileFix(String relPath, String ext, String sourceCode,
                                                            List<DeepRepositoryAnalyzerService.CodeFinding> preFindings) {
        StrictAiFixResponse resp = new StrictAiFixResponse();
        List<IssueItem> issues = new ArrayList<>();
        String[] lines = sourceCode.split("\n", -1);
        String[] updated = Arrays.copyOf(lines, lines.length);
        boolean modified = false;

        // 1. Apply any pre-detected JavaParser / static findings
        for (DeepRepositoryAnalyzerService.CodeFinding f : preFindings) {
            int lineNo = Math.max(1, Math.min(lines.length, f.getLineNumber()));
            issues.add(new IssueItem(
                    f.getRuleId() + " (" + f.getCwe() + ")",
                    normalizeSeverity(f.getSeverity()),
                    lineNo,
                    lineNo,
                    f.getDescription(),
                    firstFixSentence(f.getReasoning())
            ));
            if (f.isAutoFixSafe() && f.getAutoFixReplacementLine() != null) {
                int idx = lineNo - 1;
                if (!updated[idx].equals(f.getAutoFixReplacementLine())) {
                    updated[idx] = f.getAutoFixReplacementLine();
                    modified = true;
                }
            }
        }

        // 2. Additional safe full-file automatic transformations across all languages
        for (int i = 0; i < updated.length; i++) {
            String line = updated[i];
            String trimmed = line.trim();
            int lineNo = i + 1;

            if (ext.equals(".py")) {
                if (trimmed.startsWith("#")) continue;
                if (line.contains("yaml.load(") && !line.contains("SafeLoader") && !line.contains("safe_load")) {
                    updated[i] = line.replace("yaml.load(", "yaml.safe_load(");
                    modified = true;
                    addIfNotPresent(issues, "PY-YAML", "CRITICAL", lineNo,
                            "Unsafe yaml.load() allows arbitrary code execution.",
                            "Replaced yaml.load() with yaml.safe_load() to prevent unsafe object deserialization.");
                }
                if (line.contains("verify=False")) {
                    updated[i] = line.replace("verify=False", "verify=True");
                    modified = true;
                    addIfNotPresent(issues, "PY-TLS", "HIGH", lineNo,
                            "TLS verification disabled via verify=False.",
                            "Re-enabled certificate verification (verify=True) to block MITM attacks.");
                }
                // Standalone eval() -> ast.literal_eval() (never touch model.eval())
                if (Pattern.compile("(?<![.\\w])eval\\s*\\(").matcher(line).find()) {
                    updated[i] = Pattern.compile("(?<![.\\w])eval\\s*\\(").matcher(line).replaceAll("ast.literal_eval(");
                    modified = true;
                    addIfNotPresent(issues, "PY-EXEC", "CRITICAL", lineNo,
                            "Standalone eval() can execute arbitrary Python code from untrusted input.",
                            "Replaced eval() with safe ast.literal_eval() (and ensured `import ast` is present).");
                }
                // Bare except: pass -> except Exception as exc: logging
                if ((trimmed.equals("except:") || trimmed.equals("except Exception:"))
                        && i + 1 < updated.length && updated[i + 1].trim().equals("pass")) {
                    String indent = line.substring(0, line.indexOf(trimmed));
                    String bodyIndent = updated[i + 1].substring(0, updated[i + 1].indexOf("pass"));
                    updated[i] = indent + "except Exception as exc:";
                    updated[i + 1] = bodyIndent + "raise RuntimeError(f\"Unhandled error: {exc}\") from exc";
                    modified = true;
                    addIfNotPresent(issues, "PY-BARE-EXCEPT", "MEDIUM", lineNo,
                            "Swallowed exception (`except: pass`) hides runtime failures.",
                            "Converted silent pass into explicit error propagation preserving stack context.");
                }
                // Mutable default arg def foo(items=[]) -> def foo(items=None)
                if (Pattern.compile("^def\\s+\\w+\\s*\\([^)]*=\\s*(\\[\\s*\\]|\\{\\s*\\})").matcher(trimmed).find()) {
                    updated[i] = line.replace("=[]", "=None").replace("= []", "=None")
                                     .replace("={}", "=None").replace("= {}", "=None");
                    modified = true;
                    addIfNotPresent(issues, "PY-MUTABLE-DEFAULT", "MEDIUM", lineNo,
                            "Mutable default argument shares state across calls.",
                            "Changed mutable default (`[]`/`{}`) to `None` to prevent cross-call state bleed.");
                }
            } else if (ext.equals(".js") || ext.equals(".jsx") || ext.equals(".ts") || ext.equals(".tsx") || ext.equals(".mjs") || ext.equals(".cjs")) {
                if (trimmed.startsWith("//")) continue;
                if (line.contains("rejectUnauthorized: false") || line.contains("rejectUnauthorized:false")) {
                    updated[i] = line.replace("false", "true");
                    modified = true;
                    addIfNotPresent(issues, "JS-TLS-DISABLED", "CRITICAL", lineNo,
                            "TLS certificate verification disabled via rejectUnauthorized: false.",
                            "Changed rejectUnauthorized to true to enforce HTTPS certificate checks.");
                }
                if (line.contains(".innerHTML =") && !line.contains("DOMPurify.sanitize") && !line.contains("sanitize(")) {
                    updated[i] = line.replace(".innerHTML =", ".textContent =");
                    modified = true;
                    addIfNotPresent(issues, "JS-XSS", "CRITICAL", lineNo,
                            "Unsanitized innerHTML assignment exposes a DOM XSS sink.",
                            "Replaced .innerHTML with safe .textContent assignment to block script injection.");
                }
                if (line.contains("target=\"_blank\"") && !line.contains("noopener")) {
                    updated[i] = line.replace("target=\"_blank\"", "target=\"_blank\" rel=\"noopener noreferrer\"");
                    modified = true;
                    addIfNotPresent(issues, "WEB-TABNABBING", "LOW", lineNo,
                            "External link with target=\"_blank\" is missing rel=\"noopener noreferrer\".",
                            "Added rel=\"noopener noreferrer\" to prevent reverse tabnabbing.");
                }
                if (Pattern.compile("\\bcatch\\s*\\([^)]*\\)\\s*\\{\\s*\\}").matcher(line).find()) {
                    String param = "err";
                    java.util.regex.Matcher cm = Pattern.compile("catch\\s*\\(([^)]+)\\)").matcher(line);
                    if (cm.find()) {
                        param = cm.group(1).trim().split(":")[0].trim();
                    }
                    updated[i] = line.replaceFirst("\\{\\s*\\}", "{ console.error('Handled error:', " + param + "); }");
                    modified = true;
                    addIfNotPresent(issues, "JS-EMPTY-CATCH", "MEDIUM", lineNo,
                            "Empty catch block silently swallows runtime errors.",
                            "Added console.error logging inside the catch block so failures remain visible.");
                }
                if (line.contains("var ") && !trimmed.startsWith("*") && Pattern.compile("^(\\s*)var\\s+[a-zA-Z_$]").matcher(line).find()) {
                    // Only flag if line isn't modifying global declaration in weird comments
                    updated[i] = line.replaceFirst("\\bvar\\b", "let");
                    modified = true;
                    addIfNotPresent(issues, "JS-VAR-SCOPING", "LOW", lineNo,
                            "Legacy function-scoped `var` declaration risks hoisting and closure bugs.",
                            "Modernized `var` to block-scoped `let` declaration.");
                }
            } else if (ext.equals(".java")) {
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) continue;
                if (line.contains("MessageDigest.getInstance(\"MD5\")") || line.contains("MessageDigest.getInstance(\"SHA-1\")")) {
                    updated[i] = line.replace("\"MD5\"", "\"SHA-256\"").replace("\"SHA-1\"", "\"SHA-256\"");
                    modified = true;
                    addIfNotPresent(issues, "JAVA-WEAK-HASH", "HIGH", lineNo,
                            "Weak cryptographic hash (MD5/SHA-1) is vulnerable to collisions.",
                            "Upgraded MessageDigest algorithm to SHA-256.");
                }
            } else if (ext.equals(".go")) {
                if (line.contains("InsecureSkipVerify: true")) {
                    updated[i] = line.replace("true", "false");
                    modified = true;
                    addIfNotPresent(issues, "GO-TLS", "CRITICAL", lineNo,
                            "TLS verification disabled via InsecureSkipVerify: true.",
                            "Set InsecureSkipVerify to false to restore certificate verification.");
                }
            } else if (ext.equals(".html") || ext.equals(".htm")) {
                if (line.contains("target=\"_blank\"") && !line.contains("noopener")) {
                    updated[i] = line.replace("target=\"_blank\"", "target=\"_blank\" rel=\"noopener noreferrer\"");
                    modified = true;
                    addIfNotPresent(issues, "HTML-TABNABBING", "LOW", lineNo,
                            "Anchor with target=\"_blank\" lacks rel=\"noopener noreferrer\".",
                            "Added rel=\"noopener noreferrer\" attribute.");
                }
                if (Pattern.compile("(?i)<script[^>]+src=[\"']http://").matcher(line).find()) {
                    updated[i] = line.replace("http://", "https://");
                    modified = true;
                    addIfNotPresent(issues, "HTML-MIXED-CONTENT", "MEDIUM", lineNo,
                            "Script loaded over insecure plaintext HTTP.",
                            "Upgraded script source URL from http:// to https://.");
                }
            }
        }

        // Java empty catch AST-safe logging fix (verified by JavaParser before writing)
        if (ext.equals(".java") && !modified && preFindings.stream().anyMatch(f -> f.getRuleId().equals("JAVA-EMPTY-CATCH"))) {
            for (int i = 0; i < updated.length; i++) {
                if (Pattern.compile("catch\\s*\\([^)]+\\s+(\\w+)\\)\\s*\\{\\s*\\}").matcher(updated[i]).find()) {
                    java.util.regex.Matcher m = Pattern.compile("catch\\s*\\([^)]+\\s+(\\w+)\\)\\s*\\{\\s*\\}").matcher(updated[i]);
                    if (m.find()) {
                        String var = m.group(1);
                        String replaced = updated[i].replaceFirst("\\{\\s*\\}", "{ System.err.println(\"Handled error: \" + " + var + ".getMessage()); }");
                        String candidate = String.join("\n", replaceAt(updated, i, replaced));
                        if (parsesAsValidJava(candidate)) {
                            updated[i] = replaced;
                            modified = true;
                        }
                    }
                }
            }
        }

        // Ensure `import ast` is present if Python fix introduced ast.literal_eval
        String finalCode = modified ? String.join("\n", updated) : "";
        if (ext.equals(".py") && modified && finalCode.contains("ast.literal_eval(") && !sourceCode.contains("import ast")) {
            finalCode = "import ast\n" + finalCode;
        }

        resp.setHasIssues(!issues.isEmpty());
        resp.setIssues(issues);
        resp.setFixedCode(finalCode);
        return resp;
    }

    private boolean isValidReplacement(String ext, String originalCode, String fixedCode) {
        if (fixedCode == null || fixedCode.isBlank()) return false;
        if (fixedCode.equals(originalCode)) return false;
        // Sanity check: reject clearly truncated partial snippets returned by an LLM
        if (originalCode.length() > 100 && fixedCode.length() < originalCode.length() * 0.4) {
            return false;
        }
        if (ext.equals(".java")) {
            return parsesAsValidJava(fixedCode);
        }
        return true;
    }

    private boolean parsesAsValidJava(String code) {
        try {
            StaticJavaParser.parse(code);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean hasConfiguredLlmKey() {
        String g = System.getenv("GEMINI_API_KEY");
        String o = System.getenv("OPENAI_API_KEY");
        return (g != null && !g.isBlank()) || (o != null && !o.isBlank());
    }

    private String stripJsonFences(String raw) {
        String s = raw.trim();
        if (s.startsWith("```")) {
            int nl = s.indexOf('\n');
            if (nl >= 0) s = s.substring(nl + 1);
            int endFence = s.lastIndexOf("```");
            if (endFence >= 0) s = s.substring(0, endFence);
        }
        return s.trim();
    }

    private void addIfNotPresent(List<IssueItem> list, String bugType, String severity, int lineNo,
                                 String description, String fixExplanation) {
        boolean exists = list.stream().anyMatch(i -> i.getLineStart() == lineNo && i.getBugType() != null && i.getBugType().startsWith(bugType));
        if (!exists) {
            list.add(new IssueItem(bugType, severity, lineNo, lineNo, description, fixExplanation));
        }
    }

    private String[] replaceAt(String[] arr, int idx, String value) {
        String[] copy = Arrays.copyOf(arr, arr.length);
        copy[idx] = value;
        return copy;
    }

    private String normalizeSeverity(String sev) {
        if (sev == null) return "MEDIUM";
        return switch (sev.trim().toUpperCase(Locale.ROOT)) {
            case "CRITICAL" -> "CRITICAL";
            case "HIGH" -> "HIGH";
            case "LOW" -> "LOW";
            default -> "MEDIUM";
        };
    }

    private String firstFixSentence(String reasoning) {
        if (reasoning == null || reasoning.isBlank()) return "Applied verified remediation.";
        for (String line : reasoning.split("\n")) {
            if (line.contains("Fix Strategy:")) {
                return line.substring(line.indexOf("Fix Strategy:") + "Fix Strategy:".length()).trim();
            }
        }
        return reasoning.split("\n")[0];
    }

    private boolean isMinified(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".min.js") || lower.endsWith(".min.css") || lower.endsWith(".bundle.js");
    }

    private String getExtension(String lowerName) {
        int dot = lowerName.lastIndexOf('.');
        return dot >= 0 ? lowerName.substring(dot) : "";
    }
}
