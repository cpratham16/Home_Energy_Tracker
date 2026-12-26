# Dot-sourced by verify-phase1a.ps1 -Mqtt with a dedicated household.
$env:MQTT_PASSWORD = $mqttClients.devices[$mqttKey].password
$mqttNow = [DateTimeOffset]::UtcNow
$mqttRange = "from=$($mqttNow.AddMinutes(-2).UtcDateTime.ToString('s'))Z&to=$($mqttNow.AddMinutes(5).UtcDateTime.ToString('s'))Z"
$mqttSummary = "$mqttPath/energy/summary?$mqttRange"
$null = Test-Endpoint owner POST "$mqttPath/alert-rules" 201 @{metric='POWER_W';deviceId=$mqttDevice.id;threshold=800;cooldownSeconds=0}

function Wait-MqttStatus([bool]$online) {
    $expected = if ($online) { 'ONLINE' } else { 'OFFLINE' }
    for ($attempt=0; $attempt -lt 25; $attempt++) {
        $status = Test-Endpoint owner GET "$mqttItem/status" 200
        if ($status.status -eq $expected -and $status.brokerOnline -eq $online) { return $status }
        Start-Sleep -Seconds 1
    }
    throw "Expected MQTT status $expected, received $($status.status) / $($status.brokerOnline)"
}

function Get-MqttPoints {
    Invoke-RestMethod "$env:INFLUX_URL/api/v2/query?org=pratham" -Method Post -Headers @{Authorization="Token $env:INFLUX_TOKEN"} -ContentType 'application/vnd.flux' -Body $query
}

$mqttIds = docker run --rm --network "container:$mqttBroker" -e MQTT_PASSWORD --mount "type=bind,source=$PSScriptRoot/mqtt-probe.py,target=/probe.py,readonly" --entrypoint python het-simulator:phase2 /probe.py $mqttHouse.id $mqttKey $household.id $device.deviceKey
if ($LASTEXITCODE) { throw 'MQTT authentication, ACL or fixture failed' }
$mqttIds = ConvertFrom-Json -InputObject $mqttIds
Write-Host 'Verified invalid password, cross-device and cross-household PUBACK denials.'
for ($attempt=0; $attempt -lt 35; $attempt++) {
    Start-Sleep -Seconds 1
    $mqttReport = Test-Endpoint owner GET $mqttSummary 200
    if ($mqttReport.energyKwh -eq 0.025 -and (Invoke-RestMethod $mailUrl).total -eq 4) { break }
}
if ($attempt -eq 35) { throw "MQTT usage or notification mismatch. Got $($mqttReport.energyKwh) kWh. Logs in $work" }
if (@(Test-Endpoint owner GET "$mqttPath/alerts" 200).Count -ne 1) { throw 'MQTT alert count' }
$mqttPoints = Get-MqttPoints
foreach ($eventId in $mqttIds) {
    if ([regex]::Matches($mqttPoints,$eventId).Count -ne 1) { throw 'MQTT projection missing or duplicated' }
}
# Check the actual wire key, source, identity and every valid publication including replay.
$stream = docker exec $broker /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server 127.0.0.1:9095 --topic energy.telemetry.v1 --from-beginning --timeout-ms 4000 --property print.key=true 2> "$work/kafka-read.err"
$mqttRecords = @($stream | Where-Object { $_.StartsWith("$mqttKey`t") } | ForEach-Object { ($_ -split "`t",2)[1] | ConvertFrom-Json })
if ($mqttRecords.Count -ne 4) { throw "Expected four valid MQTT Kafka records including replay, got $($mqttRecords.Count)" }
for ($n=0;$n -lt 4;$n++) {
    $record = $mqttRecords[$n]
    if ($record.source -ne 'MQTT_SIMULATOR' -or $record.householdId -ne $mqttHouse.id -or
        $record.reading.deviceKey -ne $mqttKey -or $record.reading.eventId -ne $mqttIds[@(0,1,2,1)[$n]]) {
        throw 'Kafka MQTT record mismatch'
    }
}
Write-Host 'Verified four Kafka records, three unique InfluxDB points, 0.025 kWh, one alert and one new email.'
$simArgs = @('--network',"container:$mqttBroker",'-e','MQTT_PASSWORD','het-simulator:phase2','--host','127.0.0.1','--home-key',$mqttHouse.id,'--device-key',$mqttKey,'--initial-energy-wh','1030')
$simContainer = docker run -d @simArgs --count 0 --interval 60
if ($LASTEXITCODE -or $simContainer -notmatch '^[a-f0-9]{64}$') { throw 'Could not start test simulator' }
$containers = @($simContainer) + $containers
$connected = Wait-MqttStatus $true
for ($attempt=0;$attempt -lt 20;$attempt++) {
    if ((Test-Endpoint owner GET $mqttSummary 200).energyKwh -eq 0.030) { break }
    Start-Sleep -Seconds 1
}
if ($attempt -eq 20) { throw 'Simulator reading did not arrive' }
docker kill $simContainer | Out-Null
if ($LASTEXITCODE) { throw 'Simulator interruption failed' }
$lost = Wait-MqttStatus $false
if (!$lost.lastSeenAt) { throw 'Last Will cleared telemetry freshness' }
Write-Host 'Verified simulator online and unexpected disconnect via Last Will.'
$simOutput = docker run --rm @simArgs --count 3 --interval 2
if ($LASTEXITCODE) { throw 'Simulator reconnect failed' }
$lastSim = @($simOutput | Where-Object { $_ -match 'energy_total=' })[-1]
if ($lastSim -notmatch 'id=([0-9a-f-]+).*energy_total=([0-9.]+) Wh') { throw 'Cannot read simulator result' }
$lastId = $Matches[1]
$expectedKwh = ([decimal]::Parse($Matches[2], [Globalization.CultureInfo]::InvariantCulture) - 1000)/1000
for ($attempt=0;$attempt -lt 25;$attempt++) {
    Start-Sleep -Seconds 1
    $mqttReport = Test-Endpoint owner GET $mqttSummary 200
    # ConvertFrom-Json returns a double. Compare at storage precision, one microWh.
    $actualMicroWh = [Math]::Round([double]$mqttReport.energyKwh * 1e9)
    if ($actualMicroWh -eq [long]($expectedKwh * 1000000000) -and (Get-MqttPoints).Contains($lastId)) { break }
}
if ($attempt -eq 25) { throw "Reconnect expected $expectedKwh, got $($mqttReport.energyKwh)" }
$graceful = Wait-MqttStatus $false
if ($graceful.lastSeenAt -le $lost.lastSeenAt) { throw 'No new telemetry after reconnect' }
Write-Host "Verified reconnect, graceful offline and reconciled simulator total of $expectedKwh kWh."
$availability = docker exec $broker /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server 127.0.0.1:9095 --topic energy.availability.v1 --from-beginning --max-messages 4 --timeout-ms 6000 2> "$work/kafka-status.err"
$transitions = @($availability | ForEach-Object { $_ | ConvertFrom-Json } | Where-Object deviceKey -eq $mqttKey | ForEach-Object { $_.online })
if (($transitions -join ',') -ne 'True,False,True,False') { throw "Availability mismatch $transitions" }
Write-Host 'Verified Kafka availability sequence online, Last Will offline, online, graceful offline.'
if ($Dashboard) { . "$PSScriptRoot/dashboard-checks.ps1" }
Test-Endpoint owner DELETE $mqttItem 204
$mqttDenied = docker run --rm @simArgs --count 1
if ($LASTEXITCODE -or ($mqttDenied -join ' ') -notmatch 'id=([0-9a-f-]+) power=') { throw 'Deactivated device test publish failed' }
$deniedId = $Matches[1]
Start-Sleep -Seconds 3
if ((Get-MqttPoints).Contains($deniedId) -or !(Select-String "$work/ingestion-service.log" -Pattern 'Rejected MQTT message with status 404' -Quiet)) {
    throw 'Expected registry to reject deactivated device'
}
Write-Host 'Verified rejection after registry deactivation.'
& "$PSScriptRoot/Initialize-Mqtt.ps1" $mqttHouse.id $mqttKey -Revoke -Directory "$work/.mqtt"
if ($mqttBroker -notmatch '^[a-f0-9]{64}$' -or $containers -notcontains $mqttBroker) { throw 'Unexpected broker' }
docker kill --signal HUP $mqttBroker | Out-Null
if ($LASTEXITCODE) { throw 'Could not reload temporary broker' }
Start-Sleep -Seconds 1
$revoked = docker run --rm @simArgs --count 1 2>&1
if ($LASTEXITCODE -ne 1 -or ($revoked -join ' ') -notmatch 'MQTT connection refused or timed out') {
    throw 'Expected simulator authentication failure after broker revocation'
}
Write-Host 'Verified revoked device credentials cannot reconnect.'
