# Phase 3 pre-push report

The approved [Phase 2 commit](https://github.com/cpratham16/Home_Energy_Tracker/commit/47558c2cd63da882b282e77dea32ccd28b2dc14f) was pushed to main and checked against the remote. Phase 3 is local in the existing repository. The dashboard ships inside the gateway JAR. No new service or repository was created.

[Setup and test guide](DASHBOARD.md) · [Desktop screenshot](screenshots/dashboard-desktop.png) · [Mobile screenshot](screenshots/dashboard-mobile.png)

## Build results

`mvn verify` with JDK 23 targeting Java 21 succeeded in every module. The gateway build installed locked npm dependencies, ran Biome lint, TypeScript checks and the Vite production build, and packaged the HTML, fonts and hashed assets. Node 26.7.0 and npm 10.9.2 were used. Three tests already disabled in the project remain skipped.

| Module | Passed | Skipped |
|---|---:|---:|
| Gateway | 1 | 0 |
| User | 5 | 2 |
| Device | 2 | 1 |
| Ingestion | 8 | 0 |
| Usage | 6 | 0 |
| Alert | 2 | 0 |
| Insight | 1 | 0 |
| **Total** | **25** | **3** |

## End-to-end evidence

The [verification harness](../scripts/verify-phase1a.ps1) ran with `-Dashboard`. It launched the six packaged services on the energy path, disposable Keycloak, MySQL, Kafka, InfluxDB, Mailpit and Mosquitto containers, a Python simulator and headless Chrome. Insight was tested during the build. The harness passed **119 HTTP checks** including polling, in addition to the [browser assertions](../api-gateway/src/dashboard/tests/workflow.mjs).

| Area | Evidence |
|---|---|
| API isolation | Household and device role checks passed. The live endpoint returned 401 without credentials, 404 outside the household and 400 for an unsupported period. |
| Recovery | Stopping the isolated InfluxDB produced a 503 on usage reads while telemetry still returned 202. The recovered total was 0.045 kWh without duplicate mail. |
| MQTT and storage | Invalid credentials and cross-topic writes were denied. Four Kafka records with one replay produced three unique InfluxDB points, 0.025 kWh, one alert episode and one email. |
| Availability | Last Will, reconnect and graceful exit produced the expected online and offline transitions. Registry deactivation and broker revocation were checked separately. |
| Browser authentication | Interactive Keycloak authorization code login with PKCE, authenticated fetch streaming, sign-out and return to login. The live URL carried no token. |
| Live totals | Chrome initially showed 0.0300789 kWh and ₹0.09. A new simulator publication while the page was open advanced it to 0.05 kWh and ₹0.15. The chart table, itemized estimate and direct REST summary agreed. |
| Browser workflows | Created a second household, added a kitchen and device, saved tariff and billing settings, then created and paused a power rule. Checked existing alert history. |
| Fallback | Blocking only the live route in the test browser switched the dashboard to REST polling. The displayed energy stayed correct. Refresh restored streaming after the block was removed. |
| Layout and access | Checked desktop and 390-pixel mobile widths for horizontal overflow, the navigation drawer, Hindi heading, keyboard skip navigation and the accessible data table. No browser exceptions were reported. |

Three early browser runs stopped on test selectors. The checks now target the visible Hindi heading, named form fields and the exact connection-details control. A 409 from the estimate endpoint for a new household with no readings is expected. The interface shows an unavailable estimate until data and a verified or demonstration tariff are present. The chart check sums all seven daily buckets so it also works across midnight in India.

## Running the checks

In each service directory the build used the following PowerShell command with the Mockito version resolved by the module. Insight used 5.17.0 and the other modules used 5.20.0.

```powershell
mvn -B -ntp "-DargLine=-javaagent:$env:USERPROFILE\.m2\repository\org\mockito\mockito-core\$v\mockito-core-$v.jar" verify
```

The integration run reused the simulator image from Phase 2. With the repository root as the current directory, run `pwsh -NoProfile -File scripts/verify-phase1a.ps1 -Dashboard`.

## Boundaries

The browser run used synthetic credentials, energy data and the TEST tariff. It did not exercise a physical meter, live utility rates or a production Keycloak deployment. The mobile layout used a Chrome viewport. Full screen-reader testing and browser compatibility beyond Chrome remain open. Hindi covers core navigation and labels. Some form details remain in English. Live summaries are sampled every five seconds. This local setup has a 32-stream cap and has not been load-tested.
