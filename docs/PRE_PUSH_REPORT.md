# Pre-push verification

The existing project folder now has a local Git repository with origin set to https://github.com/cpratham16/Home_Energy_Tracker.git. GitHub reported a public repository with no branches at inspection time. No remote changes have been made.

## Phase 0

Docker Desktop was reachable from Testcontainers. MySQL 8.4 started in isolated containers. Compose configuration passed validation. Existing local credentials are stored in the ignored .env file. Use .env.example for a fresh checkout. The InfluxDB organization now defaults to the Compose value pratham and can be overridden with INFLUX_ORG.

## Phase 1A — initial household workflow

Flyway V4 adds households and active memberships. The User Service creates the household and owner together in a transaction. Gateway routes cover the collection and individual homes. Access uses JWT subject, issuer and the het-api audience. The service security filter is limited to the new household paths. Legacy routes still require an authorization review.

The HTTP integration suite runs on a random port with a real MySQL container and a mock JWT decoder. It exercises user CRUD and verifies anonymous household access (401), blank names (400), creation (201), owner lookup (200), outsider lookup (404) and an empty outsider list. Real token issuance, signature verification and gateway forwarding remain untested.

## Remaining scope

Complete member administration, household billing settings, rooms and device ownership before accepting Phase 1A. Verify live Keycloak and gateway access and the Kafka, InfluxDB and Mailpit pipeline separately. No MQTT or dashboard verification has taken place.

## Build evidence

Maven verify passed in all seven modules using JDK 23 targeting Java 21. The final runs reported 17 passed, 3 disabled, 0 failures and 0 errors. Two disabled tests belong to User and one to Device. No hardware was used.

| Module | Passed | Skipped |
|---|---:|---:|
| Gateway | 1 | 0 |
| User | 5 | 2 |
| Device | 1 | 1 |
| Ingestion | 4 | 0 |
| Usage | 3 | 0 |
| Alert | 2 | 0 |
| Insight | 1 | 0 |

The Alert context test uses MySQL Testcontainers with Kafka listener startup disabled. Kafka mapping tests exercise serialization locally. No live delivery or end-to-end energy calculation is implied.
