import hashlib
import json
import shutil
import statistics
import sys
import time
import uuid

from pathlib import Path

import fitz
import psutil


# ==========================================
# CONFIGURATION
# ==========================================

TEST_DIR = Path(__file__).resolve().parent

FIXTURE_DIR = (
    Path.home()
    / "DocuMindStressTests"
    / "phase26_large_rag"
)

REPORT_PATH = (
    TEST_DIR / "rag_large_fixture_metadata.json"
)

DATASET_SIZES = [100, 500, 1000, 5000]

MIN_AVAILABLE_RAM = 2 * 1024**3

MIN_FREE_DISK = 5 * 1024**3

MAX_DOCUMENT_CHARACTERS = 50_000_000

MAX_PAGE_CHARACTERS = 250_000

HASH_BUFFER_SIZE = 1024 * 1024

EXPECTED_CHECKS = 45

PASSED = 0
FAILED = 0

STARTED_AT = time.perf_counter()

GREEN = "\033[92m"
RED = "\033[91m"
CYAN = "\033[96m"
RESET = "\033[0m"


# ==========================================
# SEARCHABLE TOPICS
# ==========================================

TOPICS = [
    "Binary Search",
    "Backtracking",
    "Dynamic Programming",
    "Graph Algorithms",
    "Database Indexing",
    "Distributed Systems",
    "Operating Systems",
    "Computer Networks",
    "Machine Learning",
    "Linear Algebra",
    "Probability Theory",
    "Numerical Analysis",
    "Software Engineering",
    "Data Structures",
    "Concurrent Programming",
    "Information Retrieval"
]

TERMS = [
    "validation",
    "consistency",
    "optimization",
    "execution",
    "reliability",
    "scalability",
    "performance",
    "verification",
    "complexity",
    "efficiency",
    "correctness",
    "measurement"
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


def sha256_file(path):

    digest = hashlib.sha256()

    with path.open("rb") as file:

        while True:

            block = file.read(
                HASH_BUFFER_SIZE
            )

            if not block:
                break

            digest.update(block)

    return digest.hexdigest()


def available_ram():

    return psutil.virtual_memory().available


def process_memory_mib():

    return round(
        psutil.Process().memory_info().rss
        / 1024**2,
        3
    )


# ==========================================
# STEP 1 - PREFLIGHT
# 3 CHECKS
# ==========================================

def preflight():

    heading("STEP 1 - RESOURCE PREFLIGHT")

    FIXTURE_DIR.mkdir(
        parents=True,
        exist_ok=True
    )

    require(
        "Fixture directory available",
        FIXTURE_DIR.is_dir()
    )

    require(
        "Sufficient available RAM",
        available_ram() >= MIN_AVAILABLE_RAM
    )

    require(
        "Sufficient free disk space",
        shutil.disk_usage(
            FIXTURE_DIR
        ).free >= MIN_FREE_DISK
    )

    print(
        f"Available RAM: "
        f"{available_ram() / 1024**3:.2f} GiB"
    )

    print(
        f"Fixture directory: {FIXTURE_DIR}"
    )


# ==========================================
# UNIQUE FACT GENERATION
# ==========================================

def create_facts(page_count, run_id):

    facts = []

    positions = [
        ("BEGINNING", 1),
        ("MIDDLE", page_count // 2),
        ("END", page_count)
    ]

    for index, (position, page) in enumerate(
        positions,
        start=1
    ):

        marker = (
            f"DOCUMIND{run_id.upper()}"
            f"P{page_count}F{index}"
        )

        codename = (
            f"PROJECT{run_id.upper()}"
            f"N{page_count}X{index}"
        )

        launch_year = 2040 + index

        team_size = (
            page_count // 10 + index * 7
        )

        director = [
            "Alex Morgan",
            "Jordan Blake",
            "Taylor Reed"
        ][index - 1]

        facts.append({
            "position": position,
            "pageNumber": page,
            "marker": marker,
            "codename": codename,
            "launchYear": launch_year,
            "teamSize": team_size,
            "director": director
        })

    return facts


# ==========================================
# PAGE CONTENT GENERATION
# ==========================================

def build_page_text(
    page_number,
    page_count,
    run_id,
    facts
):

    topic = TOPICS[
        (page_number - 1) % len(TOPICS)
    ]

    page_marker = (
        f"PAGE{run_id.upper()}"
        f"N{page_count}X{page_number}"
    )

    lines = [
        f"DOCUMIND SYNTHETIC BENCHMARK",
        f"Dataset pages: {page_count}",
        f"Original page: {page_number}",
        f"Page identifier: {page_marker}",
        f"Topic: {topic}",
        ""
    ]

    for fact in facts:

        if fact["pageNumber"] == page_number:

            lines.extend([
                f"Research identifier: {fact['marker']}",
                f"Project codename: {fact['codename']}",
                f"Launch year: {fact['launchYear']}",
                f"Team size: {fact['teamSize']} engineers",
                f"Project director: {fact['director']}",
                ""
            ])

    for section in range(1, 17):

        term = TERMS[
            (page_number + section)
            % len(TERMS)
        ]

        measurement = (
            page_number * 17
            + section * 13
        )

        lines.extend([
            f"Section {section}: {topic} and {term}.",
            (
                f"Experiment {page_number}-{section} "
                f"records measurement {measurement}."
            ),
            (
                "The benchmark evaluates data processing, "
                "resource usage and correctness."
            ),
            (
                "Results are validated against controlled "
                "inputs and reproducible conditions."
            )
        ])

    return "\n".join(lines)


# ==========================================
# PDF GENERATION
# ==========================================

def generate_pdf(
    page_count,
    run_id
):

    path = FIXTURE_DIR / (
        f"rag_{page_count}_pages_{run_id}.pdf"
    )

    if path.exists():

        raise FileExistsError(
            f"Fixture already exists: {path}"
        )

    facts = create_facts(
        page_count,
        run_id
    )

    started = time.perf_counter()

    peak_memory = process_memory_mib()

    try:

        with fitz.open() as document:

            for page_number in range(
                1,
                page_count + 1
            ):

                if page_number % 100 == 0:

                    if available_ram() < MIN_AVAILABLE_RAM:

                        raise MemoryError(
                            "Available RAM below safety threshold"
                        )

                    peak_memory = max(
                        peak_memory,
                        process_memory_mib()
                    )

                page = document.new_page(
                    width=595,
                    height=842
                )

                text = build_page_text(
                    page_number,
                    page_count,
                    run_id,
                    facts
                )

                rectangle = fitz.Rect(
                    30,
                    30,
                    565,
                    812
                )

                remaining = page.insert_textbox(
                    rectangle,
                    text,
                    fontsize=8,
                    fontname="helv",
                    lineheight=1.15
                )

                if remaining < 0:

                    raise RuntimeError(
                        f"Text overflow on page {page_number}"
                    )

                if (
                    page_number % 500 == 0
                    or page_number == page_count
                ):

                    print(
                        f"Generated {page_number:,}"
                        f"/{page_count:,} pages"
                    )

            document.save(
                str(path),
                garbage=3,
                deflate=True
            )

            peak_memory = max(
                peak_memory,
                process_memory_mib()
            )

    except Exception:

        if path.exists():
            path.unlink()

        raise

    generation_ms = round(
        (
            time.perf_counter()
            - started
        ) * 1000,
        3
    )

    return {
        "path": str(path),
        "fileName": path.name,
        "expectedPages": page_count,
        "facts": facts,
        "generationTimeMs": generation_ms,
        "sampledGeneratorPeakRssMiB": peak_memory
    }


# ==========================================
# PDF VALIDATION
# 10 CHECKS PER DATASET
# ==========================================

def validate_pdf(dataset, run_id):

    path = Path(dataset["path"])

    page_count = dataset["expectedPages"]

    prefix = f"[{page_count:,} pages]"

    require(
        f"{prefix} PDF exists",
        path.is_file()
    )

    file_size = path.stat().st_size

    require(
        f"{prefix} Valid PDF file size",
        5 <= file_size <= 1024**3
    )

    with path.open("rb") as file:

        header = file.read(5)

    require(
        f"{prefix} Valid PDF header",
        header == b"%PDF-"
    )

    document_id = sha256_file(path)

    require(
        f"{prefix} SHA-256 generated",
        len(document_id) == 64
    )

    started = time.perf_counter()

    character_counts = []

    correct_markers = True

    facts_verified = 0

    with fitz.open(str(path)) as document:

        require(
            f"{prefix} Exact page count",
            len(document) == page_count
        )

        for index, page in enumerate(
            document,
            start=1
        ):

            text = page.get_text("text").strip()

            character_counts.append(
                len(text)
            )

            expected_marker = (
                f"PAGE{run_id.upper()}"
                f"N{page_count}X{index}"
            )

            if expected_marker not in text:

                correct_markers = False

            for fact in dataset["facts"]:

                if fact["pageNumber"] != index:

                    continue

                expected_values = [
                    fact["marker"],
                    fact["codename"],
                    f"Launch year: {fact['launchYear']}",
                    f"Team size: {fact['teamSize']} engineers",
                    f"Project director: {fact['director']}"
                ]

                if all(
                    value in text
                    for value in expected_values
                ):

                    facts_verified += 1

    total_characters = sum(
        character_counts
    )

    require(
        f"{prefix} All pages contain searchable text",
        all(
            count >= 2000
            for count in character_counts
        )
    )

    require(
        f"{prefix} Original page identifiers verified",
        correct_markers
    )

    require(
        f"{prefix} Beginning, middle and end facts verified",
        facts_verified == 3
    )

    require(
        f"{prefix} Per-page character limit respected",
        max(character_counts)
        <= MAX_PAGE_CHARACTERS
    )

    require(
        f"{prefix} Document character limit respected",
        total_characters
        <= MAX_DOCUMENT_CHARACTERS
    )

    validation_ms = round(
        (
            time.perf_counter()
            - started
        ) * 1000,
        3
    )

    dataset.update({
        "documentId": document_id,
        "sha256": document_id,
        "fileSizeBytes": file_size,
        "fileSizeMiB": round(
            file_size / 1024**2,
            3
        ),
        "expectedPagesWithText": page_count,
        "expectedPagesWithoutText": 0,
        "pythonExtractedCharacters": total_characters,
        "averageCharactersPerPage": round(
            statistics.mean(character_counts),
            3
        ),
        "minimumCharactersPerPage": min(
            character_counts
        ),
        "maximumCharactersPerPage": max(
            character_counts
        ),
        "verifiedFactLocations": facts_verified,
        "validationTimeMs": validation_ms,
        "fixtureIntegrityVerified": True
    })

    print(
        json.dumps(
            {
                "pages": page_count,
                "fileSizeMiB": dataset["fileSizeMiB"],
                "characters": total_characters,
                "averageCharactersPerPage":
                    dataset["averageCharactersPerPage"],
                "generationTimeMs":
                    dataset["generationTimeMs"],
                "validationTimeMs":
                    validation_ms,
                "sampledGeneratorPeakRssMiB":
                    dataset["sampledGeneratorPeakRssMiB"]
            },
            indent=4
        )
    )

    return dataset


# ==========================================
# STEP 6 - SAVE REPORT
# 2 CHECKS
# ==========================================

def save_report(run_id, datasets):

    heading("STEP 6 - SAVE FIXTURE METADATA")

    report = {
        "runId": run_id,
        "fixtureDirectory": str(FIXTURE_DIR),
        "fixtureGenerationVerified": True,
        "datasetCount": len(datasets),
        "totalPages": sum(
            item["expectedPages"]
            for item in datasets
        ),
        "totalFileSizeBytes": sum(
            item["fileSizeBytes"]
            for item in datasets
        ),
        "totalPythonExtractedCharacters": sum(
            item["pythonExtractedCharacters"]
            for item in datasets
        ),
        "datasets": datasets
    }

    REPORT_PATH.write_text(
        json.dumps(
            report,
            indent=4
        ),
        encoding="utf-8"
    )

    require(
        "Fixture metadata saved",
        REPORT_PATH.is_file()
    )

    require(
        "Saved metadata integrity verified",
        json.loads(
            REPORT_PATH.read_text(
                encoding="utf-8"
            )
        ) == report
    )

    print("\nDATASET SUMMARY")

    print("-" * 70)

    for dataset in datasets:

        print(
            f"{dataset['expectedPages']:>5,} pages | "
            f"{dataset['fileSizeMiB']:>8.3f} MiB | "
            f"{dataset['pythonExtractedCharacters']:>12,} chars"
        )

    print("-" * 70)

    print(
        f"Total pages: {report['totalPages']:,}"
    )

    print(
        f"Total characters: "
        f"{report['totalPythonExtractedCharacters']:,}"
    )

    print(
        f"Total PDF size: "
        f"{report['totalFileSizeBytes'] / 1024**2:.3f} MiB"
    )

    print(
        f"\nReport path: {REPORT_PATH}"
    )


# ==========================================
# FINAL SUMMARY
# ==========================================

def print_summary(completed):

    heading("FINAL TEST REPORT")

    total = PASSED + FAILED

    elapsed = (
        time.perf_counter()
        - STARTED_AT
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
            "LARGE PDF FIXTURE GENERATION: PASS"
            f"{RESET}"
        )

    else:

        print(
            f"\n{RED}"
            "LARGE PDF FIXTURE GENERATION: "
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

    datasets = []

    run_id = uuid.uuid4().hex[:8]

    try:

        heading(
            "DOCUMIND - TEST 13.4 - LARGE PDF FIXTURES"
        )

        preflight()

        for step, page_count in enumerate(
            DATASET_SIZES,
            start=2
        ):

            heading(
                f"STEP {step} - GENERATE AND VALIDATE "
                f"{page_count:,} PAGE PDF"
            )

            dataset = generate_pdf(
                page_count,
                run_id
            )

            dataset = validate_pdf(
                dataset,
                run_id
            )

            datasets.append(dataset)

        save_report(
            run_id,
            datasets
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