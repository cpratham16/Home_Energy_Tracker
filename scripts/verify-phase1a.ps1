#requires -Version 7.2
# Run in a fresh pwsh process after packaging the modules.
param([switch]$Energy, [switch]$Mqtt, [switch]$Dashboard, [switch]$Release)
if ($Release) { $Dashboard = $true }
if ($Dashboard) { $Mqtt = $true }
if ($Mqtt) { $Energy = $true }
$env:MQTT_ENABLED = 'false'
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
$work = Join-Path ([IO.Path]::GetTempPath()) ('het-check-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work | Out-Null
$children = @{}
$containers = @()
$script:checks = 0
$java = Join-Path $env:JAVA_HOME 'bin/java.exe'
if (!(Test-Path $java)) { throw 'Set JAVA_HOME to a JDK supporting Java 21.' }

function Get-LocalPort {
    $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
    $listener.Start()
    try { $listener.LocalEndpoint.Port } finally { $listener.Stop() }
}

function Start-Module($module, $port, $options) {
    $jar = Get-Item "$module/target/$module-*.jar"
    $params = @('-Xmx320m','-jar',"$module/target/$($jar.Name)", "--server.port=$port",
                '--server.address=127.0.0.1','--management.endpoint.health.show-details=never') + $options
    $children[$module] = Start-Process -FilePath $java -ArgumentList $params -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput "$work/$module.log" -RedirectStandardError "$work/$module.err"
}

function Wait-Ready($url, $module) {
    for ($i=0; $i -lt 120; $i++) {
        if ($module -and $children[$module].HasExited) { throw "$module exited. Logs in $work" }
        try {
            if ((Invoke-WebRequest $url -TimeoutSec 3 -SkipHttpErrorCheck).StatusCode -eq 200) { return }
        } catch { }
        Start-Sleep -Seconds 1
    }
    throw "No ready response for $url. Logs in $work"
}

function Test-Endpoint($client, $method, $path, $expected, $payload=$null, $base=$gateway) {
    $request = @{Uri="$base/api/v1/$path"; Method=$method; SkipHttpErrorCheck=$true; TimeoutSec=25}
    if ($client) { $request.Headers = @{Authorization="Bearer $($tokens[$client])"} }
    if ($null -ne $payload) { $request.Body = ConvertTo-Json -InputObject $payload -Compress; $request.ContentType='application/json' }
    $response = Invoke-WebRequest @request
    $actual = $response.StatusCode
    Write-Host "$client $method $path -> $actual"
    if ($actual -ne $expected) { throw "Expected $expected, got $actual. Logs in $work" }
    $script:checks++
    if ($actual -in 200,201) { ConvertFrom-Json -InputObject $response.Content }
}

try {
    $env:MYSQL_ROOT_PASSWORD = [guid]::NewGuid().ToString('N')
    $identityOptions = @()
    $identityImage = 'quay.io/keycloak/keycloak:24.0.1'
    $appDatabaseImage = 'mysql:8.4'
    if ($Release) { . "$PSScriptRoot/release-identity.ps1" }
    $db = docker run --rm -d -e MYSQL_ROOT_PASSWORD -e MYSQL_DATABASE=home_energy_tracker -p 127.0.0.1::3306 $appDatabaseImage
    if ($LASTEXITCODE) { throw 'Cannot start MySQL' }
    $containers += $db
    $dbPort = (docker port $db 3306/tcp).Split(':')[-1]
    if ($Energy) {
        $kafkaPort = Get-LocalPort
        $env:SPRING_KAFKA_BOOTSTRAPSERVERS = "127.0.0.1:$kafkaPort"
        $broker = docker run --rm -d -p "127.0.0.1:${kafkaPort}:9092" `
            -e KAFKA_NODE_ID=1 -e KAFKA_PROCESS_ROLES=broker,controller `
            -e KAFKA_LISTENERS=PLAINTEXT://:9092,CONTROLLER://:9093,INTERNAL://127.0.0.1:9095 `
            -e "KAFKA_ADVERTISED_LISTENERS=PLAINTEXT://127.0.0.1:$kafkaPort,INTERNAL://127.0.0.1:9095" `
            -e KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=PLAINTEXT:PLAINTEXT,CONTROLLER:PLAINTEXT,INTERNAL:PLAINTEXT -e KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER -e KAFKA_CONTROLLER_QUORUM_VOTERS=1@localhost:9093 `
            -e KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1 -e KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS=0 `
            -e "KAFKA_HEAP_OPTS=-Xmx256m -Xms128m" apache/kafka:3.9.1
        if ($LASTEXITCODE) { throw 'Cannot start Kafka' }
        $containers += $broker
        $env:INFLUX_TOKEN = [guid]::NewGuid().ToString('N')
        $env:DOCKER_INFLUXDB_INIT_ADMIN_TOKEN = $env:INFLUX_TOKEN
        $env:DOCKER_INFLUXDB_INIT_PASSWORD = [guid]::NewGuid().ToString('N')
        # Keep the same loopback port when the outage test restarts this container.
        $influxPort = Get-LocalPort
        $influx = docker run -d -p "127.0.0.1:${influxPort}:8086" -e DOCKER_INFLUXDB_INIT_ADMIN_TOKEN `
            -e DOCKER_INFLUXDB_INIT_PASSWORD -e DOCKER_INFLUXDB_INIT_USERNAME=admin `
            -e DOCKER_INFLUXDB_INIT_MODE=setup -e DOCKER_INFLUXDB_INIT_ORG=pratham `
            -e DOCKER_INFLUXDB_INIT_BUCKET=usage-bucket influxdb:2.7
        if ($LASTEXITCODE) { throw 'Cannot start InfluxDB' }
        $containers += $influx
        $env:INFLUX_URL = "http://127.0.0.1:$((docker port $influx 8086/tcp).Split(':')[-1])"
        $mail = docker run --rm -d -p 127.0.0.1::1025 -p 127.0.0.1::8025 axllent/mailpit:latest
        if ($LASTEXITCODE) { throw 'Cannot start Mailpit' }
        $containers += $mail
        $env:SPRING_MAIL_PORT = (docker port $mail 1025/tcp).Split(':')[-1]
        $env:SPRING_MAIL_HOST = '127.0.0.1'
        $mailUrl = "http://127.0.0.1:$((docker port $mail 8025/tcp).Split(':')[-1])/api/v1/messages"
    } else {
        $env:SPRING_KAFKA_LISTENER_AUTOSTARTUP='false'
    }
    $realmFile = Join-Path $work 'check-realm.json'
    $clients = foreach ($name in 'owner','admin','viewer','member','other','wrongAudience','mqtt-ingestion') {
        $audience = if ($name -eq 'wrongAudience') { 'another-api' } else { 'het-api' }
        @{clientId=$name; protocol='openid-connect'; enabled=$true; serviceAccountsEnabled=$true
          standardFlowEnabled=$false; publicClient=$false; secret=[guid]::NewGuid().ToString('N')
          protocolMappers=@(@{name='api';protocol='openid-connect';protocolMapper='oidc-audience-mapper'
              config=@{'included.custom.audience'=$audience;'access.token.claim'='true'}})}
    }
    $g = Get-LocalPort
    $gateway = "http://127.0.0.1:$g"
    $realm = @{realm='het-check';enabled=$true;clients=$clients}
    if ($Dashboard) {
        $resident = [guid]::NewGuid().ToString()
        $dashboardPassword = [guid]::NewGuid().ToString('N')
        $realm.accessTokenLifespan = 900
        $realm.clients = @($clients) + @(@{
            clientId='het-dashboard';protocol='openid-connect';enabled=$true;publicClient=$true
            standardFlowEnabled=$true;directAccessGrantsEnabled=$false;webOrigins=@($gateway)
            redirectUris=@("$gateway/dashboard/index.html");protocolMappers=$clients[0].protocolMappers
            attributes=@{'pkce.code.challenge.method'='S256';'post.logout.redirect.uris'='+'}
        })
        $realm.users = @(@{id=$resident;username='resident';firstName='Asha';lastName='Rao'
            email='asha@example.test';emailVerified=$true;enabled=$true
            credentials=@(@{type='password';temporary=$false;value=$dashboardPassword})})
    }
    $realm | ConvertTo-Json -Depth 9 | Set-Content $realmFile
    if ($Release) {
        for ($attempt=0; $attempt -lt 45; $attempt++) {
            if ((docker inspect --format '{{.State.Health.Status}}' $identityDb) -eq 'healthy') { break }
            Start-Sleep -Seconds 3
        }
        if ($attempt -eq 45) { throw 'Keycloak MySQL readiness failed' }
    }
    $kc = docker create --rm @identityOptions --mount "type=bind,source=$realmFile,target=/opt/keycloak/data/import/check-realm.json,readonly" -p 127.0.0.1::8080 $identityImage start-dev --import-realm
    if ($LASTEXITCODE) { throw 'Cannot create Keycloak' }
    $containers += $kc
    docker start $kc | Out-Null
    if ($LASTEXITCODE) { throw 'Cannot start Keycloak' }
    $kcPort = (docker port $kc 8080/tcp).Split(':')[-1]
    $issuer = "http://127.0.0.1:$kcPort/realms/het-check"
    $oidc = "$issuer/protocol/openid-connect"
    Wait-Ready "$issuer/.well-known/openid-configuration"
    if ($Release) {
        $env:MYSQL_PWD = $env:KC_DB_PASSWORD
        $count = docker exec -e MYSQL_PWD $identityDb mysql -N -u keycloak keycloak -e "SELECT COUNT(*) FROM REALM WHERE NAME='het-check'"
        $env:MYSQL_PWD = $null
        $env:KC_DB_PASSWORD = $null
        if ($LASTEXITCODE -or $count -ne '1') { throw 'Temporary realm missing in Keycloak MySQL' }
        Write-Host 'Verified Keycloak realm persisted in its dedicated MySQL database.'
    }
    $tokens = @{}
    $subjects = @{}
    foreach ($client in $clients) {
        $id = $client.clientId
        $reply = Invoke-RestMethod -Method Post -Uri "$oidc/token" -Body @{
            grant_type='client_credentials'; client_id=$id; client_secret=$client.secret
        }
        $tokens[$id] = $reply.access_token
        # Only use the subject to populate test fixtures. Each service validates the actual token.
        $part = $reply.access_token.Split('.')[1].Replace('_','/').Replace('-','+')
        $part += '=' * ((4 - $part.Length % 4) % 4)
        $subjects[$id] = ([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($part)) | ConvertFrom-Json).sub
        if (!$subjects[$id]) { throw "Missing subject for $id" }
    }
    $env:SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUERURI=$issuer
    $env:SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_JWKSETURI="$oidc/certs"
    $jdbc = "--spring.datasource.url=jdbc:mysql://127.0.0.1:$dbPort/home_energy_tracker?allowPublicKeyRetrieval=true&useSSL=false"
    $u = Get-LocalPort
    $users = "http://127.0.0.1:$u"
    Start-Module 'user-service' $u @($jdbc)
    Wait-Ready "$users/actuator/health" 'user-service'
    $d = Get-LocalPort
    $devices = "http://127.0.0.1:$d"
    if ($Mqtt) { $env:MQTT_REGISTRY_CLIENT_ID = 'mqtt-ingestion' }
    Start-Module 'device-service' $d @($jdbc,"--household.service.url=$users")
    if ($Energy) {
        Wait-Ready "$env:INFLUX_URL/health"
        $env:HOUSEHOLD_SERVICE_URL = $users
        $env:REGISTRY_SERVICE_URL = $devices
        $i = Get-LocalPort
        $env:INGESTION_SERVICE_URL = "http://127.0.0.1:$i"
        if (!$Mqtt) { Start-Module 'ingestion-service' $i @() }
        $a = Get-LocalPort
        $env:ALERT_SERVICE_URL = "http://127.0.0.1:$a"
        Start-Module 'alert-service' $a @($jdbc)
        $usagePort = Get-LocalPort
        $env:USAGE_SERVICE_URL = "http://127.0.0.1:$usagePort"
        Start-Module 'usage-service' $usagePort @($jdbc)
    }
    Start-Module 'api-gateway' $g @("--user.service.url=$users","--device.service.url=$devices")
    Wait-Ready "$devices/actuator/health" 'device-service'
    Wait-Ready "$gateway/actuator/health" 'api-gateway'

    if ($Energy) {
        if (!$Mqtt) { Wait-Ready "$env:INGESTION_SERVICE_URL/actuator/health" 'ingestion-service' }
        Wait-Ready "$env:USAGE_SERVICE_URL/actuator/health" 'usage-service'
        Wait-Ready "$env:ALERT_SERVICE_URL/actuator/health" 'alert-service'
    }
    Test-Endpoint '' GET households 401
    Test-Endpoint wrongAudience GET households 401
    Test-Endpoint wrongAudience GET households 401 $null $users
    $household = Test-Endpoint owner POST households 201 @{name='Sample home'}
    if ($household.role -ne 'OWNER') { throw 'Owner role missing' }
    $h = "households/$($household.id)"
    if (@(Test-Endpoint owner GET households 200).Count -ne 1) { throw 'Expected one home' }
    Test-Endpoint owner POST households 400 @{name='  '}
    Test-Endpoint other GET $h 404
    Test-Endpoint owner PATCH $h 400 @{billingCycleDay=32}
    Test-Endpoint owner PATCH $h 400 @{sanctionedLoadKw=-1}
    $profile = Test-Endpoint owner PATCH $h 200 @{stateCode='UP';discomCode='PVVNL';consumerCategory='LMV-1'
        scheduleType='OTHER_METERED';phaseType='SINGLE_PHASE';sanctionedLoadKw=2.5;billingCycleDay=15;tariffProfile='TEST'}
    if ($profile.billingCycleDay -ne 15 -or $profile.sanctionedLoadKw -ne 2.5) { throw 'Incorrect profile' }
    foreach ($person in 'viewer','admin','member') {
        $null = Test-Endpoint owner POST "$h/members" 201 @{subjectId=$subjects[$person];role=$person.ToUpperInvariant()}
    }
    Test-Endpoint owner POST "$h/members" 409 @{subjectId=$subjects.viewer;role='ADMIN'}
    Test-Endpoint admin POST "$h/members" 403 @{subjectId=$subjects.other;role='MEMBER'}
    Test-Endpoint owner POST "$h/members" 400 @{subjectId=$subjects.other;role='OWNER'}
    Test-Endpoint owner DELETE "$h/members/$($subjects.owner)" 409
    if (@(Test-Endpoint admin GET "$h/members" 200).Count -ne 4) { throw 'Member count mismatch' }
    Test-Endpoint viewer GET "$h/members" 403
    Test-Endpoint viewer PATCH $h 403 @{name='Denied'}
    $changed = Test-Endpoint admin PATCH $h 200 @{name='New name'}
    if ($changed.billingCycleDay -ne 15 -or $changed.name -ne 'New name') { throw 'PATCH lost fields' }
    Test-Endpoint '' GET "$h/rooms" 401 $null $devices
    Test-Endpoint viewer POST "$h/rooms" 403 @{name='Denied'}
    Test-Endpoint other GET "$h/rooms" 404
    $room = Test-Endpoint admin POST "$h/rooms" 201 @{name='Kitchen'}
    Test-Endpoint owner POST "$h/rooms" 409 @{name='Kitchen'}
    $r = "rooms/$($room.id)"
    $null = Test-Endpoint owner PATCH $r 200 @{name='Hall'}
    if ((Test-Endpoint member GET "$h/rooms" 200).name -ne 'Hall') { throw 'Room update failed' }
    $second = Test-Endpoint other POST households 201 @{name='Second'}
    $foreign = Test-Endpoint other POST "households/$($second.id)/rooms" 201 @{name='Outside'}
    $inputDevice = @{name='Meter';type='ENERGY_MONITOR';capabilities=@('ENERGY_MONITORING');ratedPowerW=1200}
    Test-Endpoint member POST "$h/devices" 403 $inputDevice
    Test-Endpoint owner POST "$h/devices" 400 @{name='Invalid';type='OTHER';capabilities=@('SWITCHING')}
    $inputDevice.roomId=$foreign.id
    Test-Endpoint owner POST "$h/devices" 409 $inputDevice
    $inputDevice.roomId=$room.id
    $device = Test-Endpoint admin POST "$h/devices" 201 $inputDevice
    $key = [guid]$device.deviceKey
    $item = "devices/$($device.id)"
    Test-Endpoint other GET $item 404
    Test-Endpoint wrongAudience GET $item 401 $null $devices
    if ((Test-Endpoint viewer GET $item 200).deviceKey -ne $key) { throw 'Read returned different key' }
    Test-Endpoint other GET $item 404 $null $devices
    Test-Endpoint viewer PATCH $item 403 @{name='Denied'}
    Test-Endpoint owner PATCH $item 409 @{roomId=$foreign.id}
    Test-Endpoint owner DELETE $r 409
    $renamed = Test-Endpoint admin PATCH $item 200 @{name='Renamed'}
    if ($renamed.roomId -ne $room.id -or $renamed.name -ne 'Renamed') { throw 'Partial patch changed room' }
    Test-Endpoint owner PATCH $item 400 @{roomId=$room.id;unassignRoom=$true}
    if (@(Test-Endpoint viewer GET "$h/devices?roomId=$($room.id)" 200).Count -ne 1) { throw 'Device filter failed' }
    if ((Test-Endpoint member GET "$item/status" 200).status -ne 'UNKNOWN') { throw 'Initial status' }
    $updated = Test-Endpoint owner PATCH $item 200 @{unassignRoom=$true;name='Meter 2'; firmwareVersion='1.0'}
    if ($updated.deviceKey -ne $key -or $updated.roomId -or $updated.name -ne 'Meter 2') { throw 'Device update failed' }
    Test-Endpoint owner DELETE $r 204
    Test-Endpoint owner DELETE "$h/members/$($subjects.viewer)" 204
    Test-Endpoint viewer GET $item 404
    Test-Endpoint viewer GET $h 404
    $null = Test-Endpoint owner POST "$h/members" 201 @{subjectId=$subjects.viewer;role='MEMBER'}
    $null = Test-Endpoint viewer GET $item 200
    if ($Mqtt) { . "$PSScriptRoot/mqtt-setup.ps1" }
    if ($Energy) { . "$PSScriptRoot/energy-checks.ps1" }
    if ($Mqtt) { . "$PSScriptRoot/mqtt-checks.ps1" }
    if ($Release) { . "$PSScriptRoot/release-checks.ps1" }
    Test-Endpoint admin DELETE $item 204
    if ((Test-Endpoint owner GET "$item/status" 200).status -ne 'OFFLINE') { throw 'Deactivation failed' }
    if (@(Test-Endpoint owner GET "$h/devices" 200).Count -ne 0) { throw 'Inactive device shown' }
    Test-Endpoint owner PATCH $item 409 @{name='Inactive'}
    if ($Energy) { Test-Endpoint owner POST telemetry 404 $first }
    Write-Host "PASS $script:checks HTTP checks"
} finally {
    foreach ($process in $children.Values) {
        if (!$process.HasExited) { $process.Kill(); $process.WaitForExit() }
    }
    [array]::Reverse($containers)
    foreach ($container in $containers) {
        if ($container -match '^[a-f0-9]{64}$') { docker rm -fv $container | Out-Null }
    }
    if ($Release -and $identityNetwork -match '^[0-9a-f]{64}$') { docker network rm $identityNetwork | Out-Null }
    if (Test-Path -LiteralPath "$work/.mqtt/clients.json") { Remove-Item -LiteralPath "$work/.mqtt/clients.json" }
    if ($realmFile -and (Test-Path -LiteralPath $realmFile)) { Remove-Item -LiteralPath $realmFile }
    Write-Host "Test logs in $work"
}
