$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$encoding = [System.Text.UTF8Encoding]::new($false)

$java = "src/main/java/documind/"
$test = "src/test/java/documind/service/"
$front = "documind-frontend/src/"

$planned = [ordered]@{}
$originals = @{}

# ==========================================
# SAFE SOURCE MODIFICATION
# ==========================================

function Update-Source {

    param(
        [string]$Relative,
        [string]$Pattern,
        [string]$Replacement,
        [int]$Count = 1
    )

    $path = Join-Path $root $Relative

    if (-not $planned.Contains($Relative)) {

        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
            throw "Missing file: $Relative"
        }

        $raw = [System.IO.File]::ReadAllBytes($path)

        $originals[$Relative] = $raw

        $planned[$Relative] = [System.Text.Encoding]::UTF8.GetString($raw).TrimStart([char]0xFEFF).Replace("`r`n", "`n")
    }

    $content = [string]$planned[$Relative]

    $found = [regex]::Matches(
        $content,
        $Pattern
    )

    if ($found.Count -ne $Count) {

        throw "$Relative : expected $Count match(es), found $($found.Count). No source changes written."
    }

    for ($i = $found.Count - 1; $i -ge 0; $i--) {

        $match = $found[$i]

        $content = $content.Substring(0, $match.Index) +
                   $Replacement +
                   $content.Substring($match.Index + $match.Length)
    }

    $planned[$Relative] = $content
}

function New-Source {

    param(
        [string]$Relative,
        [string]$Content
    )

    if (Test-Path -LiteralPath (Join-Path $root $Relative)) {

        throw "File already exists: $Relative. No source changes written."
    }

    $originals[$Relative] = $null

    $planned[$Relative] = $Content + "`n"
}

function Add-LimitImport {

    param(
        [string]$Relative,
        [string]$Package
    )

    Update-Source $Relative `
        ("package documind\." + [regex]::Escape($Package) + ";") `
        ("package documind.$Package;`n`nimport documind.config.PdfUploadLimits;")
}

try {

    # ==========================================
    # SHARED JAVA LIMIT
    # ==========================================

    New-Source ($java + "config/PdfUploadLimits.java") @'
package documind.config;

public final class PdfUploadLimits {

    public static final int MAX_MIB = 50;

    public static final long MAX_BYTES =
            MAX_MIB * 1024L * 1024L;

    public static final String LABEL =
            MAX_MIB + " MB";

    private PdfUploadLimits() {
    }
}
'@

    # ==========================================
    # UPLOAD SESSION METADATA
    # ==========================================

    $p = $java + "upload/UploadSessionMetadata.java"

    Add-LimitImport $p "upload"

    Update-Source $p 'MAX_FILE_SIZE\s*=\s*1024L\s*\*\s*1024L\s*\*\s*1024L;' 'MAX_FILE_SIZE = PdfUploadLimits.MAX_BYTES;'

    # ==========================================
    # CHUNKED UPLOAD SERVICE
    # ==========================================

    $p = $java + "service/ChunkedUploadService.java"

    Add-LimitImport $p "service"

    Update-Source $p 'MAX_FILE_SIZE\s*=\s*1024L\s*\*\s*MIB;' 'MAX_FILE_SIZE = PdfUploadLimits.MAX_BYTES;'

    # ==========================================
    # FILE VALIDATION SERVICE
    # ==========================================

    $p = $java + "service/FileValidationService.java"

    Add-LimitImport $p "service"

    Update-Source $p '    private static final long GIB = MIB \* 1024L;\s*\n' ''

    Update-Source $p '// Future disk-based PDF upload limit\s*\n' "// Shared disk-based PDF upload limit`n"

    Update-Source $p 'MAX_PDF_SIZE\s*=\s*GIB;' 'MAX_PDF_SIZE = PdfUploadLimits.MAX_BYTES;'

    Update-Source $p '"PDF exceeds the maximum 1 GiB file limit\."' '"PDF exceeds the maximum " + PdfUploadLimits.LABEL + " file limit."'

    Update-Source $p '"PDF exceeds the maximum 1 GiB limit\."' '"PDF exceeds the maximum " + PdfUploadLimits.LABEL + " limit."'

    # ==========================================
    # STORED PDF ACCESS SERVICE
    # ==========================================

    $p = $java + "service/StoredPdfAccessService.java"

    Add-LimitImport $p "service"

    Update-Source $p '    private static final long MIB\s*=\s*1024L\s*\*\s*1024L;\s*\n' ''

    Update-Source $p 'MAX_PDF_SIZE\s*=\s*1024L\s*\*\s*MIB;' 'MAX_PDF_SIZE = PdfUploadLimits.MAX_BYTES;'

    Update-Source $p '"PDF exceeds the 1 GB limit\."' '"PDF exceeds the " + PdfUploadLimits.LABEL + " limit."'

    Update-Source $p 'Do not create a 1 GB byte array\.' 'Do not allocate the entire PDF in a byte array.'

    # ==========================================
    # UPLOAD REQUEST DTO
    # ==========================================

    $p = $java + "dto/UploadInitRequest.java"

    Add-LimitImport $p "dto"

    Update-Source $p 'value\s*=\s*1073741824L,' 'value = PdfUploadLimits.MAX_BYTES,'

    Update-Source $p '"PDF exceeds the maximum 1 GiB limit\."' '"PDF exceeds the maximum " + PdfUploadLimits.LABEL + " limit."'

    # ==========================================
    # SHARED FRONTEND CONFIGURATION
    # ==========================================

    New-Source ($front + "api/pdfLimits.js") @'
export const PDF_UPLOAD_LIMIT_MB = 50;

export const PDF_UPLOAD_LIMIT_BYTES =
  PDF_UPLOAD_LIMIT_MB * 1024 * 1024;

export const PDF_UPLOAD_LIMIT_LABEL =
  `${PDF_UPLOAD_LIMIT_MB} MB`;
'@

    # ==========================================
    # FRONTEND CHUNKED UPLOAD API
    # ==========================================

    $p = $front + "api/chunkedUploadApi.js"

    Update-Source $p 'import api, \{ getToken \} from "\./api";' `
        ('import api, { getToken } from "./api";' + "`n" + 'import { PDF_UPLOAD_LIMIT_BYTES, PDF_UPLOAD_LIMIT_LABEL } from "./pdfLimits";')

    Update-Source $p 'MAX_FILE_SIZE:\s*1024\s*\*\s*1024\s*\*\s*1024,' `
        "MAX_FILE_SIZE: PDF_UPLOAD_LIMIT_BYTES,`n  MAX_FILE_SIZE_LABEL: PDF_UPLOAD_LIMIT_LABEL,"

    Update-Source $p '"PDF size must not exceed 1 GB\."' '`PDF size must not exceed ${PDF_UPLOAD_LIMIT_LABEL}.`'

    # ==========================================
    # DOCUMENT API
    # ==========================================

    $p = $front + "api/documentApi.js"

    Update-Source $p 'import api, \{ getToken \} from "\./api";' `
        ('import api, { getToken } from "./api";' + "`n" + 'import { PDF_UPLOAD_LIMIT_BYTES } from "./pdfLimits";')

    Update-Source $p 'MAX_FILE_SIZE:\s*1024\s*\*\s*1024\s*\*\s*1024,' 'MAX_FILE_SIZE: PDF_UPLOAD_LIMIT_BYTES,'

    # ==========================================
    # FILE UPLOADER UI
    # ==========================================

    $p = $front + "components/FileUploader.jsx"

    Update-Source $p 'const fileLimitLabel\s*=\s*maxFileSize\s*===\s*MAX_PDF_SIZE\s*\?\s*"1 GB"\s*:\s*`\$\{maxFileSize / MIB\} MB`;' 'const fileLimitLabel = `${maxFileSize / MIB} MB`;'

    # ==========================================
    # AI STUDIO UI
    # ==========================================

    $p = $front + "pages/DocumentTool.jsx"

    Update-Source $p '"PDF must be valid and no larger than 1 GiB\."' '`PDF must be valid and no larger than ${UPLOAD_CONFIG.MAX_FILE_SIZE_LABEL}.`'

    Update-Source $p 'PDF documents up to 1 GiB\.' 'PDF documents up to {UPLOAD_CONFIG.MAX_FILE_SIZE_LABEL}.'

    # ==========================================
    # FILE VALIDATION TESTS
    # ==========================================

    $p = $test + "FileValidationServiceTest.java"

    Update-Source $p '\bGIB\b' 'MAX_PDF_BYTES' 4

    Update-Source $p 'MAX_PDF_BYTES\s*=\s*1024L\s*\*\s*MIB;' 'MAX_PDF_BYTES = 50L * MIB;'

    Update-Source $p 'OneGiB' 'FiftyMiB' 2

    Update-Source $p '1 GiB' '50 MiB' 3

    # ==========================================
    # CHUNKED UPLOAD TESTS
    # ==========================================

    $p = $test + "ChunkedUploadServiceTest.java"

    Update-Source $p 'MAX_FILE_SIZE\s*=\s*1024L\s*\*\s*1024L\s*\*\s*1024L;' 'MAX_FILE_SIZE = 50L * 1024L * 1024L;'

    Update-Source $p 'OneGiB' 'FiftyMiB' 2

    Update-Source $p '1 GiB' '50 MiB'

    Update-Source $p '128,\s*\n\s*result\.totalChunks\(\)' "7,`n                result.totalChunks()"

    # ==========================================
    # DOCUMENT STORAGE TESTS
    # ==========================================

    $p = $test + "DocumentStorageServiceTest.java"

    Update-Source $p '1024L\s*\*\s*1024L\s*\*\s*1024L\s*\+\s*1' '50L * 1024L * 1024L + 1'

    Update-Source $p 'ABOVE ONE GIB' 'ABOVE 50 MIB'

    # ==========================================
    # BENCHMARK CONFIGURATION
    # ==========================================

    Update-Source "tests/phase26/test_13_02_large_upload.py" 'MAX_FILE_SIZE\s*=\s*1024\*\*3' 'MAX_FILE_SIZE = 50 * 1024**2'

    # ==========================================
    # CREATE SOURCE BACKUP
    # ==========================================

    $backup = Join-Path `
        ([System.IO.Path]::GetTempPath()) `
        ("documind-pdf-limit-backup-" + [guid]::NewGuid().ToString("N"))

    [void][System.IO.Directory]::CreateDirectory($backup)

    foreach ($relative in $originals.Keys) {

        if ($null -ne $originals[$relative]) {

            $destination = Join-Path $backup $relative

            [void][System.IO.Directory]::CreateDirectory(
                (Split-Path -Parent $destination)
            )

            Copy-Item `
                -LiteralPath (Join-Path $root $relative) `
                -Destination $destination
        }
    }

    # ==========================================
    # APPLY VERIFIED CHANGES
    # ==========================================

    $written = @()

    try {

        foreach ($relative in $planned.Keys) {

            $path = Join-Path $root $relative

            $content = [string]$planned[$relative]

            $raw = $originals[$relative]

            if (
                $null -ne $raw -and
                [System.Text.Encoding]::UTF8.GetString([byte[]]$raw).Contains("`r`n")
            ) {

                $content = $content.Replace(
                    "`n",
                    "`r`n"
                )
            }

            $written += $relative

            [System.IO.File]::WriteAllText(
                $path,
                $content,
                $encoding
            )

            Write-Host "[UPDATED] $relative" -ForegroundColor Green
        }

    } catch {

        # Restore original files if writing fails.

        foreach ($relative in $written) {

            $path = Join-Path $root $relative

            $raw = $originals[$relative]

            if ($null -eq $raw) {

                if (Test-Path -LiteralPath $path) {

                    Remove-Item -LiteralPath $path -Force
                }

            } else {

                [System.IO.File]::WriteAllBytes(
                    $path,
                    [byte[]]$raw
                )
            }
        }

        throw
    }

    Write-Host ""

    Write-Host "====================================" -ForegroundColor Green
    Write-Host " DOCUMIND PDF LIMIT UPDATED" -ForegroundColor Green
    Write-Host "====================================" -ForegroundColor Green

    Write-Host "PDF LIMIT: 50 MiB (52,428,800 bytes)" -ForegroundColor Green

    Write-Host "Maximum chunks: 7" -ForegroundColor Green

    Write-Host "Updated $($planned.Count) files."

    Write-Host "Backup: $backup"

    Write-Host "Rebuild and run tests next."

} catch {

    Write-Host "FAILED: $($_.Exception.Message)" -ForegroundColor Red

    exit 1
}