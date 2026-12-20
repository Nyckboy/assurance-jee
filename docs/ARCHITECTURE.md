# Architecture

Sinistre-Pro is made of three business microservices, each with its own database, behind an API gateway. They are configured by a config server, find each other through a Eureka registry, call each other with OpenFeign, and exchange events through Kafka.

The diagrams below are written in [Mermaid](https://mermaid.js.org/): GitHub renders them directly, and they live next to the code they describe.

## 1. Overall architecture

### 1.1 Deployment: gateway, platform services, databases

```mermaid
flowchart TB
    client(["Client<br/>Postman, frontend"])
    gateway["api-gateway :8080"]

    subgraph business["Business microservices"]
        direction LR
        sinistres["service-sinistres<br/>:8082"]
        polices["service-polices<br/>:8081"]
        indemnites["service-indemnites<br/>:8083"]
    end

    subgraph platform["Platform services"]
        direction LR
        config["config-server :8888"]
        repo[("config-repo/")]
        eureka["discovery-server<br/>Eureka :8761"]
        config --- repo
    end

    dbs[("claimsdb")]
    dbp[("policiesdb")]
    dbi[("indemnitiesdb")]

    client -->|"/api/**"| gateway
    gateway -->|"lb://service-name"| business
    business -.->|"configuration at startup,<br/>registration and discovery"| platform
    gateway -.-> platform
    sinistres --- dbs
    polices --- dbp
    indemnites --- dbi
```

Every application loads its configuration from `config-server` at startup, then registers with Eureka as `<name>:<port>`. The gateway and the Feign clients find instances through Eureka by name (`lb://`), never by a fixed address. Each service has its own H2 database, and no other service reads it. Every event is sent through a transactional outbox and processed once: see [OUTBOX.md](OUTBOX.md).

### 1.2 Communication between the services

```mermaid
flowchart TB
    sinistres["service-sinistres"]
    polices["service-polices"]
    indemnites["service-indemnites"]
    kafka{{"Kafka"}}
    mail["Mailpit / SMTP"]

    sinistres ==>|"Feign: coverage check, policy"| polices
    polices ==>|"Feign: claims of a policy"| sinistres
    polices ==>|"Feign: indemnities of its claims"| indemnites
    indemnites ==>|"Feign: montantRetenu, statut"| sinistres
    indemnites ==>|"Feign: plafond, franchise"| polices

    sinistres -.->|"claim-declared<br/>expertise-completed"| kafka
    indemnites -.->|"indemnity-paid"| kafka
    kafka -.->|"claim-declared<br/>indemnity-paid"| polices
    kafka -.->|"expertise-completed"| indemnites
    kafka -.->|"indemnity-paid"| sinistres
    polices -->|"policyholder emails"| mail
```

Thick arrows are synchronous OpenFeign calls; dotted arrows are Kafka events. The calls made by service-polices only serve its [enriched view](#4-enriched-views-aggregation).

| Topic | Producer | Consumers | Effect |
| --- | --- | --- | --- |
| `claim-declared` | service-sinistres | service-polices | The policy records the claim and emails the policyholder. |
| `expertise-completed` | service-sinistres | service-indemnites | The indemnity is calculated. |
| `indemnity-paid` | service-indemnites | service-sinistres, service-polices | The claim becomes `INDEMNISE`; the premium rises 10% and the policyholder is emailed. |

| Component | Port | Role |
| --- | --- | --- |
| `api-gateway` | 8080 | Single entry point. Routes `/api/policies/**`, `/api/claims/**` and `/api/indemnities/**` to the services by their Eureka name (`lb://`), load-balanced. |
| `config-server` | 8888 | Serves each application's configuration from [`config-repo/`](../config-repo). |
| `discovery-server` | 8761 | Eureka registry: every application registers as `<name>:<port>`. |
| `service-polices` | 8081 | Policies, guarantees, coverage verification, premium rule, policyholder emails. |
| `service-sinistres` | 8082 | Claim files and expert assessments. |
| `service-indemnites` | 8083 | Indemnity calculation and payment. |
| Kafka | 9092 | Asynchronous events between the services. |
| Mailpit | 1025 / 8025 | Local SMTP server and inbox for the emails. |

The claim saga adds seven `sinistre.*` topics and a provision fund in service-indemnites (`Provision`, `ProvisionFund`): see [SAGA.md](SAGA.md).

## 2. Class diagrams per microservice

Each service owns its tables. **No foreign key ever crosses a service boundary.** Another service's object is referenced only by its id (`policyId`, `claimId`, `indemnityId`). Remote classes appear below as `Remote…` with the `«remote»` stereotype, linked by dashed arrows. [Section 3](#3-how-remote-references-are-managed) explains how each remote reference is checked.

### service-polices

```mermaid
classDiagram
    direction LR
    class Policy {
        Long id
        String souscripteurEmail
        String typeCouverture
        BigDecimal montantCouvert
        BigDecimal prime
        LocalDate dateEffet
        PolicyStatus statut
        String idempotencyKey
        increasePrime(BigDecimal rate) BigDecimal
    }
    class Guarantee {
        Long id
        String libelle
        BigDecimal plafond
        BigDecimal franchise
    }
    class PolicyClaim {
        Long id
        Long claimId
        Long policyId
        String souscripteurEmail
        LocalDate dateSinistre
        String type
        BigDecimal montantDeclare
        Instant receivedAt
    }
    class PremiumAdjustment {
        Long id
        Long claimId
        Long indemnityId
        Long policyId
        BigDecimal montantIndemnise
        LocalDate dateVirement
        BigDecimal primeAvant
        BigDecimal primeApres
        Instant appliedAt
    }
    class PolicyStatus {
        <<enumeration>>
        ACTIVE
        SUSPENDED
        EXPIRED
        TERMINATED
    }
    class RemoteClaimFile {
        <<remote>>
        owner service-sinistres
    }
    class RemoteIndemnity {
        <<remote>>
        owner service-indemnites
    }

    class ClaimClient {
        <<Feign>>
        target service-sinistres
        findByPolicy(Long policyId) List~ClaimSummary~
    }
    class IndemnityClient {
        <<Feign>>
        target service-indemnites
        findByClaims(List~Long~ claimIds) List~IndemnitySummary~
    }

    ClaimClient ..> RemoteClaimFile : GET claims of a policy
    IndemnityClient ..> RemoteIndemnity : GET indemnities of claims
    Policy "1" *-- "0..*" Guarantee : guarantees (JPA, cascade)
    Policy --> PolicyStatus
    PolicyClaim ..> Policy : policyId (local id)
    PremiumAdjustment ..> Policy : policyId (local id)
    PolicyClaim ..> RemoteClaimFile : claimId (copy from claim-declared)
    PremiumAdjustment ..> RemoteClaimFile : claimId (unique)
    PremiumAdjustment ..> RemoteIndemnity : indemnityId (from indemnity-paid)
```

- `Policy` → `Guarantee` is the only real JPA relation in the project: one-to-many, cascade, orphan removal.
- `PolicyClaim` is the policy's **own copy** of a claim, recorded from the `claim-declared` event. Polices never reads the claims database.
- `PremiumAdjustment` records each +10% premium increase applied from `indemnity-paid`. The unique `claimId` makes a resent event harmless.
- DTOs: `PolicyRequest`/`PolicyResponse`, `GuaranteeRequest`/`GuaranteeResponse`, `CoverageVerificationResponse` (the Feign contract), `PolicyClaimResponse`, `PremiumAdjustmentResponse`, `PolicyDetailsResponse` (enriched view). Events: `ClaimDeclaredEvent`, `IndemnityPaidEvent`.

### service-sinistres

```mermaid
classDiagram
    direction LR
    class ClaimFile {
        Long id
        Long policyId
        String souscripteurEmail
        LocalDate dateSinistre
        String type
        BigDecimal montantDeclare
        BigDecimal montantRetenu
        ClaimStatus statut
        String motifRefus
        String idempotencyKey
    }
    class Expertise {
        Long id
        Long claimId
        String expertNom
        LocalDate date
        BigDecimal montantEstime
        String avis
    }
    class ClaimStatus {
        <<enumeration>>
        DECLARE
        EN_EXPERTISE
        INDEMNISE
        REFUSE
    }
    class PolicyClient {
        <<Feign>>
        target service-polices
        verifyCoverage(Long policyId, String claimType) CoverageResponse
        getPolicy(Long policyId) PolicyResponse
    }
    class CoverageResponse {
        <<DTO>>
        Long policyId
        String claimType
        boolean covered
        String reason
        BigDecimal plafond
        BigDecimal franchise
    }
    class RemotePolicy {
        <<remote>>
        owner service-polices
    }

    Expertise ..> ClaimFile : claimId (local id)
    ClaimFile --> ClaimStatus
    ClaimFile ..> RemotePolicy : policyId (checked by Feign before creation)
    PolicyClient ..> CoverageResponse
    PolicyClient ..> RemotePolicy : GET coverage of the policy
```

- Lifecycle: `DECLARE` → (expertise) `EN_EXPERTISE` → (`indemnity-paid`) `INDEMNISE`. From `EN_EXPERTISE`, `POST /api/claims/{id}/refuse` moves it to `REFUSE` with a `motifRefus`; a refused claim can no longer be calculated or paid.
- A claim can be corrected or deleted only while it is `DECLARE`.
- Recording an expertise copies `montantEstime` into `ClaimFile.montantRetenu`, which service-indemnites reads.
- DTOs: `ClaimRequest`/`ClaimResponse` (the Feign contract read by indemnites), `ExpertiseRequest`/`ExpertiseResponse`, `RefusalRequest`, `ClaimDetailsResponse` (enriched view). Events: `ClaimDeclaredEvent` and `ExpertiseCompletedEvent` (published through the outbox), `IndemnityPaidEvent` (consumed).

### service-indemnites

```mermaid
classDiagram
    direction LR
    class Indemnity {
        Long id
        Long claimId
        BigDecimal montantCalcule
        BigDecimal franchiseAppliquee
        LocalDate dateVirement
        IndemnityStatus statut
    }
    class OutboxEvent {
        Long id
        UUID eventId
        String clePartition
        String topic
        String payload
        int statut
        Instant creeLe
        Instant envoyeLe
    }
    class IndemnityStatus {
        <<enumeration>>
        EN_ATTENTE
        CALCULEE
        PAYEE
        ANNULEE
    }
    class IndemnityCalculator {
        calculate(montantRetenu, plafond, franchise) BigDecimal
    }
    class ClaimServiceClient {
        <<Feign>>
        target service-sinistres
        getClaimById(Long id) ClaimResponse
    }
    class PolicyServiceClient {
        <<Feign>>
        target service-polices
        verifyCoverage(Long policyId, String claimType) CoverageResponse
    }
    class RemoteClaimFile {
        <<remote>>
        owner service-sinistres
    }
    class RemotePolicy {
        <<remote>>
        owner service-polices
    }

    Indemnity --> IndemnityStatus
    Indemnity ..> RemoteClaimFile : claimId (unique)
    OutboxEvent ..> Indemnity : indemnity-paid payload
    ClaimServiceClient ..> RemoteClaimFile : GET claim by id
    PolicyServiceClient ..> RemotePolicy : GET coverage of the policy
    IndemnityCalculator ..> Indemnity : montantCalcule
```

- Calculation: `montantCalcule = max(0, min(montantRetenu, plafond) − franchise)`. `montantRetenu` comes from sinistres; `plafond` and `franchise` come from polices.
- `OutboxEvent`: every event is saved in the same transaction as the change it announces, then sent to Kafka. Nothing is lost if Kafka is down. The three services have this table and `processed_event`: see [OUTBOX.md](OUTBOX.md).
- Both Feign clients are protected by Retry, Circuit Breaker and timeouts, like those of the other services (see [section 5](#5-resilience-and-idempotency)).
- DTOs: `IndemnityRequest`/`IndemnityResponse`, `ClaimResponse` and `CoverageResponse` (Feign). Events: `ExpertiseCompletedEvent` (consumed), `IndemnityPaidEvent` (published).

## 3. How remote references are managed

| Reference | Owner of the target | Check | When |
| --- | --- | --- | --- |
| `ClaimFile.policyId` | service-polices | Feign `verifyCoverage`. Unknown policy → 400, not covered → 422, polices unreachable → 503. Nothing is saved unless covered. | Before a claim is created or corrected |
| `Indemnity.claimId` (calculation) | service-sinistres | Feign `getClaimById` (unknown claim → 404), then Feign `verifyCoverage` on the claim's policy | Before an indemnity is calculated |
| `Indemnity.claimId` (manual `POST /api/indemnities`) | service-sinistres | Feign `getClaimById`. Unknown claim → 404, claim `REFUSE` or `INDEMNISE` → 409, sinistres unreachable → 503 | Before an indemnity is created, or moved to another claim |
| `Indemnity.claimId` (payment) | service-sinistres | Feign `getClaimById`. The claim must still be `EN_EXPERTISE`, otherwise 409 | Before an indemnity is paid |
| `PolicyClaim.claimId` | service-sinistres | Trusted: comes from the `claim-declared` event of the owner. Unknown `policyId` → skipped. | When the event is consumed |
| `PremiumAdjustment.claimId`, `indemnityId` | sinistres, indemnites | Trusted: comes from the `indemnity-paid` event. Unknown policy → skipped; claim already applied → skipped. | When the event is consumed |
| `IndemnityPaidEvent.claimId` in sinistres | service-sinistres (local) | Claim must exist, belong to the same policy and be `EN_EXPERTISE` | When the event is consumed |

Rules shared by every service:

- **Only ids cross service boundaries**, never JPA relations or another service's tables.
- **Synchronous checks** (Feign) happen before a creation that depends on another service, through the target's Eureka name.
- **Asynchronous copies** (Kafka) keep a local copy of what a service needs, for example the claims recorded on a policy. They are published only after the producer's transaction commits.
- **Consumers are idempotent:** a unique key (`claimId`) or a status check makes a resent event harmless. A message that can never apply is logged and skipped.

## 4. Enriched views (aggregation)

Two endpoints return a DTO composed from several services, read through Feign:

| Endpoint | Local data | Read through Feign |
| --- | --- | --- |
| `GET /api/policies/{id}/details` | Policy and guarantees | Claims of the policy (`service-sinistres`), then all their indemnities in one call (`service-indemnites`) |
| `GET /api/claims/{id}/details` | Claim and expertises | Policy and guarantees (`service-polices`) |

**A remote service that is down does not fail the request.** The answer stays `200` with what is available, `complet` is `false`, and `avertissements` names what is missing. `totalIndemnise` is then `null` rather than a wrong total.

## 5. Resilience and idempotency

Every Feign client has the same three protections, configured once in [`config-repo/application.properties`](../config-repo/application.properties):

| Protection | Setting |
| --- | --- |
| Timeouts | 2 s to connect, 3 s to read, 5 s per attempt overall |
| Retry (`@Retryable`) | 2 more attempts, after 500 ms then 1 s, only when the service is unavailable. A 4xx is an answer and is never retried. |
| Circuit breaker | Opens when half of the last 10 calls failed (at least 5 calls), rejects calls for 10 s, then tests with 2 |

**Creations are idempotent:**

| Creation | Protection | Same request sent twice |
| --- | --- | --- |
| Policy, claim | `Idempotency-Key` header (optional, any unique text up to 100 characters) | `200` with the first one; nothing is saved and no event is published. Same key with other data → `422`. |
| Guarantee | One per `libelle` on a policy | `409` |
| Expertise | The claim must be `DECLARE` | `409` |
| Indemnity | Unique `claimId` | `409` |
| Records created from Kafka events | Unique `claimId` or status check | Ignored |

Without the header, each `POST` on policies and claims creates a new record. A unique database constraint on the key also covers two identical requests arriving at the same moment.

## 6. Life of a claim (sequence)

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant GW as api-gateway
    participant S as service-sinistres
    participant P as service-polices
    participant I as service-indemnites
    participant K as Kafka
    participant M as Mailpit

    Client->>GW: POST /api/claims
    GW->>S: lb://service-sinistres
    S->>P: Feign GET /api/policies/{id}/coverage
    P-->>S: covered, plafond, franchise
    S-->>Client: 201 claim DECLARE
    S-)K: claim-declared (outbox)
    K-)P: claim-declared
    P->>P: record PolicyClaim
    P-)M: email "Sinistre n°X enregistré"

    Client->>GW: POST /api/claims/{id}/expertises
    GW->>S: lb://service-sinistres
    S-->>Client: 201, claim EN_EXPERTISE, montantRetenu
    S-)K: expertise-completed (outbox)
    K-)I: expertise-completed
    I->>S: Feign GET /api/claims/{id}
    I->>P: Feign GET /api/policies/{id}/coverage
    I->>I: Indemnity CALCULEE = min(retenu, plafond) - franchise

    Client->>GW: POST /api/indemnities/{id}/pay
    GW->>I: lb://service-indemnites
    I->>S: Feign GET /api/claims/{id} (policyId)
    I->>I: PAYEE + OutboxEvent (same transaction)
    I-->>Client: 200 PAYEE
    I-)K: indemnity-paid (outbox)
    K-)S: indemnity-paid
    S->>S: claim INDEMNISE
    K-)P: indemnity-paid
    P->>P: prime +10%, PremiumAdjustment
    P-)M: email "Indemnité versée", new premium
```

This is the synchronous creation. `POST /api/claims/new` creates a claim asynchronously instead, through a choreographed saga: see [SAGA.md](SAGA.md) for its events, states and compensation.

The Postman collection replays this scenario step by step and checks each arrow: folder `04 - Scénario complet` in [`postman/`](../postman).
