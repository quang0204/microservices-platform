param(
    [string]$ContainerName = "mysql-prod",
    [string]$Database = "business_db",
    [string]$Username = "backup_user",
    [string]$Password = $env:DB_BACKUP_PASSWORD,
    [string]$OutputDir = ".\backups\mysql"
)
$ErrorActionPreference = "Stop"
New-Item -ItemType Directory -Force -Path $OutputDir | Out-Null
$ts = Get-Date -Format "yyyyMMdd_HHmmss"
$outFile = Join-Path $OutputDir "${Database}_${ts}.sql"
docker exec -e "MYSQL_PWD=$Password" $ContainerName mysqldump --single-transaction --routines --triggers --hex-blob --no-tablespaces -u $Username $Database | Out-File -FilePath $outFile -Encoding utf8
$hash = (Get-FileHash $outFile -Algorithm SHA256).Hash
Set-Content -Path "$outFile.sha256" -Value "$hash  $(Split-Path $outFile -Leaf)"
Write-Host "[BACKUP-MYSQL] OK: $outFile (SHA256=$hash)"
