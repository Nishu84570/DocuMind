import getpass
import hashlib
import json
import statistics
import sys
import threading
import time

from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import requests


# ==========================================
# CONFIGURATION
# ==========================================

BASE_URL = "http://localhost:8080/api"

TEST_DIR = Path(__file__).resolve().parent

METADATA_PATH = TEST_DIR / "rag_test_metadata.json"

PREVIOUS_REPORT_PATH = (
    TEST_DIR / "rag_byte_range_result.json"
)

REPORT_PATH = (
    TEST_DIR / "rag_concurrency_result.json"
)

TIMEOUT = (10, 120)

EXPECTED_CHECKS = 190

PASSED = 0
FAILED = 0

STARTED_AT = time.perf_counter()

GREEN = "\033[92m"
RED = "\033[91m"
CYAN = "\033[96m"
YELLOW = "\033[93m"
RESET = "\033[0m"

METRICS = {}

NO_MATCH_QUESTION = "zzqnonexistentterm987654321"

AI_QUESTION = (
    "What is project ORION742? Explain its launch "
    "year, team size and director using the PDF."
)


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


def endpoint(document_id, action):

    return (
        BASE_URL
        + f"/pdf/documents/{document_id}/{action}"
    )


def create_session(token=None):

    session = requests.Session()

    session.headers.update({
        "Accept-Encoding": "identity"
    })

    if token:

        session.headers.update({
            "Authorization": f"Bearer {token}"
        })

    return session


def latency_metrics(values):

    return {
        "requests": len(values),
        "averageMs": round(
            statistics.mean(values), 3
        ),
        "medianMs": round(
            statistics.median(values), 3
        ),
        "minimumMs": round(min(values), 3),
        "maximumMs": round(max(values), 3)
    }


# ==========================================
# CONCURRENT EXECUTION ENGINE
# ==========================================

def run_parallel(count, worker):

    barrier = threading.Barrier(count)

    def synchronized_worker(index):

        barrier.wait(timeout=30)

        started = time.perf_counter()

        result = worker(index)

        result["worker"] = index

        result["latencyMs"] = round(
            (time.perf_counter() - started)
            * 1000,
            3
        )

        return result

    started = time.perf_counter()

    with ThreadPoolExecutor(
        max_workers=count
    ) as executor:

        futures = [
            executor.submit(
                synchronized_worker,
                index
            )
            for index in range(count)
        ]

        results = [
            future.result()
            for future in futures
        ]

    wall_time_ms = (
        time.perf_counter() - started
    ) * 1000

    metrics = latency_metrics([
        result["latencyMs"]
        for result in results
    ])

    metrics["wallTimeMs"] = round(
        wall_time_ms, 3
    )

    return results, metrics


# ==========================================
# STEP 1: LOAD FIXTURES
# 5 CHECKS
# ==========================================

def load_fixtures():

    heading("STEP 1 - LOAD TEST FIXTURES")

    require(
        "Document metadata exists",
        METADATA_PATH.is_file()
    )

    require(
        "Previous byte-range report exists",
        PREVIOUS_REPORT_PATH.is_file()
    )

    metadata = read_json(METADATA_PATH)

    previous = read_json(
        PREVIOUS_REPORT_PATH
    )

    require(
        "Previous byte-range test verified",
        previous.get(
            "byteRangeIntegrityVerified"
        ) is True
    )

    require(
        "Previous document ID matches",
        previous["documentId"]
        == metadata["documentId"]
    )

    require(
        "Document SHA-256 metadata consistent",
        metadata["documentId"]
        == metadata["sha256"]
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

    with create_session() as session:

        response = session.post(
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

    with create_session(token) as session:

        response = session.get(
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

    return token


# ==========================================
# STEP 3: CAPTURE BASELINE
# 6 CHECKS
# ==========================================

def capture_baseline(metadata, token):

    heading("STEP 3 - DOCUMENT BASELINE")

    document_id = metadata["documentId"]

    with create_session(token) as session:

        response = session.get(
            endpoint(document_id, "status"),
            timeout=TIMEOUT
        )

        require(
            "Document status accessible",
            response.status_code == 200
        )

        status = response.json()

        require(
            "Document is READY",
            status.get("ready") is True
            and status.get("status") == "READY"
        )

        require(
            "Expected page and chunk counts",
            status.get("totalPages") == 4
            and status.get("totalChunks") == 4
        )

        response = session.get(
            endpoint(document_id, "preview"),
            timeout=TIMEOUT
        )

        require(
            "Full PDF preview accessible",
            response.status_code == 200
        )

        pdf_bytes = response.content

        require(
            "PDF size matches metadata",
            len(pdf_bytes)
            == metadata["fileSizeBytes"]
        )

        require(
            "Original PDF SHA-256 verified",
            sha256_bytes(pdf_bytes)
            == document_id
        )

    return status, pdf_bytes


# ==========================================
# STEP 4: CONCURRENT FULL PREVIEWS
# 12 x 4 = 48 CHECKS
# ==========================================

def concurrent_previews(
    document_id,
    token,
    pdf_bytes
):

    heading("STEP 4 - CONCURRENT FULL PREVIEWS")

    def worker(index):

        with create_session(token) as session:

            response = session.get(
                endpoint(document_id, "preview"),
                timeout=TIMEOUT
            )

            return {
                "status": response.status_code,
                "body": response.content,
                "length": response.headers.get(
                    "Content-Length"
                )
            }

    results, metrics = run_parallel(
        12,
        worker
    )

    for result in results:

        prefix = f"Preview {result['worker'] + 1}"

        require(
            f"{prefix}: HTTP 200",
            result["status"] == 200
        )

        require(
            f"{prefix}: Correct Content-Length",
            result["length"] == str(len(pdf_bytes))
        )

        require(
            f"{prefix}: Exact PDF bytes",
            result["body"] == pdf_bytes
        )

        require(
            f"{prefix}: SHA-256 integrity",
            sha256_bytes(result["body"])
            == document_id
        )

    METRICS["concurrentFullPreviews"] = metrics

    print(json.dumps(metrics, indent=4))


# ==========================================
# STEP 5: CONCURRENT BYTE RANGES
# 12 x 4 = 48 CHECKS
# ==========================================

def concurrent_ranges(
    document_id,
    token,
    pdf_bytes
):

    heading("STEP 5 - CONCURRENT BYTE RANGES")

    file_size = len(pdf_bytes)

    def worker(index):

        start = index * 200

        end = min(
            start + 199,
            file_size - 1
        )

        with create_session(token) as session:

            response = session.get(
                endpoint(document_id, "preview"),
                headers={
                    "Range": f"bytes={start}-{end}"
                },
                timeout=TIMEOUT
            )

            return {
                "status": response.status_code,
                "start": start,
                "end": end,
                "body": response.content,
                "contentRange":
                    response.headers.get(
                        "Content-Range"
                    ),
                "contentLength":
                    response.headers.get(
                        "Content-Length"
                    )
            }

    results, metrics = run_parallel(
        12,
        worker
    )

    for result in results:

        start = result["start"]
        end = result["end"]

        prefix = f"Range {start}-{end}"

        require(
            f"{prefix}: HTTP 206",
            result["status"] == 206
        )

        require(
            f"{prefix}: Correct Content-Range",
            result["contentRange"]
            == f"bytes {start}-{end}/{file_size}"
        )

        require(
            f"{prefix}: Correct Content-Length",
            result["contentLength"]
            == str(end - start + 1)
        )

        require(
            f"{prefix}: Exact byte integrity",
            result["body"]
            == pdf_bytes[start:end + 1]
        )

    METRICS["concurrentByteRanges"] = metrics

    print(json.dumps(metrics, indent=4))


# ==========================================
# STEP 6: CONCURRENT CACHE PREPARATIONS
# 10 x 4 = 40 CHECKS
# ==========================================

def concurrent_preparations(
    document_id,
    token,
    baseline
):

    heading("STEP 6 - CONCURRENT CACHED PREPARATIONS")

    def worker(index):

        with create_session(token) as session:

            response = session.post(
                endpoint(document_id, "prepare"),
                timeout=TIMEOUT
            )

            return {
                "status": response.status_code,
                "data": response.json()
            }

    results, metrics = run_parallel(
        10,
        worker
    )

    server_times = []

    for result in results:

        prefix = (
            f"Preparation {result['worker'] + 1}"
        )

        data = result["data"]

        require(
            f"{prefix}: HTTP 200",
            result["status"] == 200
        )

        require(
            f"{prefix}: Cache HIT",
            data.get("cacheHit") is True
        )

        require(
            f"{prefix}: READY metadata consistent",
            data.get("status") == "READY"
            and data.get("documentId") == document_id
            and data.get("totalPages") == 4
            and data.get("totalChunks") == 4
        )

        require(
            f"{prefix}: Index timestamp unchanged",
            data.get("completedAt")
            == baseline.get("completedAt")
        )

        server_times.append(
            data["requestTimeMs"]
        )

    metrics["cacheHits"] = len(results)

    metrics["cacheHitRate"] = 100.0

    metrics["averageServerRequestTimeMs"] = round(
        statistics.mean(server_times),
        3
    )

    METRICS["concurrentPreparations"] = metrics

    print(json.dumps(metrics, indent=4))


# ==========================================
# SSE EVENT PARSER
# ==========================================

def parse_sse(response):

    response.encoding = "utf-8"

    event_name = "message"

    data_lines = []

    for line in response.iter_lines(
        chunk_size=1,
        decode_unicode=True
    ):

        if line is None:
            continue

        if isinstance(line, bytes):
            line = line.decode("utf-8")

        line = line.rstrip("\r")

        if line == "":

            if data_lines:

                yield (
                    event_name,
                    json.loads(
                        "\n".join(data_lines)
                    )
                )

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
# CHAT REQUEST HELPER
# ==========================================

def request_chat(
    document_id,
    token,
    question
):

    started = time.perf_counter()

    result = {
        "httpStatus": None,
        "terminalStatus": None,
        "metadata": None,
        "done": None,
        "error": None,
        "chunks": [],
        "firstChunkTimeMs": None
    }

    with create_session(token) as session:

        with session.post(
            endpoint(document_id, "chat/stream"),
            json={
                "question": question
            },
            headers={
                "Accept": "text/event-stream"
            },
            stream=True,
            timeout=TIMEOUT
        ) as response:

            result["httpStatus"] = (
                response.status_code
            )

            if response.status_code != 200:

                result["terminalStatus"] = (
                    response.status_code
                )

                try:
                    result["error"] = response.json()

                except ValueError:
                    result["error"] = {
                        "message": response.text[:500]
                    }

                return result

            for event, payload in parse_sse(response):

                if event == "metadata":

                    result["metadata"] = payload

                elif event == "chunk":

                    text = payload.get("text", "")

                    if (
                        text
                        and result["firstChunkTimeMs"]
                        is None
                    ):

                        result["firstChunkTimeMs"] = round(
                            (
                                time.perf_counter()
                                - started
                            ) * 1000,
                            3
                        )

                    result["chunks"].append(text)

                elif event == "done":

                    result["done"] = payload

                    result["terminalStatus"] = 200

                    break

                elif event == "error":

                    result["error"] = payload

                    result["terminalStatus"] = (
                        payload.get("status")
                    )

                    break

    return result


def is_valid_no_match(result):

    done = result.get("done") or {}

    metadata = result.get("metadata") or {}

    answer = "".join(result["chunks"])

    return (
        result["terminalStatus"] == 200
        and done.get("aiInvoked") is False
        and done.get("modelUsed") == "NONE"
        and done.get("relevantContextFound") is False
        and done.get("selectedChunkCount") == 0
        and done.get("contextCharacters") == 0
        and done.get("sources") == []
        and metadata.get("relevantContextFound") is False
        and bool(answer.strip())
        and answer == done.get("analysis")
    )


def is_clean_rejection(result):

    return (
        result["terminalStatus"] == 429
        and result["metadata"] is None
        and result["done"] is None
        and not result["chunks"]
    )


# ==========================================
# STEP 7: CONCURRENT NO-MATCH CHATS
# 6 x 2 = 12 CHECKS
# + 1 aggregate = 13 CHECKS
# ==========================================

def concurrent_no_match(
    document_id,
    token
):

    heading("STEP 7 - CONCURRENT NO-MATCH CHATS")

    def worker(index):

        return request_chat(
            document_id,
            token,
            NO_MATCH_QUESTION
        )

    results, metrics = run_parallel(
        6,
        worker
    )

    completed = 0
    rejected = 0

    for result in results:

        prefix = (
            f"No-match chat {result['worker'] + 1}"
        )

        valid = is_valid_no_match(result)

        rejected_cleanly = is_clean_rejection(
            result
        )

        require(
            f"{prefix}: Valid response or capacity rejection",
            valid or rejected_cleanly
        )

        require(
            f"{prefix}: No reported AI invocation",
            valid or rejected_cleanly
        )

        if valid:
            completed += 1

        elif rejected_cleanly:
            rejected += 1

    require(
        "At least one no-match request completed",
        completed >= 1
    )

    metrics["completed"] = completed

    metrics["capacityRejected"] = rejected

    metrics["reportedAiInvocations"] = 0

    METRICS["concurrentNoMatchChats"] = metrics

    print(json.dumps(metrics, indent=4))


# ==========================================
# STEP 8: SIMULTANEOUS GEMINI CHATS
# 6 x 2 = 12 CHECKS
# + 2 aggregate = 14 CHECKS
# ==========================================

def concurrent_ai_chats(
    document_id,
    token
):

    heading("STEP 8 - SIMULTANEOUS GEMINI CHATS")

    def worker(index):

        return request_chat(
            document_id,
            token,
            AI_QUESTION
        )

    results, metrics = run_parallel(
        6,
        worker
    )

    completed = 0
    rejected = 0

    for result in results:

        prefix = (
            f"AI chat {result['worker'] + 1}"
        )

        done = result.get("done") or {}

        valid = (
            result["terminalStatus"] == 200
            and done.get("aiInvoked") is True
            and done.get("relevantContextFound") is True
            and done.get("modelUsed") not in (
                None, "", "NONE"
            )
            and bool(result["chunks"])
            and "".join(result["chunks"])
            == done.get("analysis")
        )

        rejected_cleanly = is_clean_rejection(
            result
        )

        require(
            f"{prefix}: Completed or cleanly rejected",
            valid or rejected_cleanly
        )

        require(
            f"{prefix}: Terminal response integrity",
            (
                valid
                and result["metadata"] is not None
            )
            or rejected_cleanly
        )

        if valid:

            completed += 1

        elif rejected_cleanly:

            rejected += 1

        print(
            f"  Terminal status: "
            f"{result['terminalStatus']}"
        )

    require(
        "At least one Gemini chat completed",
        completed >= 1
    )

    require(
        "At least one capacity rejection observed",
        rejected >= 1
    )

    metrics["completedAiChats"] = completed

    metrics["capacityRejected"] = rejected

    metrics["capacityRejectionRate"] = round(
        rejected / len(results) * 100,
        2
    )

    METRICS["concurrentAiChats"] = metrics

    print(json.dumps(metrics, indent=4))


# ==========================================
# STEP 9: CLIENT STREAM CANCELLATION
# 3 CHECKS
# ==========================================

def cancel_ai_stream(
    document_id,
    token
):

    heading("STEP 9 - CLIENT STREAM CANCELLATION")

    metadata_received = False

    terminal_received = False

    cancelled = False

    started = time.perf_counter()

    with create_session(token) as session:

        with session.post(
            endpoint(document_id, "chat/stream"),
            json={
                "question": AI_QUESTION
            },
            headers={
                "Accept": "text/event-stream"
            },
            stream=True,
            timeout=TIMEOUT
        ) as response:

            require(
                "Cancellation test stream opened",
                response.status_code == 200
            )

            for event, payload in parse_sse(response):

                if event == "metadata":

                    metadata_received = (
                        payload.get(
                            "relevantContextFound"
                        ) is True
                    )

                    if metadata_received:

                        response.close()

                        cancelled = True

                        break

                elif event in ("done", "error"):

                    terminal_received = True

                    break

    require(
        "Relevant retrieval metadata received",
        metadata_received
    )

    require(
        "Client closed stream before terminal event",
        cancelled and not terminal_received
    )

    METRICS["clientCancellation"] = {
        "clientStreamClosed": cancelled,
        "terminalEventReceived": terminal_received,
        "clientCloseTimeMs": round(
            (
                time.perf_counter() - started
            ) * 1000,
            3
        ),
        "providerCancellationVerified": False
    }


# ==========================================
# STEP 10: POST-CANCELLATION RECOVERY
# 2 CHECKS
# ==========================================

def verify_recovery(
    document_id,
    token
):

    heading("STEP 10 - POST-CANCELLATION RECOVERY")

    started = time.perf_counter()

    recovered = False

    attempts = 0

    for attempt in range(1, 11):

        attempts = attempt

        result = request_chat(
            document_id,
            token,
            NO_MATCH_QUESTION
        )

        if is_valid_no_match(result):

            recovered = True

            break

        if not is_clean_rejection(result):

            raise RuntimeError(
                "Unexpected recovery response: "
                f"{result['terminalStatus']}"
            )

        time.sleep(1)

    require(
        "Backend accepts a chat after cancellation",
        recovered
    )

    require(
        "Post-cancellation response integrity",
        recovered and is_valid_no_match(result)
    )

    METRICS["postCancellationRecovery"] = {
        "recovered": recovered,
        "attempts": attempts,
        "observedRecoveryTimeMs": round(
            (
                time.perf_counter() - started
            ) * 1000,
            3
        ),
        "allServerResourcesReleasedVerified": False
    }


# ==========================================
# STEP 11: FINAL DOCUMENT INTEGRITY
# 4 CHECKS
# ==========================================

def verify_final_integrity(
    document_id,
    token,
    baseline,
    pdf_bytes
):

    heading("STEP 11 - FINAL DOCUMENT INTEGRITY")

    with create_session(token) as session:

        response = session.get(
            endpoint(document_id, "status"),
            timeout=TIMEOUT
        )

        require(
            "Original document status accessible",
            response.status_code == 200
        )

        require(
            "Original index metadata unchanged",
            response.json() == baseline
        )

        response = session.get(
            endpoint(document_id, "preview"),
            timeout=TIMEOUT
        )

        require(
            "Original PDF preview accessible",
            response.status_code == 200
        )

        require(
            "Original PDF bytes and SHA-256 unchanged",
            response.content == pdf_bytes
            and sha256_bytes(response.content)
            == document_id
        )


# ==========================================
# STEP 12: SAVE REPORT
# 2 CHECKS
# ==========================================

def save_report(metadata):

    heading("STEP 12 - SAVE CONCURRENCY REPORT")

    report = {
        "documentId": metadata["documentId"],

        "concurrentPreviewVerified": True,

        "concurrentByteRangeVerified": True,

        "concurrentCacheVerified": True,

        "concurrentNoMatchVerified": True,

        "chatCapacityRejectionObserved": True,

        "clientCancellationVerified": True,

        "postCancellationRequestVerified": True,

        "originalDocumentIntegrityVerified": True,

        "exactServerConcurrencyLimitVerified": False,

        "providerCancellationVerified": False,

        "metrics": METRICS
    }

    REPORT_PATH.write_text(
        json.dumps(
            report,
            indent=4
        ),
        encoding="utf-8"
    )

    require(
        "Concurrency report saved",
        REPORT_PATH.is_file()
    )

    require(
        "Saved report integrity verified",
        read_json(REPORT_PATH) == report
    )

    print(json.dumps(METRICS, indent=4))

    print(f"\nReport path: {REPORT_PATH}")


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
            "CONCURRENCY & CLIENT CANCELLATION: PASS"
            f"{RESET}"
        )

    else:

        print(
            f"\n{RED}"
            "CONCURRENCY & CLIENT CANCELLATION: "
            "FAILED OR INCOMPLETE"
            f"{RESET}"
        )

    return success


# ==========================================
# MAIN EXECUTION
# ==========================================

def main():

    global FAILED

    completed = False

    try:

        heading(
            "DOCUMIND - PHASE 26.2.11 - TEST 12"
        )

        metadata = load_fixtures()

        document_id = metadata["documentId"]

        token = authenticate(metadata)

        baseline, pdf_bytes = capture_baseline(
            metadata,
            token
        )

        concurrent_previews(
            document_id,
            token,
            pdf_bytes
        )

        concurrent_ranges(
            document_id,
            token,
            pdf_bytes
        )

        concurrent_preparations(
            document_id,
            token,
            baseline
        )

        concurrent_no_match(
            document_id,
            token
        )

        concurrent_ai_chats(
            document_id,
            token
        )

        cancel_ai_stream(
            document_id,
            token
        )

        verify_recovery(
            document_id,
            token
        )

        verify_final_integrity(
            document_id,
            token,
            baseline,
            pdf_bytes
        )

        save_report(metadata)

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

        if METRICS:

            print("\nCompleted workload metrics:")

            print(
                json.dumps(
                    METRICS,
                    indent=4
                )
            )

    return print_summary(completed)


if __name__ == "__main__":

    sys.exit(
        0 if main() else 1
    )