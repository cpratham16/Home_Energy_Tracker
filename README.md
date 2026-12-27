# Home Energy Tracker

## Release verification

See the [release report and repeatable checks](docs/RELEASE_VERIFICATION.md). The release walkthrough uses isolated data stores, a temporary Keycloak realm, headless Chrome and the MQTT simulator.

## Dashboard

The [Phase 3 dashboard](docs/DASHBOARD.md) is packaged inside the API gateway. Install Node.js and npm alongside Maven. Open [Home Energy](http://localhost:9000/dashboard/) after configuring Keycloak. The isolated dashboard test includes the REST and MQTT checks.

## Local setup and household API

Start User before Device on a new database. See [Phase 1A API and verification](docs/PHASE_1A_API.md) for the role matrix, registration payloads and isolated Keycloak checks.

For a fresh checkout, copy `.env.example` to `.env` in the repository root and replace all placeholders. Keycloak and its database now share `KC_MYSQL_PASSWORD`. Existing volumes require their original credentials. Run installed Maven from each module with Java 21 or a compatible compiler. Wrapper metadata is missing in this copy.

Configure the local Keycloak realm `het-security-realm` and the `het-api` audience. Use a bearer token to POST `{"name":"My home"}` to `/api/v1/households`. GET the same path to list your memberships or append `/{id}` to read one home. Other households return 404. Run `mvn verify` in user-service with Docker running for HTTP tests against isolated MySQL using a test JWT decoder.

For MQTT device simulation, follow the [Phase 2 setup and full pipeline tests](docs/MQTT.md). The broker and subscriber are opt-in.

The legacy simulator defaults to disabled. See the [Phase 1B workflow](docs/PHASE_1B_API.md) for authenticated telemetry, usage, demonstration tariffs, and alerts.


[![Java](https://img.shields.io/badge/Java-21-orange.svg)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.0-green.svg)](https://spring.io/projects/spring-boot)
[![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2025.1.0-blue.svg)](https://spring.io/projects/spring-cloud)
[![Docker](https://img.shields.io/badge/Docker-Compose-2496ED.svg?logo=docker&logoColor=white)](https://docs.docker.com/compose/)
[![License](https://img.shields.io/badge/license-Educational-lightgrey.svg)]()

A **microservices reference implementation** for monitoring and reasoning about household electricity usage. The system accepts energy readings from devices, processes them asynchronously, stores time-series metrics, raises alerts when usage spikes, and exposes a unified API through an **API Gateway** with **resilience**, **security**, and **observability** built in.

---

## Project overview

**Home Energy Tracker** models how a real product might collect **power (watts)** and **timestamps** from smart plugs or meters, aggregate that data for dashboards and billing-style views, and notify residents when consumption crosses thresholds.

**Problem it solves:** Raw device events are high-volume and need reliable ingestion, decoupled processing, and specialized storage (relational metadata vs. time-series measurements). This project demonstrates that split: HTTP APIs for users and devices, Kafka for event streaming, InfluxDB for usage series, and MySQL for durable domain data.

**Typical use cases:**

- Track **per-device** energy usage over time  
- **Alert** when instantaneous or aggregated power exceeds a limit  
- **Gate** all public HTTP traffic through one entry point (API Gateway) with JWT validation  
- **Observe** latency, errors, and circuit-breaker state with Prometheus and Grafana  

---

## Architecture overview

The system is a **microservices architecture** built primarily with **Spring Boot 4** and **Java 21**. Services are independently deployable modules; integration uses **synchronous HTTP** (client → gateway → service) and **asynchronous messaging** (Kafka) where loose coupling and scale matter.

**Patterns and capabilities:**

| Area | Approach |
|------|----------|
| **API Gateway** | Spring Cloud Gateway (Server MVC); single public HTTP façade, route aggregation, OpenAPI aggregation |
| **Service communication** | REST between gateway and backends; Kafka for ingestion → usage → alerts |
| **Resilience** | **Circuit breakers** (Resilience4j) on gateway routes with fallbacks |
| **Security** | **OAuth2 Resource Server** on the gateway; **Keycloak** for identity (dev profile in Docker Compose) |
| **Observability** | Spring Boot **Actuator**, **Micrometer**, **Prometheus** scrape targets, **Grafana** dashboards |
| **Configuration** | Per-service `application.properties` (no separate Spring Cloud Config Server in this repo) |

**High-level interaction:** Clients call the **API Gateway**. Domain services (**user**, **device**, **ingestion**, **insight**) sit behind it. **Ingestion** publishes to Kafka; **usage** consumes, writes to **InfluxDB**, and may publish **alerts**; **alert** consumes alerts and sends email (e.g. via **Mailpit** in local dev). **Insight** can provide AI-style summaries (Spring AI), routed through the gateway when enabled.

---

## Services breakdown

| Service | Port | Responsibility | Key technologies | Interactions |
|---------|------|------------------|------------------|--------------|
| **api-gateway** | `9000` | Dashboard, SSE, API routing and JWT validation | Spring Boot 4, Spring Cloud Gateway (WebMVC), Resilience4j, OAuth2 Resource Server, springdoc | Routes requests to the domain services and checks Keycloak tokens |
| **user-service** | `8080` | Users, households and membership | Spring Boot 4, JPA, MySQL, Flyway, Actuator/Prometheus | MySQL; invoked via gateway |
| **device-service** | `8081` | Rooms, devices and availability | Spring Boot 4, JPA, MySQL, Actuator/Prometheus | MySQL; invoked via gateway |
| **ingestion-service** | `8082` | Validate REST and MQTT telemetry | Spring Boot 4, Kafka producer, Actuator/Prometheus | Publishes `energy.telemetry.v1` and `energy.availability.v1` |
| **usage-service** | `8083` | Consume usage events, time-series storage, aggregation / threshold logic | Spring Boot 4, Kafka consumer/producer, InfluxDB Java client, Actuator/Prometheus | Kafka ↔ InfluxDB; produces alert events for downstream consumers |
| **alert-service** | `8084` | Consume alert events, notify users (e.g. email) | Spring Boot 4, Kafka, JPA, Mail, MySQL, Actuator/Prometheus | Kafka consumer; SMTP (Mailpit locally); MySQL where applicable |
| **insight-service** | `8085` | Usage insights (e.g. LLM-backed explanations via Ollama) | Spring Boot 3.5, Spring AI, Ollama starter, Actuator/Prometheus | Invoked via gateway; optional external Ollama runtime |

> **Note:** Most services target **Spring Boot 4**; `insight-service` uses **Spring Boot 3.5** with **Spring AI** for model integration. There is **no** Spring Cloud Config Server or Kubernetes manifests in this repository—Compose is the primary local orchestration path.

---

## System flow and diagrams

### Background and requirements

*Electricity basics, assumptions, and what the system must support (sources, units, constraints).*

![Background and system requirements](diagrams/background-and-requirements.png)  
*Figure: Background and requirements for the Home Energy Tracker domain.*

---

### Circuit breaker in the API Gateway

*When downstream services fail or slow down, the gateway stops hammering them: the **circuit breaker** opens, short-circuits calls, and can return a controlled fallback—improving stability for the whole system.*

![Circuit breaker pattern in the API Gateway](diagrams/circuit-breaker-in-api-gateway.png)  
*Figure: Resilience and circuit breaker behavior at the edge (API Gateway).*

---

### Gateway in the public network

*The **API Gateway** sits in a **public** or DMZ-style network segment while core services run in a more **private** zone. Clients never talk to every microservice directly; they use one controlled entry point.*

![Network separation with API Gateway](diagrams/diagram-showing-gateway-in-public-network.png)  
*Figure: Public vs private network separation with the gateway as the controlled entry point.*

---

### Full microservices flow

*End-to-end path: ingestion, messaging, usage processing, storage, alerting, and supporting services.*

![Full microservices flow with components](diagrams/full-microservices-flow-diagram-with-components.png)  
*Figure: Full system walkthrough across components and data paths.*

---

### Observability with Prometheus and Grafana

*Services expose **Prometheus**-compatible metrics via Actuator. **Prometheus** scrapes and stores series; **Grafana** visualizes SLO-friendly dashboards (latency, errors, JVM, circuit breaker health).*

![Observability with Prometheus and Grafana](diagrams/observability-with-prometheus-and-grafana.png)  
*Figure: Monitoring and observability stack (metrics flow and tooling).*

---

## Tech stack

- **Language:** Java **21**  
- **Framework:** **Spring Boot 4** (domain services and gateway); **Spring Boot 3.5** + **Spring AI** (`insight-service`)  
- **Spring Cloud:** **2025.1.0** — Gateway (Server WebMVC), **Circuit Breaker** (Resilience4j)  
- **Messaging:** **Apache Kafka** (KRaft)  
- **Databases:** **MySQL 8** (relational data), **InfluxDB 2** (time-series usage)  
- **Identity (local dev):** **Keycloak**  
- **Email (local dev):** **Mailpit**  
- **Observability:** **Micrometer**, **Prometheus**, **Grafana**  
- **API documentation:** **springdoc-openapi** (gateway aggregates service OpenAPI URLs)  
- **Containerization:** **Docker** & **Docker Compose**  
- **Build** — Installed Maven, Node.js and npm

Kubernetes is **not** part of this repo; deploying to K8s would be a natural extension (Helm charts, ConfigMaps, service mesh, etc.).

---

## Getting started

Use a Java 21 compatible JDK, Maven, Docker Compose v2, Node.js and npm. The automated Windows walkthrough also needs PowerShell 7.2 or newer and Chrome or Edge.

```bash
git clone https://github.com/cpratham16/Home_Energy_Tracker.git
cd Home_Energy_Tracker
```

For isolated verification use the [release commands](docs/RELEASE_VERIFICATION.md). For a persistent local setup, configure the ignored `.env` as described above. Keep development credentials private. Compose publishes ports on loopback. If upgrading, review the Keycloak and Kafka notes in the release report before recreating containers.

```bash
docker compose config --quiet
docker compose up -d mysql kafka influxdb mailpit keycloak
mvn -f user-service/pom.xml clean verify
mvn -f user-service/pom.xml spring-boot:run
```

Once User is ready, repeat the Maven commands for Device, Ingestion, Usage, Alert and the gateway in separate terminals. Configure the [dashboard login](docs/DASHBOARD.md) and optional [MQTT broker](docs/MQTT.md). The [REST guide](docs/PHASE_1B_API.md) explains authenticated telemetry. Insight and the monitoring tools are optional for this workflow.

Run `docker compose up -d kafka-ui prometheus grafana` for monitoring. Use `docker compose stop` to stop local containers while retaining their data.

### Access points (local defaults)

| What | URL |
|------|-----|
| **API Gateway** | http://localhost:9000 |
| **Grafana** | http://localhost:3000 (use GRAFANA_PASSWORD) |
| **Prometheus** | http://localhost:9090 |
| **Kafka UI** | http://localhost:8070 |
| **Mailpit** | http://localhost:8025 |
| **Keycloak** | http://localhost:8091 |
| **InfluxDB UI** | http://localhost:8072 |

Service-specific OpenAPI is linked from the gateway’s Swagger UI configuration (`/swagger-ui.html`).

---

## Observability

- Each Spring Boot app exposes **`/actuator/prometheus`** (enabled via dependencies and management config).  
- **Prometheus** (`docker/prometheus/prometheus.yml`) defines scrape jobs for the gateway and all services on the host.  
- **Grafana** loads provisioning from `docker/grafana/provisioning` and uses Prometheus as a data source.  
- **Circuit breaker** state can be surfaced through Actuator health where enabled (see gateway `application.properties`).  

Use Grafana for dashboards and Prometheus for ad-hoc queries and alerting rules as you extend the deployment.

---

## Future improvements

- **CI/CD** — Build matrix per service, image publish, Compose or K8s smoke tests  
- **AuthZ hardening** — Fine-grained scopes, service-to-service tokens, policy engine  
- **Kubernetes** — Helm charts, external secrets, HPA, and Kafka/Influx operators  
- **Centralized config** — Spring Cloud Config or external secret stores for non-dev environments  

---

## Learning resources

### YouTube playlist

Step-by-step build and concepts for this style of system:  
[https://www.youtube.com/playlist?list=PLJce2FcDFtxL94MVNXRzIM0WR2qNyz5i_](https://www.youtube.com/playlist?list=PLJce2FcDFtxL94MVNXRzIM0WR2qNyz5i_)

### Support the project

[https://buymeacoffee.com/leetjourney](https://buymeacoffee.com/leetjourney)

---

## Additional documentation

- **[AGENTS.md](AGENTS.md)** — Quick runbook for AI agents and operators (ports, topics, curl examples).  
- Per-service **`HELP.md`** — Module-specific notes where present.  

---

*Home Energy Tracker — a portfolio-grade Spring microservices example for learning production-style patterns without oversimplifying the moving parts.*
