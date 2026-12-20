<div align="center">

<img width="100%" src="https://capsule-render.vercel.app/api?type=waving&color=0:0F172A,35:2563EB,70:7C3AED,100:06B6D4&height=260&section=header&text=DocuMind&fontSize=75&fontColor=FFFFFF&animation=fadeIn&fontAlignY=35&desc=AI-Powered%20PDF%20Assistant&descSize=20&descAlignY=60" />

# 🧠 DocuMind

### 🚀 Transforming Documents into Intelligent Conversations

<img src="https://readme-typing-svg.demolab.com?font=Fira+Code&weight=600&size=22&pause=1000&color=38BDF8&center=true&vCenter=true&width=850&lines=Welcome+to+DocuMind!;Upload+PDFs+and+Ask+Questions;AI-Powered+Document+Assistant;Built+with+Java+Spring+Boot+and+React" alt="Animated introduction" />

<br/>

![Java](https://img.shields.io/badge/Java-21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![React](https://img.shields.io/badge/React-20232A?style=for-the-badge&logo=react&logoColor=61DAFB)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-4169E1?style=for-the-badge&logo=postgresql&logoColor=white)

![Gemini](https://img.shields.io/badge/Google_Gemini-AI-8B5CF6?style=for-the-badge&logo=googlegemini&logoColor=white)
![PDFBox](https://img.shields.io/badge/Apache_PDFBox-E53935?style=for-the-badge&logo=apache&logoColor=white)
![JWT](https://img.shields.io/badge/JWT-Authentication-EC4899?style=for-the-badge&logo=jsonwebtokens&logoColor=white)

<br/>

![Status](https://img.shields.io/badge/Status-Active_Development-0EA5E9?style=flat-square)
![Stars](https://img.shields.io/github/stars/Nishu84570/DocuMind?style=flat-square&color=F59E0B)
![Last Commit](https://img.shields.io/github/last-commit/Nishu84570/DocuMind?style=flat-square&color=8B5CF6)

---

**[📌 Overview](#-overview) • [📸 Screenshots](#-application-showcase) • [🌟 Features](#-key-features) • [🏗️ Architecture](#-system-architecture) • [🛠️ Tech Stack](#-technology-stack) • [🚀 Setup](#-getting-started)**

</div>

---

## 📌 Overview

<img align="right" width="210" src="https://media.giphy.com/media/qgQUggAC3Pfv687qPC/giphy.gif" alt="Software development animation" />

**DocuMind** is a full-stack AI-powered PDF assistant that allows users to upload PDF documents, ask questions, and receive responses based on document content.

The application uses Java and Spring Boot for backend development, React for the frontend, PostgreSQL for data storage, and Google Gemini API for AI-powered responses.

The main objective of this project is to combine backend development, document processing, database management, authentication, and artificial intelligence into a single application.

<br clear="both"/>

---

## 🌌 Platform at a Glance

<table>
<tr>
<td align="center" width="25%">
<h1>📤</h1>
<h3>UPLOAD</h3>
Upload PDF documents
</td>

<td align="center" width="25%">
<h1>📄</h1>
<h3>PROCESS</h3>
Extract document content
</td>

<td align="center" width="25%">
<h1>🤖</h1>
<h3>ANALYZE</h3>
AI-powered responses
</td>

<td align="center" width="25%">
<h1>💬</h1>
<h3>CHAT</h3>
Ask document questions
</td>
</tr>

<tr>
<td align="center">
<h1>🗄️</h1>
<h3>STORE</h3>
PostgreSQL database
</td>

<td align="center">
<h1>🔐</h1>
<h3>SECURE</h3>
JWT authentication
</td>

<td align="center">
<h1>🖼️</h1>
<h3>CONVERT</h3>
Image-to-PDF conversion
</td>

<td align="center">
<h1>⚛️</h1>
<h3>INTERACT</h3>
React user interface
</td>
</tr>
</table>

---

## 📸 Application Showcase

<div align="center">

![Showcase](https://img.shields.io/badge/Application-Screenshots-2563EB?style=for-the-badge)
![Frontend](https://img.shields.io/badge/Frontend-React-0891B2?style=for-the-badge&logo=react)

</div>

### 🖥️ Application Overview

<div align="center">

<img src="docs/screenshots/documind-overview.png" width="100%" alt="DocuMind application overview" />

**DocuMind application dashboard and document workspace.**

</div>

---

### 💬 AI Document Chat

<div align="center">

<img src="docs/screenshots/ai-chat-overview.png" width="100%" alt="AI document chat workspace" />

**Upload PDF documents and interact with their content.**

</div>

---

### 🤖 AI-Generated Responses

<div align="center">

<img src="docs/screenshots/ai-response.png" width="100%" alt="AI generated response" />

**Document-based responses generated using Google Gemini.**

</div>

---

### 🖼️ Image-to-PDF Converter

<div align="center">

<img src="docs/screenshots/image-converter.png" width="100%" alt="Image to PDF converter" />

**Convert images into PDF documents through an interactive interface.**

</div>

---

### 📊 Application Statistics

<div align="center">

<img src="docs/screenshots/stats.png" width="100%" alt="Application statistics" />

**Overview of application statistics.**

</div>

---

## 🌟 Key Features

### 📤 1. PDF Upload and Processing

![Module](https://img.shields.io/badge/Module-PDF_Processing-2563EB?style=flat-square)

- Upload PDF documents.
- Validate uploaded files.
- Extract text using Apache PDFBox.
- Resume interrupted document uploads.
- Preview uploaded PDF documents.
- Track document preparation status.

---

### 🤖 2. AI-Powered Document Chat

![Module](https://img.shields.io/badge/Module-AI_Integration-8B5CF6?style=flat-square)
![Gemini](https://img.shields.io/badge/AI-Google_Gemini-4285F4?style=flat-square)

- Ask questions about uploaded PDF documents.
- Generate responses using Google Gemini API.
- Retrieve relevant document content.
- Generate document-based explanations.
- Support natural language conversations.
- Display AI responses incrementally.

---

### 🔎 3. Retrieval-Augmented Generation (RAG)

![Module](https://img.shields.io/badge/Module-RAG-6366F1?style=flat-square)

- Extract text from PDF documents.
- Divide document content into smaller chunks.
- Store searchable document content in PostgreSQL.
- Retrieve relevant content based on user questions.
- Provide retrieved document content to Gemini for response generation.

---

### 📁 4. Document Management

![Module](https://img.shields.io/badge/Module-Document_Management-0EA5E9?style=flat-square)

- Manage uploaded documents.
- View document history.
- Preview PDF files.
- Store document information in PostgreSQL.
- Maintain user-specific document access.

---

### 🔐 5. Authentication and Authorization

![Module](https://img.shields.io/badge/Module-Security-DC2626?style=flat-square)
![Spring Security](https://img.shields.io/badge/Spring_Security-6DB33F?style=flat-square&logo=springsecurity)

- User registration and login.
- JWT-based authentication.
- BCrypt password hashing.
- Spring Security integration.
- Protected REST API endpoints.
- User-specific document access.
- Authentication and authorization error handling.

---

### 🖼️ 6. Image-to-PDF Conversion

![Module](https://img.shields.io/badge/Module-Image_to_PDF-F97316?style=flat-square)

- Upload image files.
- Convert images into PDF documents.
- Validate uploaded images.
- Generate PDF files using Apache PDFBox.

---

### 🌊 7. AI Response Streaming

![Module](https://img.shields.io/badge/Module-Response_Streaming-0891B2?style=flat-square)

- Deliver AI responses using Server-Sent Events (SSE).
- Display generated text incrementally.
- Provide an interactive document chat interface.

---

## 🏗️ System Architecture

DocuMind follows a layered architecture that separates request handling, business logic, database operations, security, and external API integration.

```mermaid
flowchart TD

    U["👤 User"]
    F["⚛️ React Frontend"]
    A["🌐 Spring Boot REST APIs"]
    S["🔐 Spring Security and JWT"]
    C["Controller Layer"]
    B["Service Layer"]
    R["Repository Layer"]
    D[("PostgreSQL Database")]
    P["Apache PDFBox"]
    G["Google Gemini API"]

    U --> F
    F --> A
    A --> S
    S --> C
    C --> B

    B --> R
    R --> D

    B --> P
    B --> G

    classDef user fill:#1E3A8A,stroke:#60A5FA,color:#FFFFFF
    classDef frontend fill:#0E7490,stroke:#22D3EE,color:#FFFFFF
    classDef security fill:#B91C1C,stroke:#F87171,color:#FFFFFF
    classDef backend fill:#6D28D9,stroke:#C4B5FD,color:#FFFFFF
    classDef database fill:#0F766E,stroke:#5EEAD4,color:#FFFFFF
    classDef external fill:#1D4ED8,stroke:#60A5FA,color:#FFFFFF

    class U user
    class F frontend
    class S security
    class A,C,B,R backend
    class D database
    class P,G external
```

### 🧩 Architecture Layers

| Layer | Responsibility |
|:---|:---|
| 🎨 Frontend | User interface and document interactions |
| 🌐 Controller | Handle HTTP requests and responses |
| ⚙️ Service | Implement application business logic |
| 🗄️ Repository | Perform database operations |
| 🔐 Security | Authentication and authorization |
| 📄 PDF Processing | Extract text and generate PDFs |
| 🤖 AI Integration | Communicate with Google Gemini API |

---

## 🔎 How DocuMind Works

The application processes uploaded PDF documents and retrieves relevant document content before generating AI responses.

```mermaid
flowchart TD

    A["Upload PDF"]
    B["Extract Text using PDFBox"]
    C["Divide Text into Chunks"]
    D[("Store Document Content")]
    E["User Asks a Question"]
    F["Retrieve Relevant Content"]
    G["Send Question and Context to Gemini"]
    H["Generate AI Response"]
    I["Display Response"]

    A --> B --> C --> D

    E --> F
    D --> F

    F --> G --> H --> I

    classDef input fill:#1D4ED8,stroke:#60A5FA,color:#FFFFFF
    classDef processing fill:#6D28D9,stroke:#C4B5FD,color:#FFFFFF
    classDef storage fill:#0F766E,stroke:#5EEAD4,color:#FFFFFF
    classDef result fill:#15803D,stroke:#4ADE80,color:#FFFFFF

    class A,E input
    class B,C,F,G,H processing
    class D storage
    class I result
```

### 📋 Document Processing Workflow

| Step | Operation |
|:---:|:---|
| 1 | User uploads a PDF document |
| 2 | Backend validates the uploaded file |
| 3 | Apache PDFBox extracts document text |
| 4 | Document content is divided into chunks |
| 5 | Searchable content is stored in PostgreSQL |
| 6 | User submits a question |
| 7 | Backend retrieves relevant document content |
| 8 | Gemini generates a response using the question and retrieved context |
| 9 | Frontend displays the generated response |

The current retrieval implementation uses PostgreSQL full-text search rather than vector-based retrieval.

---

## 🔐 Authentication Workflow

```mermaid
flowchart TD

    A["User Registration"]
    B["Hash Password using BCrypt"]
    C[("Store User in PostgreSQL")]
    D["User Login"]
    E["Validate Credentials"]
    F{"Valid Credentials?"}
    G["Generate JWT"]
    H["Return Authentication Error"]
    I["Access Protected APIs"]

    A --> B --> C

    D --> E --> F

    F -->|Yes| G --> I
    F -->|No| H

    classDef user fill:#1D4ED8,stroke:#60A5FA,color:#FFFFFF
    classDef security fill:#6D28D9,stroke:#C4B5FD,color:#FFFFFF
    classDef database fill:#0F766E,stroke:#5EEAD4,color:#FFFFFF
    classDef success fill:#15803D,stroke:#4ADE80,color:#FFFFFF
    classDef error fill:#B91C1C,stroke:#F87171,color:#FFFFFF

    class A,D user
    class B,E,F,G security
    class C database
    class I success
    class H error
```

Users authenticate using their credentials and receive a JWT after successful login.

The token is included in subsequent requests to access protected endpoints.

---

## 🛠️ Technology Stack

<div align="center">

### ☕ Backend Technologies

<img src="https://skillicons.dev/icons?i=java,spring,postgres,maven,hibernate&theme=dark" />

### ⚛️ Frontend Technologies

<img src="https://skillicons.dev/icons?i=react,js,html,css,vite&theme=dark" />

### 🔧 Development Tools

<img src="https://skillicons.dev/icons?i=git,github,vscode,idea&theme=dark" />

</div>

---

### ☕ Backend

| Technology | Purpose |
|:---|:---|
| Java 21 | Application development |
| Spring Boot | Backend application framework |
| Spring MVC | REST API development |
| Spring Security | Authentication and authorization |
| Spring Data JPA | Database operations |
| Hibernate | Object-relational mapping |
| PostgreSQL | Relational database |
| Apache PDFBox | PDF processing |
| JWT | Token-based authentication |
| BCrypt | Password hashing |
| Jackson | JSON processing |
| Lombok | Reduce boilerplate code |
| Maven | Dependency and build management |

---

### ⚛️ Frontend

| Technology | Purpose |
|:---|:---|
| React | User interface development |
| JavaScript | Frontend application logic |
| Vite | Frontend development and build tool |
| Axios | HTTP API communication |
| React Router | Application navigation |
| React Markdown | Render AI-generated Markdown |
| Lucide React | User interface icons |
| React Hot Toast | User notifications |
| PDF.js | PDF rendering |

---

### 🤖 AI and Document Processing

| Technology | Purpose |
|:---|:---|
| Google Gemini API | AI response generation |
| Apache PDFBox | PDF extraction and generation |
| RAG | Document content retrieval |
| PostgreSQL Full-Text Search | Search relevant document content |
| Server-Sent Events | Incremental response delivery |

---

### 🧪 Testing and Development

![JUnit](https://img.shields.io/badge/JUnit-25A162?style=for-the-badge&logo=junit5&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-C71A36?style=for-the-badge&logo=apachemaven)
![Git](https://img.shields.io/badge/Git-F05032?style=for-the-badge&logo=git&logoColor=white)
![GitHub](https://img.shields.io/badge/GitHub-181717?style=for-the-badge&logo=github&logoColor=white)

- JUnit
- Spring Boot Test
- Maven Wrapper
- Git and GitHub

---

## 📁 Project Structure

```text
DocuMind/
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
│   │   │
│   │   └── resources/
│   │       └── application.properties
│   │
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
│   │
│   ├── package.json
│   └── vite.config.js
│
├── docs/
│   └── screenshots/
│       ├── documind-overview.png
│       ├── ai-chat-overview.png
│       ├── ai-response.png
│       ├── image-converter.png
│       └── stats.png
│
├── tests/
├── .mvn/
├── .gitignore
├── mvnw
├── mvnw.cmd
├── pom.xml
└── README.md
```

### 📂 Backend Package Responsibilities

| Package | Responsibility |
|:---|:---|
| `config` | Application configuration |
| `controller` | REST API endpoints |
| `dto` | Request and response objects |
| `entity` | Database entity classes |
| `repository` | Database access |
| `security` | Authentication and authorization |
| `service` | Application business logic |

---

## 🔌 REST API Endpoints

<div align="center">

![REST](https://img.shields.io/badge/API-REST-009688?style=for-the-badge)
![JSON](https://img.shields.io/badge/Format-JSON-F59E0B?style=for-the-badge)
![JWT](https://img.shields.io/badge/Authorization-Bearer_JWT-DC2626?style=for-the-badge)

</div>

### 🔐 Authentication APIs

| Method | Endpoint | Description |
|:---:|:---|:---|
| `POST` | `/api/auth/register` | Register a new user |
| `POST` | `/api/auth/login` | Authenticate a user |
| `GET` | `/api/auth/me` | Get authenticated user information |

### 📄 Document Preparation APIs

| Method | Endpoint | Description |
|:---:|:---|:---|
| `GET` | `/api/pdf/documents/{documentId}/status` | Get document preparation status |
| `POST` | `/api/pdf/documents/{documentId}/prepare` | Prepare document content |

### 🔑 Authentication Header

Protected API endpoints require a valid JWT.

```http
Authorization: Bearer YOUR_ACCESS_TOKEN
```

Refer to the backend controller classes for additional endpoints and request-response details.

---

## 🚀 Getting Started

<img align="right" width="190" src="https://media.giphy.com/media/SWoSkN6DxTszqIKEqv/giphy.gif" alt="Development animation" />

Follow the instructions below to run DocuMind on your local machine.

### 📋 Prerequisites

Make sure the following tools are installed:

- Java 21 compatible JDK
- PostgreSQL
- Node.js
- npm
- Git
- Google Gemini API key

The Maven Wrapper is included in the repository.

<br clear="both"/>

---

### 📥 Step 1: Clone the Repository

```bash
git clone https://github.com/Nishu84570/DocuMind.git
cd DocuMind
```

---

### 🗄️ Step 2: Create PostgreSQL Database

Open PostgreSQL and execute:

```sql
CREATE DATABASE documind_db;
```

---

### 🔐 Step 3: Configure Environment Variables

Configure the following environment variables before starting the backend.

| Variable | Description |
|:---|:---|
| `DB_URL` | PostgreSQL JDBC URL |
| `DB_USERNAME` | Database username |
| `DB_PASSWORD` | Database password |
| `JWT_SECRET` | Base64-encoded JWT signing secret |
| `GEMINI_API_KEY` | Google Gemini API key |
| `SERVER_PORT` | Backend server port (optional) |

#### Windows PowerShell

```powershell
$env:DB_URL = "jdbc:postgresql://localhost:5432/documind_db"

$env:DB_USERNAME = "postgres"

$env:DB_PASSWORD = "your_database_password"

$env:GEMINI_API_KEY = "your_gemini_api_key"

$env:SERVER_PORT = "8080"
```

Generate a JWT signing secret:

```powershell
$bytes = New-Object byte[] 64

$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()

$rng.GetBytes($bytes)

$env:JWT_SECRET = [Convert]::ToBase64String($bytes)

$rng.Dispose()
```

Keep the same terminal open while starting the backend.

> [!IMPORTANT]
> Keep the JWT signing secret unchanged if existing authentication tokens need to remain valid after an application restart.

> [!CAUTION]
> Never commit database passwords, JWT secrets, or API keys to GitHub.
>
> If local application configuration is excluded from the repository, provide the required `application.properties` configuration before starting the backend.

---

### ☕ Step 4: Start the Backend

#### Windows

```powershell
./mvnw.cmd spring-boot:run
```

#### Linux or macOS

```bash
chmod +x mvnw
./mvnw spring-boot:run
```

Backend URL:

```text
http://localhost:8080
```

<div align="center">

![Backend](https://img.shields.io/badge/Backend-Port_8080-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)

</div>

---

### ⚛️ Step 5: Start the Frontend

Open a separate terminal:

```bash
cd documind-frontend
npm ci
npm run dev
```

Frontend URL:

```text
http://localhost:5173
```

<div align="center">

![Frontend](https://img.shields.io/badge/Frontend-Port_5173-646CFF?style=for-the-badge&logo=vite&logoColor=white)

</div>

---

### 📦 Step 6: Build the Frontend

```bash
npm run build
```

The generated build files are available in:

```text
documind-frontend/dist/
```

---

## 🧪 Testing

The project includes automated tests for backend application components.

Run the tests from the project root directory.

### Windows

```powershell
./mvnw.cmd test
```

### Linux or macOS

```bash
./mvnw test
```

---

## 🔐 Security Practices

- Password hashing using BCrypt.
- JWT-based authentication.
- Protected REST API endpoints.
- User-specific document access.
- File validation before processing.
- Environment-based secret configuration.
- Authentication and authorization error handling.

Sensitive information such as database credentials, JWT secrets, and API keys should not be stored in the source code or committed to GitHub.

---

## 🎯 Learning Outcomes

Through the development of DocuMind, I gained practical experience in:

- Developing REST APIs using Java and Spring Boot.
- Implementing layered backend architecture.
- Working with PostgreSQL and Spring Data JPA.
- Implementing authentication using Spring Security and JWT.
- Processing PDF documents using Apache PDFBox.
- Integrating external AI APIs.
- Understanding document content retrieval.
- Connecting a React frontend with a Spring Boot backend.
- Handling application errors and validating user input.
- Managing project dependencies using Maven.
- Using Git and GitHub for version control.

---

## 👨‍💻 Author

<div align="center">

### Nishu Gupta

**Computational Mathematics and Data Science**

**National Institute of Technology, Rourkela**

<a href="https://github.com/Nishu84570">
<img src="https://img.shields.io/badge/GitHub-Nishu84570-181717?style=for-the-badge&logo=github&logoColor=white" />
</a>

</div>

---

## 📌 Project Status

DocuMind is a personal full-stack learning project developed to explore Java backend development, document processing, database management, application security, and AI integration.

---

<div align="center">

### ⭐ If you find this project useful, consider starring the repository!

**Built with Java, Spring Boot, React and Google Gemini.**

<img width="100%" src="https://capsule-render.vercel.app/api?type=waving&color=0:06B6D4,35:7C3AED,70:2563EB,100:0F172A&height=120&section=footer" />

</div>