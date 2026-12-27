from pathlib import Path
import re
import shutil
import tempfile


ROOT = Path(__file__).resolve().parents[1]

JAVA = "src/main/java/documind/"
TEST = "src/test/java/documind/service/"
FRONT = "documind-frontend/src/"

LIMIT = 50

planned = {}
originals = {}


# ==========================================
# SAFE SOURCE CODE MODIFICATION
# ==========================================

def edit(relative, pattern, replacement, count=1):

    path = ROOT / relative

    if relative not in planned:

        if not path.is_file():
            raise RuntimeError(f"Missing file: {relative}")

        raw = path.read_bytes()

        originals[relative] = raw

        planned[relative] = (
            raw.decode("utf-8-sig")
            .replace("\r\n", "\n")
        )

    text, matches = re.subn(
        pattern,
        lambda _: replacement,
        planned[relative]
    )

    if matches != count:

        raise RuntimeError(
            f"{relative}: expected {count} match(es), "
            f"found {matches}. "
            "No changes written. Check the current source version."
        )

    planned[relative] = text


def new_file(relative, text):

    if (ROOT / relative).exists():

        raise RuntimeError(
            f"File already exists: {relative}. "
            "No changes written."
        )

    originals[relative] = None
    planned[relative] = text


def java_limit_import(relative, package):

    edit(
        relative,
        rf"package documind\.{package};",
        f"package documind.{package};\n\n"
        "import documind.config.PdfUploadLimits;"
    )


# ==========================================
# PLAN ALL LIMIT CHANGES
# ==========================================

def plan():

    # ==========================================
    # SHARED JAVA PDF CONFIGURATION
    # ==========================================

    new_file(
        JAVA + "config/PdfUploadLimits.java",
        """package documind.config;

public final class PdfUploadLimits {

    public static final int MAX_MIB = 50;

    public static final long MAX_BYTES =
            MAX_MIB * 1024L * 1024L;

    public static final String LABEL =
            MAX_MIB + " MB";

    private PdfUploadLimits() {
    }
}
"""
    )

    # ==========================================
    # UPLOAD SESSION METADATA
    # ==========================================

    path = JAVA + "upload/UploadSessionMetadata.java"

    java_limit_import(path, "upload")

    edit(
        path,
        r"MAX_FILE_SIZE\s*=\s*1024L\s*\*\s*1024L\s*\*\s*1024L;",
        "MAX_FILE_SIZE = PdfUploadLimits.MAX_BYTES;"
    )

    # ==========================================
    # CHUNKED UPLOAD SERVICE
    # ==========================================

    path = JAVA + "service/ChunkedUploadService.java"

    java_limit_import(path, "service")

    edit(
        path,
        r"MAX_FILE_SIZE\s*=\s*1024L\s*\*\s*MIB;",
        "MAX_FILE_SIZE = PdfUploadLimits.MAX_BYTES;"
    )

    # ==========================================
    # FILE VALIDATION
    # ==========================================

    path = JAVA + "service/FileValidationService.java"

    java_limit_import(path, "service")

    edit(
        path,
        r"    private static final long GIB = MIB \* 1024L;\s*\n",
        ""
    )

    edit(
        path,
        r"// Future disk-based PDF upload limit\s*\n",
        "// Shared disk-based PDF upload limit\n"
    )

    edit(
        path,
        r"MAX_PDF_SIZE\s*=\s*GIB;",
        "MAX_PDF_SIZE = PdfUploadLimits.MAX_BYTES;"
    )

    edit(
        path,
        r'"PDF exceeds the maximum 1 GiB file limit\."',
        '"PDF exceeds the maximum " + PdfUploadLimits.LABEL + " file limit."'
    )

    edit(
        path,
        r'"PDF exceeds the maximum 1 GiB limit\."',
        '"PDF exceeds the maximum " + PdfUploadLimits.LABEL + " limit."'
    )

    # ==========================================
    # STORED PDF ACCESS
    # ==========================================

    path = JAVA + "service/StoredPdfAccessService.java"

    java_limit_import(path, "service")

    edit(
        path,
        r"    private static final long MIB\s*=\s*1024L\s*\*\s*1024L;\s*\n",
        ""
    )

    edit(
        path,
        r"MAX_PDF_SIZE\s*=\s*1024L\s*\*\s*MIB;",
        "MAX_PDF_SIZE = PdfUploadLimits.MAX_BYTES;"
    )

    edit(
        path,
        r'"PDF exceeds the 1 GB limit\."',
        '"PDF exceeds the " + PdfUploadLimits.LABEL + " limit."'
    )

    edit(
        path,
        r"Do not create a 1 GB byte array\.",
        "Do not allocate the entire PDF in a byte array."
    )

    # ==========================================
    # REQUEST DTO VALIDATION
    # ==========================================

    path = JAVA + "dto/UploadInitRequest.java"

    java_limit_import(path, "dto")

    edit(
        path,
        r"value\s*=\s*1073741824L,",
        "value = PdfUploadLimits.MAX_BYTES,"
    )

    edit(
        path,
        r'"PDF exceeds the maximum 1 GiB limit\."',
        '"PDF exceeds the maximum " + PdfUploadLimits.LABEL + " limit."'
    )

    # ==========================================
    # SHARED FRONTEND CONFIGURATION
    # ==========================================

    new_file(
        FRONT + "api/pdfLimits.js",
        """export const PDF_UPLOAD_LIMIT_MB = 50;

export const PDF_UPLOAD_LIMIT_BYTES =
  PDF_UPLOAD_LIMIT_MB * 1024 * 1024;

export const PDF_UPLOAD_LIMIT_LABEL =
  `${PDF_UPLOAD_LIMIT_MB} MB`;
"""
    )

    # ==========================================
    # FRONTEND CHUNKED UPLOAD API
    # ==========================================

    path = FRONT + "api/chunkedUploadApi.js"

    edit(
        path,
        r'import api, \{ getToken \} from "\./api";',
        'import api, { getToken } from "./api";\n'
        'import { PDF_UPLOAD_LIMIT_BYTES, PDF_UPLOAD_LIMIT_LABEL } from "./pdfLimits";'
    )

    edit(
        path,
        r"MAX_FILE_SIZE:\s*1024\s*\*\s*1024\s*\*\s*1024,",
        "MAX_FILE_SIZE: PDF_UPLOAD_LIMIT_BYTES,\n"
        "  MAX_FILE_SIZE_LABEL: PDF_UPLOAD_LIMIT_LABEL,"
    )

    edit(
        path,
        r'"PDF size must not exceed 1 GB\."',
        '`PDF size must not exceed ${PDF_UPLOAD_LIMIT_LABEL}.`'
    )

    # ==========================================
    # DOCUMENT API
    # ==========================================

    path = FRONT + "api/documentApi.js"

    edit(
        path,
        r'import api, \{ getToken \} from "\./api";',
        'import api, { getToken } from "./api";\n'
        'import { PDF_UPLOAD_LIMIT_BYTES } from "./pdfLimits";'
    )

    edit(
        path,
        r"MAX_FILE_SIZE:\s*1024\s*\*\s*1024\s*\*\s*1024,",
        "MAX_FILE_SIZE: PDF_UPLOAD_LIMIT_BYTES,"
    )

    # ==========================================
    # FILE UPLOADER UI
    # ==========================================

    path = FRONT + "components/FileUploader.jsx"

    edit(
        path,
        r'const fileLimitLabel\s*=\s*maxFileSize\s*===\s*MAX_PDF_SIZE\s*\?\s*"1 GB"\s*:\s*`\$\{maxFileSize / MIB\} MB`;',
        'const fileLimitLabel = `${maxFileSize / MIB} MB`;'
    )

    # ==========================================
    # AI STUDIO UI
    # ==========================================

    path = FRONT + "pages/DocumentTool.jsx"

    edit(
        path,
        r'"PDF must be valid and no larger than 1 GiB\."',
        '`PDF must be valid and no larger than ${UPLOAD_CONFIG.MAX_FILE_SIZE_LABEL}.`'
    )

    edit(
        path,
        r"PDF documents up to 1 GiB\.",
        "PDF documents up to {UPLOAD_CONFIG.MAX_FILE_SIZE_LABEL}."
    )

    # ==========================================
    # FILE VALIDATION TESTS
    # ==========================================

    path = TEST + "FileValidationServiceTest.java"

    edit(
        path,
        r"\bGIB\b",
        "MAX_PDF_BYTES",
        4
    )

    edit(
        path,
        r"MAX_PDF_BYTES\s*=\s*1024L\s*\*\s*MIB;",
        "MAX_PDF_BYTES = 50L * MIB;"
    )

    edit(
        path,
        r"OneGiB",
        "FiftyMiB",
        2
    )

    edit(
        path,
        r"1 GiB",
        "50 MiB",
        3
    )

    # ==========================================
    # CHUNKED UPLOAD TESTS
    # ==========================================

    path = TEST + "ChunkedUploadServiceTest.java"

    edit(
        path,
        r"MAX_FILE_SIZE\s*=\s*1024L\s*\*\s*1024L\s*\*\s*1024L;",
        "MAX_FILE_SIZE = 50L * 1024L * 1024L;"
    )

    edit(
        path,
        r"OneGiB",
        "FiftyMiB",
        2
    )

    edit(
        path,
        r"1 GiB",
        "50 MiB"
    )

    edit(
        path,
        r"128,\s*\n\s*result\.totalChunks\(\)",
        "7,\n                result.totalChunks()"
    )

    # ==========================================
    # DOCUMENT STORAGE TESTS
    # ==========================================

    path = TEST + "DocumentStorageServiceTest.java"

    edit(
        path,
        r"1024L\s*\*\s*1024L\s*\*\s*1024L\s*\+\s*1",
        "50L * 1024L * 1024L + 1"
    )

    edit(
        path,
        r"ABOVE ONE GIB",
        "ABOVE 50 MIB"
    )

    # ==========================================
    # PYTHON BENCHMARK CONFIGURATION
    # ==========================================

    edit(
        "tests/phase26/test_13_02_large_upload.py",
        r"MAX_FILE_SIZE\s*=\s*1024\*\*3",
        "MAX_FILE_SIZE = 50 * 1024**2"
    )


# ==========================================
# BACKUP AND APPLY ALL UPDATES
# ==========================================

def apply():

    backup = Path(
        tempfile.mkdtemp(
            prefix="documind-pdf-limit-backup-"
        )
    )

    written = []

    for relative, raw in originals.items():

        if raw is not None:

            destination = backup / relative

            destination.parent.mkdir(
                parents=True,
                exist_ok=True
            )

            shutil.copy2(
                ROOT / relative,
                destination
            )

    try:

        for relative, text in planned.items():

            path = ROOT / relative

            raw = originals[relative]

            newline = (
                "\r\n"
                if raw and b"\r\n" in raw
                else "\n"
            )

            written.append(relative)

            path.write_bytes(
                text.replace(
                    "\n",
                    newline
                ).encode("utf-8")
            )

            print(f"[UPDATED] {relative}")

    except Exception:

        for relative in reversed(written):

            path = ROOT / relative

            raw = originals[relative]

            if raw is None:

                if path.exists():
                    path.unlink()

            else:

                path.write_bytes(raw)

        raise

    print(f"\nBackup: {backup}")

    print(
        f"PDF limit: {LIMIT} MiB "
        f"({LIMIT * 1024**2:,} bytes)"
    )

    print(
        f"Updated {len(planned)} files. "
        "Rebuild and run the tests next."
    )


# ==========================================
# SCRIPT ENTRY POINT
# ==========================================

if __name__ == "__main__":

    try:

        plan()
        apply()

    except Exception as exc:

        raise SystemExit(f"FAILED: {exc}")