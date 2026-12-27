<div align="center">

<img width="100%" src="https://capsule-render.vercel.app/api?type=waving&color=0:0F172A,30:2563EB,65:7C3AED,100:06B6D4&height=270&section=header&text=DocuMind&fontSize=85&fontColor=FFFFFF&animation=fadeIn&fontAlignY=35&desc=Intelligent%20Document%20Workspace&descSize=22&descAlignY=60" alt="DocuMind"/>

<img src="https://readme-typing-svg.demolab.com?font=Fira+Code&weight=600&size=23&duration=3000&pause=1000&color=38BDF8&center=true&vCenter=true&width=850&lines=Your+Documents.+Powered+by+AI.;Intelligent+PDF+Analysis;Persistent+AI+Conversations;Context-Aware+Document+Intelligence;Built+with+Spring+Boot+and+React" alt="DocuMind animated introduction"/>

### An intelligent, secure and context-aware document workspace.

Transform static PDF documents into interactive knowledge using AI-powered search, document analysis and persistent conversations.

<br/>

![Java](https://img.shields.io/badge/Java-21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-4.2-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![React](https://img.shields.io/badge/React-19-20232A?style=for-the-badge&logo=react&logoColor=61DAFB)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?style=for-the-badge&logo=postgresql&logoColor=white)

![Gemini](https://img.shields.io/badge/Google_Gemini-AI-8B5CF6?style=for-the-badge&logo=googlegemini&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED?style=for-the-badge&logo=docker&logoColor=white)
![JWT](https://img.shields.io/badge/Nimbus-JWT-EC4899?style=for-the-badge&logo=jsonwebtokens&logoColor=white)
![Vite](https://img.shields.io/badge/Vite-Frontend-646CFF?style=for-the-badge&logo=vite&logoColor=white)

<br/>

![Tests](https://img.shields.io/badge/Local_Tests-129_Passed-10B981?style=flat-square)
![Smoke Tests](https://img.shields.io/badge/Docker_Smoke_Tests-25%2F25-10B981?style=flat-square)
![Security](https://img.shields.io/badge/Known_Advisory_Matches-0-10B981?style=flat-square)
![App Size](https://img.shields.io/badge/Application-64.59_MiB-06B6D4?style=flat-square)
![PDF Limit](https://img.shields.io/badge/PDF_Limit-50_MiB-F59E0B?style=flat-square)

---

**[Overview](#overview) · [Features](#features) · [Showcase](#application-showcase) · [Architecture](#architecture) · [Performance](#performance) · [Testing](#testing) · [Setup](#getting-started)**

</div>

---

## Overview

**DocuMind** is a full-stack AI document management platform designed to make working with PDF documents more intelligent, efficient and interactive.

Traditional PDF readers display information but do not actively help users discover, understand and discuss its contents.

DocuMind bridges this gap through:

- Context-aware AI conversations.
- Retrieval-augmented generation (RAG).
- Persistent document memory.
- Searchable PDF indexing.
- Secure, owner-isolated document storage.
- Resumable, chunk-based file uploads.
- A responsive document management interface.

The platform provides two complementary AI experiences: **AI Studio** for document-focused analysis and **AI Chat** for broader conversational assistance.

---

## Features

<table>
<tr>
<td width="50%" valign="top">

### AI Studio

- Upload and preview PDF documents.
- Ask document-specific questions.
- Retrieve relevant PDF passages.
- Generate AI explanations.
- Review source-page references.

</td>
<td width="50%" valign="top">

### AI Chat

- General conversational assistance.
- Context-aware document discussions.
- Persistent conversation history.
- Resume previous conversations.
- User-controlled conversation deletion.

</td>
</tr>
<tr>
<td width="50%" valign="top">

### Document Memory

- Access previously uploaded PDFs.
- Retrieve relevant indexed content.
- Select a particular document as context.
- Search saved PDF documents.
- Delete documents with confirmation.

</td>
<td width="50%" valign="top">

### Document Management

- Document library and operation history.
- Image-to-PDF conversion.
- Dashboard statistics.
- Dark and light themes.
- Responsive navigation and authentication.

</td>
</tr>
</table>

<details>
<summary><b>How does context-aware AI assistance work?</b></summary>

The assistant combines the user's current question with recent conversation context and relevant excerpts retrieved from owned, indexed PDF documents.

Conversations are stored in PostgreSQL and can be reopened later.

This is application-level contextual adaptation, rather than retraining the Gemini model or modifying its weights.

</details>

<details>
<summary><b>How does DocuMind handle large documents?</b></summary>

PDF uploads are divided into chunks of up to 8 MiB.

The application supports:

- Resumable uploads.
- Maximum PDF size of 50 MiB (52,428,800 bytes).
- SHA-256 integrity verification.
- Streaming file operations.
- PDF text extraction and indexing.

These mechanisms help control memory consumption during file handling.

</details>

<details>
<summary><b>How is user data protected?</b></summary>

Document access and conversation operations are scoped to the authenticated owner.

The application uses Spring Security, Nimbus JOSE + JWT, token validation and server-side ownership checks.

Deletion requests are protected against unauthorized and cross-user access.

Relevant PDF excerpts and conversation context may be sent to Google Gemini when generating AI responses.

</details>

---

## Application Showcase

<div align="center">

### Dashboard

<a href="docs/screenshots/Dashboard.png">
<img src="docs/screenshots/Dashboard.png" width="95%" alt="DocuMind dashboard"/>
</a>

Document operation statistics and the central workspace navigation.

### AI Support

<a href="docs/screenshots/AI_Support.png">
<img src="docs/screenshots/AI_Support.png" width="95%" alt="DocuMind AI Support"/>
</a>

Context-aware conversations, persistent chat history and document memory.

### Document Analytics

<a href="docs/screenshots/Analytics.png">
<img src="docs/screenshots/Analytics.png" width="95%" alt="DocuMind analytics interface"/>
</a>

### Image-to-PDF Converter

<a href="docs/screenshots/Pdf_Conversition.png">
<img src="docs/screenshots/Pdf_Conversition.png" width="95%" alt="DocuMind PDF conversion interface"/>
</a>

Convert images into organized PDF documents.

### Authentication

<a href="docs/screenshots/Sign_In.png">
<img src="docs/screenshots/Sign_In.png" width="95%" alt="DocuMind sign-in interface"/>
</a>

Secure access to personalized document workspaces.

<sub>Click any screenshot to view its original image.</sub>

</div>

---

## Architecture

**[Explore the Complete System Architecture](docs/ARCHITECTURE.md)**

DocuMind follows a layered architecture with a React presentation layer, a Spring Boot API layer, persistent storage and an external AI generation service.

```mermaid
flowchart TB
    U["User / Browser"]:::client
    W["Caddy Web Server"]:::gateway
    F["React + Vite Frontend"]:::client

    subgraph B["Spring Boot Backend"]
        S["Spring Security + Nimbus JWT"]:::security
        API["REST API Controllers"]:::backend
        UP["Chunked Upload Service"]:::backend
        PDF["PDFBox Extraction"]:::backend
        RAG["Document Retrieval / RAG"]:::ai
        CHAT["AI Conversation Service"]:::ai
    end

    DB[("PostgreSQL 16")]:::database
    FS[("Persistent PDF Storage")]:::storage
    G["Google Gemini API"]:::ai

    U --> W
    W --> F
    W --> S
    S --> API
    API --> UP
    UP --> FS
    FS --> PDF
    PDF --> DB
    API --> CHAT
    API --> RAG
    CHAT --> DB
    CHAT --> RAG
    RAG --> DB
    RAG --> G
    G --> RAG
    RAG --> CHAT

    classDef client fill:#1D4ED8,color:#fff,stroke:#60A5FA
    classDef gateway fill:#0E7490,color:#fff,stroke:#22D3EE
    classDef security fill:#BE185D,color:#fff,stroke:#F472B6
    classDef backend fill:#047857,color:#fff,stroke:#34D399
    classDef ai fill:#6D28D9,color:#fff,stroke:#C4B5FD
    classDef database fill:#1E40AF,color:#fff,stroke:#93C5FD
    classDef storage fill:#B45309,color:#fff,stroke:#FBBF24
```

### Document processing pipeline

```mermaid
flowchart LR
    A["Upload PDF"] --> B["8 MiB Chunks"]
    B --> C["SHA-256 Verification"]
    C --> D["Persistent Storage"]
    D --> E["Text Extraction"]
    E --> F["Search Index"]
    F --> G["Relevant Excerpts"]
    G --> H["Gemini Response"]

    style A fill:#2563EB,color:#fff
    style C fill:#059669,color:#fff
    style F fill:#D97706,color:#fff
    style H fill:#7C3AED,color:#fff
```

The retrieval pipeline uses PostgreSQL full-text search and indexed document chunks. It does not require a separate vector database.

---

## Tech Stack

| Layer | Technology |
|:---|:---|
| Frontend | React 19, Vite, JavaScript |
| UI and animation | CSS, Framer Motion, Lucide |
| Backend | Java 21, Spring Boot 4.2 |
| API | REST, streaming responses |
| Database | PostgreSQL 16 |
| Security | Spring Security, Nimbus JOSE + JWT |
| PDF processing | Apache PDFBox, PDF.js |
| AI generation | Google Gemini |
| Document retrieval | PostgreSQL full-text search and GIN indexes |
| Build tools | Maven, npm |
| Reverse proxy | Caddy |
| Containerization | Docker, Docker Compose |
| Verification | JUnit, PowerShell smoke tests, GitHub Actions |

---

## Performance

<div align="center">

### Local performance benchmark

| Metric | Measured result |
|:---|---:|
| Measured sequential requests | **150** |
| Concurrent test requests | **50** |
| Successful concurrent requests | **50 / 50** |
| Average concurrent batch latency | **18.90 ms** |
| P95 concurrent batch latency | **32.88 ms** |
| Failed concurrent requests | **0** |

</div>

### API response time

| Endpoint | Average latency |
|:---|---:|
| `/api/health` | 8.09 ms |
| `/api/auth/me` | 6.02 ms |
| `/api/pdf/history` | 14.26 ms |
| `/api/learning/support/documents` | 10.27 ms |
| `/api/learning/support/conversations` | 7.44 ms |

```mermaid
xychart-beta
    title "Average Local API Latency (ms)"
    x-axis ["Health", "Profile", "History", "Documents", "Chats"]
    y-axis "Milliseconds" 0 --> 20
    bar [8.09, 6.02, 14.26, 10.27, 7.44]
```

### Application package size

| Artifact | Size |
|:---|---:|
| Executable Spring Boot JAR | 61.93 MiB |
| Production frontend | 2.66 MiB |
| Combined application artifacts | **64.59 MiB** |
| Git-visible source estimate before final documentation | 2.09 MiB |

### Docker memory snapshot

| Container | Memory usage |
|:---|---:|
| Spring Boot | 270.80 MiB |
| PostgreSQL | 45.18 MiB |
| Caddy | 10.62 MiB |
| Total | **326.60 MiB** |

<details>
<summary><b>Benchmark methodology and limitations</b></summary>

Measurements were collected locally on December 27, 2026.

The sequential benchmark used 30 measured requests per endpoint.

The concurrent benchmark consisted of 10 batches of five concurrent requests.

Reported batch latency is not individual-request P95 latency.

These measurements exclude live Gemini response latency and do not represent production-scale load testing.

Memory figures represent a Docker statistics snapshot rather than peak memory consumption.

Docker images include runtime and operating system layers; their sizes differ from the application artifact sizes.

</details>

---

## Testing

### Verification report

| Test suite | Result |
|:---|:---:|
| Java automated tests | 129 / 129 |
| Local API and Gemini smoke tests | 25 / 25 |
| Docker smoke tests | 25 / 25 |
| Persistent chat verification | 11 / 11 |
| Blank conversation behavior | 5 / 5 |
| PDF deletion and ownership checks | 11 / 11 |
| Post-security-update AI chat checks | 4 / 4 |

### Security verification

| Verification | Observed result |
|:---|:---|
| Frontend dependency audit | No reported vulnerabilities |
| Backend OSV dependency scan | 95 runtime dependencies scanned |
| Known advisory matches | 0 at time of scan |
| Invalid JWT rejection | Passed |
| Unauthorized access protection | Passed |
| Cross-user document access | Passed |
| Cross-user PDF deletion protection | Passed |
| Targeted Git secret scan | No matches reported |

Security audit results are point-in-time observations, not a guarantee that the application is free from vulnerabilities.

The smoke test suite includes legacy adaptive quiz APIs that are retained in the backend but are not exposed as practice tabs in the current AI Chat interface.

Live Gemini tests depend on valid API credentials, provider availability and API quotas.

---

## Getting Started

### Prerequisites

- Docker Desktop or Docker Engine with Compose.
- Git.
- A valid Google Gemini API key.
- Java 21 and Node.js 24 if developing without Docker.

### 1. Configure the environment

From the repository root, create a local environment file.

```powershell
Copy-Item .env.example .env.local
```

Replace the example values in `.env.local` with real credentials.

| Environment variable | Purpose |
|:---|:---|
| `DB_PASSWORD` | PostgreSQL password |
| `JWT_SECRET` | Strong signing secret, at least 32 bytes |
| `GEMINI_API_KEY` | Google Gemini API access |
| `GEMINI_PRIMARY_MODEL` | Primary Gemini model |
| `GEMINI_FALLBACK_MODEL` | Fallback Gemini model |
| `BACKEND_MEMORY_LIMIT` | Backend container memory limit |
| `DOCUMENT_STORAGE_ROOT` | PDF storage directory |
| `UPLOAD_STORAGE_ROOT` | Temporary upload directory |

Never commit real environment files or API credentials.

### 2. Build and start the application

```powershell
docker compose --env-file .env.local up -d --build
```

### 3. Check container health

```powershell
docker compose --env-file .env.local ps
```

### 4. Open DocuMind

**Application:** [http://127.0.0.1:8081](http://127.0.0.1:8081)

**API Health:** [http://127.0.0.1:8081/api/health](http://127.0.0.1:8081/api/health)

### 5. Run automated smoke tests

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File ".\scripts\smoke-test.ps1" -BaseUrl "http://127.0.0.1:8081" -RunAI
```

### Stop the application

```powershell
docker compose --env-file .env.local down
```

Docker named volumes preserve database and PDF storage data across normal container recreation.

Do not use `down -v` unless intentionally deleting persistent application data.

---

## API Overview

<details>
<summary><b>Authentication APIs</b></summary>

| Method | Endpoint |
|:---|:---|
| POST | `/api/auth/register` |
| POST | `/api/auth/login` |
| GET | `/api/auth/me` |

Protected endpoints require a valid bearer token.

</details>

<details>
<summary><b>Document and AI APIs</b></summary>

| Method | Endpoint |
|:---|:---|
| GET | `/api/pdf/history` |
| GET | `/api/learning/support/documents` |
| GET | `/api/learning/support/conversations` |
| POST | `/api/learning/support/chat` |
| GET | `/api/health` |

Additional APIs support chunked upload, PDF preparation, indexing, conversion, document deletion and conversation management.

</details>

---

## Project Structure

```text
documind/
|
|-- .github/workflows/
|   `-- ci.yml
|
|-- src/
|   |-- main/
|   |   |-- java/documind/
|   |   |   |-- config/
|   |   |   |-- controller/
|   |   |   |-- dto/
|   |   |   |-- entity/
|   |   |   |-- exception/
|   |   |   |-- repository/
|   |   |   |-- security/
|   |   |   |-- service/
|   |   |   `-- upload/
|   |   `-- resources/
|   `-- test/
|
|-- documind-frontend/
|   |-- src/
|   `-- package.json
|
|-- docs/
|   `-- screenshots/
|
|-- scripts/
|-- Dockerfile
|-- compose.yaml
|-- .env.example
|-- pom.xml
`-- README.md
```

---

## Continuous Integration

The GitHub Actions workflow is configured to:

- Build the backend with Java 21.
- Start a PostgreSQL test service.
- Run Maven verification.
- Generate backend test reports.
- Install frontend dependencies using npm ci.
- Build the production frontend.
- Enforce application artifact size limits.

The local verification results are documented above. Remote GitHub Actions results will be verified after the repository is updated.

---

## Deployment

DocuMind provides a multi-stage Docker build and a production-style Docker Compose configuration.

The deployment architecture includes:

- Caddy reverse proxy.
- Spring Boot application container.
- PostgreSQL database container.
- Persistent document and database volumes.
- Container health checks.
- Configurable JVM and container memory limits.

**Public deployment:** [🚀 Launch DocuMind](https://awake-endurance-production-8737513a.up.railway.app)

**Cloud infrastructure:** Railway + Neon PostgreSQL + Gemini AI.

**Deployment note:** Free hosting is subject to monthly resource allowances and idle sleep. The first request after inactivity may experience a cold-start delay.

---

## Author

<div align="center">

### Nishu Gupta

Computational Mathematics and Data Science  
National Institute of Technology, Rourkela

[![GitHub](https://img.shields.io/badge/GitHub-Nishu84570-181717?style=for-the-badge&logo=github&logoColor=white)](https://github.com/Nishu84570)

<br/>

**Built with a focus on secure backend engineering, intelligent document retrieval and practical AI integration.**

<img width="100%" src="https://capsule-render.vercel.app/api?type=waving&color=0:0F172A,35:2563EB,70:7C3AED,100:06B6D4&height=120&section=footer" alt="DocuMind footer"/>

</div>

