package com.bugplatform.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javaparser.StaticJavaParser;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;

/**
 * Pass 2 Mandatory Validation Gate.
 * Re-parses and validates every candidate fix before it is permitted into /fixed/.
 * Rejects truncated snippets, broken Java ASTs, invalid JSON/YAML, unbalanced brackets,
 * and unclosed string literals so an output archive is never corrupted.
 */
@Service
public class FixValidationService {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final Set<String> BRACE_LANGS = Set.of(
            ".js", ".jsx", ".mjs", ".cjs", ".ts", ".tsx",
            ".css", ".scss", ".go", ".rs", ".c", ".h", ".cpp", ".cc", ".hpp",
            ".cs", ".php", ".dart", ".kt", ".swift"
    );

    public record ValidationResult(boolean valid, String validator, String errorMessage) {
        public static ValidationResult ok(String validator) {
            return new ValidationResult(true, validator, null);
        }
        public static ValidationResult fail(String validator, String error) {
            return new ValidationResult(false, validator, error);
        }
    }

    public ValidationResult validate(String fileExtension, String originalCode, String candidateCode) {
        String ext = fileExtension != null ? fileExtension.toLowerCase(Locale.ROOT) : "";
        if (candidateCode == null || candidateCode.isBlank()) {
            return ValidationResult.fail("NonEmptyGate", "Candidate fix is null or empty.");
        }
        if (originalCode != null && originalCode.length() > 120 && candidateCode.length() < originalCode.length() * 0.4) {
            return ValidationResult.fail("TruncationGate",
                    "Candidate fix appears truncated (" + candidateCode.length() + " chars vs original " + originalCode.length() + " chars).");
        }

        if (ext.equals(".java")) {
            return validateJava(candidateCode);
        }
        if (ext.equals(".json")) {
            return validateJson(candidateCode);
        }
        if (ext.equals(".yml") || ext.equals(".yaml")) {
            return validateYaml(candidateCode);
        }
        if (ext.equals(".py")) {
            return validatePython(candidateCode);
        }
        if (BRACE_LANGS.contains(ext)) {
            return validateDelimiters(candidateCode, "BracketSyntaxGate(" + ext + ")");
        }
        if (ext.equals(".html") || ext.equals(".htm") || ext.equals(".vue") || ext.equals(".svelte")) {
            return validateHtmlLike(candidateCode);
        }
        return ValidationResult.ok("BasicNonEmptyGate");
    }

    private ValidationResult validateJava(String code) {
        try {
            StaticJavaParser.parse(code);
            return ValidationResult.ok("JavaParserAST");
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage().split("\n")[0] : "Java syntax error";
            return ValidationResult.fail("JavaParserAST", msg);
        }
    }

    private ValidationResult validateJson(String code) {
        try {
            objectMapper.readTree(code);
            return ValidationResult.ok("JacksonJSONParser");
        } catch (Exception e) {
            return ValidationResult.fail("JacksonJSONParser", e.getMessage());
        }
    }

    private ValidationResult validateYaml(String code) {
        try {
            Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
            for (Object ignored : yaml.loadAll(code)) {
                // Consume all YAML documents to validate syntax fully
            }
            return ValidationResult.ok("SnakeYAMLParser");
        } catch (Exception e) {
            return ValidationResult.fail("SnakeYAMLParser", e.getMessage());
        }
    }

    private ValidationResult validatePython(String code) {
        // Check triple-quoted strings + balanced (), [], {} ignoring comments & strings
        String[] lines = code.split("\n", -1);
        Deque<Character> stack = new ArrayDeque<>();
        boolean inSingleTriple = false;
        boolean inDoubleTriple = false;

        for (int lineIdx = 0; lineIdx < lines.length; lineIdx++) {
            String line = lines[lineIdx];
            int lineNo = lineIdx + 1;
            boolean inSingle = false;
            boolean inDouble = false;

            for (int i = 0; i < line.length(); i++) {
                char ch = line.charAt(i);
                char next = i + 1 < line.length() ? line.charAt(i + 1) : '\0';
                char next2 = i + 2 < line.length() ? line.charAt(i + 2) : '\0';

                if (inSingleTriple) {
                    if (ch == '\'' && next == '\'' && next2 == '\'') { inSingleTriple = false; i += 2; }
                    continue;
                }
                if (inDoubleTriple) {
                    if (ch == '"' && next == '"' && next2 == '"') { inDoubleTriple = false; i += 2; }
                    continue;
                }
                if (inSingle) {
                    if (ch == '\\') { i++; continue; }
                    if (ch == '\'') inSingle = false;
                    continue;
                }
                if (inDouble) {
                    if (ch == '\\') { i++; continue; }
                    if (ch == '"') inDouble = false;
                    continue;
                }
                if (ch == '#') break; // rest of line is comment
                if (ch == '\'' && next == '\'' && next2 == '\'') { inSingleTriple = true; i += 2; continue; }
                if (ch == '"' && next == '"' && next2 == '"') { inDoubleTriple = true; i += 2; continue; }
                if (ch == '\'') { inSingle = true; continue; }
                if (ch == '"') { inDouble = true; continue; }

                if (ch == '(' || ch == '[' || ch == '{') {
                    stack.push(ch);
                } else if (ch == ')' || ch == ']' || ch == '}') {
                    if (stack.isEmpty() || !matches(stack.peek(), ch)) {
                        return ValidationResult.fail("PythonSyntaxGate",
                                "Unmatched closing '" + ch + "' at line " + lineNo + ".");
                    }
                    stack.pop();
                }
            }
            if (inSingle || inDouble) {
                return ValidationResult.fail("PythonSyntaxGate",
                        "Unclosed string literal at line " + lineNo + ".");
            }
        }
        if (inSingleTriple || inDoubleTriple) {
            return ValidationResult.fail("PythonSyntaxGate", "Unclosed triple-quoted string.");
        }
        if (!stack.isEmpty()) {
            return ValidationResult.fail("PythonSyntaxGate",
                    "Unclosed delimiter '" + stack.peek() + "' at end of file.");
        }
        return ValidationResult.ok("PythonSyntaxGate");
    }

    private ValidationResult validateDelimiters(String code, String validatorName) {
        Deque<Character> stack = new ArrayDeque<>();
        boolean inBlockComment = false;
        boolean inSingle = false;
        boolean inDouble = false;
        boolean inTemplate = false;
        int lineNo = 1;

        for (int i = 0; i < code.length(); i++) {
            char ch = code.charAt(i);
            char next = i + 1 < code.length() ? code.charAt(i + 1) : '\0';
            if (ch == '\n') { lineNo++; }

            if (inBlockComment) {
                if (ch == '*' && next == '/') { inBlockComment = false; i++; }
                continue;
            }
            if (inSingle) {
                if (ch == '\\') { i++; continue; }
                if (ch == '\'') inSingle = false;
                else if (ch == '\n') inSingle = false; // avoid cascading on regex/apostrophe quirks
                continue;
            }
            if (inDouble) {
                if (ch == '\\') { i++; continue; }
                if (ch == '"') inDouble = false;
                else if (ch == '\n') inDouble = false;
                continue;
            }
            if (inTemplate) {
                if (ch == '\\') { i++; continue; }
                if (ch == '`') inTemplate = false;
                continue;
            }
            if (ch == '/' && next == '/') {
                while (i < code.length() && code.charAt(i) != '\n') i++;
                lineNo++;
                continue;
            }
            if (ch == '/' && next == '*') {
                inBlockComment = true;
                i++;
                continue;
            }
            if (ch == '\'') { inSingle = true; continue; }
            if (ch == '"') { inDouble = true; continue; }
            if (ch == '`') { inTemplate = true; continue; }

            if (ch == '(' || ch == '[' || ch == '{') {
                stack.push(ch);
            } else if (ch == ')' || ch == ']' || ch == '}') {
                if (stack.isEmpty() || !matches(stack.peek(), ch)) {
                    return ValidationResult.fail(validatorName,
                            "Unmatched closing '" + ch + "' at line " + lineNo + ".");
                }
                stack.pop();
            }
        }
        if (inBlockComment) {
            return ValidationResult.fail(validatorName, "Unclosed block comment /* ... */.");
        }
        if (!stack.isEmpty()) {
            return ValidationResult.fail(validatorName,
                    "Unclosed delimiter '" + stack.peek() + "' at end of file.");
        }
        return ValidationResult.ok(validatorName);
    }

    private ValidationResult validateHtmlLike(String code) {
        String lower = code.toLowerCase(Locale.ROOT);
        int openScripts = countOccurrences(lower, "<script");
        int closeScripts = countOccurrences(lower, "</script>");
        if (openScripts != closeScripts) {
            return ValidationResult.fail("HtmlScriptTagGate",
                    "Mismatched <script> tags (" + openScripts + " opened, " + closeScripts + " closed).");
        }
        return ValidationResult.ok("HtmlScriptTagGate");
    }

    private boolean matches(char open, char close) {
        return (open == '(' && close == ')')
                || (open == '[' && close == ']')
                || (open == '{' && close == '}');
    }

    private int countOccurrences(String haystack, String needle) {
        int count = 0, idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) != -1) {
            count++;
            idx += needle.length();
        }
        return count;
    }
}
