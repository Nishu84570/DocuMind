<div align="center">

<img width="100%" src="https://capsule-render.vercel.app/api?type=waving&color=0:0F172A,35:2563EB,70:7C3AED,100:06B6D4&height=260&section=header&text=DocuMind&fontSize=75&fontColor=FFFFFF&animation=fadeIn&fontAlignY=35&desc=AI-Powered%20PDF%20Assistant&descSize=20&descAlignY=60" />

# 🧠 DocuMind

### Your Documents. Powered by AI.

<img src="https://readme-typing-svg.demolab.com?font=Fira+Code&weight=600&size=22&pause=1000&color=38BDF8&center=true&vCenter=true&width=850&lines=Welcome+to+DocuMind!;Upload+PDF+Documents;Ask+Questions+and+Get+AI+Responses;Built+with+Java+Spring+Boot+and+React" alt="Typing animation" />

<br/>

![Java](https://img.shields.io/badge/Java-21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![React](https://img.shields.io/badge/React-20232A?style=for-the-badge&logo=react&logoColor=61DAFB)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-4169E1?style=for-the-badge&logo=postgresql&logoColor=white)

![Gemini](https://img.shields.io/badge/Google_Gemini-8B5CF6?style=for-the-badge&logo=googlegemini&logoColor=white)
![Spring Security](https://img.shields.io/badge/Spring_Security-6DB33F?style=for-the-badge&logo=springsecurity&logoColor=white)
![JWT](https://img.shields.io/badge/JWT-Authentication-EC4899?style=for-the-badge&logo=jsonwebtokens&logoColor=white)

<br/>

[![GitHub Stars](https://img.shields.io/github/stars/Nishu84570/DocuMind?style=flat-square&color=F59E0B)](https://github.com/Nishu84570/DocuMind/stargazers)
![Last Commit](https://img.shields.io/github/last-commit/Nishu84570/DocuMind?style=flat-square&color=8B5CF6)

---

**[Overview](#overview) • [Features](#features) • [Screenshots](#screenshots) • [Architecture](#architecture) • [Tech Stack](#tech-stack) • [Setup](#getting-started)**

</div>

---

<a id="overview"></a>

## 📌 Overview

<img align="right" width="200" src="https://media.giphy.com/media/qgQUggAC3Pfv687qPC/giphy.gif" alt="Development animation" />

**DocuMind** is an AI-powered PDF assistant that allows users to upload PDF documents and ask questions about their content.

The application processes uploaded documents and uses Google Gemini to generate answers based on relevant document content.

Users can manage their documents, preview PDFs, convert images into PDFs, and interact with an AI-powered chat interface.

DocuMind is built using Java, Spring Boot, React, and PostgreSQL.

<br clear="both"/>

---

<a id="features"></a>

## 🌟 Key Features

| Feature | Description |
|:---|:---|
| 📄 PDF Upload | Upload and preview PDF documents |
| 💬 AI Chat | Ask questions about uploaded documents |
| 🤖 Gemini Integration | Generate document-based AI responses |
| 🔎 Document Retrieval | Retrieve relevant document content |
| 📁 Document Management | Manage uploaded documents and view history |
| 🖼️ Image to PDF | Convert images into PDF documents |
| 🔐 Authentication | Register and log in using JWT authentication |
| 🌊 Response Streaming | Display AI responses as they are generated |

---

<a id="screenshots"></a>

## 📸 Application Showcase

<div align="center">

### 🖥️ Application Overview

![Overview](https://img.shields.io/badge/DocuMind-Application_Overview-2563EB?style=for-the-badge)

<img src="docs/screenshots/documind-overview.png" width="100%" alt="DocuMind application overview" />

**Explore DocuMind's document management and AI assistant interface.**

</div>

---

<div align="center">

### 💬 AI Document Chat

![AI Chat](https://img.shields.io/badge/DocuMind-AI_Document_Chat-7C3AED?style=for-the-badge)

<img src="docs/screenshots/ai-chat-overview.png" width="100%" alt="AI document chat workspace" />

**Upload PDF documents and ask questions using natural language.**

</div>

---

<div align="center">

### 🤖 AI-Generated Responses

![Gemini](https://img.shields.io/badge/Powered_By-Google_Gemini-0891B2?style=for-the-badge)

<img src="docs/screenshots/ai-response.png" width="100%" alt="AI generated response" />

**Receive answers based on relevant document content.**

</div>

---

<div align="center">

### 🖼️ Image-to-PDF Converter

![Converter](https://img.shields.io/badge/DocuMind-PDF_Converter-EA580C?style=for-the-badge)

<img src="docs/screenshots/image-converter.png" width="100%" alt="Image to PDF converter" />

**Convert image files into PDF documents.**

</div>

---

<div align="center">

### 📊 Application Statistics

<img src="docs/screenshots/stats.png" width="100%" alt="Application statistics" />

**A view of the application statistics interface.**

</div>

---

<a id="architecture"></a>

## 🏗️ System Architecture

DocuMind follows a layered architecture that separates request handling, business logic, database operations, and security.

```mermaid
flowchart TD

    U["User"]
    F["React Frontend"]
    S["Spring Security"]
    C["REST Controller"]
    B["Service Layer"]
    R["Repository Layer"]
    D[("PostgreSQL")]
    P["Apache PDFBox"]
    G["Google Gemini API"]

    U --> F --> S --> C --> B

    B --> R --> D
    B --> P
    B --> G

    classDef user fill:#1D4ED8,stroke:#60A5FA,color:#FFFFFF
    classDef frontend fill:#0E7490,stroke:#22D3EE,color:#FFFFFF
    classDef security fill:#B91C1C,stroke:#F87171,color:#FFFFFF
    classDef backend fill:#6D28D9,stroke:#C4B5FD,color:#FFFFFF
    classDef database fill:#0F766E,stroke:#5EEAD4,color:#FFFFFF

    class U user
    class F frontend
    class S security
    class C,B,R,P,G backend
    class D database
```

| Layer | Responsibility |
|:---|:---|
| Controller | Handles HTTP requests and responses |
| Service | Contains application business logic |
| Repository | Handles database operations |
| Security | Manages authentication and authorization |

---

## 🔄 How DocuMind Works

```mermaid
flowchart TD

    A["Upload PDF"]
    B["Extract Document Text"]
    C["Store Searchable Content"]
    D["Ask a Question"]
    E["Retrieve Relevant Content"]
    F["Google Gemini API"]
    G["Display AI Response"]

    A --> B --> C --> D --> E --> F --> G

    classDef input fill:#1D4ED8,stroke:#60A5FA,color:#FFFFFF
    classDef process fill:#6D28D9,stroke:#C4B5FD,color:#FFFFFF
    classDef output fill:#15803D,stroke:#4ADE80,color:#FFFFFF

    class A,D input
    class B,C,E,F process
    class G output
```

1. The user uploads a PDF document.
2. Apache PDFBox extracts text from the document.
3. Document content is divided into smaller chunks and stored.
4. The user asks a question.
5. The backend retrieves relevant document content using PostgreSQL full-text search.
6. Google Gemini generates an answer using the question and retrieved content.
7. The frontend displays the generated response.

---

<a id="tech-stack"></a>

## 🛠️ Technology Stack

<div align="center">

### ☕ Backend

<img src="https://skillicons.dev/icons?i=java,spring,postgres,hibernate,maven&theme=dark" />

### ⚛️ Frontend

<img src="https://skillicons.dev/icons?i=react,js,html,css,vite&theme=dark" />

### 🔧 Development Tools

<img src="https://skillicons.dev/icons?i=git,github,idea,vscode&theme=dark" />

</div>

<br/>

| Technology | Purpose |
|:---|:---|
| Java | Backend development |
| Spring Boot | Application development |
| Spring MVC | REST API development |
| Spring Security | Authentication and authorization |
| Spring Data JPA | Database operations |
| Hibernate | Object-relational mapping |
| PostgreSQL | Database management |
| JWT | Token-based authentication |
| BCrypt | Password hashing |
| Apache PDFBox | PDF processing |
| Google Gemini API | AI response generation |
| React | Frontend development |
| Axios | API communication |
| Maven | Dependency management |

---

## 📁 Project Structure

```text
DocuMind/
│
├── src/
│   └── main/
│       ├── java/documind/
│       │   ├── config/
│       │   ├── controller/
│       │   ├── dto/
│       │   ├── entity/
│       │   ├── repository/
│       │   ├── security/
│       │   └── service/
│       │
│       └── resources/
│
├── documind-frontend/
│   ├── src/
│   ├── package.json
│   └── vite.config.js
│
├── docs/
│   └── screenshots/
│
├── pom.xml
├── mvnw
├── mvnw.cmd
└── README.md
```

---

## 🔌 REST API Endpoints

### Authentication APIs

| Method | Endpoint | Description |
|:---:|:---|:---|
| POST | `/api/auth/register` | Register a user |
| POST | `/api/auth/login` | Authenticate a user |
| GET | `/api/auth/me` | Get authenticated user information |

### Document APIs

| Method | Endpoint | Description |
|:---:|:---|:---|
| GET | `/api/pdf/documents/{documentId}/status` | Get document status |
| POST | `/api/pdf/documents/{documentId}/prepare` | Prepare document content |

Protected endpoints require a valid JWT.

```http
Authorization: Bearer YOUR_ACCESS_TOKEN
```

---

<a id="getting-started"></a>

## 🚀 Getting Started

### 📋 Prerequisites

- Java 21 compatible JDK
- PostgreSQL
- Node.js and npm
- Google Gemini API key
- Git

### 📥 Step 1: Clone the Repository

```bash
git clone https://github.com/Nishu84570/DocuMind.git
cd DocuMind
```

### 🗄️ Step 2: Create Database

```sql
CREATE DATABASE documind_db;
```

### 🔐 Step 3: Configure Environment Variables

| Variable | Description |
|:---|:---|
| `DB_URL` | PostgreSQL JDBC URL |
| `DB_USERNAME` | Database username |
| `DB_PASSWORD` | Database password |
| `JWT_SECRET` | Base64-encoded JWT signing secret |
| `GEMINI_API_KEY` | Google Gemini API key |

> [!NOTE]
> Configure the required environment variables and local `application.properties` before starting the backend.

> [!CAUTION]
> Never commit database credentials, JWT secrets, or API keys to GitHub.

### ☕ Step 4: Start Backend

Windows:

```powershell
./mvnw.cmd spring-boot:run
```

Linux or macOS:

```bash
./mvnw spring-boot:run
```

Backend: `http://localhost:8080`

### ⚛️ Step 5: Start Frontend

Open a separate terminal:

```bash
cd documind-frontend
npm ci
npm run dev
```

Frontend: `http://localhost:5173`

---

## 👨‍💻 Author

<div align="center">

<img src="https://github.com/Nishu84570.png" width="130" alt="Nishu Gupta" />

### Nishu Gupta

**Computational Mathematics and Data Science**

**National Institute of Technology, Rourkela**

<img src="https://readme-typing-svg.demolab.com?font=Fira+Code&weight=500&size=18&pause=1000&color=38BDF8&center=true&vCenter=true&width=750&lines=Aspiring+Software+Development+Engineer;Java+Backend+Developer;Always+Learning+and+Building" alt="Developer animation" />

[![GitHub](https://img.shields.io/badge/GitHub-Nishu84570-181717?style=for-the-badge&logo=github&logoColor=white)](https://github.com/Nishu84570)

---

### ⭐ If you like this project, consider starring the repository!

<img width="100%" src="https://capsule-render.vercel.app/api?type=waving&color=0:06B6D4,35:7C3AED,70:2563EB,100:0F172A&height=150&section=footer&animation=fadeIn" />

</div>