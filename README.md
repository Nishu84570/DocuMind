
# 🧠 DocuMind — AI-Powered Document Intelligence Platform

![Java](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2.0-brightgreen)
![React](https://img.shields.io/badge/React-19-blue)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-336791)
![PDFBox](https://img.shields.io/badge/PDFBox-3.0.3-red)
![AI](https://img.shields.io/badge/AI-Google%20Gemini-purple)
![Tests](https://img.shields.io/badge/Automated%20Tests-110%2F110-brightgreen)
![Architecture](https://img.shields.io/badge/Architecture-Full%20Stack-blueviolet)

## 📌 Overview

DocuMind is a full-stack AI-powered document intelligence platform
designed to upload, process, index, analyze, and interact with PDF
documents through natural language.

The platform combines memory-efficient file handling, persistent
document indexing, retrieval-augmented generation (RAG), streaming
AI responses, and secure user-specific document management.

Unlike conventional PDF analysis applications that repeatedly process
entire documents, DocuMind uses reusable document indexes, bounded
caching, and selective context retrieval to reduce redundant
computation and improve document preparation efficiency.

---

## ✨ Key Features

### Document Management

- Large PDF uploads up to 1 GiB.
- Resumable uploads using 8 MiB chunks.
- SHA-256-based duplicate detection.
- User-specific document storage.
- PDF preview with HTTP byte-range support.
- Document history and workspace management.
- Image-to-PDF conversion.

### AI-Powered Document Intelligence

- Natural language conversations with PDF documents.
- Retrieval-Augmented Generation (RAG).
- PostgreSQL full-text search and GIN indexing.
- Page-aware document chunking.
- Bounded retrieved context for AI requests.
- Real-time AI response streaming using Server-Sent Events.
- Quality-aware PDF text extraction.
- Gemini Files API integration.
- Primary and fallback Gemini models.

### Performance and Reliability

- Persistent PostgreSQL-backed document indexes.
- Bounded in-memory text extraction cache.
- Cache expiration and invalidation.
- Global and per-user AI concurrency limits.
- Circuit breaker and cooldown mechanisms.
- Adaptive upload timeouts.
- Resumable upload recovery.
- Memory-efficient large-file processing.

### Security

- JWT-based stateless authentication.
- BCrypt password hashing.
- Protected document endpoints.
- User-specific document access and cache isolation.
- Restricted CORS configuration.
- Custom authentication and authorization error responses.
- Environment-based secret configuration.
- Request-scoped security context for asynchronous processing.

---

## 🏗️ System Architecture

```mermaid
flowchart TD
    U[User] --> FE[React Frontend]
    FE --> API[Spring Boot REST APIs]
    API --> SEC[JWT Security Filter]

    SEC --> UP[Chunked Upload Engine]
    SEC --> PREP[Document Preparation]
    SEC --> CHAT[Document Chat]
    SEC --> IMG[Image to PDF]

    UP --> FS[(Document Storage)]
    PREP --> FS
    PREP --> PDF[PDFBox Extraction]
    PDF --> CACHE[Bounded Text Cache]
    PDF --> CHUNK[Document Chunking]
    CHUNK --> DB[(PostgreSQL Document Index)]

    CHAT --> QUERY[Query Planning]
    QUERY --> RET[Document Retrieval]
    RET --> DB
    RET --> CTX[Bounded Retrieved Context]

    CTX --> REL[AI Reliability Layer]
    REL --> PRIMARY[Gemini Flash-Lite]
    PRIMARY -->|Eligible Failure| FALLBACK[Gemini Flash]

    PRIMARY --> SSE[SSE Streaming]
    FALLBACK --> SSE
    SSE --> FE
```

---

## 📄 Large File Upload Architecture

DocuMind supports resumable PDF uploads with a configured maximum
document size of 1 GiB.

```mermaid
flowchart LR
    A[Large PDF] --> B[Create Upload Session]
    B --> C[Split into 8 MiB Chunks]
    C --> D[Upload Chunks]
    D --> E[Persist Upload Progress]
    E --> F{All Chunks Received?}
    F -->|No| D
    F -->|Yes| G[Finalize Document]
    G --> H[Validate and Store PDF]
    H --> I[Document Preparation]
```

### Chunk Calculation

For a 1 GiB PDF:

    File size = 1024 MiB
    Chunk size = 8 MiB
    Number of chunks = ceil(1024 / 8)
                     = 128 chunks

This architecture avoids requiring the entire uploaded document
to be held in application memory at once.

Interrupted uploads can resume using valid upload sessions and
previously stored chunks.

---

## 🤖 Retrieval-Augmented Generation

DocuMind retrieves relevant document content instead of sending
entire indexed documents to the language model.

```mermaid
flowchart LR
    A[PDF Document] --> B[Text Extraction]
    B --> C[Page-Aware Chunking]
    C --> D[(PostgreSQL Index)]
    E[User Question] --> F[Query Planner]
    F --> G[Relevant Chunk Retrieval]
    D --> G
    G --> H[Bounded Context]
    H --> I[Gemini AI]
    I --> J[Streaming Response]
```

### RAG Processing Pipeline

1. Extract document text using Apache PDFBox.
2. Divide extracted content into page-aware chunks.
3. Persist document metadata and searchable chunks.
4. Analyze the user's question.
5. Retrieve relevant document content.
6. Construct a bounded AI context.
7. Generate and stream the AI response.

The retrieved-context streaming pipeline is configured with a
maximum document context of 24,000 characters.

---

## ⚡ Architecture Configuration

| Configuration | Value |
|---|---:|
| Maximum PDF upload size | 1 GiB |
| Upload chunk size | 8 MiB |
| Upload session TTL | 24 hours |
| Global AI concurrency limit | 6 |
| Per-user AI concurrency limit | 3 |
| AI permit acquisition timeout | 1 second |
| Local text cache budget | 32 MiB |
| Maximum text cache entries | 100 |
| Text cache TTL | 60 minutes |
| Gemini file cache TTL | 24 hours |
| Maximum local extraction pages | 150 |
| Maximum local extraction characters | 150,000 |
| Maximum retrieved context | 24,000 characters |
| Maximum retrieved-context question length | 4,000 characters |
| AI model routing | Primary + fallback |

These values represent application configuration limits rather
than independently measured throughput or production capacity.

---

## 📊 Performance Benchmarks

### Persistent Document Preparation Cache

Previously recorded local benchmark:

| Metric | Reported Result |
|---|---:|
| Cold server-side preparation latency | 709 ms |
| Average cached preparation latency | 3.4 ms |
| Observed speedup | Approximately 208x |
| Calculated latency reduction | 99.52% |
| Repeated warm-cache requests | 10 |
| Benchmark document size | 4 pages |
| Indexed document chunks | 4 |

### Performance Calculation

    Speedup = Cold latency / Average warm latency

    Speedup = 709 / 3.4
            = 208.53x

    Latency reduction = ((709 - 3.4) / 709) * 100
                      = 99.52%

The benchmark measures the server-side document preparation
execution path. It does not represent a 208x improvement in
Gemini inference or overall application performance.

### Benchmark Methodology

The cache benchmark scripts separately record:

- Server-reported request latency.
- Client-observed HTTP request latency.
- Average and median response latency.
- Minimum and maximum HTTP latency.
- HTTP p95 latency.
- Cache hit rate.
- Database integrity before and after repeated requests.

The persistence test additionally verifies that the original
document index and chunks remain available after a JVM restart.

Benchmark scripts:

- `tests/phase26/test_06a_cache_performance.py`
- `tests/phase26/test_06b_persistent_cache.py`

Historical measurements are environment-dependent and should
be reproduced before making deployment-specific performance claims.

---

## 🧠 Caching Architecture

DocuMind uses separate caching mechanisms for different stages
of document processing.

| Cache | Purpose |
|---|---|
| In-memory text cache | Avoid repeated local PDF extraction |
| Persistent document index | Reuse prepared document content |
| Gemini file cache | Reuse eligible remote file references |

The in-memory text extraction cache is bounded by:

- 100 entries.
- 32 MiB accounted cache size.
- 60-minute expiration policy.

Persistent document indexes are stored in PostgreSQL and can
remain available across application restarts.

---

## 🛡️ AI Reliability Architecture

```mermaid
flowchart TD
    A[AI Request] --> B{Concurrency Permit Available?}
    B -->|No| C[Controlled Rejection]
    B -->|Yes| D[Primary Gemini Model]
    D --> E{Request Successful?}
    E -->|Yes| F[Return Response]
    E -->|Eligible Failure| G[Fallback Gemini Model]
    G --> H[Response or Controlled Failure]
```

The reliability layer includes:

- Global concurrency control.
- Per-user concurrency control.
- Bounded permit acquisition.
- Circuit breaker mechanisms.
- Failure cooldown policies.
- Adaptive timeout configuration.
- Primary and fallback model routing.

Both configured AI models use the Gemini provider. This is
multi-model fallback, not independent multi-provider failover.

---

## 🛠️ Technology Stack

### Backend

| Technology | Purpose |
|---|---|
| Java 21 | Application development |
| Spring Boot 4.2.0 | Backend framework |
| Spring MVC | REST API development |
| Spring Security | Authentication and authorization |
| Spring Data JPA | Data persistence |
| Hibernate | Object-relational mapping |
| PostgreSQL | Relational storage and document indexing |
| Apache PDFBox 3.0.3 | PDF processing |
| JJWT 0.12.6 | JWT authentication |
| Jackson | JSON serialization |
| Lombok | Boilerplate reduction |
| Maven | Build and dependency management |

### Frontend

| Technology | Declared Version |
|---|---|
| React | ^19.0.0 |
| React Router | ^7.4.0 |
| Vite | ^6.2.4 |
| Axios | ^1.8.4 |
| Framer Motion | ^12.6.3 |
| PDF.js | ^6.5.438 |
| Hash WASM | ^4.13.0 |
| React Markdown | ^10.1.0 |
| Lucide React | ^0.468.0 |
| React Hot Toast | ^2.5.2 |

### AI and Testing

- Google Gemini API
- Gemini Flash-Lite
- Gemini Flash
- Server-Sent Events (SSE)
- JUnit
- Spring Boot Test
- Python
- Requests
- PostgreSQL Python drivers

---

## 📁 Project Structure

```text
documind/
│
├── src/
│   ├── main/
│   │   ├── java/documind/
│   │   │   ├── config/
│   │   │   ├── controller/
│   │   │   ├── dto/
│   │   │   ├── entity/
│   │   │   ├── repository/
│   │   │   ├── security/
│   │   │   └── service/
│   │   └── resources/
│   │       └── application.properties
│   └── test/
│       └── java/documind/
│
├── documind-frontend/
│   ├── src/
│   │   ├── api/
│   │   ├── components/
│   │   ├── context/
│   │   ├── hooks/
│   │   ├── pages/
│   │   └── styles/
│   ├── package.json
│   └── vite.config.js
│
├── tests/
│   └── phase26/
│
├── .mvn/
├── .gitignore
├── mvnw
├── mvnw.cmd
├── pom.xml
└── README.md
```

---

## 🚀 Getting Started

### Prerequisites

- Compatible JDK with Java 21 compilation support.
- PostgreSQL.
- Node.js compatible with the frontend dependencies.
- npm.
- Google Gemini API key.
- Git.

The application has been locally tested using Java 26.0.2
with a Java 21 compilation target.

Maven Wrapper is included in the repository.

### 1. Clone the Repository

Clone this repository using the URL provided by GitHub's
Code menu and open the repository root in your terminal.

### 2. Create the PostgreSQL Database

```sql
CREATE DATABASE documind_db;
```

### 3. Configure Environment Variables

The backend reads sensitive configuration from environment
variables.

| Variable | Description |
|---|---|
| DB_URL | PostgreSQL JDBC connection URL |
| DB_USERNAME | PostgreSQL username |
| DB_PASSWORD | PostgreSQL password |
| JWT_SECRET | Secure Base64-encoded JWT signing secret |
| GEMINI_API_KEY | Google Gemini API key |
| SERVER_PORT | Optional backend port |
| GEMINI_PRIMARY_MODEL | Optional primary model override |
| GEMINI_FALLBACK_MODEL | Optional fallback model override |

Example PowerShell configuration:

```powershell
$env:DB_URL = "jdbc:postgresql://localhost:5432/documind_db"
$env:DB_USERNAME = "postgres"

$env:DB_PASSWORD = [System.Net.NetworkCredential]::new(
    "",
    (Read-Host "PostgreSQL password" -AsSecureString)
).Password

$env:GEMINI_API_KEY = [System.Net.NetworkCredential]::new(
    "",
    (Read-Host "Gemini API key" -AsSecureString)
).Password

$bytes = New-Object byte[] 64
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
$env:JWT_SECRET = [Convert]::ToBase64String($bytes)
$rng.Dispose()
```

Keep the signing secret stable across application restarts when
existing JWT sessions must remain valid.

Never commit actual passwords, signing secrets, or API keys.

### 4. Start the Backend

Windows:

```powershell
./mvnw.cmd spring-boot:run
```

Linux/macOS:

```bash
./mvnw spring-boot:run
```

Default backend URL:

    http://localhost:8080

### 5. Start the Frontend

Open a separate terminal:

```bash
cd documind-frontend
npm ci
npm run dev
```

Default frontend URL:

    http://localhost:5173

### 6. Build the Frontend

```bash
npm run build
```

---

## 🔌 Selected REST API Endpoints

| Method | Endpoint | Description |
|---|---|---|
| POST | `/api/auth/register` | Register a user |
| POST | `/api/auth/login` | Authenticate a user |
| GET | `/api/auth/me` | Verify authenticated identity |
| GET | `/api/pdf/documents/{documentId}/status` | Retrieve preparation status |
| POST | `/api/pdf/documents/{documentId}/prepare` | Prepare or reuse document index |

Protected endpoints require a valid JWT:

```http
Authorization: Bearer YOUR_ACCESS_TOKEN
```

---

## 🧪 Automated Testing

Latest local Maven test result:

```text
Tests run: 110
Failures: 0
Errors: 0
Skipped: 0

BUILD SUCCESS
```

### Test Summary

| Metric | Result |
|---|---:|
| Total automated Java tests | 110 |
| Passed | 110 |
| Failed | 0 |
| Errors | 0 |
| Skipped | 0 |
| Test pass rate | 100% |

The test pass rate does not represent code coverage.

### Tested Components

- Application context initialization.
- Chunked upload service.
- Document retrieval service.
- Document storage service.
- File validation service.
- Image-to-PDF conversion.
- Large PDF text extraction.
- Quality-aware PDF text extraction.
- Cache isolation and invalidation.

### Run Java Tests

Windows:

```powershell
./mvnw.cmd test
```

Linux/macOS:

```bash
./mvnw test
```

Database and required environment variables should be
configured before running the application test suite.

### Integration and Performance Testing

Additional Python scripts are available under:

    tests/phase26/

These scripts cover document preparation, database integrity,
cache performance, persistent indexing, streaming, security,
large uploads, and RAG validation.

Install Python dependencies as required:

```bash
python -m pip install requests psycopg2-binary
```

Some integration scripts require previously generated test
metadata, PDF fixtures, database records, or earlier test
reports.

The restart benchmark also contains environment-specific
process IDs that must be updated before execution.

Private PDFs and generated test reports are intentionally
excluded from version control.

---

## 🔐 Security Considerations

- Sensitive credentials are supplied through environment variables.
- Document endpoints require authentication.
- Passwords are hashed using BCrypt.
- Document access is isolated by user.
- CORS is restricted to configured local development origins.
- Uploaded documents are excluded from version control.
- JWT authentication is stateless.

Production deployment should additionally configure HTTPS,
production-specific CORS origins, database migrations,
secret management, monitoring, and frontend XSS protections.

---

## 📈 Future Enhancements

- Distributed caching with Redis.
- Object storage integration.
- Distributed document processing workers.
- Hybrid semantic and full-text retrieval.
- OCR support for scanned documents.
- Containerized deployment.
- CI/CD integration.
- Centralized observability and metrics.
- Automated load and stress testing.
- Production-grade database migrations.

---

## 🎯 Engineering Concepts Demonstrated

- Object-Oriented Programming
- REST API Design
- Concurrent Programming
- Database Indexing
- Transaction Management
- Authentication and Authorization
- Memory Management
- Caching Strategies
- Fault Tolerance
- Resumable File Uploads
- Retrieval-Augmented Generation
- Asynchronous Response Streaming
- Automated Testing
- Full-Stack Application Development

---

## 👨‍💻 Author

Developed as a full-stack software engineering project focused
on scalable document processing, backend architecture,
AI integration, and application reliability.

---

## ⭐ Project Status

Active development.

Core backend and frontend functionality implemented, with
110 automated Java tests passing in the latest local test run.
