# Transactional outbox and inbox (TP V8.1)

**An event is never lost, and an effect never happens twice.** Delivery is at-least-once; each consumer makes its processing idempotent with a mark saved in the same transaction as the effect.

The [saga](SAGA.md) does not change: same topics, same contracts, same keys. What changes is what happens on each side of Kafka.

| | Outbox | Inbox |
| --- | --- | --- |
| Side | Producer | Consumer |
| Table | `outbox_event` | `processed_event` |
| Written in | The transaction of the business change | The transaction of the effect |
| Answers | "Has my event been sent?" | "Have I already processed this event?" |

## Sending an event

```mermaid
sequenceDiagram
    autonumber
    participant B as Business service
    participant D as H2 database
    participant K as Kafka
    participant R as OutboxRelay

    rect rgb(235, 242, 250)
        Note over B,D: one transaction
        B->>D: business change
        B->>D: outbox_event, statut = 0
    end
    B-)K: immediate send, in the background
    alt acknowledged
        K--)D: statut = 1, envoye_le (its own transaction)
    else Kafka is down
        Note over D: the row stays at 0
        loop every 15 s
            R->>D: rows at 0, older than 15 s
            R-)K: same key, same payload
            K--)D: statut = 1
        end
    end
```

- `OutboxPublisher` is the only way to publish. It refuses to run outside a transaction, and the request never waits for Kafka.
- The event is serialized once: the stored text is the text sent.
- `OutboxRelay` takes only rows older than `outbox.relay.min-age`, so it does not duplicate an event still being sent. Its period is `outbox.relay.period`. Both are in [`config-repo/application.properties`](../config-repo/application.properties).
- `acks=1`, and producer idempotence is not enabled: the outbox is the safety net, and the inbox stops duplicates.

## Receiving an event

`ProcessedEventJournal.markProcessed(eventId)` is the first line of every handler. It returns `false` for an event already processed, and the handler stops without an exception. If the effect fails, the mark is rolled back with it, so the message can be retried.

Two guards work together:

| Message received | Stopped by |
| --- | --- |
| The same event again (same `eventId`) | `processed_event` |
| The same fact under a new `eventId`, or a late event | The business check: conditional transition, unique `claim_id` |

## In each service

| Service | Outbox | Inbox |
| --- | --- | --- |
| sinistres | `sinistre.cree`, `sinistre.confirme`, `sinistre.annule`, `claim-declared`, `expertise-completed` | The 5 saga facts, `indemnity-paid` |
| polices | `sinistre.police.validee`, `sinistre.police.refusee` | `sinistre.cree`, `sinistre.confirme`, `claim-declared`, `indemnity-paid` |
| indemnites | `sinistre.provision.reservee`, `sinistre.provision.refusee`, `indemnity-paid` | `sinistre.police.validee`, `sinistre.annule`, `expertise-completed` |

The entities are in their own `messaging` subpackage, outside the business model. `claim-declared`, `expertise-completed` and `indemnity-paid` gained an `eventId` field for the inbox.

The databases are now files in `%USERPROFILE%\.sinistre-pro`: pending events and marks survive a restart. The provision fund is created only if it does not exist, so a restart never refills it.

## Transposition of the TP

| In the TP | In Sinistre-Pro |
| --- | --- |
| Producer whose loss blocks a process | `sinistre.cree`: the claim would stay in `EN_ATTENTE_POLICE` |
| Irreversible effect to protect | The email to the policyholder, the premium increase, the indemnity payment |
| Deduplication key | `eventId` |
| Where the acknowledgement is recorded | In the Kafka callback, in its own transaction (`OutboxEventRepository.markSent`) |
| Who purges the tables, and when | Nobody yet. Proposal: each service, with a scheduled job, after 7 days for sent rows and 30 days for marks. Pending rows are never purged |

In the TP the emails come from a separate `notification-service`. Here `service-polices` sends them, so it holds that inbox too.

## Known limits

- **Emails:** they are sent just after the commit, not inside the transaction. A crash between the two loses the email instead of duplicating it, and a mail server failure is logged, not retried. This keeps a mail server that is down from blocking the claim.
- **Consumers:** a message that fails 3 times is logged as an `ERROR` and abandoned, as in V8.0.

## Tests of the TP

Read the tables in each H2 console (user `sa`, empty password):

| Service | Console | JDBC URL |
| --- | --- | --- |
| polices | `http://localhost:8081/h2-console` | `jdbc:h2:file:~/.sinistre-pro/policiesdb` |
| sinistres | `http://localhost:8082/h2-console` | `jdbc:h2:file:~/.sinistre-pro/claimsdb` |
| indemnites | `http://localhost:8083/h2-console` | `jdbc:h2:file:~/.sinistre-pro/indemnitiesdb` |

```sql
SELECT id, cle_partition, topic, statut, cree_le, envoye_le FROM outbox_event ORDER BY id DESC;
SELECT COUNT(*) FROM processed_event WHERE event_id = '<eventId>';
```

| Test | Do | Expect |
| --- | --- | --- |
| 1 · nominal | `POST /api/claims/new` | `DECLARE`, one email, rows at `1`, marks in `processed_event` |
| 2 · refusal | Same, with type `VOL` | `ANNULE`, no row left at `0` |
| T-reprise | Stop Kafka (Ctrl+C), declare, wait for `it stays in the outbox` in the sinistres log, read the row at `0`, start Kafka | `202` at once; within about a minute the row goes to `1` and the claim to `DECLARE`. Also works if the applications are restarted in between |
| T-inbox | `.\scripts\replay-event.ps1 -Topic sinistre.confirme -ClaimId 1` | One email; `already processed (deja traite)` in the polices log; `COUNT(*) = 1` |
| T-inbox, variant | Same, with `-NewEventId` | One email; `Ignoring claim 1: already recorded` in the polices log |
| 3 · full replay | T-reprise, then replay `sinistre.cree`, `sinistre.police.validee` and `sinistre.confirme` | One provision, one email, same status |

Rollback proof (neither claim nor outbox row): `OutboxTests.rollbackLeavesNeitherClaimNorEvent` in service-sinistres.
