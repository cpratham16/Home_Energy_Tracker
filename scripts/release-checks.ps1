# Additional release checks run after the normal REST, MQTT and dashboard scenarios.
$conflict = $first.Clone()
$conflict.powerW = 119
Send-Reading $conflict
$failedRecord = docker exec $broker /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server 127.0.0.1:9095 --topic energy.telemetry.v1.DLT --from-beginning --timeout-ms 20000 --max-messages 1 2> "$work/kafka-dlt.err"
if ($LASTEXITCODE -or ($failedRecord -join '') -notmatch $first.eventId) { throw "Missing conflicting event on the dead-letter topic. Logs in $work" }
$null = Wait-Energy 0.045
Write-Host 'Verified conflicting replay reached Kafka DLT without changing usage.'

# Stop only this run's Usage child. Queue a duplicate and a new delta while it is down.
$consumer = $children['usage-service']
if ($consumer.HasExited) { throw 'Usage exited before the restart test' }
$consumer.Kill()
$consumer.WaitForExit()
Copy-Item -LiteralPath "$work/usage-service.log" -Destination "$work/usage-before-restart.log"
Send-Reading $offline
Send-Reading (New-Reading 17 80 17)
Start-Module 'usage-service' $usagePort @($jdbc)
Wait-Ready "$env:USAGE_SERVICE_URL/actuator/health" 'usage-service'
$null = Wait-Energy 0.050
if ((Invoke-RestMethod $mailUrl).total -ne 4) { throw 'Restart changed notification count' }
Write-Host 'Verified Usage restart, persisted baseline and replay protection at 0.050 kWh.'

# A whole-house feed takes priority. It cannot be added to submeter totals.
$whole = Test-Endpoint owner POST "$h/devices" 201 @{
    name='Whole house';type='WHOLE_HOUSE_METER';capabilities=@('ENERGY_MONITORING')
}
foreach ($sample in @((New-Reading 18 500 4000),(New-Reading 19 525 4080))) {
    $sample.deviceKey = $whole.deviceKey
    Send-Reading $sample
}
$wholeReport = Wait-Energy 0.080
if ($wholeReport.scope -ne 'WHOLE_HOUSE' -or $wholeReport.coverage -ne 'PARTIAL') { throw 'Whole-house coverage or precedence failed' }
if ((Test-Endpoint owner GET "$item/energy/summary?$range" 200).energyKwh -ne 0.050) { throw 'Submeter value changed' }
$null = Test-Endpoint owner PATCH $h 200 @{tariffProfile='TEST'}
Test-Endpoint owner GET $billPath 409
Test-Endpoint owner DELETE "devices/$($whole.id)" 204
Write-Host 'Verified 0.080 kWh whole-house total, 0.050 kWh submeter and refusal of incomplete-cycle billing.'
