# Dot-sourced by verify-phase1a.ps1 -Energy inside an isolated test stack.
$epoch = [DateTimeOffset]::UtcNow.AddSeconds(-20)
function New-Reading($seconds, $watts, $counter) {
    @{schemaVersion=1;eventId=[guid]::NewGuid().ToString();deviceKey=$device.deviceKey
      measuredAt=$epoch.AddSeconds($seconds).UtcDateTime.ToString("yyyy-MM-ddTHH:mm:ss.fffZ")
      powerW=$watts;energyWhTotal=$counter;powerFactor=0.98}
}
$range = "from=$($epoch.AddMinutes(-1).UtcDateTime.ToString('s'))Z&to=$($epoch.AddMinutes(2).UtcDateTime.ToString('s'))Z"
$summary = "$h/energy/summary?$range"
$history = "$h/alerts"
$rules = "$h/alert-rules"
$first = New-Reading 0 100 1000
$secondReading = New-Reading 2 900 1010
$third = New-Reading 4 920 1025
Test-Endpoint '' POST telemetry 401 $first
Test-Endpoint other POST telemetry 404 $first
Test-Endpoint viewer POST telemetry 403 $first
Test-Endpoint owner POST telemetry 400 (New-Reading 0 -5 1000)
Test-Endpoint owner POST telemetry 400 (New-Reading 0 1201 1000)
Test-Endpoint owner POST telemetry 400 (New-Reading 600 20 1000)
Test-Endpoint owner POST telemetry 400 ($first + @{householdId=$household.id})
Test-Endpoint other GET $summary 404
Test-Endpoint other GET $history 404
Test-Endpoint owner GET "$h/energy/summary?from=2025-01-01T00:00:00Z&to=2024-01-01T00:00:00Z" 400
$powerRule = @{metric='POWER_W';deviceId=$device.id;threshold=800;cooldownSeconds=2}
Test-Endpoint viewer POST $rules 403 $powerRule
$rule = Test-Endpoint admin POST $rules 201 $powerRule
$daily = Test-Endpoint owner POST $rules 201 @{metric='ENERGY_KWH';periodType='DAILY';threshold=0.020;cooldownSeconds=0}
$cycle = Test-Endpoint owner POST $rules 201 @{metric='ENERGY_KWH';periodType='BILLING_CYCLE';threshold=10}
if (@(Test-Endpoint viewer GET $rules 200).Count -ne 3) { throw 'Rule list failed' }
Test-Endpoint member PATCH "alert-rules/$($rule.id)" 403 @{enabled=$false}
$null = Test-Endpoint owner PATCH "alert-rules/$($cycle.id)" 200 @{enabled=$false}
function Send-Reading($sample) { Test-Endpoint owner POST telemetry 202 $sample }
function Wait-Energy($expected) {
    for ($attempt=0; $attempt -lt 35; $attempt++) {
        Start-Sleep -Seconds 1
        $report = Test-Endpoint owner GET $summary 200
        if ($null -ne $report.energyKwh -and $report.energyKwh -eq $expected -and $report.pending -eq 0) { return $report }
    }
    throw "Incorrect usage. Expected $expected, received $($report.energyKwh). Logs in $work"
}
function Wait-Mail($expected) {
    for ($attempt=0; $attempt -lt 25; $attempt++) {
        Start-Sleep -Seconds 1
        $count=(Invoke-RestMethod $mailUrl).total
        if ($count -eq $expected) { return }
    }
    throw "Expected $expected emails, received $count"
}
Send-Reading $first
Send-Reading $secondReading
Send-Reading $third
Send-Reading $secondReading
$report = Wait-Energy 0.025
if ($report.latestPowerW -ne 920 -or $report.scope -ne 'TRACKED_DEVICES') { throw 'Power or scope mismatch' }
if ((Test-Endpoint owner GET "$item/energy/summary?$range" 200).energyKwh -ne 0.025) { throw 'Device summary mismatch' }
$points = Test-Endpoint owner GET "$h/energy/series?$range&interval=hour" 200
if (($points | Measure-Object -Property energyKwh -Sum).Sum -ne 0.025) { throw 'Series mismatch' }
$null = Test-Endpoint owner GET tariffs/available 200
$start = $epoch.ToOffset([TimeSpan]::FromMinutes(330)).ToString("yyyy-MM-dd")
$end = $epoch.AddDays(1).ToOffset([TimeSpan]::FromMinutes(330)).ToString("yyyy-MM-dd")
$billPath = "$h/bill-estimate?periodStart=$start&periodEnd=$end"
$bill = Test-Endpoint owner GET $billPath 200
if ($bill.charges.totalInr -ne 0.08 -or $bill.scope -ne 'TRACKED_DEVICE_COST' -or $bill.charges.fixedInr -ne 0) { throw 'Synthetic bill mismatch' }
$null = Test-Endpoint owner PATCH $h 200 @{tariffProfile='UP-LMV1'}
Test-Endpoint owner GET $billPath 409
Wait-Mail 2
if (@(Test-Endpoint owner GET $history 200).Count -ne 2) { throw 'First alert episodes failed' }
Send-Reading (New-Reading 6 50 1030)
Send-Reading (New-Reading 8 910 1035)
Send-Reading (New-Reading 10 930 2)
Send-Reading (New-Reading 7 950 1031)
Send-Reading (New-Reading 12 100 7)
$report = Wait-Energy 0.040
if ($report.coverage -ne 'PARTIAL') { throw 'Reset or late event not flagged' }
Wait-Mail 3
if (@(Test-Endpoint owner GET $history 200).Count -ne 3) { throw 'Alert rearming failed' }
if ((Test-Endpoint owner GET "$item/status" 200).status -ne 'ONLINE') { throw 'Heartbeat missing' }
$query = 'from(bucket:"usage-bucket") |> range(start:-5m) |> filter(fn:(r)=>r._measurement=="telemetry_v1" and r._field=="reading")'
$csv = Invoke-RestMethod "$env:INFLUX_URL/api/v2/query?org=pratham" -Method Post -Headers @{Authorization="Token $env:INFLUX_TOKEN"} -ContentType 'application/vnd.flux' -Body $query
if (!$csv.Contains($third.eventId) -or ([regex]::Matches($csv,$secondReading.eventId)).Count -ne 1) { throw 'Influx readback mismatch' }
Write-Host 'Verified direct InfluxDB readback, 0.025 then 0.040 kWh, synthetic cost 0.08 INR, and 3 Mailpit messages.'
# A stopped time-series store must never look like zero usage. Only stop this run's private test container.
if ($influx -notmatch '^[0-9a-f]{64}$' -or $containers -notcontains $influx) { throw 'Unexpected InfluxDB container' }
docker stop -t 15 $influx | Out-Null
if ($LASTEXITCODE) { throw 'Could not stop isolated InfluxDB' }
Test-Endpoint owner GET $summary 503
$offline = New-Reading 15 120 12
Send-Reading $offline
$retryObserved = $false
for ($j=0;$j -lt 20;$j++) {
    Start-Sleep -Seconds 1
    if (Select-String -Path "$work/usage-service.log" -Pattern 'Projection .* pending after' -Quiet) {
        $retryObserved = $true
        break
    }
}
if (!$retryObserved) { throw 'Expected a pending projection' }
docker start $influx | Out-Null
if ($LASTEXITCODE) { throw 'Cannot restart isolated InfluxDB' }
Wait-Ready "$env:INFLUX_URL/health"
$null = Wait-Energy 0.045
Send-Reading $offline
Start-Sleep -Seconds 2
$null = Wait-Energy 0.045
if ((Invoke-RestMethod $mailUrl).total -ne 3) { throw 'Recovery duplicated a notification' }
Write-Host 'Verified HTTP 503 during outage and recovery to 0.045 kWh without duplicate email.'
