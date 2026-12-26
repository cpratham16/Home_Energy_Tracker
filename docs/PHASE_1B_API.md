# Phase 1B — REST energy monitoring

## Running locally

Use a local development environment. See [the Phase 1A API](PHASE_1A_API.md) for login, membership, device registration and database startup order. Configure the ignored root `.env` using `.env.example`. Keep existing volume credentials. Run `docker compose up -d --wait mysql kafka influxdb mailpit` and start the User Service before the other Java modules. Each service uses its own migration history. Back up an existing database first.

InfluxDB listens on loopback port 8072. The server and client default to org `pratham` and bucket `usage-bucket`. Use INFLUX_URL, INFLUX_ORG, INFLUX_BUCKET and INFLUX_TOKEN to override the client. Initialization variables only apply on first setup. Existing buckets need at least 90 days of retention for the full query horizon. Check `docker compose ps influxdb` and `http://127.0.0.1:8072/health`. An HTTP health response alone does not validate a token or bucket.

For an isolated test on Windows, run `mvn verify` in each module, then `pwsh -NoProfile -File scripts/verify-phase1a.ps1 -Energy` in this folder with Docker and a compatible JAVA_HOME. This starts disposable MySQL, Keycloak, InfluxDB, Kafka and Mailpit containers. It reuses the Phase 1A workflow before exercising energy endpoints. The logs are in the printed temp folder. The full run needs more memory than the Phase 1A-only test.

## Gateway routes

All new endpoints use bearer authentication under `/api/v1`. Owner and admin roles can submit readings and manage rules. Readers can see their household's data. Use the stable deviceKey for submissions and the numeric device ID for device queries and power rules.

| Method | Path | Behavior |
|---|---|---|
| POST | /telemetry | Submit a [v1 reading](TELEMETRY_CONTRACT_V1.md). 202 means Kafka acknowledged publication. |
| GET | /households/{id}/energy/summary | Supply from and to as UTC instants. Returns kWh, latest W and time, coverage, pending count and breakdowns. |
| GET | /devices/{id}/energy/summary | Same bounds, scoped to one device. |
| GET | /households/{id}/energy/series | Same bounds with interval hour, day or month. Buckets use Asia/Kolkata. |
| GET | /tariffs/available | Active demonstration plans. |
| GET | /households/{id}/bill-estimate | Supply periodStart and periodEnd as local ISO dates. End is exclusive. |
| GET or POST | /households/{id}/alert-rules | List rules or create a rule. |
| PATCH | /alert-rules/{id} | Change enabled, cooldownSeconds or threshold. |
| GET | /households/{id}/alerts | Newest first. Use offset and limit up to 200. |

Example power rule

```json
{"metric":"POWER_W","deviceId":1,"threshold":800,"cooldownSeconds":60}
```

Example energy budget

```json
{"metric":"ENERGY_KWH","periodType":"DAILY","threshold":10,"cooldownSeconds":0}
```

For BILLING_CYCLE set a household billingCycleDay first. Short months clamp to the last day. A breach is strictly greater than the threshold. Power resets at or below threshold. Cooldown suppresses a new crossing until the next re-arm. Mailpit is the development destination. All demo notifications use one configurable alerts.demo-recipient. A crash during SMTP can leave a SENDING row for manual review.

## Measurement and reliability conventions

- Use UTC Z timestamps to millisecond precision, no more than 89 days old or 60 seconds ahead by default. Supply nonnegative power and cumulative Wh with up to six fractional digits. Use a fresh UUID per reading and reuse that UUID on retry.
- Ingestion resolves the registered device and home, checks permissions and publishes to energy.telemetry.v1 keyed by deviceKey. The legacy /ingestion contract remains separate. Its repeating threshold scan was retired.
- Usage durably records accepted events in MySQL before committing Kafka offsets. It writes a deterministic InfluxDB telemetry_v1 point, then publishes energy.observations.v1 keyed by household for alert evaluation and device freshness. Conflicting IDs and timestamps are asynchronous failures. Check the .DLT topic after bounded retries. Pending projection retries use capped backoff.
- Measurement time assigns the entire counter delta to the ending sample's bucket. Ranges are half-open. Gaps above energy.max-gap-ms (default 15 minutes), resets and late arrivals indicate incomplete coverage. Empty buckets have null energy. Coverage describes received streams, without proving that every appliance is tracked. Room assignment is captured at ingestion.
- A designated whole-house feed takes precedence over submeter totals. Only one whole-house meter should be used per period. Room breakdowns exclude that feed. Avoid summing whole-house and device breakdown totals.
- Set the household tariffProfile to TEST to use the versioned synthetic fixture. Appliance costs exclude fixed charges. Whole-house estimates require complete coverage, a full configured cycle and sanctioned load. The UP-LMV1 candidate remains inactive. No real tariff, tax or utility bill accuracy is claimed.
- This local design uses one projection worker. The MySQL event journal and evaluation IDs need a retention and archival policy before sustained high-volume operation. MQTT and browser UI work are separate phases.
