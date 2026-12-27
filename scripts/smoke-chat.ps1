param(
    [string]$BaseUrl = "http://127.0.0.1:50709"
)

$ErrorActionPreference = "Stop"
$api = $BaseUrl.TrimEnd("/") + "/api"
$script:checks = 0

function Check {
    param([bool]$ok, [string]$label)

    if (-not $ok) {
        throw "[FAIL] $label"
    }

    $script:checks++
    Write-Host "[PASS] $label" -ForegroundColor Green
}

function Call {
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
        $request.Body = ConvertTo-Json -InputObject $Body -Depth 8 -Compress
    }

    Invoke-RestMethod @request
}

$email = "railway-chat-" + [guid]::NewGuid().ToString("N") + "@example.test"
$password = [guid]::NewGuid().ToString("N") + "!aA1"

$registered = Call POST "/auth/register" @{
    fullName = "Railway Chat Test"
    email = $email
    password = $password
}

$token = $registered.token

Check ([bool]$token) "JWT registration"

$conversation = Call POST "/learning/support/conversations" $null $token
$id = [string]$conversation.conversationId

Check ([bool]$id) "Conversation created"

$list = Call GET "/learning/support/conversations" $null $token

Check (-not (@($list.conversationId) -contains $id)) "Blank draft hidden"

$marker = "DM-" + [guid]::NewGuid().ToString("N").Substring(0, 8)

$first = Call POST "/learning/support/chat" @{
    conversationId = $id
    question = "Remember this verification code for our conversation: $marker"
} $token

Check (-not [string]::IsNullOrWhiteSpace($first.answer)) "Live Gemini response"

$list = Call GET "/learning/support/conversations" $null $token

Check (@($list.conversationId) -contains $id) "Completed conversation visible"

$login = Call POST "/auth/login" @{
    email = $email
    password = $password
}

$token = $login.token

Check ([bool]$token) "Fresh login successful"

$history = Call GET "/learning/support/conversations/$id/history" $null $token

Check ((@($history.id) -contains $first.id) -and (@($history.id).Count -eq 1)) "Chat persisted after fresh login"

$second = Call POST "/learning/support/chat" @{
    conversationId = $id
    question = "What verification code did I ask you to remember? Return the exact code only."
} $token

Check ([string]$second.answer -match [regex]::Escape($marker)) "AI remembers previous conversation"

$history = Call GET "/learning/support/conversations/$id/history" $null $token

Check (@($history.id).Count -eq 2) "Both conversation turns saved"

Call DELETE "/learning/support/conversations/$id" $null $token | Out-Null

$list = Call GET "/learning/support/conversations" $null $token

Check (-not (@($list.conversationId) -contains $id)) "Manual conversation deletion"

Write-Host ""
Write-Host "AI CHAT SMOKE TEST PASSED: $script:checks/10" -ForegroundColor Green

