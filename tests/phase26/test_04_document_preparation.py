import hashlib
import getpass
import json
import time
import sys
from pathlib import Path

import requests


# ==========================================
# CONFIGURATION
# ==========================================

BASE_URL = "http://localhost:8080/api"

TEST_DIR = Path(__file__).resolve().parent

METADATA_PATH = TEST_DIR / "rag_test_metadata.json"

PDF_PATH = TEST_DIR / "rag_test_document.pdf"

PREPARATION_PATH = (
    TEST_DIR / "rag_preparation_result.json"
)

EXPECTED_PAGES = 4

EXPECTED_CHUNKS = 4

EXPECTED_SCHEMA_VERSION = 1

EXPECTED_CHECKS = 40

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


def require(name, condition):

    global PASSED, FAILED

    if condition:

        PASSED += 1

        print(f"{GREEN}[PASS]{RESET} {name}")

    else:

        FAILED += 1

        print(f"{RED}[FAIL]{RESET} {name}")

        raise RuntimeError(
            f"Required check failed: {name}"
        )


def request(method, endpoint, **kwargs):

    started = time.perf_counter()

    timeout = kwargs.pop("timeout", 60)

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

    if response.status_code >= 400:

        print(
            f"       Error: {response.text[:2000]}"
        )

    return response


# ==========================================
# STEP 1: LOAD EXISTING TEST FIXTURE
# 6 CHECKS
# ==========================================

def load_fixture():

    heading("STEP 1 - LOAD EXISTING TEST FIXTURE")

    require(
        "Test metadata exists",
        METADATA_PATH.is_file()
    )

    require(
        "Original PDF exists",
        PDF_PATH.is_file()
    )

    metadata = json.loads(
        METADATA_PATH.read_text(
            encoding="utf-8"
        )
    )

    pdf = PDF_PATH.read_bytes()

    document_id = metadata.get(
        "documentId"
    )

    require(
        "Valid document ID",
        isinstance(document_id, str)
        and len(document_id) == 64
        and all(
            char in "0123456789abcdef"
            for char in document_id
        )
    )

    require(
        "PDF file size matches metadata",
        len(pdf) == metadata.get("fileSizeBytes")
    )

    require(
        "PDF SHA-256 matches document ID",
        hashlib.sha256(pdf).hexdigest()
        == document_id
    )

    require(
        "Expected fixture page count is four",
        metadata.get("expectedPages")
        == EXPECTED_PAGES
    )

    print(f"Document ID: {document_id}")
    print(f"PDF bytes: {len(pdf)}")
    print(f"Expected pages: {EXPECTED_PAGES}")

    return metadata


# ==========================================
# STEP 2: AUTHENTICATION
# 4 CHECKS
# ==========================================

def login(metadata):

    heading("STEP 2 - AUTHENTICATION")

    email = metadata["email"]

    print(f"Registered email: {email}")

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

    response = request(
        "GET",
        "/auth/me"
    )

    require(
        "Authenticated user endpoint accessible",
        response.status_code == 200
    )

    profile = response.json()

    require(
        "Correct authenticated user",
        profile.get("authenticated") is True
        and str(
            profile.get("email", "")
        ).lower() == email.lower()
    )


# ==========================================
# STEP 3: INITIAL DOCUMENT STATUS
# 4 CHECKS
# ==========================================

def verify_initial_status(document_id):

    heading("STEP 3 - INITIAL DOCUMENT STATUS")

    response = request(
        "GET",
        f"/pdf/documents/{document_id}/status"
    )

    require(
        "Initial document status accessible",
        response.status_code == 200
    )

    data = response.json()

    print(json.dumps(data, indent=4))

    require(
        "Initial document ID matches",
        data.get("documentId") == document_id
    )

    require(
        "Initial document status is NOT_READY",
        data.get("status") == "NOT_READY"
    )

    require(
        "Document is not indexed yet",
        data.get("ready") is False
    )


# ==========================================
# STEP 4: PREPARE DOCUMENT
# 16 CHECKS
# ==========================================

def prepare_document(metadata):

    heading("STEP 4 - PREPARE DOCUMENT")

    document_id = metadata["documentId"]

    print(
        "Starting PDF extraction, chunking "
        "and database indexing..."
    )

    response = request(
        "POST",
        f"/pdf/documents/{document_id}/prepare",
        timeout=180
    )

    require(
        "Document preparation successful",
        response.status_code == 200
    )

    data = response.json()

    print("\nPreparation response:")

    print(json.dumps(data, indent=4))

    require(
        "Prepared document ID matches",
        data.get("documentId") == document_id
    )

    require(
        "Preparation status is READY",
        data.get("status") == "READY"
    )

    require(
        "Correct index schema version",
        data.get("schemaVersion")
        == EXPECTED_SCHEMA_VERSION
    )

    require(
        "Correct indexed PDF file size",
        data.get("fileSizeBytes")
        == metadata["fileSizeBytes"]
    )

    require(
        "Correct total PDF pages",
        data.get("totalPages")
        == EXPECTED_PAGES
    )

    require(
        "All PDF pages processed",
        data.get("processedPages")
        == EXPECTED_PAGES
    )

    require(
        "All four pages contain text",
        data.get("pagesWithText")
        == EXPECTED_PAGES
    )

    require(
        "No empty PDF pages",
        data.get("pagesWithoutText") == 0
    )

    extracted = data.get(
        "extractedCharacters"
    )

    require(
        "PDF text successfully extracted",
        isinstance(extracted, int)
        and extracted > 0
    )

    indexed = data.get(
        "indexedCharacters"
    )

    require(
        "Extracted text successfully indexed",
        isinstance(indexed, int)
        and indexed > 0
    )

    require(
        "Correct number of generated chunks",
        data.get("totalChunks")
        == EXPECTED_CHUNKS
    )

    require(
        "First preparation is a cache miss",
        data.get("cacheHit") is False
    )

    preparation_time = data.get(
        "preparationTimeMs"
    )

    require(
        "Valid preparation time",
        isinstance(preparation_time, int)
        and preparation_time >= 0
    )

    request_time = data.get(
        "requestTimeMs"
    )

    require(
        "Valid total preparation request time",
        isinstance(request_time, int)
        and request_time >= preparation_time
    )

    require(
        "Preparation completion timestamp exists",
        bool(data.get("completedAt"))
    )

    print("\nPreparation metrics:")

    print(
        f"Total pages          : "
        f"{data['totalPages']}"
    )

    print(
        f"Processed pages      : "
        f"{data['processedPages']}"
    )

    print(
        f"Extracted characters : "
        f"{extracted}"
    )

    print(
        f"Indexed characters   : "
        f"{indexed}"
    )

    print(
        f"Total chunks         : "
        f"{data['totalChunks']}"
    )

    print(
        f"Preparation time     : "
        f"{preparation_time} ms"
    )

    return data


# ==========================================
# STEP 5: VERIFY FINAL DOCUMENT STATUS
# 8 CHECKS
# ==========================================

def verify_final_status(
    document_id,
    preparation
):

    heading("STEP 5 - VERIFY FINAL DOCUMENT STATUS")

    response = request(
        "GET",
        f"/pdf/documents/{document_id}/status"
    )

    require(
        "Final document status accessible",
        response.status_code == 200
    )

    data = response.json()

    print(json.dumps(data, indent=4))

    require(
        "Final document ID matches",
        data.get("documentId") == document_id
    )

    require(
        "Final document status is READY",
        data.get("status") == "READY"
    )

    require(
        "Document is ready for retrieval",
        data.get("ready") is True
    )

    require(
        "Persisted schema version matches",
        data.get("schemaVersion")
        == preparation["schemaVersion"]
    )

    require(
        "Persisted page metadata matches",
        data.get("totalPages")
        == preparation["totalPages"]
        and data.get("processedPages")
        == preparation["processedPages"]
        and data.get("fileSizeBytes")
        == preparation["fileSizeBytes"]
    )

    require(
        "Persisted chunk metadata matches",
        data.get("totalChunks")
        == preparation["totalChunks"]
        and data.get("indexedCharacters")
        == preparation["indexedCharacters"]
    )

    require(
        "Persisted completion metadata matches",
        data.get("completedAt")
        == preparation["completedAt"]
        and data.get("preparationTimeMs")
        == preparation["preparationTimeMs"]
    )

    return data


# ==========================================
# STEP 6: SAVE PREPARATION RESULTS
# 2 CHECKS
# ==========================================

def save_results(
    metadata,
    preparation,
    final_status
):

    heading("STEP 6 - SAVE PREPARATION RESULTS")

    result = {
        "documentId": metadata["documentId"],
        "preparation": preparation,
        "finalStatus": final_status
    }

    PREPARATION_PATH.write_text(
        json.dumps(result, indent=4),
        encoding="utf-8"
    )

    require(
        "Preparation result saved",
        PREPARATION_PATH.is_file()
    )

    saved = json.loads(
        PREPARATION_PATH.read_text(
            encoding="utf-8"
        )
    )

    require(
        "Saved preparation result verified",
        saved == result
    )

    print(
        f"Preparation result path: "
        f"{PREPARATION_PATH}"
    )


# ==========================================
# FINAL TEST REPORT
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

    print(f"Expected checks : {EXPECTED_CHECKS}")
    print(f"Total checks    : {total}")
    print(f"{GREEN}Passed          : {PASSED}{RESET}")
    print(f"{RED}Failed          : {FAILED}{RESET}")
    print(f"Success rate    : {success_rate:.2f}%")
    print(f"Elapsed time    : {elapsed:.2f} seconds")

    if (
        completed
        and FAILED == 0
        and total == EXPECTED_CHECKS
    ):

        print(
            f"\n{GREEN}"
            "DOCUMENT INDEX PREPARATION: PASS"
            f"{RESET}"
        )

        return True

    print(
        f"\n{RED}"
        "DOCUMENT INDEX PREPARATION: "
        "FAILED OR INCOMPLETE"
        f"{RESET}"
    )

    return False


# ==========================================
# MAIN EXECUTION
# ==========================================

def main():

    global FAILED

    completed = False

    try:

        heading(
            "DOCUMIND - PHASE 26.2.9 - TEST 04"
        )

        metadata = load_fixture()

        login(metadata)

        document_id = metadata["documentId"]

        verify_initial_status(document_id)

        preparation = prepare_document(metadata)

        final_status = verify_final_status(
            document_id,
            preparation
        )

        save_results(
            metadata,
            preparation,
            final_status
        )

        completed = True

    except RuntimeError as exception:

        print(f"\nTest stopped: {exception}")

    except requests.exceptions.ConnectionError:

        FAILED += 1

        print(
            f"{RED}[FAIL]{RESET} "
            "Backend connection failed."
        )

    except requests.exceptions.Timeout:

        FAILED += 1

        print(
            f"{RED}[FAIL]{RESET} "
            "Document preparation request timed out."
        )

        print(
            "Check document status before retrying. "
            "Server-side indexing may still be running."
        )

    except Exception as exception:

        FAILED += 1

        print(
            f"{RED}[FAIL]{RESET} "
            f"{type(exception).__name__}: {exception}"
        )

    finally:

        SESSION.close()

    return print_summary(completed)


if __name__ == "__main__":

    sys.exit(
        0 if main() else 1
    )