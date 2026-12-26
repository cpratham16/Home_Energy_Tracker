# Phase 2 MQTT simulation

Use these steps with the existing [REST stack](PHASE_1B_API.md). The local broker runs Mosquitto 2.0.22 on loopback. This development configuration uses plaintext MQTT and a single Ingestion subscriber. Keep it on a trusted machine. Use TLS and managed secrets before deploying across hosts.

## Run the isolated verification

Start Docker, set JAVA_HOME to a JDK supporting Java 21 and run `mvn verify` in each module. In PowerShell 7.2 or later, run the following from the repository root.

```powershell
docker build -t het-simulator:phase2 -f scripts/Dockerfile.simulator scripts
pwsh -NoProfile -File scripts/verify-phase1a.ps1 -Mqtt
```

The switch includes the REST suite. It starts disposable services on random loopback ports, creates an independent household and device, and uses test-only credentials. It stops its own InfluxDB container to test recovery and kills a test publisher to trigger its Last Will. It leaves diagnostic logs in the printed temporary directory. No local Python installation or meter is required.

## Provision an existing household

1. Register an active energy monitor using the [household API](PHASE_1A_API.md). Use the household UUID and public deviceKey. The sample simulator works with a 1,200 W limit.
2. Create a confidential Keycloak client named `mqtt-ingestion` with service accounts enabled, only the client credentials flow, and the `het-api` access token audience. Use a dedicated client ID reserved for this subscriber. As the owner, add its service-account subject to the household via `POST /api/v1/households/{id}/members` with `{"subjectId":"<service-account-sub>","role":"VIEWER"}`.
3. Set `MQTT_REGISTRY_CLIENT_ID=mqtt-ingestion` for Device and Ingestion before starting them. Device allows this specific signed token's `azp` to resolve active telemetry targets with read-only membership. Ordinary users still need write permission. Run Device so Flyway applies the availability migration.
4. Generate the broker files and start the optional Compose profile.

```powershell
$householdId = '<household UUID>'
$deviceKey = '<registered deviceKey>'
./scripts/Initialize-Mqtt.ps1 $householdId $deviceKey
docker compose --profile mqtt up -d --force-recreate mosquitto
```

The script generates independent random passwords and keeps them in ignored `.mqtt/clients.json`. Restrict this file to the operator. Mosquitto mounts only hashed passwords and ACLs. Running the script again rotates the selected device password and preserves other clients. Supply each simulator only its own password. A client cannot subscribe to other devices or write outside its two exact topics.

In the Ingestion process environment, supply the Keycloak client secret as `MQTT_REGISTRY_SECRET` and set `MQTT_TOKEN_URL` to the realm's OpenID Connect token endpoint. For example, use `http://127.0.0.1:8080/realms/het-security-realm/protocol/openid-connect/token` if Keycloak runs on port 8080. In that shell set the remaining options and start Ingestion.

```powershell
$env:MQTT_REGISTRY_CLIENT_ID = 'mqtt-ingestion'
$env:MQTT_ENABLED = 'true'
$env:MQTT_URL = 'tcp://127.0.0.1:1883'
$env:MQTT_PASSWORD = (Get-Content .mqtt/clients.json -Raw | ConvertFrom-Json).subscriber
mvn -f ingestion-service/pom.xml spring-boot:run
```

Wait for `MQTT subscriptions ready`. REST remains usable when MQTT is disabled, which is the default. From the provisioning shell, use the image built above.

```powershell
$clients = Get-Content .mqtt/clients.json -Raw | ConvertFrom-Json -AsHashtable
$env:MQTT_PASSWORD = $clients.devices[$deviceKey].password
docker run --rm --network "container:$(docker compose --profile mqtt ps -q mosquitto)" -e MQTT_PASSWORD het-simulator:phase2 --host 127.0.0.1 --home-key $householdId --device-key $deviceKey --interval 5 --count 30
```

Use `--count 0` for continuous publishing and `--initial-energy-wh` to resume the last cumulative counter. The simulator generates synthetic readings, without any hardware or electrical calibration.

## Delivery and status

- The [v1 MQTT body](TELEMETRY_CONTRACT_V1.md) excludes device and household identifiers. The authorized topic supplies both. Ingestion resolves the active device and checks household membership and identity for every publication.
- MQTT 5 uses QoS 1. Non-retained telemetry enters the shared REST validation path with source `MQTT_SIMULATOR`. Kafka keys are device UUIDs. Usage deduplicates event IDs before projecting into InfluxDB. A publisher acknowledgement confirms broker acceptance only.
- The subscriber requests a one-hour session with up to 500 queued messages and retries connections every five seconds. Invalid input is discarded. Transient failures leave the message unacknowledged. Broker state is in memory and a broker restart clears it.
- The simulator publishes retained online state after each connection and retained offline state on exit. A retained offline Last Will handles connection loss. The `energy.availability.v1` topic updates `brokerOnline`. Read `GET /api/v1/devices/{id}/status` for this nullable flag, the effective status and last accepted measurement time. Offline overrides freshness. Online alone cannot refresh `lastSeenAt`. The default freshness window is 90 seconds.
- Compare the cumulative difference in Wh divided by 1,000 with the [device or household energy summary](PHASE_1B_API.md) over a UTC interval covering the measurements.

## Revoke or rotate access

Deactivate the device in the registry for immediate rejection by Ingestion. To revoke the broker credential, run `./scripts/Initialize-Mqtt.ps1 $householdId $deviceKey -Revoke` followed by `docker compose --profile mqtt up -d --force-recreate mosquitto`. This disconnects all local broker sessions and removes retained state. Other clients can reconnect with their existing credentials. Removing the subscriber's membership also stops registry access to that household.
