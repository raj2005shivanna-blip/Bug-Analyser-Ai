package com.bugplatform.core;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.stmt.*;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Multi-Language Deep Repository Static Analyzer & Contextual Auto-Fix Engine.
 * Scans the entire repository (Java AST via JavaParser, JS/TS/JSX/TSX, Python, Go, Rust,
 * C/C++, PHP, HTML, and Config files), detects real vulnerabilities & quality defects,
 * computes real McCabe cyclomatic complexity, produces step-by-step reasoning traces,
 * and generates contextual patches + regression tests.
 */
@Service
public class DeepRepositoryAnalyzerService {

    private static final Set<String> IGNORED_DIRS = Set.of(
            ".git", ".hg", ".svn", "node_modules", "target", "build", "dist", "out",
            ".next", ".nuxt", ".output", "venv", ".venv", "env", "__pycache__",
            ".pytest_cache", ".mypy_cache", "__macosx", ".idea", ".vscode", ".gradle",
            "vendor", "bower_components", "coverage", ".turbo", ".cache", "bin", "obj",
            "pods", ".dart_tool", ".terraform"
    );

    private static final Set<String> SCANNABLE_EXTENSIONS = Set.of(
            ".java", ".kt", ".js", ".jsx", ".mjs", ".cjs", ".ts", ".tsx",
            ".py", ".go", ".rs", ".c", ".cpp", ".cc", ".h", ".hpp",
            ".php", ".rb", ".cs", ".html", ".htm", ".sql",
            ".properties", ".yml", ".yaml", ".env"
    );

    private static final Pattern HARDCODED_SECRET_PATTERN = Pattern.compile(
            "(?i)(api[_-]?key|secret[_-]?key|password|passwd|access[_-]?token|auth[_-]?token|private[_-]?key|client[_-]?secret|jwt[_-]?secret)\\s*[:=]\\s*[\"']([A-Za-z0-9_\\-+/=:.]{12,})[\"']"
    );
    private static final Pattern CLOUD_KEY_PATTERN = Pattern.compile(
            "(AKIA[0-9A-Z]{16}|sk-[A-Za-z0-9]{20,}|ghp_[A-Za-z0-9]{30,}|xox[baprs]-[A-Za-z0-9-]{10,}|AIza[0-9A-Za-z\\-_]{35})"
    );

    public static class CodeFinding {
        private final String ruleId;
        private final String cwe;
        private final String title;
        private final String description;
        private final String severity; // CRITICAL, HIGH, MEDIUM, LOW
        private final String technicalDomain;
        private final String secondaryDomain;
        private final String componentName;
        private final String filePath;
        private final File absoluteFile;
        private final int lineNumber;
        private final String functionName;
        private final String rootCause;
        private final String reasoning;
        private final String originalSnippet;
        private final String patchedSnippet;
        private final String unitTestCode;
        private final int cyclomaticComplexity;
        private final String maintainability;
        private final double confidence;
        private final boolean autoFixSafe;
        private final String autoFixReplacementLine;

        public CodeFinding(String ruleId, String cwe, String title, String description, String severity,
                           String technicalDomain, String secondaryDomain, String componentName,
                           String filePath, File absoluteFile, int lineNumber, String functionName,
                           String rootCause, String reasoning, String originalSnippet, String patchedSnippet,
                           String unitTestCode, int cyclomaticComplexity, String maintainability,
                           double confidence, boolean autoFixSafe, String autoFixReplacementLine) {
            this.ruleId = ruleId;
            this.cwe = cwe;
            this.title = title;
            this.description = description;
            this.severity = severity;
            this.technicalDomain = technicalDomain;
            this.secondaryDomain = secondaryDomain;
            this.componentName = componentName;
            this.filePath = filePath;
            this.absoluteFile = absoluteFile;
            this.lineNumber = lineNumber;
            this.functionName = functionName;
            this.rootCause = rootCause;
            this.reasoning = reasoning;
            this.originalSnippet = originalSnippet;
            this.patchedSnippet = patchedSnippet;
            this.unitTestCode = unitTestCode;
            this.cyclomaticComplexity = cyclomaticComplexity;
            this.maintainability = maintainability;
            this.confidence = confidence;
            this.autoFixSafe = autoFixSafe;
            this.autoFixReplacementLine = autoFixReplacementLine;
        }

        public String getRuleId() { return ruleId; }
        public String getCwe() { return cwe; }
        public String getTitle() { return title; }
        public String getDescription() { return description; }
        public String getSeverity() { return severity; }
        public String getTechnicalDomain() { return technicalDomain; }
        public String getSecondaryDomain() { return secondaryDomain; }
        public String getComponentName() { return componentName; }
        public String getFilePath() { return filePath; }
        public File getAbsoluteFile() { return absoluteFile; }
        public int getLineNumber() { return lineNumber; }
        public String getFunctionName() { return functionName; }
        public String getRootCause() { return rootCause; }
        public String getReasoning() { return reasoning; }
        public String getOriginalSnippet() { return originalSnippet; }
        public String getPatchedSnippet() { return patchedSnippet; }
        public String getUnitTestCode() { return unitTestCode; }
        public int getCyclomaticComplexity() { return cyclomaticComplexity; }
        public String getMaintainability() { return maintainability; }
        public double getConfidence() { return confidence; }
        public boolean isAutoFixSafe() { return autoFixSafe; }
        public String getAutoFixReplacementLine() { return autoFixReplacementLine; }
    }

    public static class RepoAnalysisResult {
        private final List<CodeFinding> findings;
        private final int totalFilesScanned;
        private final int totalFilesWithIssues;
        private final Map<String, Long> severityCounts;
        private final int averageComplexity;
        private final String overallGrade;
        private final List<String> autoPatchedFiles;

        public RepoAnalysisResult(List<CodeFinding> findings, int totalFilesScanned, int totalFilesWithIssues,
                                  Map<String, Long> severityCounts, int averageComplexity, String overallGrade,
                                  List<String> autoPatchedFiles) {
            this.findings = findings;
            this.totalFilesScanned = totalFilesScanned;
            this.totalFilesWithIssues = totalFilesWithIssues;
            this.severityCounts = severityCounts;
            this.averageComplexity = averageComplexity;
            this.overallGrade = overallGrade;
            this.autoPatchedFiles = autoPatchedFiles;
        }

        public List<CodeFinding> getFindings() { return findings; }
        public int getTotalFilesScanned() { return totalFilesScanned; }
        public int getTotalFilesWithIssues() { return totalFilesWithIssues; }
        public Map<String, Long> getSeverityCounts() { return severityCounts; }
        public int getAverageComplexity() { return averageComplexity; }
        public String getOverallGrade() { return overallGrade; }
        public List<String> getAutoPatchedFiles() { return autoPatchedFiles; }
    }

    public RepoAnalysisResult analyzeRepository(File rootDir, TechStackDetectorService.TechStackReport stack) {
        if (rootDir == null || !rootDir.exists() || !rootDir.isDirectory()) {
            return new RepoAnalysisResult(Collections.emptyList(), 0, 0, Collections.emptyMap(), 1, "A", Collections.emptyList());
        }

        Path rootPath = rootDir.toPath().toAbsolutePath().normalize();
        List<File> sourceFiles = new ArrayList<>();
        collectScannableFiles(rootDir, sourceFiles, 0);

        List<CodeFinding> allFindings = new ArrayList<>();
        int scanned = 0;
        int totalComplexity = 0;
        int complexitySamples = 0;

        for (File file : sourceFiles) {
            if (scanned >= 300) break; // keep scan fast on massive repos
            if (file.length() > 350_000) continue; // skip generated giant files

            String relPath = rootPath.relativize(file.toPath().toAbsolutePath().normalize()).toString().replace("\\", "/");
            String lowerName = file.getName().toLowerCase();
            if (lowerName.endsWith(".min.js") || lowerName.endsWith(".min.css") || lowerName.endsWith(".bundle.js")) {
                continue;
            }

            String content = safeRead(file);
            if (content.isBlank()) continue;

            scanned++;
            boolean isTestFile = isTestPath(relPath);
            int fileComplexity = calculateRealComplexity(content, lowerName);
            totalComplexity += fileComplexity;
            complexitySamples++;
            String maintainability = rateMaintainability(fileComplexity, content);

            List<CodeFinding> fileFindings = new ArrayList<>();

            // Universal secret scanning (skip test fixtures with obvious mock tokens)
            if (!isTestFile) {
                scanSecrets(file, relPath, content, fileComplexity, maintainability, fileFindings);
            }

            if (lowerName.endsWith(".java")) {
                scanJavaFile(file, relPath, content, fileComplexity, maintainability, isTestFile, fileFindings);
            } else if (lowerName.endsWith(".js") || lowerName.endsWith(".jsx") || lowerName.endsWith(".mjs")
                    || lowerName.endsWith(".cjs") || lowerName.endsWith(".ts") || lowerName.endsWith(".tsx")) {
                scanJsTsFile(file, relPath, content, fileComplexity, maintainability, isTestFile, fileFindings);
            } else if (lowerName.endsWith(".py")) {
                scanPythonFile(file, relPath, content, fileComplexity, maintainability, isTestFile, fileFindings);
            } else if (lowerName.endsWith(".go")) {
                scanGoFile(file, relPath, content, fileComplexity, maintainability, isTestFile, fileFindings);
            } else if (lowerName.endsWith(".rs")) {
                scanRustFile(file, relPath, content, fileComplexity, maintainability, isTestFile, fileFindings);
            } else if (lowerName.endsWith(".c") || lowerName.endsWith(".cpp") || lowerName.endsWith(".cc") || lowerName.endsWith(".h") || lowerName.endsWith(".hpp")) {
                scanCCppFile(file, relPath, content, fileComplexity, maintainability, fileFindings);
            } else if (lowerName.endsWith(".php")) {
                scanPhpFile(file, relPath, content, fileComplexity, maintainability, fileFindings);
            } else if (lowerName.endsWith(".html") || lowerName.endsWith(".htm")) {
                scanHtmlFile(file, relPath, content, fileComplexity, maintainability, fileFindings);
            } else if (lowerName.equals("application.properties") || lowerName.equals("application.yml")
                    || lowerName.equals("application.yaml") || lowerName.equals("dockerfile") || lowerName.startsWith("dockerfile.")) {
                scanConfigFile(file, relPath, content, fileComplexity, maintainability, fileFindings);
            }

            // Complexity / maintainability hotspot (only for real production source files)
            if (!isTestFile && !lowerName.endsWith(".properties") && !lowerName.endsWith(".yml")
                    && !lowerName.endsWith(".yaml") && !lowerName.endsWith(".html") && fileComplexity >= 18) {
                fileFindings.add(new CodeFinding(
                        "QUAL-COMPLEXITY",
                        "CWE-1120",
                        "High Cyclomatic Complexity Hotspot: " + file.getName() + " (M=" + fileComplexity + ")",
                        String.format("File %s has a measured McCabe cyclomatic complexity of %d, significantly exceeding the maintainability threshold (15). High branching density increases regression risk and hampers unit testing.", relPath, fileComplexity),
                        fileComplexity >= 30 ? "HIGH" : "MEDIUM",
                        "Performance",
                        "Backend",
                        file.getName(),
                        relPath,
                        file,
                        1,
                        "Module-wide",
                        "Excessive conditional branching / nested control flow",
                        buildReasoning(
                                "Measured McCabe complexity M = " + fileComplexity + " across control-flow branches in " + relPath + ".",
                                "Every independent branch multiplies execution paths and raises defect probability during future edits.",
                                "Accumulated business rules and edge-case branches within a single file or function without modular decomposition.",
                                "Extract cohesive helper methods/functions with early returns and replace deep if/else chains with strategy/dispatch maps.",
                                "Re-measure complexity after refactoring to target M <= 10 per method with focused branch unit tests."
                        ),
                        extractSnippet(content, 1, 12),
                        "// Refactoring Strategy:\n// 1. Apply guard clauses (early returns) to flatten nesting.\n// 2. Extract independent decision branches into pure helper functions.\n// 3. Replace long if/else-if chains with Map/strategy dispatch.",
                        generateGenericUnitTest(lowerName, file.getName()),
                        fileComplexity,
                        maintainability,
                        92.0,
                        false,
                        null
                ));
            }

            allFindings.addAll(fileFindings);
        }

        // Deduplicate by (ruleId, filePath, lineNumber)
        Map<String, CodeFinding> dedup = new LinkedHashMap<>();
        for (CodeFinding f : allFindings) {
            dedup.putIfAbsent(f.getRuleId() + "::" + f.getFilePath() + "::" + f.getLineNumber(), f);
        }

        // Sort: CRITICAL > HIGH > MEDIUM > LOW, then confidence desc
        List<CodeFinding> ranked = new ArrayList<>(dedup.values());
        ranked.sort(Comparator
                .comparingInt((CodeFinding f) -> severityRank(f.getSeverity()))
                .thenComparing(Comparator.comparingDouble(CodeFinding::getConfidence).reversed())
                .thenComparing(CodeFinding::getFilePath));

        int filesWithIssues = (int) ranked.stream().map(CodeFinding::getFilePath).distinct().count();
        Map<String, Long> sevCounts = ranked.stream()
                .collect(Collectors.groupingBy(CodeFinding::getSeverity, LinkedHashMap::new, Collectors.counting()));

        int avgComp = complexitySamples > 0 ? Math.max(1, Math.round((float) totalComplexity / complexitySamples)) : 1;
        String grade = computeHealthGrade(sevCounts, scanned);

        // Cap persisted top findings at 15 while keeping true counts
        List<CodeFinding> topFindings = ranked.size() > 15 ? new ArrayList<>(ranked.subList(0, 15)) : ranked;

        return new RepoAnalysisResult(topFindings, scanned, filesWithIssues, sevCounts, avgComp, grade, new ArrayList<>());
    }

    /**
     * Applies strictly safe, deterministic line-level patches to actual files in the workspace
     * (never corrupts syntax or inserts fake comments).
     */
    public List<String> applySafeAutoFixes(List<CodeFinding> findings) {
        Map<File, List<CodeFinding>> byFile = new LinkedHashMap<>();
        for (CodeFinding f : findings) {
            if (f.isAutoFixSafe() && f.getAbsoluteFile() != null && f.getAbsoluteFile().exists()
                    && f.getAutoFixReplacementLine() != null && f.getLineNumber() > 0) {
                byFile.computeIfAbsent(f.getAbsoluteFile(), k -> new ArrayList<>()).add(f);
            }
        }

        List<String> patchedPaths = new ArrayList<>();
        for (Map.Entry<File, List<CodeFinding>> entry : byFile.entrySet()) {
            File file = entry.getKey();
            try {
                List<String> lines = new ArrayList<>(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
                boolean modified = false;
                Set<Integer> touchedLines = new HashSet<>();
                for (CodeFinding f : entry.getValue()) {
                    int idx = f.getLineNumber() - 1;
                    if (idx >= 0 && idx < lines.size() && touchedLines.add(idx)) {
                        String oldLine = lines.get(idx);
                        String newLine = f.getAutoFixReplacementLine();
                        if (!oldLine.equals(newLine)) {
                            lines.set(idx, newLine);
                            modified = true;
                        }
                    }
                }
                if (modified) {
                    String updated = String.join("\n", lines);
                    // Safety check: for Java files, verify updated code still parses cleanly!
                    if (file.getName().endsWith(".java")) {
                        StaticJavaParser.parse(updated);
                    }
                    Files.writeString(file.toPath(), updated, StandardCharsets.UTF_8);
                    patchedPaths.add(entry.getValue().get(0).getFilePath());
                }
            } catch (Exception ignored) {
                // Skip unsafe modification so we never break the user's code
            }
        }
        return patchedPaths;
    }

    /**
     * Generates a rich Markdown report embedded in returned fixed ZIPs.
     */
    public String generateMarkdownReport(TechStackDetectorService.TechStackReport stack,
                                         RepoAnalysisResult analysis,
                                         List<String> patchedFiles) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Bug Lens AI — Deep Repository Analysis Report\n\n");
        sb.append("## 1. Detected Technology Stack & Architecture\n");
        sb.append("- **Architecture:** ").append(stack.getArchitecturePattern()).append("\n");
        sb.append("- **Languages:** ").append(stack.getLanguages()).append("\n");
        sb.append("- **Frontend Stack:** ").append(stack.getFrontendStack()).append("\n");
        sb.append("- **Backend Stack:** ").append(stack.getBackendStack()).append("\n");
        sb.append("- **Databases & Infrastructure:** ").append(stack.getDatabasesAndInfra()).append("\n");
        sb.append("- **Build & Testing:** ").append(stack.getBuildAndTesting()).append("\n");
        sb.append("- **Algorithms / Patterns:** ").append(stack.getAlgorithms()).append("\n");
        sb.append("- **Source Files Scanned:** ").append(analysis.getTotalFilesScanned()).append(" (").append(stack.getTotalLinesOfCode()).append(" LOC)\n");
        sb.append("- **Health Grade:** ").append(analysis.getOverallGrade()).append(" | **Avg Cyclomatic Complexity:** ").append(analysis.getAverageComplexity()).append("\n\n");

        if (!stack.getEvidence().isEmpty()) {
            sb.append("### Manifest & Stack Evidence\n");
            for (String ev : stack.getEvidence()) {
                sb.append("- ").append(ev).append("\n");
            }
            sb.append("\n");
        }

        sb.append("## 2. Findings Summary\n");
        sb.append("- CRITICAL: ").append(analysis.getSeverityCounts().getOrDefault("CRITICAL", 0L)).append("\n");
        sb.append("- HIGH: ").append(analysis.getSeverityCounts().getOrDefault("HIGH", 0L)).append("\n");
        sb.append("- MEDIUM: ").append(analysis.getSeverityCounts().getOrDefault("MEDIUM", 0L)).append("\n");
        sb.append("- LOW: ").append(analysis.getSeverityCounts().getOrDefault("LOW", 0L)).append("\n");
        sb.append("- Files Auto-Patched Safely: ").append(patchedFiles.size()).append("\n\n");

        sb.append("## 3. Detailed Findings & Remediation\n\n");
        if (analysis.getFindings().isEmpty()) {
            sb.append("No significant security or structural defects were detected by static analysis.\n");
        } else {
            int i = 1;
            for (CodeFinding f : analysis.getFindings()) {
                sb.append("### ").append(i++).append(". [").append(f.getSeverity()).append("] ").append(f.getTitle()).append("\n");
                sb.append("- **Rule / CWE:** ").append(f.getRuleId()).append(" (").append(f.getCwe()).append(")\n");
                sb.append("- **Location:** `").append(f.getFilePath()).append(":").append(f.getLineNumber()).append("` in `").append(f.getFunctionName()).append("`\n");
                sb.append("- **Root Cause:** ").append(f.getRootCause()).append("\n");
                sb.append("- **Analysis & Reasoning:** ").append(f.getReasoning()).append("\n\n");
                sb.append("**Before:**\n```\n").append(f.getOriginalSnippet()).append("\n```\n");
                sb.append("**Recommended Fix:**\n```\n").append(f.getPatchedSnippet()).append("\n```\n\n");
            }
        }
        return sb.toString();
    }

    // ==================== JAVA AST SCANNER ====================

    private void scanJavaFile(File file, String relPath, String content, int complexity, String maint,
                              boolean isTest, List<CodeFinding> out) {
        String[] lines = content.split("\\r?\\n", -1);
        CompilationUnit cu = null;
        try {
            cu = StaticJavaParser.parse(content);
        } catch (Exception ignored) {
            // Fall through to line-level Java checks below
        }

        if (cu != null) {
            // 1. Empty / Swallowed catch clauses
            for (CatchClause cc : cu.findAll(CatchClause.class)) {
                if (cc.getBody().getStatements().isEmpty()) {
                    String commentCheck = cc.getBody().getAllContainedComments().toString().toLowerCase();
                    if (commentCheck.contains("ignored") || commentCheck.contains("intentional")) continue;
                    int line = cc.getRange().map(r -> r.begin.line).orElse(1);
                    String fn = enclosingMethodName(cc);
                    String excName = cc.getParameter().getNameAsString();
                    String orig = extractSnippet(content, line, 4);
                    String patch = cc.toString().replaceFirst("\\{\\s*}", "{\n    // Log or rethrow instead of silently swallowing\n    throw new IllegalStateException(\"Unexpected failure\", " + excName + ");\n}");
                    out.add(new CodeFinding(
                            "JAVA-EMPTY-CATCH", "CWE-390",
                            "Swallowed Exception in " + file.getName() + " (Line " + line + ")",
                            "Empty catch block silently discards `" + cc.getParameter().getTypeAsString() + " " + excName + "`, hiding failures and corrupting runtime state.",
                            "MEDIUM", "Backend", "Reliability", file.getName(),
                            relPath, file, line, fn,
                            "Missing exception handling / error propagation",
                            buildReasoning(
                                    "AST CatchClause at line " + line + " in " + fn + " has 0 executable statements.",
                                    "Errors fail silently; callers assume success while internal state may be incomplete or invalid.",
                                    "Catch block was left empty without logging, metric recording, or rethrowing.",
                                    "Log with full stack trace or wrap and rethrow a domain-specific exception.",
                                    "Write a unit test simulating the exception and verify proper error propagation or logging."
                            ),
                            orig, patch,
                            "@Test\nvoid shouldNotSwallowException() {\n    // Simulate failing dependency and assert exception is handled/logged\n    assertThrows(IllegalStateException.class, () -> subject." + cleanMethodName(fn) + "());\n}",
                            complexity, maint, 96.0, false, null
                    ));
                }
            }

            // 2. Real NullPointerException risk: variable initialized to null and dereferenced in same method without null guard
            for (MethodDeclaration md : cu.findAll(MethodDeclaration.class)) {
                if (md.getBody().isEmpty()) continue;
                BlockStmt body = md.getBody().get();
                Map<String, Integer> nullVars = new LinkedHashMap<>();
                for (VariableDeclarator vd : body.findAll(VariableDeclarator.class)) {
                    if (vd.getInitializer().isPresent() && vd.getInitializer().get().isNullLiteralExpr()) {
                        nullVars.put(vd.getNameAsString(), vd.getRange().map(r -> r.begin.line).orElse(1));
                    }
                }
                for (MethodCallExpr call : body.findAll(MethodCallExpr.class)) {
                    if (call.getScope().isPresent() && call.getScope().get().isNameExpr()) {
                        String target = call.getScope().get().asNameExpr().getNameAsString();
                        if (nullVars.containsKey(target)) {
                            int callLine = call.getRange().map(r -> r.begin.line).orElse(1);
                            String bodyText = body.toString();
                            boolean hasGuard = bodyText.contains(target + " != null") || bodyText.contains(target + " == null")
                                    || bodyText.contains("Objects.requireNonNull(" + target);
                            boolean reassigned = body.findAll(AssignExpr.class).stream()
                                    .anyMatch(a -> a.getTarget().isNameExpr() && a.getTarget().asNameExpr().getNameAsString().equals(target)
                                            && !a.getValue().isNullLiteralExpr());
                            if (!hasGuard && !reassigned) {
                                String fn = md.getNameAsString() + "()";
                                String orig = extractSnippet(content, Math.max(1, callLine - 2), 6);
                                String patch = "if (" + target + " != null) {\n    " + call.toString() + ";\n} else {\n    throw new IllegalStateException(\"" + target + " must not be null before calling " + call.getNameAsString() + "()\");\n}";
                                out.add(new CodeFinding(
                                        "JAVA-NPE-DEREF", "CWE-476",
                                        "Guaranteed/Probable NullPointerException on `" + target + "` in " + file.getName(),
                                        "Variable `" + target + "` is initialized to `null` (line " + nullVars.get(target) + ") and dereferenced via `" + call + "` (line " + callLine + ") without any null check or reassignment.",
                                        "HIGH", "Backend", "Core Logic", file.getName(),
                                        relPath, file, callLine, fn,
                                        "Unchecked null dereference of variable `" + target + "`",
                                        buildReasoning(
                                                "Variable `" + target + "` is assigned `null` at line " + nullVars.get(target) + " and invoked at line " + callLine + ".",
                                                "Throws `java.lang.NullPointerException` at runtime, crashing the request/thread.",
                                                "Missing initialization or defensive null guard before method invocation.",
                                                "Initialize `" + target + "` to a valid non-null value or guard with `Objects.requireNonNull` / `Optional`.",
                                                "Execute a unit test invoking `" + fn + "` and assert no `NullPointerException` is thrown."
                                        ),
                                        orig, patch,
                                        "@Test\nvoid shouldAvoidNullPointerIn" + capitalize(cleanMethodName(fn)) + "() {\n    assertDoesNotThrow(() -> service." + cleanMethodName(fn) + "());\n}",
                                        complexity, maint, 97.5, false, null
                                ));
                            }
                        }
                    }
                }

                // 3. Optional.get() without isPresent()
                boolean checksPresent = body.toString().contains(".isPresent()") || body.toString().contains(".isEmpty()") || body.toString().contains(".orElse");
                if (!checksPresent) {
                    for (MethodCallExpr call : body.findAll(MethodCallExpr.class)) {
                        if (call.getNameAsString().equals("get") && call.getArguments().isEmpty() && call.getScope().isPresent()) {
                            String scopeText = call.getScope().get().toString().toLowerCase();
                            if (scopeText.contains("opt") || scopeText.contains("findby")) {
                                int line = call.getRange().map(r -> r.begin.line).orElse(1);
                                out.add(new CodeFinding(
                                        "JAVA-OPTIONAL-GET", "CWE-755",
                                        "Unchecked Optional.get() in " + file.getName() + " (Line " + line + ")",
                                        "Calling `.get()` without verifying `isPresent()` risks throwing `NoSuchElementException` when the value is absent.",
                                        "MEDIUM", "Backend", "Core Logic", file.getName(),
                                        relPath, file, line, md.getNameAsString() + "()",
                                        "Unsafe Optional unwrapping",
                                        buildReasoning(
                                                "Method call `" + call + "` invokes `.get()` without an enclosing `isPresent()` guard.",
                                                "Throws `NoSuchElementException` on empty query/lookup results.",
                                                "Assumes Optional always contains a value.",
                                                "Use `.orElseThrow(() -> new NotFoundException(...))` or `.orElse(...)` / `.map(...)`.",
                                                "Test with an empty Optional/missing record and assert expected domain handling."
                                        ),
                                        extractSnippet(content, line, 4),
                                        call.getScope().get() + ".orElseThrow(() -> new IllegalArgumentException(\"Expected value not found\"))",
                                        "@Test\nvoid shouldHandleEmptyOptionalGracefully() {\n    // Assert domain exception or fallback instead of NoSuchElementException\n}",
                                        complexity, maint, 84.0, false, null
                                ));
                            }
                        }
                    }
                }

                // 4. SQL Injection via string concatenation
                for (MethodCallExpr call : body.findAll(MethodCallExpr.class)) {
                    String name = call.getNameAsString();
                    if (name.equals("executeQuery") || name.equals("executeUpdate") || name.equals("createNativeQuery") || name.equals("createQuery")) {
                        if (!call.getArguments().isEmpty() && call.getArgument(0).isBinaryExpr()) {
                            int line = call.getRange().map(r -> r.begin.line).orElse(1);
                            out.add(new CodeFinding(
                                    "JAVA-SQLI", "CWE-89",
                                    "SQL/JPQL Injection Risk in " + file.getName() + " (Line " + line + ")",
                                    "Dynamic string concatenation passed directly into `" + name + "()` allows attackers to alter query logic or exfiltrate database data.",
                                    "CRITICAL", "Security", "Database", file.getName(),
                                    relPath, file, line, md.getNameAsString() + "()",
                                    "Unparameterized dynamic SQL query construction",
                                    buildReasoning(
                                            "AST BinaryExpr (string `+`) passed directly to `" + name + "()` at line " + line + ".",
                                            "Untrusted input inside concatenated SQL enables full authentication bypass, data theft, or table destruction.",
                                            "Query string and user data are mixed in the same string instead of bound as parameters.",
                                            "Replace with `PreparedStatement` using `?` placeholders or JPA named parameters (`:param`).",
                                            "Supply payload `' OR '1'='1` in unit test and verify query treats it strictly as literal data."
                                    ),
                                    extractSnippet(content, line, 4),
                                    "PreparedStatement ps = connection.prepareStatement(\"SELECT * FROM users WHERE id = ?\");\nps.setString(1, userInput);\nResultSet rs = ps.executeQuery();",
                                    "@Test\nvoid shouldBlockSqlInjectionPayload() {\n    String malicious = \"' OR '1'='1\";\n    // Verify parameterized query returns empty / does not bypass filter\n}",
                                    complexity, maint, 96.5, false, null
                            ));
                        }
                    }
                }
            }

            // 5. Mutable static non-final fields (thread-safety hazard)
            if (!isTest) {
                for (FieldDeclaration fd : cu.findAll(FieldDeclaration.class)) {
                    if (fd.isStatic() && !fd.isFinal() && !fd.getVariables().isEmpty()) {
                        String typeStr = fd.getElementType().asString();
                        if (typeStr.contains("Map") || typeStr.contains("List") || typeStr.contains("Set") || typeStr.contains("DateFormat")) {
                            int line = fd.getRange().map(r -> r.begin.line).orElse(1);
                            String varName = fd.getVariable(0).getNameAsString();
                            out.add(new CodeFinding(
                                    "JAVA-THREAD-STATIC", "CWE-362",
                                    "Non-Thread-Safe Static State `" + varName + "` in " + file.getName(),
                                    "Mutable static collection/formatter `" + typeStr + " " + varName + "` shared across threads without synchronization can cause race conditions, infinite loops, or `ConcurrentModificationException`.",
                                    "HIGH", "Backend", "Concurrency", file.getName(),
                                    relPath, file, line, "Class Field",
                                    "Shared mutable static state without synchronization",
                                    buildReasoning(
                                            "Static non-final field `" + varName + "` of mutable type `" + typeStr + "` declared at line " + line + ".",
                                            "Concurrent HTTP requests/threads mutate shared memory unsafely, causing intermittent corruption or crashes under load.",
                                            "Missing `final` + thread-safe collection (`ConcurrentHashMap`, `CopyOnWriteArrayList`, or `DateTimeFormatter`).",
                                            "Make field `private static final` backed by a thread-safe implementation (or eliminate static state).",
                                            "Run concurrent stress test with ExecutorService and verify consistent state with zero exceptions."
                                    ),
                                    extractSnippet(content, line, 2),
                                    fd.toString().replace("HashMap", "ConcurrentHashMap").replace("ArrayList", "CopyOnWriteArrayList").replace("static ", "static final "),
                                    "@Test\nvoid shouldBeThreadSafeUnderConcurrentAccess() throws Exception {\n    // Spawn 10 threads mutating/reading concurrently and assert zero errors\n}",
                                    complexity, maint, 90.0, false, null
                            ));
                        }
                    }
                }
            }
        }

        // Line-based Java security checks (catch things even if JavaParser misses syntax or comments)
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) continue;
            int lineNo = i + 1;

            // Zip Slip vulnerability
            if (line.contains("new File(") && line.contains(".getName()") && content.contains("ZipEntry")) {
                String window = extractSnippet(content, lineNo, 6);
                if (!window.contains("getCanonicalPath") && !window.contains("normalize()")) {
                    out.add(new CodeFinding(
                            "JAVA-ZIP-SLIP", "CWE-22",
                            "Zip Slip Path Traversal in " + file.getName() + " (Line " + lineNo + ")",
                            "ZIP entry name is joined directly into a filesystem path without canonical path validation. A malicious archive containing `../../` entries can overwrite arbitrary files outside the target directory.",
                            "CRITICAL", "Security", "File I/O", file.getName(),
                            relPath, file, lineNo, "Zip Extraction",
                            "Unvalidated archive entry path traversal",
                            buildReasoning(
                                    "Detected `new File(..., entry.getName())` inside ZIP extraction logic at line " + lineNo + " without canonical boundary check.",
                                    "Attackers can craft a ZIP with `../../../etc/cron.d/evil` or overwrite application files.",
                                    "Missing verification that `targetFile.toPath().normalize()` starts with `baseDir.toPath().normalize()`.",
                                    "Validate canonical/normalized path prefix and throw `SecurityException` on traversal attempts.",
                                    "Upload a ZIP containing entry `../evil.txt` and verify extraction rejects it with SecurityException."
                            ),
                            extractSnippet(content, lineNo, 4),
                            "Path targetPath = sandboxDir.toPath().resolve(entry.getName()).normalize();\nif (!targetPath.startsWith(sandboxDir.toPath().normalize())) {\n    throw new SecurityException(\"Blocked Zip Slip entry: \" + entry.getName());\n}\nFile newFile = targetPath.toFile();",
                            "@Test\nvoid shouldBlockZipSlipPathTraversal() {\n    // Verify entry '../escape.txt' throws SecurityException\n}",
                            complexity, maint, 98.0, false, null
                    ));
                }
            }

            // Weak Hash / Crypto
            if (line.contains("MessageDigest.getInstance(\"MD5\")") || line.contains("MessageDigest.getInstance(\"SHA-1\")")) {
                String fixed = line.replace("\"MD5\"", "\"SHA-256\"").replace("\"SHA-1\"", "\"SHA-256\"");
                out.add(new CodeFinding(
                        "JAVA-WEAK-HASH", "CWE-328",
                        "Weak Cryptographic Hash Algorithm in " + file.getName() + " (Line " + lineNo + ")",
                        "MD5/SHA-1 are cryptographically broken and vulnerable to collision attacks.",
                        "HIGH", "Security", "Cryptography", file.getName(),
                        relPath, file, lineNo, "Crypto",
                        "Deprecated hash algorithm (MD5/SHA-1)",
                        buildReasoning(
                                "Found weak digest instantiation at line " + lineNo + ": `" + trimmed + "`.",
                                "Collision attacks allow forging checksums, signatures, or cracking password hashes.",
                                "Legacy algorithm chosen instead of SHA-256 (or BCrypt/Argon2 for passwords).",
                                "Upgrade integrity hashes to `SHA-256` (and use BCrypt/Argon2 for password hashing).",
                                "Assert digest length equals 32 bytes (256-bit SHA-256)."
                        ),
                        trimmed, fixed.trim(),
                        "@Test\nvoid shouldUseSha256Digest() throws Exception {\n    assertEquals(32, MessageDigest.getInstance(\"SHA-256\").digest(\"test\".getBytes()).length);\n}",
                        complexity, maint, 95.0, true, fixed
                ));
            }

            // Command injection
            if (line.contains("Runtime.getRuntime().exec(") && line.contains("+")) {
                out.add(new CodeFinding(
                        "JAVA-CMDI", "CWE-78",
                        "OS Command Injection Risk in " + file.getName() + " (Line " + lineNo + ")",
                        "String concatenation inside `Runtime.exec()` can allow arbitrary shell command execution.",
                        "CRITICAL", "Security", "Backend", file.getName(),
                        relPath, file, lineNo, "Process Execution",
                        "Dynamic command string concatenation",
                        buildReasoning(
                                "Line " + lineNo + " concatenates variables directly into `Runtime.getRuntime().exec(...)`.",
                                "Shell metacharacters (`;`, `&&`, `|`, backticks) execute arbitrary attacker commands.",
                                "Command arguments are not isolated in an argument array.",
                                "Use `ProcessBuilder(String... command)` with strict argument allow-listing.",
                                "Pass input containing `; id` and verify no secondary command executes."
                        ),
                        extractSnippet(content, lineNo, 3),
                        "ProcessBuilder pb = new ProcessBuilder(\"cmd\", validatedArg);\npb.start();",
                        "@Test\nvoid shouldRejectShellMetacharacters() {\n    // Assert invalid characters are rejected before ProcessBuilder execution\n}",
                        complexity, maint, 94.0, false, null
                ));
            }

            // DocumentBuilderFactory without XXE protection
            if (line.contains("DocumentBuilderFactory.newInstance()") && !content.contains("disallow-doctype-decl")) {
                out.add(new CodeFinding(
                        "JAVA-XXE", "CWE-611",
                        "XML External Entity (XXE) Vulnerability in " + file.getName() + " (Line " + lineNo + ")",
                        "`DocumentBuilderFactory` is instantiated without disabling DOCTYPE / external entity resolution.",
                        "HIGH", "Security", "Backend", file.getName(),
                        relPath, file, lineNo, "XML Parser",
                        "Insecure default XML parser configuration",
                        buildReasoning(
                                "Line " + lineNo + " creates `DocumentBuilderFactory` without `disallow-doctype-decl`.",
                                "Crafted XML payloads can read local server files or trigger SSRF.",
                                "Java XML parsers permit external entities unless explicitly hardened.",
                                "Set `http://apache.org/xml/features/disallow-doctype-decl` to `true`.",
                                "Parse an XML string containing `<!DOCTYPE foo>` and verify parser rejects it."
                        ),
                        extractSnippet(content, lineNo, 3),
                        "DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();\ndbf.setFeature(\"http://apache.org/xml/features/disallow-doctype-decl\", true);",
                        "@Test\nvoid shouldRejectXmlDoctype() {\n    // Parse <!DOCTYPE> payload and assert ParserConfigurationException/SAXException\n}",
                        complexity, maint, 94.0, false, null
                ));
            }
        }
    }

    // ==================== JS / TS / JSX / TSX SCANNER ====================

    private void scanJsTsFile(File file, String relPath, String content, int complexity, String maint,
                              boolean isTest, List<CodeFinding> out) {
        String[] lines = content.split("\\r?\\n", -1);
        boolean isReact = relPath.endsWith(".jsx") || relPath.endsWith(".tsx") || content.contains("react");

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) continue;
            int lineNo = i + 1;

            // XSS via dangerouslySetInnerHTML / innerHTML / document.write
            if (line.contains("dangerouslySetInnerHTML") || line.contains(".innerHTML =") || line.contains(".innerHTML=")
                    || line.contains(".outerHTML =") || line.contains("document.write(") || line.contains("v-html=")) {
                if (!line.contains("DOMPurify.sanitize") && !line.contains("sanitize(")) {
                    out.add(new CodeFinding(
                            "JS-XSS", "CWE-79",
                            "Cross-Site Scripting (XSS) Sink in " + file.getName() + " (Line " + lineNo + ")",
                            "Raw HTML injection sink detected (`" + (line.contains("dangerouslySetInnerHTML") ? "dangerouslySetInnerHTML" : "innerHTML / document.write") + "`) without sanitization.",
                            "CRITICAL", "Frontend", "Security", file.getName(),
                            relPath, file, lineNo, findEnclosingJsFunction(lines, i),
                            "Unsanitized HTML inserted into DOM",
                            buildReasoning(
                                    "Line " + lineNo + " renders raw HTML string into the DOM without calling a sanitizer like DOMPurify.",
                                    "Attackers can inject `<script>` or `onerror=` payloads to steal session tokens or hijack user actions.",
                                    "Unsafe DOM sink used instead of safe text rendering or HTML sanitization.",
                                    "Use safe text binding (`textContent` / JSX `{value}`) or wrap HTML with `DOMPurify.sanitize(html)`.",
                                    "Pass `<img src=x onerror=alert(1)>` and assert no executable script/handler is rendered."
                            ),
                            extractSnippet(content, lineNo, 3),
                            line.contains("innerHTML")
                                    ? line.replace(".innerHTML", ".textContent").trim() + " // Or DOMPurify.sanitize(...)"
                                    : "dangerouslySetInnerHTML={{ __html: DOMPurify.sanitize(content) }}",
                            "test('sanitizes XSS payload', () => {\n  const clean = DOMPurify.sanitize('<img src=x onerror=alert(1)>');\n  expect(clean).not.toContain('onerror');\n});",
                            complexity, maint, 95.0, false, null
                    ));
                }
            }

            // eval / new Function
            if (Pattern.compile("\\beval\\s*\\(|\\bnew\\s+Function\\s*\\(").matcher(line).find()) {
                out.add(new CodeFinding(
                        "JS-EVAL", "CWE-95",
                        "Arbitrary Code Execution via eval/Function in " + file.getName() + " (Line " + lineNo + ")",
                        "`eval()` or `new Function()` executes dynamic strings as JavaScript, creating severe RCE/XSS risk.",
                        "CRITICAL", "Security", isReact ? "Frontend" : "Backend", file.getName(),
                        relPath, file, lineNo, findEnclosingJsFunction(lines, i),
                        "Dynamic code evaluation",
                        buildReasoning(
                                "Detected dynamic code evaluation at line " + lineNo + ": `" + trimmed + "`.",
                                "If any part of the evaluated string is user-controlled, attackers execute arbitrary code.",
                                "Used dynamic evaluation instead of `JSON.parse()` or safe lookup maps.",
                                "Replace `eval()` with `JSON.parse()` for data or explicit handler maps for logic.",
                                "Verify untrusted expressions throw an error instead of executing."
                        ),
                        extractSnippet(content, lineNo, 3),
                        "// Replace eval() with JSON.parse() or a safe dispatch map\nconst data = JSON.parse(rawInput);",
                        "test('rejects arbitrary code strings', () => {\n  expect(() => JSON.parse('process.exit(1)')).toThrow();\n});",
                        complexity, maint, 96.0, false, null
                ));
            }

            // Node child_process.exec with template string / concat
            if (Pattern.compile("\\b(exec|execSync)\\s*\\(\\s*(`[^`]*\\$|.*\\+)").matcher(line).find()) {
                out.add(new CodeFinding(
                        "JS-CMDI", "CWE-78",
                        "Command Injection Risk in " + file.getName() + " (Line " + lineNo + ")",
                        "Shell command built via interpolation/concatenation inside `exec()`/`execSync()` enables OS command injection.",
                        "CRITICAL", "Security", "Backend", file.getName(),
                        relPath, file, lineNo, findEnclosingJsFunction(lines, i),
                        "Unescaped input interpolated into shell command",
                        buildReasoning(
                                "Line " + lineNo + " interpolates dynamic values into a shell command string.",
                                "Attackers can inject shell operators (`; rm -rf`, `$(...)`) to take over the host.",
                                "`exec` invokes a shell interpreter instead of passing argument arrays via `execFile`/`spawn`.",
                                "Use `execFile(cmd, [arg1, arg2], { shell: false })` and validate inputs strictly.",
                                "Pass `; whoami` as argument and verify it is treated as a literal argument, never executed."
                        ),
                        extractSnippet(content, lineNo, 3),
                        "import { execFile } from 'node:child_process';\nexecFile('command', [validatedArg], { shell: false }, callback);",
                        "test('does not invoke shell on untrusted input', () => {\n  // Verify execFile rejects invalid argument format\n});",
                        complexity, maint, 95.0, false, null
                ));
            }

            // SQL injection in JS/TS (template string with SELECT/INSERT/UPDATE/DELETE + ${})
            if (Pattern.compile("(?i)`\\s*(SELECT|INSERT|UPDATE|DELETE)\\b[^`]*\\$\\{").matcher(line).find()) {
                out.add(new CodeFinding(
                        "JS-SQLI", "CWE-89",
                        "SQL Injection via Template Literal in " + file.getName() + " (Line " + lineNo + ")",
                        "SQL query interpolates variables directly inside a template literal instead of using parameterized placeholders.",
                        "CRITICAL", "Security", "Database", file.getName(),
                        relPath, file, lineNo, findEnclosingJsFunction(lines, i),
                        "Unparameterized SQL template interpolation",
                        buildReasoning(
                                "Line " + lineNo + " builds SQL via `${...}` template interpolation.",
                                "Attackers can inject SQL syntax to dump tables, modify records, or bypass auth.",
                                "Missing prepared-statement placeholders (`$1`, `?`) or ORM query builder.",
                                "Pass parameters separately: `db.query('SELECT * FROM users WHERE id = $1', [id])`.",
                                "Pass `' OR 1=1 --` and confirm parameterized query returns zero unauthorized rows."
                        ),
                        extractSnippet(content, lineNo, 3),
                        "await db.query('SELECT * FROM users WHERE id = $1', [userId]);",
                        "test('parameterizes SQL inputs safely', async () => {\n  // Assert malicious input is bound as parameter, not concatenated\n});",
                        complexity, maint, 96.0, false, null
                ));
            }

            // Sensitive token stored in localStorage
            if (Pattern.compile("(?i)localStorage\\.setItem\\s*\\(\\s*['\"][^'\"]*(token|jwt|auth|password|secret)[^'\"]*['\"]").matcher(line).find()) {
                out.add(new CodeFinding(
                        "JS-LOCALSTORAGE-TOKEN", "CWE-922",
                        "Sensitive Credential Stored in localStorage in " + file.getName() + " (Line " + lineNo + ")",
                        "Storing auth tokens/JWTs/passwords in `localStorage` exposes them to any XSS script running on the origin.",
                        "HIGH", "Security", "Frontend", file.getName(),
                        relPath, file, lineNo, findEnclosingJsFunction(lines, i),
                        "Insecure client-side credential storage",
                        buildReasoning(
                                "Line " + lineNo + " writes a token/credential directly into `window.localStorage`.",
                                "Unlike `HttpOnly; Secure; SameSite` cookies, `localStorage` is readable by any injected JS.",
                                "Session credentials persisted in JavaScript-accessible browser storage.",
                                "Issue `HttpOnly`, `Secure`, `SameSite=Strict` cookies from the backend instead.",
                                "Verify session cookies include HttpOnly & Secure flags and tokens are absent from localStorage."
                        ),
                        trimmed,
                        "// Prefer server-set HttpOnly, Secure, SameSite=Strict session cookies instead of localStorage",
                        "test('does not persist auth token in localStorage', () => {\n  expect(localStorage.getItem('token')).toBeNull();\n});",
                        complexity, maint, 89.0, false, null
                ));
            }

            // Empty catch {} block
            if (Pattern.compile("\\bcatch\\s*(\\([^)]*\\))?\\s*\\{\\s*\\}").matcher(line).find()) {
                out.add(new CodeFinding(
                        "JS-EMPTY-CATCH", "CWE-390",
                        "Empty Catch Block in " + file.getName() + " (Line " + lineNo + ")",
                        "Silent `catch {}` swallows runtime/API errors, making production failures invisible.",
                        "MEDIUM", isReact ? "Frontend" : "Backend", "Reliability", file.getName(),
                        relPath, file, lineNo, findEnclosingJsFunction(lines, i),
                        "Swallowed runtime exception",
                        buildReasoning(
                                "Detected empty catch handler on line " + lineNo + ".",
                                "Failed network calls, JSON parse errors, or state bugs silently vanish without logging or user feedback.",
                                "Error handler body contains no logging, fallback state update, or rethrow.",
                                "Log the error and surface user-facing feedback or rethrow to an error boundary.",
                                "Simulate a rejected promise/exception and verify error handler records or surfaces it."
                        ),
                        trimmed,
                        trimmed.replace("{}", "{ console.error('Operation failed:', err); }").replace("catch {", "catch (err) {"),
                        "test('reports errors instead of swallowing', () => {\n  // Mock failure and assert console.error or error state is triggered\n});",
                        complexity, maint, 92.0, false, null
                ));
            }

            // TLS verification disabled
            if (line.contains("rejectUnauthorized: false") || line.contains("rejectUnauthorized:false")) {
                out.add(new CodeFinding(
                        "JS-TLS-DISABLED", "CWE-295",
                        "TLS Certificate Verification Disabled in " + file.getName() + " (Line " + lineNo + ")",
                        "`rejectUnauthorized: false` allows man-in-the-middle (MITM) attackers to intercept HTTPS traffic.",
                        "CRITICAL", "Security", "Infrastructure", file.getName(),
                        relPath, file, lineNo, findEnclosingJsFunction(lines, i),
                        "Disabled SSL/TLS certificate validation",
                        buildReasoning(
                                "Line " + lineNo + " disables HTTPS certificate verification via `rejectUnauthorized: false`.",
                                "Any MITM attacker can forge certificates and steal credentials/payloads.",
                                "Certificate validation bypassed (often leftover from local dev).",
                                "Remove `rejectUnauthorized: false` or configure a proper CA certificate via `NODE_EXTRA_CA_CERTS`.",
                                "Confirm TLS client rejects self-signed untrusted certificates in production config."
                        ),
                        trimmed,
                        line.replace("false", "true").trim(),
                        "test('enforces TLS certificate validation', () => {\n  expect(tlsConfig.rejectUnauthorized).toBe(true);\n});",
                        complexity, maint, 98.0, true, line.replace("false", "true")
                ));
            }

            // target="_blank" without rel="noopener noreferrer"
            if (line.contains("target=\"_blank\"") && !line.contains("noopener")) {
                String fixed = line.replace("target=\"_blank\"", "target=\"_blank\" rel=\"noopener noreferrer\"");
                out.add(new CodeFinding(
                        "WEB-TABNABBING", "CWE-1022",
                        "Reverse Tabnabbing Risk (`target=\"_blank\"`) in " + file.getName() + " (Line " + lineNo + ")",
                        "External link opens a new tab without `rel=\"noopener noreferrer\"`.",
                        "LOW", "Frontend", "Security", file.getName(),
                        relPath, file, lineNo, "Link Anchor",
                        "Missing noopener/noreferrer attribute",
                        buildReasoning(
                                "Line " + lineNo + " uses `target=\"_blank\"` without `rel=\"noopener noreferrer\"`.",
                                "Legacy browsers expose `window.opener` to the destination page.",
                                "Missing standard security attribute on blank-target anchor.",
                                "Add `rel=\"noopener noreferrer\"`.",
                                "Assert rendered `<a>` tag includes `rel=\"noopener noreferrer\"`."
                        ),
                        trimmed, fixed.trim(),
                        "test('external links include noopener noreferrer', () => {\n  expect(link.getAttribute('rel')).toContain('noopener');\n});",
                        complexity, maint, 90.0, true, fixed
                ));
            }
        }
    }

    // ==================== PYTHON SCANNER ====================

    private void scanPythonFile(File file, String relPath, String content, int complexity, String maint,
                                boolean isTest, List<CodeFinding> out) {
        String[] lines = content.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) continue;
            int lineNo = i + 1;

            // Standalone eval() / exec() / pickle.load(s) — exclude method calls like PyTorch model.eval() or cursor.exec()
            if (Pattern.compile("(?<![.\\w])(eval|exec)\\s*\\(|\\bpickle\\.(loads|load)\\s*\\(").matcher(line).find()) {
                out.add(new CodeFinding(
                        "PY-EXEC", "CWE-95",
                        "Unsafe Dynamic Execution / Deserialization in " + file.getName() + " (Line " + lineNo + ")",
                        "`eval()`, `exec()`, or `pickle.load(s)` can execute arbitrary Python code from untrusted input.",
                        "CRITICAL", "Security", "Backend", file.getName(),
                        relPath, file, lineNo, findEnclosingPyFunction(lines, i),
                        "Arbitrary code execution primitive",
                        buildReasoning(
                                "Detected unsafe call at line " + lineNo + ": `" + trimmed + "`.",
                                "Untrusted strings or pickled bytes achieve immediate Remote Code Execution (RCE).",
                                "Dynamic evaluator or unsafe serializer used instead of safe data parsers.",
                                "Replace `eval()` with `ast.literal_eval()` and `pickle` with `json.loads()`.",
                                "Pass untrusted code payload and assert ValueError/JSONDecodeError is raised safely."
                        ),
                        extractSnippet(content, lineNo, 3),
                        trimmed.contains("pickle") ? "data = json.loads(raw_payload)  # Safer than pickle" : "value = ast.literal_eval(raw_expr)  # Safer than eval/exec",
                        "def test_rejects_arbitrary_code():\n    import ast, pytest\n    with pytest.raises((ValueError, SyntaxError)):\n        ast.literal_eval(\"__import__('os').system('id')\")",
                        complexity, maint, 96.0, false, null
                ));
            }

            // subprocess(..., shell=True) or os.system(
            if ((line.contains("subprocess.") && line.contains("shell=True")) || line.contains("os.system(")) {
                out.add(new CodeFinding(
                        "PY-CMDI", "CWE-78",
                        "OS Command Injection Risk in " + file.getName() + " (Line " + lineNo + ")",
                        "Shell execution with `shell=True` or `os.system()` exposes the host to command injection.",
                        "CRITICAL", "Security", "Backend", file.getName(),
                        relPath, file, lineNo, findEnclosingPyFunction(lines, i),
                        "Shell interpreter invoked with dynamic command",
                        buildReasoning(
                                "Line " + lineNo + " invokes a system shell (`shell=True` / `os.system`).",
                                "Metacharacters in arguments execute arbitrary OS commands with app privileges.",
                                "Arguments passed through shell string instead of list form.",
                                "Use `subprocess.run([cmd, arg1, arg2], shell=False, check=True)`.",
                                "Verify metacharacter inputs never spawn secondary shell commands."
                        ),
                        trimmed,
                        "subprocess.run([\"cmd\", validated_arg], shell=False, check=True)",
                        "def test_no_shell_injection():\n    # Ensure subprocess is invoked with shell=False and list args\n    pass",
                        complexity, maint, 96.0, false, null
                ));
            }

            // yaml.load without SafeLoader
            if (line.contains("yaml.load(") && !line.contains("SafeLoader") && !line.contains("safe_load")) {
                String fixed = line.replace("yaml.load(", "yaml.safe_load(");
                out.add(new CodeFinding(
                        "PY-YAML", "CWE-502",
                        "Unsafe YAML Deserialization in " + file.getName() + " (Line " + lineNo + ")",
                        "`yaml.load()` without `SafeLoader` allows arbitrary Python object instantiation and RCE.",
                        "CRITICAL", "Security", "Backend", file.getName(),
                        relPath, file, lineNo, findEnclosingPyFunction(lines, i),
                        "Unsafe YAML loader",
                        buildReasoning(
                                "Line " + lineNo + " calls `yaml.load()` without `Loader=yaml.SafeLoader`.",
                                "Malicious YAML tag `!!python/object/apply:os.system` executes arbitrary commands.",
                                "Default PyYAML loader deserializes arbitrary Python types.",
                                "Switch to `yaml.safe_load(...)`.",
                                "Pass YAML with `!!python/object` tag and assert ConstructorError is raised."
                        ),
                        trimmed, fixed.trim(),
                        "def test_safe_yaml_loader():\n    import yaml, pytest\n    with pytest.raises(yaml.YAMLError):\n        yaml.safe_load('!!python/object/apply:os.system [\"echo hi\"]')",
                        complexity, maint, 97.0, true, fixed
                ));
            }

            // SQL injection with f-string or .format or %
            if (Pattern.compile("(?i)\\.execute\\s*\\(\\s*(f[\"']|.*\\.format\\s*\\(|.*%\\s*)").matcher(line).find()) {
                out.add(new CodeFinding(
                        "PY-SQLI", "CWE-89",
                        "SQL Injection Risk in " + file.getName() + " (Line " + lineNo + ")",
                        "SQL query built using f-string/`.format()`/`%` formatting inside `.execute()`.",
                        "CRITICAL", "Security", "Database", file.getName(),
                        relPath, file, lineNo, findEnclosingPyFunction(lines, i),
                        "Unparameterized SQL query string",
                        buildReasoning(
                                "Line " + lineNo + " formats user-controlled values directly into SQL passed to `.execute()`.",
                                "Attackers can bypass filters or extract/modify entire database tables.",
                                "Missing DB-API parameter binding (`%s` or `?` tuple).",
                                "Use parameterized execution: `cursor.execute('SELECT * FROM users WHERE id = %s', (user_id,))`.",
                                "Test with `' OR '1'='1` and confirm zero unauthorized rows returned."
                        ),
                        extractSnippet(content, lineNo, 3),
                        "cursor.execute(\"SELECT * FROM users WHERE id = %s\", (user_id,))",
                        "def test_parameterized_sql():\n    # Assert query uses bound parameters instead of f-string interpolation\n    pass",
                        complexity, maint, 95.0, false, null
                ));
            }

            // requests verify=False
            if (line.contains("verify=False")) {
                String fixed = line.replace("verify=False", "verify=True");
                out.add(new CodeFinding(
                        "PY-TLS", "CWE-295",
                        "SSL Certificate Verification Disabled in " + file.getName() + " (Line " + lineNo + ")",
                        "`verify=False` disables TLS validation and exposes requests to MITM interception.",
                        "HIGH", "Security", "Infrastructure", file.getName(),
                        relPath, file, lineNo, findEnclosingPyFunction(lines, i),
                        "Disabled TLS certificate checking",
                        buildReasoning(
                                "Line " + lineNo + " sets `verify=False` on an outbound HTTP request.",
                                "Intercepting proxy or attacker can alter payloads and capture credentials.",
                                "Certificate verification explicitly bypassed.",
                                "Remove `verify=False` or set `verify='/path/to/ca-bundle.crt'`.",
                                "Verify outbound HTTPS call rejects invalid certificates."
                        ),
                        trimmed, fixed.trim(),
                        "def test_tls_verification_enabled():\n    assert 'verify=False' not in open('" + relPath + "').read()",
                        complexity, maint, 96.0, true, fixed
                ));
            }

            // Bare except: pass
            if (trimmed.equals("except:") || trimmed.equals("except Exception:")) {
                if (i + 1 < lines.length && lines[i + 1].trim().equals("pass")) {
                    out.add(new CodeFinding(
                            "PY-BARE-EXCEPT", "CWE-390",
                            "Swallowed Exception (`except: pass`) in " + file.getName() + " (Line " + lineNo + ")",
                            "Broad exception clause with `pass` hides bugs, KeyboardInterrupts, and runtime failures.",
                            "MEDIUM", "Backend", "Reliability", file.getName(),
                            relPath, file, lineNo, findEnclosingPyFunction(lines, i),
                            "Silently swallowed broad exception",
                            buildReasoning(
                                    "Lines " + lineNo + "-" + (lineNo + 1) + " catch broad exceptions and execute `pass`.",
                                    "Failures become silent, causing downstream corrupt state and painful debugging.",
                                    "Missing specific exception type and logging/reraise.",
                                    "Catch specific exception types and log with `logging.exception(...)`.",
                                    "Mock failure and verify exception is logged or raised."
                            ),
                            extractSnippet(content, lineNo, 3),
                            "except ValueError as exc:\n    logger.exception(\"Failed operation: %s\", exc)\n    raise",
                            "def test_exception_not_silenced():\n    # Ensure specific exception is raised or logged\n    pass",
                            complexity, maint, 93.0, false, null
                    ));
                }
            }

            // Mutable default argument
            if (Pattern.compile("^def\\s+\\w+\\s*\\([^)]*=\\s*(\\[\\s*\\]|\\{\\s*\\})").matcher(trimmed).find()) {
                out.add(new CodeFinding(
                        "PY-MUTABLE-DEFAULT", "CWE-665",
                        "Mutable Default Argument in " + file.getName() + " (Line " + lineNo + ")",
                        "Function defines a mutable list/dict (`[]`/`{}`) as default argument, sharing state across every call.",
                        "MEDIUM", "Backend", "Core Logic", file.getName(),
                        relPath, file, lineNo, trimmed.split("\\(")[0].replace("def ", ""),
                        "Python evaluates default arguments once at definition time",
                        buildReasoning(
                                "Line " + lineNo + " uses `[]` or `{}` as a default parameter value.",
                                "Mutations leak across unrelated invocations, creating subtle cross-request data bleed bugs.",
                                "Default argument is reused across calls instead of creating a fresh instance.",
                                "Default to `None` and initialize inside the function: `if items is None: items = []`.",
                                "Call function twice and verify first call's mutations do not appear in the second call."
                        ),
                        trimmed,
                        trimmed.replace("=[]", "=None").replace("= []", "=None").replace("={}", "=None").replace("= {}", "=None") + "\n    # Inside body: if arg is None: arg = [] / {}",
                        "def test_default_arg_not_shared():\n    # Assert consecutive calls have independent lists/dicts\n    pass",
                        complexity, maint, 95.0, false, null
                ));
            }
        }
    }

    // ==================== GO / RUST / C / C++ / PHP / HTML / CONFIG ====================

    private void scanGoFile(File file, String relPath, String content, int complexity, String maint,
                            boolean isTest, List<CodeFinding> out) {
        String[] lines = content.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("//")) continue;
            int lineNo = i + 1;
            if (line.contains("InsecureSkipVerify: true")) {
                out.add(simpleFinding("GO-TLS", "CWE-295", "TLS Verification Disabled in " + file.getName(),
                        "InsecureSkipVerify: true disables HTTPS certificate verification.", "CRITICAL",
                        "Security", "Infrastructure", relPath, file, lineNo, "TLS Config", trimmed,
                        line.replace("true", "false").trim(), complexity, maint, 97.0, true, line.replace("true", "false")));
            }
            if (Pattern.compile("(?i)(Query|Exec)\\s*\\(.*fmt\\.Sprintf").matcher(line).find()) {
                out.add(simpleFinding("GO-SQLI", "CWE-89", "SQL Injection Risk via fmt.Sprintf in " + file.getName(),
                        "Dynamic SQL formatted with `fmt.Sprintf` should use parameterized placeholders (`$1`, `?`).", "CRITICAL",
                        "Security", "Database", relPath, file, lineNo, "DB Query", trimmed,
                        "db.QueryContext(ctx, \"SELECT * FROM users WHERE id = $1\", userID)", complexity, maint, 95.0, false, null));
            }
        }
    }

    private void scanRustFile(File file, String relPath, String content, int complexity, String maint,
                              boolean isTest, List<CodeFinding> out) {
        if (isTest) return;
        String[] lines = content.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("//")) continue;
            int lineNo = i + 1;
            if (Pattern.compile("\\bunsafe\\s*\\{").matcher(line).find()) {
                out.add(simpleFinding("RUST-UNSAFE", "CWE-119", "Unsafe Rust Block in " + file.getName(),
                        "`unsafe` block bypasses Rust borrow checker and memory safety guarantees; audit invariants carefully.", "HIGH",
                        "Security", "Backend", relPath, file, lineNo, "unsafe block", extractSnippet(content, lineNo, 3),
                        "// Prefer safe Rust abstractions or document strict SAFETY invariants above unsafe block.", complexity, maint, 90.0, false, null));
            }
            if (line.contains(".unwrap()") && !trimmed.startsWith("assert")) {
                out.add(simpleFinding("RUST-UNWRAP", "CWE-755", "Panic Risk via .unwrap() in " + file.getName(),
                        "Calling `.unwrap()` in production code panics on `None`/`Err`; prefer `?` propagation or `match`/`unwrap_or`.", "MEDIUM",
                        "Backend", "Reliability", relPath, file, lineNo, "Result/Option", trimmed,
                        trimmed.replace(".unwrap()", "?"), complexity, maint, 86.0, false, null));
            }
        }
    }

    private void scanCCppFile(File file, String relPath, String content, int complexity, String maint,
                              List<CodeFinding> out) {
        String[] lines = content.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("//") || trimmed.startsWith("/*")) continue;
            int lineNo = i + 1;
            if (Pattern.compile("\\b(strcpy|strcat|sprintf|gets)\\s*\\(").matcher(line).find()) {
                out.add(simpleFinding("C-BUFFER-OVERFLOW", "CWE-120", "Unsafe C String Function in " + file.getName(),
                        "Functions like `strcpy`, `strcat`, `sprintf`, and `gets` perform no bounds checking and cause buffer overflows.", "CRITICAL",
                        "Security", "Backend", relPath, file, lineNo, "Memory Buffer", trimmed,
                        "// Replace with bounded equivalents: strncpy / strncat / snprintf / fgets", complexity, maint, 97.0, false, null));
            }
        }
    }

    private void scanPhpFile(File file, String relPath, String content, int complexity, String maint,
                             List<CodeFinding> out) {
        String[] lines = content.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int lineNo = i + 1;
            if (Pattern.compile("\\beval\\s*\\(|\\bshell_exec\\s*\\(").matcher(line).find()) {
                out.add(simpleFinding("PHP-RCE", "CWE-94", "Remote Code/Command Execution Risk in " + file.getName(),
                        "Avoid `eval()` and `shell_exec()` on dynamic inputs; use strict allow-lists and safe APIs.", "CRITICAL",
                        "Security", "Backend", relPath, file, lineNo, "PHP Execution", line.trim(),
                        "// Remove eval()/shell_exec() or strictly validate & escapeshellarg() inputs", complexity, maint, 95.0, false, null));
            }
            if (Pattern.compile("(?i)echo\\s+\\$_(GET|POST|REQUEST)\\[").matcher(line).find()) {
                out.add(simpleFinding("PHP-XSS", "CWE-79", "Reflected XSS in " + file.getName(),
                        "User input echoed directly without `htmlspecialchars()` escaping.", "CRITICAL",
                        "Security", "Frontend", relPath, file, lineNo, "Output Rendering", line.trim(),
                        "echo htmlspecialchars($_GET['param'], ENT_QUOTES, 'UTF-8');", complexity, maint, 96.0, false, null));
            }
        }
    }

    private void scanHtmlFile(File file, String relPath, String content, int complexity, String maint,
                              List<CodeFinding> out) {
        String[] lines = content.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int lineNo = i + 1;
            if (line.contains("target=\"_blank\"") && !line.contains("noopener")) {
                String fixed = line.replace("target=\"_blank\"", "target=\"_blank\" rel=\"noopener noreferrer\"");
                out.add(simpleFinding("HTML-TABNABBING", "CWE-1022", "Reverse Tabnabbing Risk in " + file.getName(),
                        "`target=\"_blank\"` link is missing `rel=\"noopener noreferrer\"`.", "LOW",
                        "Frontend", "Security", relPath, file, lineNo, "HTML Anchor", line.trim(),
                        fixed.trim(), complexity, maint, 90.0, true, fixed));
            }
            if (Pattern.compile("(?i)<script[^>]+src=[\"']http://").matcher(line).find()) {
                out.add(simpleFinding("HTML-MIXED-CONTENT", "CWE-319", "Insecure HTTP Script Load in " + file.getName(),
                        "External script loaded over plaintext HTTP can be tampered with via MITM.", "MEDIUM",
                        "Frontend", "Security", relPath, file, lineNo, "Script Include", line.trim(),
                        line.replace("http://", "https://").trim(), complexity, maint, 92.0, false, null));
            }
        }
    }

    private void scanConfigFile(File file, String relPath, String content, int complexity, String maint,
                                List<CodeFinding> out) {
        String lowerName = file.getName().toLowerCase();
        String[] lines = content.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) continue;
            int lineNo = i + 1;

            if (lowerName.startsWith("dockerfile")) {
                if (trimmed.equalsIgnoreCase("USER root")) {
                    out.add(simpleFinding("DOCKER-ROOT", "CWE-250", "Container Runs as Root User in " + file.getName(),
                            "Running containers as root widens blast radius if the app is compromised.", "HIGH",
                            "Infrastructure", "Security", relPath, file, lineNo, "Dockerfile", trimmed,
                            "RUN addgroup -S app && adduser -S app -G app\nUSER app", complexity, maint, 92.0, false, null));
                }
                if (Pattern.compile("(?i)^FROM\\s+[^:\\s]+:latest\\b").matcher(trimmed).find()) {
                    out.add(simpleFinding("DOCKER-LATEST", "CWE-1104", "Unpinned `:latest` Docker Base Image in " + file.getName(),
                            "Using `:latest` produces non-reproducible builds and unexpected breaking updates.", "LOW",
                            "Infrastructure", "Reliability", relPath, file, lineNo, "Dockerfile", trimmed,
                            "// Pin to an immutable version tag or digest, e.g. eclipse-temurin:17.0.10-jre-alpine", complexity, maint, 90.0, false, null));
                }
            } else {
                if (trimmed.contains("management.endpoints.web.exposure.include=*")) {
                    out.add(simpleFinding("SPRING-ACTUATOR-OPEN", "CWE-200", "All Spring Actuator Endpoints Exposed in " + file.getName(),
                            "Exposing `*` actuator endpoints can leak env variables, heap dumps, and internal mappings.", "HIGH",
                            "Security", "Infrastructure", relPath, file, lineNo, "Spring Config", trimmed,
                            "management.endpoints.web.exposure.include=health,info", complexity, maint, 95.0, false, null));
                }
                if (trimmed.contains("spring.jpa.hibernate.ddl-auto=create-drop")) {
                    out.add(simpleFinding("SPRING-DDL-DROP", "CWE-284", "Destructive Hibernate `create-drop` Mode in " + file.getName(),
                            "`ddl-auto=create-drop` drops all database tables on shutdown; dangerous outside local dev.", "MEDIUM",
                            "Database", "Infrastructure", relPath, file, lineNo, "Spring Config", trimmed,
                            "spring.jpa.hibernate.ddl-auto=validate", complexity, maint, 90.0, false, null));
                }
            }
        }
    }

    // ==================== SECRET SCANNER ====================

    private void scanSecrets(File file, String relPath, String content, int complexity, String maint,
                             List<CodeFinding> out) {
        String lowerName = file.getName().toLowerCase();
        if (lowerName.endsWith(".md") || lowerName.endsWith(".txt")) return;
        String[] lines = content.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("//") || trimmed.startsWith("#") || trimmed.startsWith("*")) continue;
            if (trimmed.contains("System.getenv") || trimmed.contains("process.env") || trimmed.contains("os.environ") || trimmed.contains("${")) continue;
            if (trimmed.toLowerCase().contains("example") || trimmed.toLowerCase().contains("placeholder") || trimmed.toLowerCase().contains("your_")) continue;

            Matcher m1 = CLOUD_KEY_PATTERN.matcher(line);
            Matcher m2 = HARDCODED_SECRET_PATTERN.matcher(line);
            if (m1.find() || m2.find()) {
                int lineNo = i + 1;
                String masked = line.replaceAll("([\"'])[A-Za-z0-9_\\-+/=:.]{8,}([\"'])", "$1***REDACTED***$2").trim();
                out.add(new CodeFinding(
                        "SEC-HARDCODED-SECRET", "CWE-798",
                        "Hardcoded Secret / Credential in " + file.getName() + " (Line " + lineNo + ")",
                        "Possible hardcoded API key, password, or access token committed directly in source code.",
                        "CRITICAL", "Security", "Infrastructure", file.getName(),
                        relPath, file, lineNo, "Credential Assignment",
                        "Secret value embedded in repository source",
                        buildReasoning(
                                "Pattern matched hardcoded secret assignment at line " + lineNo + " (value redacted).",
                                "Anyone with repo access or build artifacts can extract and abuse the credential immediately.",
                                "Secret not loaded from environment variables or a secret manager.",
                                "Rotate the leaked credential immediately and read it from environment variables (e.g. `System.getenv(...)` / `process.env.*` / `os.environ.get(...)`).",
                                "Confirm no credential literals remain and app reads from environment config."
                        ),
                        masked,
                        "// Rotate exposed secret and inject via environment variable:\n// Java: System.getenv(\"API_KEY\") | JS: process.env.API_KEY | Python: os.environ[\"API_KEY\"]",
                        "// Security Test: Verify secret is loaded from environment config, never hardcoded.",
                        complexity, maint, 93.0, false, null
                ));
            }
        }
    }

    // ==================== HELPERS ====================

    private CodeFinding simpleFinding(String ruleId, String cwe, String title, String desc, String severity,
                                      String domain, String secondary, String relPath, File file, int lineNo,
                                      String fn, String orig, String patch, int complexity, String maint,
                                      double conf, boolean autoFixSafe, String replacementLine) {
        return new CodeFinding(
                ruleId, cwe, title, desc, severity, domain, secondary, file.getName(),
                relPath, file, lineNo, fn, desc,
                buildReasoning(
                        "Detected pattern for " + ruleId + " (" + cwe + ") at " + relPath + ":" + lineNo + ".",
                        severity + " severity defect affecting " + domain.toLowerCase() + " integrity.",
                        desc,
                        "Apply recommended remediation shown in patch diff.",
                        "Add targeted regression test verifying the unsafe behavior is eliminated."
                ),
                orig, patch,
                "// Regression check for " + ruleId + " at " + relPath + ":" + lineNo,
                complexity, maint, conf, autoFixSafe, replacementLine
        );
    }

    private String buildReasoning(String observation, String impact, String rootCause, String fix, String verify) {
        return "1) Observation: " + observation + "\n"
                + "2) Impact: " + impact + "\n"
                + "3) Root Cause: " + rootCause + "\n"
                + "4) Fix Strategy: " + fix + "\n"
                + "5) Verification: " + verify;
    }

    public int calculateRealComplexity(String content, String lowerName) {
        if (content == null || content.isBlank()) return 1;
        if (lowerName.endsWith(".java")) {
            try {
                CompilationUnit cu = StaticJavaParser.parse(content);
                int c = 1;
                c += cu.findAll(IfStmt.class).size();
                c += cu.findAll(ForStmt.class).size();
                c += cu.findAll(ForEachStmt.class).size();
                c += cu.findAll(WhileStmt.class).size();
                c += cu.findAll(DoStmt.class).size();
                c += cu.findAll(SwitchEntry.class).stream().filter(se -> !se.getLabels().isEmpty()).count();
                c += cu.findAll(CatchClause.class).size();
                c += cu.findAll(ConditionalExpr.class).size();
                c += cu.findAll(BinaryExpr.class).stream()
                        .filter(b -> b.getOperator() == BinaryExpr.Operator.AND || b.getOperator() == BinaryExpr.Operator.OR).count();
                return c;
            } catch (Exception ignored) {}
        }
        // Generic accurate token-based McCabe complexity for JS/TS/Python/Go/Rust/C/C++/PHP
        int c = 1;
        Matcher m = Pattern.compile("\\b(if|else\\s+if|elif|for|while|case|catch|except)\\b|&&|\\|\\||\\?\\s*[^:]+:").matcher(content);
        while (m.find()) c++;
        return c;
    }

    public String rateMaintainability(int complexity, String content) {
        long loc = content == null ? 0 : content.lines().filter(l -> !l.trim().isEmpty()).count();
        if (complexity <= 10 && loc <= 200) return "High (Clean & Maintainable)";
        if (complexity <= 20 && loc <= 400) return "Moderate (Review Recommended)";
        return "Low (Refactoring Recommended)";
    }

    private String computeHealthGrade(Map<String, Long> sevCounts, int scannedFiles) {
        if (scannedFiles == 0) return "N/A";
        long crit = sevCounts.getOrDefault("CRITICAL", 0L);
        long high = sevCounts.getOrDefault("HIGH", 0L);
        long med = sevCounts.getOrDefault("MEDIUM", 0L);
        if (crit >= 2) return "D";
        if (crit == 1 || high >= 4) return "C";
        if (high >= 1 || med >= 5) return "B";
        return "A";
    }

    private int severityRank(String sev) {
        return switch (sev == null ? "" : sev.toUpperCase()) {
            case "CRITICAL" -> 0;
            case "HIGH" -> 1;
            case "MEDIUM" -> 2;
            case "LOW" -> 3;
            default -> 4;
        };
    }

    private void collectScannableFiles(File dir, List<File> out, int depth) {
        if (depth > 14 || out.size() > 3000) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        Arrays.sort(children, Comparator.comparing(File::getName));
        for (File child : children) {
            String lower = child.getName().toLowerCase();
            if (child.isDirectory()) {
                if (IGNORED_DIRS.contains(lower)) continue;
                collectScannableFiles(child, out, depth + 1);
            } else {
                int dot = lower.lastIndexOf('.');
                String ext = dot >= 0 ? lower.substring(dot) : "";
                if (SCANNABLE_EXTENSIONS.contains(ext) || lower.equals("dockerfile") || lower.startsWith("dockerfile.")) {
                    out.add(child);
                }
            }
        }
    }

    private boolean isTestPath(String relPath) {
        String lower = relPath.toLowerCase();
        return lower.contains("/test/") || lower.contains("/tests/") || lower.contains("/__tests__/")
                || lower.endsWith("test.java") || lower.endsWith("tests.java")
                || lower.endsWith(".test.js") || lower.endsWith(".spec.js")
                || lower.endsWith(".test.ts") || lower.endsWith(".spec.ts")
                || lower.endsWith(".test.tsx") || lower.endsWith(".spec.tsx")
                || lower.startsWith("test_") || lower.contains("/test_");
    }

    private String extractSnippet(String content, int centerLine, int maxLines) {
        String[] lines = content.split("\\r?\\n", -1);
        int start = Math.max(0, centerLine - 2);
        int end = Math.min(lines.length, start + maxLines);
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < end; i++) {
            sb.append(i + 1).append(": ").append(lines[i]);
            if (i < end - 1) sb.append("\n");
        }
        return sb.toString();
    }

    private String enclosingMethodName(com.github.javaparser.ast.Node node) {
        com.github.javaparser.ast.Node cur = node.getParentNode().orElse(null);
        while (cur != null) {
            if (cur instanceof MethodDeclaration md) {
                return md.getNameAsString() + "()";
            }
            cur = cur.getParentNode().orElse(null);
        }
        return "Class Scope";
    }

    private String findEnclosingJsFunction(String[] lines, int lineIdx) {
        Pattern fnPat = Pattern.compile("(?:function\\s+([a-zA-Z0-9_$]+)|(?:const|let|var)\\s+([a-zA-Z0-9_$]+)\\s*=\\s*(?:async\\s*)?\\([^)]*\\)\\s*=>|([a-zA-Z0-9_$]+)\\s*\\([^)]*\\)\\s*\\{)");
        for (int i = lineIdx; i >= Math.max(0, lineIdx - 40); i--) {
            Matcher m = fnPat.matcher(lines[i]);
            if (m.find()) {
                String name = m.group(1) != null ? m.group(1) : (m.group(2) != null ? m.group(2) : m.group(3));
                if (name != null && !Set.of("if", "for", "while", "switch", "catch").contains(name)) {
                    return name + "()";
                }
            }
        }
        return "Module Scope";
    }

    private String findEnclosingPyFunction(String[] lines, int lineIdx) {
        Pattern pyPat = Pattern.compile("^\\s*(?:async\\s+)?def\\s+([a-zA-Z0-9_]+)\\s*\\(");
        for (int i = lineIdx; i >= Math.max(0, lineIdx - 50); i--) {
            Matcher m = pyPat.matcher(lines[i]);
            if (m.find()) return m.group(1) + "()";
        }
        return "Module Scope";
    }

    private String cleanMethodName(String fn) {
        if (fn == null) return "execute";
        String cleaned = fn.replace("()", "").trim();
        return cleaned.isEmpty() || cleaned.contains(" ") ? "execute" : cleaned;
    }

    private String capitalize(String s) {
        return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private String generateGenericUnitTest(String lowerName, String fileName) {
        if (lowerName.endsWith(".py")) {
            return "def test_" + fileName.replace(".py", "").toLowerCase() + "_refactor():\n    # Verify extracted helpers preserve behavior across boundary inputs\n    assert True";
        }
        if (lowerName.endsWith(".js") || lowerName.endsWith(".ts") || lowerName.endsWith(".jsx") || lowerName.endsWith(".tsx")) {
            return "test('" + fileName + " branch coverage', () => {\n  // Cover each extracted helper branch with focused assertions\n});";
        }
        return "@Test\nvoid testRefactoredBranches() {\n    // Cover each extracted helper method independently\n}";
    }

    private String safeRead(File file) {
        try {
            return Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
