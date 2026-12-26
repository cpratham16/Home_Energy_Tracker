# Run while the simulator's registered device and temporary broker still exist.
$null = Test-Endpoint owner POST "$mqttPath/members" 201 @{subjectId=$resident;role='ADMIN'}
$null = Test-Endpoint owner PATCH $mqttPath 200 @{tariffProfile='TEST';billingCycleDay=1}
Test-Endpoint '' GET "live/$($mqttHouse.id)" 401
Test-Endpoint other GET "live/$($mqttHouse.id)" 404
Test-Endpoint owner GET "live/$($mqttHouse.id)?days=8" 400
$env:HET_GATEWAY = $gateway
$env:HET_PASSWORD = $dashboardPassword
$env:HET_TEST_BROKER = $mqttBroker
$env:HET_TEST_HOME = $mqttHouse.id
$env:HET_TEST_DEVICE = $mqttKey
$env:HET_EXPECTED = $expectedKwh.ToString([Globalization.CultureInfo]::InvariantCulture)
$env:HET_TEST_OUTPUT = $work
try {
    node "$PSScriptRoot/../api-gateway/src/dashboard/tests/workflow.mjs"
    if ($LASTEXITCODE) { throw "Browser workflow failed. See $work" }
} finally {
    $env:HET_PASSWORD = $null
}
$endResult = Test-Endpoint owner GET $mqttSummary 200
if ($endResult.energyKwh -ne 0.05) { throw 'Dashboard and REST usage totals disagree' }
Write-Host 'Verified browser and REST totals agree after live MQTT update.'
