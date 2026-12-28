package com.bugplatform.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
public class DeepAnalysisAndStackTest {

    @Autowired
    private TechStackDetectorService stackDetector;

    @Autowired
    private DeepRepositoryAnalyzerService deepAnalyzer;

    @Autowired
    private GitAutomationService gitAutomationService;

    @Autowired
    private OpenAIService openAIService;

    @Autowired
    private BugRepository bugRepository;

    @Test
    @DisplayName("Detects React + TypeScript + Vite + Express + MongoDB accurately while ignoring node_modules")
    void testMernTypeScriptStackDetection(@TempDir Path tempDir) throws Exception {
        // Frontend
        Path fe = Files.createDirectories(tempDir.resolve("frontend/src"));
        Files.writeString(tempDir.resolve("frontend/package.json"), """
                {
                  "dependencies": { "react": "^18.3.1", "react-dom": "^18.3.1", "tailwindcss": "^3.4.0", "axios": "^1.7.0" },
                  "devDependencies": { "vite": "^5.3.0", "typescript": "^5.5.0" }
                }
                """);
        Files.writeString(fe.resolve("App.tsx"), """
                import React from 'react';
                export function App() { return <div dangerouslySetInnerHTML={{ __html: userBio }} />; }
                """);

        // Backend with decoy filename NodeController.ts (must NOT trigger Graph/Tree Traversal!)
        Path be = Files.createDirectories(tempDir.resolve("backend/src/controllers"));
        Files.writeString(tempDir.resolve("backend/package.json"), """
                {
                  "dependencies": { "express": "^4.19.2", "mongoose": "^8.5.0" },
                  "devDependencies": { "typescript": "^5.5.0" }
                }
                """);
        Files.writeString(be.resolve("NodeController.ts"), """
                import express from 'express';
                export async function getUser(db: any, id: string) {
                  return db.query(`SELECT * FROM users WHERE id = ${id}`);
                }
                """);

        // Poisoned node_modules with Python file that MUST be ignored!
        Path nm = Files.createDirectories(tempDir.resolve("frontend/node_modules/some-pkg"));
        Files.writeString(nm.resolve("ignored.py"), "print('should never be counted')");

        TechStackDetectorService.TechStackReport report = stackDetector.analyzeRepository(tempDir.toFile());
        assertTrue(report.getLanguages().contains("TypeScript"), "Expected TypeScript in " + report.getLanguages());
        assertFalse(report.getLanguages().contains("Python"), "node_modules Python file must be ignored");
        assertTrue(report.getFrontendStack().contains("React"), "Expected React in " + report.getFrontendStack());
        assertTrue(report.getFrontendStack().contains("Tailwind CSS"), "Expected Tailwind in " + report.getFrontendStack());
        assertTrue(report.getBackendStack().contains("Express.js"), "Expected Express.js in " + report.getBackendStack());
        assertTrue(report.getDatabasesAndInfra().contains("MongoDB"), "Expected MongoDB in " + report.getDatabasesAndInfra());
        assertTrue(report.getBuildAndTesting().contains("Vite"), "Expected Vite in " + report.getBuildAndTesting());
        assertFalse(report.getAlgorithms().contains("Graph/Tree"), "NodeController.ts must NOT falsely trigger Graph/Tree Traversal");
        assertTrue(report.getArchitecturePattern().contains("Full-Stack"), "Expected Full-Stack architecture, got " + report.getArchitecturePattern());

        // Deep scan finds REAL XSS + SQLi bugs (NOT fake Demo.java!)
        DeepRepositoryAnalyzerService.RepoAnalysisResult analysis = deepAnalyzer.analyzeRepository(tempDir.toFile(), report);
        assertTrue(analysis.getFindings().stream().anyMatch(f -> f.getRuleId().equals("JS-XSS")), "Should detect XSS in App.tsx");
        assertTrue(analysis.getFindings().stream().anyMatch(f -> f.getRuleId().equals("JS-SQLI")), "Should detect SQLi in NodeController.ts");
    }

    @Test
    @DisplayName("Detects Python FastAPI + PyTorch + PostgreSQL (never mislabels as Django/Flask)")
    void testPythonFastApiStackAndBugs(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("requirements.txt"), """
                fastapi==0.111.0
                uvicorn==0.30.0
                torch==2.3.1
                psycopg2-binary==2.9.9
                pytest==8.2.0
                """);
        Files.writeString(tempDir.resolve("main.py"), """
                from fastapi import FastAPI
                import yaml

                app = FastAPI()

                def load_cfg(raw, items=[]):
                    return yaml.load(raw)

                def run_query(cursor, user_id):
                    cursor.execute(f"SELECT * FROM users WHERE id = {user_id}")
                """);

        TechStackDetectorService.TechStackReport report = stackDetector.analyzeRepository(tempDir.toFile());
        assertTrue(report.getLanguages().contains("Python"));
        assertTrue(report.getBackendStack().contains("FastAPI"), "Expected FastAPI, got: " + report.getBackendStack());
        assertTrue(report.getBackendStack().contains("PyTorch"), "Expected PyTorch, got: " + report.getBackendStack());
        assertFalse(report.getBackendStack().contains("Django"), "Must NOT falsely report Django");
        assertFalse(report.getBackendStack().contains("Flask"), "Must NOT falsely report Flask");
        assertTrue(report.getDatabasesAndInfra().contains("PostgreSQL"));
        assertTrue(report.getBuildAndTesting().contains("pytest"));

        DeepRepositoryAnalyzerService.RepoAnalysisResult analysis = deepAnalyzer.analyzeRepository(tempDir.toFile(), report);
        assertTrue(analysis.getFindings().stream().anyMatch(f -> f.getRuleId().equals("PY-YAML")));
        assertTrue(analysis.getFindings().stream().anyMatch(f -> f.getRuleId().equals("PY-SQLI")));
        assertTrue(analysis.getFindings().stream().anyMatch(f -> f.getRuleId().equals("PY-MUTABLE-DEFAULT")));
    }

    @Test
    @DisplayName("Detects real tech stack of this very Spring Boot repository")
    void testCurrentRepoStackDetection() {
        TechStackDetectorService.TechStackReport report = stackDetector.analyzeRepository(Path.of(".").toFile());
        assertTrue(report.getLanguages().contains("Java"), "Expected Java, got: " + report.getLanguages());
        assertTrue(report.getBackendStack().contains("Spring Boot 3.4.1"), "Expected Spring Boot 3.4.1, got: " + report.getBackendStack());
        assertTrue(report.getBackendStack().contains("Spring Data JPA"), "Expected JPA, got: " + report.getBackendStack());
        assertTrue(report.getDatabasesAndInfra().contains("H2 Database"), "Expected H2, got: " + report.getDatabasesAndInfra());
        assertTrue(report.getAlgorithms().contains("AST & Static Analysis"), "Expected AST analysis detection");
        assertTrue(report.getTotalSourceFiles() >= 25, "Expected >= 25 source files scanned, got: " + report.getTotalSourceFiles());
    }

    @Test
    @DisplayName("End-to-end ZIP upload analyzes non-Java repo, persists exact stack, patches safely, and embeds report")
    void testZipUploadEndToEnd() throws Exception {
        bugRepository.deleteAll();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            writeZipEntry(zos, "my-py-app-main/requirements.txt", "flask==3.0.3\npymongo==4.8.0\n");
            writeZipEntry(zos, "my-py-app-main/app.py",
                    "import yaml\nimport requests\n"
                    + "def fetch(raw):\n"
                    + "    cfg = yaml.load(raw)\n"
                    + "    return requests.get('https://example.com', verify=False)\n");
        }
        MockMultipartFile zip = new MockMultipartFile("file", "my-py-app-main.zip", "application/zip", baos.toByteArray());
        byte[] outZip = gitAutomationService.processAndFixZip(zip);
        assertNotNull(outZip);
        assertTrue(outZip.length > 0);

        // Verify persisted BugReport has accurate tech stack (NOT Java Demo.java!)
        List<BugReport> saved = bugRepository.findAll();
        assertFalse(saved.isEmpty());
        BugReport first = saved.get(0);
        assertTrue(first.getProjectLanguages().contains("Python"));
        assertTrue(first.getProjectBackendStack().contains("Flask"));
        assertTrue(first.getProjectDatabases().contains("MongoDB"));
        assertFalse(first.getFileLocation().contains("Demo.java"), "Must never fabricate fake Demo.java!");

        // Verify returned ZIP contains report + safely patched app.py
        boolean hasReport = false;
        String patchedPy = null;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(outZip))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.getName().endsWith("BUG_LENS_ANALYSIS_REPORT.md")) hasReport = true;
                if (entry.getName().endsWith("app.py")) {
                    patchedPy = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertTrue(hasReport, "Returned ZIP must include BUG_LENS_ANALYSIS_REPORT.md");
        assertNotNull(patchedPy);
        assertTrue(patchedPy.contains("yaml.safe_load("), "Should safely auto-patch yaml.load to yaml.safe_load");
        assertTrue(patchedPy.contains("verify=True"), "Should safely auto-patch verify=False to verify=True");
    }

    @Test
    @DisplayName("Blocks Zip Slip traversal attacks during ZIP extraction")
    void testZipSlipBlocked() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            writeZipEntry(zos, "../../evil.txt", "pwned");
        }
        MockMultipartFile malicious = new MockMultipartFile("file", "evil.zip", "application/zip", baos.toByteArray());
        assertThrows(SecurityException.class, () -> gitAutomationService.processAndFixZip(malicious));
    }

    @Test
    @DisplayName("OpenAIService produces deterministic complexity & classification (no Math.random())")
    void testDeterministicOpenAIService() {
        String code = "public int f(int x) { if (x > 0) { return 1; } else if (x < 0) { return -1; } return 0; }";
        Map<String, Object> m1 = openAIService.analyzeCodeWithRealAI(code);
        Map<String, Object> m2 = openAIService.analyzeCodeWithRealAI(code);
        assertEquals(m1.get("cyclomaticComplexity"), m2.get("cyclomaticComplexity"));
        assertEquals(3, m1.get("cyclomaticComplexity"));

        Map<String, String> c1 = openAIService.classifyBugDomain("SQL Injection in login", "Dynamic query concat");
        Map<String, String> c2 = openAIService.classifyBugDomain("SQL Injection in login", "Dynamic query concat");
        assertEquals("Security", c1.get("primaryDomain"));
        assertEquals(c1.get("confidence"), c2.get("confidence"));
    }

    private void writeZipEntry(ZipOutputStream zos, String name, String content) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
