import getpass
import hashlib
import json
import math
import statistics
import sys
import time
from pathlib import Path

import requests


# ==========================================
# CONFIGURATION
# ==========================================

BASE_URL = "http://localhost:8080/api"

TEST_DIR = Path(__file__).resolve().parent

METADATA_PATH = TEST_DIR / "rag_test_metadata.json"

PREPARATION_PATH = (
    TEST_DIR / "rag_preparation_result.json"
)

DATABASE_REPORT_PATH = (
    TEST_DIR / "rag_database_integrity_result.json"
)

REPORT_PATH = (
    TEST_DIR / "rag_cache_performance_result.json"
)

DB_HOST = "localhost"
DB_PORT = 5432
DB_NAME = "documind_db"
DB_USER = "postgres"

CACHE_REQUESTS = 10

EXPECTED_CHECKS = 78

SESSION = requests.Session()

PASSED = 0
FAILED = 0

STARTED_AT = time.perf_counter()

GREEN = "\033[92m"
RED = "\033[91m"
CYAN = "\033[96m"
RESET = "\033[0m"


# ==========================================
# DATABASE DRIVER
# ==========================================

try:
    import psycopg2 as postgres_driver
except ImportError:
    try:
        import psycopg as postgres_driver
    except ImportError:
        postgres_driver = None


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

    return response, elapsed


# ==========================================
# STEP 1: LOAD FIXTURES
# 6 CHECKS
# ==========================================

def load_fixtures():

    heading("STEP 1 - LOAD TEST FIXTURES")

    require(
        "Test metadata exists",
        METADATA_PATH.is_file()
    )

    require(
        "Preparation report exists",
        PREPARATION_PATH.is_file()
    )

    require(
        "Database integrity report exists",
        DATABASE_REPORT_PATH.is_file()
    )

    metadata = json.loads(
        METADATA_PATH.read_text(
            encoding="utf-8"
        )
    )

    preparation = json.loads(
        PREPARATION_PATH.read_text(
            encoding="utf-8"
        )
    )

    database_report = json.loads(
        DATABASE_REPORT_PATH.read_text(
            encoding="utf-8"
        )
    )

    document_id = metadata["documentId"]

    require(
        "Document identifiers match",
        preparation["documentId"]
        == database_report["documentId"]
        == document_id
    )

    require(
        "Original preparation was successful",
        preparation["preparation"]["status"]
        == "READY"
        and preparation["preparation"]["cacheHit"]
        is False
    )

    require(
        "Database baseline is valid",
        database_report["status"] == "READY"
        and database_report["totalPages"] == 4
        and database_report["totalChunks"] == 4
    )

    return metadata, preparation, database_report


# ==========================================
# STEP 2: AUTHENTICATION
# 4 CHECKS
# ==========================================

def login(metadata):

    heading("STEP 2 - AUTHENTICATION")

    email = metadata["email"]

    print(f"Registered email: {email}")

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
        "Authenticated identity verified",
        profile.get("authenticated") is True
        and str(
            profile.get("email", "")
        ).lower() == email.lower()
    )


# ==========================================
# STEP 3: VERIFY INITIAL READY STATUS
# 3 CHECKS
# ==========================================

def verify_ready(document_id):

    heading("STEP 3 - VERIFY INITIAL READY STATUS")

    response, _ = request(
        "GET",
        f"/pdf/documents/{document_id}/status"
    )

    require(
        "Document status accessible",
        response.status_code == 200
    )

    data = response.json()

    require(
        "Document ID matches",
        data.get("documentId") == document_id
    )

    require(
        "Existing document is READY",
        data.get("status") == "READY"
        and data.get("ready") is True
    )


# ==========================================
# DATABASE SNAPSHOT
# ==========================================

def query(connection, sql, params=()):

    with connection.cursor() as cursor:

        cursor.execute(sql, params)

        columns = [
            item[0]
            for item in cursor.description
        ]

        return [
            dict(zip(columns, row))
            for row in cursor.fetchall()
        ]


def database_snapshot(
    password,
    document_id,
    index_id
):

    connection = postgres_driver.connect(
        host=DB_HOST,
        port=DB_PORT,
        dbname=DB_NAME,
        user=DB_USER,
        password=password,
        connect_timeout=10
    )

    try:

        with connection.cursor() as cursor:

            cursor.execute(
                "SET TRANSACTION "
                "ISOLATION LEVEL REPEATABLE READ, "
                "READ ONLY"
            )

        database = query(
            connection,
            """
            SELECT current_database() AS name
            """
        )[0]["name"]

        indexes = query(
            connection,
            """
            SELECT
                id,
                owner_key,
                document_id,
                schema_version,
                status,
                file_size_bytes,
                total_pages,
                processed_pages,
                pages_with_text,
                pages_without_text,
                extracted_characters,
                indexed_characters,
                total_chunks,
                preparation_time_ms,
                error_message,
                created_at,
                updated_at,
                completed_at,
                xmin::text AS row_version
            FROM public.document_indexes
            WHERE document_id = %s
            ORDER BY id
            """,
            (document_id,)
        )

        chunks = query(
            connection,
            """
            SELECT
                id,
                index_id,
                chunk_id,
                chunk_index,
                page_number,
                page_chunk_index,
                start_offset,
                end_offset,
                character_count,
                schema_version,
                content,
                search_vector::text AS search_vector,
                created_at,
                xmin::text AS row_version
            FROM public.document_chunks
            WHERE index_id = %s
            ORDER BY chunk_index
            """,
            (index_id,)
        )

        for chunk in chunks:

            chunk["content_sha256"] = (
                hashlib.sha256(
                    chunk.pop("content").encode(
                        "utf-8"
                    )
                ).hexdigest()
            )

        return {
            "database": database,
            "indexes": indexes,
            "chunks": chunks
        }

    finally:

        try:
            connection.rollback()
        finally:
            connection.close()


# ==========================================
# STEP 4: DATABASE BASELINE
# 5 CHECKS
# ==========================================

def capture_baseline(
    metadata,
    database_report
):

    heading("STEP 4 - CAPTURE DATABASE BASELINE")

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
        "Connected to correct database",
        snapshot["database"] == DB_NAME
    )

    require(
        "Exactly one existing index",
        len(snapshot["indexes"]) == 1
        and snapshot["indexes"][0]["id"]
        == database_report["indexId"]
    )

    require(
        "Exactly four existing chunks",
        len(snapshot["chunks"]) == 4
    )

    require(
        "Database chunk identities and content "
        "match Test 05",
        [
            (
                chunk["chunk_id"],
                chunk["content_sha256"]
            )
            for chunk in snapshot["chunks"]
        ]
        ==
        [
            (
                chunk["chunkId"],
                chunk["contentSha256"]
            )
            for chunk in database_report["chunks"]
        ]
    )

    print("Database baseline captured.")

    return password, snapshot


# ==========================================
# STEP 5: REPEATED CACHE REQUESTS
# 5 CHECKS PER REQUEST = 50 CHECKS
# ==========================================

def test_cache_requests(
    metadata,
    preparation
):

    heading("STEP 5 - REPEATED CACHE REQUESTS")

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
            f"\nCache request "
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
            f"Request {number}: Correct document",
            data.get("documentId") == document_id
            and data.get("status") == "READY"
        )

        require(
            f"Request {number}: Cache hit",
            data.get("cacheHit") is True
        )

        require(
            f"Request {number}: "
            "Original index metadata preserved",
            all(
                field in data
                and field in baseline
                and data[field] == baseline[field]
                for field in stable_fields
            )
        )

        server_time = data.get("requestTimeMs")

        require(
            f"Request {number}: Valid request time",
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
# STEP 6: VERIFY DATABASE UNCHANGED
# 5 CHECKS
# ==========================================

def verify_database_unchanged(
    metadata,
    database_report,
    password,
    before
):

    heading("STEP 6 - VERIFY DATABASE UNCHANGED")

    after = database_snapshot(
        password,
        metadata["documentId"],
        database_report["indexId"]
    )

    require(
        "No duplicate document indexes",
        len(after["indexes"])
        == len(before["indexes"]) == 1
    )

    require(
        "No duplicate document chunks",
        len(after["chunks"])
        == len(before["chunks"]) == 4
    )

    require(
        "Document index row unchanged",
        after["indexes"] == before["indexes"]
    )

    require(
        "Chunk rows unchanged",
        after["chunks"] == before["chunks"]
    )

    require(
        "Complete database snapshot unchanged",
        after == before
    )


# ==========================================
# STEP 7: PERFORMANCE ANALYSIS
# 3 CHECKS
# ==========================================

def analyze_performance(
    results,
    preparation
):

    heading("STEP 7 - CACHE PERFORMANCE ANALYSIS")

    http_times = [
        result["httpTimeMs"]
        for result in results
    ]

    server_times = [
        result["serverTimeMs"]
        for result in results
    ]

    cache_hits = sum(
        result["cacheHit"] is True
        for result in results
    )

    require(
        "All ten cache requests completed",
        len(results) == CACHE_REQUESTS
    )

    require(
        "Cache hit rate is 100 percent",
        cache_hits == CACHE_REQUESTS
    )

    require(
        "All latency measurements are valid",
        all(
            math.isfinite(value)
            and value >= 0
            for value in http_times + server_times
        )
    )

    cold_time = preparation[
        "preparation"
    ]["requestTimeMs"]

    average_server = statistics.mean(
        server_times
    )

    sorted_http = sorted(http_times)

    p95_index = (
        math.ceil(
            0.95 * len(sorted_http)
        ) - 1
    )

    metrics = {
        "requests": len(results),
        "cacheHits": cache_hits,
        "cacheHitRate": 100.0,

        "coldServerTimeMs": cold_time,

        "averageWarmServerTimeMs":
            round(average_server, 3),

        "averageHttpTimeMs":
            round(statistics.mean(http_times), 3),

        "medianHttpTimeMs":
            round(statistics.median(http_times), 3),

        "minimumHttpTimeMs":
            round(min(http_times), 3),

        "maximumHttpTimeMs":
            round(max(http_times), 3),

        "p95HttpTimeMs":
            round(sorted_http[p95_index], 3),

        "observedServerSpeedup":
            round(cold_time / average_server, 2)
            if average_server > 0
            else None
    }

    print(json.dumps(metrics, indent=4))

    return metrics


# ==========================================
# STEP 8: SAVE PERFORMANCE REPORT
# 2 CHECKS
# ==========================================

def save_report(
    metadata,
    database_report,
    results,
    metrics
):

    heading("STEP 8 - SAVE PERFORMANCE REPORT")

    report = {
        "documentId": metadata["documentId"],
        "indexId": database_report["indexId"],
        "databaseUnchanged": True,
        "metrics": metrics,
        "requests": results
    }

    REPORT_PATH.write_text(
        json.dumps(report, indent=4),
        encoding="utf-8"
    )

    require(
        "Cache performance report saved",
        REPORT_PATH.is_file()
    )

    saved = json.loads(
        REPORT_PATH.read_text(
            encoding="utf-8"
        )
    )

    require(
        "Saved performance report verified",
        saved == report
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
            "CACHE PERFORMANCE: PASS"
            f"{RESET}"
        )

        return True

    print(
        f"\n{RED}"
        "CACHE PERFORMANCE: FAILED OR INCOMPLETE"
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
            "DOCUMIND - PHASE 26.2.9 - TEST 06A"
        )

        (
            metadata,
            preparation,
            database_report
        ) = load_fixtures()

        login(metadata)

        verify_ready(
            metadata["documentId"]
        )

        password, baseline = capture_baseline(
            metadata,
            database_report
        )

        results = test_cache_requests(
            metadata,
            preparation
        )

        verify_database_unchanged(
            metadata,
            database_report,
            password,
            baseline
        )

        metrics = analyze_performance(
            results,
            preparation
        )

        save_report(
            metadata,
            database_report,
            results,
            metrics
        )

        completed = True

    except RuntimeError as exception:

        print(f"\nTest stopped: {exception}")

    except requests.exceptions.Timeout:

        FAILED += 1

        print(
            f"{RED}[FAIL]{RESET} "
            "Cache request timed out."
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