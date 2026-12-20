param(
    [string]$DataDir = $(if ($env:DATA_DIR) { $env:DATA_DIR } else { Join-Path $HOME '.sinistre-pro' })
)

# Deletes the H2 database files of the three business services, to start again with empty databases.
# All three go together: they refer to each other's ids.
$ErrorActionPreference = 'Stop'

foreach ($port in 8081, 8082, 8083) {
    if (Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue) {
        Write-Error "Port $port is in use: stop the applications first (.\scripts\stop-all.ps1)."
        exit 1
    }
}

$files = @('policiesdb', 'claimsdb', 'indemnitiesdb') |
    ForEach-Object { Get-ChildItem -Path (Join-Path $DataDir "$_.*") -File -ErrorAction SilentlyContinue }
if (-not $files) {
    Write-Host "No database in $DataDir."
    exit 0
}
$files | Remove-Item -Force
Write-Host "Deleted $(@($files).Count) file(s) from $DataDir. The databases are created again at the next start."
