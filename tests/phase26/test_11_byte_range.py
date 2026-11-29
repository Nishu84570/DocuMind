import getpass
import hashlib
import json
import re
import sys
import time

from pathlib import Path

import requests


# ==========================================
# CONFIGURATION
# ==========================================

BASE_URL = "http://localhost:8080/api"

TEST_DIR = Path(__file__).resolve().parent

METADATA_PATH = (
    TEST_DIR / "rag_test_metadata.json"
)

SECURITY_REPORT_PATH = (
    TEST_DIR / "rag_cross_user_security_result.json"
)

REPORT_PATH = (
    TEST_DIR / "rag_byte_range_result.json"
)

TIMEOUT = (10, 60)

SESSION = requests.Session()

PASSED = 0
FAILED = 0

STARTED_AT = time.perf_counter()

GREEN = "\033[92m"
RED = "\033[91m"
CYAN = "\033[96m"
RESET = "\033[0m"

RANGE_RESULTS = []

# 5 fixtures
# 5 authentication
# 8 full preview
# 6 HEAD
# 10 valid ranges x 7 checks
# 8 invalid ranges x 3 checks
# 7 reconstruction
# 4 final integrity
# 3 report

EXPECTED_CHECKS = 132


# ==========================================
# UTILITIES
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


def preview_url(document_id):

    return (
        BASE_URL
        + f"/pdf/documents/{document_id}/preview"
    )


def status_url(document_id):

    return (
        BASE_URL
        + f"/pdf/documents/{document_id}/status"
    )


# ==========================================
# STEP 1: FIXTURES
# 5 CHECKS
# ==========================================

def load_fixtures():

    heading("STEP 1 - LOAD TEST FIXTURES")

    require(
        "Document metadata exists",
        METADATA_PATH.is_file()
    )

    require(
        "Previous security report exists",
        SECURITY_REPORT_PATH.is_file()
    )

    metadata = read_json(METADATA_PATH)

    security = read_json(
        SECURITY_REPORT_PATH
    )

    require(
        "Valid document SHA-256",
        bool(
            re.fullmatch(
                r"[a-f0-9]{64}",
                metadata["documentId"]
            )
        )
    )

    require(
        "Previous security report document matches",
        security["documentId"]
        == metadata["documentId"]
    )

    require(
        "Previous API security test verified",
        security.get(
            "crossUserApiIsolationVerified"
        ) is True
    )

    return metadata


# ==========================================
# STEP 2: AUTHENTICATION
# 5 CHECKS
# ==========================================

def authenticate(metadata):

    heading("STEP 2 - AUTHENTICATE OWNER")

    password = getpass.getpass(
        "Original DocuMind account password: "
    )

    response = SESSION.post(
        BASE_URL + "/auth/login",
        json={
            "email": metadata["email"],
            "password": password
        },
        timeout=TIMEOUT
    )

    require(
        "Owner login successful",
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

    require(
        "JWT structure valid",
        len(token.split(".")) == 3
    )

    SESSION.headers.update({
        "Authorization": f"Bearer {token}",
        "Accept-Encoding": "identity"
    })

    response = SESSION.get(
        BASE_URL + "/auth/me",
        timeout=TIMEOUT
    )

    require(
        "Owner profile accessible",
        response.status_code == 200
    )

    profile = response.json()

    require(
        "Owner identity verified",
        profile.get("authenticated") is True
        and profile.get("email", "").lower()
        == metadata["email"].lower()
    )


# ==========================================
# STEP 3: FULL PDF PREVIEW
# 8 CHECKS
# ==========================================

def capture_baseline(metadata):

    heading("STEP 3 - FULL PDF PREVIEW BASELINE")

    document_id = metadata["documentId"]

    started = time.perf_counter()

    response = SESSION.get(
        preview_url(document_id),
        timeout=TIMEOUT
    )

    elapsed_ms = (
        time.perf_counter() - started
    ) * 1000

    require(
        "Full preview returns HTTP 200",
        response.status_code == 200
    )

    require(
        "Content-Type is application/pdf",
        "application/pdf"
        in response.headers.get(
            "Content-Type", ""
        ).lower()
    )

    require(
        "Server advertises byte-range support",
        response.headers.get(
            "Accept-Ranges", ""
        ).lower() == "bytes"
    )

    pdf_bytes = response.content

    require(
        "Content-Length matches actual bytes",
        response.headers.get("Content-Length")
        == str(len(pdf_bytes))
    )

    require(
        "Full preview size matches metadata",
        len(pdf_bytes)
        == metadata["fileSizeBytes"]
    )

    require(
        "Valid PDF header",
        pdf_bytes.startswith(b"%PDF-")
    )

    require(
        "Full preview SHA-256 verified",
        sha256_bytes(pdf_bytes)
        == document_id
    )

    require(
        "Full preview is not a partial response",
        "Content-Range" not in response.headers
    )

    print(
        f"PDF size: {len(pdf_bytes)} bytes"
    )

    print(
        f"Full preview latency: "
        f"{elapsed_ms:.3f} ms"
    )

    return pdf_bytes, elapsed_ms


# ==========================================
# STEP 4: HEAD REQUEST
# 6 CHECKS
# ==========================================

def verify_head(document_id, file_size):

    heading("STEP 4 - HEAD REQUEST")

    response = SESSION.head(
        preview_url(document_id),
        timeout=TIMEOUT
    )

    require(
        "HEAD returns HTTP 200",
        response.status_code == 200
    )

    require(
        "HEAD returns no response body",
        len(response.content) == 0
    )

    require(
        "HEAD exposes correct file size",
        response.headers.get("Content-Length")
        == str(file_size)
    )

    require(
        "HEAD advertises byte-range support",
        response.headers.get(
            "Accept-Ranges", ""
        ).lower() == "bytes"
    )

    require(
        "HEAD content type is PDF",
        "application/pdf"
        in response.headers.get(
            "Content-Type", ""
        ).lower()
    )

    require(
        "HEAD response has no Content-Range",
        "Content-Range" not in response.headers
    )


# ==========================================
# STEP 5: VALID RANGE REQUEST
# 7 CHECKS PER RANGE
# ==========================================

def verify_range(
    document_id,
    pdf_bytes,
    range_header,
    expected_start,
    expected_end
):

    file_size = len(pdf_bytes)

    expected_bytes = pdf_bytes[
        expected_start:expected_end + 1
    ]

    started = time.perf_counter()

    response = SESSION.get(
        preview_url(document_id),
        headers={
            "Range": range_header
        },
        timeout=TIMEOUT
    )

    elapsed_ms = (
        time.perf_counter() - started
    ) * 1000

    prefix = f"[{range_header}]"

    require(
        f"{prefix} HTTP 206",
        response.status_code == 206
    )

    require(
        f"{prefix} Correct Content-Range",
        response.headers.get("Content-Range")
        == (
            f"bytes {expected_start}-"
            f"{expected_end}/{file_size}"
        )
    )

    require(
        f"{prefix} Correct Content-Length",
        response.headers.get("Content-Length")
        == str(len(expected_bytes))
    )

    require(
        f"{prefix} PDF content type",
        "application/pdf"
        in response.headers.get(
            "Content-Type", ""
        ).lower()
    )

    require(
        f"{prefix} Accept-Ranges supported",
        response.headers.get(
            "Accept-Ranges", ""
        ).lower() == "bytes"
    )

    require(
        f"{prefix} Exact byte count",
        len(response.content)
        == len(expected_bytes)
    )

    require(
        f"{prefix} Exact byte integrity",
        response.content == expected_bytes
    )

    RANGE_RESULTS.append({
        "range": range_header,
        "start": expected_start,
        "end": expected_end,
        "bytesReturned": len(response.content),
        "latencyMs": round(elapsed_ms, 3)
    })

    return response.content


def verify_valid_ranges(
    document_id,
    pdf_bytes
):

    heading("STEP 5 - VALID BYTE RANGES")

    size = len(pdf_bytes)

    cases = [
        (
            "bytes=0-0",
            0,
            0
        ),
        (
            "bytes=0-99",
            0,
            99
        ),
        (
            "bytes=100-199",
            100,
            199
        ),
        (
            "bytes=0-499",
            0,
            499
        ),
        (
            "bytes=500-999",
            500,
            999
        ),
        (
            "bytes=1000-",
            1000,
            size - 1
        ),
        (
            "bytes=-100",
            size - 100,
            size - 1
        ),
        (
            "bytes=-250",
            size - 250,
            size - 1
        ),
        (
            f"bytes={size - 1}-{size - 1}",
            size - 1,
            size - 1
        ),
        (
            f"bytes=0-{size - 1}",
            0,
            size - 1
        )
    ]

    for header, start, end in cases:

        verify_range(
            document_id,
            pdf_bytes,
            header,
            start,
            end
        )


# ==========================================
# STEP 6: INVALID BYTE RANGES
# 8 CASES x 3 CHECKS
# ==========================================

def verify_invalid_ranges(
    document_id,
    file_size
):

    heading("STEP 6 - INVALID BYTE RANGES")

    cases = [
        f"bytes={file_size}-",
        f"bytes={file_size + 100}-",
        "bytes=500-100",
        "bytes=abc-def",
        "bytes=",
        "items=0-99",
        "bytes=0-99,200-299",
        "bytes=" + ("9" * 300) + "-"
    ]

    for header in cases:

        response = SESSION.get(
            preview_url(document_id),
            headers={
                "Range": header
            },
            timeout=TIMEOUT
        )

        display = header[:60]

        require(
            f"[{display}] HTTP 416",
            response.status_code == 416
        )

        require(
            f"[{display}] Correct unsatisfied range",
            response.headers.get("Content-Range")
            == f"bytes */{file_size}"
        )

        require(
            f"[{display}] No PDF body returned",
            len(response.content) == 0
        )


# ==========================================
# STEP 7: RECONSTRUCT COMPLETE PDF
# 7 CHECKS
# ==========================================

def reconstruct_pdf(
    document_id,
    pdf_bytes
):

    heading("STEP 7 - RECONSTRUCT PDF FROM RANGES")

    file_size = len(pdf_bytes)

    segment_size = 512

    reconstructed = bytearray()

    responses_valid = True

    ranges_valid = True

    segments = 0

    started = time.perf_counter()

    for start in range(
        0,
        file_size,
        segment_size
    ):

        end = min(
            start + segment_size - 1,
            file_size - 1
        )

        response = SESSION.get(
            preview_url(document_id),
            headers={
                "Range": f"bytes={start}-{end}"
            },
            timeout=TIMEOUT
        )

        responses_valid = (
            responses_valid
            and response.status_code == 206
        )

        ranges_valid = (
            ranges_valid
            and response.headers.get(
                "Content-Range"
            ) == f"bytes {start}-{end}/{file_size}"
            and len(response.content)
            == end - start + 1
        )

        reconstructed.extend(
            response.content
        )

        segments += 1

        print(
            f"Segment {segments}: "
            f"{start}-{end}, "
            f"{len(response.content)} bytes"
        )

    elapsed_ms = (
        time.perf_counter() - started
    ) * 1000

    reconstructed = bytes(reconstructed)

    require(
        "All reconstruction requests return 206",
        responses_valid
    )

    require(
        "All reconstruction ranges are correct",
        ranges_valid
    )

    require(
        "Expected segment count",
        segments
        == (
            file_size + segment_size - 1
        ) // segment_size
    )

    require(
        "Reconstructed PDF size matches",
        len(reconstructed) == file_size
    )

    require(
        "Reconstructed PDF header valid",
        reconstructed.startswith(b"%PDF-")
    )

    require(
        "Reconstructed PDF bytes exactly match",
        reconstructed == pdf_bytes
    )

    require(
        "Reconstructed PDF SHA-256 matches",
        sha256_bytes(reconstructed)
        == document_id
    )

    return {
        "segments": segments,
        "segmentSizeBytes": segment_size,
        "reconstructedBytes": len(reconstructed),
        "reconstructionTimeMs": round(
            elapsed_ms,
            3
        )
    }


# ==========================================
# STEP 8: FINAL DOCUMENT INTEGRITY
# 4 CHECKS
# ==========================================

def verify_final_integrity(
    document_id,
    pdf_bytes
):

    heading("STEP 8 - FINAL DOCUMENT INTEGRITY")

    response = SESSION.get(
        status_url(document_id),
        timeout=TIMEOUT
    )

    require(
        "Original document status accessible",
        response.status_code == 200
    )

    status = response.json()

    require(
        "Original index remains READY",
        status.get("ready") is True
        and status.get("status") == "READY"
        and status.get("totalPages") == 4
        and status.get("totalChunks") == 4
    )

    response = SESSION.get(
        preview_url(document_id),
        timeout=TIMEOUT
    )

    require(
        "Full preview remains accessible",
        response.status_code == 200
    )

    require(
        "Original stored PDF remains unchanged",
        response.content == pdf_bytes
        and sha256_bytes(response.content)
        == document_id
    )


# ==========================================
# STEP 9: SAVE REPORT
# 3 CHECKS
# ==========================================

def save_report(
    metadata,
    full_preview_ms,
    reconstruction
):

    heading("STEP 9 - SAVE TEST REPORT")

    require(
        "All ten valid range cases verified",
        len(RANGE_RESULTS) == 10
    )

    latencies = [
        result["latencyMs"]
        for result in RANGE_RESULTS
    ]

    report = {
        "documentId": metadata["documentId"],

        "byteRangeIntegrityVerified": True,

        "headRequestVerified": True,

        "invalidRangeHandlingVerified": True,

        "pdfReconstructionVerified": True,

        "originalDocumentIntegrityVerified": True,

        "metrics": {
            "fileSizeBytes":
                metadata["fileSizeBytes"],

            "validRangeCases": 10,

            "invalidRangeCases": 8,

            "fullPreviewTimeMs":
                round(full_preview_ms, 3),

            "averageRangeLatencyMs":
                round(
                    sum(latencies) / len(latencies),
                    3
                ),

            "minimumRangeLatencyMs":
                min(latencies),

            "maximumRangeLatencyMs":
                max(latencies),

            "reconstruction":
                reconstruction
        },

        "rangeResults": RANGE_RESULTS
    }

    REPORT_PATH.write_text(
        json.dumps(
            report,
            indent=4
        ),
        encoding="utf-8"
    )

    require(
        "Byte-range report saved",
        REPORT_PATH.is_file()
    )

    require(
        "Saved report verified",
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
# FINAL SUMMARY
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
    print(f"Passed          : {PASSED}")
    print(f"Failed          : {FAILED}")
    print(f"Success rate    : {success_rate:.2f}%")
    print(f"Elapsed time    : {elapsed:.2f} seconds")

    success = (
        completed
        and FAILED == 0
        and total == EXPECTED_CHECKS
    )

    if success:

        print(
            f"\n{GREEN}"
            "PDF BYTE-RANGE INTEGRITY: PASS"
            f"{RESET}"
        )

    else:

        print(
            f"\n{RED}"
            "PDF BYTE-RANGE INTEGRITY: "
            "FAILED OR INCOMPLETE"
            f"{RESET}"
        )

    return success


# ==========================================
# MAIN
# ==========================================

def main():

    global FAILED

    completed = False

    try:

        heading(
            "DOCUMIND - PHASE 26.2.10 - TEST 11"
        )

        metadata = load_fixtures()

        document_id = metadata["documentId"]

        authenticate(metadata)

        pdf_bytes, full_preview_ms = (
            capture_baseline(metadata)
        )

        verify_head(
            document_id,
            len(pdf_bytes)
        )

        verify_valid_ranges(
            document_id,
            pdf_bytes
        )

        verify_invalid_ranges(
            document_id,
            len(pdf_bytes)
        )

        reconstruction = reconstruct_pdf(
            document_id,
            pdf_bytes
        )

        verify_final_integrity(
            document_id,
            pdf_bytes
        )

        save_report(
            metadata,
            full_preview_ms,
            reconstruction
        )

        completed = True

    except Exception as exception:

        if FAILED == 0:
            FAILED += 1

        print(
            f"\n{RED}"
            f"{type(exception).__name__}: "
            f"{exception}"
            f"{RESET}"
        )

    finally:

        SESSION.close()

    return print_summary(completed)


if __name__ == "__main__":

    sys.exit(
        0 if main() else 1
    )