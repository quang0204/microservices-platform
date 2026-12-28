param(
    [Parameter(Mandatory=$true)][string]$BackupDir,
    [string]$MinioAlias = "prod-minio",
    [string]$Bucket = "quang-identity-pdf-2026"
)
$ErrorActionPreference = "Stop"
if (!(Test-Path $BackupDir)) { throw "Backup directory not found: $BackupDir" }
docker run --rm --network host -v "${BackupDir}:/backup:ro" cgr.dev/chainguard/minio-client:latest mirror --overwrite /backup "${MinioAlias}/${Bucket}"
Write-Host "[RESTORE-MINIO] OK: Restored $BackupDir to $Bucket"
