param(
    [Parameter(Mandatory=$true)][string]$GatewayUrl,
    [string]$DirectBusinessUrl = "",
    [string]$AdminJwt = ""
)
$ErrorActionPreference = "Stop"

# 1. Gateway Health
$gwHealth = Invoke-RestMethod -Uri "$GatewayUrl/actuator/health" -Method GET
if ($gwHealth.status -ne "UP") { throw "Gateway health is not UP" }
Write-Host "[SMOKE] Gateway health: UP"

# 2. Unauthenticated request must return 401
try {
    Invoke-WebRequest -Uri "$GatewayUrl/api/v1/documents/smoke-check" -Headers @{ "X-Request-Id" = [guid]::NewGuid().ToString() } -ErrorAction Stop
    throw "Expected 401 for unauthenticated request"
} catch {
    if ($_.Exception.Response.StatusCode.value__ -ne 401) { throw "Expected 401, got $($_.Exception.Response.StatusCode.value__)" }
}
Write-Host "[SMOKE] Unauthenticated blocked: 401"

# 3. Direct bypass check (nếu truyền DirectBusinessUrl)
if ($DirectBusinessUrl -and $AdminJwt) {
    try {
        Invoke-WebRequest -Uri "$DirectBusinessUrl/api/v1/documents/smoke-check" `
            -Headers @{ "Authorization" = "Bearer $AdminJwt"; "X-Request-Id" = [guid]::NewGuid().ToString() } -ErrorAction Stop
        throw "Expected 403 for direct business-service bypass"
    } catch {
        if ($_.Exception.Response.StatusCode.value__ -ne 403) { throw "Expected 403 bypass block, got $($_.Exception.Response.StatusCode.value__)" }
    }
    Write-Host "[SMOKE] Direct bypass blocked: 403"
}
Write-Host "[SMOKE] ALL CHECKS PASSED"
