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

DOCUMENT_ID = (
    "5636d80fd86de459749edadffea9e19a"
    "07c144470e68a964b19db46f639be038"
)

EXPECTED_FILE_SIZE = 2622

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

    response = SESSION.request(
        method,
        BASE_URL + endpoint,
        timeout=60,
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
            f"       Error: {response.text[:1000]}"
        )

    return response


# ==========================================
# STEP 1: VERIFY LOCAL PDF
# ==========================================

def verify_local_pdf():

    heading("STEP 1 - VERIFY LOCAL PDF")

    require(
        "Original PDF exists",
        PDF_PATH.is_file()
    )

    pdf = PDF_PATH.read_bytes()

    require(
        "Original PDF size matches",
        len(pdf) == EXPECTED_FILE_SIZE
    )

    sha256 = hashlib.sha256(pdf).hexdigest()

    require(
        "Original PDF SHA-256 matches document ID",
        sha256 == DOCUMENT_ID
    )

    print(f"PDF size: {len(pdf)} bytes")
    print(f"SHA-256: {sha256}")

    return pdf


# ==========================================
# STEP 2: AUTHENTICATION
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
        "Authenticated identity verified",
        profile.get("authenticated") is True
        and str(profile.get("email", "")).lower()
        == email.lower()
    )

    return email


# ==========================================
# STEP 3: VERIFY DOCUMENT STATUS
# ==========================================

def verify_document_status():

    heading("STEP 3 - VERIFY DOCUMENT STATUS")

    response = request(
        "GET",
        f"/pdf/documents/{DOCUMENT_ID}/status"
    )

    require(
        "Document status API accessible",
        response.status_code == 200
    )

    data = response.json()

    print(
        json.dumps(data, indent=4)
    )

    require(
        "Correct document ID returned",
        data.get("documentId") == DOCUMENT_ID
    )

    require(
        "Document status is NOT_READY",
        data.get("status") == "NOT_READY"
    )

    require(
        "Document indexing has not started",
        data.get("ready") is False
    )


# ==========================================
# STEP 4: VERIFY STORED PDF INTEGRITY
# ==========================================

def verify_stored_pdf(pdf):

    heading("STEP 4 - VERIFY STORED PDF INTEGRITY")

    response = request(
        "GET",
        f"/pdf/documents/{DOCUMENT_ID}/preview"
    )

    require(
        "Stored PDF preview accessible",
        response.status_code == 200
    )

    require(
        "Correct PDF content type",
        response.headers.get(
            "Content-Type", ""
        ).split(";")[0].strip().lower()
        == "application/pdf"
    )

    require(
        "Stored PDF byte count matches",
        len(response.content) == len(pdf)
    )

    remote_hash = hashlib.sha256(
        response.content
    ).hexdigest()

    require(
        "Stored PDF SHA-256 matches",
        remote_hash == DOCUMENT_ID
    )

    require(
        "Stored PDF exactly matches original bytes",
        response.content == pdf
    )

    print(f"Stored PDF SHA-256: {remote_hash}")


# ==========================================
# STEP 5: SAVE TEST METADATA
# ==========================================

def save_metadata(email, pdf):

    heading("STEP 5 - SAVE TEST METADATA")

    metadata = {
        "baseUrl": BASE_URL,
        "email": email,
        "documentId": DOCUMENT_ID,
        "sha256": DOCUMENT_ID,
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

    saved = json.loads(
        METADATA_PATH.read_text(
            encoding="utf-8"
        )
    )

    require(
        "Saved metadata integrity verified",
        saved == metadata
    )

    print(f"Metadata path: {METADATA_PATH}")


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

    if completed and FAILED == 0 and total == 18:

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

    global FAILED

    completed = False

    try:

        heading(
            "DOCUMIND - PHASE 26.2.9 - TEST 03 FINAL"
        )

        pdf = verify_local_pdf()

        email = login()

        verify_document_status()

        verify_stored_pdf(pdf)

        save_metadata(email, pdf)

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
            f"{RED}[FAIL]{RESET} Request timeout."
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