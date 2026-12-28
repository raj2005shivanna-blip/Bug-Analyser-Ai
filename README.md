<div align="center">

<!-- Futuristic Animated Header -->
<img src="https://capsule-render.vercel.app/api?type=waving&color=0:0f172a,50:1e1b4b,100:06b6d4&height=210&section=header&text=BUG%20LENS-AI&fontSize=56&fontColor=e2e8f0&fontAlignY=38&desc=Autonomous%20Multi-Stack%20Bug%20Analysis%20%E2%80%A2%20Auto-Fix%20%E2%80%A2%20Verified%20Diff%20Intelligence&descSize=16&descAlignY=62&animation=fadeIn" width="100%" />

<!-- Dynamic Typing Tagline -->
<a href="https://github.com/raj2005shivanna-blip/Bug-Analyser-Ai">
  <img src="https://readme-typing-svg.demolab.com?font=Orbitron&weight=600&size=18&duration=3000&pause=1000&color=22D3EE&center=true&vCenter=true&width=720&lines=Multi-Stack+Project+Scanner+%26+Auto-Fix+Engine;Programmatic+java-diff-utils+Folder-by-Folder+Reports;JavaParser+AST+%E2%80%A2+SBFL+Ochiai+%E2%80%A2+Real-Time+WebSockets" alt="Typing SVG" />
</a>

<br/>

<!-- Futuristic Status & Stack Badges -->
![Java](https://img.shields.io/badge/Java_17-0f172a?style=for-the-badge&logo=openjdk&logoColor=38bdf8)
![Spring Boot](https://img.shields.io/badge/Spring_Boot_3.4.1-0f172a?style=for-the-badge&logo=springboot&logoColor=22c55e)
![Maven](https://img.shields.io/badge/Maven-0f172a?style=for-the-badge&logo=apachemaven&logoColor=f43f5e)
![JavaParser](https://img.shields.io/badge/JavaParser_AST-0f172a?style=for-the-badge&logo=java&logoColor=fb923c)
![Stanford CoreNLP](https://img.shields.io/badge/Stanford_CoreNLP-0f172a?style=for-the-badge&logo=ai&logoColor=a855f7)
![java-diff-utils](https://img.shields.io/badge/java--diff--utils-0f172a?style=for-the-badge&logo=git&logoColor=10b981)
![PDFBox](https://img.shields.io/badge/Apache_PDFBox-0f172a?style=for-the-badge&logo=adobeacrobatreader&logoColor=f43f5e)
![WebSockets](https://img.shields.io/badge/WebSockets-0f172a?style=for-the-badge&logo=socketdotio&logoColor=22d3ee)

<br/>

![GitHub stars](https://img.shields.io/github/stars/raj2005shivanna-blip/Bug-Analyser-Ai?style=flat-square&color=06b6d4&labelColor=0f172a)
![GitHub last commit](https://img.shields.io/github/last-commit/raj2005shivanna-blip/Bug-Analyser-Ai?style=flat-square&color=a855f7&labelColor=0f172a)
![Repo size](https://img.shields.io/github/repo-size/raj2005shivanna-blip/Bug-Analyser-Ai?style=flat-square&color=22c55e&labelColor=0f172a)

</div>

---

## 🌌 Overview

**Bug Lens-AI** is an automated multi-stack bug detection, auto-fix, and static code intelligence platform built with **Java 17** and **Spring Boot 3.4.1**. Upload any project as a `.zip` archive (or paste a GitHub repository URL) and Bug Lens-AI automatically:

1. Safely extracts your project into an isolated workspace (`/tmp/bug-analyser/{jobId}/original/` and `/fixed/`) with strict **Zip-Slip** path traversal protection.
2. Detects **all tech stacks and frameworks** from real manifests and source code (monorepo & multi-stack aware).
3. Runs deep **JavaParser AST** + multi-language static analysis and applies verified full-file fixes strictly inside `/fixed/`.
4. Compares `/original/` vs `/fixed/` programmatically using **`java-diff-utils`** to guarantee 100% accurate folder paths, changed line numbers, unified/side-by-side diffs, and dynamic **Hours Saved**.
5. Exports a downloadable **fixed `.zip`**, **JSON change report**, and **PDF change report**.

---

## ⚡ Core Intelligence Modules

| Module | Capability | Engine / Service |
| :--- | :--- | :--- |
| **📦 Safe ZIP Workspace** | Isolated `/original/` & `/fixed/` extraction, Zip-Slip guard, skips vendor/binary dirs | `ZipWorkspaceService` |
| **🏗️ Multi-Stack Detection** | Detects Java (Spring Boot, Hibernate), JS/TS (React, Next.js, Express, Vue, Angular, NestJS, Svelte), Python (Django, Flask, FastAPI), Go, Rust, C#/.NET, PHP (Laravel, Symfony), Flutter/Dart, C/C++ | `StackDetectorService` & `TechStackDetectorService` |
| **🛠️ Multi-Stack Auto-Fix** | JavaParser AST pre-analysis + strict JSON AI fixer (optional LLM) + deterministic full-file safe patcher | `MultiStackAnalyzerService` & `DeepRepositoryAnalyzerService` |
| **📐 Programmatic Diff & Reports** | Exact folder-by-folder diffs, changed lines, `Hours Saved` metric, JSON & PDF exports | `ChangeReportService` (`java-diff-utils` & PDFBox) |
| **🧠 NLP Triage & Deduplication** | Tokenization, lemmatization, and deterministic domain classification | `NLPCompressionService` (Stanford CoreNLP) & `OpenAIService` |
| **🎯 Formal Fault Intelligence** | SBFL (Ochiai/Tarantula), taint tracking, anti-pattern shield, blast radius, in-memory compiler sandbox, mutation testing, deadlock & memory-leak checks | `AdvancedAnalyticsService` & differentiator engines |
| **⚡ Real-Time Telemetry** | Streams live extraction, stack detection, patching, and diff logs to the UI | Spring WebSockets (SockJS / STOMP) |

---

## 🛰️ System Architecture

```mermaid
flowchart LR
    A["ZIP Upload / GitHub Repo"] --> B["ZipWorkspaceService\n(Zip-Slip Safe, Skip Vendor/Binaries)"]
    B --> C["StackDetectorService\n(Multi-Stack Manifest & Source Scan)"]
    C --> D["MultiStackAnalyzerService\n(JavaParser AST + AI/Safe Fixer)"]
    D --> E["/fixed/ Workspace\n(/original/ Untouched)"]
    E --> F["ChangeReportService\n(java-diff-utils Exact Diff)"]
    F --> G["Dashboard UI & Exports\n(Fixed ZIP, JSON, PDF, Hours Saved)"]

    style A fill:#0f172a,stroke:#22d3ee,color:#e2e8f0
    style B fill:#1e1b4b,stroke:#a855f7,color:#e2e8f0
    style C fill:#0f172a,stroke:#38bdf8,color:#e2e8f0
    style D fill:#1e1b4b,stroke:#f43f5e,color:#e2e8f0
    style E fill:#0f172a,stroke:#22c55e,color:#e2e8f0
    style F fill:#1e1b4b,stroke:#f59e0b,color:#e2e8f0
    style G fill:#0f172a,stroke:#22d3ee,color:#e2e8f0
```

---

## 🔌 Key REST Endpoints

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `POST` | `/api/jobs/analyze-zip` | Upload `.zip`, detect multi-stack frameworks, auto-fix into `/fixed/`, compute programmatic diff & `hoursSaved` |
| `GET` | `/api/jobs/{jobId}/report` | Fetch full folder-by-folder JSON change report |
| `GET` | `/api/jobs/{jobId}/download` | Download the patched `/fixed/` project as `.zip` |
| `GET` | `/api/jobs/{jobId}/report/download` | Download structured JSON report |
| `GET` | `/api/jobs/{jobId}/report/pdf` | Download formatted PDF change report |
| `POST` | `/api/repo/autofix` | Clone and deeply analyze a GitHub repository URL |
| `POST` | `/api/zip/autofix` | Legacy ZIP auto-fix endpoint returning patched ZIP directly |
| `GET` | `/api/bugs` | Retrieve persisted bug findings for dashboard & charts |
| `GET` | `/api/evaluate` | Model evaluation metrics & confusion matrix |
| `GET/POST` | `/api/advanced/*` | SBFL, taint analysis, anti-pattern shield, blast radius, compiler sandbox, mutation testing, deadlock & leak profilers |

---

## ⏱️ Hours Saved Formula

Calculated dynamically in `ChangeReportService` using **only diff-confirmed resolved issues**:

- **CRITICAL**: `2.0 hrs`
- **HIGH**: `1.5 hrs`
- **MEDIUM**: `0.75 hrs`
- **LOW**: `0.5 hrs`
- **Automated Scan / Triage**: `0.02 hrs` per scanned file (capped at `5.0 hrs`)

Reported in the UI summary bar, live WebSocket stream, JSON API/export, and PDF report.

---

## 🚀 Quick Start

### Prerequisites
- **Java 17+**
- **Git** (for scanning GitHub repository URLs)

### Run Locally
```bash
./mvnw spring-boot:run
```
Open **`http://localhost:8081`** in your browser.

### Optional Live LLM Enrichment
Bug Lens-AI works fully offline using deterministic AST/static analysis and safe full-file patching. To also enable live LLM-powered targeted fixes and executive summaries, export either key before starting the server:
```bash
export GEMINI_API_KEY="your-gemini-key"
# or
export OPENAI_API_KEY="your-openai-key"
```

### Run Tests
```bash
./mvnw clean test
```
Covers context loading, multi-stack detection, Zip-Slip blocking, `java-diff-utils` diff verification, `hoursSaved`, PDF/JSON exports, and all formal analysis engines (**23/23 tests passing**).

---

<div align="center">
<sub>Built with Java 17, Spring Boot, JavaParser, Stanford CoreNLP, java-diff-utils & Apache PDFBox</sub>
</div>
