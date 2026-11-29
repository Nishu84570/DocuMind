import getpass
import json
import re
import statistics
import sys
import time
import unicodedata

from pathlib import Path

import requests


# ==========================================
# CONFIGURATION
# ==========================================

BASE_URL = "http://localhost:8080/api"

TEST_DIR = Path(__file__).resolve().parent

METADATA_PATH = TEST_DIR / "rag_test_metadata.json"

CACHE_REPORT_PATH = (
    TEST_DIR / "rag_persistent_cache_result.json"
)

REPORT_PATH = (
    TEST_DIR / "rag_gemini_streaming_result.json"
)

MAX_CONTEXT_CHARACTERS = 24000

MAX_SELECTED_CHUNKS = 12

MAX_CANDIDATE_CHUNKS = 40

EXPECTED_PAGES = 4

EXPECTED_CHUNKS = 4

CONNECT_TIMEOUT = 10

READ_TIMEOUT = 200

STREAM_BUDGET_SECONDS = 210

REQUEST_DELAY_SECONDS = 2

EXPECTED_CHECKS = 154

SESSION = requests.Session()

PASSED = 0
FAILED = 0

STARTED_AT = time.perf_counter()

GREEN = "\033[92m"
RED = "\033[91m"
CYAN = "\033[96m"
YELLOW = "\033[93m"
RESET = "\033[0m"


# ==========================================
# TEST QUESTIONS
# ==========================================

TEST_CASES = [

    {
        "name": "Binary search complexity",
        "question": (
            "According to this PDF, what is the "
            "time complexity of binary search? "
            "Answer briefly using the complexity notation."
        ),
        "expectedPage": 1,
        "expectedPattern": (
            r"o\s*\(\s*log\s*(?:_?\s*2\s*)?n\s*\)"
        ),
        "expectedFact": "O(log n)"
    },

    {
        "name": "Backtracking subsets",
        "question": (
            "According to this PDF, how many subsets "
            "can be generated for a set of n elements "
            "using backtracking? Give the formula."
        ),
        "expectedPage": 2,
        "expectedPattern": (
            r"2\s*\^\s*\{?\s*n\s*\}?"
            r"|2\s*\*\*\s*n"
            r"|2\s+to\s+the\s+power\s+of\s+n"
            r"|2\s*ⁿ"
        ),
        "expectedFact": "2^n"
    },

    {
        "name": "PostgreSQL GIN index",
        "question": (
            "Which PostgreSQL index type does this "
            "PDF mention for full-text search? "
            "Give the index type."
        ),
        "expectedPage": 3,
        "expectedPattern": (
            r"\bgin\b"
            r"|generalized inverted index"
        ),
        "expectedFact": "GIN"
    },

    {
        "name": "ORION742 launch year",
        "question": (
            "According to the PDF, what is the "
            "launch year of project ORION742? "
            "Answer with the year only."
        ),
        "expectedPage": 4,
        "expectedPattern": r"\b2042\b",
        "expectedFact": "2042"
    },

    {
        "name": "ORION742 director",
        "question": (
            "According to the PDF, who is the "
            "director of project ORION742? "
            "Answer with the person's name."
        ),
        "expectedPage": 4,
        "expectedPattern": r"\balex\s+morgan\b",
        "expectedFact": "Alex Morgan"
    },

    {
        "name": "ORION742 team size",
        "question": (
            "According to the PDF, what is the "
            "team size of project ORION742? "
            "Answer with the number only."
        ),
        "expectedPage": 4,
        "expectedPattern": r"\b17\b",
        "expectedFact": "17"
    }
]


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

        print(
            f"{GREEN}[PASS]{RESET} {name}"
        )

    else:

        FAILED += 1

        print(
            f"{RED}[FAIL]{RESET} {name}"
        )

        raise RuntimeError(
            f"Required check failed: {name}"
        )


def read_json(path):

    return json.loads(
        path.read_text(encoding="utf-8")
    )


def valid_integer(value):

    return (
        type(value) is int
        and value >= 0
    )


def normalize_answer(text):

    # Preserve mathematical superscript n.
    text = text.replace("ⁿ", "^n")

    text = unicodedata.normalize(
        "NFKC",
        text
    )

    text = text.lower()

    text = text.replace("\\(", "")
    text = text.replace("\\)", "")
    text = text.replace("\\[", "")
    text = text.replace("\\]", "")

    text = text.replace("\\log", "log")
    text = text.replace("\\left", "")
    text = text.replace("\\right", "")

    text = text.replace("$", "")
    text = text.replace("`", "")
    text = text.replace("*", "")

    return " ".join(text.split())


def source_pages(sources):

    return {
        source["pageNumber"]
        for source in sources
    }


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
        "Persistent cache report exists",
        CACHE_REPORT_PATH.is_file()
    )

    metadata = read_json(METADATA_PATH)

    cache_report = read_json(
        CACHE_REPORT_PATH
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
        "Fixture document IDs match",
        metadata["documentId"]
        == cache_report["documentId"]
    )

    require(
        "Persistent cache verified previously",
        cache_report["persistentCacheVerified"]
        is True
        and cache_report["databaseUnchanged"]
        is True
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
# STEP 3: VERIFY DOCUMENT READY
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
        "Original page and chunk counts preserved",
        data.get("totalPages") == EXPECTED_PAGES
        and data.get("totalChunks") == EXPECTED_CHUNKS
    )


# ==========================================
# SSE EVENT PARSER
# ==========================================

def parse_sse(response, started):

    event_name = "message"

    data_lines = []

    for line in response.iter_lines(
        chunk_size=1,
        decode_unicode=True
    ):

        elapsed = time.perf_counter() - started

        if elapsed > STREAM_BUDGET_SECONDS:

            raise TimeoutError(
                "SSE stream exceeded client time budget"
            )

        if line is None:
            continue

        if isinstance(line, bytes):
            line = line.decode("utf-8")

        line = line.rstrip("\r")

        # Empty line terminates an SSE event.
        if line == "":

            if data_lines:

                raw_data = "\n".join(data_lines)

                try:

                    payload = json.loads(raw_data)

                except json.JSONDecodeError as error:

                    raise RuntimeError(
                        "Invalid SSE JSON payload: "
                        + raw_data[:500]
                    ) from error

                yield event_name, payload

            event_name = "message"
            data_lines = []

            continue

        # SSE comments and heartbeat lines.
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
            "Stream ended with an incomplete SSE event"
        )


# ==========================================
# STEP 4: EXECUTE AI STREAM
# 23 CHECKS PER QUESTION
# ==========================================

def test_ai_stream(document_id, case, number):

    heading(
        f"AI TEST {number}/{len(TEST_CASES)}"
        f" - {case['name']}"
    )

    print(f"Question: {case['question']}")

    print(f"Expected fact: {case['expectedFact']}")

    print(f"Expected page: {case['expectedPage']}")

    endpoint = (
        BASE_URL
        + f"/pdf/documents/{document_id}/chat/stream"
    )

    started = time.perf_counter()

    metadata_event = None
    done_event = None

    chunks = []

    event_order = []

    first_chunk_time = None
    metadata_time = None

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

        print(
            f"HTTP status: {response.status_code}"
        )

        if response.status_code != 200:

            print(
                f"Error body: {response.text[:2000]}"
            )

        # CHECK 1
        require(
            "Chat endpoint returned HTTP 200",
            response.status_code == 200
        )

        # CHECK 2
        require(
            "Response uses SSE content type",
            "text/event-stream"
            in response.headers.get(
                "Content-Type",
                ""
            ).lower()
        )

        response.encoding = "utf-8"

        print("\nStreaming AI response:\n")

        for event_name, payload in parse_sse(
            response,
            started
        ):

            if not isinstance(payload, dict):

                raise RuntimeError(
                    "SSE payload must be a JSON object"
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
                        "Chunk arrived before metadata"
                    )

                text = payload.get("text")

                if not isinstance(text, str):

                    raise RuntimeError(
                        "Invalid chunk text"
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

                    print(
                        text,
                        end="",
                        flush=True
                    )

            elif event_name == "done":

                done_event = payload

                # Done is the terminal protocol event.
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
                    f"Unexpected SSE event: {event_name}"
                )

    total_http_time = (
        time.perf_counter() - started
    ) * 1000

    print("\n")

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
        "AI text chunks received",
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
        "Metadata and done document IDs match",
        metadata_event.get("documentId")
        == done_event.get("documentId")
        == document_id
    )

    # CHECK 8
    require(
        "Full-text retrieval strategy verified",
        metadata_event.get("retrievalStrategy")
        == done_event.get("retrievalStrategy")
        == "FULL_TEXT_SEARCH"
    )

    # CHECK 9
    require(
        "Relevant document context found",
        metadata_event.get("relevantContextFound")
        is True
        and done_event.get("relevantContextFound")
        is True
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

    candidate_count = metadata_event.get(
        "candidateCount"
    )

    selected_count = metadata_event.get(
        "selectedChunkCount"
    )

    context_characters = metadata_event.get(
        "contextCharacters"
    )

    # CHECK 11
    require(
        "Candidate count within configured limit",
        valid_integer(candidate_count)
        and 0 < candidate_count
        <= MAX_CANDIDATE_CHUNKS
    )

    # CHECK 12
    require(
        "Selected chunk count is valid",
        valid_integer(selected_count)
        and 0 < selected_count
        <= MAX_SELECTED_CHUNKS
        and selected_count <= candidate_count
        and selected_count
        == done_event.get("selectedChunkCount")
    )

    # CHECK 13
    require(
        "Retrieved context within character limit",
        valid_integer(context_characters)
        and 0 < context_characters
        <= MAX_CONTEXT_CHARACTERS
        and context_characters
        == done_event.get("contextCharacters")
    )

    sources = metadata_event.get("sources")

    # CHECK 14
    require(
        "Valid source references received",
        isinstance(sources, list)
        and len(sources) > 0
        and all(
            isinstance(source, dict)
            and valid_integer(
                source.get("pageNumber")
            )
            and 1 <= source["pageNumber"]
            <= EXPECTED_PAGES
            and valid_integer(
                source.get("selectedChunks")
            )
            and source["selectedChunks"] > 0
            for source in sources
        )
    )

    pages = source_pages(sources)

    # CHECK 15
    require(
        "Expected source page retrieved",
        case["expectedPage"] in pages
    )

    # CHECK 16
    require(
        "Source references remain consistent",
        sources == done_event.get("sources")
        and len(pages) == len(sources)
        and sum(
            source["selectedChunks"]
            for source in sources
        ) == selected_count
    )

    # CHECK 17
    require(
        "Actual AI invocation confirmed",
        done_event.get("aiInvoked") is True
    )

    model = done_event.get("modelUsed")

    # CHECK 18
    require(
        "Gemini model identifier received",
        isinstance(model, str)
        and "gemini" in model.lower()
    )

    final_answer = done_event.get("analysis")

    # CHECK 19
    require(
        "Final answer is nonempty",
        isinstance(final_answer, str)
        and bool(final_answer.strip())
    )

    # CHECK 20
    require(
        "Streamed text matches final answer",
        answer == final_answer
    )

    normalized_answer = normalize_answer(
        final_answer
    )

    # CHECK 21
    require(
        f"Expected factual answer: "
        f"{case['expectedFact']}",
        bool(
            re.search(
                case["expectedPattern"],
                normalized_answer,
                flags=re.IGNORECASE
            )
        )
    )

    timing_fields = [

        "retrievalTimeMs",

        "firstResponseTimeMs",

        "aiProcessingTimeMs",

        "totalTimeMs"
    ]

    # CHECK 22
    require(
        "Server timing metrics are valid",
        all(
            valid_integer(
                done_event.get(field)
            )
            for field in timing_fields
        )
        and valid_integer(
            metadata_event.get("retrievalTimeMs")
        )
        and metadata_event["retrievalTimeMs"]
        == done_event["retrievalTimeMs"]
        and done_event["firstResponseTimeMs"]
        <= done_event["totalTimeMs"]
        and done_event["retrievalTimeMs"]
        <= done_event["totalTimeMs"]
        and done_event["aiProcessingTimeMs"]
        <= done_event["totalTimeMs"]
    )

    # CHECK 23
    require(
        "Client streaming latency measurements valid",
        first_chunk_time is not None
        and metadata_time is not None
        and 0 <= headers_time
        <= metadata_time
        <= first_chunk_time
        <= total_http_time
    )

    result = {

        "name": case["name"],

        "question": case["question"],

        "expectedFact": case["expectedFact"],

        "expectedPage": case["expectedPage"],

        "sourcePages": sorted(pages),

        "modelUsed": model,

        "aiInvoked": True,

        "factVerified": True,

        "candidateCount": candidate_count,

        "selectedChunkCount": selected_count,

        "contextCharacters": context_characters,

        "chunkEvents": event_order.count("chunk"),

        "answerCharacters": len(answer),

        "answer": final_answer,

        "retrievalTimeMs":
            done_event["retrievalTimeMs"],

        "firstResponseTimeMs":
            done_event["firstResponseTimeMs"],

        "aiProcessingTimeMs":
            done_event["aiProcessingTimeMs"],

        "serverTotalTimeMs":
            done_event["totalTimeMs"],

        "httpHeadersTimeMs":
            round(headers_time, 3),

        "clientMetadataTimeMs":
            round(metadata_time, 3),

        "clientFirstChunkTimeMs":
            round(first_chunk_time, 3),

        "clientTotalTimeMs":
            round(total_http_time, 3)
    }

    print("\nAI REQUEST METRICS")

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
        "All six AI questions completed",
        len(results) == len(TEST_CASES)
    )

    require(
        "All expected factual answers verified",
        all(
            result["factVerified"] is True
            and result["aiInvoked"] is True
            for result in results
        )
    )

    retrieval_times = [
        result["retrievalTimeMs"]
        for result in results
    ]

    first_response_times = [
        result["firstResponseTimeMs"]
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

    metrics = {

        "questions": len(results),

        "successfulAiResponses": len(results),

        "verifiedFacts": len(results),

        "factMatchRate": 100.0,

        "modelsUsed": sorted({
            result["modelUsed"]
            for result in results
        }),

        "averageRetrievalTimeMs":
            round(
                statistics.mean(retrieval_times),
                3
            ),

        "averageServerFirstResponseTimeMs":
            round(
                statistics.mean(
                    first_response_times
                ),
                3
            ),

        "averageClientFirstChunkTimeMs":
            round(
                statistics.mean(first_chunk_times),
                3
            ),

        "minimumClientFirstChunkTimeMs":
            min(first_chunk_times),

        "maximumClientFirstChunkTimeMs":
            max(first_chunk_times),

        "averageClientTotalTimeMs":
            round(
                statistics.mean(total_times),
                3
            ),

        "medianClientTotalTimeMs":
            round(
                statistics.median(total_times),
                3
            ),

        "minimumClientTotalTimeMs":
            min(total_times),

        "maximumClientTotalTimeMs":
            max(total_times),

        "totalChunkEvents":
            sum(
                result["chunkEvents"]
                for result in results
            ),

        "maximumContextCharacters":
            max(
                result["contextCharacters"]
                for result in results
            )
    }

    report = {

        "documentId": document_id,

        "streamingVerified": True,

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
        "Gemini streaming report saved",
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
            "GEMINI AI & SSE STREAMING: PASS"
            f"{RESET}"
        )

        return True

    print(
        f"\n{RED}"
        "GEMINI AI & SSE STREAMING: "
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

    results = []

    try:

        heading(
            "DOCUMIND - PHASE 26.2.9 - TEST 08"
        )

        metadata = load_fixtures()

        login(metadata)

        document_id = metadata["documentId"]

        verify_ready(document_id)

        for number, case in enumerate(
            TEST_CASES,
            start=1
        ):

            result = test_ai_stream(
                document_id,
                case,
                number
            )

            results.append(result)

            if number < len(TEST_CASES):

                time.sleep(
                    REQUEST_DELAY_SECONDS
                )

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
            f"HTTP or streaming error: "
            f"{exception}"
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
            f"\nCompleted AI questions: "
            f"{len(results)}/{len(TEST_CASES)}"
        )

    return print_summary(completed)


if __name__ == "__main__":

    sys.exit(
        0 if main() else 1
    )