import getpass
import hashlib
import json
import re
import secrets
import sys
import time
import uuid

from pathlib import Path

import requests


# ==========================================
# CONFIGURATION
# ==========================================

BASE_URL = "http://localhost:8080/api"

TEST_DIR = Path(__file__).resolve().parent

METADATA_PATH = TEST_DIR / "rag_test_metadata.json"

NO_MATCH_REPORT_PATH = (
    TEST_DIR / "rag_no_match_result.json"
)

REPORT_PATH = (
    TEST_DIR / "rag_cross_user_security_result.json"
)

EXPECTED_PAGES = 4
EXPECTED_CHUNKS = 4

EXPECTED_CHECKS = 85

CONNECT_TIMEOUT = 10
READ_TIMEOUT = 60

OWNER_SESSION = requests.Session()
SECOND_SESSION = requests.Session()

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


def read_json(path):

    return json.loads(
        path.read_text(encoding="utf-8")
    )


def sha256_bytes(data):

    return hashlib.sha256(data).hexdigest()


def get_token(data):

    return (
        data.get("token")
        or data.get("accessToken")
    )


def document_endpoint(document_id, action):

    return (
        BASE_URL
        + f"/pdf/documents/{document_id}/{action}"
    )


def upload_endpoint(action):

    return BASE_URL + "/pdf/uploads" + action


def authenticate_session(session, token):

    session.headers.update({
        "Authorization": f"Bearer {token}"
    })


def print_error_response(response):

    print(f"HTTP status: {response.status_code}")

    print(
        f"Response: {response.text[:1500]}"
    )


# ==========================================
# STEP 1: LOAD FIXTURES
# 6 CHECKS
# ==========================================

def load_fixtures():

    heading("STEP 1 - LOAD TEST FIXTURES")

    require(
        "Document metadata exists",
        METADATA_PATH.is_file()
    )

    require(
        "Previous no-match report exists",
        NO_MATCH_REPORT_PATH.is_file()
    )

    metadata = read_json(METADATA_PATH)

    no_match_report = read_json(
        NO_MATCH_REPORT_PATH
    )

    require(
        "Valid SHA-256 document ID",
        bool(
            re.fullmatch(
                r"[a-f0-9]{64}",
                metadata["documentId"]
            )
        )
    )

    require(
        "Document ID matches original SHA-256",
        metadata["documentId"]
        == metadata["sha256"]
    )

    require(
        "Previous test document ID matches",
        metadata["documentId"]
        == no_match_report["documentId"]
    )

    require(
        "Previous no-match test verified",
        no_match_report.get(
            "noMatchHandlingVerified"
        ) is True
    )

    return metadata


# ==========================================
# STEP 2: AUTHENTICATE ORIGINAL OWNER
# 5 CHECKS
# ==========================================

def login_owner(metadata):

    heading("STEP 2 - AUTHENTICATE ORIGINAL OWNER")

    password = getpass.getpass(
        "Original DocuMind account password: "
    )

    response = OWNER_SESSION.post(
        BASE_URL + "/auth/login",
        json={
            "email": metadata["email"],
            "password": password
        },
        timeout=(10, 60)
    )

    require(
        "Original owner login successful",
        response.status_code == 200
    )

    token = get_token(response.json())

    require(
        "Original owner JWT received",
        isinstance(token, str)
        and bool(token)
    )

    require(
        "Original owner JWT has three segments",
        len(token.split(".")) == 3
    )

    authenticate_session(
        OWNER_SESSION,
        token
    )

    response = OWNER_SESSION.get(
        BASE_URL + "/auth/me",
        timeout=(10, 60)
    )

    require(
        "Original owner profile accessible",
        response.status_code == 200
    )

    profile = response.json()

    require(
        "Original owner identity verified",
        profile.get("authenticated") is True
        and profile.get("email", "").lower()
        == metadata["email"].lower()
    )

    return token


# ==========================================
# STEP 3: ORIGINAL DOCUMENT BASELINE
# 8 CHECKS
# ==========================================

def capture_owner_baseline(metadata):

    heading("STEP 3 - ORIGINAL DOCUMENT BASELINE")

    document_id = metadata["documentId"]

    response = OWNER_SESSION.get(
        document_endpoint(document_id, "status"),
        timeout=(10, 60)
    )

    require(
        "Original owner document status accessible",
        response.status_code == 200
    )

    status = response.json()

    require(
        "Original document is READY",
        status.get("status") == "READY"
        and status.get("ready") is True
        and status.get("documentId") == document_id
    )

    require(
        "Original page count preserved",
        status.get("totalPages") == EXPECTED_PAGES
    )

    require(
        "Original chunk count preserved",
        status.get("totalChunks") == EXPECTED_CHUNKS
    )

    response = OWNER_SESSION.get(
        document_endpoint(document_id, "preview"),
        timeout=(10, 60)
    )

    require(
        "Original owner PDF preview accessible",
        response.status_code == 200
    )

    require(
        "Preview content type is PDF",
        "application/pdf"
        in response.headers.get(
            "Content-Type", ""
        ).lower()
    )

    pdf_bytes = response.content

    require(
        "Original PDF size matches metadata",
        len(pdf_bytes) == metadata["fileSizeBytes"]
    )

    require(
        "Original PDF SHA-256 integrity verified",
        sha256_bytes(pdf_bytes) == document_id
    )

    return status, pdf_bytes


# ==========================================
# STEP 4: REGISTER SECOND USER
# 8 CHECKS
# ==========================================

def register_second_user(owner_token, metadata):

    heading("STEP 4 - REGISTER SECOND TEST USER")

    unique_id = uuid.uuid4().hex[:16]

    email = (
        f"rag.security.{unique_id}@example.com"
    )

    password = (
        "Aa9!" + secrets.token_urlsafe(24)
    )

    require(
        "Second user email differs from original owner",
        email.lower() != metadata["email"].lower()
    )

    response = SECOND_SESSION.post(
        BASE_URL + "/auth/register",
        json={
            "fullName": "RAG Security Test User",
            "email": email,
            "password": password
        },
        timeout=(10, 60)
    )

    if response.status_code != 201:
        print_error_response(response)

    require(
        "Second test account registered",
        response.status_code == 201
    )

    response = SECOND_SESSION.post(
        BASE_URL + "/auth/login",
        json={
            "email": email,
            "password": password
        },
        timeout=(10, 60)
    )

    require(
        "Second user login successful",
        response.status_code == 200
    )

    token = get_token(response.json())

    require(
        "Second user JWT received",
        isinstance(token, str)
        and bool(token)
    )

    require(
        "Second user JWT has three segments",
        len(token.split(".")) == 3
    )

    require(
        "Both users have different JWTs",
        token != owner_token
    )

    authenticate_session(
        SECOND_SESSION,
        token
    )

    response = SECOND_SESSION.get(
        BASE_URL + "/auth/me",
        timeout=(10, 60)
    )

    require(
        "Second user profile accessible",
        response.status_code == 200
    )

    profile = response.json()

    require(
        "Second user identity verified",
        profile.get("authenticated") is True
        and profile.get("email", "").lower()
        == email.lower()
    )

    print(f"Test account: {email}")

    return email


# ==========================================
# SSE PARSER
# ==========================================

def parse_sse(response):

    response.encoding = "utf-8"

    event_name = "message"
    data_lines = []

    for line in response.iter_lines(
        chunk_size=1,
        decode_unicode=True
    ):

        if isinstance(line, bytes):
            line = line.decode("utf-8")

        if line is None:
            continue

        line = line.rstrip("\r")

        if line == "":

            if data_lines:

                payload = json.loads(
                    "\n".join(data_lines)
                )

                yield event_name, payload

            event_name = "message"
            data_lines = []

            continue

        if line.startswith(":"):
            continue

        field, separator, value = line.partition(":")

        if not separator:
            continue

        if value.startswith(" "):
            value = value[1:]

        if field == "event":
            event_name = value

        elif field == "data":
            data_lines.append(value)

    if data_lines:

        raise RuntimeError(
            "Incomplete SSE event"
        )


# ==========================================
# STEP 5: CROSS-USER ACCESS ATTEMPTS
# 16 CHECKS
# ==========================================

def verify_cross_user_denial(document_id):

    heading("STEP 5 - CROSS-USER ACCESS ATTEMPTS")

    nonexistent_id = hashlib.sha256(
        uuid.uuid4().bytes
    ).hexdigest()

    results = {}

    # --------------------------------------
    # DOCUMENT STATUS
    # --------------------------------------

    response = SECOND_SESSION.get(
        document_endpoint(document_id, "status"),
        timeout=(10, 60)
    )

    require(
        "Cross-user status request denied",
        response.status_code == 404
    )

    missing = SECOND_SESSION.get(
        document_endpoint(nonexistent_id, "status"),
        timeout=(10, 60)
    )

    require(
        "Existing foreign document and missing document "
        "return identical HTTP status",
        response.status_code == missing.status_code
    )

    require(
        "Cross-user status response does not expose "
        "READY metadata",
        '"ready":true'
        not in response.text.replace(" ", "").lower()
        and '"totalChunks"'
        not in response.text
    )

    results["statusDenied"] = True

    # --------------------------------------
    # PDF PREVIEW
    # --------------------------------------

    response = SECOND_SESSION.get(
        document_endpoint(document_id, "preview"),
        timeout=(10, 60)
    )

    require(
        "Cross-user PDF preview denied",
        response.status_code == 404
    )

    require(
        "Foreign PDF bytes not returned",
        not response.content.startswith(b"%PDF-")
    )

    require(
        "Foreign PDF content type not returned",
        "application/pdf"
        not in response.headers.get(
            "Content-Type", ""
        ).lower()
    )

    results["previewDenied"] = True

    # --------------------------------------
    # BYTE-RANGE ACCESS
    # --------------------------------------

    response = SECOND_SESSION.get(
        document_endpoint(document_id, "preview"),
        headers={
            "Range": "bytes=0-99"
        },
        timeout=(10, 60)
    )

    require(
        "Cross-user byte-range request denied",
        response.status_code == 404
    )

    require(
        "No partial PDF content returned",
        not response.content.startswith(b"%PDF-")
        and response.status_code != 206
    )

    require(
        "Foreign document size not exposed through "
        "Content-Range",
        "Content-Range" not in response.headers
    )

    results["rangeDenied"] = True

    # --------------------------------------
    # HEAD REQUEST
    # --------------------------------------

    response = SECOND_SESSION.head(
        document_endpoint(document_id, "preview"),
        timeout=(10, 60)
    )

    require(
        "Cross-user HEAD request denied",
        response.status_code == 404
    )

    require(
        "HEAD request returns no PDF body",
        len(response.content) == 0
    )

    results["headDenied"] = True

    # --------------------------------------
    # INDEX PREPARATION
    # --------------------------------------

    response = SECOND_SESSION.post(
        document_endpoint(document_id, "prepare"),
        timeout=(10, 60)
    )

    require(
        "Cross-user index preparation denied",
        response.status_code == 404
    )

    require(
        "Foreign index metadata not returned",
        '"cacheHit":true'
        not in response.text.replace(" ", "").lower()
        and '"totalChunks"'
        not in response.text
    )

    results["prepareDenied"] = True

    # --------------------------------------
    # AI CHAT
    # --------------------------------------

    with SECOND_SESSION.post(
        document_endpoint(
            document_id,
            "chat/stream"
        ),
        json={
            "question": "What is project ORION742?"
        },
        headers={
            "Accept": "text/event-stream"
        },
        stream=True,
        timeout=(10, 60)
    ) as response:

        events = []
        error_status = None

        if response.status_code == 200:

            for event, payload in parse_sse(response):

                events.append(event)

                if event == "error":

                    error_status = payload.get(
                        "status"
                    )

                if event in ("done", "error"):
                    break

        else:

            error_status = response.status_code

        require(
            "Cross-user AI chat denied",
            error_status == 404
        )

        require(
            "Foreign retrieval metadata not streamed",
            "metadata" not in events
        )

        require(
            "Foreign AI answer not streamed",
            "chunk" not in events
            and "done" not in events
        )

    results["chatDenied"] = True

    return results


# ==========================================
# STEP 6: OWNER INDEX REMAINS UNCHANGED
# 4 CHECKS
# ==========================================

def verify_owner_after_attacks(
    document_id,
    baseline
):

    heading("STEP 6 - OWNER INDEX AFTER ACCESS ATTEMPTS")

    response = OWNER_SESSION.get(
        document_endpoint(document_id, "status"),
        timeout=(10, 60)
    )

    require(
        "Original owner retains document access",
        response.status_code == 200
    )

    current = response.json()

    require(
        "Original owner document remains READY",
        current.get("ready") is True
        and current.get("status") == "READY"
    )

    require(
        "Original owner page and chunk counts unchanged",
        current.get("totalPages")
        == baseline.get("totalPages")
        and current.get("totalChunks")
        == baseline.get("totalChunks")
    )

    require(
        "Original owner completion timestamp unchanged",
        current.get("completedAt")
        == baseline.get("completedAt")
    )


# ==========================================
# STEP 7: SECOND USER UPLOADS IDENTICAL PDF
# 16 CHECKS
# ==========================================

def upload_for_second_user(metadata, pdf_bytes):

    heading("STEP 7 - SECOND USER UPLOADS IDENTICAL PDF")

    document_id = metadata["documentId"]

    response = SECOND_SESSION.post(
        upload_endpoint("/init"),
        json={
            "fileName": metadata["fileName"],
            "fileSizeBytes": len(pdf_bytes),
            "sha256": document_id
        },
        timeout=(10, 60)
    )

    if response.status_code not in (200, 201):
        print_error_response(response)

    require(
        "Second user upload initialized",
        response.status_code in (200, 201)
    )

    data = response.json()

    require(
        "Second user does not reuse owner's storage cache",
        data.get("cacheHit") is False
    )

    require(
        "Unverified document ID is not assigned before completion",
        data.get("documentId") is None
    )

    upload_id = data.get("uploadId")

    require(
        "Independent upload session created",
        isinstance(upload_id, str)
        and bool(upload_id)
    )

    require(
        "Upload session is not resumed from another user",
        data.get("resumed") is False
    )

    require(
        "Second user upload starts with no received chunks",
        data.get("uploadedChunks") == []
    )

    chunk_size = data.get("chunkSizeBytes")

    require(
        "Configured upload chunk size valid",
        type(chunk_size) is int
        and chunk_size == 8 * 1024 * 1024
    )

    total_chunks = (
        len(pdf_bytes) + chunk_size - 1
    ) // chunk_size

    require(
        "Upload chunk count matches file size",
        data.get("totalChunks") == total_chunks
    )

    uploaded = 0

    for index in range(total_chunks):

        start = index * chunk_size

        end = min(
            start + chunk_size,
            len(pdf_bytes)
        )

        chunk = pdf_bytes[start:end]

        response = SECOND_SESSION.put(
            upload_endpoint(
                f"/{upload_id}/chunks/{index}"
            ),
            files={
                "chunk": (
                    f"chunk-{index}.bin",
                    chunk,
                    "application/octet-stream"
                )
            },
            timeout=(10, 120)
        )

        if response.status_code not in (200, 201, 204):

            print_error_response(response)

            raise RuntimeError(
                f"Chunk {index} upload failed"
            )

        uploaded += 1

    require(
        "All chunks uploaded independently",
        uploaded == total_chunks
    )

    response = SECOND_SESSION.get(
        upload_endpoint(f"/{upload_id}/status"),
        timeout=(10, 60)
    )

    require(
        "Second user upload status accessible",
        response.status_code == 200
    )

    status = response.json()

    require(
        "Second user uploaded complete byte count",
        status.get("uploadedBytes") == len(pdf_bytes)
    )

    require(
        "No missing chunks remain",
        status.get("missingChunks") == []
    )

    response = SECOND_SESSION.post(
        upload_endpoint(f"/{upload_id}/complete"),
        timeout=(10, 120)
    )

    if response.status_code != 200:
        print_error_response(response)

    require(
        "Second user upload completed",
        response.status_code == 200
    )

    complete = response.json()

    require(
        "Second user upload integrity verified",
        complete.get("integrityVerified") is True
    )

    require(
        "Second user stored SHA-256 matches original",
        complete.get("sha256") == document_id
        and complete.get("documentId") == document_id
    )

    require(
        "Second user upload completed independently",
        complete.get("status") == "COMPLETED"
        and complete.get("cacheHit") is False
    )

    return upload_id


# ==========================================
# STEP 8: INDEPENDENT INDEX PREPARATION
# 10 CHECKS
# ==========================================

def verify_independent_index(document_id):

    heading("STEP 8 - INDEPENDENT INDEX PREPARATION")

    response = SECOND_SESSION.get(
        document_endpoint(document_id, "status"),
        timeout=(10, 60)
    )

    require(
        "Second user can access own uploaded document",
        response.status_code == 200
    )

    status = response.json()

    require(
        "Second user cannot reuse original owner's index",
        status.get("status") == "NOT_READY"
        and status.get("ready") is False
    )

    response = SECOND_SESSION.post(
        document_endpoint(document_id, "prepare"),
        timeout=(10, 120)
    )

    if response.status_code != 200:
        print_error_response(response)

    require(
        "Second user index preparation successful",
        response.status_code == 200
    )

    prepared = response.json()

    require(
        "Second user receives a cold index preparation",
        prepared.get("cacheHit") is False
    )

    require(
        "Second user independent index is READY",
        prepared.get("status") == "READY"
        and prepared.get("documentId") == document_id
    )

    require(
        "Second user index contains expected pages",
        prepared.get("totalPages") == EXPECTED_PAGES
        and prepared.get("processedPages") == EXPECTED_PAGES
    )

    require(
        "Second user index contains expected chunks",
        prepared.get("totalChunks") == EXPECTED_CHUNKS
    )

    response = SECOND_SESSION.post(
        document_endpoint(document_id, "prepare"),
        timeout=(10, 60)
    )

    require(
        "Second user repeated preparation successful",
        response.status_code == 200
    )

    cached = response.json()

    require(
        "Second user can reuse own index cache",
        cached.get("cacheHit") is True
    )

    require(
        "Second user cached index metadata consistent",
        cached.get("documentId") == document_id
        and cached.get("totalChunks")
        == prepared.get("totalChunks")
        and cached.get("completedAt")
        == prepared.get("completedAt")
    )

    return {
        "coldPreparationTimeMs":
            prepared.get("preparationTimeMs"),

        "warmRequestTimeMs":
            cached.get("requestTimeMs"),

        "completedAt":
            prepared.get("completedAt")
    }


# ==========================================
# STEP 9: BOTH DOCUMENTS REMAIN VALID
# 8 CHECKS
# ==========================================

def verify_final_integrity(
    metadata,
    baseline,
    pdf_bytes
):

    heading("STEP 9 - FINAL DOCUMENT INTEGRITY")

    document_id = metadata["documentId"]

    owner_response = OWNER_SESSION.get(
        document_endpoint(document_id, "status"),
        timeout=(10, 60)
    )

    second_response = SECOND_SESSION.get(
        document_endpoint(document_id, "status"),
        timeout=(10, 60)
    )

    require(
        "Both users can access their own document status",
        owner_response.status_code == 200
        and second_response.status_code == 200
    )

    owner_status = owner_response.json()
    second_status = second_response.json()

    require(
        "Both independent indexes are READY",
        owner_status.get("ready") is True
        and second_status.get("ready") is True
    )

    require(
        "Both documents share the same content SHA-256 ID",
        owner_status.get("documentId")
        == second_status.get("documentId")
        == document_id
    )

    require(
        "Original owner index completion time unchanged",
        owner_status.get("completedAt")
        == baseline.get("completedAt")
    )

    require(
        "Original owner index metadata unchanged",
        owner_status == baseline
    )

    owner_preview = OWNER_SESSION.get(
        document_endpoint(document_id, "preview"),
        timeout=(10, 60)
    )

    second_preview = SECOND_SESSION.get(
        document_endpoint(document_id, "preview"),
        timeout=(10, 60)
    )

    require(
        "Both users can access their own PDF previews",
        owner_preview.status_code == 200
        and second_preview.status_code == 200
    )

    require(
        "Both PDF previews preserve original bytes",
        owner_preview.content
        == second_preview.content
        == pdf_bytes
    )

    require(
        "Both stored PDF SHA-256 hashes verified",
        sha256_bytes(owner_preview.content)
        == sha256_bytes(second_preview.content)
        == document_id
    )


# ==========================================
# STEP 10: SAVE SECURITY REPORT
# 4 CHECKS
# ==========================================

def save_report(
    metadata,
    second_email,
    upload_id,
    denial_results,
    index_metrics
):

    heading("STEP 10 - SAVE SECURITY REPORT")

    require(
        "All cross-user access attempts blocked",
        len(denial_results) == 6
        and all(denial_results.values())
    )

    require(
        "Independent index metrics available",
        type(
            index_metrics["coldPreparationTimeMs"]
        ) is int
        and type(
            index_metrics["warmRequestTimeMs"]
        ) is int
    )

    owner_key = sha256_bytes(
        metadata["email"].encode("utf-8")
    )

    second_owner_key = sha256_bytes(
        second_email.encode("utf-8")
    )

    report = {
        "documentId": metadata["documentId"],

        "crossUserApiIsolationVerified": True,

        "independentStorageBehaviorVerified": True,

        "independentIndexBehaviorVerified": True,

        "originalDocumentIntegrityVerified": True,

        "originalIndexIntegrityVerified": True,

        "databaseIsolationDirectlyVerified": False,

        "ownerKey": owner_key,

        "secondOwnerKey": second_owner_key,

        "secondTestAccountEmail": second_email,

        "secondUploadId": upload_id,

        "accessDenialResults": denial_results,

        "metrics": {
            "crossUserAccessCategoriesBlocked": 6,
            "expectedIndependentIndexes": 2,
            "secondUserColdPreparationTimeMs":
                index_metrics["coldPreparationTimeMs"],
            "secondUserWarmRequestTimeMs":
                index_metrics["warmRequestTimeMs"]
        }
    }

    REPORT_PATH.write_text(
        json.dumps(
            report,
            indent=4,
            ensure_ascii=False
        ),
        encoding="utf-8"
    )

    require(
        "Security test report saved",
        REPORT_PATH.is_file()
    )

    require(
        "Saved security report verified",
        read_json(REPORT_PATH) == report
    )

    print(
        json.dumps(
            report["metrics"],
            indent=4
        )
    )

    print(f"\nReport path: {REPORT_PATH}")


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

    print(
        f"{GREEN}Passed          : "
        f"{PASSED}{RESET}"
    )

    print(
        f"{RED}Failed          : "
        f"{FAILED}{RESET}"
    )

    print(
        f"Success rate    : "
        f"{success_rate:.2f}%"
    )

    print(
        f"Elapsed time    : "
        f"{elapsed:.2f} seconds"
    )

    if (
        completed
        and FAILED == 0
        and total == EXPECTED_CHECKS
    ):

        print(
            f"\n{GREEN}"
            "CROSS-USER DOCUMENT API SECURITY: PASS"
            f"{RESET}"
        )

        return True

    print(
        f"\n{RED}"
        "CROSS-USER DOCUMENT API SECURITY: "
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

    second_email = None

    try:

        heading(
            "DOCUMIND - PHASE 26.2.9 - TEST 10"
        )

        metadata = load_fixtures()

        document_id = metadata["documentId"]

        owner_token = login_owner(metadata)

        baseline, pdf_bytes = capture_owner_baseline(
            metadata
        )

        second_email = register_second_user(
            owner_token,
            metadata
        )

        denial_results = verify_cross_user_denial(
            document_id
        )

        verify_owner_after_attacks(
            document_id,
            baseline
        )

        upload_id = upload_for_second_user(
            metadata,
            pdf_bytes
        )

        index_metrics = verify_independent_index(
            document_id
        )

        verify_final_integrity(
            metadata,
            baseline,
            pdf_bytes
        )

        save_report(
            metadata,
            second_email,
            upload_id,
            denial_results,
            index_metrics
        )

        completed = True

    except RuntimeError as exception:

        if FAILED == 0:
            FAILED += 1

        print(
            f"\n{RED}Test stopped: "
            f"{exception}{RESET}"
        )

    except requests.exceptions.RequestException as exception:

        FAILED += 1

        print(
            f"\n{RED}[FAIL]{RESET} "
            f"HTTP error: {exception}"
        )

    except Exception as exception:

        FAILED += 1

        print(
            f"\n{RED}[FAIL]{RESET} "
            f"{type(exception).__name__}: {exception}"
        )

    finally:

        OWNER_SESSION.close()
        SECOND_SESSION.close()

        if second_email:

            print(
                f"\nCreated test account: {second_email}"
            )

            print(
                "Test account retained for "
                "database isolation verification."
            )

    return print_summary(completed)


if __name__ == "__main__":

    sys.exit(
        0 if main() else 1
    )