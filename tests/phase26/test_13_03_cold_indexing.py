import getpass
import json
import os
import statistics
import sys
import threading
import time

from pathlib import Path

import psutil
import requests


# ==========================================
# CONFIGURATION
# ==========================================

TEST_DIR = Path(__file__).resolve().parent

METADATA_PATH = (
    TEST_DIR / "rag_test_metadata.json"
)

UPLOAD_REPORT_PATH = (
    TEST_DIR / "rag_large_upload_result.json"
)

REPORT_PATH = (
    TEST_DIR / "rag_large_indexing_result.json"
)

EXPECTED_PAGES = [100, 500, 1000, 5000]

BACKEND_PORT = 8080

SAMPLE_INTERVAL_SECONDS = 0.25

BASELINE_SAMPLE_SECONDS = 2

MIN_AVAILABLE_RAM = 2 * 1024**3

MAX_DOCUMENT_CHARACTERS = 50_000_000

INDEXING_TIMEOUT_SECONDS = 1900

MIB = 1024**2

# Fixtures: 6
# Authentication: 5
# JVM verification: 4
# Dataset checks: 25 * 4
# Report verification: 2

EXPECTED_CHECKS = 6 + 5 + 4 + 25 * 4 + 2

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


def response_json(response):

    try:

        return response.json()

    except ValueError:

        raise RuntimeError(
            f"Expected JSON, HTTP "
            f"{response.status_code}: "
            f"{response.text[:500]}"
        )


def is_positive_integer(value):

    return (
        isinstance(value, int)
        and not isinstance(value, bool)
        and value > 0
    )


def is_nonnegative_number(value):

    return (
        isinstance(value, (int, float))
        and not isinstance(value, bool)
        and value >= 0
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
        "Large upload report exists",
        UPLOAD_REPORT_PATH.is_file()
    )

    metadata = read_json(METADATA_PATH)

    upload_report = read_json(
        UPLOAD_REPORT_PATH
    )

    require(
        "Previous large upload test verified",
        upload_report.get(
            "largeUploadVerified"
        ) is True
    )

    datasets = upload_report["datasets"]

    require(
        "All four workload sizes available",
        sorted(
            item["expectedPages"]
            for item in datasets
        ) == EXPECTED_PAGES
    )

    require(
        "All stored PDFs verified",
        all(
            item.get("uploadVerified") is True
            and item.get(
                "storedPdfIntegrityVerified"
            ) is True
            for item in datasets
        )
    )

    require(
        "Previous cold index baseline verified",
        upload_report.get(
            "allDocumentsNotReady"
        ) is True
    )

    return metadata, upload_report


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

    data = response_json(response)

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

    profile = response_json(response)

    require(
        "Original account identity verified",
        profile.get("authenticated") is True
        and profile.get("email", "").lower()
        == email.lower()
    )

    return base_url


# ==========================================
# STEP 3 - JVM PROCESS DISCOVERY
# 4 CHECKS
# ==========================================

def find_backend_process():

    heading("STEP 3 - IDENTIFY BACKEND JVM")

    connections = psutil.net_connections(
        kind="tcp"
    )

    candidates = set()

    for connection in connections:

        if (
            connection.status
            == psutil.CONN_LISTEN

            and connection.laddr

            and connection.laddr.port
            == BACKEND_PORT

            and connection.pid is not None
        ):

            candidates.add(connection.pid)

    require(
        "Backend listening on port 8080",
        len(candidates) > 0
    )

    require(
        "Unique backend process identified",
        len(candidates) == 1
    )

    pid = next(iter(candidates))

    process = psutil.Process(pid)

    require(
        "Backend process is Java",
        "java" in process.name().lower()
    )

    require(
        "Backend JVM is running",
        process.is_running()
    )

    print(f"Backend PID: {pid}")

    print(
        f"Backend process: {process.name()}"
    )

    print(
        f"Current JVM RSS: "
        f"{process.memory_info().rss / MIB:.2f} MiB"
    )

    return process


# ==========================================
# JVM MEMORY MONITOR
# ==========================================

class MemoryMonitor:

    def __init__(self, process):

        self.process = process

        self.process_created_at = (
            process.create_time()
        )

        self.samples = []

        self.errors = []

        self.stop_event = threading.Event()

        self.thread = None

        self.started_at = None

        self.low_memory_observed = False

    def sample(self):

        if (
            self.process.create_time()
            != self.process_created_at
        ):

            raise RuntimeError(
                "Backend process identity changed"
            )

        memory = self.process.memory_info()

        system_memory = psutil.virtual_memory()

        private_bytes = getattr(
            memory,
            "private",
            None
        )

        sample = {

            "elapsedMs":
                elapsed_ms(self.started_at),

            "rssMiB":
                round(memory.rss / MIB, 3),

            "privateMiB":
                round(private_bytes / MIB, 3)
                if private_bytes is not None
                else None,

            "availableSystemRamMiB":
                round(
                    system_memory.available / MIB,
                    3
                ),

            "systemRamUsagePercent":
                system_memory.percent
        }

        self.samples.append(sample)

        if (
            system_memory.available
            < MIN_AVAILABLE_RAM
        ):

            if not self.low_memory_observed:

                print(
                    "\nWARNING: Available system RAM "
                    "fell below 2 GiB."
                )

            self.low_memory_observed = True

    def run(self):

        while not self.stop_event.wait(
            SAMPLE_INTERVAL_SECONDS
        ):

            try:

                self.sample()

            except Exception as exception:

                self.errors.append(
                    str(exception)
                )

                return

    def start(self):

        self.started_at = time.perf_counter()

        self.sample()

        self.thread = threading.Thread(

            target=self.run,

            daemon=True
        )

        self.thread.start()

    def stop(self):

        self.stop_event.set()

        if self.thread is not None:

            self.thread.join(timeout=5)

            if self.thread.is_alive():

                self.errors.append(
                    "Memory monitor did not stop"
                )

                return

        try:

            self.sample()

        except Exception as exception:

            self.errors.append(
                str(exception)
            )

    def metrics(self, baseline):

        rss_values = [
            sample["rssMiB"]
            for sample in self.samples
        ]

        private_values = [
            sample["privateMiB"]
            for sample in self.samples
            if sample["privateMiB"] is not None
        ]

        available_ram = [
            sample["availableSystemRamMiB"]
            for sample in self.samples
        ]

        peak_rss = max(rss_values)

        baseline_rss = baseline["rssMiB"]

        baseline_private = baseline["privateMiB"]

        peak_private = (
            max(private_values)
            if private_values
            else None
        )

        return {

            "sampleCount":
                len(self.samples),

            "sampleIntervalMs":
                SAMPLE_INTERVAL_SECONDS * 1000,

            "baselineRssMiB":
                baseline_rss,

            "peakRssMiB":
                peak_rss,

            "rssIncreaseMiB":
                round(
                    max(0, peak_rss - baseline_rss),
                    3
                ),

            "averageRssMiB":
                round(
                    statistics.mean(rss_values),
                    3
                ),

            "finalRssMiB":
                rss_values[-1],

            "baselinePrivateMiB":
                baseline_private,

            "peakPrivateMiB":
                peak_private,

            "privateIncreaseMiB":
                round(
                    max(
                        0,
                        peak_private - baseline_private
                    ),
                    3
                )
                if (
                    peak_private is not None
                    and baseline_private is not None
                )
                else None,

            "minimumAvailableSystemRamMiB":
                min(available_ram),

            "lowMemoryObserved":
                self.low_memory_observed,

            "monitorErrors":
                self.errors
        }


# ==========================================
# BASELINE MEMORY MEASUREMENT
# ==========================================

def measure_baseline(process):

    rss_values = []

    private_values = []

    started = time.perf_counter()

    while (
        time.perf_counter() - started
        < BASELINE_SAMPLE_SECONDS
    ):

        memory = process.memory_info()

        rss_values.append(
            memory.rss / MIB
        )

        private_bytes = getattr(
            memory,
            "private",
            None
        )

        if private_bytes is not None:

            private_values.append(
                private_bytes / MIB
            )

        time.sleep(
            SAMPLE_INTERVAL_SECONDS
        )

    return {

        "rssMiB":
            round(
                statistics.median(rss_values),
                3
            ),

        "privateMiB":
            round(
                statistics.median(private_values),
                3
            )
            if private_values
            else None
    }


# ==========================================
# INDEX ONE DATASET
# 25 CHECKS PER DATASET
# ==========================================

def index_dataset(
    session,
    base_url,
    dataset,
    process
):

    page_count = dataset["expectedPages"]

    document_id = dataset["documentId"]

    expected_size = dataset["fileSizeBytes"]

    expected_characters = (
        dataset["pythonExtractedCharacters"]
    )

    document_url = (
        f"{base_url}/pdf/documents/"
        f"{document_id}"
    )

    heading(
        f"COLD INDEXING - {page_count:,} PAGE PDF"
    )

    # --------------------------------------
    # CHECKS 1-4: PREPARATION BASELINE
    # --------------------------------------

    require(
        "Sufficient available system RAM",
        psutil.virtual_memory().available
        >= MIN_AVAILABLE_RAM
    )

    response = session.get(

        f"{document_url}/status",

        timeout=(10, 30)
    )

    require(
        "Initial document status accessible",
        response.status_code == 200
    )

    initial_status = response_json(response)

    require(
        "Initial document ID matches",
        initial_status.get("documentId")
        == document_id
    )

    require(
        "Cold indexing baseline confirmed",
        initial_status.get("status")
        == "NOT_READY"

        and initial_status.get("ready")
        is False
    )

    # --------------------------------------
    # BASELINE MEMORY
    # --------------------------------------

    baseline = measure_baseline(process)

    print(
        f"Baseline JVM RSS: "
        f"{baseline['rssMiB']:.3f} MiB"
    )

    print(
        f"Indexing {page_count:,} pages..."
    )

    print(
        "Please wait for preparation "
        "to complete."
    )

    monitor = MemoryMonitor(process)

    monitor.start()

    started = time.perf_counter()

    try:

        response = session.post(

            f"{document_url}/prepare",

            timeout=(
                10,
                INDEXING_TIMEOUT_SECONDS
            )
        )

        client_time_ms = elapsed_ms(started)

    finally:

        monitor.stop()

    memory_metrics = monitor.metrics(
        baseline
    )

    # --------------------------------------
    # CHECKS 5-18: PREPARATION RESPONSE
    # --------------------------------------

    require(
        "Index preparation successful",
        response.status_code == 200
    )

    preparation = response_json(response)

    require(
        "Prepared document ID matches",
        preparation.get("documentId")
        == document_id
    )

    require(
        "Prepared index is READY",
        preparation.get("status")
        == "READY"
    )

    require(
        "Actual cold indexing performed",
        preparation.get("cacheHit")
        is False
    )

    require(
        "Index schema version valid",
        is_positive_integer(
            preparation.get("schemaVersion")
        )
    )

    require(
        "Indexed PDF size matches original",
        preparation.get("fileSizeBytes")
        == expected_size
    )

    require(
        "Total page count matches",
        preparation.get("totalPages")
        == page_count
    )

    require(
        "Every document page processed",
        preparation.get("processedPages")
        == page_count
    )

    require(
        "All pages contain meaningful text",
        preparation.get("pagesWithText")
        == page_count
    )

    require(
        "No unexpected empty pages",
        preparation.get("pagesWithoutText")
        == 0
    )

    extracted_characters = preparation.get(
        "extractedCharacters"
    )

    require(
        "Extracted character count valid",
        is_positive_integer(
            extracted_characters
        )
        and extracted_characters
        <= MAX_DOCUMENT_CHARACTERS
    )

    character_ratio = (
        extracted_characters
        / expected_characters
    )

    require(
        "Extracted text volume within 5% "
        "of fixture reference",
        0.95 <= character_ratio <= 1.05
    )

    total_chunks = preparation.get(
        "totalChunks"
    )

    require(
        "Multiple chunks generated per page "
        "on average",
        is_positive_integer(total_chunks)
        and total_chunks > page_count
    )

    indexed_characters = preparation.get(
        "indexedCharacters"
    )

    require(
        "Indexed character count valid",
        is_positive_integer(
            indexed_characters
        )
        and indexed_characters
        <= total_chunks * 2400
    )

    # --------------------------------------
    # CHECKS 19-20: SERVER TIMINGS
    # --------------------------------------

    preparation_time = preparation.get(
        "preparationTimeMs"
    )

    request_time = preparation.get(
        "requestTimeMs"
    )

    require(
        "Server preparation timing valid",
        is_positive_integer(
            preparation_time
        )
    )

    require(
        "Server request timing consistent",
        is_nonnegative_number(request_time)
        and request_time >= preparation_time
    )

    # --------------------------------------
    # CHECKS 21-23: PERSISTED INDEX STATUS
    # --------------------------------------

    response = session.get(

        f"{document_url}/status",

        timeout=(10, 30)
    )

    require(
        "Final document status accessible",
        response.status_code == 200
    )

    final_status = response_json(response)

    require(
        "Persisted document index READY",
        final_status.get("ready") is True
        and final_status.get("status")
        == "READY"
    )

    consistent_fields = [

        "documentId",

        "schemaVersion",

        "fileSizeBytes",

        "totalPages",

        "processedPages",

        "totalChunks",

        "indexedCharacters",

        "preparationTimeMs",

        "completedAt"
    ]

    require(
        "Persisted index counters match "
        "preparation response",
        all(
            final_status.get(field)
            == preparation.get(field)

            for field in consistent_fields
        )
        and bool(
            final_status.get("completedAt")
        )
    )

    # --------------------------------------
    # CHECKS 24-25: MEMORY MONITORING
    # --------------------------------------

    require(
        "JVM memory sampling completed",
        len(monitor.samples) >= 2
        and not monitor.errors
    )

    require(
        "Backend remained alive during indexing",
        process.is_running()
        and process.create_time()
        == monitor.process_created_at
    )

    # --------------------------------------
    # PERFORMANCE METRICS
    # --------------------------------------

    preparation_seconds = (
        preparation_time / 1000
    )

    metrics = {

        "pages":
            page_count,

        "fileSizeBytes":
            expected_size,

        "fileSizeMiB":
            dataset["fileSizeMiB"],

        "pythonReferenceCharacters":
            expected_characters,

        "javaExtractedCharacters":
            extracted_characters,

        "characterVolumeMatchPercent":
            round(character_ratio * 100, 3),

        "indexedCharacters":
            indexed_characters,

        "totalChunks":
            total_chunks,

        "averageChunksPerPage":
            round(
                total_chunks / page_count,
                3
            ),

        "serverPreparationTimeMs":
            preparation_time,

        "serverRequestTimeMs":
            request_time,

        "clientRequestTimeMs":
            client_time_ms,

        "pagesPerSecond":
            round(
                page_count / preparation_seconds,
                3
            ),

        "extractedCharactersPerSecond":
            round(
                extracted_characters
                / preparation_seconds,
                3
            ),

        "chunksPerSecond":
            round(
                total_chunks / preparation_seconds,
                3
            ),

        "memory":
            memory_metrics
    }

    result = {

        **dataset,

        "coldIndexingVerified": True,

        "indexStatus": "READY",

        "preparationResponse": preparation,

        "finalStatus": final_status,

        "indexingMetrics": metrics,

        "memorySamples": monitor.samples
    }

    print("\nINDEXING PERFORMANCE")

    print(
        json.dumps(
            metrics,
            indent=4
        )
    )

    return result


# ==========================================
# SAVE REPORT
# 2 CHECKS
# ==========================================

def save_report(
    upload_report,
    process,
    results
):

    heading("SAVE COLD INDEXING REPORT")

    total_pages = sum(
        item["expectedPages"]
        for item in results
    )

    total_characters = sum(
        item["indexingMetrics"][
            "javaExtractedCharacters"
        ]
        for item in results
    )

    total_chunks = sum(
        item["indexingMetrics"]["totalChunks"]
        for item in results
    )

    total_preparation_ms = sum(
        item["indexingMetrics"][
            "serverPreparationTimeMs"
        ]
        for item in results
    )

    total_client_ms = sum(
        item["indexingMetrics"][
            "clientRequestTimeMs"
        ]
        for item in results
    )

    report = {

        "runId":
            upload_report["runId"],

        "coldIndexingVerified":
            True,

        "allDocumentsReady":
            True,

        "backendPid":
            process.pid,

        "datasetCount":
            len(results),

        "metrics": {

            "totalPages":
                total_pages,

            "totalExtractedCharacters":
                total_characters,

            "totalChunks":
                total_chunks,

            "totalServerPreparationTimeMs":
                total_preparation_ms,

            "totalClientRequestTimeMs":
                round(total_client_ms, 3),

            "aggregatePagesPerSecond":
                round(
                    total_pages
                    / (total_preparation_ms / 1000),
                    3
                ),

            "maximumObservedJvmRssMiB":
                max(
                    item["indexingMetrics"][
                        "memory"
                    ]["peakRssMiB"]

                    for item in results
                ),

            "minimumAvailableSystemRamMiB":
                min(
                    item["indexingMetrics"][
                        "memory"
                    ]["minimumAvailableSystemRamMiB"]

                    for item in results
                ),

            "lowMemoryObserved":
                any(
                    item["indexingMetrics"][
                        "memory"
                    ]["lowMemoryObserved"]

                    for item in results
                )
        },

        "datasets":
            results
    }

    REPORT_PATH.write_text(

        json.dumps(report, indent=4),

        encoding="utf-8"
    )

    require(
        "Cold indexing report saved",
        REPORT_PATH.is_file()
    )

    require(
        "Saved report integrity verified",
        read_json(REPORT_PATH) == report
    )

    print("\nSCALABILITY SUMMARY")

    print("-" * 90)

    print(
        f"{'Pages':>8} | "
        f"{'Chunks':>9} | "
        f"{'Time (s)':>10} | "
        f"{'Pages/s':>10} | "
        f"{'Peak RSS MiB':>14}"
    )

    print("-" * 90)

    for item in results:

        metrics = item["indexingMetrics"]

        print(
            f"{metrics['pages']:>8,} | "
            f"{metrics['totalChunks']:>9,} | "
            f"{metrics['serverPreparationTimeMs'] / 1000:>10.3f} | "
            f"{metrics['pagesPerSecond']:>10.3f} | "
            f"{metrics['memory']['peakRssMiB']:>14.3f}"
        )

    print("-" * 90)

    print("\nAGGREGATE METRICS")

    print(
        json.dumps(
            report["metrics"],
            indent=4
        )
    )

    print(f"\nReport path: {REPORT_PATH}")


# ==========================================
# PARTIAL REPORT
# ==========================================

def save_partial_report(results):

    if not results:

        return

    partial_path = (
        TEST_DIR
        / "rag_large_indexing_partial.json"
    )

    partial_path.write_text(

        json.dumps({

            "coldIndexingVerified": False,

            "completedDatasets": len(results),

            "datasets": results

        }, indent=4),

        encoding="utf-8"
    )

    print(
        f"Partial report saved: {partial_path}"
    )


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
            "LARGE PDF COLD INDEXING & MEMORY: PASS"
            f"{RESET}"
        )

    else:

        print(
            f"\n{RED}"
            "LARGE PDF COLD INDEXING & MEMORY: "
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

    results = []

    try:

        heading(
            "DOCUMIND - TEST 13.6 - "
            "COLD INDEXING & JVM MEMORY"
        )

        metadata, upload_report = load_fixtures()

        with requests.Session() as session:

            base_url = authenticate(
                session,
                metadata
            )

            process = find_backend_process()

            for dataset in sorted(

                upload_report["datasets"],

                key=lambda item:
                    item["expectedPages"]

            ):

                result = index_dataset(

                    session,

                    base_url,

                    dataset,

                    process
                )

                results.append(result)

                # Preserve completed results even
                # if a later workload fails.

                save_partial_report(results)

                if result["indexingMetrics"][
                    "memory"
                ]["lowMemoryObserved"]:

                    raise RuntimeError(
                        "Low system RAM observed. "
                        "Remaining workloads stopped."
                    )

                # Allow a short interval before
                # measuring the next workload.

                time.sleep(2)

        save_report(

            upload_report,

            process,

            results
        )

        completed = True

    except (Exception, KeyboardInterrupt) as exception:

        if FAILED == 0:

            FAILED += 1

        print(
            f"\n{RED}"
            f"{type(exception).__name__}: "
            f"{exception}"
            f"{RESET}"
        )

        save_partial_report(results)

    return print_summary(completed)


if __name__ == "__main__":

    sys.exit(
        0 if main() else 1
    )