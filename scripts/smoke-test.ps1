param(
    [string]$BaseUrl = "http://localhost:8080",
    [switch]$RunAI
)

$ErrorActionPreference = "Stop"
$BaseUrl = $BaseUrl.TrimEnd("/")
$api = "$BaseUrl/api"
$checks = 0

$fixture = Join-Path `
    ([System.IO.Path]::GetTempPath()) `
    ("documind-smoke-" + [guid]::NewGuid().ToString("N") + ".pdf")

# ==========================================
# ASSERTION ENGINE
# ==========================================

function Assert-Check {

    param(
        [bool]$Condition,
        [string]$Label
    )

    if (-not $Condition) {
        throw "FAILED: $Label"
    }

    $script:checks++

    Write-Host "[PASS] $Label" -ForegroundColor Green
}

# ==========================================
# HTTP API CLIENT
# ==========================================

function Invoke-Api {

    param(
        [string]$Method,
        [string]$Path,
        [object]$Body = $null,
        [string]$Token = ""
    )

    $request = @{

        Uri = "$api$Path"

        Method = $Method

        TimeoutSec = 240

        ErrorAction = "Stop"
    }

    if ($Token) {

        $request.Headers = @{
            Authorization = "Bearer $Token"
        }
    }

    if ($null -ne $Body) {

        $request.ContentType = "application/json"

        $request.Body = ConvertTo-Json `
            -InputObject $Body `
            -Depth 10 `
            -Compress
    }

    return Invoke-RestMethod @request
}

# ==========================================
# HTTP ERROR VERIFICATION
# ==========================================

function Assert-HttpError {

    param(
        [scriptblock]$Action,
        [int]$ExpectedStatus,
        [string]$Label
    )

    $actual = 200

    try {

        & $Action | Out-Null

    } catch {

        if ($null -eq $_.Exception.Response) {
            throw
        }

        $actual = [int]$_.Exception.Response.StatusCode
    }

    Assert-Check `
        ($actual -eq $ExpectedStatus) `
        "$Label (HTTP $actual)"
}

# ==========================================
# REGISTER AND LOGIN
# ==========================================

function New-TestAccount {

    $email = "documind-smoke-" +
        [guid]::NewGuid().ToString("N") +
        "@example.test"

    $password = [guid]::NewGuid().ToString("N") + "!aA1"

    $registered = Invoke-Api `
        -Method POST `
        -Path "/auth/register" `
        -Body @{

            fullName = "DocuMind Smoke Test"

            email = $email

            password = $password
        }

    Assert-Check `
        (-not [string]::IsNullOrWhiteSpace($registered.token)) `
        "Registration returns JWT"

    $login = Invoke-Api `
        -Method POST `
        -Path "/auth/login" `
        -Body @{

            email = $email

            password = $password
        }

    Assert-Check `
        (-not [string]::IsNullOrWhiteSpace($login.token)) `
        "Login returns JWT"

    return @{

        Email = $email

        Token = $login.token
    }
}

# ==========================================
# GENERATE VALID TEST PDF
# ==========================================

function New-SmokePdf {

    param([string]$Path)

    $content = @(

        "BT",
        "/F1 12 Tf",
        "50 740 Td",
        "(Binary search uses sorted arrays and logarithmic time.) Tj",
        "0 -20 Td",
        "(Backtracking explores recursive choices and abandons invalid paths.) Tj",
        "0 -20 Td",
        "(A stack follows last in first out ordering.) Tj",
        "0 -20 Td",
        "(A queue follows first in first out ordering.) Tj",
        "0 -20 Td",
        "(PostgreSQL GIN indexes support full text search.) Tj",
        "ET"

    ) -join "`n"

    $content += "`n"

    $objects = @(

        "<< /Type /Catalog /Pages 2 0 R >>",

        "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",

        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",

        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",

        "<< /Length $($content.Length) >>`nstream`n${content}endstream"
    )

    $builder = New-Object System.Text.StringBuilder

    $offsets = @(0)

    [void]$builder.Append("%PDF-1.4`n")

    for ($i = 0; $i -lt $objects.Count; $i++) {

        $offsets += $builder.Length

        [void]$builder.Append(
            "$($i + 1) 0 obj`n$($objects[$i])`nendobj`n"
        )
    }

    $xrefOffset = $builder.Length

    [void]$builder.Append(
        "xref`n0 $($objects.Count + 1)`n"
    )

    [void]$builder.Append(
        "0000000000 65535 f `n"
    )

    for ($i = 1; $i -lt $offsets.Count; $i++) {

        [void]$builder.Append(
            ("{0:D10} 00000 n `n" -f $offsets[$i])
        )
    }

    [void]$builder.Append(
        "trailer`n<< /Size $($objects.Count + 1) /Root 1 0 R >>`nstartxref`n$xrefOffset`n%%EOF`n"
    )

    [System.IO.File]::WriteAllText(

        $Path,

        $builder.ToString(),

        [System.Text.Encoding]::ASCII
    )
}

# ==========================================
# AUTOMATED END-TO-END TESTS
# ==========================================

try {

    Write-Host ""
    Write-Host "====================================" -ForegroundColor Cyan
    Write-Host " DOCUMIND AUTOMATED SMOKE TEST" -ForegroundColor Cyan
    Write-Host "====================================" -ForegroundColor Cyan
    Write-Host ""

    Write-Host "Testing $BaseUrl" -ForegroundColor Cyan

    # TEST 1: Backend health

    $health = Invoke-Api `
        -Method GET `
        -Path "/health"

    Assert-Check `
        ($health.status -eq "UP") `
        "Backend and PostgreSQL readiness"

    # TEST 2: Unauthorized access

    Assert-HttpError {

        Invoke-Api `
            -Method GET `
            -Path "/learning/progress"

    } 401 "Unauthenticated learning endpoint is protected"

    # TEST 3: Invalid JWT

    Assert-HttpError {

        Invoke-Api `
            -Method GET `
            -Path "/auth/me" `
            -Token "invalid-token"

    } 401 "Invalid JWT is rejected"

    # TEST 4: Authentication

    $account = New-TestAccount

    $token = $account.Token

    $me = Invoke-Api `
        -Method GET `
        -Path "/auth/me" `
        -Token $token

    Assert-Check `
        ($me.authenticated -eq $true -and $me.email -eq $account.Email) `
        "JWT profile identity"

    # TEST 5: Document history

    $history = Invoke-Api `
        -Method GET `
        -Path "/pdf/history" `
        -Token $token

    Assert-Check `
        ($null -eq $history -or @($history).Count -eq 0) `
        "New user has empty document history"

    # TEST 6: Learning progress

    $progress = Invoke-Api `
        -Method GET `
        -Path "/learning/progress" `
        -Token $token

    Assert-Check `
        ($progress.quizzesCompleted -eq 0) `
        "New user has empty learning progress"

    # TEST 7: Create sample PDF

    New-SmokePdf -Path $fixture

    $hash = (Get-FileHash `
        -Path $fixture `
        -Algorithm SHA256).Hash.ToLowerInvariant()

    $fileSize = (Get-Item -LiteralPath $fixture).Length

    # TEST 8: Upload initialization

    $upload = Invoke-Api `
        -Method POST `
        -Path "/pdf/uploads/init" `
        -Token $token `
        -Body @{

            fileName = "documind-smoke.pdf"

            fileSizeBytes = $fileSize

            sha256 = $hash
        }

    Assert-Check `
        ($upload.totalChunks -eq 1 -and -not [string]::IsNullOrWhiteSpace($upload.uploadId)) `
        "Chunked upload initialized"

    # TEST 9: Upload PDF chunk

    if (-not (Get-Command curl.exe -ErrorAction SilentlyContinue)) {

        throw "curl.exe is required for multipart upload."
    }

    $chunkUrl = "$api/pdf/uploads/$($upload.uploadId)/chunks/0"

    $uploadResponse = & curl.exe `
        --silent `
        --show-error `
        --fail `
        --request PUT `
        --header "Authorization: Bearer $token" `
        --form "chunk=@$fixture;type=application/pdf" `
        $chunkUrl

    Assert-Check `
        ($LASTEXITCODE -eq 0) `
        "PDF chunk uploaded"

    # TEST 10: SHA-256 verification

    $completed = Invoke-Api `
        -Method POST `
        -Path "/pdf/uploads/$($upload.uploadId)/complete" `
        -Token $token

    Assert-Check `
        ($completed.integrityVerified -eq $true -and $completed.documentId -eq $hash) `
        "SHA-256 document integrity"

    $documentId = $completed.documentId

    # TEST 11: PDF extraction and indexing

    $prepared = Invoke-Api `
        -Method POST `
        -Path "/pdf/documents/$documentId/prepare" `
        -Token $token

    Assert-Check `
        ($prepared.status -eq "READY" -and $prepared.totalPages -eq 1 -and $prepared.totalChunks -gt 0) `
        "PDF text extraction and indexing"

    # TEST 12: Persistent document status

    $status = Invoke-Api `
        -Method GET `
        -Path "/pdf/documents/$documentId/status" `
        -Token $token

    Assert-Check `
        ($status.ready -eq $true) `
        "Persistent index status"

    # TEST 13: User isolation

    $other = New-TestAccount

    Assert-HttpError {

        Invoke-Api `
            -Method GET `
            -Path "/pdf/documents/$documentId/status" `
            -Token $other.Token

    } 404 "Cross-user document isolation"

    # ==========================================
    # LIVE GEMINI AI TESTS
    # ==========================================

    if ($RunAI) {

        Write-Host ""
        Write-Host "Running live Gemini tests..." -ForegroundColor Yellow

        # TEST: AI-generated quiz

        $quiz = Invoke-Api `
            -Method POST `
            -Path "/learning/quizzes" `
            -Token $token `
            -Body @{

                documentId = $documentId

                topic = "General review"
            }

        Assert-Check `
            ($quiz.questions.Count -ge 3 -and $quiz.questions.Count -le 5) `
            "AI quiz generation"

        # TEST: Hidden correct answers

        foreach ($question in $quiz.questions) {

            Assert-Check `
                ($question.options.Count -eq 4 -and -not ($question.PSObject.Properties.Name -contains "correctIndex")) `
                "Question options and hidden answer key"
        }

        # TEST: Quiz submission

        $answers = @($quiz.questions | ForEach-Object {

            @{

                questionId = $_.id

                selectedIndex = 0
            }
        })

        $result = Invoke-Api `
            -Method POST `
            -Path "/learning/quizzes/$($quiz.quizId)/submit" `
            -Token $token `
            -Body @{

                answers = $answers
            }

        Assert-Check `
            ($result.totalQuestions -eq $quiz.questions.Count) `
            "Server-side quiz grading"

        # TEST: Duplicate submission protection

        $retry = Invoke-Api `
            -Method POST `
            -Path "/learning/quizzes/$($quiz.quizId)/submit" `
            -Token $token `
            -Body @{

                answers = $answers
            }

        Assert-Check `
            ($retry.scorePercent -eq $result.scorePercent) `
            "Idempotent quiz submission"

        # TEST: Persistent adaptive learning progress

        $progress = Invoke-Api `
            -Method GET `
            -Path "/learning/progress" `
            -Token $token

        Assert-Check `
            ($progress.quizzesCompleted -eq 1) `
            "Persistent adaptive learning progress"

        # TEST: Cross-user quiz security

        Assert-HttpError {

            Invoke-Api `
                -Method GET `
                -Path "/learning/quizzes/$($quiz.quizId)/result" `
                -Token $other.Token

        } 404 "Cross-user quiz isolation"

    } else {

        Write-Host ""
        Write-Host "Live Gemini test skipped. Use -RunAI to enable it." -ForegroundColor Yellow
    }

    Write-Host ""
    Write-Host "====================================" -ForegroundColor Green
    Write-Host " SMOKE TEST PASSED: $checks checks" -ForegroundColor Green
    Write-Host "====================================" -ForegroundColor Green

} catch {

    Write-Host ""

    Write-Host `
        ("SMOKE TEST FAILED: " + $_.Exception.Message) `
        -ForegroundColor Red

    exit 1

} finally {

    if (Test-Path -LiteralPath $fixture) {

        Remove-Item `
            -LiteralPath $fixture `
            -Force
    }
}