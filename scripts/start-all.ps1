param(
    [switch]$WaitForHealth
)

$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$stateDirectory = Join-Path $projectRoot '.run'
$logDirectory = Join-Path $stateDirectory 'logs'
$stateFile = Join-Path $stateDirectory 'processes.json'

if (Test-Path -LiteralPath $stateFile) {
    throw "A previous launcher state exists at $stateFile. Run .\scripts\stop-all.ps1 first."
}

New-Item -ItemType Directory -Path $logDirectory -Force | Out-Null

# The config server starts first: the other applications read their configuration from it at startup.
$configServer = @{ Name = 'config-server'; Directory = 'config-server'; HealthUrl = 'http://localhost:8888/actuator/health' }
# The discovery server starts next: the other applications register with it.
$discoveryServer = @{ Name = 'discovery-server'; Directory = 'discovery-server'; HealthUrl = 'http://localhost:8761/actuator/health' }

$applications = @(
    @{ Name = 'api-gateway'; Directory = 'api-gateway'; HealthUrl = 'http://localhost:8080/actuator/health' },
    @{ Name = 'service-polices'; Directory = 'service-polices'; HealthUrl = 'http://localhost:8081/actuator/health' },
    @{ Name = 'service-sinistres'; Directory = 'service-sinistres'; HealthUrl = 'http://localhost:8082/actuator/health' },
    @{ Name = 'service-indemnites'; Directory = 'service-indemnites'; HealthUrl = 'http://localhost:8083/actuator/health' }
)

function Start-Application($application) {
    $applicationDirectory = Join-Path $projectRoot $application.Directory
    $stdout = Join-Path $logDirectory "$($application.Name).out.log"
    $stderr = Join-Path $logDirectory "$($application.Name).err.log"

    $process = Start-Process -FilePath (Join-Path $applicationDirectory 'mvnw.cmd') `
        -ArgumentList 'spring-boot:run' `
        -WorkingDirectory $applicationDirectory `
        -WindowStyle Hidden `
        -RedirectStandardOutput $stdout `
        -RedirectStandardError $stderr `
        -PassThru

    Write-Host "Started $($application.Name) (launcher PID $($process.Id))."
    return [PSCustomObject]@{
        Name = $application.Name
        ProcessId = $process.Id
        HealthUrl = $application.HealthUrl
    }
}

function Wait-ForHealth($application, [int]$attempts = 30) {
    for ($attempt = 1; $attempt -le $attempts; $attempt++) {
        try {
            $response = Invoke-RestMethod -Uri $application.HealthUrl -TimeoutSec 2
            if ($response.status -eq 'UP') {
                Write-Host "$($application.Name) is UP: $($application.HealthUrl)"
                return $true
            }
        }
        catch {
            Start-Sleep -Seconds 2
        }
    }
    Write-Warning "$($application.Name) did not become healthy. Check .run/logs/$($application.Name).err.log"
    return $false
}

# taskkill writes to stderr when a process is already gone; 'Continue' keeps that from hiding the real error.
function Stop-ProcessTree([int]$processId) {
    $ErrorActionPreference = 'Continue'
    & taskkill.exe /PID $processId /T /F 2>$null | Out-Null
}

# UP is not enough: the gateway also needs to have read the service from Eureka before it can route to it.
function Wait-ForRoute([string]$url, [int]$attempts = 45) {
    for ($attempt = 1; $attempt -le $attempts; $attempt++) {
        try {
            Invoke-RestMethod -Uri $url -TimeoutSec 5 | Out-Null
            Write-Host "Gateway route is ready: $url"
            return
        }
        catch {
            Start-Sleep -Seconds 2
        }
    }
    Write-Warning "The gateway cannot reach $url yet. Check http://localhost:8761 and .run/logs/api-gateway.out.log"
}

# The services depend on the contrat-event module, which must be in the local Maven repository first.
# It is installed only when its content changed: an open IDE locks the installed jar, which cannot be replaced then.
Add-Type -AssemblyName System.IO.Compression

# Name and hash of each compiled class of a jar. Read in shared mode, so a jar open in an IDE can be read too.
function Get-JarClasses([string]$path) {
    $stream = [IO.File]::Open($path, 'Open', 'Read', 'ReadWrite, Delete')
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        $jar = New-Object IO.Compression.ZipArchive $stream
        $lines = foreach ($entry in ($jar.Entries | Where-Object { $_.FullName -like '*.class' } | Sort-Object FullName)) {
            $content = $entry.Open()
            try { $entry.FullName + ' ' + [BitConverter]::ToString($sha.ComputeHash($content)) } finally { $content.Dispose() }
        }
        return $lines -join "`n"
    }
    finally { $stream.Dispose() }
}

function Invoke-ContractBuild([string]$goal) {
    $build = Start-Process -FilePath (Join-Path $projectRoot 'service-sinistres/mvnw.cmd') `
        -ArgumentList '-q', '-f', "`"$(Join-Path $projectRoot 'contrat-event/pom.xml')`"", $goal `
        -WorkingDirectory (Join-Path $projectRoot 'service-sinistres') `
        -WindowStyle Hidden -RedirectStandardOutput $contractLog -PassThru -Wait
    return $build.ExitCode -eq 0
}

function Install-EventContract {
    $module = Join-Path $projectRoot 'contrat-event'
    $jarName = 'contrat-event-0.0.1-SNAPSHOT.jar'
    $installedJar = Join-Path $HOME ".m2/repository/ma/sinistrepro/contrat-event/0.0.1-SNAPSHOT/$jarName"
    $sources = @(Get-Item -LiteralPath (Join-Path $module 'pom.xml')) +
        @(Get-ChildItem -LiteralPath (Join-Path $module 'src') -Recurse -File)
    $lastChange = ($sources | Measure-Object -Property LastWriteTime -Maximum).Maximum
    if ((Test-Path -LiteralPath $installedJar) -and (Get-Item -LiteralPath $installedJar).LastWriteTime -ge $lastChange) {
        return
    }

    Write-Host 'Building contrat-event...'
    if (-not (Invoke-ContractBuild 'package')) { throw "Building contrat-event failed. See $contractLog" }
    # Switching branches changes the dates of the sources, not always their content.
    if ((Test-Path -LiteralPath $installedJar) -and
        (Get-JarClasses $installedJar) -eq (Get-JarClasses (Join-Path $module "target/$jarName"))) {
        return
    }
    if (-not (Invoke-ContractBuild 'install')) {
        throw "Installing contrat-event failed. If the jar could not be replaced, close the IDE that uses it and retry. See $contractLog"
    }
}
$contractLog = Join-Path $logDirectory 'contrat-event.log'
Install-EventContract

$startedProcesses = @()
try {
    $startedProcesses += Start-Application $configServer
    if (-not (Wait-ForHealth $startedProcesses[0] 60)) {
        throw 'The config server must be UP before the other applications start.'
    }

    $startedProcesses += Start-Application $discoveryServer
    if (-not (Wait-ForHealth $startedProcesses[1] 60)) {
        throw 'The discovery server must be UP before the other applications start.'
    }

    foreach ($application in $applications) {
        $startedProcesses += Start-Application $application
    }

    $startedProcesses | ConvertTo-Json | Set-Content -LiteralPath $stateFile -Encoding utf8
}
catch {
    foreach ($process in $startedProcesses) {
        Stop-ProcessTree $process.ProcessId
    }
    throw
}

if ($WaitForHealth) {
    foreach ($application in $startedProcesses | Select-Object -Skip 2) {
        Wait-ForHealth $application | Out-Null
    }
    foreach ($path in 'policies', 'claims', 'indemnities') {
        Wait-ForRoute "http://localhost:8080/api/$path"
    }
}

Write-Host 'All launchers have started. Use .\scripts\stop-all.ps1 when you are done.'
