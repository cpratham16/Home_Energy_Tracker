# Phase 1A pre-push report

**Result — passed for household, membership, room and device APIs.** The approved [baseline commit](https://github.com/cpratham16/Home_Energy_Tracker/commit/0597d019bf19f2b7eb3f466b7f2e51d1f8e4284c) is on main. This report covers the next local changes.

## Build

Maven verify ran in all seven modules using JDK 23 and the Java 21 release target. Docker Compose configuration also validated. The final Maven runs had zero failures and errors.

| Module | Passed | Skipped |
|---|---:|---:|
| Gateway | 1 | 0 |
| User | 5 | 2 |
| Device | 2 | 1 |
| Ingestion | 4 | 0 |
| Usage | 3 | 0 |
| Alert | 2 | 0 |
| Insight | 1 | 0 |
| Total | 18 | 3 |

The disabled User context and seed tests and Device seed test account for the skips. User integration tests ran using MySQL and a mock token decoder. Device and Alert context tests used disposable MySQL containers. The availability unit test covers the stale threshold.

## Live HTTP verification

The [PowerShell script](../scripts/verify-phase1a.ps1) passed 56/56 HTTP checks, 52 through the gateway and four directly against the services. The script started packaged applications with temporary MySQL 8.4 and Keycloak 24.0.1 containers. It obtained real signed tokens using synthetic service accounts. No browser login was tested.

| Scenario | Verified outcome |
|---|---|
| Missing or wrong-audience token | 401 |
| Create, list and edit homes | 201 and 200. Invalid names, loads and cycle days returned 400. |
| Member management | Owner added, revoked and restored membership. Duplicate grants and owner removal returned 409. |
| Isolation | Outsiders received 404. Unauthorized writes returned 403. Revocation blocked subsequent access with the existing token. |
| Rooms | Create, rename, list and delete succeeded. Duplicate names and nonempty room deletion returned 409. |
| Devices | Registration, room filters, stable UUID, partial updates, status and deactivation succeeded. Cross-household room assignment returned 409. |
| Regression | A missing optional unassignRoom flag originally caused 400 before permission checks. After the fix a viewer received 403 and a name-only admin update preserved the room. |

## Scope and limitations

- Start User before Device on a fresh shared database. The services have separate Flyway histories. The test used a fresh database, without upgrading existing user data.
- Owners grant access by Keycloak subject. The application does not look up subjects in the Keycloak directory. Admins manage settings and equipment. Members and viewers have read access to equipment.
- Household registration is separate from the legacy singular device and user routes. Keep legacy APIs local pending their own authorization review.
- The Usage context test passed but its scheduled job logged a refused connection to InfluxDB. Live Kafka delivery, InfluxDB storage, email and telemetry-driven availability remain unverified. Tariff references are stored only. Phase 1B will cover telemetry and estimates.
- See the [API guide](PHASE_1A_API.md) for payloads, permissions and reproduction steps.
