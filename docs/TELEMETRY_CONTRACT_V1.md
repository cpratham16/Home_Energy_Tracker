# Telemetry contract v1

The [JSON Schema](telemetry-v1.schema.json) defines the proposed REST request. The `#/$defs/mqttPayload` definition covers the MQTT body. These contracts are planned for the existing Ingestion Service and are not implemented yet.

## Identity and transport

- REST uses `POST /api/v1/telemetry` with a user bearer token and a registered `deviceKey`. Resolve the household from the device and check the caller's membership and write role.
- MQTT uses `homes/{householdKey}/devices/{deviceKey}/telemetry`. The broker grants each device access only to its own topics. Resolve and verify the registered device from the authorized topic. The body omits `deviceKey`.
- Both adapters assign `receivedAt`, resolved household and source metadata on the server, then publish to `energy.telemetry.v1` keyed by `deviceKey`.
- Return REST acceptance only after Kafka acknowledges publication. Publication does not imply the reading is already queryable.

## Measurement rules

- `powerW` is active power in watts. `energyWhTotal` is a cumulative meter counter in watt-hours.
- The first reading establishes a baseline. A newer reading contributes the difference in Wh. Divide by 1,000 when reporting kWh.
- A decreased counter starts a new baseline and records a reset. Late readings cannot replace a newer baseline. Define a separate policy before accepting counter wrap as consumption.
- Deduplicate using `eventId` in durable processing state. A repeated ID with different content is a conflict and must be surfaced. Reject or quarantine two different readings for the same device and timestamp until a collision policy is agreed.
- Validate timestamps against a configurable clock-skew allowance and measurements against configured device limits. Store instants in UTC and calculate household periods in `Asia/Kolkata`.

## Acceptance fixtures

Three successive readings of 1,000, 1,010 and 1,025 Wh produce deltas of 0, 10 and 15 Wh. Replaying the second event leaves the total at 25 Wh. Tests must also cover resets, late events, invalid values, unauthorized devices and restart recovery.
