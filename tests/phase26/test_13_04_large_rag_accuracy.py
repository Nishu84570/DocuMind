import getpass
import json
import re
import statistics
import sys
import time
import uuid

from pathlib import Path

import requests


# ==========================================
# CONFIGURATION
# ==========================================

TEST_DIR = Path(__file__).resolve().parent

METADATA_PATH = (
    TEST_DIR / "rag_test_metadata.json"
)

INDEX_REPORT_PATH = (
    TEST_DIR / "rag_large_indexing_result.json"
)

REPORT_PATH = (
    TEST_DIR / "rag_large_rag_result.json"
)

EXPECTED_PAGES = [100, 500, 1000, 5000]

MAX_CONTEXT_CHARACTERS = 24000

MAX_SELECTED_CHUNKS = 12

MAX_CANDIDATES = 40

REQUEST_TIMEOUT = 200

REQUEST_DELAY_SECONDS = 2

EXPECTED_CHECKS = (
    6
    + 5
    + 12 * 20
    + 4 * 10
    + 2
)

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


def check(name, condition):

    global PASSED, FAILED

    if condition:

        PASSED += 1

        print(f"{GREEN}[PASS]{RESET} {name}")

    else:

        FAILED += 1

        print(f"{RED}[FAIL]{RESET} {name}")

    return bool(condition)


def require(name, condition):

    if not check(name, condition):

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


def nonnegative_number(value):

    return (
        isinstance(value, (int, float))
        and not isinstance(value, bool)
        and value >= 0
    )


def positive_integer(value):

    return (
        isinstance(value, int)
        and not isinstance(value, bool)
        and value > 0
    )


def normalize_text(text):

    return " ".join(
        str(text).casefold().split()
    )


def contains_number(text, number):

    return re.search(
        rf"(?<!\d){number}(?!\d)",
        text
    ) is not None


def source_pages(data):

    sources = data.get("sources")

    if not isinstance(sources, list):

        return []

    return [
        item.get("pageNumber")

        for item in sources

        if isinstance(item, dict)
    ]


# ==========================================
# STEP 1 - LOAD FIXTURES
# 6 CHECKS
# ==========================================

def load_fixtures():

    heading("STEP 1 - LOAD INDEXED DATASETS")

    require(
        "Original account metadata exists",
        METADATA_PATH.is_file()
    )

    require(
        "Cold indexing report exists",
        INDEX_REPORT_PATH.is_file()
    )

    metadata = read_json(METADATA_PATH)

    report = read_json(INDEX_REPORT_PATH)

    require(
        "Cold indexing benchmark verified",
        report.get("coldIndexingVerified")
        is True
    )

    require(
        "All document indexes READY",
        report.get("allDocumentsReady")
        is True
    )

    datasets = report["datasets"]

    require(
        "All four expected datasets available",
        sorted(
            item["expectedPages"]
            for item in datasets
        ) == EXPECTED_PAGES
    )

    require(
        "All twelve controlled fact locations available",
        all(
            len(item.get("facts", [])) == 3
            and item.get("coldIndexingVerified")
            is True

            for item in datasets
        )
    )

    return metadata, report


# ==========================================
# STEP 2 - AUTHENTICATION
# 5 CHECKS
# ==========================================

def authenticate(session, metadata):

    heading("STEP 2 - AUTHENTICATE OWNER")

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

    data = response.json()

    token = data.get("token")

    require(
        "Authentication token received",
        isinstance(token, str)
        and bool(token.strip())
    )

    require(
        "JWT structure valid",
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

    profile = response.json()

    require(
        "Original account identity verified",
        profile.get("authenticated") is True
        and profile.get("email", "").lower()
        == email.lower()
    )

    return base_url


# ==========================================
# SSE STREAM PARSER
# ==========================================

def stream_chat(
    session,
    base_url,
    document_id,
    question
):

    url = (
        f"{base_url}/pdf/documents/"
        f"{document_id}/chat/stream"
    )

    started = time.perf_counter()

    result = {

        "httpStatus": None,

        "contentType": "",

        "metadata": None,

        "metadataCount": 0,

        "done": None,

        "doneCount": 0,

        "errors": [],

        "chunks": [],

        "eventNames": [],

        "firstChunkTimeMs": None,

        "clientTotalTimeMs": None
    }

    def handle_event(event_name, data_lines):

        if not data_lines:

            return

        raw_data = "\n".join(data_lines)

        try:

            data = json.loads(raw_data)

        except ValueError:

            result["errors"].append({

                "code": "INVALID_EVENT_JSON",

                "message": raw_data[:300]
            })

            return

        result["eventNames"].append(
            event_name
        )

        if event_name == "metadata":

            result["metadataCount"] += 1

            result["metadata"] = data

        elif event_name == "chunk":

            text = data.get("text", "")

            if not isinstance(text, str):

                result["errors"].append({

                    "code": "INVALID_CHUNK",

                    "message": "Chunk text is not a string"
                })

                return

            if (
                text.strip()
                and result["firstChunkTimeMs"] is None
            ):

                result["firstChunkTimeMs"] = (
                    elapsed_ms(started)
                )

            result["chunks"].append(text)

        elif event_name == "done":

            result["doneCount"] += 1

            result["done"] = data

        elif event_name == "error":

            result["errors"].append(data)

    try:

        with session.post(

            url,

            json={
                "question": question
            },

            headers={

                "Accept": "text/event-stream"
            },

            stream=True,

            timeout=(10, REQUEST_TIMEOUT)

        ) as response:

            result["httpStatus"] = (
                response.status_code
            )

            result["contentType"] = (
                response.headers.get(
                    "Content-Type", ""
                )
            )

            if response.status_code != 200:

                result["errors"].append({

                    "code": "HTTP_ERROR",

                    "message": response.text[:500]
                })

                return result

            response.encoding = "utf-8"

            event_name = "message"

            data_lines = []

            for line in response.iter_lines(

                chunk_size=256,

                decode_unicode=True

            ):

                if line is None:

                    continue

                if line == "":

                    handle_event(
                        event_name,
                        data_lines
                    )

                    event_name = "message"

                    data_lines = []

                    continue

                if line.startswith(":"):

                    continue

                if line.startswith("event:"):

                    event_name = (
                        line[6:].strip()
                    )

                elif line.startswith("data:"):

                    value = line[5:]

                    if value.startswith(" "):

                        value = value[1:]

                    data_lines.append(value)

            if data_lines:

                handle_event(
                    event_name,
                    data_lines
                )

    except requests.RequestException as error:

        result["errors"].append({

            "code": "NETWORK_ERROR",

            "message": str(error)
        })

    finally:

        result["clientTotalTimeMs"] = (
            elapsed_ms(started)
        )

    return result


# ==========================================
# FACT ACCURACY VALIDATION
# ==========================================

def validate_facts(answer, fact):

    normalized = normalize_text(answer)

    return {

        "codenameMatched":

            normalize_text(
                fact["codename"]
            ) in normalized,

        "launchYearMatched":

            contains_number(
                normalized,
                fact["launchYear"]
            ),

        "teamSizeMatched":

            contains_number(
                normalized,
                fact["teamSize"]
            ),

        "directorMatched":

            normalize_text(
                fact["director"]
            ) in normalized
    }


# ==========================================
# FACT RETRIEVAL
# 20 CHECKS PER QUESTION
# ==========================================

def test_fact(
    session,
    base_url,
    dataset,
    fact
):

    pages = dataset["expectedPages"]

    document_id = dataset["documentId"]

    expected_page = fact["pageNumber"]

    expected_chunks = dataset[
        "indexingMetrics"
    ]["totalChunks"]

    heading(

        f"FACT RETRIEVAL - {pages:,} PAGES "
        f"- {fact['position']} "
        f"- PAGE {expected_page:,}"
    )

    # Use the unique marker as the complete
    # question to isolate lexical retrieval.
    #
    # The marker identifies a record containing
    # codename, launch year, team size and director.

    question = f"For research identifier {fact['marker']}, provide the project codename, launch year, team size and project director."

    print(f"Question: {question}")

    failed_before = FAILED

    stream = stream_chat(

        session,

        base_url,

        document_id,

        question
    )

    metadata = stream["metadata"] or {}

    done = stream["done"] or {}

    answer = "".join(stream["chunks"])

    retrieved_pages = source_pages(metadata)

    final_pages = source_pages(done)

    matches = validate_facts(
        answer,
        fact
    )

    # --------------------------------------
    # CHECKS 1-6: STREAM INTEGRITY
    # --------------------------------------

    check(
        "HTTP request successful",
        stream["httpStatus"] == 200
    )

    check(
        "SSE content type verified",
        "text/event-stream"
        in stream["contentType"].lower()
    )

    check(
        "Exactly one metadata event received",
        stream["metadataCount"] == 1
    )

    check(
        "Exactly one completion event received",
        stream["doneCount"] == 1
    )

    check(
        "No stream errors",
        not stream["errors"]
    )

    events = stream["eventNames"]

    check(
        "Metadata first and completion last",
        bool(events)
        and events[0] == "metadata"
        and events[-1] == "done"
        and "chunk" in events
    )

    # --------------------------------------
    # CHECKS 7-13: RETRIEVAL INTEGRITY
    # --------------------------------------

    check(
        "Document identity consistent",
        metadata.get("documentId")
        == document_id
        and done.get("documentId")
        == document_id
    )

    check(
        "Full-text retrieval strategy used",
        metadata.get("retrievalStrategy")
        == "FULL_TEXT_SEARCH"
        and done.get("retrievalStrategy")
        == "FULL_TEXT_SEARCH"
    )

    check(
        "Relevant context found",
        metadata.get("relevantContextFound")
        is True
        and done.get("relevantContextFound")
        is True
    )

    check(
        "Correct document page and chunk totals",
        metadata.get("totalDocumentPages")
        == pages
        and metadata.get("totalDocumentChunks")
        == expected_chunks
        and done.get("totalDocumentPages")
        == pages
        and done.get("totalDocumentChunks")
        == expected_chunks
    )

    check(
        "Candidate and selected chunk limits respected",
        positive_integer(
            metadata.get("candidateCount")
        )
        and positive_integer(
            metadata.get("selectedChunkCount")
        )
        and metadata["selectedChunkCount"]
        <= metadata["candidateCount"]
        <= MAX_CANDIDATES
        and metadata["selectedChunkCount"]
        <= MAX_SELECTED_CHUNKS
        and done.get("selectedChunkCount")
        == metadata["selectedChunkCount"]
    )

    check(
        "Retrieved context within configured limit",
        positive_integer(
            metadata.get("contextCharacters")
        )
        and metadata["contextCharacters"]
        <= MAX_CONTEXT_CHARACTERS
        and done.get("contextCharacters")
        == metadata["contextCharacters"]
    )

    check(
        "Correct source page retrieved",
        expected_page in retrieved_pages
        and expected_page in final_pages
        and retrieved_pages == final_pages
        and all(
            isinstance(page, int)
            and 1 <= page <= pages

            for page in retrieved_pages
        )
    )

    # --------------------------------------
    # CHECKS 14-16: AI AND TIMINGS
    # --------------------------------------

    model = done.get("modelUsed")

    check(
        "Gemini invocation reported",
        done.get("aiInvoked") is True
        and isinstance(model, str)
        and "gemini" in model.lower()
    )

    check(
        "Nonempty streamed answer matches final answer",
        bool(answer.strip())
        and isinstance(
            done.get("analysis"),
            str
        )
        and answer.strip()
        == done["analysis"].strip()
    )

    check(
        "Retrieval and streaming timings valid",
        nonnegative_number(
            metadata.get("retrievalTimeMs")
        )
        and nonnegative_number(
            done.get("retrievalTimeMs")
        )
        and nonnegative_number(
            stream["firstChunkTimeMs"]
        )
        and nonnegative_number(
            stream["clientTotalTimeMs"]
        )
        and stream["firstChunkTimeMs"]
        <= stream["clientTotalTimeMs"]
    )

    # --------------------------------------
    # CHECKS 17-20: CONTROLLED FACTS
    # --------------------------------------

    check(
        f"Project codename: {fact['codename']}",
        matches["codenameMatched"]
    )

    check(
        f"Launch year: {fact['launchYear']}",
        matches["launchYearMatched"]
    )

    check(
        f"Team size: {fact['teamSize']}",
        matches["teamSizeMatched"]
    )

    check(
        f"Project director: {fact['director']}",
        matches["directorMatched"]
    )

    result = {

        "documentId": document_id,

        "pages": pages,

        "position": fact["position"],

        "question": question,

        "expectedFact": fact,

        "expectedSourcePage": expected_page,

        "retrievedSourcePages": retrieved_pages,

        "sourcePageMatched":
            expected_page in retrieved_pages,

        "factMatches": matches,

        "allFactsMatched":
            all(matches.values()),

        "passed":
            FAILED == failed_before,

        "answer": answer,

        "modelUsed": model,

        "aiInvoked":
            done.get("aiInvoked"),

        "contextCharacters":
            metadata.get("contextCharacters"),

        "selectedChunks":
            metadata.get("selectedChunkCount"),

        "retrievalTimeMs":
            metadata.get("retrievalTimeMs"),

        "clientFirstChunkTimeMs":
            stream["firstChunkTimeMs"],

        "clientTotalTimeMs":
            stream["clientTotalTimeMs"],

        "chunkEvents":
            len(stream["chunks"]),

        "errors":
            stream["errors"]
    }

    print("\nAI ANSWER")

    print(answer or "[EMPTY ANSWER]")

    print("\nPERFORMANCE")

    print(json.dumps({

        "sourcePages": retrieved_pages,

        "contextCharacters":
            result["contextCharacters"],

        "retrievalTimeMs":
            result["retrievalTimeMs"],

        "firstChunkTimeMs":
            result["clientFirstChunkTimeMs"],

        "totalTimeMs":
            result["clientTotalTimeMs"],

        "factsMatched":
            sum(matches.values())

    }, indent=4))

    return result


# ==========================================
# NO-MATCH RETRIEVAL
# 10 CHECKS PER DATASET
# ==========================================

def test_no_match(
    session,
    base_url,
    dataset
):

    pages = dataset["expectedPages"]

    document_id = dataset["documentId"]

    heading(
        f"NO-MATCH RETRIEVAL - {pages:,} PAGES"
    )

    question = (
        "ZZQABSENT"
        + uuid.uuid4().hex.upper()
    )

    failed_before = FAILED

    stream = stream_chat(

        session,

        base_url,

        document_id,

        question
    )

    metadata = stream["metadata"] or {}

    done = stream["done"] or {}

    answer = "".join(stream["chunks"])

    check(
        "No-match request successful",
        stream["httpStatus"] == 200
    )

    check(
        "No-match SSE metadata and done received",
        stream["metadataCount"] == 1
        and stream["doneCount"] == 1
        and not stream["errors"]
    )

    check(
        "No-match document identity verified",
        metadata.get("documentId")
        == document_id
        and done.get("documentId")
        == document_id
    )

    check(
        "No relevant context strategy selected",
        metadata.get("retrievalStrategy")
        == "NO_RELEVANT_CONTEXT"
        and done.get("retrievalStrategy")
        == "NO_RELEVANT_CONTEXT"
    )

    check(
        "Relevant context explicitly absent",
        metadata.get("relevantContextFound")
        is False
        and done.get("relevantContextFound")
        is False
    )

    check(
        "No candidate or selected chunks",
        metadata.get("candidateCount") == 0
        and metadata.get("selectedChunkCount")
        == 0
        and done.get("selectedChunkCount") == 0
    )

    check(
        "No context sent for unmatched query",
        metadata.get("contextCharacters") == 0
        and done.get("contextCharacters") == 0
    )

    check(
        "No unrelated source references",
        metadata.get("sources") == []
        and done.get("sources") == []
    )

    check(
        "AI bypass reported by backend",
        done.get("aiInvoked") is False
        and done.get("modelUsed") == "NONE"
    )

    check(
        "Safe no-match response returned",
        "couldn't find sufficiently relevant"
        in normalize_text(answer)
        and isinstance(
            done.get("analysis"),
            str
        )
        and answer.strip()
        == done["analysis"].strip()
    )

    result = {

        "documentId": document_id,

        "pages": pages,

        "question": question,

        "passed":
            FAILED == failed_before,

        "aiInvoked":
            done.get("aiInvoked"),

        "modelUsed":
            done.get("modelUsed"),

        "retrievalTimeMs":
            metadata.get("retrievalTimeMs"),

        "clientTotalTimeMs":
            stream["clientTotalTimeMs"],

        "answer": answer,

        "errors":
            stream["errors"]
    }

    print(
        f"Retrieval time: "
        f"{result['retrievalTimeMs']} ms"
    )

    print(
        f"Client total time: "
        f"{result['clientTotalTimeMs']} ms"
    )

    return result


# ==========================================
# METRIC AGGREGATION
# ==========================================

def average(values):

    valid = [

        value

        for value in values

        if nonnegative_number(value)
    ]

    return (
        round(statistics.mean(valid), 3)
        if valid else None
    )


def build_metrics(
    fact_results,
    no_match_results
):

    fact_count = sum(

        len(item["factMatches"])

        for item in fact_results
    )

    matched_facts = sum(

        sum(item["factMatches"].values())

        for item in fact_results
    )

    source_matches = sum(

        item["sourcePageMatched"]

        for item in fact_results
    )

    successful_ai = [

        item

        for item in fact_results

        if item["aiInvoked"] is True
        and not item["errors"]
        and bool(item["answer"].strip())
    ]

    context_values = [

        item["contextCharacters"]

        for item in fact_results

        if positive_integer(
            item["contextCharacters"]
        )
    ]

    return {

        "factQuestions":
            len(fact_results),

        "successfulAiResponses":
            len(successful_ai),

        "fullyPassedFactQuestions":
            sum(
                item["passed"]
                for item in fact_results
            ),

        "totalExpectedFacts":
            fact_count,

        "matchedFacts":
            matched_facts,

        "factValueMatchRate":
            round(
                matched_facts / fact_count * 100,
                3
            )
            if fact_count else 0,

        "sourcePageMatches":
            source_matches,

        "sourcePageMatchRate":
            round(
                source_matches
                / len(fact_results) * 100,
                3
            )
            if fact_results else 0,

        "averageRetrievalTimeMs":
            average([
                item["retrievalTimeMs"]
                for item in successful_ai
            ]),

        "averageClientFirstChunkTimeMs":
            average([
                item["clientFirstChunkTimeMs"]
                for item in successful_ai
            ]),

        "averageClientTotalTimeMs":
            average([
                item["clientTotalTimeMs"]
                for item in successful_ai
            ]),

        "maximumContextCharacters":
            max(context_values)
            if context_values else 0,

        "modelsUsed":
            sorted({
                item["modelUsed"]
                for item in successful_ai
                if isinstance(
                    item["modelUsed"], str
                )
            }),

        "noMatchQuestions":
            len(no_match_results),

        "successfulNoMatchQuestions":
            sum(
                item["passed"]
                for item in no_match_results
            ),

        "reportedAiBypasses":
            sum(
                item["aiInvoked"] is False
                for item in no_match_results
            ),

        "averageNoMatchRetrievalTimeMs":
            average([
                item["retrievalTimeMs"]
                for item in no_match_results
                if item["passed"]
            ]),

        "averageNoMatchClientTimeMs":
            average([
                item["clientTotalTimeMs"]
                for item in no_match_results
                if item["passed"]
            ])
    }


# ==========================================
# SAVE REPORT
# ==========================================

def save_report(
    index_report,
    fact_results,
    no_match_results,
    completed
):

    metrics = build_metrics(

        fact_results,

        no_match_results
    )

    report = {

        "runId":
            index_report["runId"],

        "largeRagAccuracyVerified":

            completed

            and FAILED == 0

            and PASSED == EXPECTED_CHECKS - 2

            and len(fact_results) == 12

            and len(no_match_results) == 4,

        "executionCompleted":
            completed,

        "metrics":
            metrics,

        "factResults":
            fact_results,

        "noMatchResults":
            no_match_results
    }

    REPORT_PATH.write_text(

        json.dumps(
            report,
            indent=4,
            ensure_ascii=False
        ),

        encoding="utf-8"
    )

    if completed:

        check(
            "Large RAG report saved",
            REPORT_PATH.is_file()
        )

        check(
            "Saved report integrity verified",
            read_json(REPORT_PATH) == report
        )

    heading("LARGE RAG PERFORMANCE METRICS")

    print(
        json.dumps(metrics, indent=4)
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

    rate = (
        PASSED / total * 100
        if total else 0
    )

    print(f"Expected checks : {EXPECTED_CHECKS}")
    print(f"Total checks    : {total}")
    print(f"Passed          : {PASSED}")
    print(f"Failed          : {FAILED}")
    print(f"Success rate    : {rate:.2f}%")
    print(f"Elapsed time    : {elapsed:.2f} seconds")

    success = (

        completed

        and FAILED == 0

        and total == EXPECTED_CHECKS
    )

    if success:

        print(

            f"\n{GREEN}"

            "LARGE DOCUMENT RAG ACCURACY: PASS"

            f"{RESET}"
        )

    else:

        print(

            f"\n{RED}"

            "LARGE DOCUMENT RAG ACCURACY: "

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

    index_report = None

    fact_results = []

    no_match_results = []

    try:

        heading(

            "DOCUMIND - TEST 13.7 - "

            "LARGE DOCUMENT RAG ACCURACY"
        )

        metadata, index_report = load_fixtures()

        with requests.Session() as session:

            base_url = authenticate(

                session,

                metadata
            )

            for dataset in sorted(

                index_report["datasets"],

                key=lambda item:
                    item["expectedPages"]

            ):

                for fact in dataset["facts"]:

                    result = test_fact(

                        session,

                        base_url,

                        dataset,

                        fact
                    )

                    fact_results.append(result)

                    if result["errors"]:

                        print(
                            "\nStream errors:"
                        )

                        print(
                            json.dumps(
                                result["errors"],
                                indent=4
                            )
                        )

                    time.sleep(
                        REQUEST_DELAY_SECONDS
                    )

                no_match_result = test_no_match(

                    session,

                    base_url,

                    dataset
                )

                no_match_results.append(
                    no_match_result
                )

        completed = True

    except (Exception, KeyboardInterrupt) as error:

        if FAILED == 0:

            FAILED += 1

        print(

            f"\n{RED}"

            f"{type(error).__name__}: {error}"

            f"{RESET}"
        )

    if index_report is not None:

        try:

            save_report(

                index_report,

                fact_results,

                no_match_results,

                completed
            )

        except Exception as error:

            FAILED += 1

            completed = False

            print(
                f"Report save failed: {error}"
            )

    return print_summary(completed)


if __name__ == "__main__":

    sys.exit(
        0 if main() else 1
    )
