# Dot-sourced after the device API is ready, before starting Ingestion.
$mqttHouse = Test-Endpoint owner POST households 201 @{name='MQTT lab'}
$mqttPath = "households/$($mqttHouse.id)"
$null = Test-Endpoint owner POST "$mqttPath/members" 201 @{subjectId=$subjects['mqtt-ingestion'];role='VIEWER'}
$mqttDevice = Test-Endpoint owner POST "$mqttPath/devices" 201 @{
    name='Lab meter';type='ENERGY_MONITOR';capabilities=@('ENERGY_MONITORING');ratedPowerW=1200
}
$mqttItem = "devices/$($mqttDevice.id)"
$mqttKey = $mqttDevice.deviceKey
& "$PSScriptRoot/Initialize-Mqtt.ps1" $mqttHouse.id $mqttKey -Directory "$work/.mqtt"
$mqttClients = Get-Content "$work/.mqtt/clients.json" -Raw | ConvertFrom-Json -AsHashtable
$mqttBroker = docker run -d -p 127.0.0.1::1883 --mount "type=bind,source=$PWD/docker/mosquitto/mosquitto.conf,target=/mosquitto/config/mosquitto.conf,readonly" --mount "type=bind,source=$work/.mqtt/broker,target=/mosquitto/auth,readonly" eclipse-mosquitto:2.0.22
if ($LASTEXITCODE) { throw 'Mosquitto start failed' }
$containers += $mqttBroker
$mqttPort = (docker port $mqttBroker 1883/tcp).Split(':')[-1]
$env:MQTT_URL = "tcp://127.0.0.1:$mqttPort"
$env:MQTT_PASSWORD = $mqttClients.subscriber
$env:MQTT_TOKEN_URL = "$oidc/token"
$env:MQTT_REGISTRY_SECRET = ($clients | Where-Object clientId -eq 'mqtt-ingestion').secret
$env:MQTT_ENABLED = 'true'
Start-Module 'ingestion-service' $i @()
$env:MQTT_REGISTRY_SECRET = $null
$env:MQTT_PASSWORD = $null
Wait-Ready "$env:INGESTION_SERVICE_URL/actuator/health" 'ingestion-service'
for ($attempt=0; $attempt -lt 20; $attempt++) {
    if (Select-String -Path "$work/ingestion-service.log" -Pattern 'MQTT subscriptions ready' -Quiet) { break }
    Start-Sleep -Seconds 1
}
if ($attempt -eq 20) { throw "Ingestion could not subscribe. See $work" }
Test-Endpoint mqtt-ingestion POST "$mqttPath/rooms" 403 @{name='Not allowed'}
