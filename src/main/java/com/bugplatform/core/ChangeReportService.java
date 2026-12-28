package com.bugplatform.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.github.difflib.DiffUtils;
import com.github.difflib.UnifiedDiffUtils;
import com.github.difflib.patch.AbstractDelta;
import com.github.difflib.patch.Patch;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Part 4: Programmatic Diff & Accurate Change Report Service.
 * Compares /tmp/bug-analyser/{jobId}/original/ vs /fixed/ programmatically using java-diff-utils.
 * Never trusts an LLM to list changed folders or line numbers.
 */
@Service
public class ChangeReportService {

    private final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private final Map<String, JobChangeReport> reportCache = new ConcurrentHashMap<>();
    private final ZipWorkspaceService workspaceService;
    private final TokenUsageService tokenUsageService;

    public ChangeReportService(ZipWorkspaceService workspaceService, TokenUsageService tokenUsageService) {
        this.workspaceService = workspaceService;
        this.tokenUsageService = tokenUsageService;
    }

    public static class FileChangeEntry {
        private final String folderPath;
        private final String fileName;
        private final String fullRelativePath;
        private final String language;
        private final String status; // FIXED, NO_ISSUES, SKIPPED
        private final List<MultiStackAnalyzerService.IssueItem> issues;
        private final List<Integer> linesChanged;
        private final String unifiedDiff;
        private final String originalContent;
        private final String fixedContent;
        private final String skipReason;

        public FileChangeEntry(String folderPath, String fileName, String fullRelativePath, String language,
                               String status, List<MultiStackAnalyzerService.IssueItem> issues,
                               List<Integer> linesChanged, String unifiedDiff,
                               String originalContent, String fixedContent, String skipReason) {
            this.folderPath = folderPath;
            this.fileName = fileName;
            this.fullRelativePath = fullRelativePath;
            this.language = language;
            this.status = status;
            this.issues = issues;
            this.linesChanged = linesChanged;
            this.unifiedDiff = unifiedDiff;
            this.originalContent = originalContent;
            this.fixedContent = fixedContent;
            this.skipReason = skipReason;
        }

        public String getFolderPath() { return folderPath; }
        public String getFileName() { return fileName; }
        public String getFullRelativePath() { return fullRelativePath; }
        public String getLanguage() { return language; }
        public String getStatus() { return status; }
        public List<MultiStackAnalyzerService.IssueItem> getIssues() { return issues; }
        public List<Integer> getLinesChanged() { return linesChanged; }
        public String getUnifiedDiff() { return unifiedDiff; }
        public String getOriginalContent() { return originalContent; }
        public String getFixedContent() { return fixedContent; }
        public String getSkipReason() { return skipReason; }
    }

    public static class JobChangeReport {
        private final String jobId;
        private final String originalZipName;
        private final String generatedAt;
        private final List<String> detectedStacks;
        private final String combinedStackLabel;
        private final String primaryLanguage;
        private final Map<String, Integer> fileCountByLanguage;
        private final int totalFilesScanned;
        private final int totalFilesFixed;
        private final int totalIssuesFound;
        private final int totalIssuesResolved;
        private final int totalSkippedEntries;
        private final double fixHoursSaved;
        private final double scanHoursSaved;
        private final double hoursSaved;
        private final long promptTokens;
        private final long completionTokens;
        private final long totalTokens;
        private final String architecturePattern;
        private final String databasesAndInfra;
        private final List<String> warnings;
        private final Map<String, List<FileChangeEntry>> changesByFolder;
        private final List<FileChangeEntry> changes;

        public JobChangeReport(String jobId, String originalZipName, String generatedAt,
                               List<String> detectedStacks, String combinedStackLabel,
                               String primaryLanguage, Map<String, Integer> fileCountByLanguage,
                               int totalFilesScanned, int totalFilesFixed,
                               int totalIssuesFound, int totalIssuesResolved,
                               int totalSkippedEntries, double fixHoursSaved,
                               double scanHoursSaved, double hoursSaved,
                               long promptTokens, long completionTokens, long totalTokens,
                               String architecturePattern,
                               String databasesAndInfra,
                               List<String> warnings,
                               Map<String, List<FileChangeEntry>> changesByFolder,
                               List<FileChangeEntry> changes) {
            this.jobId = jobId;
            this.originalZipName = originalZipName;
            this.generatedAt = generatedAt;
            this.detectedStacks = detectedStacks;
            this.combinedStackLabel = combinedStackLabel;
            this.primaryLanguage = primaryLanguage;
            this.fileCountByLanguage = fileCountByLanguage;
            this.totalFilesScanned = totalFilesScanned;
            this.totalFilesFixed = totalFilesFixed;
            this.totalIssuesFound = totalIssuesFound;
            this.totalIssuesResolved = totalIssuesResolved;
            this.totalSkippedEntries = totalSkippedEntries;
            this.fixHoursSaved = fixHoursSaved;
            this.scanHoursSaved = scanHoursSaved;
            this.hoursSaved = hoursSaved;
            this.promptTokens = promptTokens;
            this.completionTokens = completionTokens;
            this.totalTokens = totalTokens;
            this.architecturePattern = architecturePattern;
            this.databasesAndInfra = databasesAndInfra;
            this.warnings = warnings != null ? warnings : Collections.emptyList();
            this.changesByFolder = changesByFolder;
            this.changes = changes;
        }

        public String getJobId() { return jobId; }
        public String getOriginalZipName() { return originalZipName; }
        public String getGeneratedAt() { return generatedAt; }
        public List<String> getDetectedStacks() { return detectedStacks; }
        public String getCombinedStackLabel() { return combinedStackLabel; }
        public String getPrimaryLanguage() { return primaryLanguage; }
        public Map<String, Integer> getFileCountByLanguage() { return fileCountByLanguage; }
        public int getTotalFilesScanned() { return totalFilesScanned; }
        public int getTotalFilesFixed() { return totalFilesFixed; }
        public int getFilesFixed() { return totalFilesFixed; }
        public int getTotalIssuesFound() { return totalIssuesFound; }
        public int getIssuesFound() { return totalIssuesFound; }
        public int getTotalIssuesResolved() { return totalIssuesResolved; }
        public int getIssuesFixed() { return totalIssuesResolved; }
        public int getTotalSkippedEntries() { return totalSkippedEntries; }
        public double getFixHoursSaved() { return fixHoursSaved; }
        public double getScanHoursSaved() { return scanHoursSaved; }
        public double getHoursSaved() { return hoursSaved; }
        public long getPromptTokens() { return promptTokens; }
        public long getCompletionTokens() { return completionTokens; }
        public long getTotalTokens() { return totalTokens; }
        public String getArchitecturePattern() { return architecturePattern; }
        public String getDatabasesAndInfra() { return databasesAndInfra; }
        public List<String> getWarnings() { return warnings; }
        public Map<String, List<FileChangeEntry>> getChangesByFolder() { return changesByFolder; }
        public List<FileChangeEntry> getChanges() { return changes; }
    }

    public JobChangeReport buildAndSaveReport(
            ZipWorkspaceService.JobWorkspace workspace,
            StackDetectorService.StackDetectionResult stack,
            Map<String, MultiStackAnalyzerService.FileAnalysisRecord> analysisRecords) throws IOException {
        return buildAndSaveReport(workspace, stack, analysisRecords, Collections.emptyList());
    }

    /**
     * Programmatically diffs originalDir vs fixedDir with java-diff-utils and persists report.json.
     * Only marks a file FIXED when normalized diff is non-empty AND it passed Pass 2 validation.
     */
    public JobChangeReport buildAndSaveReport(
            ZipWorkspaceService.JobWorkspace workspace,
            StackDetectorService.StackDetectionResult stack,
            Map<String, MultiStackAnalyzerService.FileAnalysisRecord> analysisRecords,
            List<String> warnings) throws IOException {

        List<FileChangeEntry> flatChanges = new ArrayList<>();
        Map<String, List<FileChangeEntry>> groupedByFolder = new TreeMap<>();

        int totalFilesFixed = 0;
        int totalIssuesFound = 0;
        int totalIssuesResolved = 0;
        double fixHoursRaw = 0.0;

        for (String relPath : workspace.getRelativeFilePaths()) {
            String folderPath = extractFolderPath(relPath);
            String fileName = extractFileName(relPath);

            MultiStackAnalyzerService.FileAnalysisRecord rec = analysisRecords.get(relPath);
            String language = rec != null ? rec.getLanguage() : "Other";
            List<MultiStackAnalyzerService.IssueItem> issues = rec != null ? rec.getIssues() : Collections.emptyList();
            totalIssuesFound += issues.size();

            if (rec != null && rec.isSkipped()) {
                FileChangeEntry entry = new FileChangeEntry(
                        folderPath, fileName, relPath, language, "SKIPPED",
                        Collections.emptyList(), Collections.emptyList(), "", "", "", rec.getSkipReason()
                );
                flatChanges.add(entry);
                groupedByFolder.computeIfAbsent(folderPath, k -> new ArrayList<>()).add(entry);
                continue;
            }

            Path origFile = workspace.getOriginalDir().resolve(relPath).normalize();
            Path fixedFile = workspace.getFixedDir().resolve(relPath).normalize();

            String origText = safeRead(origFile);
            String fixedText = safeRead(fixedFile);

            List<String> origLines = splitLines(origText);
            List<String> fixedLines = splitLines(fixedText);

            Patch<String> patch = DiffUtils.diff(origLines, fixedLines);
            List<Integer> linesChanged = extractChangedLineNumbers(patch);
            boolean normalizedDiffNonEmpty = !patch.getDeltas().isEmpty()
                    && !origText.replace("\r\n", "\n").trim().equals(fixedText.replace("\r\n", "\n").trim());
            boolean passedValidation = rec == null || rec.isValidated();
            boolean actuallyChanged = normalizedDiffNonEmpty && passedValidation;

            String unifiedDiff = "";
            if (actuallyChanged) {
                List<String> diffLines = UnifiedDiffUtils.generateUnifiedDiff(
                        "original/" + relPath,
                        "fixed/" + relPath,
                        origLines,
                        patch,
                        3
                );
                unifiedDiff = String.join("\n", diffLines);
                totalFilesFixed++;
                totalIssuesResolved += issues.size();
                for (MultiStackAnalyzerService.IssueItem iss : issues) {
                    iss.setResolved(true);
                    fixHoursRaw += severityHours(iss.getSeverity());
                }
            } else {
                for (MultiStackAnalyzerService.IssueItem iss : issues) {
                    iss.setResolved(false);
                }
            }

            String status = actuallyChanged ? "FIXED" : (!issues.isEmpty() ? "NEEDS_REVIEW" : "NO_ISSUES");
            // Include full content for diff viewer when changed (or capped preview when unchanged)
            String uiOrig = actuallyChanged ? origText : "";
            String uiFixed = actuallyChanged ? fixedText : "";

            FileChangeEntry entry = new FileChangeEntry(
                    folderPath, fileName, relPath, language, status,
                    issues, linesChanged, unifiedDiff, uiOrig, uiFixed, null
            );
            flatChanges.add(entry);
            groupedByFolder.computeIfAbsent(folderPath, k -> new ArrayList<>()).add(entry);
        }

        // Order folders: folders containing FIXED files first, then alphabetically
        Map<String, List<FileChangeEntry>> orderedFolders = new LinkedHashMap<>();
        groupedByFolder.entrySet().stream()
                .sorted(Comparator
                        .comparing((Map.Entry<String, List<FileChangeEntry>> e) ->
                                e.getValue().stream().noneMatch(f -> "FIXED".equals(f.getStatus())))
                        .thenComparing(Map.Entry::getKey))
                .forEach(e -> orderedFolders.put(e.getKey(), e.getValue()));

        double scanHoursRaw = Math.min(3.0, stack.getTotalFilesScanned() * 0.01);
        double fixHoursSaved = Math.round(fixHoursRaw * 10.0) / 10.0;
        double scanHoursSaved = Math.round(scanHoursRaw * 10.0) / 10.0;
        double hoursSaved = Math.round((fixHoursRaw + scanHoursRaw) * 10.0) / 10.0;
        TokenUsageService.TokenSnapshot tok = tokenUsageService.getJobUsage(workspace.getJobId());

        JobChangeReport report = new JobChangeReport(
                workspace.getJobId(),
                workspace.getOriginalZipName(),
                Instant.now().toString(),
                stack.getDetectedStacks(),
                stack.getCombinedStackLabel(),
                stack.getPrimaryLanguage(),
                stack.getFileCountByLanguage(),
                stack.getTotalFilesScanned(),
                totalFilesFixed,
                totalIssuesFound,
                totalIssuesResolved,
                workspace.getSkippedEntries().size(),
                fixHoursSaved,
                scanHoursSaved,
                hoursSaved,
                tok.promptTokens(),
                tok.completionTokens(),
                tok.totalTokens(),
                stack.getArchitecturePattern(),
                stack.getDatabasesAndInfra(),
                warnings,
                orderedFolders,
                flatChanges
        );

        // Save report.json inside /tmp/bug-analyser/{jobId}/report.json and cache in memory
        Path reportPath = workspace.getJobRoot().resolve("report.json");
        Files.writeString(reportPath, objectMapper.writeValueAsString(report), StandardCharsets.UTF_8);
        reportCache.put(workspace.getJobId(), report);
        return report;
    }

    public JobChangeReport getReport(String jobId) throws IOException {
        workspaceService.validateJobId(jobId);
        JobChangeReport cached = reportCache.get(jobId);
        if (cached != null) return cached;

        Path reportPath = workspaceService.getJobRoot(jobId).resolve("report.json");
        if (Files.exists(reportPath)) {
            return objectMapper.readValue(Files.readString(reportPath, StandardCharsets.UTF_8), JobChangeReport.class);
        }
        return null;
    }

    public byte[] getReportJsonBytes(String jobId) throws IOException {
        workspaceService.validateJobId(jobId);
        Path reportPath = workspaceService.getJobRoot(jobId).resolve("report.json");
        if (Files.exists(reportPath)) {
            return Files.readAllBytes(reportPath);
        }
        JobChangeReport report = getReport(jobId);
        if (report == null) return null;
        return objectMapper.writeValueAsBytes(report);
    }

    /**
     * Generates a clean, accurate PDF change report using Apache PDFBox.
     */
    public byte[] generatePdfReport(String jobId) throws IOException {
        JobChangeReport report = getReport(jobId);
        if (report == null) return null;

        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font boldFont = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDType1Font regularFont = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDType1Font monoFont = new PDType1Font(Standard14Fonts.FontName.COURIER);

            PdfCursor cursor = new PdfCursor(doc);
            cursor.writeLine(boldFont, 16, "Bug-Analyser-Ai - Folder-by-Folder Change Report");
            cursor.writeLine(regularFont, 10, "Job ID: " + report.getJobId());
            cursor.writeLine(regularFont, 10, "Archive: " + safeAscii(report.getOriginalZipName()) + "   Generated: " + report.getGeneratedAt());
            cursor.gap(8);

            cursor.writeLine(boldFont, 12, "Detected Tech Stack & Summary");
            cursor.writeLine(regularFont, 10, "Stacks: " + safeAscii(report.getCombinedStackLabel()));
            cursor.writeLine(regularFont, 10, "Primary Language: " + safeAscii(report.getPrimaryLanguage())
                    + "   Architecture: " + safeAscii(report.getArchitecturePattern()));
            cursor.writeLine(regularFont, 10, String.format(
                    "Files Scanned: %d | Files Fixed: %d | Issues Resolved: %d/%d | Hours Saved: %.1f hrs",
                    report.getTotalFilesScanned(), report.getTotalFilesFixed(),
                    report.getTotalIssuesResolved(), report.getTotalIssuesFound(),
                    report.getHoursSaved()));
            cursor.writeLine(regularFont, 8, String.format(
                    "(Fix Savings: %.1f hrs [CRITICAL=1.5h, HIGH=1.0h, MEDIUM=0.5h, LOW=0.25h] + Scan/Triage Savings: %.1f hrs)",
                    report.getFixHoursSaved(), report.getScanHoursSaved()));
            cursor.writeLine(regularFont, 9, String.format(
                    "Tokens Consumed: %,d (Prompt: %,d | Completion: %,d)",
                    report.getTotalTokens(), report.getPromptTokens(), report.getCompletionTokens()));
            cursor.gap(10);

            // Dedicated "Fixed Files & Code Changes" section
            List<FileChangeEntry> fixedEntries = report.getChanges().stream()
                    .filter(e -> "FIXED".equals(e.getStatus())).toList();
            cursor.writeLine(boldFont, 12, "Fixed Files & Code Changes (" + fixedEntries.size() + " file(s))");
            if (fixedEntries.isEmpty()) {
                cursor.writeLine(regularFont, 9, "No files required automated code modifications.");
            } else {
                for (FileChangeEntry entry : fixedEntries) {
                    cursor.gap(3);
                    cursor.writeLine(boldFont, 10, "[FIXED] " + safeAscii(entry.getFullRelativePath())
                            + " (" + safeAscii(entry.getLanguage()) + ") | Lines: " + formatLinesRange(entry.getLinesChanged()));
                    for (MultiStackAnalyzerService.IssueItem iss : entry.getIssues()) {
                        cursor.writeWrapped(regularFont, 8, "  - [" + safeAscii(iss.getSeverity()) + "] "
                                + safeAscii(iss.getBugType()) + " (L" + iss.getLineStart() + "): "
                                + safeAscii(iss.getDescription()));
                        if (iss.getFixExplanation() != null && !iss.getFixExplanation().isBlank()) {
                            cursor.writeWrapped(regularFont, 8, "    Fix: " + safeAscii(iss.getFixExplanation()));
                        }
                    }
                    if (!entry.getUnifiedDiff().isBlank()) {
                        String[] diffLines = entry.getUnifiedDiff().split("\n");
                        for (int i = 0; i < Math.min(25, diffLines.length); i++) {
                            cursor.writeWrapped(monoFont, 7, "    " + safeAscii(diffLines[i]));
                        }
                        if (diffLines.length > 25) {
                            cursor.writeLine(monoFont, 7, "    ... (" + (diffLines.length - 25) + " more diff lines)");
                        }
                    }
                }
            }
            cursor.gap(10);

            cursor.writeLine(boldFont, 12, "Folder-by-Folder Summary");
            for (Map.Entry<String, List<FileChangeEntry>> folder : report.getChangesByFolder().entrySet()) {
                long fFixed = folder.getValue().stream().filter(e -> "FIXED".equals(e.getStatus())).count();
                long fReview = folder.getValue().stream().filter(e -> "NEEDS_REVIEW".equals(e.getStatus())).count();
                if (fFixed == 0 && fReview == 0) continue;
                cursor.gap(3);
                cursor.writeLine(boldFont, 10, "Folder: " + safeAscii(folder.getKey())
                        + " (" + fFixed + " fixed, " + fReview + " needs review)");
                for (FileChangeEntry entry : folder.getValue()) {
                    if ("SKIPPED".equals(entry.getStatus()) || "NO_ISSUES".equals(entry.getStatus())) continue;
                    String lineInfo = entry.getLinesChanged().isEmpty() ? "" : " | Lines: " + formatLinesRange(entry.getLinesChanged());
                    cursor.writeLine(regularFont, 9, "  [" + entry.getStatus() + "] " + safeAscii(entry.getFileName())
                            + " (" + safeAscii(entry.getLanguage()) + ")" + lineInfo);
                    for (MultiStackAnalyzerService.IssueItem iss : entry.getIssues()) {
                        cursor.writeWrapped(regularFont, 8, "      - [" + safeAscii(iss.getSeverity()) + "] "
                                + safeAscii(iss.getBugType()) + " (L" + iss.getLineStart() + "): "
                                + safeAscii(iss.getDescription()));
                    }
                }
            }

            cursor.close();
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static class PdfCursor {
        private final PDDocument doc;
        private PDPageContentStream cs;
        private float y;
        private static final float MARGIN = 40f;
        private static final float TOP_Y = PDRectangle.A4.getHeight() - 40f;

        PdfCursor(PDDocument doc) throws IOException {
            this.doc = doc;
            newPage();
        }

        private void newPage() throws IOException {
            if (cs != null) cs.close();
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            cs = new PDPageContentStream(doc, page);
            y = TOP_Y;
        }

        void gap(float pts) throws IOException {
            y -= pts;
            if (y < 50f) newPage();
        }

        void writeLine(PDType1Font font, float size, String text) throws IOException {
            if (y < 50f) newPage();
            cs.beginText();
            cs.setFont(font, size);
            cs.newLineAtOffset(MARGIN, y);
            cs.showText(truncate(text, 105));
            cs.endText();
            y -= (size + 4f);
        }

        void writeWrapped(PDType1Font font, float size, String text) throws IOException {
            int maxChars = size <= 7.5f ? 115 : 95;
            String remaining = text;
            while (remaining.length() > maxChars) {
                writeLine(font, size, remaining.substring(0, maxChars));
                remaining = "        " + remaining.substring(maxChars);
            }
            if (!remaining.isEmpty()) {
                writeLine(font, size, remaining);
            }
        }

        void close() throws IOException {
            if (cs != null) cs.close();
        }

        private String truncate(String s, int max) {
            return s.length() <= max ? s : s.substring(0, max - 3) + "...";
        }
    }

    private List<Integer> extractChangedLineNumbers(Patch<String> patch) {
        Set<Integer> lines = new TreeSet<>();
        for (AbstractDelta<String> delta : patch.getDeltas()) {
            int start = delta.getSource().getPosition() + 1; // 1-indexed
            int size = Math.max(1, delta.getSource().size());
            for (int i = 0; i < size; i++) {
                lines.add(start + i);
            }
        }
        return new ArrayList<>(lines);
    }

    private List<String> splitLines(String content) {
        if (content == null || content.isEmpty()) return Collections.emptyList();
        return Arrays.asList(content.replace("\r\n", "\n").split("\n", -1));
    }

    private String extractFolderPath(String relPath) {
        int idx = relPath.lastIndexOf('/');
        return idx < 0 ? "./" : relPath.substring(0, idx + 1);
    }

    private String extractFileName(String relPath) {
        int idx = relPath.lastIndexOf('/');
        return idx < 0 ? relPath : relPath.substring(idx + 1);
    }

    private String safeRead(Path file) {
        try {
            if (!Files.exists(file)) return "";
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private double severityHours(String severity) {
        if (severity == null) return 0.5;
        return switch (severity.trim().toUpperCase(Locale.ROOT)) {
            case "CRITICAL" -> 1.5;
            case "HIGH" -> 1.0;
            case "LOW" -> 0.25;
            default -> 0.5;
        };
    }

    private String formatLinesRange(List<Integer> lines) {
        if (lines == null || lines.isEmpty()) return "-";
        if (lines.size() == 1) return "Line " + lines.get(0);
        return "Lines " + lines.get(0) + "-" + lines.get(lines.size() - 1) + " (" + lines + ")";
    }

    private String safeAscii(String s) {
        if (s == null) return "";
        return s.replaceAll("[^\\x20-\\x7E]", " ");
    }
}
