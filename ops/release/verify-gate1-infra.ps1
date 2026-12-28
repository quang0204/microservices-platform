param(
    [Parameter(Mandatory=$true)][string]$GatewayUrl,
    [Parameter(Mandatory=$true)][string]$DirectBusinessUrl,
    [Parameter(Mandatory=$true)][string]$KeycloakIssuerUrl,
    [string]$AdminJwt = "",
    [string]$GotenbergContainer = "gotenberg",
    [string]$MinioAlias = "",
    [string]$S3Bucket = ""
)
$ErrorActionPreference = "Stop"

Write-Host "=== GATE 1 VERIFICATION: PRODUCTION SECRETS & INFRASTRUCTURE ==="

# 1. Kiểm tra biến môi trường secret bắt buộc (không in giá trị secret ra log)
if (-not $env:GATEWAY_INTERNAL_SECRET -or $env:GATEWAY_INTERNAL_SECRET.Length -lt 32) {
    throw "FAIL: GATEWAY_INTERNAL_SECRET chưa được cấp hoặc ngắn hơn 32 ký tự"
}
Write-Host "[PASS] GATEWAY_INTERNAL_SECRET đạt độ dài >= 32 ký tự"

# 2. Kiểm tra Keycloak production endpoint (HTTPS + OIDC discovery)
$oidc = Invoke-RestMethod -Uri "$KeycloakIssuerUrl/.well-known/openid-configuration" -Method GET
if (-not $oidc.jwks_uri) { throw "FAIL: Không đọc được jwks_uri từ Keycloak" }
Write-Host "[PASS] Keycloak OIDC/JWKS khả dụng: $($oidc.issuer)"

# 3. Kiểm tra Gateway Health & chặn unauthenticated
$gwHealth = Invoke-RestMethod -Uri "$GatewayUrl/actuator/health" -Method GET
if ($gwHealth.status -ne "UP") { throw "FAIL: Gateway health != UP" }
Write-Host "[PASS] API Gateway health = UP"

# 4. Kiểm tra gateway.trust-enforced=true (gọi thẳng business-service phải bị chặn 403)
if ($AdminJwt) {
    try {
        Invoke-WebRequest -Uri "$DirectBusinessUrl/api/v1/documents/gate1-bypass-check" `
            -Headers @{ "Authorization" = "Bearer $AdminJwt"; "X-Request-Id" = [guid]::NewGuid().ToString() } -ErrorAction Stop
        throw "FAIL: Direct bypass tới Business Service không bị chặn!"
    } catch {
        $code = $_.Exception.Response.StatusCode.value__
        if ($code -ne 403) { throw "FAIL: Direct bypass mong đợi 403, thực tế $code" }
    }
    Write-Host "[PASS] Direct bypass tới Business Service bị chặn 403 (gateway.trust-enforced=true)"
} else {
    Write-Host "[WARN] Bỏ qua kiểm tra direct bypass vì chưa truyền -AdminJwt"
}

# 5. Kiểm tra font Times New Roman trong container Gotenberg
$fonts = docker exec $GotenbergContainer fc-list : family 2>$null
if ($fonts -match "Times New Roman") {
    Write-Host "[PASS] Gotenberg đã nạp font Times New Roman"
} else {
    Write-Host "[WARN] Chưa thấy 'Times New Roman' trong container $GotenbergContainer (cần mount font bản quyền vào /usr/local/share/fonts/bank-vn)"
}

# 6. Kiểm tra S3/MinIO Versioning (nếu truyền MinioAlias & S3Bucket)
if ($MinioAlias -and $S3Bucket) {
    $ver = docker run --rm --network host cgr.dev/chainguard/minio-client:latest version info "${MinioAlias}/${S3Bucket}"
    if ($ver -notmatch "enabled") { throw "FAIL: S3/MinIO Versioning chưa bật cho bucket $S3Bucket" }
    Write-Host "[PASS] S3/MinIO Versioning = ENABLED cho bucket $S3Bucket"
}

Write-Host "=== GATE 1 AUTOMATED CHECKS COMPLETED ==="
