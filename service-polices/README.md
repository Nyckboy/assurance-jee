# service-polices

Owns insurance policies and their guarantees. It runs locally on port `8081` with an H2 database stored in a file.

Its datasource and JPA settings are served by the config server from [`config-repo/service-polices.properties`](../config-repo/service-polices.properties); see [the config server documentation](../docs/CONFIG_SERVER.md).

## Local tools

- H2 console: `http://localhost:8081/h2-console`
- Health check: `http://localhost:8081/actuator/health`
- Gateway path: `http://localhost:8080/api/policies/**`

Use JDBC URL `jdbc:h2:file:~/.sinistre-pro/policiesdb` in the H2 console, username `sa`, and an empty password.

## API contract

| Method | Path | Purpose |
| --- | --- | --- |
| `POST` | `/api/policies` | Create a policy. Send an `Idempotency-Key` header to create it only once. |
| `GET` | `/api/policies` | List policies. |
| `GET` | `/api/policies/{policyId}` | Retrieve a policy and its guarantees. |
| `GET` | `/api/policies/{policyId}/details` | Retrieve a policy with its claims and their indemnities (see [below](#enriched-view)). |
| `PUT` | `/api/policies/{policyId}` | Replace policy details. |
| `DELETE` | `/api/policies/{policyId}` | Delete a policy and its guarantees. |
| `POST` | `/api/policies/{policyId}/guarantees` | Add a guarantee (one per `libelle`, otherwise `409`). |
| `PUT` | `/api/policies/{policyId}/guarantees/{guaranteeId}` | Replace a guarantee. |
| `DELETE` | `/api/policies/{policyId}/guarantees/{guaranteeId}` | Delete a guarantee. |
| `GET` | `/api/policies/{policyId}/coverage?claimType=COLLISION` | Verify an active policy has a matching guarantee. |
| `GET` | `/api/policies/{policyId}/claims` | List the claims declared on a policy (recorded from `claim-declared`). |
| `GET` | `/api/policies/{policyId}/premium-adjustments` | List the premium increases applied after paid indemnities (from `indemnity-paid`). |

The coverage endpoint is the contract that `service-sinistres` and `service-indemnites` consume through OpenFeign. A valid request always receives `200 OK` with `covered: true` or `covered: false`; an unknown policy receives `404`.

## Enriched view

`GET /api/policies/{policyId}/details` composes one answer from three services: the policy (local), its claims (`service-sinistres`) and their indemnities (`service-indemnites`), both read through OpenFeign.

```json
{
  "police": { "id": 3, "prime": 660.00, "guarantees": [ ... ] },
  "sinistres": [
    { "id": 12, "type": "COLLISION", "statut": "INDEMNISE", "montantRetenu": 4000.00,
      "indemnite": { "id": 7, "montantCalcule": 3500.00, "statut": "PAYEE" } }
  ],
  "totalIndemnise": 3500.00,
  "complet": true,
  "avertissements": []
}
```

If a remote service is down, the rest is still returned with `complet: false` and a warning. This differs from `GET /api/policies/{policyId}/claims`, which is the policy's own history of claims as they were declared.

## Idempotent creation

`POST /api/policies` accepts an optional `Idempotency-Key` header (up to 100 characters):

- the same key with the same body returns `200` and the policy already created;
- the same key with another body returns `422`.

## Kafka: consumes `claim-declared`

Published by `service-sinistres` when a covered claim is saved with status `DECLARE`. Contract agreed with the claims owner:

| Item | Value |
| --- | --- |
| Topic | `claim-declared` |
| Key | `claimId` as a string |
| Consumer group | `service-polices` |
| Payload | `eventId` (UUID), `claimId`, `policyId`, `souscripteurEmail`, `dateSinistre` (ISO date), `type`, `montantDeclare` (number) |

```json
{"eventId":"0dea2152-63b6-45b0-8c23-184c1da47911","claimId":12,"policyId":3,"souscripteurEmail":"insured@example.com","dateSinistre":"2026-11-01","type":"COLLISION","montantDeclare":4200.00}
```

On each message, the service records the claim in its own `policy_claims` table and [emails the policyholder](#email-notifications).

The consumer is deliberately tolerant:

- the value is read as raw JSON, so the producer's type header (`__TypeId__`) is ignored;
- unknown fields are ignored, so the producer can add fields later;
- an `eventId` already processed ([inbox](../docs/OUTBOX.md)) or a `claimId` already recorded is skipped, so a redelivered message is harmless;
- a claim on an unknown policy, or an unreadable message, is logged and skipped instead of retried forever.

Renaming or removing one of these fields requires agreement with the policy owner.

## Kafka: consumes `indemnity-paid`

Published by `service-indemnites` when an indemnity is paid:

| Item | Value |
| --- | --- |
| Topic | `indemnity-paid` |
| Key | `claimId` as a string |
| Consumer group | `service-polices` |
| Payload | `eventId` (UUID), `indemnityId`, `claimId`, `policyId`, `montantCalcule` (number), `dateVirement` (ISO date) |

```json
{"eventId":"e98c69f9-453d-4e9d-bbc6-c95c87bb0740","indemnityId":7,"claimId":12,"policyId":3,"montantCalcule":3700.00,"dateVirement":"2026-11-22"}
```

**Premium rule:** each paid claim raises the policy premium by 10% of its current value, rounded to the cent. For example, 600.00 becomes 660.00, and a second paid claim makes it 726.00. The rate is `policies.premium.increase-rate-per-paid-claim` in [`config-repo/service-polices.properties`](../config-repo/service-polices.properties).

Each increase is stored in the `premium_adjustments` table: claim, indemnity, amount paid, premium before and after. `GET /api/policies/{policyId}/premium-adjustments` lists them. The policyholder is [emailed](#email-notifications) with the amount paid and the new premium.

The tolerance rules are the same as for `claim-declared`. An `eventId` already processed or a `claimId` already applied is skipped, so a redelivered message never raises the premium twice.

Kafka's address comes from `spring.kafka.bootstrap-servers` in [`config-repo/service-polices.properties`](../config-repo/service-polices.properties) (override with `KAFKA_BOOTSTRAP_SERVERS`, default `localhost:9092`). Without a running Kafka broker the service still starts and serves its API; it only logs connection warnings. The tests use an embedded Kafka broker and need nothing installed.

## Claim saga

This service also validates the policy of claims created by `POST /api/claims/new` (`sinistre.cree` → `sinistre.police.validee` or `sinistre.police.refusee`), and records and announces the confirmed ones (`sinistre.confirme`). See [the saga documentation](../docs/SAGA.md).

## Email notifications

The policyholder (`souscripteurEmail` of the policy) receives an email in French:

| Trigger | Subject |
| --- | --- |
| `claim-declared` recorded | `Sinistre n°12 enregistré sur votre police n°3` (claim number, type, date, declared amount) |
| `indemnity-paid` applied | `Indemnité versée pour le sinistre n°12` (amount paid, transfer date, premium before and after) |

- **Sent after the database commit:** a rolled-back change is never announced, and a redelivered message, which the service ignores, sends nothing.
- **A mail failure never undoes the change:** the claim or premium is still recorded and the failure is logged.
- **SMTP settings** are in [`config-repo/service-polices.properties`](../config-repo/service-polices.properties): `MAIL_HOST` (default `localhost`), `MAIL_PORT` (default `1025`), and the sender `policies.notifications.from`. Without `spring.mail.host` the emails are only logged.
- **Local inbox:** see [Mailpit in the local development guide](../docs/LOCAL_DEVELOPMENT.md#see-the-emails-mailpit).
- **Tests** send the emails to an embedded SMTP server (GreenMail) and read them back.

## Example

Create a policy:

```json
{
  "souscripteurEmail": "insured@example.com",
  "typeCouverture": "AUTO",
  "montantCouvert": 50000.00,
  "prime": 600.00,
  "dateEffet": "2026-01-01",
  "statut": "ACTIVE"
}
```

Then add a `COLLISION` guarantee with its `plafond` and `franchise`.
