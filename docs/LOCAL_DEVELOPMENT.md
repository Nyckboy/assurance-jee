# Run and test locally

## Start every application

From the repository root, run:

```powershell
.\scripts\start-all.ps1 -WaitForHealth
```

The script starts hidden launcher processes for the config server, the discovery server, the gateway, and all three services. It starts the config server first and waits until it is `UP`, because the other applications load their configuration from it (see [the config server documentation](CONFIG_SERVER.md)). It then starts the discovery server and waits for it, because the other applications register with it (see [the discovery server documentation](DISCOVERY_SERVER.md)). It first installs the shared `contrat-event` module in the local Maven repository if its sources changed. It stores their process IDs under `.run/` and writes output logs to `.run/logs/`; both are ignored by Git.

Registered services are listed on the Eureka dashboard at `http://localhost:8761`. The gateway can only route to a service once it has read it from Eureka, a few seconds after the service reports `UP`. `-WaitForHealth` waits for that too: when it prints `Gateway route is ready` for the three services, requests can be sent.

| Application | Port | Health URL |
| --- | --- | --- |
| Config server | `8888` | `http://localhost:8888/actuator/health` |
| Discovery server (Eureka) | `8761` | `http://localhost:8761/actuator/health` |
| API gateway | `8080` | `http://localhost:8080/actuator/health` |
| Policy service | `8081` | `http://localhost:8081/actuator/health` |
| Claims service | `8082` | `http://localhost:8082/actuator/health` |
| Indemnity service | `8083` | `http://localhost:8083/actuator/health` |

Stop only the processes launched by the script:

```powershell
.\scripts\stop-all.ps1
```

If PowerShell blocks local scripts, launch it without changing your machine-wide execution policy:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\start-all.ps1 -WaitForHealth
```

## Test the policy API through the gateway

After all applications report `UP`, run:

```powershell
.\scripts\test-policies.ps1
```

The script creates an active AUTO policy, attaches a COLLISION guarantee, and verifies coverage **through the gateway** at port `8080`. A successful run prints the policy ID, ceiling, and franchise.

For manual testing, use the policy API documentation in [`service-polices/README.md`](../service-polices/README.md).

## Databases

The three business services store their data in H2 files in `%USERPROFILE%\.sinistre-pro` (set `DATA_DIR` to change it), so it survives a restart. Their H2 consoles and JDBC URLs are in [the outbox documentation](OUTBOX.md#tests-of-the-tp).

To start again with empty databases, stop the applications and run:

```powershell
.\scripts\reset-data.ps1
```

This is also needed after an incompatible change of an entity, such as a new value in an enum: Hibernate does not update existing columns.

## Run Kafka

The services exchange events through Kafka on `localhost:9092`:

| Topic | Producer | Consumers |
| --- | --- | --- |
| `claim-declared` | `service-sinistres` | `service-polices` |
| `expertise-completed` | `service-sinistres` | `service-indemnites` |
| `indemnity-paid` | `service-indemnites` | `service-sinistres`, `service-polices` |

The claim saga adds seven `sinistre.*` topics: see [the saga documentation](SAGA.md).

Without a broker the applications still start and answer HTTP requests, but no event is delivered: the events wait in the outbox and are sent when the broker is back. Kafka 4 runs natively on Windows with Java 17+ (no ZooKeeper, no Docker).

1. Download the binary `kafka_2.13-<version>.tgz` from https://kafka.apache.org/downloads and unpack it to a **short** folder. The scripts below expect `%USERPROFILE%\tools\kafka`:

   ```powershell
   mkdir $HOME\tools -Force
   tar -xzf $HOME\Downloads\kafka_2.13-4.4.0.tgz -C $HOME\tools
   Rename-Item $HOME\tools\kafka_2.13-4.4.0 kafka
   ```

   A deep folder makes Kafka's Windows scripts fail with "The input line is too long".

2. Start the broker in its own PowerShell window and leave it open:

   ```powershell
   .\scripts\start-kafka.ps1
   ```

   The first start formats the storage. Kafka is ready when the log shows `Kafka Server started`. Stop it with Ctrl+C. Use `-KafkaHome <folder>` (or `KAFKA_HOME`) for another installation folder.

3. Start the applications with `.\scripts\start-all.ps1 -WaitForHealth`, in any order relative to Kafka. The topics are created by `create-kafka-topics.ps1`, which `start-kafka.ps1` runs by itself: wait for `Kafka topics are ready`. A topic missing from that script does not exist, because automatic creation is off.

The script turns off the deletion of old messages (7 days by default): on Windows, Kafka cannot rename files it still has open, and the broker would shut itself down, then refuse to start. To start again from an empty broker, stop Kafka and delete `%USERPROFILE%\tools\kafka-data`. Another broker can be used with `KAFKA_BOOTSTRAP_SERVERS`.

## See the emails (Mailpit)

`service-polices` emails policyholders (claim recorded, indemnity paid) through SMTP on `localhost:1025`. [Mailpit](https://mailpit.axllent.org/) is a local mail server: it catches every email and shows it in a browser inbox, so nothing reaches a real address.

1. Download the Windows build from the [Mailpit releases](https://github.com/axllent/mailpit/releases) (`mailpit-windows-amd64.zip`), and unzip it outside the repository.
2. Run `mailpit.exe`. It listens for SMTP on port `1025` and serves the inbox at `http://localhost:8025`.
3. Start the applications. Each email the policy service sends appears in the inbox.

Without Mailpit, the policy service still works: each failed email is logged as a warning. Another SMTP server can be used with `MAIL_HOST` and `MAIL_PORT`.
