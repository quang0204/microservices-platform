param(
    [string]$MinioAlias = "prod-minio",
    [string]$Bucket = "quang-identity-pdf-2026",
    [string]$OutputDir = ".\backups\minio"
)
$ErrorActionPreference = "Stop"
$ts = Get-Date -Format "yyyyMMdd_HHmmss"
$dest = Join-Path $OutputDir "${Bucket}_${ts}"
New-Item -ItemType Directory -Force -Path $dest | Out-Null
# Dùng minio-client (mc mirror) giữ nguyên toàn bộ object keys
docker run --rm --network host -v "${dest}:/backup" cgr.dev/chainguard/minio-client:latest mirror --overwrite "${MinioAlias}/${Bucket}" /backup
Write-Host "[BACKUP-MINIO] OK: Mirrored $Bucket to $dest"
