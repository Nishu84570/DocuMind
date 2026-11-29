import getpass
import json
import re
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

AI_REPORT_PATH = (
    TEST_DIR / "rag_gemini_streaming_result.json"
)

REPORT_PATH = (
    TEST_DIR / "rag_no_match_result.json"
)

EXPECTED_PAGES = 4
EXPECTED_CHUNKS = 4

CONNECT_TIMEOUT = 10
READ_TIMEOUT = 30

SESSION = requests.Session()

PASSED = 0
FAILED = 0

STARTED_AT = time.perf_counter()

GREEN = "\033[92m"
RED = "\033[91m"
CYAN = "\033[96m"
RESET = "\033[0m"

TEST_CASES = [
    {
        "name": "Unique nonexistent keyword",
        "question": "zzqnonexistentterm987654321"
    },
    {
        "name": "Unrelated biology",
        "question": "Photosynthesis chlorophyll chloroplast"
    },
    {
        "name": "Unrelated astronomy",
        "question": "Neptune atmosphere methane"
    },
    {
        "name": "Unrelated music",
        "question": "Beethoven symphony orchestra"
    },
    {
        "name": "Unrelated Hindi question",
        "question": "क्वांटम गुरुत्वाकर्षण"
    }
]

EXPECTED_CHECKS = 12 + len(TEST_CASES) * 24 + 4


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


def valid_integer(value):

    return type(value) is int and value >= 0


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
        "Previous Gemini test report exists",
        AI_REPORT_PATH.is_file()
    )

    metadata = read_json(METADATA_PATH)

    ai_report = read_json(AI_REPORT_PATH)

    require(
        "Valid document ID",
        bool(
            re.fullmatch(
                r"[a-f0-9]{64}",
                metadata["documentId"]
            )
        )
    )

    require(
        "Fixture document IDs match",
        metadata["documentId"]
        == ai_report["documentId"]
    )

    require(
        "Previous AI streaming test verified",
        ai_report.get("streamingVerified") is True
        and ai_report["metrics"]["verifiedFacts"] == 6
    )

    return metadata


# ==========================================
# STEP 2: AUTHENTICATION
# 4 CHECKS
# ==========================================

def login(metadata):

    heading("STEP 2 - AUTHENTICATION")

    email = metadata["email"]

    password = getpass.getpass(
        "DocuMind password: "
    )

    response = SESSION.post(
        BASE_URL + "/auth/login",
        json={
            "email": email,
            "password": password
        },
        timeout=(10, 60)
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

    response = SESSION.get(
        BASE_URL + "/auth/me",
        timeout=(10, 60)
    )

    require(
        "Authenticated endpoint accessible",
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
# STEP 3: DOCUMENT READY
# 3 CHECKS
# ==========================================

def verify_ready(document_id):

    heading("STEP 3 - VERIFY DOCUMENT READY")

    response = SESSION.get(
        BASE_URL
        + f"/pdf/documents/{document_id}/status",
        timeout=(10, 60)
    )

    require(
        "Document status accessible",
        response.status_code == 200
    )

    data = response.json()

    require(
        "Correct document is READY",
        data.get("documentId") == document_id
        and data.get("status") == "READY"
        and data.get("ready") is True
    )

    require(
        "Original document counts preserved",
        data.get("totalPages") == EXPECTED_PAGES
        and data.get("totalChunks") == EXPECTED_CHUNKS
    )


# ==========================================
# SSE EVENT PARSER
# ==========================================

def parse_sse(response):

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
            "Incomplete SSE event at stream termination"
        )


# ==========================================
# STEP 4: NO-MATCH STREAM TEST
# 24 CHECKS PER QUESTION
# ==========================================

def test_no_match(document_id, case, number):

    heading(
        f"NO-MATCH TEST {number}/{len(TEST_CASES)}"
        f" - {case['name']}"
    )

    print(f"Question: {case['question']}")

    endpoint = (
        BASE_URL
        + f"/pdf/documents/{document_id}/chat/stream"
    )

    started = time.perf_counter()

    metadata_event = None
    done_event = None

    chunks = []
    event_order = []

    metadata_time = None
    first_chunk_time = None

    with SESSION.post(
        endpoint,
        json={
            "question": case["question"]
        },
        headers={
            "Accept": "text/event-stream",
            "Accept-Encoding": "identity"
        },
        stream=True,
        timeout=(
            CONNECT_TIMEOUT,
            READ_TIMEOUT
        )
    ) as response:

        headers_time = (
            time.perf_counter() - started
        ) * 1000

        print(f"HTTP status: {response.status_code}")

        if response.status_code != 200:

            print(
                f"Error body: {response.text[:2000]}"
            )

        # CHECK 1

        require(
            "HTTP 200 returned",
            response.status_code == 200
        )

        # CHECK 2

        require(
            "SSE content type returned",
            "text/event-stream"
            in response.headers.get(
                "Content-Type", ""
            ).lower()
        )

        response.encoding = "utf-8"

        for event_name, payload in parse_sse(response):

            if not isinstance(payload, dict):

                raise RuntimeError(
                    "Invalid SSE payload"
                )

            event_order.append(event_name)

            if event_name == "metadata":

                if metadata_event is not None:

                    raise RuntimeError(
                        "Duplicate metadata event"
                    )

                metadata_event = payload

                metadata_time = (
                    time.perf_counter() - started
                ) * 1000

            elif event_name == "chunk":

                if metadata_event is None:

                    raise RuntimeError(
                        "Chunk received before metadata"
                    )

                text = payload.get("text")

                if not isinstance(text, str):

                    raise RuntimeError(
                        "Invalid SSE chunk text"
                    )

                if text:

                    if (
                        first_chunk_time is None
                        and text.strip()
                    ):

                        first_chunk_time = (
                            time.perf_counter() - started
                        ) * 1000

                    chunks.append(text)

            elif event_name == "done":

                done_event = payload

                break

            elif event_name == "error":

                raise RuntimeError(
                    "Backend SSE error: "
                    + json.dumps(
                        payload,
                        ensure_ascii=False
                    )
                )

            else:

                raise RuntimeError(
                    f"Unexpected event: {event_name}"
                )

    total_http_time = (
        time.perf_counter() - started
    ) * 1000

    answer = "".join(chunks)

    # CHECK 3

    require(
        "Metadata event received",
        isinstance(metadata_event, dict)
    )

    # CHECK 4

    require(
        "Done event received",
        isinstance(done_event, dict)
    )

    # CHECK 5

    require(
        "Local response chunks received",
        len(chunks) > 0
        and bool(answer.strip())
    )

    # CHECK 6

    require(
        "Correct SSE event ordering",
        event_order[0] == "metadata"
        and event_order[-1] == "done"
        and event_order.count("metadata") == 1
        and event_order.count("done") == 1
        and all(
            event == "chunk"
            for event in event_order[1:-1]
        )
    )

    # CHECK 7

    require(
        "Document IDs match",
        metadata_event.get("documentId")
        == done_event.get("documentId")
        == document_id
    )

    # CHECK 8

    require(
        "NO_RELEVANT_CONTEXT strategy selected",
        metadata_event.get("retrievalStrategy")
        == done_event.get("retrievalStrategy")
        == "NO_RELEVANT_CONTEXT"
    )

    # CHECK 9

    require(
        "No relevant context reported",
        metadata_event.get("relevantContextFound")
        is False
        and done_event.get("relevantContextFound")
        is False
    )

    # CHECK 10

    require(
        "Original document counts preserved",
        metadata_event.get("totalDocumentPages")
        == done_event.get("totalDocumentPages")
        == EXPECTED_PAGES
        and metadata_event.get("totalDocumentChunks")
        == done_event.get("totalDocumentChunks")
        == EXPECTED_CHUNKS
    )

    # CHECK 11

    require(
        "Zero candidate chunks",
        metadata_event.get("candidateCount") == 0
    )

    # CHECK 12

    require(
        "Zero selected chunks",
        metadata_event.get("selectedChunkCount")
        == done_event.get("selectedChunkCount")
        == 0
    )

    # CHECK 13

    require(
        "Zero context characters",
        metadata_event.get("contextCharacters")
        == done_event.get("contextCharacters")
        == 0
    )

    # CHECK 14

    require(
        "No unsupported source references",
        metadata_event.get("sources") == []
        and done_event.get("sources") == []
    )

    # CHECK 15

    require(
        "AI invocation bypassed",
        done_event.get("aiInvoked") is False
    )

    # CHECK 16

    require(
        "No Gemini model used",
        done_event.get("modelUsed") == "NONE"
    )

    # CHECK 17

    require(
        "Zero AI processing time",
        done_event.get("aiProcessingTimeMs") == 0
    )

    final_answer = done_event.get("analysis")

    # CHECK 18

    require(
        "Final local answer is nonempty",
        isinstance(final_answer, str)
        and bool(final_answer.strip())
    )

    # CHECK 19

    require(
        "Streamed text matches final answer",
        answer == final_answer
    )

    normalized_answer = " ".join(
        final_answer.lower().split()
    )

    # CHECK 20

    require(
        "Insufficient relevant information acknowledged",
        "couldn't find sufficiently relevant information"
        in normalized_answer
    )

    # CHECK 21

    require(
        "Retrieval limitation explained",
        "does not necessarily mean"
        in normalized_answer
        and "complete pdf" in normalized_answer
    )

    # CHECK 22

    require(
        "Helpful query refinement guidance provided",
        "more specific keywords"
        in normalized_answer
    )

    timing_fields = [
        "retrievalTimeMs",
        "firstResponseTimeMs",
        "aiProcessingTimeMs",
        "totalTimeMs"
    ]

    # CHECK 23

    require(
        "Server timing metrics valid",
        all(
            valid_integer(done_event.get(field))
            for field in timing_fields
        )
        and metadata_event.get("retrievalTimeMs")
        == done_event.get("retrievalTimeMs")
        and done_event["retrievalTimeMs"]
        <= done_event["totalTimeMs"]
        and done_event["firstResponseTimeMs"]
        <= done_event["totalTimeMs"]
    )

    # CHECK 24

    require(
        "Client timing measurements valid",
        metadata_time is not None
        and first_chunk_time is not None
        and 0 <= headers_time
        <= metadata_time
        <= first_chunk_time
        <= total_http_time
    )

    result = {
        "name": case["name"],
        "question": case["question"],
        "retrievalStrategy":
            done_event["retrievalStrategy"],
        "relevantContextFound": False,
        "candidateCount": 0,
        "selectedChunkCount": 0,
        "contextCharacters": 0,
        "sources": [],
        "aiInvoked": False,
        "modelUsed": done_event["modelUsed"],
        "aiProcessingTimeMs":
            done_event["aiProcessingTimeMs"],
        "safeResponseVerified": True,
        "chunkEvents":
            event_order.count("chunk"),
        "retrievalTimeMs":
            done_event["retrievalTimeMs"],
        "serverTotalTimeMs":
            done_event["totalTimeMs"],
        "clientFirstChunkTimeMs":
            round(first_chunk_time, 3),
        "clientTotalTimeMs":
            round(total_http_time, 3),
        "answer": final_answer
    }

    print("\nLOCAL SAFE RESPONSE:\n")

    print(final_answer)

    print("\nREQUEST METRICS:")

    print(
        json.dumps(
            result,
            indent=4,
            ensure_ascii=False
        )
    )

    return result


# ==========================================
# STEP 5: PERFORMANCE AND REPORT
# 4 CHECKS
# ==========================================

def save_report(document_id, results):

    heading("STEP 5 - PERFORMANCE AND REPORT")

    require(
        "All no-match questions completed",
        len(results) == len(TEST_CASES)
    )

    require(
        "All safe responses verified without AI invocation",
        all(
            result["safeResponseVerified"] is True
            and result["aiInvoked"] is False
            and result["aiProcessingTimeMs"] == 0
            for result in results
        )
    )

    retrieval_times = [
        result["retrievalTimeMs"]
        for result in results
    ]

    first_chunk_times = [
        result["clientFirstChunkTimeMs"]
        for result in results
    ]

    total_times = [
        result["clientTotalTimeMs"]
        for result in results
    ]

    previous_ai_report = read_json(
        AI_REPORT_PATH
    )

    previous_ai_average = previous_ai_report[
        "metrics"
    ]["averageClientTotalTimeMs"]

    average_no_match = statistics.mean(
        total_times
    )

    metrics = {
        "questions": len(results),

        "safeResponses": len(results),

        "reportedAiInvocations": sum(
            result["aiInvoked"]
            for result in results
        ),

        "aiBypassRate": 100.0,

        "safeResponseMatchRate": 100.0,

        "averageRetrievalTimeMs": round(
            statistics.mean(retrieval_times),
            3
        ),

        "averageClientFirstChunkTimeMs": round(
            statistics.mean(first_chunk_times),
            3
        ),

        "averageClientTotalTimeMs": round(
            average_no_match,
            3
        ),

        "medianClientTotalTimeMs": round(
            statistics.median(total_times),
            3
        ),

        "minimumClientTotalTimeMs":
            min(total_times),

        "maximumClientTotalTimeMs":
            max(total_times),

        "previousAiAverageTimeMs":
            previous_ai_average,

        "observedLatencyRatio": round(
            previous_ai_average / average_no_match,
            2
        ) if average_no_match > 0 else None
    }

    report = {
        "documentId": document_id,
        "noMatchHandlingVerified": True,
        "aiBypassVerifiedFromResponse": True,
        "metrics": metrics,
        "results": results
    }

    print(
        json.dumps(
            metrics,
            indent=4
        )
    )

    REPORT_PATH.write_text(
        json.dumps(
            report,
            indent=4,
            ensure_ascii=False
        ),
        encoding="utf-8"
    )

    require(
        "No-match report saved",
        REPORT_PATH.is_file()
    )

    require(
        "Saved report verified",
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
            "NO-MATCH & AI BYPASS: PASS"
            f"{RESET}"
        )

        return True

    print(
        f"\n{RED}"
        "NO-MATCH & AI BYPASS: FAILED OR INCOMPLETE"
        f"{RESET}"
    )

    return False


# ==========================================
# MAIN EXECUTION
# ==========================================

def main():

    global FAILED

    completed = False
    results = []

    try:

        heading(
            "DOCUMIND - PHASE 26.2.9 - TEST 09"
        )

        metadata = load_fixtures()

        login(metadata)

        document_id = metadata["documentId"]

        verify_ready(document_id)

        for number, case in enumerate(
            TEST_CASES,
            start=1
        ):

            result = test_no_match(
                document_id,
                case,
                number
            )

            results.append(result)

        save_report(
            document_id,
            results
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
            f"HTTP or streaming error: {exception}"
        )

    except Exception as exception:

        FAILED += 1

        print(
            f"\n{RED}[FAIL]{RESET} "
            f"{type(exception).__name__}: "
            f"{exception}"
        )

    finally:

        SESSION.close()

        print(
            f"\nCompleted no-match questions: "
            f"{len(results)}/{len(TEST_CASES)}"
        )

    return print_summary(completed)


if __name__ == "__main__":

    sys.exit(
        0 if main() else 1
    )