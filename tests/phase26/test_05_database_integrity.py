import hashlib
import getpass
import json
import time
import sys
import re
from pathlib import Path


# ==========================================
# CONFIGURATION
# ==========================================

DB_HOST = "localhost"

DB_PORT = 5432

DB_NAME = "documind_db"

DB_USER = "postgres"

TEST_DIR = Path(__file__).resolve().parent

METADATA_PATH = TEST_DIR / "rag_test_metadata.json"

PREPARATION_PATH = (
    TEST_DIR / "rag_preparation_result.json"
)

REPORT_PATH = (
    TEST_DIR / "rag_database_integrity_result.json"
)

EXPECTED_PAGES = 4

EXPECTED_CHUNKS = 4

EXPECTED_SCHEMA_VERSION = 1

EXPECTED_CHECKS = 40

PASSED = 0
FAILED = 0

STARTED_AT = time.perf_counter()

GREEN = "\033[92m"
RED = "\033[91m"
CYAN = "\033[96m"
RESET = "\033[0m"


# ==========================================
# POSTGRESQL DRIVER
# ==========================================

try:

    import psycopg2 as postgres_driver

    DRIVER_NAME = "psycopg2"

except ImportError:

    try:

        import psycopg as postgres_driver

        DRIVER_NAME = "psycopg"

    except ImportError:

        postgres_driver = None

        DRIVER_NAME = None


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


def query(connection, sql, params=()):

    with connection.cursor() as cursor:

        cursor.execute(sql, params)

        columns = [
            description[0]
            for description in cursor.description
        ]

        return [
            dict(zip(columns, row))
            for row in cursor.fetchall()
        ]


# ==========================================
# STEP 1: LOAD TEST FIXTURE
# 5 CHECKS
# ==========================================

def load_fixture():

    heading("STEP 1 - LOAD TEST FIXTURE")

    require(
        "Test metadata exists",
        METADATA_PATH.is_file()
    )

    require(
        "Preparation result exists",
        PREPARATION_PATH.is_file()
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

    document_id = metadata.get("documentId")

    require(
        "Valid document identifier",
        isinstance(document_id, str)
        and re.fullmatch(
            r"[a-f0-9]{64}",
            document_id
        ) is not None
    )

    require(
        "Preparation document ID matches",
        preparation.get("documentId")
        == document_id
    )

    require(
        "Preparation result is READY",
        preparation["preparation"]["status"]
        == "READY"
    )

    print(f"Document ID: {document_id}")

    return metadata, preparation


# ==========================================
# STEP 2: DATABASE CONNECTION
# 4 CHECKS
# ==========================================

def connect_database():

    heading("STEP 2 - DATABASE CONNECTION")

    require(
        "PostgreSQL Python driver available",
        postgres_driver is not None
    )

    print(f"Driver: {DRIVER_NAME}")

    password = getpass.getpass(
        "PostgreSQL password: "
    )

    connection = postgres_driver.connect(
        host=DB_HOST,
        port=DB_PORT,
        dbname=DB_NAME,
        user=DB_USER,
        password=password,
        connect_timeout=10
    )

    try:

        # All subsequent database operations
        # execute inside a read-only transaction.

        with connection.cursor() as cursor:

            cursor.execute(
                "SET TRANSACTION READ ONLY"
            )

        require(
            "PostgreSQL connection established",
            not connection.closed
        )

        result = query(
            connection,
            """
            SELECT
                current_database() AS database_name,
                current_setting(
                    'transaction_read_only'
                ) AS read_only
            """
        )[0]

        require(
            "Connected to documind_db",
            result["database_name"] == DB_NAME
        )

        require(
            "Database transaction is read-only",
            result["read_only"] == "on"
        )

        return connection

    except Exception:

        connection.close()

        raise


# ==========================================
# STEP 3: DOCUMENT INDEX INTEGRITY
# 10 CHECKS
# ==========================================

def verify_document_index(
    connection,
    metadata,
    preparation
):

    heading("STEP 3 - DOCUMENT INDEX INTEGRITY")

    document_id = metadata["documentId"]

    expected = preparation["preparation"]

    rows = query(
        connection,
        """
        SELECT *
        FROM public.document_indexes
        WHERE document_id = %s
          AND schema_version = %s
        """,
        (
            document_id,
            EXPECTED_SCHEMA_VERSION
        )
    )

    require(
        "Exactly one document index exists",
        len(rows) == 1
    )

    index = rows[0]

    require(
        "Document index status is READY",
        index["status"] == "READY"
    )

    require(
        "Document ID matches",
        index["document_id"] == document_id
    )

    require(
        "Owner key is a valid SHA-256 hash",
        re.fullmatch(
            r"[a-f0-9]{64}",
            index["owner_key"]
        ) is not None
    )

    require(
        "Correct index schema version",
        index["schema_version"]
        == EXPECTED_SCHEMA_VERSION
    )

    require(
        "Stored file size matches",
        index["file_size_bytes"]
        == metadata["fileSizeBytes"]
    )

    require(
        "All four pages processed",
        index["total_pages"] == EXPECTED_PAGES
        and index["processed_pages"]
        == EXPECTED_PAGES
    )

    require(
        "All pages contain text",
        index["pages_with_text"] == EXPECTED_PAGES
        and index["pages_without_text"] == 0
    )

    require(
        "Document character metrics match API",
        index["extracted_characters"]
        == expected["extractedCharacters"]
        and index["indexed_characters"]
        == expected["indexedCharacters"]
    )

    require(
        "Index completion metadata is valid",
        index["total_chunks"] == EXPECTED_CHUNKS
        and index["completed_at"] is not None
        and index["error_message"] is None
        and index["preparation_time_ms"]
        == expected["preparationTimeMs"]
    )

    print(f"\nDatabase index ID: {index['id']}")

    print(
        f"Extracted characters: "
        f"{index['extracted_characters']}"
    )

    print(
        f"Indexed characters: "
        f"{index['indexed_characters']}"
    )

    return index


# ==========================================
# STEP 4: CHUNK INTEGRITY
# 12 CHECKS
# ==========================================

def verify_chunks(connection, index):

    heading("STEP 4 - CHUNK INTEGRITY")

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
            content,
            character_count,
            schema_version,
            search_vector::text AS search_vector,
            (
                search_vector =
                to_tsvector(
                    'simple'::regconfig,
                    content
                )
            ) AS search_vector_valid
        FROM public.document_chunks
        WHERE index_id = %s
        ORDER BY chunk_index
        """,
        (index["id"],)
    )

    require(
        "Exactly four document chunks stored",
        len(chunks) == EXPECTED_CHUNKS
    )

    require(
        "All chunks reference correct parent index",
        all(
            chunk["index_id"] == index["id"]
            for chunk in chunks
        )
    )

    require(
        "All chunk IDs are unique",
        len({
            chunk["chunk_id"]
            for chunk in chunks
        }) == EXPECTED_CHUNKS
    )

    require(
        "All chunk IDs are valid SHA-256 hashes",
        all(
            re.fullmatch(
                r"[a-f0-9]{64}",
                chunk["chunk_id"]
            ) is not None
            for chunk in chunks
        )
    )

    require(
        "Global chunk sequence is correct",
        [
            chunk["chunk_index"]
            for chunk in chunks
        ] == list(range(EXPECTED_CHUNKS))
    )

    require(
        "Original PDF page mapping is correct",
        [
            chunk["page_number"]
            for chunk in chunks
        ] == [1, 2, 3, 4]
    )

    require(
        "Page-local chunk positions are correct",
        all(
            chunk["page_chunk_index"] == 0
            for chunk in chunks
        )
    )

    require(
        "All chunk schema versions match",
        all(
            chunk["schema_version"]
            == EXPECTED_SCHEMA_VERSION
            for chunk in chunks
        )
    )

    require(
        "All chunk offsets are valid",
        all(
            0 <= chunk["start_offset"]
            < chunk["end_offset"] <= 250000
            for chunk in chunks
        )
    )

    require(
        "All chunk character counts are correct",
        all(
            chunk["character_count"]
            == chunk["end_offset"]
            - chunk["start_offset"]

            and chunk["character_count"]
            == len(
                chunk["content"].encode(
                    "utf-16-le"
                )
            ) // 2

            and 1 <= chunk["character_count"] <= 2400

            for chunk in chunks
        )
    )

    require(
        "Total chunk characters match parent index",
        sum(
            chunk["character_count"]
            for chunk in chunks
        ) == index["indexed_characters"]
    )

    require(
        "All search vectors are present and correct",
        all(
            bool(chunk["search_vector"])
            and chunk["search_vector_valid"]
            for chunk in chunks
        )
    )

    print("\nStored chunk details:")

    for chunk in chunks:

        print("-" * 60)

        print(
            f"Chunk index : "
            f"{chunk['chunk_index']}"
        )

        print(
            f"PDF page    : "
            f"{chunk['page_number']}"
        )

        print(
            f"Characters  : "
            f"{chunk['character_count']}"
        )

        print(
            f"Content     :\n"
            f"{chunk['content']}"
        )

    return chunks


# ==========================================
# STEP 5: CONTENT ACCURACY
# 4 CHECKS
# ==========================================

def verify_content(chunks):

    heading("STEP 5 - CONTENT ACCURACY")

    pages = {
        chunk["page_number"]:
        chunk["content"].lower()
        for chunk in chunks
    }

    require(
        "Page 1 contains binary search facts",
        "binary search" in pages[1]
        and "sorted arrays" in pages[1]
        and "o(log n)" in pages[1]
    )

    require(
        "Page 2 contains backtracking facts",
        "backtracking" in pages[2]
        and "2^n" in pages[2]
        and "n-queens" in pages[2]
    )

    require(
        "Page 3 contains PostgreSQL facts",
        "postgresql" in pages[3]
        and "acid" in pages[3]
        and "gin indexes" in pages[3]
    )

    require(
        "Page 4 contains controlled test facts",
        "orion742" in pages[4]
        and "2042" in pages[4]
        and "17" in pages[4]
        and "alex morgan" in pages[4]
    )


# ==========================================
# STEP 6: FULL-TEXT SEARCH
# 3 CHECKS
# ==========================================

def verify_full_text_search(connection, index):

    heading("STEP 6 - POSTGRESQL FULL-TEXT SEARCH")

    def search(term):

        return query(
            connection,
            """
            SELECT
                page_number,
                ts_rank_cd(
                    search_vector,
                    plainto_tsquery(
                        'simple'::regconfig,
                        %s
                    )
                ) AS relevance_score
            FROM public.document_chunks
            WHERE index_id = %s
              AND search_vector @@
                  plainto_tsquery(
                      'simple'::regconfig,
                      %s
                  )
            ORDER BY
                relevance_score DESC,
                page_number ASC
            """,
            (
                term,
                index["id"],
                term
            )
        )

    results = search("ORION742")

    require(
        "Unique codename retrieved from page 4",
        len(results) == 1
        and results[0]["page_number"] == 4
        and results[0]["relevance_score"] > 0
    )

    results = search("PostgreSQL")

    require(
        "PostgreSQL retrieved from page 3",
        len(results) == 1
        and results[0]["page_number"] == 3
        and results[0]["relevance_score"] > 0
    )

    results = search(
        "zzqnonexistentterm987654321"
    )

    require(
        "Unknown search term returns no results",
        len(results) == 0
    )


# ==========================================
# STEP 7: SAVE DATABASE TEST REPORT
# 2 CHECKS
# ==========================================

def save_report(metadata, index, chunks):

    heading("STEP 7 - SAVE DATABASE TEST REPORT")

    report = {
        "documentId": metadata["documentId"],
        "database": DB_NAME,
        "indexId": index["id"],
        "status": index["status"],
        "totalPages": index["total_pages"],
        "totalChunks": len(chunks),
        "extractedCharacters":
            index["extracted_characters"],
        "indexedCharacters":
            index["indexed_characters"],
        "chunks": [
            {
                "chunkId": chunk["chunk_id"],
                "chunkIndex": chunk["chunk_index"],
                "pageNumber": chunk["page_number"],
                "characterCount":
                    chunk["character_count"],
                "contentSha256": hashlib.sha256(
                    chunk["content"].encode("utf-8")
                ).hexdigest()
            }
            for chunk in chunks
        ]
    }

    REPORT_PATH.write_text(
        json.dumps(report, indent=4),
        encoding="utf-8"
    )

    require(
        "Database integrity report saved",
        REPORT_PATH.is_file()
    )

    saved = json.loads(
        REPORT_PATH.read_text(
            encoding="utf-8"
        )
    )

    require(
        "Saved database integrity report verified",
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
            "POSTGRESQL INDEX INTEGRITY: PASS"
            f"{RESET}"
        )

        return True

    print(
        f"\n{RED}"
        "POSTGRESQL INDEX INTEGRITY: "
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

    connection = None

    try:

        heading(
            "DOCUMIND - PHASE 26.2.9 - TEST 05"
        )

        metadata, preparation = load_fixture()

        connection = connect_database()

        index = verify_document_index(
            connection,
            metadata,
            preparation
        )

        chunks = verify_chunks(
            connection,
            index
        )

        verify_content(chunks)

        verify_full_text_search(
            connection,
            index
        )

        save_report(
            metadata,
            index,
            chunks
        )

        completed = True

    except RuntimeError as exception:

        print(f"\nTest stopped: {exception}")

        if postgres_driver is None:

            print(
                "\nInstall psycopg2-binary "
                "in postgres_env."
            )

    except Exception as exception:

        FAILED += 1

        print(
            f"{RED}[FAIL]{RESET} "
            f"{type(exception).__name__}: "
            f"{exception}"
        )

    finally:

        if connection is not None:

            try:

                connection.rollback()

            finally:

                connection.close()

    return print_summary(completed)


if __name__ == "__main__":

    sys.exit(
        0 if main() else 1
    )