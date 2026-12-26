# Phase 2 pre-push report

[Phase 1B](https://github.com/cpratham16/Home_Energy_Tracker/commit/65e970a91614f9aec7a13820f5b76708a1e7c247) was pushed to main and verified against the remote. Phase 2 remains local in the existing project. See [MQTT setup](MQTT.md) for provisioning, revocation, simulator usage and the verification command.

## Build

All seven Maven `verify` runs packaged successfully on JDK 23 targeting Java 21. The Python 3.12 simulator image built with paho-mqtt 2.1.0. Docker Compose validated the opt-in MQTT profile. Git whitespace checks passed.

| Module | Passed | Skipped |
|---|---:|---:|
| API Gateway | 1 | 0 |
| User | 5 | 2 |
| Device | 2 | 1 |
| Ingestion | 8 | 0 |
| Usage | 6 | 0 |
| Alert | 2 | 0 |
| Insight | 1 | 0 |
| **Total** | **25** | **3** |

The three existing disabled tests remain skipped. The four new parser tests cover topic identity, payload overrides, invalid input, QoS and retention.

## Live verification

The [Windows harness](../scripts/verify-phase1a.ps1) ran six packaged services with isolated Keycloak, MySQL, Kafka, InfluxDB, Mailpit and Mosquitto containers. Insight was build-tested separately. The completed run passed **115 HTTP checks**, including repeated polling.

| Check | Observed result |
|---|---|
| REST regression | Household permissions, registration, validation, cost estimate, usage queries and alert history passed. The MQTT service account received 403 on a room write. |
| InfluxDB recovery | A forced outage returned 503 for the summary while ingestion accepted a reading with 202. Recovery and replay left the total at 0.045 kWh and email count at three. |
| Broker permissions | An invalid password was refused. Writes to another device or another household received MQTT 5 reason code 135. |
| Input handling | Invalid JSON, an injected deviceKey and a reading over 1,200 W were rejected. The subscriber processed valid messages afterward. |
| Kafka | Four records on energy.telemetry.v1 had the registered device key, household ID, source MQTT_SIMULATOR and expected event IDs, including the duplicate. |
| Storage and usage | 1,000 → 1,010 → 1,025 Wh with a replay of the second event produced three unique InfluxDB points and 0.025 kWh. One new alert and one Mailpit email were observed. |
| Simulator | The first reading advanced the total to 0.030 kWh. A forced termination triggered the offline Last Will. After reconnecting, the final event was present in InfluxDB and the API matched the simulated total of 0.0300789 kWh. |
| Availability | Kafka recorded online, offline, online, offline in order. The status endpoint preserved the last measurement on disconnect and showed a newer one after reconnect. |
| Revocation | The registry rejected the deactivated device. Removing the broker credential blocked reconnection. |

Two early runs exposed precision errors in the PowerShell check, first while parsing a simulator counter and then converting an API response from floating point. The final check parses the counter as an invariant decimal and compares both totals in whole micro-watt-hours, matching storage precision. The application result was unchanged. A separate two-device broker test confirmed password rotation and continued access for the second device after revoking the first.

## Operating limits

- Development configuration uses loopback, plaintext MQTT, a single subscriber and in-memory broker state. A broker restart clears retained and queued messages. Production TLS and multi-instance failover remain outside this test.
- The simulator uses software-generated data. No physical meter, electrical accuracy, production email or live tariff was tested.
- Verification used temporary credentials and isolated data. Enabling MQTT for an existing household requires a dedicated Keycloak client, read-only membership and local broker provisioning. No existing household or user credentials were changed.
