param(
    [string]$KafkaHome = $(if ($env:KAFKA_HOME) { $env:KAFKA_HOME } else { Join-Path $HOME 'tools\kafka' }),
    [string]$BootstrapServer = 'localhost:9092',
    # How long to wait for the broker to answer.
    [int]$WaitSeconds = 90
)

# Creates every topic of the project. Automatic creation is disabled on the broker, so a topic that is not
# listed here does not exist. start-kafka.ps1 runs this script by itself; running it again changes nothing.

# Kafka's .bat tools print harmless warnings on stderr: their exit codes decide success.
$ErrorActionPreference = 'Continue'

$topicsTool = Join-Path $KafkaHome 'bin\windows\kafka-topics.bat'

# Saga topics (contract: module contrat-event)
$sagaTopics = @(
    'sinistre.cree',
    'sinistre.police.validee',
    'sinistre.police.refusee',
    'sinistre.provision.reservee',
    'sinistre.provision.refusee',
    'sinistre.confirme',
    'sinistre.annule'
)
$otherTopics = @('claim-declared', 'expertise-completed', 'indemnity-paid')

$hostName, $port = $BootstrapServer -split ':'
$deadline = (Get-Date).AddSeconds($WaitSeconds)
while ($true) {
    $client = New-Object System.Net.Sockets.TcpClient
    try { $client.Connect($hostName, [int]$port); break }
    catch {
        if ((Get-Date) -gt $deadline) { Write-Error "No Kafka broker on $BootstrapServer."; exit 1 }
        Start-Sleep -Seconds 1
    }
    finally { $client.Dispose() }
}

$existing = @(& $topicsTool --bootstrap-server $BootstrapServer --list 2>$null)
foreach ($topic in $sagaTopics + $otherTopics) {
    if ($existing -contains $topic) { continue }
    # The key is the claim id: one claim = one partition, so its events stay in order within a topic.
    & $topicsTool --bootstrap-server $BootstrapServer --create --if-not-exists --topic $topic `
        --partitions 3 --replication-factor 1 2>$null | Out-Null
}

$existing = @(& $topicsTool --bootstrap-server $BootstrapServer --list 2>$null)
$missing = @($sagaTopics + $otherTopics | Where-Object { $existing -notcontains $_ })
if ($missing.Count -gt 0) {
    Write-Error "Topics not created: $($missing -join ', ')"
    exit 1
}
Write-Host "Kafka topics are ready: $(($sagaTopics + $otherTopics) -join ', ')"
