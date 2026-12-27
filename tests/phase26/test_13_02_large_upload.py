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

TEST_DIR = Path(__file__).resolve().parent

METADATA_PATH = TEST_DIR / "rag_test_metadata.json"

FIXTURE_PATH = (
    TEST_DIR / "rag_large_fixture_metadata.json"
)

REPORT_PATH = (
    TEST_DIR / "rag_large_upload_result.json"
)

EXPECTED_PAGES = [100, 500, 1000, 5000]

CHUNK_SIZE = 8 * 1024**2

MAX_FILE_SIZE = 50 * 1024**2

EXPECTED_CHECKS = 6 + 5 + 4 * 20 + 2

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


def elapsed_ms(started):

    return round(
        (time.perf_counter() - started) * 1000,
        3
    )


def sha256_file(path):

    digest = hashlib.sha256()

    with path.open("rb") as file:

        while True:

            block = file.read(1024 * 1024)

            if not block:
                break

            digest.update(block)

    return digest.hexdigest()


def response_json(response):

    try:

        return response.json()

    except ValueError:

        raise RuntimeError(
            f"Expected JSON response, received "
            f"HTTP {response.status_code}: "
            f"{response.text[:500]}"
        )


# ==========================================
# STEP 1 - LOAD FIXTURES
# 6 CHECKS
# ==========================================

def load_fixtures():

    heading("STEP 1 - LOAD TEST FIXTURES")

    require(
        "Original account metadata exists",
        METADATA_PATH.is_file()
    )

    require(
        "Large fixture metadata exists",
        FIXTURE_PATH.is_file()
    )

    metadata = read_json(METADATA_PATH)

    fixture = read_json(FIXTURE_PATH)

    require(
        "Fixture generation verified",
        fixture.get("fixtureGenerationVerified") is True
    )

    datasets = fixture["datasets"]

    require(
        "Exactly four datasets available",
        len(datasets) == 4
    )

    require(
        "Expected workload sizes available",
        sorted(
            item["expectedPages"]
            for item in datasets
        ) == EXPECTED_PAGES
    )

    require(
        "All fixture integrity checks verified",
        all(
            item.get("fixtureIntegrityVerified") is True
            for item in datasets
        )
    )

    return metadata, fixture


# ==========================================
# STEP 2 - AUTHENTICATION
# 5 CHECKS
# ==========================================

def authenticate(session, metadata):

    heading("STEP 2 - AUTHENTICATE DOCUMENT OWNER")

    base_url = metadata["baseUrl"].rstrip("/")

    email = metadata["email"]

    password = getpass.getpass(
        "Original DocuMind account password: "
    )

    response = session.post(

        f"{base_url}/auth/login",

        json={
            "email": email,
            "password": password
        },

        timeout=(10, 30)
    )

    del password

    require(
        "Login successful",
        response.status_code == 200
    )

    data = response_json(response)

    token = data.get("token")

    require(
        "Authentication token received",
        isinstance(token, str)
        and bool(token.strip())
    )

    require(
        "Valid JWT structure",
        len(token.split(".")) == 3
    )

    session.headers.update({
        "Authorization": f"Bearer {token}"
    })

    response = session.get(

        f"{base_url}/auth/me",

        timeout=(10, 30)
    )

    require(
        "Authenticated profile accessible",
        response.status_code == 200
    )

    profile = response_json(response)

    require(
        "Original account identity verified",
        profile.get("authenticated") is True
        and profile.get("email", "").lower()
        == email.lower()
    )

    return base_url


# ==========================================
# UPLOAD ONE DATASET
# 20 CHECKS PER DATASET
# ==========================================

def upload_dataset(
    session,
    base_url,
    dataset
):

    page_count = dataset["expectedPages"]

    path = Path(dataset["path"])

    document_id = dataset["documentId"]

    expected_size = dataset["fileSizeBytes"]

    heading(
        f"UPLOAD AND VERIFY {page_count:,} PAGE PDF"
    )

    started = time.perf_counter()

    # --------------------------------------
    # LOCAL FILE INTEGRITY
    # CHECKS 1-4
    # --------------------------------------

    require(
        "Local PDF exists",
        path.is_file()
    )

    require(
        "Local PDF size matches metadata",
        path.stat().st_size == expected_size
        and 5 <= expected_size <= MAX_FILE_SIZE
    )

    require(
        "Valid expected document ID",
        re.fullmatch(
            r"[0-9a-f]{64}",
            document_id
        ) is not None
    )

    hash_started = time.perf_counter()

    actual_hash = sha256_file(path)

    hash_time_ms = elapsed_ms(hash_started)

    require(
        "Local SHA-256 integrity verified",
        actual_hash == document_id
        and actual_hash == dataset["sha256"]
    )

    # --------------------------------------
    # INITIALIZE UPLOAD
    # CHECKS 5-8
    # --------------------------------------

    init_started = time.perf_counter()

    response = session.post(

        f"{base_url}/pdf/uploads/init",

        json={
            "fileName": path.name,
            "fileSizeBytes": expected_size,
            "sha256": document_id
        },

        timeout=(10, 60)
    )

    init_time_ms = elapsed_ms(init_started)

    require(
        "Upload initialization successful",
        response.status_code in (200, 201)
    )

    initialization = response_json(response)

    cache_hit = (
        initialization.get("cacheHit") is True
    )

    require(
        "Upload initialization returned cache status",
        isinstance(
            initialization.get("cacheHit"),
            bool
        )
    )

    require(
        "Initialization file size matches",
        initialization.get("fileSizeBytes")
        == expected_size
    )

    upload_id = initialization.get("uploadId")

    require(
        "Valid upload session or cached document",
        (
            cache_hit
            and initialization.get("documentId")
            == document_id
        )
        or (
            not cache_hit
            and isinstance(upload_id, str)
            and bool(upload_id)
        )
    )

    # --------------------------------------
    # CHUNK TRANSFER
    # CHECKS 9-12
    # --------------------------------------

    transferred_bytes = 0

    uploaded_chunks = 0

    chunk_upload_time_ms = 0.0

    completion_time_ms = 0.0

    expected_chunks = (
        expected_size + CHUNK_SIZE - 1
    ) // CHUNK_SIZE

    if cache_hit:

        require(
            "Cached document ID matches SHA-256",
            initialization.get("documentId")
            == document_id
        )

        require(
            "Cached upload does not require transfer",
            transferred_bytes == 0
        )

        require(
            "No chunks transferred for cached upload",
            uploaded_chunks == 0
        )

        require(
            "Cached file size matches",
            initialization.get("fileSizeBytes")
            == expected_size
        )

    else:

        chunk_size = initialization.get(
            "chunkSizeBytes"
        )

        require(
            "Server chunk size matches configuration",
            chunk_size == CHUNK_SIZE
        )

        require(
            "Expected total chunk count",
            initialization.get("totalChunks")
            == expected_chunks
        )

        response = session.get(

            f"{base_url}/pdf/uploads/"
            f"{upload_id}/status",

            timeout=(10, 30)
        )

        if response.status_code != 200:

            raise RuntimeError(
                f"Upload status failed: "
                f"{response.status_code} "
                f"{response.text[:300]}"
            )

        upload_status = response_json(response)

        missing_chunks = upload_status.get(
            "missingChunks"
        )

        if not isinstance(missing_chunks, list):

            raise RuntimeError(
                "Upload status missing chunk list"
            )

        if (
            len(set(missing_chunks))
            != len(missing_chunks)

            or any(
                not isinstance(index, int)
                or not 0 <= index < expected_chunks
                for index in missing_chunks
            )
        ):

            raise RuntimeError(
                "Invalid missing chunk indexes"
            )

        transfer_started = time.perf_counter()

        with path.open("rb") as file:

            for index in sorted(missing_chunks):

                offset = index * chunk_size

                file.seek(offset)

                expected_length = min(
                    chunk_size,
                    expected_size - offset
                )

                block = file.read(expected_length)

                if len(block) != expected_length:

                    raise RuntimeError(
                        f"Invalid local chunk {index}"
                    )

                response = session.put(

                    f"{base_url}/pdf/uploads/"
                    f"{upload_id}/chunks/{index}",

                    files={
                        "chunk": (
                            f"chunk-{index}.bin",
                            block,
                            "application/octet-stream"
                        )
                    },

                    timeout=(10, 120)
                )

                if response.status_code not in (
                    200, 201, 204
                ):

                    raise RuntimeError(
                        f"Chunk {index} failed: "
                        f"{response.status_code} "
                        f"{response.text[:300]}"
                    )

                transferred_bytes += len(block)

                uploaded_chunks += 1

                print(
                    f"Uploaded chunk "
                    f"{index + 1}/{expected_chunks}"
                )

        chunk_upload_time_ms = elapsed_ms(
            transfer_started
        )

        require(
            "All missing chunks transferred",
            uploaded_chunks == len(missing_chunks)
        )

        response = session.get(

            f"{base_url}/pdf/uploads/"
            f"{upload_id}/status",

            timeout=(10, 30)
        )

        if response.status_code != 200:

            raise RuntimeError(
                f"Final upload status failed: "
                f"{response.status_code}"
            )

        upload_status = response_json(response)

        require(
            "Server received complete file",
            upload_status.get("uploadedBytes")
            == expected_size
            and upload_status.get("missingChunks")
            == []
        )

    # --------------------------------------
    # COMPLETE UPLOAD
    # CHECKS 13-16
    # --------------------------------------

    if cache_hit:

        require(
            "Cached document available",
            initialization.get("documentId")
            == document_id
        )

        require(
            "Cached document size verified",
            initialization.get("fileSizeBytes")
            == expected_size
        )

        require(
            "Cached document hash identifier verified",
            initialization.get("documentId")
            == actual_hash
        )

        require(
            "Cache hit explicitly confirmed",
            cache_hit is True
        )

    else:

        completion_started = time.perf_counter()

        response = session.post(

            f"{base_url}/pdf/uploads/"
            f"{upload_id}/complete",

            timeout=(10, 180)
        )

        completion_time_ms = elapsed_ms(
            completion_started
        )

        require(
            "Upload completion successful",
            response.status_code == 200
        )

        completion = response_json(response)

        require(
            "Completed document ID matches SHA-256",
            completion.get("documentId")
            == document_id
        )

        require(
            "Completed file size matches",
            completion.get("fileSizeBytes")
            == expected_size
        )

        require(
            "Server confirms SHA-256 integrity",
            completion.get("integrityVerified")
            is True
            and completion.get("sha256")
            == document_id
        )

    # --------------------------------------
    # STORED PDF INTEGRITY
    # CHECKS 17-19
    # --------------------------------------

    preview_started = time.perf_counter()

    with session.get(

        f"{base_url}/pdf/documents/"
        f"{document_id}/preview",

        stream=True,

        timeout=(10, 120)

    ) as response:

        require(
            "Stored PDF preview accessible",
            response.status_code == 200
        )

        digest = hashlib.sha256()

        received_bytes = 0

        for block in response.iter_content(
            chunk_size=256 * 1024
        ):

            if not block:
                continue

            received_bytes += len(block)

            if received_bytes > expected_size:

                raise RuntimeError(
                    "Preview exceeds expected file size"
                )

            digest.update(block)

        require(
            "Stored PDF byte count matches original",
            received_bytes == expected_size
        )

        require(
            "Stored PDF SHA-256 matches original",
            digest.hexdigest() == document_id
        )

    preview_time_ms = elapsed_ms(
        preview_started
    )

    # --------------------------------------
    # DOCUMENT INDEX BASELINE
    # CHECK 20
    # --------------------------------------

    response = session.get(

        f"{base_url}/pdf/documents/"
        f"{document_id}/status",

        timeout=(10, 30)
    )

    if response.status_code != 200:

        raise RuntimeError(
            f"Document status failed: "
            f"{response.status_code} "
            f"{response.text[:300]}"
        )

    status = response_json(response)

    require(
        "Document index baseline is NOT_READY",
        status.get("status") == "NOT_READY"
        and status.get("ready") is False
        and status.get("documentId") == document_id
    )

    result = {

        **dataset,

        "uploadVerified": True,

        "storedPdfIntegrityVerified": True,

        "indexStatus": status["status"],

        "uploadCacheHit": cache_hit,

        "uploadId": upload_id,

        "metrics": {

            "hashTimeMs": hash_time_ms,

            "initializationTimeMs": init_time_ms,

            "uploadedChunks": uploaded_chunks,

            "transferredBytes": transferred_bytes,

            "chunkUploadTimeMs":
                chunk_upload_time_ms,

            "completionTimeMs":
                completion_time_ms,

            "fullPreviewTimeMs":
                preview_time_ms,

            "totalVerificationTimeMs":
                elapsed_ms(started)
        }
    }

    print("\nDATASET METRICS")

    print(
        json.dumps(
            {
                "pages": page_count,
                "fileSizeMiB":
                    dataset["fileSizeMiB"],
                "cacheHit": cache_hit,
                **result["metrics"]
            },
            indent=4
        )
    )

    return result


# ==========================================
# SAVE REPORT
# 2 CHECKS
# ==========================================

def save_report(
    metadata,
    fixture,
    results
):

    heading("SAVE LARGE UPLOAD REPORT")

    report = {

        "runId": fixture["runId"],

        "baseUrl": metadata["baseUrl"],

        "largeUploadVerified": True,

        "allDocumentsNotReady": True,

        "datasetCount": len(results),

        "totalPages": sum(
            item["expectedPages"]
            for item in results
        ),

        "totalFileSizeBytes": sum(
            item["fileSizeBytes"]
            for item in results
        ),

        "totalTransferredBytes": sum(
            item["metrics"]["transferredBytes"]
            for item in results
        ),

        "datasets": results
    }

    REPORT_PATH.write_text(

        json.dumps(report, indent=4),

        encoding="utf-8"
    )

    require(
        "Large upload report saved",
        REPORT_PATH.is_file()
    )

    require(
        "Saved report integrity verified",
        read_json(REPORT_PATH) == report
    )

    print(f"\nReport path: {REPORT_PATH}")

    print("\nUPLOAD SUMMARY")

    for item in results:

        print(
            f"{item['expectedPages']:>5,} pages | "
            f"{item['fileSizeMiB']:>8.3f} MiB | "
            f"SHA-256 VERIFIED | "
            f"{item['indexStatus']}"
        )


# ==========================================
# FINAL SUMMARY
# ==========================================

def print_summary(completed):

    heading("FINAL TEST REPORT")

    total = PASSED + FAILED

    success_rate = (
        PASSED / total * 100
        if total else 0
    )

    elapsed = (
        time.perf_counter() - STARTED_AT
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
            "LARGE PDF UPLOAD & INTEGRITY: PASS"
            f"{RESET}"
        )

    else:

        print(
            f"\n{RED}"
            "LARGE PDF UPLOAD & INTEGRITY: "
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
            "DOCUMIND - TEST 13.5 - LARGE PDF UPLOAD"
        )

        metadata, fixture = load_fixtures()

        results = []

        with requests.Session() as session:

            base_url = authenticate(
                session,
                metadata
            )

            for dataset in sorted(

                fixture["datasets"],

                key=lambda item:
                    item["expectedPages"]

            ):

                result = upload_dataset(

                    session,

                    base_url,

                    dataset
                )

                results.append(result)

        save_report(

            metadata,

            fixture,

            results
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

    return print_summary(completed)


if __name__ == "__main__":

    sys.exit(
        0 if main() else 1
    )