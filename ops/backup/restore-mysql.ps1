param(
    [Parameter(Mandatory=$true)][string]$BackupFile,
    [string]$ContainerName = "mysql-prod",
    [string]$Database = "business_db",
    [string]$Username = "backup_user",
    [string]$Password = $env:DB_BACKUP_PASSWORD
)
$ErrorActionPreference = "Stop"
if (!(Test-Path $BackupFile)) { throw "Backup file not found: $BackupFile" }
$shaFile = "$BackupFile.sha256"
if (Test-Path $shaFile) {
    $expected = (Get-Content $shaFile).Split(" ")[0].Trim()
    $actual = (Get-FileHash $BackupFile -Algorithm SHA256).Hash
    if ($expected -ne $actual) { throw "SHA-256 mismatch for $BackupFile" }
}
Get-Content $BackupFile -Raw | docker exec -i -e "MYSQL_PWD=$Password" $ContainerName mysql -u $Username $Database
Write-Host "[RESTORE-MYSQL] OK: Restored $BackupFile into $Database"
