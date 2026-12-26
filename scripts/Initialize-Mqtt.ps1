#requires -Version 7.2
[CmdletBinding()]
param(
    [Parameter(Mandatory)][guid]$HouseholdId,
    [Parameter(Mandatory)][guid]$DeviceKey,
    [switch]$Revoke,
    [string]$Directory = (Join-Path $PSScriptRoot '../.mqtt')
)
$ErrorActionPreference = 'Stop'
$broker = Join-Path $Directory 'broker'
New-Item -ItemType Directory -Path $broker -Force | Out-Null
$file = Join-Path $Directory 'clients.json'
function New-MqttPassword {
    [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
}
$clients = if (Test-Path -LiteralPath $file) {
    Get-Content -LiteralPath $file -Raw | ConvertFrom-Json -AsHashtable
} else {
    @{subscriber=New-MqttPassword;devices=@{}}
}
$key = $DeviceKey.ToString()
if ($Revoke) {
    if ($clients.devices[$key].household -ne $HouseholdId.ToString()) { throw 'Unknown household/device pair' }
    $clients.devices.Remove($key)
} else {
    $clients.devices[$key] = @{household=$HouseholdId.ToString();password=New-MqttPassword}
}
$acl = @('user het-ingestion','topic read homes/+/devices/+/telemetry','topic read homes/+/devices/+/availability')
$passwords = @("het-ingestion:$($clients.subscriber)")
foreach ($name in $clients.devices.Keys) {
    $entry = $clients.devices[$name]
    $topic = "homes/$([guid]$entry.household)/devices/$([guid]$name)"
    $acl += @("user $([guid]$name)","topic write $topic/telemetry","topic write $topic/availability")
    $passwords += "$([guid]$name):$($entry.password)"
}
# Only the hashes and exact ACL rules are mounted in Mosquitto.
$hashes = $passwords | docker run --rm -i --tmpfs /tmp --entrypoint sh eclipse-mosquitto:2.0.22 -ec 'umask 077; tr -d "\r" > /tmp/auth; mosquitto_passwd -U /tmp/auth; cat /tmp/auth'
if ($LASTEXITCODE -or $hashes.Count -ne $passwords.Count) { throw 'Password hashing failed' }
$hashes | Set-Content -LiteralPath "$broker/passwords" -Encoding ascii
$acl | Set-Content -LiteralPath "$broker/acl" -Encoding ascii
$clients | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $file
Write-Host 'Updated local credentials. Recreate the broker to apply changes and disconnect old sessions.'
