# Phase 1B pre-push report

The approved [Phase 1A commit](https://github.com/cpratham16/Home_Energy_Tracker/commit/e39162b2a308512ad7df67f2e858990aef1edfb5) is on GitHub main. The Phase 1B changes are local. All work extends the existing services.

## InfluxDB incident

Docker Desktop was running but had no InfluxDB image or container. The scheduled legacy query therefore found no listener at localhost port 8072. The previous Maven context test could finish successfully despite that error.

Started the project InfluxDB 2.7 service with Compose and verified its health, the pratham organization, the usage-bucket bucket and 90-day retention. A synthetic diagnostic write returned 204 and an authenticated Flux query returned the same unique value. The Compose service remains running on 127.0.0.1:8072. Compose now has a health check. Host settings are configurable. The old repeated threshold scan was retired in favor of event-based rules.

## Maven verification

Maven verify ran in each module using JDK 23 with release target 21. All seven applications packaged successfully. Compose configuration and the Git whitespace check also passed.

| Module | Passed | Skipped |
|---|---:|---:|
| Gateway | 1 | 0 |
| User | 5 | 2 |
| Device | 2 | 1 |
| Ingestion | 4 | 0 |
| Usage | 6 | 0 |
| Alert | 2 | 0 |
| Insight | 1 | 0 |
| **Total** | **21** | **3** |

No failures or errors. The skips are the pre-existing disabled User context and seed tests and Device seed test. Tests cover counter math, late readings, gaps and resets, Indian calendar and cycle boundaries, tariff modes, rounding, adjustments and inactive profiles. The Usage context test disables Kafka listeners and projection. Runtime evidence comes from the separate live run below.

## Live API and pipeline results

The [verification harness](../scripts/verify-phase1a.ps1) with `-Energy` runs the Phase 1A checks plus [energy checks](../scripts/energy-checks.ps1). It starts six packaged services with temporary MySQL, Kafka, InfluxDB, Keycloak and Mailpit instances. The test uses real service-account tokens. No browser or physical meter was involved.

- The first run passed 94 HTTP checks including repeat polling. Invalid power, future timestamps and a caller-supplied household ID returned 400. Unauthorized, read-only, cross-home and inactive device requests returned the expected 401, 403 or 404.
- Three cumulative values of 1,000, 1,010 and 1,025 Wh gave 0.025 kWh. Replaying the second event left its single time-series point intact. The device, household and hourly queries agreed. Latest power was 920 W.
- A synthetic test estimate yielded INR 0.08 after rounding with no household fixed charge. The unverified UP plan was rejected with 409.
- Sustained high power, a daily budget breach and a second power episode after reset produced three history records and three Mailpit messages. After a counter reset, late event and subsequent reading the total was 0.040 kWh and coverage was partial. The device was marked online.

## Outage and recovery

The expanded run passed **99 HTTP checks** including polling, with real Keycloak, MySQL, Kafka, InfluxDB and Mailpit. An initial attempt used a dynamically allocated Docker host port that did not remain reachable after container restart. The script now reserves the same loopback port across restarts.

1. Stopped the disposable InfluxDB instance. The project instance on port 8072 continued running.
2. The summary endpoint returned 503 and the telemetry endpoint returned 202 for a new 5 Wh delta. Usage logged a pending write and scheduled retry.
3. Restarted the disposable store. The query returned 200 and 0.045 kWh after recovery.
4. Replayed that event. Consumption remained 0.045 kWh and the inbox still contained three emails.

## Boundaries

- Only synthetic tariffs are enabled. No real UP bill was verified. Whole-cycle billing requires a complete designated feed. The live fixture covered tracked-device cost. The full billing cycle, dead-letter replay and crash during SMTP delivery were not exercised.
- Monitor and submeter totals must remain separate. Interval deltas are assigned to the ending timestamp. Power-only inputs, MQTT and the dashboard are outside this increment.
- This demo uses one projection worker, a local Mailpit recipient, and a MySQL journal that needs a retention policy for long-term use. Use the [API guide](PHASE_1B_API.md) for setup, endpoints and operating limits.
