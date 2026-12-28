param(
    [string]$BaseUrl = "http://127.0.0.1:8081"
)

$ErrorActionPreference = "Stop"
$BaseUrl = $BaseUrl.TrimEnd("/")
$script:passed = 0

function Check($condition, $label) {
    if (!$condition) {
        throw "[FAIL] $label"
    }

    $script:passed++
    Write-Host "[PASS] $label" -ForegroundColor Green
}

function Expect-Status($action, $expected, $label) {
    $actual = 0

    try {
        & $action | Out-Null
    } catch {
        if ($_.Exception.Response) {
            $actual = [int]$_.Exception.Response.StatusCode
        } else {
            throw
        }
    }

    Check ($actual -eq $expected) $label
}

$health = Invoke-RestMethod "$BaseUrl/api/health" -TimeoutSec 90

Check ($health.status -eq "UP") "Backend and database health"

$email = "session-$([guid]::NewGuid().ToString('N'))@example.com"
$password = "DocuMind-Test-$([guid]::NewGuid().ToString('N'))!"

$details = @{
    fullName = "Session Test"
    email = $email
    password = $password
} | ConvertTo-Json -Compress

$headers = @{
    "X-DocuMind-Session" = "1"
}

$registration = Invoke-WebRequest `
    -Uri "$BaseUrl/api/auth/register" `
    -Method Post `
    -ContentType "application/json" `
    -Body $details `
    -SessionVariable browser `
    -UseBasicParsing `
    -TimeoutSec 90

$account = $registration.Content | ConvertFrom-Json

Check (![string]::IsNullOrWhiteSpace($account.token)) "Registration returns JWT"

$cookieHeader = [string]$registration.Headers["Set-Cookie"]

Check ($cookieHeader -match "HttpOnly") "HttpOnly cookie issued"

Check ($cookieHeader -match "SameSite=Strict") "Strict SameSite protection"

Check ($cookieHeader -match "Max-Age=[1-9][0-9]*") "Persistent cookie expiration configured"

if ($BaseUrl.StartsWith("https://")) {
    Check ($cookieHeader -match "(?i);\s*Secure(?:;|$)") "HTTPS Secure cookie"
}

$uri = [uri]"$BaseUrl/api/auth/refresh"

$cookie = $browser.Cookies.GetCookies($uri)["documind_remember"]

Check ($null -ne $cookie) "Browser received persistent session cookie"

# Simulate reopening a browser with the persistent cookie but no access JWT.

$reopened = New-Object Microsoft.PowerShell.Commands.WebRequestSession

$copy = New-Object System.Net.Cookie -ArgumentList @(
    "documind_remember",
    $cookie.Value,
    "/api/auth"
)

$copy.Secure = $cookie.Secure
$reopened.Cookies.Add($uri, $copy)

Expect-Status {
    Invoke-RestMethod `
        -Uri "$BaseUrl/api/auth/refresh" `
        -Method Post `
        -Headers $headers `
        -TimeoutSec 30
} 401 "Refresh without session cookie rejected"

Expect-Status {
    Invoke-RestMethod `
        -Uri "$BaseUrl/api/auth/refresh" `
        -Method Post `
        -WebSession $reopened `
        -TimeoutSec 30
} 403 "Refresh without required session header rejected"

$renewed = Invoke-RestMethod `
    -Uri "$BaseUrl/api/auth/refresh" `
    -Method Post `
    -WebSession $reopened `
    -Headers $headers `
    -TimeoutSec 90

Check (![string]::IsNullOrWhiteSpace($renewed.token)) "Silent authentication returns JWT"

Check ($renewed.userId -eq $account.userId) "Correct user restored without password"

$profile = Invoke-RestMethod `
    -Uri "$BaseUrl/api/auth/me" `
    -Headers @{ Authorization = "Bearer $($renewed.token)" }

Check ($profile.authenticated -eq $true -and $profile.email -eq $email) "Renewed JWT authenticates correct user"

# Keep the original cookie in $reopened to test server-side revocation.

$logout = Invoke-WebRequest `
    -Uri "$BaseUrl/api/auth/logout" `
    -Method Post `
    -WebSession $browser `
    -Headers $headers `
    -UseBasicParsing

Check ($logout.StatusCode -eq 204) "Logout successful"

Expect-Status {
    Invoke-RestMethod `
        -Uri "$BaseUrl/api/auth/refresh" `
        -Method Post `
        -WebSession $reopened `
        -Headers $headers `
        -TimeoutSec 30
} 401 "Previously issued session rejected after logout"

$login = Invoke-RestMethod `
    -Uri "$BaseUrl/api/auth/login" `
    -Method Post `
    -ContentType "application/json" `
    -Body (@{email=$email; password=$password} | ConvertTo-Json) `
    -SessionVariable freshBrowser

Check (![string]::IsNullOrWhiteSpace($login.token)) "Existing account can sign in again"

Invoke-RestMethod `
    -Uri "$BaseUrl/api/auth/logout" `
    -Method Post `
    -WebSession $freshBrowser `
    -Headers $headers | Out-Null

Write-Host ""
Write-Host "PERSISTENT SESSION TEST PASSED: $script:passed checks" -ForegroundColor Green