# Home Energy Tracker — project plan draft

## 1. Goal and scope

Build a locally runnable, India-focused home energy dashboard using the existing Spring microservices. A reviewer should be able to sign in, create a household and devices, send synthetic telemetry, inspect historical consumption and estimated costs, and receive a deduplicated email alert. A React dashboard integrated into the existing gateway will expose the same workflows. No separate project or microservice is planned.

The first release uses one Uttar Pradesh domestic tariff profile as an **inactive candidate** until its billing rules have been verified. A clearly labelled synthetic tariff drives automated tests and the initial demo. Physical hardware, mains wiring, utility-meter integration, solar/net metering, remote switching, ML/NILM, Kubernetes and cloud deployment are outside this release.

This is a proposed plan informed by the supplied implementation pack and a static inspection of the workspace. The pack's instructions are treated as design input. This draft does not authorize implementation or automatically copy the pack into the repository.

## 2. Current baseline

| Area | Observed state | Implication |
|---|---|---|
| Services | Gateway, user, device, ingestion, usage, alert and insight modules exist. | Extend these modules. Keep insight optional for the core demo. |
| Telemetry | The legacy DTO contains `deviceId`, `energyConsumed` and `timestamp`. Ingestion sends `energy-usage` without awaiting the result. | Introduce an explicit versioned contract and surface publish failures. |
| Analytics | Usage writes `energyConsumed` to InfluxDB, sums it, and evaluates the preceding hour every 10 seconds. | Replace ambiguous arithmetic and prevent repeated alerts. |
| Access | Gateway validates JWTs. Existing user/device operations accept IDs from clients. | Add household membership checks in the services and secure direct access. |
| Routes | Gateway routes user, device, ingestion and insight. Usage has a direct endpoint. Alert has no REST controller. | Add explicit routes for the new household, usage and alert paths. |
| Infrastructure | Compose defines MySQL, Kafka, Kafka UI, InfluxDB, Mailpit, Keycloak, Prometheus and Grafana. | Add Mosquitto after the REST pipeline works. |
| Local readiness | `docker compose config --quiet` passed. The Docker daemon was unavailable. Java 17 is the default, and an installed JDK 23 can compile the Java 21 target. No `.git` metadata was found in the project folder. | Use JDK 23 for the baseline compilation, start Docker for integration checks and locate the intended Git checkout before branching. |
| Source consistency | Java packages inspected use `com.pratham`; some pack and `AGENTS.md` references use other package names. Kafka type mappings still reference `com.leetjourney`. | Check mappings against actual classes. Do not schedule a package rename based on the pack alone. |

The initial draft was based on static inspection. Subsequent Phase 0 checks are recorded in [the baseline report](docs/PHASE_0_BASELINE.md). End-to-end API and messaging checks remain pending.

## 3. Proposed design

```text
React → API Gateway → household / device / usage / alert APIs
          │ Keycloak JWT
REST → Ingestion ─┐
                 ├→ Kafka telemetry → Usage → InfluxDB
MQTT → Mosquitto ┘                      │
                                       └→ Kafka observations → Alert → Mailpit
```

| Component | Ownership |
|---|---|
| User | User-to-Keycloak subject mapping, households, membership and household billing settings. |
| Device | Rooms, registered devices, stable public keys, capabilities, credential references and availability. |
| Ingestion | REST and MQTT adapters, identity resolution, validation, normalization and Kafka publishing. |
| Usage | Durable telemetry processing state, energy deltas, InfluxDB projection, queries and tariff estimates. |
| Alert | Rule configuration, breach state, history and email delivery. |
| Insight | Optional explanations of verified usage results. Keep model output outside calculations. |
| Gateway | Authentication, explicit routing, correlation and circuit breakers. Browser requests go through it. |

MySQL owns domain records, processing state and versioned tariff configuration. InfluxDB owns queryable time-series projections. Keep service tables logically separate and use service APIs or events for cross-service data. Use Flyway migrations with an explicit strategy for existing tables and separate migration histories where services share a schema.

### Identity and API boundaries

- Resolve users from the JWT subject. The creator becomes household owner. Define a role matrix for `OWNER`, `ADMIN`, `MEMBER` and `VIEWER` before implementing writes.
- Enforce membership and role on every household resource in the owning service. Validate JWT issuer and audience where applicable. Restrict backend network exposure and test direct service access as well as the gateway.
- Register devices under one household with a server-generated UUID `deviceKey`. A room is optional and must belong to that household. Deactivate referenced devices instead of deleting their history.
- For REST telemetry, require an authorized user and a registered `deviceKey` in the request. Resolve its household server-side. For MQTT, bind broker credentials and topic ACLs to the registered device and resolve identity from the permitted topic. A standard MQTT subscriber does not automatically receive the publisher's authenticated username.
- Keep legacy endpoints only with documented compatibility and access controls. New paths must have explicit gateway routes, especially the household paths owned by different services.

### Telemetry and reliability

Proposed v1 REST payload includes `schemaVersion`, `eventId`, `deviceKey`, `measuredAt`, `powerW` and `energyWhTotal`. Optional fields include `voltageV`, `currentA`, `frequencyHz`, `powerFactor`, `rssiDbm` and `firmwareVersion`. MQTT uses the same measurements and derives `deviceKey` from the authorized topic. The server sets `receivedAt`, resolved household and source metadata. Publish keyed by `deviceKey` to `energy.telemetry.v1` and acknowledge REST success only after Kafka acknowledges publication.

- Validate supported schema, UUIDs, timestamps, nonnegative measurements and configured limits. Use `BigDecimal` for tariff and currency calculations.
- Treat the first cumulative reading as a baseline. Calculate `deltaWh` from successive valid readings and divide by 1,000 for kWh. A counter decrease starts an explicit reset/baseline state. Late readings never replace a newer baseline.
- Use a durable inbox keyed by `eventId`, with per-device counter state and a transactional outbox in Usage's MySQL ownership. Commit the derived delta and outbox together before acknowledging the Kafka record. Replay Influx writes and downstream events from the outbox with stable identities. Define duplicate/conflicting payload and same-device timestamp collision policies in Phase 0.
- Make Influx writes idempotent with a deterministic point identity. Test restart, write failure and redelivery. Bound retries and route poison messages to a dead-letter topic with diagnostics. Monitor outbox backlog and consumer lag.
- Use UTC instants for storage and `Asia/Kolkata` for household calendar boundaries. Define interval allocation across boundaries and flag gaps or estimated allocations. Missing telemetry remains visible as incomplete coverage.
- Keep counter-based v1 as the initial path. A power-only mode can be added later with an explicit schema and trapezoidal integration bounded by a maximum gap.

### Usage, alerts and estimates

- Provide latest power, device/room breakdowns, household summaries and hourly/daily series with explicit date ranges, bounded queries, freshness and coverage. Specify billing-cycle dates and timezone in responses.
- Usage publishes power and household-energy observations. Alert owns rule evaluation, persisted breach/re-arm state and history. Use a stable episode ID and durable delivery queue to suppress repeated notifications. Record delivery failures and retries. SMTP delivery can be ambiguous after a timeout, so avoid claiming exactly-once email.
- Store immutable tariff versions with source, validity, category, schedule, fixed-charge basis, bands, slab mode, adjustments and rounding. Support progressive blocks and total-consumption rate modes with separate tests.
- Distinguish tracked-device cost from a whole-house estimate. Only calculate the latter from an explicitly designated whole-house feed with adequate coverage. Do not double-count submeter readings or subtract a subsidy twice. Return itemized charges, tariff version, coverage and an estimate disclaimer.
- Verify the full applicable order, effective dates, slab method, subsidy eligibility, duty, FPPAS and rounding against a representative redacted bill before activating a real tariff. The [public notice referenced by the pack](https://www.uprvunl.org/sites/default/files/Public%20Notice/Letter_No.%20276-with-all-attachment-06.07.2026.pdf) is a candidate source, and its summary alone does not settle these rules.

## 4. Delivery milestones

### Phase 0 — baseline and contracts

1. Locate the Git checkout and create a feature branch there. If this is the intended standalone copy, agree how to version it before initializing anything.
2. Select JDK 21, start Docker and record versions. Build each Maven module and run its tests. Record failures with commands and results.
3. Validate Compose, inspect existing routes and configuration, and inventory actual Kafka mappings. Disable the existing high-volume simulator by default.
4. Freeze telemetry, identity, role matrix, time ordering, deduplication and point-identity policies. Add synthetic fixtures and an API smoke-test collection.
5. Document local-only credentials and add a safe `.env.example` where needed. Capture migration and rollback decisions.

**Exit** — Baseline results, contracts and known defects are recorded. No package rename unless inspection proves it necessary.

### Phase 1A — household and device domain

1. Implement household and membership APIs in User, then room/device registration and availability fields in Device.
2. Apply service-level authorization and gateway routing. Use migrations and preserve existing records where practical.
3. Test owner/admin/member/viewer permissions, cross-household access, invalid room assignments and device deactivation.

**Exit** — A signed-in test user can create a household, room and device through the gateway. Another household cannot read or modify them.

### Phase 1B — REST pipeline, analytics, alerts and billing

1. Implement normalized REST ingestion and acknowledged Kafka publishing. Keep legacy ingestion isolated and deprecated.
2. Implement Usage's durable processing, InfluxDB writes and query APIs. Verify duplicate, reset, late-event and restart behavior.
3. Add alert rules, episode state, history and Mailpit delivery. Verify sustained breaches produce one notification and re-arming permits a new episode.
4. Add the deterministic tariff calculator and synthetic fixtures. Return itemized estimates and coverage. Keep the UP candidate inactive pending verification.
5. Add gateway routes and API documentation for usage, tariffs, telemetry and alerts.

**Exit** — REST → Kafka → Usage → InfluxDB → usage API works through the gateway. Readings of 1,000, 1,010 and 1,025 Wh yield 25 Wh total, including after replay. Synthetic tariff, authorization and alert tests pass.

### Phase 2 — MQTT simulation

1. Add a pinned Mosquitto image, local listener, authenticated device credentials and per-device ACLs.
2. Subscribe in Ingestion to `homes/{householdKey}/devices/{deviceKey}/telemetry` and the availability topic. Reuse the REST normalization path.
3. Adapt the supplied Python simulator to registered UUIDs and credentials. Use QoS 1, retained availability and Last Will, with a separate freshness timeout.
4. Test valid delivery, invalid credentials, cross-device publish denial, malformed payloads, duplicate messages, disconnect and reconnect.

**Exit** — Simulator → MQTT → Kafka → InfluxDB → usage API is verified. No physical hardware is required or claimed tested.

### Phase 3 — dashboard

1. Integrate React, TypeScript and Vite into the existing gateway build. Serve the built dashboard from the gateway and use Keycloak OIDC login.
2. Build household setup, room/device views, overview, analytics, itemized estimates, alert rules/history and settings.
3. Show W, kWh and ₹ with `en-IN` formatting and IST times. Show stale data and coverage clearly. Add English and Hindi core labels.
4. Add authenticated SSE for live updates with bounded reconnect and REST fallback. Verify the chosen browser client can send authentication securely.
5. Test responsive layouts, accessibility basics, build and lint. Update the README with setup and a reproducible demo.

**Exit** — A reviewer can complete the main workflow in a browser and reconcile displayed values with API fixtures.

### Release verification

Run the full clean-environment walkthrough, record commands and outcomes, verify no secrets are committed, and document limitations. Preserve the synthetic tariff demo if the real tariff remains unverified.

## 5. Test and acceptance evidence

| Layer | Evidence |
|---|---|
| Unit | Counter deltas, resets, ordering, duplicate IDs, IST boundaries, tariff modes and rounding. |
| API/security | Valid JWT, missing/invalid JWT, role denial, cross-household access, input validation and gateway routing. |
| Integration | MySQL migrations with Testcontainers, Kafka serialization and retries, InfluxDB write/query and restart replay. Use isolated test data. |
| End to end | Synthetic REST and MQTT events, matching Kafka/Influx observations, reconciled API totals, alert history and one Mailpit email per episode. |
| UI | Login, onboarding, charts, coverage labels, estimates and alerts at desktop and mobile widths. |

Record the exact commands, results, skipped checks and failures in a progress ledger after each milestone. Compilation alone does not establish integration success.

## 6. Risks and decisions

| Risk or decision | Proposed handling |
|---|---|
| Ambiguous historical readings | Preserve legacy data separately. Do not reinterpret it as kWh without evidence. |
| Duplicate or interrupted processing | Durable inbox/outbox, stable point identity, bounded retries and recovery tests. Define retention and replay limits. |
| Missing whole-house coverage | Label tracked-device cost and suppress unsupported whole-house bill estimates. |
| Unverified tariff | Use synthetic data until the applicable order and sample bill are checked. |
| Shared household route prefixes | Define specific gateway routes and test route precedence. |
| Local environment | Java 21 and a running Docker daemon are required for the planned runtime checks. |
| Device credential provisioning | Select a local provisioning mechanism and document revocation before Phase 2. |

## 7. Indicative effort and first step

For one developer, a rough planning range is 30–53 focused working days across baseline (2–4), domain (5–8), backend pipeline and billing (10–18), MQTT (4–7), dashboard (7–12) and release verification (2–4). Re-estimate after Phase 0 based on build and integration results.

**Recommended first milestone** — Establish the Java 21 and Docker baseline, identify the Git checkout, then agree the telemetry and authorization contracts. Stop at the Phase 0 review before starting feature implementation.
