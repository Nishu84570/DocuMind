import hashlib
import getpass
import json
import time
import uuid
import sys
from pathlib import Path

import requests


# ==========================================
# CONFIGURATION
# ==========================================

BASE_URL = "http://localhost:8080/api"

CHUNK_SIZE = 8 * 1024 * 1024

TIMEOUT = 60

TEST_DIR = Path(__file__).resolve().parent

PDF_PATH = TEST_DIR / "rag_test_document.pdf"

METADATA_PATH = TEST_DIR / "rag_test_metadata.json"

SESSION = requests.Session()

PASSED = 0
FAILED = 0

STARTED_AT = time.perf_counter()

GREEN = "\033[92m"
RED = "\033[91m"
CYAN = "\033[96m"
RESET = "\033[0m"


# ==========================================
# TEST UTILITIES
# ==========================================

def heading(title):

    print(f"\n{CYAN}{'=' * 70}")
    print(title)
    print(f"{'=' * 70}{RESET}")


def check(name, condition):

    global PASSED, FAILED

    if condition:

        PASSED += 1

        print(f"{GREEN}[PASS]{RESET} {name}")

    else:

        FAILED += 1

        print(f"{RED}[FAIL]{RESET} {name}")

    return condition


def require(name, condition):

    if not check(name, condition):

        raise RuntimeError(
            f"Required check failed: {name}"
        )


def request(method, endpoint, **kwargs):

    started = time.perf_counter()

    timeout = kwargs.pop("timeout", TIMEOUT)

    response = SESSION.request(
        method,
        BASE_URL + endpoint,
        timeout=timeout,
        **kwargs
    )

    elapsed = (
        time.perf_counter() - started
    ) * 1000

    print(
        f"       {method} {endpoint}\n"
        f"       HTTP {response.status_code}"
        f" | {elapsed:.2f} ms"
    )

    return response


# ==========================================
# GENERATE CONTROLLED PDF
# ==========================================

def generate_pdf():

    heading("STEP 1 - GENERATE CONTROLLED PDF")

    pages = [

        [
            "CHAPTER 1 - BINARY SEARCH",
            "Binary search works on sorted arrays.",
            "Its time complexity is O(log n).",
            "Its iterative space complexity is O(1).",
            "Binary search repeatedly divides the search interval.",
            "The midpoint is calculated using low and high."
        ],

        [
            "CHAPTER 2 - BACKTRACKING",
            "Backtracking explores possible candidate solutions.",
            "It abandons candidates that violate constraints.",
            "The subsets problem generates 2^n subsets.",
            "Backtracking uses choose, explore and undo operations.",
            "N-Queens is a classic backtracking problem."
        ],

        [
            "CHAPTER 3 - DATABASE SYSTEMS",
            "PostgreSQL is a relational database system.",
            "ACID means Atomicity, Consistency, Isolation, Durability.",
            "Database indexes improve query performance.",
            "GIN indexes support full-text search.",
            "Transactions provide atomic database operations."
        ],

        [
            "CHAPTER 4 - DOCUMIND TEST FACTS",
            "The fictional project codename is ORION742.",
            "The fictional launch year is 2042.",
            "The fictional maximum team size is 17.",
            "The fictional project director is Alex Morgan.",
            "These values are controlled retrieval test facts."
        ]
    ]

    # Unique marker ensures a fresh document for this run.
    pages[3].append(
        f"Test fixture identifier: {uuid.uuid4().hex}"
    )

    objects = []

    # Object 1: PDF catalog
    objects.append(
        b"<< /Type /Catalog /Pages 2 0 R >>"
    )

    # Object 2: Pages collection
    kids = " ".join(
        f"{4 + i * 2} 0 R"
        for i in range(len(pages))
    )

    objects.append(
        (
            f"<< /Type /Pages "
            f"/Kids [{kids}] "
            f"/Count {len(pages)} >>"
        ).encode("ascii")
    )

    # Object 3: Font
    objects.append(
        b"<< /Type /Font /Subtype /Type1 "
        b"/BaseFont /Helvetica >>"
    )

    # Page objects and content streams
    for index, lines in enumerate(pages):

        content_id = 5 + index * 2

        page_object = (
            "<< /Type /Page "
            "/Parent 2 0 R "
            "/MediaBox [0 0 612 792] "
            "/Resources << /Font << /F1 3 0 R >> >> "
            f"/Contents {content_id} 0 R >>"
        )

        objects.append(
            page_object.encode("ascii")
        )

        commands = [
            "BT",
            "/F1 12 Tf",
            "50 740 Td",
            "22 TL"
        ]

        for line in lines:

            escaped = (
                line.replace("\\", "\\\\")
                .replace("(", "\\(")
                .replace(")", "\\)")
            )

            commands.append(
                f"({escaped}) Tj"
            )

            commands.append("T*")

        commands.append("ET")

        stream = "\n".join(
            commands
        ).encode("ascii")

        stream_object = (
            f"<< /Length {len(stream)} >>\n"
            "stream\n"
        ).encode("ascii")

        stream_object += stream

        stream_object += b"\nendstream"

        objects.append(stream_object)

    # Construct PDF with cross-reference table
    pdf = bytearray(b"%PDF-1.4\n")

    offsets = [0]

    for object_id, content in enumerate(
        objects,
        start=1
    ):

        offsets.append(len(pdf))

        pdf.extend(
            f"{object_id} 0 obj\n".encode("ascii")
        )

        pdf.extend(content)

        pdf.extend(b"\nendobj\n")

    xref_offset = len(pdf)

    pdf.extend(
        f"xref\n0 {len(offsets)}\n".encode("ascii")
    )

    pdf.extend(b"0000000000 65535 f \n")

    for offset in offsets[1:]:

        pdf.extend(
            f"{offset:010d} 00000 n \n".encode(
                "ascii"
            )
        )

    pdf.extend(
        (
            f"trailer\n"
            f"<< /Size {len(offsets)} "
            f"/Root 1 0 R >>\n"
            f"startxref\n"
            f"{xref_offset}\n"
            f"%%EOF\n"
        ).encode("ascii")
    )

    PDF_PATH.write_bytes(pdf)

    require(
        "Test PDF generated",
        PDF_PATH.is_file()
    )

    require(
        "Valid PDF signature",
        pdf.startswith(b"%PDF-")
    )

    print(f"PDF path : {PDF_PATH}")
    print(f"PDF size : {len(pdf)} bytes")
    print(f"Expected pages : {len(pages)}")

    return bytes(pdf)


# ==========================================
# AUTHENTICATION
# ==========================================

def login():

    heading("STEP 2 - AUTHENTICATION")

    email = input(
        "Registered email: "
    ).strip()

    password = getpass.getpass(
        "Password: "
    )

    response = request(
        "POST",
        "/auth/login",
        json={
            "email": email,
            "password": password
        }
    )

    require(
        "Login successful",
        response.status_code == 200
    )

    data = response.json()

    token = (
        data.get("token")
        or data.get("accessToken")
    )

    require(
        "JWT received",
        isinstance(token, str)
        and bool(token)
    )

    SESSION.headers.update({
        "Authorization": f"Bearer {token}"
    })

    return email


# ==========================================
# SHA-256 FINGERPRINT
# ==========================================

def calculate_hash(pdf):

    heading("STEP 3 - SHA-256 FINGERPRINT")

    sha256 = hashlib.sha256(pdf).hexdigest()

    require(
        "SHA-256 fingerprint generated",
        len(sha256) == 64
    )

    print(f"SHA-256: {sha256}")

    return sha256


# ==========================================
# INITIALIZE UPLOAD
# ==========================================

def initialize_upload(pdf, sha256):

    heading("STEP 4 - INITIALIZE CHUNKED UPLOAD")

    response = request(
        "POST",
        "/pdf/uploads/init",
        json={
            "fileName": PDF_PATH.name,
            "fileSizeBytes": len(pdf),
            "sha256": sha256
        }
    )

    require(
        "Upload initialization successful",
        response.status_code in (200, 201)
    )

    data = response.json()

    require(
        "Fresh upload session created",
        data.get("cacheHit") is False
        and bool(data.get("uploadId"))
    )

    require(
        "Server chunk size is 8 MiB",
        data.get("chunkSizeBytes") == CHUNK_SIZE
    )

    expected_chunks = (
        len(pdf) + CHUNK_SIZE - 1
    ) // CHUNK_SIZE

    require(
        "Correct total chunk count",
        data.get("totalChunks") == expected_chunks
    )

    require(
        "Correct initialized file size",
        data.get("fileSizeBytes") == len(pdf)
    )

    print(f"Upload ID: {data['uploadId']}")
    print(f"Total chunks: {expected_chunks}")

    return data["uploadId"]


# ==========================================
# UPLOAD CHUNKS
# ==========================================

def upload_chunks(upload_id, pdf):

    heading("STEP 5 - UPLOAD PDF CHUNKS")

    total_chunks = (
        len(pdf) + CHUNK_SIZE - 1
    ) // CHUNK_SIZE

    for index in range(total_chunks):

        start = index * CHUNK_SIZE

        chunk = pdf[
            start:start + CHUNK_SIZE
        ]

        response = request(
            "PUT",
            f"/pdf/uploads/{upload_id}/chunks/{index}",
            files={
                "chunk": (
                    f"chunk-{index}.part",
                    chunk,
                    "application/octet-stream"
                )
            }
        )

        require(
            f"Chunk {index} uploaded",
            response.status_code in (200, 201)
        )

        data = response.json()

        require(
            f"Chunk {index} acknowledged",
            index in data.get(
                "uploadedChunks", []
            )
        )


# ==========================================
# VERIFY UPLOAD STATUS
# ==========================================

def verify_upload_status(upload_id, pdf):

    heading("STEP 6 - VERIFY UPLOAD STATUS")

    response = request(
        "GET",
        f"/pdf/uploads/{upload_id}"
    )

    require(
        "Upload status accessible",
        response.status_code == 200
    )

    data = response.json()

    require(
        "All chunks received",
        data.get("receivedChunks")
        == data.get("totalChunks")
    )

    require(
        "Exact uploaded byte count",
        data.get("uploadedBytes") == len(pdf)
    )

    require(
        "No missing chunks",
        data.get("missingChunks") == []
    )

    require(
        "Upload progress is 100 percent",
        data.get("progressPercentage") == 100
    )


# ==========================================
# COMPLETE UPLOAD
# ==========================================

def complete_upload(upload_id, pdf, sha256):

    heading("STEP 7 - COMPLETE UPLOAD")

    response = request(
        "POST",
        f"/pdf/uploads/{upload_id}/complete",
        timeout=120
    )

    require(
        "Upload completion successful",
        response.status_code in (200, 201)
    )

    data = response.json()

    require(
        "Upload status COMPLETED",
        data.get("status") == "COMPLETED"
    )

    require(
        "Server verified file integrity",
        data.get("integrityVerified") is True
    )

    require(
        "Server SHA-256 matches local SHA-256",
        data.get("sha256") == sha256
    )

    require(
        "Stored document size is correct",
        data.get("fileSizeBytes") == len(pdf)
    )

    document_id = data.get("documentId")

    require(
        "Document ID matches content hash",
        document_id == sha256
    )

    print(f"Document ID: {document_id}")

    return document_id


# ==========================================
# VERIFY NEW DOCUMENT STATUS
# ==========================================

def verify_document_status(document_id):

    heading("STEP 8 - VERIFY DOCUMENT STATUS")

    response = request(
        "GET",
        f"/pdf/documents/{document_id}/status"
    )

    require(
        "Stored document accessible",
        response.status_code == 200
    )

    data = response.json()

    require(
        "Correct document ID returned",
        data.get("documentId") == document_id
    )

    require(
        "Fresh document is NOT_READY",
        data.get("status") == "NOT_READY"
    )

    require(
        "Index preparation has not started",
        data.get("ready") is False
    )


# ==========================================
# SAVE METADATA FOR NEXT TEST
# ==========================================

def save_metadata(
    email,
    document_id,
    sha256,
    pdf
):

    heading("STEP 9 - SAVE TEST METADATA")

    metadata = {
        "baseUrl": BASE_URL,
        "email": email,
        "documentId": document_id,
        "sha256": sha256,
        "fileName": PDF_PATH.name,
        "fileSizeBytes": len(pdf),
        "expectedPages": 4,
        "expectedFacts": {
            "binarySearchComplexity": "O(log n)",
            "subsetsCount": "2^n",
            "projectCodename": "ORION742",
            "launchYear": 2042,
            "teamSize": 17,
            "factsPage": 4
        }
    }

    METADATA_PATH.write_text(
        json.dumps(metadata, indent=4),
        encoding="utf-8"
    )

    require(
        "Test metadata saved",
        METADATA_PATH.is_file()
    )

    print(f"Metadata path: {METADATA_PATH}")

    print(
        "\nKeep this metadata file for "
        "the upcoming indexing tests."
    )


# ==========================================
# FINAL REPORT
# ==========================================

def print_summary(completed):

    heading("FINAL TEST REPORT")

    total = PASSED + FAILED

    elapsed = (
        time.perf_counter() - STARTED_AT
    )

    success_rate = (
        PASSED / total * 100
        if total else 0
    )

    print(f"Total checks : {total}")
    print(f"{GREEN}Passed       : {PASSED}{RESET}")
    print(f"{RED}Failed       : {FAILED}{RESET}")
    print(f"Success rate : {success_rate:.2f}%")
    print(f"Elapsed time : {elapsed:.2f} seconds")

    if completed and FAILED == 0 and total == 26:

        print(
            f"\n{GREEN}"
            "DOCUMENT UPLOAD & ID VERIFICATION: PASS"
            f"{RESET}"
        )

        return True

    print(
        f"\n{RED}"
        "DOCUMENT UPLOAD & ID VERIFICATION: "
        "FAILED OR INCOMPLETE"
        f"{RESET}"
    )

    return False


# ==========================================
# MAIN EXECUTION
# ==========================================

def main():

    completed = False

    try:

        heading(
            "DOCUMIND - PHASE 26.2.9 - TEST 03"
        )

        pdf = generate_pdf()

        email = login()

        sha256 = calculate_hash(pdf)

        upload_id = initialize_upload(
            pdf,
            sha256
        )

        upload_chunks(
            upload_id,
            pdf
        )

        verify_upload_status(
            upload_id,
            pdf
        )

        document_id = complete_upload(
            upload_id,
            pdf,
            sha256
        )

        verify_document_status(
            document_id
        )

        save_metadata(
            email,
            document_id,
            sha256,
            pdf
        )

        completed = True

    except requests.exceptions.ConnectionError:

        check("Backend connection", False)

        print(
            "Ensure Spring Boot is running "
            "on port 8080."
        )

    except requests.exceptions.Timeout:

        check("Request timeout", False)

    except RuntimeError as exception:

        print(f"\nTest stopped: {exception}")

    except Exception as exception:

        check(
            f"Unexpected error: "
            f"{type(exception).__name__}",
            False
        )

        print(str(exception))

    finally:

        SESSION.close()

    return print_summary(completed)


if __name__ == "__main__":

    sys.exit(
        0 if main() else 1
    )