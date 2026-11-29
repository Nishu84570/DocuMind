import getpass
import hashlib
import json
import statistics
import subprocess
import sys
import time
from pathlib import Path

import requests

# Reuse the read-only database snapshot implementation
# from the successfully completed Test 06A.
from test_06a_cache_performance import (
    database_snapshot,
    postgres_driver
)


# ==========================================
# CONFIGURATION
# ==========================================

BASE_URL = "http://localhost:8080/api"

TEST_DIR = Path(__file__).resolve().parent

METADATA_PATH = (
    TEST_DIR / "rag_test_metadata.json"
)

PREPARATION_PATH = (
    TEST_DIR / "rag_preparation_result.json"
)

DATABASE_REPORT_PATH = (
    TEST_DIR / "rag_database_integrity_result.json"
)

CACHE_REPORT_PATH = (
    TEST_DIR / "rag_cache_performance_result.json"
)

REPORT_PATH = (
    TEST_DIR / "rag_persistent_cache_result.json"
)

PREVIOUS_PID = 6984

EXPECTED_CURRENT_PID = 11476

EXPECTED_DATABASE = "documind_db"

CACHE_REQUESTS = 5

EXPECTED_CHECKS = 60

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


def read_json(path):

    return json.loads(
        path.read_text(encoding="utf-8")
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
            f"       Error: {response.text[:2000]}"
        )

    return response, elapsed


# ==========================================
# STEP 1: VERIFY JVM RESTART
# 4 CHECKS
# ==========================================

def get_backend_pids():

    command = (
        "Get-NetTCPConnection "
        "-LocalPort 8080 "
        "-State Listen "
        "-ErrorAction SilentlyContinue | "
        "Select-Object -ExpandProperty "
        "OwningProcess -Unique"
    )

    result = subprocess.run(
        [
            "powershell.exe",
            "-NoProfile",
            "-Command",
            command
        ],
        capture_output=True,
        text=True,
        timeout=20,
        check=True
    )

    return {
        int(line.strip())
        for line in result.stdout.splitlines()
        if line.strip().isdigit()
    }


def verify_restart():

    heading("STEP 1 - VERIFY JVM RESTART")

    pids = get_backend_pids()

    require(
        "Backend is listening on port 8080",
        len(pids) > 0
    )

    require(
        "Exactly one backend listener process",
        len(pids) == 1
    )

    current_pid = next(iter(pids))

    require(
        "Backend PID changed after restart",
        current_pid != PREVIOUS_PID
    )

    require(
        "Current PID matches restarted JVM",
        current_pid == EXPECTED_CURRENT_PID
    )

    print(f"Previous JVM PID: {PREVIOUS_PID}")
    print(f"Current JVM PID : {current_pid}")

    return current_pid


# ==========================================
# STEP 2: LOAD PREVIOUS TEST RESULTS
# 8 CHECKS
# ==========================================

def load_fixtures():

    heading("STEP 2 - LOAD PREVIOUS TEST RESULTS")

    require(
        "Document metadata exists",
        METADATA_PATH.is_file()
    )

    require(
        "Original preparation report exists",
        PREPARATION_PATH.is_file()
    )

    require(
        "Database integrity report exists",
        DATABASE_REPORT_PATH.is_file()
    )

    require(
        "Cache performance report exists",
        CACHE_REPORT_PATH.is_file()
    )

    metadata = read_json(METADATA_PATH)

    preparation = read_json(PREPARATION_PATH)

    database_report = read_json(
        DATABASE_REPORT_PATH
    )

    cache_report = read_json(CACHE_REPORT_PATH)

    require(
        "All report document IDs match",
        metadata["documentId"]
        == preparation["documentId"]
        == database_report["documentId"]
        == cache_report["documentId"]
    )

    require(
        "Original preparation was READY",
        preparation["preparation"]["status"]
        == "READY"
        and preparation["preparation"]["cacheHit"]
        is False
    )

    require(
        "Previous database index ID matches",
        database_report["indexId"]
        == cache_report["indexId"]
    )

    require(
        "Previous cache benchmark successful",
        cache_report["databaseUnchanged"] is True
        and cache_report["metrics"]["cacheHits"] == 10
        and cache_report["metrics"]["cacheHitRate"]
        == 100.0
    )

    return (
        metadata,
        preparation,
        database_report,
        cache_report
    )


# ==========================================
# STEP 3: AUTHENTICATION
# 4 CHECKS
# ==========================================

def login(metadata):

    heading("STEP 3 - AUTHENTICATION")

    email = metadata["email"]

    password = getpass.getpass(
        "DocuMind password: "
    )

    response, _ = request(
        "POST",
        "/auth/login",
        json={
            "email": email,
            "password": password
        }
    )

    require(
        "Login successful after restart",
        response.status_code == 200
    )

    data = response.json()

    token = (
        data.get("token")
        or data.get("accessToken")
    )

    require(
        "New JWT received",
        isinstance(token, str)
        and bool(token)
    )

    SESSION.headers.update({
        "Authorization": f"Bearer {token}"
    })

    response, _ = request(
        "GET",
        "/auth/me"
    )

    require(
        "Authenticated user endpoint accessible",
        response.status_code == 200
    )

    profile = response.json()

    require(
        "Authenticated identity matches",
        profile.get("authenticated") is True
        and str(
            profile.get("email", "")
        ).lower() == email.lower()
    )


# ==========================================
# STEP 4: VERIFY READY BEFORE PREPARATION
# 5 CHECKS
# ==========================================

def verify_ready(
    metadata,
    preparation
):

    heading(
        "STEP 4 - VERIFY READY BEFORE PREPARATION"
    )

    document_id = metadata["documentId"]

    baseline = preparation["finalStatus"]

    response, _ = request(
        "GET",
        f"/pdf/documents/{document_id}/status"
    )

    require(
        "Document status accessible after restart",
        response.status_code == 200
    )

    data = response.json()

    print(json.dumps(data, indent=4))

    require(
        "Original document ID preserved",
        data.get("documentId") == document_id
    )

    require(
        "Document remains READY without preparation",
        data.get("status") == "READY"
        and data.get("ready") is True
    )

    require(
        "Original page and chunk metadata preserved",
        all(
            data.get(field) == baseline[field]
            for field in [
                "schemaVersion",
                "fileSizeBytes",
                "totalPages",
                "processedPages",
                "totalChunks",
                "indexedCharacters"
            ]
        )
    )

    require(
        "Original preparation timestamp preserved",
        data.get("completedAt")
        == baseline["completedAt"]
        and data.get("preparationTimeMs")
        == baseline["preparationTimeMs"]
    )


# ==========================================
# STEP 5: DATABASE PERSISTENCE
# 7 CHECKS
# ==========================================

def verify_database(
    metadata,
    preparation,
    database_report
):

    heading("STEP 5 - DATABASE PERSISTENCE")

    require(
        "PostgreSQL Python driver available",
        postgres_driver is not None
    )

    password = getpass.getpass(
        "PostgreSQL password: "
    )

    snapshot = database_snapshot(
        password,
        metadata["documentId"],
        database_report["indexId"]
    )

    require(
        "Connected to documind_db",
        snapshot["database"] == EXPECTED_DATABASE
    )

    require(
        "Exactly one persistent document index",
        len(snapshot["indexes"]) == 1
    )

    index = snapshot["indexes"][0]

    require(
        "Original database index ID preserved",
        index["id"] == database_report["indexId"]
    )

    require(
        "Persistent database index remains READY",
        index["status"] == "READY"
        and index["total_pages"] == 4
        and index["processed_pages"] == 4
        and index["preparation_time_ms"]
        == preparation["preparation"][
            "preparationTimeMs"
        ]
    )

    require(
        "All four original chunks persisted",
        len(snapshot["chunks"]) == 4
    )

    require(
        "Original chunk identities and content preserved",
        [
            (
                chunk["chunk_id"],
                chunk["chunk_index"],
                chunk["page_number"],
                chunk["character_count"],
                chunk["content_sha256"]
            )
            for chunk in snapshot["chunks"]
        ]
        ==
        [
            (
                chunk["chunkId"],
                chunk["chunkIndex"],
                chunk["pageNumber"],
                chunk["characterCount"],
                chunk["contentSha256"]
            )
            for chunk in database_report["chunks"]
        ]
    )

    return password, snapshot


# ==========================================
# STEP 6: POST-RESTART CACHE REQUESTS
# 5 CHECKS PER REQUEST = 25 CHECKS
# ==========================================

def verify_cache(
    metadata,
    preparation
):

    heading("STEP 6 - POST-RESTART CACHE REQUESTS")

    document_id = metadata["documentId"]

    baseline = preparation["preparation"]

    stable_fields = [
        "schemaVersion",
        "fileSizeBytes",
        "totalPages",
        "processedPages",
        "pagesWithText",
        "pagesWithoutText",
        "extractedCharacters",
        "indexedCharacters",
        "totalChunks",
        "preparationTimeMs",
        "completedAt"
    ]

    results = []

    for number in range(
        1,
        CACHE_REQUESTS + 1
    ):

        print(
            f"\nPost-restart request "
            f"{number}/{CACHE_REQUESTS}"
        )

        response, elapsed = request(
            "POST",
            f"/pdf/documents/{document_id}/prepare"
        )

        require(
            f"Request {number}: HTTP 200",
            response.status_code == 200
        )

        data = response.json()

        require(
            f"Request {number}: Correct READY document",
            data.get("documentId") == document_id
            and data.get("status") == "READY"
        )

        require(
            f"Request {number}: Persistent cache hit",
            data.get("cacheHit") is True
        )

        require(
            f"Request {number}: Original metadata preserved",
            all(
                field in data
                and data[field] == baseline[field]
                for field in stable_fields
            )
        )

        server_time = data.get("requestTimeMs")

        require(
            f"Request {number}: Valid server latency",
            isinstance(server_time, int)
            and server_time >= 0
        )

        results.append({
            "request": number,
            "cacheHit": True,
            "httpTimeMs": round(elapsed, 3),
            "serverTimeMs": server_time
        })

        time.sleep(0.1)

    return results


# ==========================================
# STEP 7: VERIFY DATABASE UNCHANGED
# 4 CHECKS
# ==========================================

def verify_unchanged(
    metadata,
    database_report,
    password,
    before
):

    heading("STEP 7 - VERIFY DATABASE UNCHANGED")

    after = database_snapshot(
        password,
        metadata["documentId"],
        database_report["indexId"]
    )

    require(
        "No duplicate index or chunk records",
        len(after["indexes"]) == 1
        and len(after["chunks"]) == 4
    )

    require(
        "Document index row unchanged",
        before["indexes"] == after["indexes"]
    )

    require(
        "All document chunk rows unchanged",
        before["chunks"] == after["chunks"]
    )

    require(
        "Complete database snapshot unchanged",
        before == after
    )


# ==========================================
# STEP 8: PERFORMANCE AND REPORT
# 3 CHECKS
# ==========================================

def save_report(
    metadata,
    database_report,
    cache_report,
    current_pid,
    results
):

    heading("STEP 8 - PERFORMANCE AND REPORT")

    require(
        "All post-restart requests were cache hits",
        len(results) == CACHE_REQUESTS
        and all(
            result["cacheHit"] is True
            for result in results
        )
    )

    http_times = [
        result["httpTimeMs"]
        for result in results
    ]

    server_times = [
        result["serverTimeMs"]
        for result in results
    ]

    previous_metrics = cache_report["metrics"]

    metrics = {
        "requests": CACHE_REQUESTS,

        "cacheHits": CACHE_REQUESTS,

        "cacheHitRate": 100.0,

        "coldServerTimeMs":
            previous_metrics["coldServerTimeMs"],

        "beforeRestartAverageServerTimeMs":
            previous_metrics[
                "averageWarmServerTimeMs"
            ],

        "afterRestartAverageServerTimeMs":
            round(
                statistics.mean(server_times),
                3
            ),

        "firstRequestServerTimeMs":
            server_times[0],

        "firstRequestHttpTimeMs":
            http_times[0],

        "averageHttpTimeMs":
            round(
                statistics.mean(http_times),
                3
            ),

        "medianHttpTimeMs":
            round(
                statistics.median(http_times),
                3
            ),

        "minimumHttpTimeMs":
            min(http_times),

        "maximumHttpTimeMs":
            max(http_times)
    }

    report = {
        "documentId": metadata["documentId"],

        "indexId": database_report["indexId"],

        "previousJvmPid": PREVIOUS_PID,

        "currentJvmPid": current_pid,

        "restartVerified": True,

        "persistentCacheVerified": True,

        "databaseUnchanged": True,

        "metrics": metrics,

        "requests": results
    }

    print(json.dumps(metrics, indent=4))

    REPORT_PATH.write_text(
        json.dumps(report, indent=4),
        encoding="utf-8"
    )

    require(
        "Persistent cache report saved",
        REPORT_PATH.is_file()
    )

    require(
        "Saved persistent cache report verified",
        read_json(REPORT_PATH) == report
    )

    print(f"Report path: {REPORT_PATH}")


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
            "PERSISTENT CACHE AFTER RESTART: PASS"
            f"{RESET}"
        )

        return True

    print(
        f"\n{RED}"
        "PERSISTENT CACHE AFTER RESTART: "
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
            "DOCUMIND - PHASE 26.2.9 - TEST 06B"
        )

        current_pid = verify_restart()

        (
            metadata,
            preparation,
            database_report,
            cache_report
        ) = load_fixtures()

        login(metadata)

        verify_ready(
            metadata,
            preparation
        )

        password, baseline = verify_database(
            metadata,
            preparation,
            database_report
        )

        results = verify_cache(
            metadata,
            preparation
        )

        verify_unchanged(
            metadata,
            database_report,
            password,
            baseline
        )

        save_report(
            metadata,
            database_report,
            cache_report,
            current_pid,
            results
        )

        completed = True

    except RuntimeError as exception:

        print(f"\nTest stopped: {exception}")

    except requests.exceptions.Timeout:

        FAILED += 1

        print(
            f"{RED}[FAIL]{RESET} Request timed out."
        )

    except requests.exceptions.ConnectionError:

        FAILED += 1

        print(
            f"{RED}[FAIL]{RESET} "
            "Backend connection failed."
        )

    except Exception as exception:

        FAILED += 1

        print(
            f"{RED}[FAIL]{RESET} "
            f"{type(exception).__name__}: "
            f"{exception}"
        )

    finally:

        SESSION.close()

    return print_summary(completed)


if __name__ == "__main__":

    sys.exit(
        0 if main() else 1
    )