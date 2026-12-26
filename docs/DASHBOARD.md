# Gateway dashboard

The React and TypeScript client lives in `api-gateway/src/dashboard`. Maven runs npm ci, Biome lint, TypeScript checking and Vite during generate-resources. The generated files are served from the existing Spring gateway. Only the entry point, client assets and public issuer/client configuration are available anonymously. API routes require a signed token for the het-api audience.

## Quick verification on Windows

Use Docker Desktop, PowerShell 7.2+, Chrome, Maven, a Java 21 compatible JDK and Node.js with npm on PATH. Set JAVA_HOME before running the build. The tested environment used JDK 23, Node 26 and npm 10.

From the repository root, run the following in PowerShell.

```powershell
foreach ($module in 'user-service','device-service','ingestion-service','usage-service','alert-service','insight-service','api-gateway') {
    mvn -B -ntp -f "$module/pom.xml" clean verify
    if ($LASTEXITCODE) { throw "$module failed" }
}
docker build -t het-simulator:phase2 -f scripts/Dockerfile.simulator scripts
pwsh -NoProfile -File scripts/verify-phase1a.ps1 -Dashboard
```

The harness runs the REST and MQTT suites and signs in to a disposable Keycloak realm using Playwright with headless Chrome. For installed Edge set `HET_BROWSER=msedge`. Temporary services bind to loopback. The test interrupts its own InfluxDB instance and simulator. Logs and dashboard screenshots are in the printed temporary directory. Use `-Mqtt` or `-Energy` for the earlier suites alone. Run `npm run build` inside `api-gateway/src/dashboard` for a quick frontend check after dependency installation.

## Run with existing services

1. Follow [household setup](PHASE_1A_API.md) and [energy setup](PHASE_1B_API.md). Keep the existing database credentials. Run User before Device. Start Ingestion, Usage, Alert and the gateway with their configured Kafka, InfluxDB, SMTP and Keycloak connections.
2. In the same realm as the JWT issuer, create a **public** OpenID Connect client with client ID `het-dashboard`. Enable standard authorization code flow, enforce PKCE S256 and disable direct grants. Add an audience mapper including `het-api` in the access token. Use a separate service client for MQTT.
3. Set the allowed redirect and post-logout URI to `http://localhost:9000/dashboard/index.html` and web origin to `http://localhost:9000`. Use the same host spelling throughout. Configure the realm user for interactive login. If using a different client ID, set `DASHBOARD_CLIENT_ID` on the gateway.
4. Start the packaged gateway with `java -jar api-gateway/target/api-gateway-0.0.1-SNAPSHOT.jar`. Open [the dashboard](http://localhost:9000/dashboard/) and sign in. Use the household picker to add a home. In Settings choose the synthetic TEST tariff for a demonstration, and enter a billing day and load if needed.
5. Create a room and register an energy monitor. The household UUID is in Settings and the deviceKey is in Connection details. Create a power rule in Alerts. Use the [MQTT guide](MQTT.md) to provision the device credentials and run the simulator. Choose a device limit above the simulator peak and an alert threshold below it, for example 1,200 W and 500 W.
6. Open Overview and inspect energy, power, coverage and the latest alerts. Analytics includes the underlying table. In Estimates, select a local start and exclusive end date. A tracked-device estimate excludes household fixed charges. Whole-house estimates require a complete billing cycle. No verified utility tariff is included.

## Live updates and limitations

The client keeps access tokens in memory and uses fetch with an Authorization header for both REST and server-sent events. The event endpoint is `GET /api/v1/live/{householdId}?days=1`. Supported periods are 1, 7 and 30 calendar days ending today in Asia/Kolkata. The gateway gets a summary from Usage immediately and every five seconds. Usage checks membership on each fetch. The gateway limits open streams to 32 with a two-minute lifetime. The browser refreshes its token when necessary, retries the stream twice with increasing delays, and uses 15-second REST polling after repeated failures. Refresh retries the live stream. Device and alert lists also refresh periodically.

Power older than 90 seconds is marked stale. The dashboard preserves partial coverage, gaps and pending writes. Whole-house totals take precedence over submeters. Room totals use submeter readings. The language control changes core labels between English and Hindi. Detailed form help and some status text remain in English. Use HTTPS outside loopback. The browser client has no client secret.
