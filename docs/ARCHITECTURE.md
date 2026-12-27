<div align="center">

<img width="100%" src="https://capsule-render.vercel.app/api?type=waving&color=0:0F172A,40:2563EB,75:7C3AED,100:06B6D4&height=220&text=System%20Architecture&fontSize=48&fontColor=FFFFFF&animation=fadeIn&fontAlignY=40&desc=DocuMind%20Engineering%20Documentation&descAlignY=65" alt="DocuMind architecture"/>

![Architecture](https://img.shields.io/badge/Architecture-Layered-2563EB?style=for-the-badge)
![AI](https://img.shields.io/badge/AI-RAG_Pipeline-7C3AED?style=for-the-badge)
![Database](https://img.shields.io/badge/Database-PostgreSQL-059669?style=for-the-badge)
![Deployment](https://img.shields.io/badge/Deployment-Docker-0891B2?style=for-the-badge)

**[Back to README](../README.md)**

---

**[System Design](#system-design) · [Upload](#pdf-upload-pipeline) · [AI](#rag-architecture) · [Database](#database-design) · [Security](#security-architecture) · [Deployment](#deployment-architecture)**

</div>

---

## Engineering Overview

DocuMind is a modular, layered full-stack document intelligence application.

The system separates UI rendering, API handling, business logic, authentication, persistence, document processing and external AI generation.

Its architectural priorities are:

- Secure user isolation.
- Controlled memory consumption.
- Persistent document storage.
- Context-aware AI responses.
- Maintainable service boundaries.
- Reproducible container deployment.
- Reliable automated verification.

---

## System Design

```mermaid
flowchart TB

    USER["User / Browser"]:::client
    CADDY["Caddy Reverse Proxy"]:::gateway
    UI["React + Vite"]:::client

    subgraph APPLICATION["Spring Boot Application"]

        SECURITY["Spring Security / JWT"]:::security
        CONTROLLERS["REST API Controllers"]:::backend

        AUTH["Authentication Service"]:::security
        DOCUMENT["Document Services"]:::backend
        UPLOAD["Chunked Upload Service"]:::backend
        CONVERT["Image to PDF Service"]:::backend
        INDEX["Indexing Service"]:::backend
        RETRIEVAL["Document Retrieval Service"]:::ai
        CHAT["AI Support Service"]:::ai
        RELIABILITY["AI Reliability Service"]:::ai

    end

    DB[("PostgreSQL")]:::database
    STORAGE[("Persistent PDF Volume")]:::storage
    GEMINI["Google Gemini API"]:::ai

    USER --> CADDY
    CADDY --> UI
    CADDY --> SECURITY
    SECURITY --> CONTROLLERS

    CONTROLLERS --> AUTH
    CONTROLLERS --> DOCUMENT
    CONTROLLERS --> UPLOAD
    CONTROLLERS --> CONVERT
    CONTROLLERS --> CHAT

    AUTH --> DB
    DOCUMENT --> DB
    DOCUMENT --> STORAGE

    UPLOAD --> STORAGE
    STORAGE --> INDEX
    INDEX --> DB

    CHAT --> RETRIEVAL
    RETRIEVAL --> DB
    CHAT --> DB
    CHAT --> RELIABILITY
    RELIABILITY --> GEMINI

    classDef client fill:#1D4ED8,color:#fff,stroke:#60A5FA
    classDef gateway fill:#0E7490,color:#fff,stroke:#22D3EE
    classDef security fill:#BE185D,color:#fff,stroke:#F472B6
    classDef backend fill:#047857,color:#fff,stroke:#34D399
    classDef ai fill:#6D28D9,color:#fff,stroke:#C4B5FD
    classDef database fill:#1E40AF,color:#fff,stroke:#93C5FD
    classDef storage fill:#B45309,color:#fff,stroke:#FBBF24
```

The backend is a modular monolith. The services shown within Spring Boot are application modules, not independent microservices.

---

## Backend Layer Design

```mermaid
flowchart TB

    A["Presentation Layer - React"] --> B["API Layer - Controllers"]
    B --> C["Security and Validation"]
    C --> D["Business Logic - Services"]
    D --> E["Persistence Layer - JPA / JDBC"]
    E --> F[("PostgreSQL")]

    D --> G["Filesystem Storage"]
    D --> H["External Gemini Integration"]

    style A fill:#2563EB,color:#fff
    style B fill:#0891B2,color:#fff
    style C fill:#DB2777,color:#fff
    style D fill:#7C3AED,color:#fff
    style E fill:#059669,color:#fff
    style F fill:#1D4ED8,color:#fff
    style G fill:#D97706,color:#fff
    style H fill:#9333EA,color:#fff
```

### Core backend components

| Component | Responsibility |
|:---|:---|
| AuthService | Registration and authentication |
| JwtService | JWT signing and validation |
| JwtAuthenticationFilter | Authenticate protected requests |
| ChunkedUploadService | Manage resumable upload sessions |
| FileValidationService | Validate uploaded PDF files |
| DocumentStorageService | Persist owner-scoped documents |
| DocumentIndexService | Build and manage document indexes |
| DocumentChunkingService | Create searchable text chunks |
| DocumentRetrievalService | Retrieve relevant document passages |
| AiSupportService | AI conversations and contextual memory |
| AiReliabilityService | Concurrency and provider failure handling |
| SupportDocumentCatalog | Discover user-owned documents |
| ImageToPdfService | Convert images into PDF files |

---

## PDF Upload Pipeline

DocuMind supports PDF uploads up to 50 MiB using resumable chunk-based transmission.

```mermaid
sequenceDiagram
    autonumber

    actor User
    participant UI as React Frontend
    participant API as Upload API
    participant Storage as File Storage
    participant Index as PDF Indexing
    participant DB as PostgreSQL

    User->>UI: Select PDF document
    UI->>API: Initialize upload session
    API-->>UI: Upload session identifier

    loop Chunks of up to 8 MiB
        UI->>API: Upload document chunk
        API->>Storage: Persist chunk
        API-->>UI: Acknowledge chunk
    end

    UI->>API: Complete upload
    API->>Storage: Assemble and verify SHA-256

    alt Integrity verification passes
        Storage-->>API: Stored document identifier
        API-->>UI: Upload successful
        UI->>Index: Request document preparation
        Index->>Storage: Read owned PDF
        Index->>Index: Extract and chunk searchable text
        Index->>DB: Persist index and chunks
        Index-->>UI: Index status
    else Invalid file or integrity failure
        API-->>UI: Upload rejected
    end
```

### Upload configuration

| Configuration | Value |
|:---|---:|
| Maximum file size | 50 MiB |
| Maximum file bytes | 52,428,800 |
| Chunk size | 8 MiB |
| Maximum chunks | 7 |
| Integrity algorithm | SHA-256 |
| Persistent storage | Filesystem volume |

PDF processing relies on extractable text. Scanned or image-only PDFs may require OCR before text-based retrieval can work effectively.

---

## RAG Architecture

RAG stands for Retrieval-Augmented Generation.

Instead of sending every page of every document to the AI model for every question, DocuMind retrieves relevant indexed passages and incorporates them into the generation context.

```mermaid
flowchart TD

    Q["User Question"]:::client
    AUTH["Validate User Identity"]:::security
    SCOPE["Select Owned Document Context"]:::security
    PLAN["Query and Retrieval Planning"]:::ai
    SEARCH["PostgreSQL Full-Text Search"]:::database
    RANK["Select Relevant Text Chunks"]:::ai
    CONTEXT["Build Bounded AI Context"]:::ai
    HISTORY["Recent Conversation Context"]:::database
    MODEL["Google Gemini"]:::ai
    ANSWER["Generated Answer + Source References"]:::client

    Q --> AUTH
    AUTH --> SCOPE
    SCOPE --> PLAN
    PLAN --> SEARCH
    SEARCH --> RANK
    RANK --> CONTEXT
    HISTORY --> CONTEXT
    CONTEXT --> MODEL
    MODEL --> ANSWER

    classDef client fill:#2563EB,color:#fff
    classDef security fill:#BE185D,color:#fff
    classDef ai fill:#7C3AED,color:#fff
    classDef database fill:#059669,color:#fff
```

### Retrieval strategy

1. Authenticate the requesting user.
2. Resolve accessible document context.
3. Identify relevant indexed text.
4. Rank and select useful passages.
5. Construct a bounded prompt.
6. Include relevant recent conversation context.
7. Generate a response using Gemini.
8. Return the answer with available source-page references.

### Why PostgreSQL full-text search?

PostgreSQL allows DocuMind to combine persistent application data and searchable PDF text in a single database.

GIN indexes support text retrieval without requiring an additional vector database service.

The implemented retrieval approach is lexical full-text search, not embedding-based semantic vector search.

---

## Persistent AI Conversations

The assistant remembers previous exchanges within a saved conversation and can retrieve relevant PDF content from the user's document memory.

```mermaid
sequenceDiagram
    autonumber

    actor User
    participant UI as AI Chat Workspace
    participant API as AI Support Service
    participant DB as PostgreSQL
    participant RAG as Document Retrieval
    participant AI as Gemini API

    User->>UI: Open or start conversation
    UI->>API: Load conversation
    API->>DB: Retrieve owner-scoped history
    DB-->>API: Saved messages
    API-->>UI: Conversation state

    User->>UI: Send message
    UI->>API: Question and conversation context
    API->>DB: Retrieve recent conversation turns
    API->>RAG: Retrieve relevant owned PDF excerpts
    RAG-->>API: Retrieved context and sources
    API->>AI: Question and bounded context

    alt Successful generation
        AI-->>API: Generated response
        API->>DB: Persist conversation turn
        API-->>UI: Answer and source references
        UI-->>User: Display saved response
    else Provider failure
        AI-->>API: Error or rate limit
        API-->>UI: Error response
    end
```

### Memory model

| Memory type | Implementation |
|:---|:---|
| Document memory | Owned PDFs and indexed passages |
| Conversation memory | Persistent PostgreSQL chat history |
| Active AI context | Recent conversation turns |
| Earlier messages | Paginated conversation history |
| New chat drafts | Hidden from history until a completed turn |
| Conversation deletion | Explicit user-controlled deletion |

A saved conversation is not automatically included in its entirety in every AI request.

Persistent application memory and contextual adaptation do not imply model fine-tuning or permanent changes to Gemini's model weights.

---

## Database Design

PostgreSQL stores authentication data, document records, indexed text and persistent conversations.

The following diagram is a simplified logical data model. Ownership joins represent application-level relationships where an explicit foreign key is not used.

```mermaid
erDiagram

    APP_USERS ||--o{ DOCUMENT_RECORDS : owns
    APP_USERS ||--o{ DOCUMENT_INDEXES : scopes
    APP_USERS ||--o{ SUPPORT_CONVERSATIONS : scopes
    APP_USERS ||--o{ SUPPORT_DOCUMENT_NAMES : scopes

    DOCUMENT_INDEXES ||--o{ DOCUMENT_CHUNKS : contains

    SUPPORT_CONVERSATIONS ||--o{ SUPPORT_CHAT_TURNS : contains

    APP_USERS {
        bigint id PK
        string email
        string full_name
        string password_hash
        string role
    }

    DOCUMENT_RECORDS {
        bigint id PK
        string operation_type
        string source_name
        int page_count
        bigint pdf_size_bytes
    }

    DOCUMENT_INDEXES {
        bigint id PK
        string owner_key
        string document_id
        int schema_version
        string status
        bigint total_chunks
    }

    DOCUMENT_CHUNKS {
        bigint id PK
        bigint index_id FK
        string chunk_id
        int page_number
        text content
        tsvector search_vector
    }

    SUPPORT_DOCUMENT_NAMES {
        string owner_key
        string document_id
        string file_name
    }

    SUPPORT_CONVERSATIONS {
        uuid id PK
        string owner_key
        string title
        timestamp created_at
        timestamp updated_at
    }

    SUPPORT_CHAT_TURNS {
        bigint id PK
        uuid conversation_id
        string owner_key
        string document_id
        text question
        text answer
        text sources_json
    }
```

### Data storage responsibilities

| Data | Storage |
|:---|:---|
| User account information | PostgreSQL |
| Password hashes | PostgreSQL |
| Document operation history | PostgreSQL |
| PDF binary files | Persistent filesystem |
| Searchable PDF text | PostgreSQL |
| Conversation metadata | PostgreSQL |
| Conversation messages | PostgreSQL |
| Temporary upload chunks | Upload storage directory |

The database also retains legacy learning quiz and topic progress tables for backward-compatible backend features.

---

## Security Architecture

```mermaid
flowchart TD

    A["Incoming API Request"] --> B{"Authentication Required?"}

    B -->|No| C["Public Endpoint"]
    B -->|Yes| D{"Valid JWT?"}

    D -->|No| E["401 Unauthorized"]
    D -->|Yes| F["Authenticated Identity"]

    F --> G{"Resource Access Required?"}

    G -->|No| H["Execute Operation"]
    G -->|Yes| I{"Resource Owned by User?"}

    I -->|No| J["Reject Resource Access"]
    I -->|Yes| H

    H --> K["Authorized Response"]

    style A fill:#2563EB,color:#fff
    style D fill:#7C3AED,color:#fff
    style E fill:#DC2626,color:#fff
    style J fill:#DC2626,color:#fff
    style H fill:#059669,color:#fff
    style K fill:#059669,color:#fff
```

### Security controls

| Control | Purpose |
|:---|:---|
| Spring Security | Protect authenticated API routes |
| Nimbus JOSE + JWT | Sign and validate authentication tokens |
| JWT expiration validation | Reject expired credentials |
| Algorithm validation | Reject unexpected token algorithms |
| Signature verification | Reject modified tokens |
| Owner-scoped retrieval | Prevent access to another user's documents |
| Owner-scoped conversations | Protect private conversations |
| PDF validation | Enforce file constraints |
| SHA-256 verification | Detect upload corruption |
| Environment variables | Keep deployment credentials outside source control |
| Dependency auditing | Identify known dependency vulnerabilities |

Public deployment must use HTTPS and securely managed environment variables.

Document snippets supplied to Gemini are processed by an external AI provider.

---

## Document Deletion Flow

```mermaid
flowchart TD

    A["User Selects Delete PDF"] --> B["Confirmation Dialog"]
    B --> C{"Confirmed?"}

    C -->|No| D["Keep Document"]
    C -->|Yes| E["Authenticated Delete Request"]

    E --> F{"Owner Access Valid?"}
    F -->|No| G["Reject Access"]
    F -->|Yes| H["Document Deletion Service"]

    H --> I["Clean Stored PDF"]
    H --> J["Clean Document Index and Metadata"]

    I --> K["Refresh Document Memory"]
    J --> K

    K --> L["Preserve Existing Chat History"]

    style D fill:#059669,color:#fff
    style G fill:#DC2626,color:#fff
    style H fill:#7C3AED,color:#fff
    style K fill:#2563EB,color:#fff
```

Deleting a PDF removes it from future document retrieval.

Existing conversations can still contain historical answers and source references associated with that PDF.

---

## AI Reliability

External AI providers can return timeouts, rate limits or service errors.

DocuMind uses a reliability layer to help control the number of concurrent AI requests and manage provider failures.

```mermaid
flowchart TD

    A["AI Request"] --> B["Concurrency Guard"]
    B --> C{"Request Allowed?"}

    C -->|No| D["Busy / Retry Response"]
    C -->|Yes| E["Primary Gemini Model"]

    E --> F{"Generation Successful?"}

    F -->|Yes| G["Return Answer"]
    F -->|No| H{"Fallback Applicable?"}

    H -->|Yes| I["Fallback Gemini Model"]
    H -->|No| J["Return Controlled Error"]

    I --> K{"Fallback Successful?"}
    K -->|Yes| G
    K -->|No| J

    style E fill:#7C3AED,color:#fff
    style I fill:#2563EB,color:#fff
    style G fill:#059669,color:#fff
    style J fill:#DC2626,color:#fff
```

Fallback behavior depends on the failure type and configured model availability.

### Docker resource configuration

| Setting | Configured value |
|:---|---:|
| Global concurrent AI requests | 2 |
| Concurrent AI requests per user | 1 |
| Database connection pool size | 5 |
| JVM minimum heap | 64 MiB |
| JVM maximum heap | 384 MiB |
| Backend container limit | 768 MiB |

---

## Deployment Architecture

```mermaid
flowchart TB

    USER["Browser"]:::client

    subgraph HOST["Docker Host"]

        subgraph NETWORK["DocuMind Private Network"]

            WEB["Caddy Container"]:::gateway
            BACKEND["Spring Boot Container - 8080"]:::backend
            POSTGRES["PostgreSQL Container - 5432"]:::database

            WEB -->|API Reverse Proxy| BACKEND
            BACKEND -->|JDBC| POSTGRES

        end

        DBVOL[("postgres-data")]:::storage
        DOCVOL[("document-data")]:::storage
        CADDYVOL[("Caddy data and config")]:::storage

        POSTGRES --> DBVOL
        BACKEND --> DOCVOL
        WEB --> CADDYVOL

    end

    GEMINI["Google Gemini API"]:::ai

    USER --> WEB
    BACKEND -->|HTTPS| GEMINI

    classDef client fill:#2563EB,color:#fff
    classDef gateway fill:#0891B2,color:#fff
    classDef backend fill:#059669,color:#fff
    classDef database fill:#1D4ED8,color:#fff
    classDef storage fill:#D97706,color:#fff
    classDef ai fill:#7C3AED,color:#fff
```

### Container responsibilities

| Container | Responsibility |
|:---|:---|
| documind-web | Serve frontend and proxy API traffic |
| documind-backend | Execute Java application services |
| documind-postgres | Persistent database |

For local Docker Compose, the web server is bound to localhost on host ports 8081 and 8443.

Backend and PostgreSQL ports remain inside the Compose network.

Public deployment requires an appropriate hostname, network configuration, HTTPS and persistent storage.

---

## Build and Verification Pipeline

```mermaid
flowchart LR

    A["Source Code"] --> B["GitHub Actions"]

    B --> C["Java 21 / Maven Verify"]
    B --> D["Node 24 / npm Build"]

    C --> E["JUnit Test Reports"]
    C --> F["Backend JAR Size Check"]

    D --> G["Frontend Bundle Size Check"]

    F --> H["Verified Application Artifacts"]
    G --> H

    style A fill:#2563EB,color:#fff
    style B fill:#7C3AED,color:#fff
    style C fill:#059669,color:#fff
    style D fill:#0891B2,color:#fff
    style H fill:#16A34A,color:#fff
```

The repository's CI workflow validates the backend and frontend builds.

Docker deployment and live-provider smoke testing are separately verified.

---

## Engineering Validation

| Metric | Local verification result |
|:---|---:|
| Automated Java tests | 129 passed |
| Docker smoke tests | 25 / 25 |
| Concurrent benchmark | 50 / 50 successful |
| Known backend vulnerability matches | 0 reported |
| Frontend audit vulnerabilities | 0 reported |
| Combined application artifact size | 64.59 MiB |
| Docker memory snapshot | 326.60 MiB |

These observations were measured locally on December 27, 2026. They are not production service-level guarantees.

---

## Architecture Decisions and Trade-offs

<details open>
<summary><b>Modular monolith instead of microservices</b></summary>

A single backend application reduces operational complexity, resource overhead and distributed-system coordination requirements.

Individual modules have separate responsibilities, while sharing the same application runtime.

</details>

<details>
<summary><b>PostgreSQL instead of a separate vector database</b></summary>

PostgreSQL full-text search provides a lightweight retrieval solution.

It reduces infrastructure requirements but may have limitations when a question uses different vocabulary from the source material.

</details>

<details>
<summary><b>Persistent filesystem instead of object storage</b></summary>

Persistent local volumes simplify Docker deployment.

For horizontally scaled production environments, shared object storage and coordinated upload sessions would need additional architectural work.

</details>

<details>
<summary><b>Bounded context instead of sending complete conversation history</b></summary>

Bounded prompts reduce unnecessary AI context usage.

Older conversation messages remain stored and accessible to the user, but are not automatically all sent with each new question.

</details>

---

## Future Scaling Opportunities

The current architecture targets a resource-conscious single-host deployment.

Potential future improvements include:

- Object storage for distributed document persistence.
- Background queues for expensive document processing.
- Redis for shared coordination and caching.
- Distributed rate limiting across backend instances.
- Automated database backups.
- OpenTelemetry-based observability.
- OCR for scanned PDF documents.
- Additional retrieval and AI answer quality evaluation.
- Reproducible production load testing.

These are future improvements, not claims about currently implemented functionality.

---

<div align="center">

### DocuMind

**Designed and developed by Nishu Gupta**

[Return to Project README](../README.md)

<img width="100%" src="https://capsule-render.vercel.app/api?type=waving&color=0:0F172A,40:2563EB,75:7C3AED,100:06B6D4&height=120&section=footer" alt="Architecture footer"/>

</div>
