param(
    # Topic to read the message from, for example sinistre.police.validee
    [Parameter(Mandatory)][string]$Topic,
    # Claim whose last message is sent again
    [Parameter(Mandatory)][long]$ClaimId,
    # Topic to send it to (default: the same one)
    [string]$To = $Topic,
    # Give the copy a new eventId: the same fact published again, instead of the same message replayed
    [switch]$NewEventId,
    [string]$KafkaHome = $(if ($env:KAFKA_HOME) { $env:KAFKA_HOME } else { Join-Path $HOME 'tools\kafka' }),
    [string]$BootstrapServer = 'localhost:9092'
)

# Sends an existing saga message again, to test replays and compensation by hand:
#   Replay (TP, test T1):       .\scripts\replay-event.ps1 -Topic sinistre.police.validee -ClaimId 1
#   Cancellation (TP, test 4):  .\scripts\replay-event.ps1 -Topic sinistre.confirme -To sinistre.annule -ClaimId 1
#   Inbox (TP V8.1, T-inbox):   .\scripts\replay-event.ps1 -Topic sinistre.confirme -ClaimId 1
#   Same, new eventId:          .\scripts\replay-event.ps1 -Topic sinistre.confirme -ClaimId 1 -NewEventId

# Kafka's .bat tools print harmless warnings on stderr: their exit codes decide success.
$ErrorActionPreference = 'Continue'
$utf8 = New-Object System.Text.UTF8Encoding $false
[Console]::OutputEncoding = $utf8
$OutputEncoding = $utf8

$bin = Join-Path $KafkaHome 'bin\windows'
$messages = & (Join-Path $bin 'kafka-console-consumer.bat') --bootstrap-server $BootstrapServer --topic $Topic `
    --from-beginning --timeout-ms 8000 --formatter-property print.key=true --formatter-property key.separator=# 2>$null

$last = $messages | Where-Object { $_ -like "$ClaimId#{*" } | Select-Object -Last 1
if (-not $last) {
    Write-Error "No message for claim $ClaimId on $Topic."
    exit 1
}

if ($NewEventId) {
    $last = $last -replace '"eventId":"[^"]+"', ('"eventId":"' + [guid]::NewGuid() + '"')
}

$last | & (Join-Path $bin 'kafka-console-producer.bat') --bootstrap-server $BootstrapServer --topic $To `
    --reader-property parse.key=true --reader-property key.separator=# 2>$null | Out-Null
if ($LASTEXITCODE -ne 0) {
    Write-Error "The message could not be sent to $To."
    exit 1
}
Write-Host "Sent to ${To}:"
Write-Host $last
