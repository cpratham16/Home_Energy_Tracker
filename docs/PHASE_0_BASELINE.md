# Phase 0 baseline

This report records the initial run. See [the pre-push report](PRE_PUSH_REPORT.md) for the subsequent Docker and household checks.

## Workspace

All work stays in the existing `home-energy-tracker-master` directory and its seven services. No repository, microservice or standalone application was created.

- Default Java is 17. An installed JDK 23 was used to compile the configured Java 21 target. Runtime on JDK 21 remains unverified.
- Maven 3.9.12 was used because the checked-in wrapper scripts have no `.mvn/wrapper/maven-wrapper.properties` in this copy.
- `docker compose config --quiet` passed. The Docker daemon was unavailable, so the Compose stack and Testcontainers integration tests could not run.
- No `.git` metadata was present in this directory. Branching and commit history remain pending until the intended checkout is identified.

## Checks and results

| Module | `mvn test-compile` | Test result |
|---|---|---|
| API Gateway | Passed | One context test passed. A missing JUnit launcher was downloaded from Maven Central. |
| User | Passed | Build succeeded with all six tests skipped. Four require Docker and two are disabled. |
| Device | Passed | One context test passed, one disabled. |
| Ingestion | Passed | Context and two simulator configuration tests passed. The Kafka mapping test passed separately. |
| Usage | Passed | Context and two Kafka mapping tests passed after the mapping fix. |
| Alert | Passed | Kafka mapping test passed. The context test failed without MySQL because Hibernate could not determine the JDBC dialect from metadata. |
| Insight | Passed | One context test passed outside the sandbox after Java was allowed to open a loopback socket. |

Commands used Maven with JDK 23 and the project's Java 21 target. Most runs used a temporary Maven repository backed by the existing local cache, and an explicit Mockito Java agent avoided sandbox attachment failures. The database context checks used a shortened Hikari initialization timeout. Test results are context and unit checks. They do not establish a working broker, database, gateway-to-service flow or end-to-end pipeline.

## Changes made

- Made the legacy ingestion simulators opt-in with `simulation.enabled=true`. They are disabled by default to prevent the scheduled 10,000-request batch from starting unexpectedly.
- Corrected Kafka type mappings to the actual `com.pratham` classes. Producers now emit stable type aliases and consumers accept the existing class headers from the narrow event package.
- Added unit tests for simulator configuration and Kafka serialization/deserialization mappings.
- Added the proposed [telemetry contract](TELEMETRY_CONTRACT_V1.md) and [JSON Schema](telemetry-v1.schema.json). The new endpoint and pipeline are still to be implemented.

## Remaining Phase 0 work

1. Identify the intended Git checkout and confirm the local JDK/runtime choice.
2. Start Docker and run the user-service Testcontainers tests and the alert context test with an isolated MySQL instance.
3. Verify existing APIs and the legacy Kafka/InfluxDB flow using synthetic data. Record actual results and avoid enabling the legacy high-volume simulator for smoke tests.
4. Confirm the household role matrix, device identity checks and migration strategy before implementing household APIs.

