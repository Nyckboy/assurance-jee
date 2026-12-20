# Sinistre-Pro

Sinistre-Pro is an insurance-claim processing application built as a set of Spring Boot microservices.

An insured person declares a claim (*sinistre*). The system checks that their policy is active and that the damage is covered by one of its guarantees. An expert then assesses the damage, and the compensation is calculated after deducting the excess (*franchise*) and paid.

The unit of work is the **claim file** (*dossier de sinistre*), which follows this lifecycle:

```text
DECLARE → EN_EXPERTISE → INDEMNISE
                       ↘ REFUSE
```

> This is a class project. See [Project status](#project-status) for what works today.

## Architecture

Each business service owns its own data. Services never read each other's databases; they communicate through REST calls (OpenFeign) and Kafka events. **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)** has the overall architecture diagram, a class diagram per microservice (with how remote references are managed), and the sequence of a claim's life.

```mermaid
flowchart LR
    client(["Client"]) --> gateway["api-gateway"]
    gateway --> polices["service-polices"]
    gateway --> sinistres["service-sinistres"]
    gateway --> indemnites["service-indemnites"]
    sinistres -->|"Feign: coverage"| polices
    indemnites -->|"Feign"| sinistres
    indemnites -->|"Feign"| polices
    polices -->|"Feign: enriched view"| sinistres
    polices -->|"Feign: enriched view"| indemnites
    sinistres -.->|"claim-declared"| polices
    sinistres -.->|"expertise-completed"| indemnites
    indemnites -.->|"indemnity-paid"| sinistres
    indemnites -.->|"indemnity-paid"| polices
```

Solid arrows are synchronous calls (OpenFeign, resolved through Eureka); dotted arrows are Kafka events. Every application loads its configuration from `config-server`.

| Application | Port | Responsibility |
| --- | --- | --- |
| `config-server` | `8888` | Serves the configuration of every application from [`config-repo/`](config-repo) |
| `discovery-server` | `8761` | Eureka registry: every application registers under its name |
| `api-gateway` | `8080` | Single public entry point; routes `/api/policies/**`, `/api/claims/**`, `/api/indemnities/**` to registered instances (`lb://`) |
| `service-polices` | `8081` | Insurance policies and their guarantees; verifies coverage |
| `service-sinistres` | `8082` | Claim files and expert assessments (the main service) |
| `service-indemnites` | `8083` | Compensation calculation and payment |

Integrations:

- **OpenFeign:** `service-sinistres` → `service-polices` to verify coverage before opening a claim; `service-indemnites` → `service-sinistres` (retained amount) and → `service-polices` (ceiling and franchise) to calculate the indemnity, with Retry, Circuit Breaker and timeouts.
- **Kafka:** `claim-declared`, `expertise-completed`, and `indemnity-paid` events between the services; policyholders are emailed by `service-polices`.

## Tech stack

Java 21 · Spring Boot 4 · Spring Cloud (Gateway, Config, Eureka, OpenFeign) · Spring Data JPA · H2 (files) · Kafka · Maven

## Project status

| Part | Status |
| --- | --- |
| Config server | Done; gateway and all three services connected |
| Discovery server (Eureka) | Done; gateway and all three services registered |
| API gateway | Done; load-balanced routes to all three services through Eureka |
| Policy service | Done: policy and guarantee CRUD, coverage verification, enriched view of a policy with its claims and indemnities, idempotent creation, consumes `claim-declared` and `indemnity-paid` (premium rule), emails the policyholder |
| Claims service | Done: claim CRUD, refusal and expertise API (Feign coverage check), enriched view, idempotent creation, publishes `claim-declared` and `expertise-completed`, consumes `indemnity-paid` |
| Indemnity service | Done: indemnity CRUD, calculation and payment (claim and coverage checked through Feign), consumes `expertise-completed`, publishes `indemnity-paid` |
| Kafka broker | Done: native single-node broker started by `scripts/start-kafka.ps1`; full event cycle verified with Mailpit |
| Saga (TP V8.0) | Done: choreographed claim creation (`POST /api/claims/new`), provision fund, compensation |
| Outbox and inbox (TP V8.1) | Done: no event lost when Kafka is down, no effect applied twice, data kept in files |
| Web interface | Done: `http://localhost:8080`, served by the gateway |
| Docker Compose | Planned |

## Getting started

Requirements: JDK 21+ and Windows PowerShell (each module includes its own Maven wrapper). For the events and emails: Kafka 4 unpacked to `%USERPROFILE%\tools\kafka`, and Mailpit (see [docs/LOCAL_DEVELOPMENT.md](docs/LOCAL_DEVELOPMENT.md)).

```powershell
.\scripts\start-kafka.ps1                # in its own window: Kafka on localhost:9092
.\scripts\start-all.ps1 -WaitForHealth   # start everything (config server, then Eureka, first)
.\scripts\test-policies.ps1              # smoke test through the gateway
.\scripts\stop-all.ps1                   # stop everything
```

See [docs/LOCAL_DEVELOPMENT.md](docs/LOCAL_DEVELOPMENT.md) for details.

## Documentation

- [Architecture](docs/ARCHITECTURE.md): architecture diagram, class diagrams per microservice, remote references, claim sequence
- [Saga](docs/SAGA.md): asynchronous claim creation, events, states, compensation, tests of TP V8.0
- [Outbox and inbox](docs/OUTBOX.md): reliable events, TP V8.1, tests
- [Cahier des charges](docs/CAHIER_DES_CHARGES.md): the project specification (source of truth, in French)
- [Team workflow](docs/TEAM_WORKFLOW.md): service ownership, Git conventions, definition of done
- [Local development](docs/LOCAL_DEVELOPMENT.md): running and testing locally
- [API gateway](docs/API_GATEWAY.md): routes and load balancing
- [Config server](docs/CONFIG_SERVER.md): central configuration and how to connect a service
- [Discovery server](docs/DISCOVERY_SERVER.md): Eureka registry and how to register a service
- [Policy service API](service-polices/README.md)
- [Claims service API](service-sinistres/README.md) (in French)
- [Postman collection](postman/README.md): saved test scenarios covering the evaluation grid
