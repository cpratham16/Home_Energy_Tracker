# Home Energy Tracker release verification

The approved [Phase 3 commit](https://github.com/cpratham16/Home_Energy_Tracker/commit/4d683715664e790b32844e7e6d7762de4213a7ce) was pushed to GitHub main. The test targeted a local software demonstration with simulated devices and the synthetic TEST tariff.

## Clean build

Maven 3.9.12 ran `clean verify` in all seven existing modules on JDK 23 with Java 21 targets. The gateway installed the locked npm dependencies, ran Biome and TypeScript checks, built the Vite dashboard and packaged it in the JAR. The simulator was rebuilt without layer reuse and its Paho MQTT 2.1.0 import was verified.

| Module | Passed | Skipped | Failures or errors |
|---|---:|---:|---:|
| API Gateway | 1 | 0 | 0 |
| User | 7 | 0 | 0 |
| Device | 3 | 0 | 0 |
| Ingestion | 8 | 0 | 0 |
| Usage | 6 | 0 | 0 |
| Alert | 2 | 0 | 0 |
| Insight | 1 | 0 | 0 |
| **Total** | **28** | **0** | **0** |

The three previously disabled checks now run against disposable MySQL containers. They check an empty user table, saved alert preferences and isolation between two users' device queries. No sample records are inserted into an existing development database.

## Live walkthrough

The [release harness](../scripts/verify-phase1a.ps1) passed **156 HTTP checks** including repeated polling, plus broker assertions, Kafka and InfluxDB readbacks, a MySQL realm check and the [browser workflow](../api-gateway/src/dashboard/tests/workflow.mjs). Each number below belongs to the specified fixture.

| Scenario | Result |
|---|---|
| Identity | Keycloak imported the test realm. A direct query confirmed it in the dedicated MySQL database. Chrome signed in using authorization code flow with PKCE and returned to login after sign-out. |
| Authorization | Role restrictions, cross-household access and invalid telemetry checks passed. The live route returned 401 for missing credentials, 404 outside the household and 400 for unsupported periods. |
| REST and billing | Replaying a reading preserved 0.025 kWh. The synthetic estimate was ₹0.08 and the unverified tariff returned 409. Resets and late readings produced partial coverage. Three REST alert episodes generated three Mailpit messages. |
| InfluxDB outage | A stopped test store returned 503 for a usage query. Ingestion accepted the next reading with 202. Recovery and replay produced 0.045 kWh with no duplicate email. |
| MQTT delivery | Four Kafka records including a replay produced three distinct InfluxDB points, 0.025 kWh and one additional alert email. Invalid credentials, cross-topic writes, invalid payloads, deactivated devices and revoked credentials were rejected. |
| Availability | Forced disconnect triggered the Last Will. Reconnection and graceful shutdown were visible in both Kafka and the status API. |
| Browser | The MQTT household advanced from 0.0300789 to 0.05 kWh while Chrome was open. The live estimate rose from ₹0.09 to ₹0.15. Chart buckets, the REST summary and itemized estimate agreed. |
| User interactions | Verified household creation, room assignment, device registration, billing settings, alert creation and pause, alert history, desktop and mobile layouts, Hindi heading, keyboard navigation and recovery from forced REST fallback. |
| Conflicting event | An existing event ID with changed content was routed to `energy.telemetry.v1.DLT`. The original REST household retained 0.045 kWh. |
| Usage restart | An exact replay and a new 5 Wh increment were queued while the test Usage process was stopped. Restart recovered 0.050 kWh with the same four emails across the two test homes. |
| Meter precedence | Adding a whole-house stream gave 0.080 kWh for the home. Its separate submeter remained 0.050 kWh. The incomplete billing cycle returned 409. |

## Configuration and upgrade notes

- Keycloak now uses the MySQL service named `keycloak-db` and waits for it to become healthy. Both services use `KC_MYSQL_PASSWORD`. The previous `KC_DB_PASSWORD` entry in the root environment file is redundant. Before replacing an existing Keycloak container, back up and export any realms in its embedded development store. Changing the database configuration does not migrate them.
- The Kafka image is pinned to 3.9.1 as used in the integration suite. Check compatibility before reusing data from another Kafka version. Keep a backup and avoid starting an older broker against newer data.
- Compose validated with the example and ignored local environment files. All 11 published ports in the MQTT profile bind to 127.0.0.1. This configuration is for local clients. It takes effect when containers are created or recreated. The verification run left existing Compose data and credentials alone.
- A pattern scan of the five commits and working files found no live credentials or private keys. A password-pattern hit was the provisioning function name. The test suite uses synthetic fixtures. The local environment contains short or common passwords. Replace these before shared use, coordinating changes with the actual database and service credentials. Changing only an initialization variable will not reset a password on an existing volume.

## Reproduce on Windows

Use Docker Desktop, PowerShell 7.2+, Java 21 or a compatible JDK, Maven, Node.js, npm and Chrome. Set JAVA_HOME and run from the repository root. For Edge set HET_BROWSER to msedge. No existing realm, broker account or live meter is needed.

```powershell
docker compose --env-file .env.example --profile mqtt config --quiet
if ($LASTEXITCODE) { throw 'Compose validation failed' }
foreach ($module in 'api-gateway','user-service','device-service','alert-service','ingestion-service','usage-service','insight-service') {
    mvn -B -ntp -f "$module/pom.xml" clean verify
    if ($LASTEXITCODE) { throw "Build failed in $module" }
}
docker build --no-cache -t het-simulator:phase2 -f scripts/Dockerfile.simulator scripts
if ($LASTEXITCODE) { throw 'Simulator build failed' }
pwsh -NoProfile -File scripts/verify-phase1a.ps1 -Release
if ($LASTEXITCODE) { throw 'Release checks failed' }
git diff --check
```

The script prints the temporary log and screenshot directory. The successful run used `het-check-9539ce5c343646bcaa5a06e5a92c100b` under the Windows temporary directory. The HTTP count includes polling and can vary with startup and recovery time. It uses clean service builds, new test data stores, random loopback ports and a temporary identity network. It stops and removes its own containers and deletes the temporary realm and plaintext MQTT credential files.

## Scope

The run used real local services with disposable data. It did not start the optional Grafana, Prometheus, Kafka UI or Ollama runtimes. Insight was build-tested. Mobile testing used a Chrome viewport. Production TLS, load testing, physical meter accuracy, live utility tariffs and external email delivery remain unverified. The UP tariff stays inactive. This was an isolated test of packaged applications with clean build outputs and fresh data stores. It reused local dependency caches and base images, with fresh npm installation and simulator layers. The full persistent Compose stack was configuration-checked only. See [dashboard setup](DASHBOARD.md) and [MQTT provisioning](MQTT.md) for persistent development use.
