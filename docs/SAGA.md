# Choreographed saga (TP V8.0)

`POST /api/claims/new` records a claim and calls nobody. Each service then reacts to what happened and publishes its own result through Kafka. No service gives orders to another one.

| Mode | Rule | Example |
| --- | --- | --- |
| `GET` | Synchronous | `GET /api/claims/{id}`, `GET /api/policies/{id}/details` |
| `POST` (saga) | Asynchronous: recorded does not mean confirmed | `POST /api/claims/new` → `202` + `Location` |

`POST /api/claims` also remains: it checks the policy synchronously through Feign (`201` or `422`), as the [cahier des charges](CAHIER_DES_CHARGES.md) requires. It does not reserve a provision.

## Transposition of the TP

| In the TP | In Sinistre-Pro |
| --- | --- |
| Order (`commande`) | Claim (`sinistre`) |
| Producer of `commande.cree` | `service-sinistres` → `sinistre.cree` |
| Service that validates the customer | `service-polices`: the policy exists, is `ACTIVE`, and has a guarantee for this type of claim |
| Service that owns and reserves the stock | `service-indemnites`: a provision fund (100 000.00 by default) |
| Reservation accepted | `sinistre.provision.reservee` |
| Reservation refused | `sinistre.provision.refusee` |
| Compensation: stock given back on cancellation | Provision `LIBEREE`, money back in the fund, unpaid indemnity `ANNULEE` |
| Notification service | `service-polices`, which already emails the policyholder |

A *provision* is the money an insurer sets aside for a claim as soon as it is declared: `min(montantDeclare, plafond) − franchise`.

## Flow

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant S as service-sinistres
    participant P as service-polices
    participant I as service-indemnites

    Client->>S: POST /api/claims/new
    S-->>Client: 202, EN_ATTENTE_POLICE
    S-)P: sinistre.cree
    alt policy refused
        P-)S: sinistre.police.refusee
        S->>S: ANNULE, publishes sinistre.annule
    else policy accepted
        P-)S: sinistre.police.validee
        P-)I: sinistre.police.validee
        S->>S: EN_ATTENTE_PROVISION
        I->>I: debit the fund, insert the provision
        alt fund too low
            I-)S: sinistre.provision.refusee
            S->>S: ANNULE, publishes sinistre.annule
        else provision reserved
            I-)S: sinistre.provision.reservee
            S->>S: DECLARE
            S-)P: sinistre.confirme
            P->>P: record the claim, email the policyholder
        end
    end
    opt cancelled or refused later
        Client->>S: POST /api/claims/{id}/cancel
        S-)I: sinistre.annule
        I->>I: provision LIBEREE, fund credited
    end
```

Once `DECLARE`, the claim follows its usual life: expertise, indemnity, payment.

## Event contract

The seven events are defined once, in the [`contrat-event`](../contrat-event) Maven module: plain Java, no Spring, no JPA. The three services depend on it.

| Topic | Published by | Consumed by |
| --- | --- | --- |
| `sinistre.cree` | sinistres | polices |
| `sinistre.police.validee` | polices | sinistres, indemnites |
| `sinistre.police.refusee` | polices | sinistres |
| `sinistre.provision.reservee` | indemnites | sinistres |
| `sinistre.provision.refusee` | indemnites | sinistres |
| `sinistre.confirme` | sinistres | polices |
| `sinistre.annule` | sinistres | indemnites, sinistres |

- **Topics:** 3 partitions, created by [`create-kafka-topics.ps1`](../scripts/create-kafka-topics.ps1); automatic creation is off. The key is the claim id.
- **Envelope:** `eventId`, `eventVersion` (1), `occurredAt` (UTC), `correlationId` (the claim's idempotency key), `causationId` (the `eventId` of the message that triggered this one, `null` for a root event).
- **Payload:** `SinistrePayload`, the same in the seven events. Each service adds only what it owns, by immutable copy:

| Fields | Added by | In |
| --- | --- | --- |
| `id`, `policyId`, `dateDeclaration`, `dateSinistre`, `type`, `montantDeclare` | sinistres | `sinistre.cree` |
| `souscripteurEmail`, `plafond`, `franchise` | polices | `sinistre.police.validee` |
| `montantProvision` | indemnites | `sinistre.provision.reservee` |
| `statut` | sinistres | each transition |

`ClaimPayloadMapper` is the only class that turns the JPA entity into a payload.

## States

| TP | Here |
| --- | --- |
| `EN_ATTENTE_CLIENT` | `EN_ATTENTE_POLICE` |
| `EN_ATTENTE_STOCK` | `EN_ATTENTE_PROVISION` |
| `CONFIRMEE` | `DECLARE` |
| `ANNULEE` | `ANNULE` |

| Fact received | Transition in service-sinistres |
| --- | --- |
| `sinistre.police.validee` | `EN_ATTENTE_POLICE` → `EN_ATTENTE_PROVISION` |
| `sinistre.police.refusee` | `EN_ATTENTE_POLICE` → `ANNULE` |
| `sinistre.provision.reservee` | `EN_ATTENTE_POLICE` or `EN_ATTENTE_PROVISION` → `DECLARE` |
| `sinistre.provision.refusee` | `EN_ATTENTE_POLICE` or `EN_ATTENTE_PROVISION` → `ANNULE` |
| `sinistre.annule` | `EN_ATTENTE_PROVISION` or `DECLARE` → `ANNULE`, nothing published |

The condition is in the SQL `UPDATE ... WHERE statut IN (...)`, never in memory. Zero rows changed means a replayed or late message: it is logged and ignored.

## Compensation

| Situation | Effect already produced? | Compensation |
| --- | --- | --- |
| Policy refused | No | None |
| Provision refused | No: nothing was written | None |
| Claim cancelled, refused after its expertise, or deleted | **Yes** | Provision `LIBEREE`, fund credited, unpaid indemnity `ANNULEE` |

Only `service-indemnites` gives a provision back, because it owns the fund. Guards:

- **Reserved once:** the provision has a unique `claim_id`; check, debit and insert are one transaction.
- **Released once:** only an `ACQUISE` provision is credited.
- **Never released after payment:** paying an indemnity makes its provision `CONSOMMEE`, and the difference with the amount paid is settled with the fund.
- **Cancellation before reservation:** Kafka does not order messages across topics. If `sinistre.annule` arrives first, an empty `LIBEREE` provision (0.00) is recorded, so a late `sinistre.police.validee` cannot block money. Such rows are normal for any claim cancelled without a provision.

## Failures

- A listener makes 3 attempts, 1 s apart, then logs an `ERROR` with topic, partition, offset and `eventId`, and moves on (`KafkaFailurePolicy`).
- Events are published **after the commit**. If Kafka is down at that moment, the claim exists, its event is lost, and `Event lost` is logged. The claim then stays in `EN_ATTENTE_POLICE`. This is the known limit shown by test T4; a transactional outbox removes it.

## Tests of the TP

Start Kafka, Mailpit and the applications (see [local development](LOCAL_DEVELOPMENT.md)). Postman folder `06 - Saga chorégraphiée` runs tests 1 to 4. The others are done by hand:

| Test | Do | Expect |
| --- | --- | --- |
| 1 · nominal | Postman | `202`, then `DECLARE`; provision `ACQUISE`; fund −3700.00; email |
| 2 · fund too low | Postman (400 000.00) | `ANNULE` with the reason; fund unchanged; no email |
| 3 · policy refused | Postman (type `VOL`) | `ANNULE` with the reason; no provision event |
| T1 · replay | `.\scripts\replay-event.ps1 -Topic sinistre.police.validee -ClaimId 1` | Still one provision; status and fund unchanged |
| 4 · release | Postman (`/cancel`), or `.\scripts\replay-event.ps1 -Topic sinistre.confirme -To sinistre.annule -ClaimId 1` | `ANNULE`; provision `LIBEREE`; fund back to its value |
| T3 · recovery | Stop `service-indemnites`, declare, restart it | `EN_ATTENTE_PROVISION`, then `DECLARE` after the restart |
| T4 · loss | Stop Kafka, declare | `202` after about 5 s; `ERROR ... Event lost`; claim stays `EN_ATTENTE_POLICE` |

T3 uses `service-indemnites` rather than the notification service: here the emails are sent by `service-polices`, which also validates the policies and keeps them in an in-memory database, so restarting it would lose the policy.

Useful reads: `GET /api/indemnities/provisions/fund`, `GET /api/indemnities/provisions/claims/{claimId}`.
