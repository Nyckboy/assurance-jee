$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$stateFile = Join-Path $projectRoot '.run/processes.json'

if (-not (Test-Path -LiteralPath $stateFile)) {
    Write-Host 'No launcher state was found. Nothing to stop.'
    exit 0
}

# Stops a process and its children. taskkill writes to stderr when a process is already gone;
# 'Continue' (local to this function) keeps that from stopping the script.
function Stop-ProcessTree([int]$processId) {
    $ErrorActionPreference = 'Continue'
    & taskkill.exe /PID $processId /T /F 2>$null | Out-Null
}

function Get-CommandLine([int]$processId) {
    $process = Get-CimInstance Win32_Process -Filter "ProcessId = $processId" -ErrorAction SilentlyContinue
    if ($process) { return [string]$process.CommandLine }
    return ''
}

# Windows reuses process ids, so a process is only stopped when its command line shows that it is ours.
function Test-BelongsTo([int]$processId, [string]$applicationName) {
    $directory = Join-Path $projectRoot $applicationName
    $commandLine = Get-CommandLine $processId
    # The launcher's command line names the folder; the application's own one only names its main class.
    return $commandLine.IndexOf($directory, [StringComparison]::OrdinalIgnoreCase) -ge 0 -or
        $commandLine -match '\sma\.sinistrepro\.\S+Application\b'
}

function Get-ListeningProcessId([int]$port) {
    Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue |
        Select-Object -ExpandProperty OwningProcess -Unique
}

$stillRunning = @()
$processes = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
foreach ($process in @($processes)) {
    $port = ([Uri]$process.HealthUrl).Port

    if (Test-BelongsTo $process.ProcessId $process.Name) {
        Stop-ProcessTree $process.ProcessId
    }

    # The launcher may be gone while its Java process still runs: look for it on the application's port.
    foreach ($listener in @(Get-ListeningProcessId $port)) {
        if ($listener -and (Test-BelongsTo $listener $process.Name)) {
            Stop-ProcessTree $listener
        }
    }

    $attempt = 0
    while ((Get-ListeningProcessId $port) -and $attempt -lt 10) {
        Start-Sleep -Milliseconds 500
        $attempt++
    }
    if (Get-ListeningProcessId $port) {
        $stillRunning += $process.Name
        Write-Warning "$($process.Name): port $port is still in use by process $(Get-ListeningProcessId $port)."
    }
    else {
        Write-Host "Stopped $($process.Name) (port $port is free)."
    }
}

Remove-Item -LiteralPath $stateFile -Force
if ($stillRunning.Count -gt 0) { exit 1 }
