# Household and device APIs

Use the gateway at `http://localhost:9000/api/v1` with a bearer token from the configured Keycloak realm. Tokens need the `het-api` audience. User and Device validate the token independently. Device forwards it to User for a fresh membership check on each request. A user outside the household receives 404. A member without write permission receives 403.

## Local setup

Run User before Device on a fresh shared database. User applies Flyway V1–V5 including the legacy tables. Device maintains its own `device_schema_history` with a baseline of 0 so its V1 runs on the populated database. Its new tables are separate from legacy devices. No legacy device is automatically assigned to a household. Back up existing data before applying migrations. The legacy singular user and device routes remain development-only and should not be exposed publicly.

For a reproducible software check, set JAVA_HOME to a Java 21-compatible JDK, start Docker, and run `mvn verify` in each module. From the repository root on Windows run `pwsh -NoProfile -File ./scripts/verify-phase1a.ps1`. This starts the packaged User, Device and Gateway on temporary loopback ports with a disposable MySQL database and Keycloak realm. The test creates synthetic service accounts, uses signed tokens, and removes the containers and temporary realm file at exit. It leaves service logs in the printed temporary directory. No existing Compose volumes or Keycloak users are needed.

## Permissions

| Action | OWNER | ADMIN | MEMBER | VIEWER |
|---|---|---|---|---|
| Read home, rooms, devices and status | Yes | Yes | Yes | Yes |
| Edit profile, manage rooms and devices | Yes | Yes | No | No |
| List member subjects | Yes | Yes | No | No |
| Add or revoke non-owner members | Yes | No | No | No |

## Routes

| Method and path | Request or result |
|---|---|
| POST /households | Send a name. Creation assigns OWNER to the authenticated subject. |
| GET /households | Active memberships only. |
| GET /households/{id} | Profile and caller role. |
| PATCH /households/{id} | Partial profile update. Omitted or null fields retain their values. |
| POST /households/{id}/members | Send subjectId from Keycloak and role ADMIN, MEMBER or VIEWER. A revoked subject can be added again. |
| GET /households/{id}/members | Active members. |
| DELETE /households/{id}/members/{subjectId} | Revoke access. Owners cannot revoke themselves. |
| POST or GET /households/{id}/rooms | Create by name or list rooms. Duplicate names return 409. |
| PATCH or DELETE /rooms/{roomId} | Rename or remove. Move or unassign devices before deletion. |
| POST or GET /households/{id}/devices | Register or list active devices. Filter by roomId when listing. |
| GET /devices/{id} | Numeric registration ID, stable deviceKey UUID, metadata and availability. |
| PATCH /devices/{id} | Update name, roomId or firmwareVersion. Use unassignRoom=true to remove a room. |
| DELETE /devices/{id} | Deactivate and clear room assignment. The registration remains readable. |
| GET /devices/{id}/status | Active flag, lastSeenAt and UNKNOWN, ONLINE or OFFLINE. |

Example profile update

```json
{"stateCode":"UP","discomCode":"PVVNL","consumerCategory":"LMV-1",
 "scheduleType":"OTHER_METERED","sanctionedLoadKw":2.5,
 "phaseType":"SINGLE_PHASE","billingCycleDay":15,"tariffProfile":"TEST"}
```

Billing day accepts 1–31. Phase type accepts SINGLE_PHASE or THREE_PHASE. The tariff reference is descriptive until the tariff engine validates schedules and dates.

Example registration

```json
{"name":"Kitchen monitor","type":"ENERGY_MONITOR",
 "capabilities":["ENERGY_MONITORING"],"ratedPowerW":1200}
```

Supply an optional roomId from the same home. Supported types are ENERGY_MONITOR, SMART_PLUG, WHOLE_HOUSE_METER, LIGHT, THERMOSTAT and OTHER. ENERGY_MONITORING is required. SWITCHING is metadata only. Optional metadata includes manufacturer, model, firmwareVersion, ratedVoltageV, ratedCurrentA and ratedPowerW. Ratings must be positive. Registrations start UNKNOWN. Freshness uses device.stale-seconds (default 90). Telemetry updates to lastSeenAt are future work.
