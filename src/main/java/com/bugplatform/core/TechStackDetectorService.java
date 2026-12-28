package com.bugplatform.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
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
 * Content-aware Tech Stack, Architecture, Database, Infrastructure & Algorithm Detector.
 * Reads actual manifest files (package.json, pom.xml, build.gradle*, requirements.txt,
 * pyproject.toml, Pipfile, go.mod, Cargo.toml, composer.json, Gemfile, *.csproj, pubspec.yaml,
 * Dockerfile, docker-compose*.yml) and real source code instead of guessing from filenames.
 */
@Service
public class TechStackDetectorService {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final Set<String> IGNORED_DIRS = Set.of(
            ".git", ".hg", ".svn", "node_modules", "target", "build", "dist", "out",
            ".next", ".nuxt", ".output", "venv", ".venv", "env", "__pycache__",
            ".pytest_cache", ".mypy_cache", "__macosx", ".idea", ".vscode", ".gradle",
            "vendor", "bower_components", "coverage", ".turbo", ".cache", "bin", "obj",
            "pods", ".dart_tool", ".terraform"
    );

    private static final Set<String> BINARY_EXTENSIONS = Set.of(
            ".png", ".jpg", ".jpeg", ".gif", ".webp", ".ico", ".bmp", ".svg", ".tiff",
            ".pdf", ".zip", ".tar", ".gz", ".bz2", ".7z", ".rar", ".jar", ".war", ".ear",
            ".class", ".pyc", ".pyo", ".so", ".dll", ".dylib", ".exe", ".bin", ".o", ".a",
            ".mp3", ".mp4", ".wav", ".avi", ".mov", ".webm", ".ogg",
            ".woff", ".woff2", ".ttf", ".eot", ".otf",
            ".db", ".sqlite", ".sqlite3", ".lock", ".map", ".wasm"
    );

    private static final Map<String, String> EXTENSION_TO_LANGUAGE = new LinkedHashMap<>();
    static {
        EXTENSION_TO_LANGUAGE.put(".java", "Java");
        EXTENSION_TO_LANGUAGE.put(".kt", "Kotlin");
        EXTENSION_TO_LANGUAGE.put(".kts", "Kotlin");
        EXTENSION_TO_LANGUAGE.put(".scala", "Scala");
        EXTENSION_TO_LANGUAGE.put(".groovy", "Groovy");
        EXTENSION_TO_LANGUAGE.put(".ts", "TypeScript");
        EXTENSION_TO_LANGUAGE.put(".tsx", "TypeScript (TSX)");
        EXTENSION_TO_LANGUAGE.put(".mts", "TypeScript");
        EXTENSION_TO_LANGUAGE.put(".cts", "TypeScript");
        EXTENSION_TO_LANGUAGE.put(".js", "JavaScript");
        EXTENSION_TO_LANGUAGE.put(".jsx", "JavaScript (JSX)");
        EXTENSION_TO_LANGUAGE.put(".mjs", "JavaScript");
        EXTENSION_TO_LANGUAGE.put(".cjs", "JavaScript");
        EXTENSION_TO_LANGUAGE.put(".py", "Python");
        EXTENSION_TO_LANGUAGE.put(".ipynb", "Jupyter Notebook (Python)");
        EXTENSION_TO_LANGUAGE.put(".go", "Go");
        EXTENSION_TO_LANGUAGE.put(".rs", "Rust");
        EXTENSION_TO_LANGUAGE.put(".c", "C");
        EXTENSION_TO_LANGUAGE.put(".h", "C/C++ Header");
        EXTENSION_TO_LANGUAGE.put(".cpp", "C++");
        EXTENSION_TO_LANGUAGE.put(".cc", "C++");
        EXTENSION_TO_LANGUAGE.put(".cxx", "C++");
        EXTENSION_TO_LANGUAGE.put(".hpp", "C++");
        EXTENSION_TO_LANGUAGE.put(".cs", "C#");
        EXTENSION_TO_LANGUAGE.put(".rb", "Ruby");
        EXTENSION_TO_LANGUAGE.put(".php", "PHP");
        EXTENSION_TO_LANGUAGE.put(".swift", "Swift");
        EXTENSION_TO_LANGUAGE.put(".dart", "Dart");
        EXTENSION_TO_LANGUAGE.put(".r", "R");
        EXTENSION_TO_LANGUAGE.put(".m", "Objective-C");
        EXTENSION_TO_LANGUAGE.put(".lua", "Lua");
        EXTENSION_TO_LANGUAGE.put(".pl", "Perl");
        EXTENSION_TO_LANGUAGE.put(".ex", "Elixir");
        EXTENSION_TO_LANGUAGE.put(".exs", "Elixir");
        EXTENSION_TO_LANGUAGE.put(".html", "HTML");
        EXTENSION_TO_LANGUAGE.put(".htm", "HTML");
        EXTENSION_TO_LANGUAGE.put(".css", "CSS");
        EXTENSION_TO_LANGUAGE.put(".scss", "SCSS");
        EXTENSION_TO_LANGUAGE.put(".sass", "SASS");
        EXTENSION_TO_LANGUAGE.put(".less", "LESS");
        EXTENSION_TO_LANGUAGE.put(".vue", "Vue SFC");
        EXTENSION_TO_LANGUAGE.put(".svelte", "Svelte");
        EXTENSION_TO_LANGUAGE.put(".astro", "Astro");
        EXTENSION_TO_LANGUAGE.put(".sql", "SQL");
        EXTENSION_TO_LANGUAGE.put(".sh", "Shell");
        EXTENSION_TO_LANGUAGE.put(".bash", "Shell");
        EXTENSION_TO_LANGUAGE.put(".zsh", "Shell");
        EXTENSION_TO_LANGUAGE.put(".ps1", "PowerShell");
        EXTENSION_TO_LANGUAGE.put(".graphql", "GraphQL");
        EXTENSION_TO_LANGUAGE.put(".gql", "GraphQL");
        EXTENSION_TO_LANGUAGE.put(".proto", "Protocol Buffers");
        EXTENSION_TO_LANGUAGE.put(".tf", "Terraform (HCL)");
        EXTENSION_TO_LANGUAGE.put(".sol", "Solidity");
    }

    // Track primary coding languages (for percentage calculation, excluding config/markup noise if code exists)
    private static final Set<String> CORE_CODE_LANGUAGES = Set.of(
            "Java", "Kotlin", "Scala", "Groovy", "TypeScript", "TypeScript (TSX)",
            "JavaScript", "JavaScript (JSX)", "Python", "Jupyter Notebook (Python)",
            "Go", "Rust", "C", "C++", "C#", "Ruby", "PHP", "Swift", "Dart",
            "R", "Objective-C", "Lua", "Perl", "Elixir", "Vue SFC", "Svelte", "Astro", "Solidity"
    );

    public static class TechStackReport {
        private final String languages;
        private final String frontendStack;
        private final String backendStack;
        private final String databasesAndInfra;
        private final String buildAndTesting;
        private final String algorithms;
        private final String architecturePattern;
        private final int totalFilesScanned;
        private final int totalSourceFiles;
        private final long totalLinesOfCode;
        private final Map<String, Integer> languageFileCounts;
        private final List<String> detectedManifests;
        private final List<String> evidence;
        private final String summary;

        public TechStackReport(
                String languages,
                String frontendStack,
                String backendStack,
                String databasesAndInfra,
                String buildAndTesting,
                String algorithms,
                String architecturePattern,
                int totalFilesScanned,
                int totalSourceFiles,
                long totalLinesOfCode,
                Map<String, Integer> languageFileCounts,
                List<String> detectedManifests,
                List<String> evidence,
                String summary) {
            this.languages = languages;
            this.frontendStack = frontendStack;
            this.backendStack = backendStack;
            this.databasesAndInfra = databasesAndInfra;
            this.buildAndTesting = buildAndTesting;
            this.algorithms = algorithms;
            this.architecturePattern = architecturePattern;
            this.totalFilesScanned = totalFilesScanned;
            this.totalSourceFiles = totalSourceFiles;
            this.totalLinesOfCode = totalLinesOfCode;
            this.languageFileCounts = languageFileCounts;
            this.detectedManifests = detectedManifests;
            this.evidence = evidence;
            this.summary = summary;
        }

        public String getLanguages() { return languages; }
        public String getFrontendStack() { return frontendStack; }
        public String getBackendStack() { return backendStack; }
        public String getDatabasesAndInfra() { return databasesAndInfra; }
        public String getBuildAndTesting() { return buildAndTesting; }
        public String getAlgorithms() { return algorithms; }
        public String getArchitecturePattern() { return architecturePattern; }
        public int getTotalFilesScanned() { return totalFilesScanned; }
        public int getTotalSourceFiles() { return totalSourceFiles; }
        public long getTotalLinesOfCode() { return totalLinesOfCode; }
        public Map<String, Integer> getLanguageFileCounts() { return languageFileCounts; }
        public List<String> getDetectedManifests() { return detectedManifests; }
        public List<String> getEvidence() { return evidence; }
        public String getSummary() { return summary; }

        public Map<String, String> toEcosystemMap() {
            Map<String, String> map = new LinkedHashMap<>();
            map.put("languages", languages);
            map.put("frontendStack", frontendStack);
            map.put("backendStack", backendStack);
            map.put("databasesAndInfra", databasesAndInfra);
            map.put("buildAndTesting", buildAndTesting);
            map.put("algorithms", algorithms);
            map.put("architecturePattern", architecturePattern);
            map.put("summary", summary);
            return map;
        }
    }

    /**
     * Deeply analyzes an extracted repository directory by inspecting all manifests, configs,
     * and actual source file contents.
     */
    public TechStackReport analyzeRepository(File rootDir) {
        if (rootDir == null || !rootDir.exists() || !rootDir.isDirectory()) {
            return new TechStackReport("Unknown", "None Detected", "None Detected", "None Detected",
                    "None Detected", "Standard Operations", "Unknown", 0, 0, 0,
                    Collections.emptyMap(), Collections.emptyList(), Collections.emptyList(),
                    "Repository directory not available.");
        }

        Path rootPath = rootDir.toPath().toAbsolutePath().normalize();
        List<File> allFiles = new ArrayList<>();
        collectFiles(rootDir, allFiles, 0);

        Map<String, Integer> langFileCounts = new LinkedHashMap<>();
        Map<String, Long> langLineCounts = new LinkedHashMap<>();
        Set<String> frontendStack = new LinkedHashSet<>();
        Set<String> backendStack = new LinkedHashSet<>();
        Set<String> dbAndInfra = new LinkedHashSet<>();
        Set<String> buildAndTesting = new LinkedHashSet<>();
        Map<String, String> algorithmEvidence = new LinkedHashMap<>();
        List<String> detectedManifests = new ArrayList<>();
        List<String> evidence = new ArrayList<>();

        long totalLoc = 0;
        int totalSourceFiles = 0;
        boolean hasDockerfile = false;
        boolean hasKubernetes = false;
        boolean hasCiCd = false;
        boolean hasMonorepoApps = false;
        int manifestSubdirs = 0;
        boolean hasControllers = false;
        boolean hasServices = false;
        boolean hasRepositories = false;
        boolean hasComponents = false;
        boolean hasRoutes = false;
        boolean hasModels = false;
        boolean hasTemplates = false;
        boolean hasGraphql = false;
        boolean hasGrpc = false;
        boolean hasMicroserviceHints = false;
        boolean hasStaticHtmlApp = false;
        Set<String> codeEvidenceFlags = new HashSet<>();

        int sourceContentReadLimit = 250; // cap deep source body reads for huge repos
        int sourceContentReads = 0;

        for (File file : allFiles) {
            String relPath = rootPath.relativize(file.toPath().toAbsolutePath().normalize()).toString().replace("\\", "/");
            String lowerRel = relPath.toLowerCase();
            String fileName = file.getName();
            String lowerName = fileName.toLowerCase();

            // Skip minified bundles & lock files for language stats
            if (isMinifiedOrGenerated(lowerName, lowerRel)) {
                continue;
            }

            // Detect architectural folder signals
            if (lowerRel.contains("/controllers/") || lowerRel.contains("/controller/") || lowerName.endsWith("controller.java") || lowerName.endsWith("controller.ts") || lowerName.endsWith("controller.js")) {
                hasControllers = true;
            }
            if (lowerRel.contains("/services/") || lowerRel.contains("/service/") || lowerName.endsWith("service.java") || lowerName.endsWith("service.ts")) {
                hasServices = true;
            }
            if (lowerRel.contains("/repositories/") || lowerRel.contains("/repository/") || lowerRel.contains("/dao/") || lowerName.endsWith("repository.java")) {
                hasRepositories = true;
            }
            if (lowerRel.contains("/components/") || lowerRel.contains("/pages/") || lowerRel.contains("/app/")) {
                hasComponents = true;
            }
            if (lowerRel.contains("/routes/") || lowerRel.contains("/routers/") || lowerName.equals("urls.py")) {
                hasRoutes = true;
            }
            if (lowerRel.contains("/models/") || lowerRel.contains("/entities/") || lowerRel.contains("/entity/") || lowerRel.contains("/schemas/")) {
                hasModels = true;
            }
            if (lowerRel.contains("/templates/") || lowerName.endsWith(".ejs") || lowerName.endsWith(".hbs") || lowerName.endsWith(".jinja2")) {
                hasTemplates = true;
            }
            if (lowerRel.contains(".github/workflows/")) {
                hasCiCd = true;
                buildAndTesting.add("GitHub Actions CI/CD");
            }
            if (lowerName.equals(".gitlab-ci.yml")) {
                hasCiCd = true;
                buildAndTesting.add("GitLab CI/CD");
            }
            if (lowerName.equals("jenkinsfile")) {
                hasCiCd = true;
                buildAndTesting.add("Jenkins CI/CD");
            }
            if (lowerName.equals("vercel.json")) {
                dbAndInfra.add("Vercel");
            }
            if (lowerName.equals("netlify.toml")) {
                dbAndInfra.add("Netlify");
            }
            if (lowerName.equals("render.yaml")) {
                dbAndInfra.add("Render");
            }
            if (lowerName.equals("railway.json") || lowerName.equals("railway.toml")) {
                dbAndInfra.add("Railway");
            }
            if (lowerName.equals("procfile")) {
                dbAndInfra.add("Heroku / Procfile");
            }
            if (lowerName.equals("schema.prisma")) {
                backendStack.add("Prisma ORM");
                evidence.add("Found Prisma schema at " + relPath);
            }
            if (lowerName.equals("manage.py")) {
                backendStack.add("Django (Python)");
                evidence.add("Found Django manage.py at " + relPath);
            }
            if (lowerName.equals("next.config.js") || lowerName.equals("next.config.mjs") || lowerName.equals("next.config.ts")) {
                frontendStack.add("Next.js");
                evidence.add("Found Next.js config: " + relPath);
            }
            if (lowerName.startsWith("vite.config.")) {
                buildAndTesting.add("Vite");
            }
            if (lowerName.startsWith("webpack.config.")) {
                buildAndTesting.add("Webpack");
            }
            if (lowerName.startsWith("tailwind.config.")) {
                frontendStack.add("Tailwind CSS");
            }
            if (lowerName.equals("angular.json")) {
                frontendStack.add("Angular");
                evidence.add("Found angular.json at " + relPath);
            }
            if (lowerName.equals("nuxt.config.ts") || lowerName.equals("nuxt.config.js")) {
                frontendStack.add("Nuxt.js");
                evidence.add("Found Nuxt config: " + relPath);
            }
            if (lowerName.equals("svelte.config.js") || lowerName.equals("svelte.config.ts")) {
                frontendStack.add("Svelte / SvelteKit");
            }
            if (lowerName.equals("tsconfig.json")) {
                buildAndTesting.add("TypeScript Compiler (tsc)");
            }
            if (lowerName.equals("mvnw") || lowerName.equals("mvnw.cmd")) {
                buildAndTesting.add("Maven Wrapper");
            }
            if (lowerName.equals("gradlew") || lowerName.equals("gradlew.bat")) {
                buildAndTesting.add("Gradle Wrapper");
            }
            if (lowerName.equals("makefile") || lowerName.equals("cmakelists.txt")) {
                buildAndTesting.add(lowerName.equals("cmakelists.txt") ? "CMake" : "Make");
            }

            // Detect manifests and parse actual contents!
            if (isManifestFile(lowerName, lowerRel)) {
                String content = safeReadFile(file, 256_000);
                if (!content.isEmpty()) {
                    detectedManifests.add(relPath);
                    if (relPath.contains("/")) manifestSubdirs++;
                    if (lowerName.equals("package.json")) {
                        parsePackageJson(content, relPath, frontendStack, backendStack, dbAndInfra, buildAndTesting, evidence);
                    } else if (lowerName.equals("pom.xml")) {
                        parsePomXml(content, relPath, backendStack, frontendStack, dbAndInfra, buildAndTesting, evidence);
                    } else if (lowerName.equals("build.gradle") || lowerName.equals("build.gradle.kts")) {
                        parseGradle(content, relPath, lowerName.endsWith(".kts"), backendStack, frontendStack, dbAndInfra, buildAndTesting, evidence);
                    } else if (lowerName.equals("requirements.txt") || lowerName.startsWith("requirements-") && lowerName.endsWith(".txt")) {
                        parsePythonDeps(content, relPath, frontendStack, backendStack, dbAndInfra, buildAndTesting, evidence);
                    } else if (lowerName.equals("pyproject.toml") || lowerName.equals("pipfile") || lowerName.equals("setup.py") || lowerName.equals("environment.yml") || lowerName.equals("environment.yaml")) {
                        parsePythonDeps(content, relPath, frontendStack, backendStack, dbAndInfra, buildAndTesting, evidence);
                    } else if (lowerName.equals("go.mod")) {
                        parseGoMod(content, relPath, backendStack, dbAndInfra, buildAndTesting, evidence);
                    } else if (lowerName.equals("cargo.toml")) {
                        parseCargoToml(content, relPath, frontendStack, backendStack, dbAndInfra, buildAndTesting, evidence);
                    } else if (lowerName.equals("composer.json")) {
                        parseComposerJson(content, relPath, frontendStack, backendStack, dbAndInfra, buildAndTesting, evidence);
                    } else if (lowerName.equals("gemfile")) {
                        parseGemfile(content, relPath, backendStack, dbAndInfra, buildAndTesting, evidence);
                    } else if (lowerName.endsWith(".csproj")) {
                        parseCsproj(content, relPath, frontendStack, backendStack, dbAndInfra, buildAndTesting, evidence);
                    } else if (lowerName.equals("pubspec.yaml")) {
                        parsePubspec(content, relPath, frontendStack, backendStack, dbAndInfra, buildAndTesting, evidence);
                    } else if (lowerName.equals("dockerfile") || lowerName.startsWith("dockerfile.")) {
                        hasDockerfile = true;
                        parseDockerfile(content, relPath, dbAndInfra, backendStack, evidence);
                    } else if (lowerName.startsWith("docker-compose") && (lowerName.endsWith(".yml") || lowerName.endsWith(".yaml"))) {
                        hasDockerfile = true;
                        parseDockerCompose(content, relPath, dbAndInfra, evidence);
                        if (countMatches(content, "(?m)^\\s{2}[a-zA-Z0-9_-]+:\\s*$") >= 3) {
                            hasMicroserviceHints = true;
                        }
                    } else if (lowerName.equals("application.properties") || lowerName.equals("application.yml") || lowerName.equals("application.yaml")) {
                        parseSpringConfig(content, relPath, dbAndInfra, backendStack, evidence);
                    } else if (lowerName.endsWith(".yml") || lowerName.endsWith(".yaml")) {
                        if (content.contains("apiVersion:") && content.contains("kind:") &&
                                (content.contains("Deployment") || content.contains("StatefulSet") || content.contains("Ingress"))) {
                            hasKubernetes = true;
                            dbAndInfra.add("Kubernetes");
                            evidence.add("Found Kubernetes manifest: " + relPath);
                        }
                    }
                }
            }

            // Detect extension -> language
            String ext = getExtension(lowerName);
            if (BINARY_EXTENSIONS.contains(ext)) {
                continue;
            }
            if (lowerName.equals("dockerfile") || lowerName.startsWith("dockerfile.")) {
                langFileCounts.merge("Dockerfile", 1, Integer::sum);
                continue;
            }
            String lang = EXTENSION_TO_LANGUAGE.get(ext);
            if (lang != null) {
                if (lang.equals("GraphQL")) hasGraphql = true;
                if (lang.equals("Protocol Buffers")) hasGrpc = true;
                if (lang.equals("HTML")) hasStaticHtmlApp = true;

                // Normalize JSX/TSX for display count clarity
                String normalizedLang = normalizeLanguage(lang);
                langFileCounts.merge(normalizedLang, 1, Integer::sum);
                totalSourceFiles++;

                // Read source content to count LOC accurately and run content-based detection
                if (sourceContentReads < sourceContentReadLimit && file.length() <= 250_000) {
                    String content = safeReadFile(file, 250_000);
                    if (!content.isEmpty()) {
                        sourceContentReads++;
                        long lines = content.lines().filter(l -> !l.trim().isEmpty()).count();
                        totalLoc += lines;
                        langLineCounts.merge(normalizedLang, lines, Long::sum);

                        detectStackFromSourceContent(normalizedLang, content, relPath,
                                frontendStack, backendStack, dbAndInfra, buildAndTesting, codeEvidenceFlags);
                        detectAlgorithmsFromContent(content, relPath, normalizedLang, algorithmEvidence);
                    }
                }
            }
        }

        if (hasDockerfile) dbAndInfra.add("Docker");
        if (hasGraphql) backendStack.add("GraphQL");
        if (hasGrpc) backendStack.add("gRPC");
        if (manifestSubdirs >= 2) hasMonorepoApps = true;

        // If HTML + CSS/JS with no JS framework, report accurately
        if (hasStaticHtmlApp && frontendStack.isEmpty() &&
                (langFileCounts.containsKey("HTML") || langFileCounts.containsKey("CSS"))) {
            if (langFileCounts.containsKey("JavaScript")) {
                frontendStack.add("Vanilla HTML/CSS/JavaScript");
            } else {
                frontendStack.add("Static HTML/CSS");
            }
        }

        // Format languages sorted by LOC (or file count when LOC ties/zero), with real percentages
        String languagesSummary = formatLanguagesSummary(langFileCounts, langLineCounts);

        // If backend stack is empty, deduce cleanly from primary language without lying
        if (backendStack.isEmpty()) {
            if (codeEvidenceFlags.contains("java_stdlib_server")) backendStack.add("Java (Core / Standard Library)");
            else if (codeEvidenceFlags.contains("python_script") && !frontendStack.contains("Vanilla HTML/CSS/JavaScript")) {
                backendStack.add("Python (Script / Library)");
            } else if (langFileCounts.containsKey("Java") && frontendStack.isEmpty()) {
                backendStack.add("Java (Core / Console / Library)");
            } else if (langFileCounts.containsKey("Python") && !frontendStack.contains("Streamlit") && !frontendStack.contains("Gradio")) {
                backendStack.add("Python (Standalone / CLI)");
            } else if (langFileCounts.containsKey("Go")) {
                backendStack.add("Go (Standard Library)");
            } else if (langFileCounts.containsKey("Rust")) {
                backendStack.add("Rust (Standalone / Crate)");
            } else if (langFileCounts.containsKey("C++") || langFileCounts.containsKey("C")) {
                backendStack.add("C/C++ Native");
            }
        }

        // Architecture classification
        String architecture = classifyArchitecture(
                !frontendStack.isEmpty(),
                !backendStack.isEmpty() && !backendStack.contains("Vanilla HTML/CSS/JavaScript"),
                hasMonorepoApps,
                hasMicroserviceHints || hasKubernetes,
                hasControllers && (hasServices || hasRepositories),
                hasComponents,
                hasRoutes,
                hasModels,
                hasTemplates,
                frontendStack,
                backendStack,
                langFileCounts
        );

        String frontendStr = frontendStack.isEmpty() ? "None Detected" : String.join(", ", frontendStack);
        String backendStr = backendStack.isEmpty() ? "None Detected" : String.join(", ", backendStack);
        String dbInfraStr = dbAndInfra.isEmpty() ? "None Detected" : String.join(", ", dbAndInfra);
        String buildStr = buildAndTesting.isEmpty() ? "None Detected" : String.join(", ", buildAndTesting);

        String algoStr;
        if (algorithmEvidence.isEmpty()) {
            algoStr = "Standard Application / CRUD Logic";
        } else {
            algoStr = algorithmEvidence.entrySet().stream()
                    .limit(6)
                    .map(e -> e.getKey() + " [" + e.getValue() + "]")
                    .collect(Collectors.joining(", "));
        }

        String summary = String.format(
                "%s | %d source files (%d LOC) | Manifests: %s | Frontend: %s | Backend: %s | DB/Infra: %s",
                architecture,
                totalSourceFiles,
                totalLoc,
                detectedManifests.isEmpty() ? "None (source-inferred)" : String.join(", ", detectedManifests.stream().limit(5).toList()),
                frontendStr,
                backendStr,
                dbInfraStr
        );

        // Sort langFileCounts descending by count
        Map<String, Integer> sortedCounts = langFileCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));

        return new TechStackReport(
                languagesSummary,
                frontendStr,
                backendStr,
                dbInfraStr,
                buildStr,
                algoStr,
                architecture,
                allFiles.size(),
                totalSourceFiles,
                totalLoc,
                sortedCounts,
                detectedManifests,
                evidence.stream().distinct().limit(25).toList(),
                summary
        );
    }

    /**
     * Fallback filename-only analyzer (used only when no File directory is available).
     * Never misclassifies React/Angular/Vue from "package.json" filename alone.
     */
    public TechStackReport analyzeFromFileNamesOnly(List<String> fileNames) {
        if (fileNames == null || fileNames.isEmpty()) {
            return new TechStackReport("Unknown", "None Detected", "None Detected", "None Detected",
                    "None Detected", "Standard Operations", "Unknown", 0, 0, 0,
                    Collections.emptyMap(), Collections.emptyList(), Collections.emptyList(),
                    "No files provided.");
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        Set<String> frontend = new LinkedHashSet<>();
        Set<String> backend = new LinkedHashSet<>();
        Set<String> build = new LinkedHashSet<>();
        List<String> manifests = new ArrayList<>();

        for (String raw : fileNames) {
            if (raw == null) continue;
            String normalized = raw.replace("\\", "/");
            String lower = normalized.toLowerCase();
            if (shouldIgnorePath(lower)) continue;
            if (lower.endsWith("/")) continue;

            String name = normalized.contains("/") ? normalized.substring(normalized.lastIndexOf('/') + 1) : normalized;
            String lowerName = name.toLowerCase();

            if (lowerName.equals("pom.xml")) { backend.add("Java Maven Project"); build.add("Apache Maven"); manifests.add(normalized); }
            else if (lowerName.equals("build.gradle") || lowerName.equals("build.gradle.kts")) { backend.add("JVM Gradle Project"); build.add("Gradle"); manifests.add(normalized); }
            else if (lowerName.equals("package.json")) { build.add("Node.js / NPM"); manifests.add(normalized); }
            else if (lowerName.equals("requirements.txt") || lowerName.equals("pyproject.toml") || lowerName.equals("pipfile")) { backend.add("Python Project"); manifests.add(normalized); }
            else if (lowerName.equals("go.mod")) { backend.add("Go Module"); manifests.add(normalized); }
            else if (lowerName.equals("cargo.toml")) { backend.add("Rust Cargo Project"); manifests.add(normalized); }
            else if (lowerName.equals("composer.json")) { backend.add("PHP Composer Project"); manifests.add(normalized); }
            else if (lowerName.equals("gemfile")) { backend.add("Ruby Bundler Project"); manifests.add(normalized); }
            else if (lowerName.endsWith(".csproj")) { backend.add(".NET / C# Project"); manifests.add(normalized); }
            else if (lowerName.equals("pubspec.yaml")) { frontend.add("Flutter / Dart"); manifests.add(normalized); }
            else if (lowerName.equals("next.config.js") || lowerName.equals("next.config.mjs") || lowerName.equals("next.config.ts")) frontend.add("Next.js");
            else if (lowerName.equals("angular.json")) frontend.add("Angular");
            else if (lowerName.equals("nuxt.config.ts") || lowerName.equals("nuxt.config.js")) frontend.add("Nuxt.js");
            else if (lowerName.startsWith("vite.config.")) build.add("Vite");
            else if (lowerName.equals("manage.py")) backend.add("Django (Python)");

            String ext = getExtension(lowerName);
            String lang = EXTENSION_TO_LANGUAGE.get(ext);
            if (lang != null) {
                counts.merge(normalizeLanguage(lang), 1, Integer::sum);
            }
        }

        if (frontend.isEmpty() && (counts.containsKey("Vue SFC"))) frontend.add("Vue.js");
        if (frontend.isEmpty() && (counts.containsKey("Svelte"))) frontend.add("Svelte");
        if (frontend.isEmpty() && counts.containsKey("HTML")) frontend.add("HTML/CSS/JS");

        String langStr = formatLanguagesSummary(counts, Collections.emptyMap());
        String feStr = frontend.isEmpty() ? "None Detected" : String.join(", ", frontend);
        String beStr = backend.isEmpty() ? "None Detected" : String.join(", ", backend);
        String btStr = build.isEmpty() ? "None Detected" : String.join(", ", build);

        return new TechStackReport(
                langStr, feStr, beStr, "None Detected", btStr,
                "Manifest/Content scan required for algorithm verification",
                (!frontend.isEmpty() && !backend.isEmpty()) ? "Full-Stack Project" : "Application",
                fileNames.size(), counts.values().stream().mapToInt(Integer::intValue).sum(), 0,
                counts, manifests, Collections.emptyList(),
                "Filename-only fallback scan (upload ZIP or provide repo URL for deep content analysis)."
        );
    }

    private void collectFiles(File dir, List<File> out, int depth) {
        if (depth > 14 || out.size() > 5000) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        Arrays.sort(children, Comparator.comparing(File::getName));
        for (File child : children) {
            String lower = child.getName().toLowerCase();
            if (child.isDirectory()) {
                if (IGNORED_DIRS.contains(lower)) continue;
                collectFiles(child, out, depth + 1);
            } else {
                out.add(child);
            }
        }
    }

    private boolean shouldIgnorePath(String lowerPath) {
        String[] segments = lowerPath.split("/");
        for (int i = 0; i < segments.length - 1; i++) {
            if (IGNORED_DIRS.contains(segments[i])) return true;
        }
        return false;
    }

    private boolean isMinifiedOrGenerated(String lowerName, String lowerRel) {
        return lowerName.endsWith(".min.js") || lowerName.endsWith(".min.css")
                || lowerName.endsWith(".bundle.js") || lowerName.endsWith(".chunk.js")
                || lowerName.equals("package-lock.json") || lowerName.equals("yarn.lock")
                || lowerName.equals("pnpm-lock.yaml") || lowerName.equals("cargo.lock")
                || lowerName.equals("poetry.lock") || lowerName.equals("composer.lock")
                || lowerName.equals("go.sum") || lowerName.endsWith(".pb.go")
                || lowerName.endsWith(".d.ts") && lowerRel.contains("types/");
    }

    private boolean isManifestFile(String lowerName, String lowerRel) {
        return lowerName.equals("package.json")
                || lowerName.equals("pom.xml")
                || lowerName.equals("build.gradle")
                || lowerName.equals("build.gradle.kts")
                || lowerName.equals("requirements.txt")
                || (lowerName.startsWith("requirements-") && lowerName.endsWith(".txt"))
                || lowerName.equals("pyproject.toml")
                || lowerName.equals("pipfile")
                || lowerName.equals("setup.py")
                || lowerName.equals("environment.yml")
                || lowerName.equals("environment.yaml")
                || lowerName.equals("go.mod")
                || lowerName.equals("cargo.toml")
                || lowerName.equals("composer.json")
                || lowerName.equals("gemfile")
                || lowerName.endsWith(".csproj")
                || lowerName.equals("pubspec.yaml")
                || lowerName.equals("dockerfile")
                || lowerName.startsWith("dockerfile.")
                || (lowerName.startsWith("docker-compose") && (lowerName.endsWith(".yml") || lowerName.endsWith(".yaml")))
                || lowerName.equals("application.properties")
                || lowerName.equals("application.yml")
                || lowerName.equals("application.yaml")
                || ((lowerName.endsWith(".yml") || lowerName.endsWith(".yaml")) && (lowerRel.contains("k8s") || lowerRel.contains("kubernetes") || lowerRel.contains("deploy") || lowerRel.contains("helm")));
    }

    private void parsePackageJson(String content, String relPath,
                                  Set<String> frontend, Set<String> backend,
                                  Set<String> dbInfra, Set<String> build, List<String> evidence) {
        try {
            JsonNode root = objectMapper.readTree(content);
            Map<String, String> allDeps = new LinkedHashMap<>();
            addJsonObjectKeys(root.get("dependencies"), allDeps);
            addJsonObjectKeys(root.get("devDependencies"), allDeps);
            addJsonObjectKeys(root.get("peerDependencies"), allDeps);

            if (allDeps.isEmpty() && !root.has("scripts")) return;

            build.add("Node.js / NPM");
            if (root.has("workspaces")) {
                build.add("Monorepo Workspaces");
            }

            // Frontend Frameworks & UI
            if (allDeps.containsKey("next")) { frontend.add("Next.js" + fmtVer(allDeps.get("next"))); evidence.add("package.json (" + relPath + "): next"); }
            if (allDeps.containsKey("react-native")) { frontend.add("React Native"); evidence.add("package.json (" + relPath + "): react-native"); }
            if (allDeps.containsKey("expo")) { frontend.add("Expo"); }
            if (allDeps.containsKey("react") && !allDeps.containsKey("react-native")) { frontend.add("React" + fmtVer(allDeps.get("react"))); evidence.add("package.json (" + relPath + "): react"); }
            if (allDeps.containsKey("@angular/core")) { frontend.add("Angular" + fmtVer(allDeps.get("@angular/core"))); evidence.add("package.json (" + relPath + "): @angular/core"); }
            if (allDeps.containsKey("nuxt")) { frontend.add("Nuxt.js" + fmtVer(allDeps.get("nuxt"))); evidence.add("package.json (" + relPath + "): nuxt"); }
            if (allDeps.containsKey("vue")) { frontend.add("Vue.js" + fmtVer(allDeps.get("vue"))); evidence.add("package.json (" + relPath + "): vue"); }
            if (allDeps.containsKey("@sveltejs/kit")) { frontend.add("SvelteKit"); evidence.add("package.json (" + relPath + "): @sveltejs/kit"); }
            else if (allDeps.containsKey("svelte")) { frontend.add("Svelte"); evidence.add("package.json (" + relPath + "): svelte"); }
            if (allDeps.containsKey("astro")) { frontend.add("Astro"); }
            if (allDeps.containsKey("solid-js")) { frontend.add("SolidJS"); }
            if (allDeps.containsKey("gatsby")) { frontend.add("Gatsby"); }
            if (allDeps.containsKey("@remix-run/react")) { frontend.add("Remix"); }
            if (allDeps.containsKey("electron")) { frontend.add("Electron Desktop"); }
            if (allDeps.containsKey("tailwindcss")) { frontend.add("Tailwind CSS"); }
            if (allDeps.containsKey("@mui/material") || allDeps.containsKey("@material-ui/core")) { frontend.add("Material UI"); }
            if (allDeps.containsKey("bootstrap")) { frontend.add("Bootstrap"); }
            if (allDeps.containsKey("@chakra-ui/react")) { frontend.add("Chakra UI"); }
            if (allDeps.containsKey("antd")) { frontend.add("Ant Design"); }
            if (allDeps.containsKey("@reduxjs/toolkit") || allDeps.containsKey("redux")) { frontend.add("Redux"); }
            if (allDeps.containsKey("zustand")) { frontend.add("Zustand"); }
            if (allDeps.containsKey("@tanstack/react-query") || allDeps.containsKey("react-query")) { frontend.add("TanStack Query"); }
            if (allDeps.containsKey("axios")) { frontend.add("Axios"); }
            if (allDeps.containsKey("three")) { frontend.add("Three.js"); }
            if (allDeps.containsKey("chart.js") || allDeps.containsKey("recharts")) { frontend.add("Chart.js/Recharts"); }
            if (allDeps.containsKey("framer-motion")) { frontend.add("Framer Motion"); }

            // Backend Frameworks & APIs
            if (allDeps.containsKey("express")) { backend.add("Express.js" + fmtVer(allDeps.get("express"))); evidence.add("package.json (" + relPath + "): express"); }
            if (allDeps.containsKey("@nestjs/core")) { backend.add("NestJS" + fmtVer(allDeps.get("@nestjs/core"))); evidence.add("package.json (" + relPath + "): @nestjs/core"); }
            if (allDeps.containsKey("fastify")) { backend.add("Fastify"); evidence.add("package.json (" + relPath + "): fastify"); }
            if (allDeps.containsKey("koa")) { backend.add("Koa.js"); }
            if (allDeps.containsKey("@hapi/hapi")) { backend.add("Hapi.js"); }
            if (allDeps.containsKey("hono")) { backend.add("Hono"); }
            if (allDeps.containsKey("socket.io")) { backend.add("Socket.IO"); }
            if (allDeps.containsKey("@trpc/server")) { backend.add("tRPC"); }
            if (allDeps.containsKey("@apollo/server") || allDeps.containsKey("apollo-server") || allDeps.containsKey("graphql")) { backend.add("GraphQL"); }
            if (allDeps.containsKey("jsonwebtoken") || allDeps.containsKey("passport")) { backend.add("JWT/Passport Auth"); }
            if (allDeps.containsKey("prisma") || allDeps.containsKey("@prisma/client")) { backend.add("Prisma ORM"); }
            if (allDeps.containsKey("typeorm")) { backend.add("TypeORM"); }
            if (allDeps.containsKey("sequelize")) { backend.add("Sequelize ORM"); }
            if (allDeps.containsKey("drizzle-orm")) { backend.add("Drizzle ORM"); }
            if (allDeps.containsKey("mongoose")) { backend.add("Mongoose ODM"); dbInfra.add("MongoDB"); }
            if (allDeps.containsKey("openai")) { backend.add("OpenAI SDK"); }
            if (allDeps.containsKey("@anthropic-ai/sdk")) { backend.add("Anthropic SDK"); }
            if (allDeps.containsKey("@google/generative-ai")) { backend.add("Google Gemini SDK"); }

            // Databases & BaaS
            if (allDeps.containsKey("mongodb")) dbInfra.add("MongoDB");
            if (allDeps.containsKey("pg")) dbInfra.add("PostgreSQL");
            if (allDeps.containsKey("mysql") || allDeps.containsKey("mysql2")) dbInfra.add("MySQL");
            if (allDeps.containsKey("sqlite3") || allDeps.containsKey("better-sqlite3")) dbInfra.add("SQLite");
            if (allDeps.containsKey("redis") || allDeps.containsKey("ioredis")) dbInfra.add("Redis");
            if (allDeps.containsKey("@supabase/supabase-js")) dbInfra.add("Supabase");
            if (allDeps.containsKey("firebase") || allDeps.containsKey("firebase-admin")) dbInfra.add("Firebase");
            if (allDeps.containsKey("kafkajs")) dbInfra.add("Apache Kafka");
            if (allDeps.containsKey("amqplib")) dbInfra.add("RabbitMQ");
            if (allDeps.containsKey("stripe")) dbInfra.add("Stripe API");

            // Build & Testing
            if (allDeps.containsKey("typescript")) build.add("TypeScript");
            if (allDeps.containsKey("vite")) build.add("Vite");
            if (allDeps.containsKey("webpack")) build.add("Webpack");
            if (allDeps.containsKey("esbuild")) build.add("esbuild");
            if (allDeps.containsKey("jest")) build.add("Jest");
            if (allDeps.containsKey("vitest")) build.add("Vitest");
            if (allDeps.containsKey("mocha")) build.add("Mocha");
            if (allDeps.containsKey("cypress")) build.add("Cypress");
            if (allDeps.containsKey("@playwright/test") || allDeps.containsKey("playwright")) build.add("Playwright");
            if (allDeps.containsKey("eslint")) build.add("ESLint");
        } catch (Exception ignored) {
            // Malformed JSON - ignore gracefully
        }
    }

    private void addJsonObjectKeys(JsonNode obj, Map<String, String> out) {
        if (obj == null || !obj.isObject()) return;
        Iterator<Map.Entry<String, JsonNode>> fields = obj.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> e = fields.next();
            out.put(e.getKey().toLowerCase(), e.getValue().asText(""));
        }
    }

    private void parsePomXml(String content, String relPath,
                             Set<String> backend, Set<String> frontend,
                             Set<String> dbInfra, Set<String> build, List<String> evidence) {
        build.add("Apache Maven");
        String lower = content.toLowerCase();
        String javaVersion = "";
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
            dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            Document doc = dbf.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));

            NodeList javaVerNodes = doc.getElementsByTagName("java.version");
            if (javaVerNodes.getLength() > 0) {
                javaVersion = javaVerNodes.item(0).getTextContent().trim();
            }
            String springBootVer = "";
            NodeList parents = doc.getElementsByTagName("parent");
            for (int i = 0; i < parents.getLength(); i++) {
                Element p = (Element) parents.item(i);
                String aid = getTagText(p, "artifactId");
                if ("spring-boot-starter-parent".equalsIgnoreCase(aid)) {
                    springBootVer = getTagText(p, "version");
                }
            }
            if (!springBootVer.isEmpty()) {
                backend.add("Spring Boot " + springBootVer);
                evidence.add("pom.xml (" + relPath + "): spring-boot-starter-parent " + springBootVer);
            } else if (lower.contains("spring-boot")) {
                backend.add("Spring Boot");
                evidence.add("pom.xml (" + relPath + "): spring-boot dependency");
            }
            if (!javaVersion.isEmpty()) {
                build.add("Java " + javaVersion);
            }

            NodeList deps = doc.getElementsByTagName("dependency");
            for (int i = 0; i < deps.getLength(); i++) {
                Element d = (Element) deps.item(i);
                String gid = getTagText(d, "groupId").toLowerCase();
                String aid = getTagText(d, "artifactId").toLowerCase();
                classifyMavenCoordinate(gid, aid, backend, frontend, dbInfra, build, evidence, relPath);
            }
        } catch (Exception ignored) {
            // Fallback string scan if XML has minor formatting issues
            if (lower.contains("spring-boot")) backend.add("Spring Boot");
            if (lower.contains("quarkus")) backend.add("Quarkus");
            if (lower.contains("micronaut")) backend.add("Micronaut");
            if (lower.contains("jakarta.")) backend.add("Jakarta EE");
            if (lower.contains("junit")) build.add("JUnit");
            if (lower.contains("postgresql")) dbInfra.add("PostgreSQL");
            if (lower.contains("mysql")) dbInfra.add("MySQL");
            if (lower.contains("mongodb")) dbInfra.add("MongoDB");
            if (lower.contains("h2")) dbInfra.add("H2 Database");
        }
    }

    private void classifyMavenCoordinate(String gid, String aid,
                                         Set<String> backend, Set<String> frontend,
                                         Set<String> dbInfra, Set<String> build,
                                         List<String> evidence, String relPath) {
        if (aid.contains("spring-boot-starter-webflux")) backend.add("Spring WebFlux");
        else if (aid.contains("spring-boot-starter-web")) backend.add("Spring MVC / REST");
        if (aid.contains("spring-boot-starter-data-jpa") || aid.contains("hibernate")) backend.add("Spring Data JPA / Hibernate");
        if (aid.contains("spring-boot-starter-security")) backend.add("Spring Security");
        if (aid.contains("spring-boot-starter-websocket")) backend.add("Spring WebSocket");
        if (aid.contains("spring-cloud")) backend.add("Spring Cloud");
        if (aid.contains("spring-boot-starter-thymeleaf")) frontend.add("Thymeleaf SSR");
        if (gid.contains("quarkus")) { backend.add("Quarkus"); evidence.add("pom.xml (" + relPath + "): quarkus"); }
        if (gid.contains("micronaut")) { backend.add("Micronaut"); evidence.add("pom.xml (" + relPath + "): micronaut"); }
        if (gid.contains("openjfx") || aid.contains("javafx")) frontend.add("JavaFX Desktop UI");
        if (aid.contains("vaadin")) frontend.add("Vaadin");
        if (aid.contains("javaparser")) backend.add("JavaParser AST");
        if (aid.contains("stanford-corenlp")) backend.add("Stanford CoreNLP");
        if (aid.contains("mybatis")) backend.add("MyBatis");
        if (aid.contains("lombok")) build.add("Lombok");
        if (aid.contains("springdoc") || aid.contains("springfox") || aid.contains("swagger")) backend.add("OpenAPI / Swagger");
        if (aid.contains("flyway")) dbInfra.add("Flyway Migrations");
        if (aid.contains("liquibase")) dbInfra.add("Liquibase Migrations");
        if (aid.equals("h2") || aid.contains("h2database")) dbInfra.add("H2 Database");
        if (aid.contains("postgresql")) dbInfra.add("PostgreSQL");
        if (aid.contains("mysql")) dbInfra.add("MySQL");
        if (aid.contains("mariadb")) dbInfra.add("MariaDB");
        if (aid.contains("mongo")) dbInfra.add("MongoDB");
        if (aid.contains("redis") || aid.contains("lettuce") || aid.contains("jedis")) dbInfra.add("Redis");
        if (aid.contains("kafka")) dbInfra.add("Apache Kafka");
        if (aid.contains("rabbitmq") || aid.contains("amqp")) dbInfra.add("RabbitMQ");
        if (aid.contains("elasticsearch")) dbInfra.add("Elasticsearch");
        if (aid.contains("junit") || aid.contains("spring-boot-starter-test")) build.add("JUnit");
        if (aid.contains("mockito")) build.add("Mockito");
        if (aid.contains("testcontainers")) build.add("Testcontainers");
        if (aid.contains("restassured")) build.add("REST Assured");
        if (aid.contains("selenium")) build.add("Selenium");
    }

    private void parseGradle(String content, String relPath, boolean kotlinDsl,
                             Set<String> backend, Set<String> frontend,
                             Set<String> dbInfra, Set<String> build, List<String> evidence) {
        build.add(kotlinDsl ? "Gradle (Kotlin DSL)" : "Gradle");
        String lower = content.toLowerCase();
        if (lower.contains("com.android.application") || lower.contains("com.android.library")) {
            frontend.add("Android SDK");
            evidence.add(relPath + ": Android Gradle plugin");
        }
        if (lower.contains("androidx.compose") || lower.contains("jetpack")) frontend.add("Jetpack Compose");
        if (lower.contains("org.springframework.boot")) { backend.add("Spring Boot"); evidence.add(relPath + ": Spring Boot plugin"); }
        if (lower.contains("spring-boot-starter-data-jpa")) backend.add("Spring Data JPA");
        if (lower.contains("spring-boot-starter-security")) backend.add("Spring Security");
        if (lower.contains("io.ktor")) { backend.add("Ktor (Kotlin)"); evidence.add(relPath + ": Ktor"); }
        if (lower.contains("io.quarkus")) backend.add("Quarkus");
        if (lower.contains("io.micronaut")) backend.add("Micronaut");
        if (lower.contains("postgresql")) dbInfra.add("PostgreSQL");
        if (lower.contains("mysql")) dbInfra.add("MySQL");
        if (lower.contains("mongodb")) dbInfra.add("MongoDB");
        if (lower.contains("redis")) dbInfra.add("Redis");
        if (lower.contains("h2database")) dbInfra.add("H2 Database");
        if (lower.contains("junit")) build.add("JUnit");
        if (lower.contains("mockito") || lower.contains("mockk")) build.add("Mockito/MockK");
        if (lower.contains("retrofit")) backend.add("Retrofit HTTP Client");
        if (lower.contains("room")) dbInfra.add("Android Room (SQLite)");
    }

    private void parsePythonDeps(String content, String relPath,
                                 Set<String> frontend, Set<String> backend,
                                 Set<String> dbInfra, Set<String> build, List<String> evidence) {
        String lower = content.toLowerCase();
        Set<String> pkgs = new HashSet<>();
        for (String line : lower.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            Matcher m = Pattern.compile("^[\"']?([a-z0-9_.-]+)").matcher(trimmed);
            if (m.find()) pkgs.add(m.group(1));
        }

        if (pkgs.contains("django") || lower.contains("\"django") || lower.contains("'django")) { backend.add("Django"); evidence.add(relPath + ": django"); }
        if (pkgs.contains("djangorestframework") || lower.contains("djangorestframework")) backend.add("Django REST Framework");
        if (pkgs.contains("flask") || lower.contains("\"flask") || lower.contains("'flask")) { backend.add("Flask"); evidence.add(relPath + ": flask"); }
        if (pkgs.contains("fastapi") || lower.contains("\"fastapi") || lower.contains("'fastapi")) { backend.add("FastAPI"); evidence.add(relPath + ": fastapi"); }
        if (pkgs.contains("uvicorn")) backend.add("Uvicorn ASGI");
        if (pkgs.contains("gunicorn")) backend.add("Gunicorn WSGI");
        if (pkgs.contains("starlette")) backend.add("Starlette");
        if (pkgs.contains("tornado")) backend.add("Tornado");
        if (pkgs.contains("celery")) backend.add("Celery Task Queue");
        if (pkgs.contains("sqlalchemy") || lower.contains("sqlalchemy")) backend.add("SQLAlchemy ORM");
        if (pkgs.contains("pydantic") || lower.contains("pydantic")) backend.add("Pydantic");
        if (pkgs.contains("streamlit") || lower.contains("streamlit")) { frontend.add("Streamlit UI"); evidence.add(relPath + ": streamlit"); }
        if (pkgs.contains("gradio") || lower.contains("gradio")) { frontend.add("Gradio UI"); evidence.add(relPath + ": gradio"); }

        // AI / ML / Data Science
        if (pkgs.contains("torch") || pkgs.contains("pytorch") || lower.contains("torch")) { backend.add("PyTorch (ML)"); evidence.add(relPath + ": torch"); }
        if (pkgs.contains("tensorflow") || pkgs.contains("keras") || lower.contains("tensorflow")) { backend.add("TensorFlow/Keras (ML)"); evidence.add(relPath + ": tensorflow"); }
        if (pkgs.contains("scikit-learn") || pkgs.contains("sklearn") || lower.contains("scikit-learn")) backend.add("Scikit-learn");
        if (pkgs.contains("pandas") || lower.contains("pandas")) backend.add("Pandas");
        if (pkgs.contains("numpy") || lower.contains("numpy")) backend.add("NumPy");
        if (pkgs.contains("opencv-python") || pkgs.contains("opencv-python-headless")) backend.add("OpenCV");
        if (pkgs.contains("transformers") || lower.contains("transformers")) backend.add("HuggingFace Transformers");
        if (pkgs.contains("langchain") || lower.contains("langchain")) backend.add("LangChain");
        if (pkgs.contains("openai")) backend.add("OpenAI Python SDK");
        if (pkgs.contains("anthropic")) backend.add("Anthropic SDK");
        if (pkgs.contains("google-generativeai") || pkgs.contains("google-genai")) backend.add("Google Gemini SDK");
        if (pkgs.contains("nltk") || pkgs.contains("spacy")) backend.add("NLP (NLTK/spaCy)");
        if (pkgs.contains("scrapy") || pkgs.contains("beautifulsoup4")) backend.add("Web Scraping (BS4/Scrapy)");

        // DBs
        if (pkgs.contains("psycopg2") || pkgs.contains("psycopg2-binary") || pkgs.contains("psycopg") || pkgs.contains("asyncpg")) dbInfra.add("PostgreSQL");
        if (pkgs.contains("pymysql") || pkgs.contains("mysqlclient") || pkgs.contains("mysql-connector-python")) dbInfra.add("MySQL");
        if (pkgs.contains("pymongo") || pkgs.contains("motor")) dbInfra.add("MongoDB");
        if (pkgs.contains("redis")) dbInfra.add("Redis");
        if (pkgs.contains("boto3")) dbInfra.add("AWS SDK (Boto3)");
        if (pkgs.contains("supabase")) dbInfra.add("Supabase");
        if (pkgs.contains("firebase-admin")) dbInfra.add("Firebase");

        // Testing & tooling
        if (pkgs.contains("pytest") || lower.contains("pytest")) build.add("pytest");
        if (pkgs.contains("poetry") || lower.contains("[tool.poetry]")) build.add("Poetry");
        if (relPath.toLowerCase().endsWith("pipfile")) build.add("Pipenv");
        if (pkgs.contains("ruff") || lower.contains("[tool.ruff]")) build.add("Ruff");
        if (pkgs.contains("black")) build.add("Black");
        if (pkgs.contains("selenium") || pkgs.contains("playwright")) build.add("Browser Automation");
    }

    private void parseGoMod(String content, String relPath,
                            Set<String> backend, Set<String> dbInfra, Set<String> build, List<String> evidence) {
        build.add("Go Modules");
        Matcher goVer = Pattern.compile("(?m)^go\\s+([0-9.]+)").matcher(content);
        if (goVer.find()) build.add("Go " + goVer.group(1));
        String lower = content.toLowerCase();
        if (lower.contains("github.com/gin-gonic/gin")) { backend.add("Gin (Go)"); evidence.add(relPath + ": gin"); }
        if (lower.contains("github.com/labstack/echo")) { backend.add("Echo (Go)"); evidence.add(relPath + ": echo"); }
        if (lower.contains("github.com/gofiber/fiber")) { backend.add("Fiber (Go)"); evidence.add(relPath + ": fiber"); }
        if (lower.contains("github.com/go-chi/chi")) backend.add("Chi Router (Go)");
        if (lower.contains("github.com/gorilla/mux")) backend.add("Gorilla Mux (Go)");
        if (lower.contains("gorm.io/gorm")) backend.add("GORM");
        if (lower.contains("google.golang.org/grpc")) backend.add("gRPC");
        if (lower.contains("github.com/jackc/pgx") || lower.contains("github.com/lib/pq")) dbInfra.add("PostgreSQL");
        if (lower.contains("go-sql-driver/mysql")) dbInfra.add("MySQL");
        if (lower.contains("go.mongodb.org/mongo-driver")) dbInfra.add("MongoDB");
        if (lower.contains("go-redis") || lower.contains("redis/go-redis")) dbInfra.add("Redis");
    }

    private void parseCargoToml(String content, String relPath,
                                Set<String> frontend, Set<String> backend,
                                Set<String> dbInfra, Set<String> build, List<String> evidence) {
        build.add("Cargo (Rust)");
        String lower = content.toLowerCase();
        if (lower.contains("actix-web")) { backend.add("Actix Web (Rust)"); evidence.add(relPath + ": actix-web"); }
        if (lower.contains("axum")) { backend.add("Axum (Rust)"); evidence.add(relPath + ": axum"); }
        if (lower.contains("rocket")) { backend.add("Rocket (Rust)"); evidence.add(relPath + ": rocket"); }
        if (lower.contains("warp")) backend.add("Warp (Rust)");
        if (lower.contains("tokio")) backend.add("Tokio Async");
        if (lower.contains("tonic")) backend.add("Tonic gRPC");
        if (lower.contains("tauri")) { frontend.add("Tauri Desktop"); evidence.add(relPath + ": tauri"); }
        if (lower.contains("bevy")) frontend.add("Bevy Engine");
        if (lower.contains("diesel")) backend.add("Diesel ORM");
        if (lower.contains("sqlx")) backend.add("SQLx");
        if (lower.contains("mongodb")) dbInfra.add("MongoDB");
        if (lower.contains("redis")) dbInfra.add("Redis");
    }

    private void parseComposerJson(String content, String relPath,
                                   Set<String> frontend, Set<String> backend,
                                   Set<String> dbInfra, Set<String> build, List<String> evidence) {
        build.add("Composer (PHP)");
        String lower = content.toLowerCase();
        if (lower.contains("laravel/framework")) { backend.add("Laravel (PHP)"); evidence.add(relPath + ": laravel"); }
        if (lower.contains("symfony/")) { backend.add("Symfony (PHP)"); evidence.add(relPath + ": symfony"); }
        if (lower.contains("codeigniter")) backend.add("CodeIgniter (PHP)");
        if (lower.contains("slim/slim")) backend.add("Slim (PHP)");
        if (lower.contains("livewire")) frontend.add("Laravel Livewire");
        if (lower.contains("phpunit")) build.add("PHPUnit");
        if (lower.contains("doctrine")) dbInfra.add("Doctrine ORM");
    }

    private void parseGemfile(String content, String relPath,
                              Set<String> backend, Set<String> dbInfra, Set<String> build, List<String> evidence) {
        build.add("Bundler (Ruby)");
        String lower = content.toLowerCase();
        if (lower.contains("'rails'") || lower.contains("\"rails\"")) { backend.add("Ruby on Rails"); evidence.add(relPath + ": rails"); }
        if (lower.contains("sinatra")) backend.add("Sinatra (Ruby)");
        if (lower.contains("sidekiq")) backend.add("Sidekiq");
        if (lower.contains("'pg'") || lower.contains("\"pg\"")) dbInfra.add("PostgreSQL");
        if (lower.contains("mysql2")) dbInfra.add("MySQL");
        if (lower.contains("redis")) dbInfra.add("Redis");
        if (lower.contains("rspec")) build.add("RSpec");
    }

    private void parseCsproj(String content, String relPath,
                             Set<String> frontend, Set<String> backend,
                             Set<String> dbInfra, Set<String> build, List<String> evidence) {
        build.add(".NET SDK / MSBuild");
        String lower = content.toLowerCase();
        if (lower.contains("microsoft.net.sdk.web")) { backend.add("ASP.NET Core"); evidence.add(relPath + ": ASP.NET Core"); }
        if (lower.contains("entityframeworkcore")) dbInfra.add("Entity Framework Core");
        if (lower.contains("blazor")) frontend.add("Blazor");
        if (lower.contains("maui")) frontend.add(".NET MAUI");
        if (lower.contains("npgsql")) dbInfra.add("PostgreSQL");
        if (lower.contains("xunit")) build.add("xUnit");
        if (lower.contains("nunit")) build.add("NUnit");
    }

    private void parsePubspec(String content, String relPath,
                              Set<String> frontend, Set<String> backend,
                              Set<String> dbInfra, Set<String> build, List<String> evidence) {
        build.add("Dart Pub");
        String lower = content.toLowerCase();
        if (lower.contains("flutter:")) { frontend.add("Flutter"); evidence.add(relPath + ": flutter SDK"); }
        if (lower.contains("provider:") || lower.contains("flutter_bloc:") || lower.contains("riverpod:")) frontend.add("Flutter State Mgmt");
        if (lower.contains("firebase_core:")) dbInfra.add("Firebase");
        if (lower.contains("supabase_flutter:")) dbInfra.add("Supabase");
        if (lower.contains("sqflite:")) dbInfra.add("SQLite");
        if (lower.contains("shelf:")) backend.add("Dart Shelf");
    }

    private void parseDockerfile(String content, String relPath,
                                 Set<String> dbInfra, Set<String> backend, List<String> evidence) {
        dbInfra.add("Docker");
        Matcher from = Pattern.compile("(?im)^FROM\\s+([^\\s]+)").matcher(content);
        while (from.find()) {
            String base = from.group(1);
            evidence.add(relPath + ": FROM " + base);
            String lower = base.toLowerCase();
            if (lower.contains("nginx")) dbInfra.add("Nginx");
        }
    }

    private void parseDockerCompose(String content, String relPath, Set<String> dbInfra, List<String> evidence) {
        String lower = content.toLowerCase();
        if (lower.contains("postgres")) dbInfra.add("PostgreSQL");
        if (lower.contains("mysql")) dbInfra.add("MySQL");
        if (lower.contains("mariadb")) dbInfra.add("MariaDB");
        if (lower.contains("mongo")) dbInfra.add("MongoDB");
        if (lower.contains("redis")) dbInfra.add("Redis");
        if (lower.contains("kafka")) dbInfra.add("Apache Kafka");
        if (lower.contains("rabbitmq")) dbInfra.add("RabbitMQ");
        if (lower.contains("elasticsearch")) dbInfra.add("Elasticsearch");
        if (lower.contains("nginx")) dbInfra.add("Nginx");
        evidence.add("Parsed container topology: " + relPath);
    }

    private void parseSpringConfig(String content, String relPath,
                                   Set<String> dbInfra, Set<String> backend, List<String> evidence) {
        String lower = content.toLowerCase();
        if (lower.contains("jdbc:postgresql")) dbInfra.add("PostgreSQL");
        if (lower.contains("jdbc:mysql")) dbInfra.add("MySQL");
        if (lower.contains("jdbc:h2")) dbInfra.add("H2 Database");
        if (lower.contains("mongodb://") || lower.contains("mongodb+srv://")) dbInfra.add("MongoDB");
        if (lower.contains("spring.data.redis") || lower.contains("spring.redis")) dbInfra.add("Redis");
        if (lower.contains("spring.kafka")) dbInfra.add("Apache Kafka");
        if (lower.contains("spring.rabbitmq")) dbInfra.add("RabbitMQ");
        if (lower.contains("spring.datasource") || lower.contains("spring.jpa")) {
            backend.add("Spring Data JPA");
        }
        if (lower.contains("server.port") || lower.contains("spring.")) {
            evidence.add("Parsed Spring configuration: " + relPath);
        }
    }

    private void detectStackFromSourceContent(String lang, String content, String relPath,
                                              Set<String> frontend, Set<String> backend,
                                              Set<String> dbInfra, Set<String> build, Set<String> flags) {
        if (lang.equals("Java")) {
            if (content.contains("@SpringBootApplication") || content.contains("org.springframework.boot")) {
                backend.add("Spring Boot");
            }
            if (content.contains("jakarta.persistence") || content.contains("javax.persistence")) {
                backend.add("JPA / Hibernate");
            }
            if (content.contains("com.sun.net.httpserver.HttpServer") || content.contains("java.net.ServerSocket")) {
                flags.add("java_stdlib_server");
            }
            if (content.contains("import java.sql.")) {
                dbInfra.add("JDBC / SQL Database");
            }
            if (content.contains("org.junit.jupiter")) {
                build.add("JUnit 5");
            }
        } else if (lang.equals("Python")) {
            if (content.contains("from fastapi import") || content.contains("import fastapi")) backend.add("FastAPI");
            if (content.contains("from flask import") || content.contains("import flask")) backend.add("Flask");
            if (content.contains("from django.") || content.contains("import django")) backend.add("Django");
            if (content.contains("import torch") || content.contains("from torch")) backend.add("PyTorch (ML)");
            if (content.contains("import tensorflow") || content.contains("from tensorflow")) backend.add("TensorFlow (ML)");
            if (content.contains("import streamlit")) frontend.add("Streamlit UI");
            if (content.contains("import sqlite3")) dbInfra.add("SQLite");
            if (content.contains("if __name__ == \"__main__\":") || content.contains("if __name__ == '__main__':")) {
                flags.add("python_script");
            }
        } else if (lang.startsWith("JavaScript") || lang.startsWith("TypeScript")) {
            if (content.contains("from 'react'") || content.contains("from \"react\"") || content.contains("React.createElement")) {
                frontend.add("React");
            }
            if (content.contains("from 'next/") || content.contains("from \"next/")) frontend.add("Next.js");
            if (content.contains("require('express')") || content.contains("from 'express'") || content.contains("from \"express\"")) {
                backend.add("Express.js");
            }
            if (content.contains("@nestjs/")) backend.add("NestJS");
            if (content.contains("createClient(") && content.contains("supabase")) dbInfra.add("Supabase");
        } else if (lang.equals("HTML")) {
            String lower = content.toLowerCase();
            if (lower.contains("cdn.tailwindcss.com")) frontend.add("Tailwind CSS (CDN)");
            if (lower.contains("bootstrap.min.css") || lower.contains("cdn.jsdelivr.net/npm/bootstrap")) frontend.add("Bootstrap (CDN)");
            if (lower.contains("chart.js") || lower.contains("cdn.jsdelivr.net/npm/chart.js")) frontend.add("Chart.js");
            if (lower.contains("unpkg.com/react") || lower.contains("react.production.min.js")) frontend.add("React (CDN)");
            if (lower.contains("vue.global") || lower.contains("unpkg.com/vue")) frontend.add("Vue.js (CDN)");
            if (lower.contains("jquery")) frontend.add("jQuery");
            if (lower.contains("sockjs") || lower.contains("stomp")) frontend.add("WebSocket (SockJS/STOMP)");
            if (lower.contains("three.min.js") || lower.contains("three.module.js")) frontend.add("Three.js");
        }
    }

    /**
     * Real content-based algorithm & data-structure pattern detection.
     * Avoids naive filename false positives (like "NodeController.java" -> Graph Traversal).
     */
    private void detectAlgorithmsFromContent(String content, String relPath, String lang, Map<String, String> found) {
        if (found.size() >= 8) return;
        String fileName = relPath.contains("/") ? relPath.substring(relPath.lastIndexOf('/') + 1) : relPath;
        String lower = content.toLowerCase();

        // Sorting implementations
        if (!found.containsKey("Sorting Algorithms") &&
                ((lower.contains("quicksort") || lower.contains("mergesort") || lower.contains("heapsort") || lower.contains("bubblesort") || lower.contains("insertionsort"))
                        && (lower.contains("partition") || lower.contains("swap") || lower.contains("pivot") || lower.contains("merge(")))) {
            found.put("Sorting Algorithms", fileName);
        }
        // Graph / Pathfinding
        if (!found.containsKey("Graph / Pathfinding") &&
                (lower.contains("dijkstra") || lower.contains("bellman") || lower.contains("floyd_warshall")
                        || lower.contains("topologicalsort") || lower.contains("topological_sort")
                        || (lower.contains("priorityqueue") && lower.contains("dist["))
                        || (lower.contains("adjacency") && (lower.contains("bfs") || lower.contains("dfs") || lower.contains("visited"))))) {
            found.put("Graph / Pathfinding", fileName);
        }
        // Binary Search
        if (!found.containsKey("Binary Search") &&
                Pattern.compile("mid\\s*=\\s*(\\(?\\s*(low|left|lo|l)\\s*\\+\\s*(high|right|hi|r)\\s*\\)?\\s*(>>>|/|//)\\s*2|(low|left|lo|l)\\s*\\+\\s*\\(\\s*(high|right|hi|r)\\s*-\\s*(low|left|lo|l)\\s*\\)\\s*(>>>|/|//)\\s*2)").matcher(lower).find()) {
            found.put("Binary Search", fileName);
        }
        // Dynamic Programming
        if (!found.containsKey("Dynamic Programming") &&
                (Pattern.compile("\\bdp\\s*\\[.*\\]\\s*\\[.*\\]").matcher(lower).find()
                        || (lower.contains("memo") && (lower.contains("@lru_cache") || lower.contains("memodict") || lower.contains("memoize"))))) {
            found.put("Dynamic Programming", fileName);
        }
        // Cryptography & Hashing
        if (!found.containsKey("Hashing & Cryptography") &&
                (content.contains("MessageDigest.getInstance") || content.contains("BCrypt") || content.contains("HmacSHA")
                        || content.contains("hashlib.") || content.contains("bcrypt.") || content.contains("crypto.createHash")
                        || content.contains("crypto.createHmac") || content.contains("AES/GCM") || content.contains("argon2"))) {
            found.put("Hashing & Cryptography", fileName);
        }
        // AST / Compiler / Static Analysis
        if (!found.containsKey("AST & Static Analysis") &&
                (content.contains("StaticJavaParser") || content.contains("CompilationUnit") || content.contains("ast.parse(")
                        || content.contains("JavaCompiler") || content.contains("babel/parser") || content.contains("ts.createSourceFile"))) {
            found.put("AST & Static Analysis", fileName);
        }
        // NLP / Text Processing / ML
        if (!found.containsKey("NLP / ML Inference") &&
                (content.contains("StanfordCoreNLP") || content.contains("TfidfVectorizer") || content.contains("cosine_similarity")
                        || content.contains("nn.Module") || content.contains("model.fit(") || content.contains("AutoModel")
                        || content.contains("word_tokenize") || content.contains("LemmaAnnotation"))) {
            found.put("NLP / ML Inference", fileName);
        }
        // Fault Localization / Statistical Scoring
        if (!found.containsKey("SBFL (Ochiai / Tarantula)") &&
                (lower.contains("ochiai") && lower.contains("tarantula") && lower.contains("Math.sqrt".toLowerCase()))) {
            found.put("SBFL (Ochiai / Tarantula)", fileName);
        }
        // Concurrency & Synchronization
        if (!found.containsKey("Concurrency / Thread Synchronization") &&
                (content.contains("ReentrantLock") || content.contains("Semaphore") || content.contains("CountDownLatch")
                        || content.contains("BlockingQueue") || content.contains("sync.Mutex") || content.contains("threading.Lock")
                        || content.contains("asyncio.gather") || content.contains("ExecutorService"))) {
            found.put("Concurrency / Thread Synchronization", fileName);
        }
        // Caching / Rate Limiting
        if (!found.containsKey("Caching / Rate Limiting") &&
                (lower.contains("lrucache") || lower.contains("lru_cache") || lower.contains("tokenbucket")
                        || lower.contains("token_bucket") || lower.contains("slidingwindow") || lower.contains("bloomfilter"))) {
            found.put("Caching / Rate Limiting", fileName);
        }
        // Tree / Trie / Union-Find
        if (!found.containsKey("Tree / Disjoint-Set Structures") &&
                (lower.contains("trienode") || lower.contains("segmenttree") || lower.contains("fenwick")
                        || (lower.contains("union(") && lower.contains("find(") && lower.contains("parent[")))) {
            found.put("Tree / Disjoint-Set Structures", fileName);
        }
    }

    private String formatLanguagesSummary(Map<String, Integer> fileCounts, Map<String, Long> lineCounts) {
        if (fileCounts.isEmpty()) return "Unknown";

        // Prefer core code languages for percentage calculation if present
        boolean hasCore = fileCounts.keySet().stream().anyMatch(CORE_CODE_LANGUAGES::contains);
        Map<String, Double> weights = new LinkedHashMap<>();
        double totalWeight = 0.0;

        for (Map.Entry<String, Integer> e : fileCounts.entrySet()) {
            String lang = e.getKey();
            if (hasCore && (lang.equals("Shell") || lang.equals("Dockerfile") || lang.equals("YAML"))) continue;
            double w = lineCounts.containsKey(lang) && lineCounts.get(lang) > 0
                    ? lineCounts.get(lang)
                    : e.getValue() * 10.0;
            weights.put(lang, w);
            totalWeight += w;
        }
        if (weights.isEmpty()) {
            for (Map.Entry<String, Integer> e : fileCounts.entrySet()) {
                weights.put(e.getKey(), (double) e.getValue());
                totalWeight += e.getValue();
            }
        }

        final double denom = Math.max(1.0, totalWeight);
        return weights.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(6)
                .map(e -> {
                    int pct = (int) Math.round((e.getValue() / denom) * 100.0);
                    int files = fileCounts.getOrDefault(e.getKey(), 0);
                    return pct > 0
                            ? String.format("%s (%d%%, %d %s)", e.getKey(), pct, files, files == 1 ? "file" : "files")
                            : String.format("%s (%d %s)", e.getKey(), files, files == 1 ? "file" : "files");
                })
                .collect(Collectors.joining(", "));
    }

    private String classifyArchitecture(boolean hasFrontend, boolean hasBackend, boolean monorepo,
                                        boolean microservices, boolean layeredMvc, boolean componentUi,
                                        boolean hasRoutes, boolean hasModels, boolean hasTemplates,
                                        Set<String> feStack, Set<String> beStack, Map<String, Integer> langs) {
        if (microservices) return "Microservices / Containerized Distributed Architecture";
        if (monorepo && hasFrontend && hasBackend) return "Full-Stack Monorepo (Separate Frontend & Backend)";
        if (hasFrontend && hasBackend) {
            if (feStack.contains("Next.js") || feStack.contains("Nuxt.js") || feStack.contains("SvelteKit") || hasTemplates) {
                return "Full-Stack SSR / Unified Web App";
            }
            return "Full-Stack Web Application (REST / API + UI)";
        }
        if (hasBackend) {
            if (layeredMvc) return "Layered Backend Architecture (Controller -> Service -> Repository)";
            if (beStack.stream().anyMatch(s -> s.contains("ML") || s.contains("PyTorch") || s.contains("TensorFlow"))) {
                return "AI / Machine Learning Pipeline";
            }
            if (hasRoutes || hasModels) return "Backend API Service (MVC / REST)";
            return "Backend Service / CLI Library";
        }
        if (hasFrontend) {
            if (componentUi) return "Component-Based Single-Page Application (SPA)";
            return "Frontend Static / Client-Side Web App";
        }
        if (langs.containsKey("Jupyter Notebook (Python)")) return "Data Science / Notebook Project";
        return "Modular Source Repository";
    }

    private String normalizeLanguage(String lang) {
        return switch (lang) {
            case "TypeScript (TSX)" -> "TypeScript";
            case "JavaScript (JSX)" -> "JavaScript";
            case "C/C++ Header" -> "C++";
            default -> lang;
        };
    }

    private String getExtension(String lowerName) {
        int idx = lowerName.lastIndexOf('.');
        return idx >= 0 ? lowerName.substring(idx) : "";
    }

    private String getTagText(Element parent, String tag) {
        NodeList list = parent.getElementsByTagName(tag);
        if (list.getLength() == 0) return "";
        return list.item(0).getTextContent().trim();
    }

    private String fmtVer(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        Matcher m = Pattern.compile("(\\d+(?:\\.\\d+)?)").matcher(raw);
        return m.find() ? " " + m.group(1) : "";
    }

    private int countMatches(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        int c = 0;
        while (m.find()) c++;
        return c;
    }

    private String safeReadFile(File file, int maxBytes) {
        try {
            if (file.length() > maxBytes) {
                byte[] buf = new byte[maxBytes];
                try (var is = Files.newInputStream(file.toPath())) {
                    int n = is.read(buf);
                    return n > 0 ? new String(buf, 0, n, StandardCharsets.UTF_8) : "";
                }
            }
            return Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
