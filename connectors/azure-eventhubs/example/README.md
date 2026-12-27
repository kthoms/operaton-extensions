# Azure Event Hubs connector — example

A cold-chain monitor for refrigerated shipments. A temperature logger publishes a reading per shipment to the event hub
`telemetry`; every reading starts one `cold-chain` process instance (business key: the shipment id). A reading above
8 °C makes the process send an **alert to the event hub `alerts`** (partition key: the shipment id, so a shipment's
alerts stay in order) and wait; the inspector's report on the event hub `inspections` is **correlated with the waiting
shipment** by its business key and ends the instance. A reading in range ends the instance at once, a reading above
25 °C ends it at the error end event `Spoiled`.

## What it shows

- starting a process from an event (business key and variables mapped from the JSON body)
- sending from BPMN with the `eventhubs-send` connector after the transaction commits, with a partition key and application properties
- correlating an event with a waiting instance by business key (`correlate-message`, which never starts a process)
- checkpoints taken only after the engine committed, in Azurite (Blob storage)
- the three ways the process ends: `Inspected`, `In range` and the error end event `Spoiled`

## Process model

![Cold chain process](src/main/resources/bpmn/cold-chain.png)

[`cold-chain.bpmn`](src/main/resources/bpmn/cold-chain.bpmn) (open it in bpmn.io or Cockpit): the start event
"Temperature reading received" (the `readings` subscription starts an instance per reading, `start-process`), the gateway "Temperature?", then either the
service task "Send alert to the alerts event hub" (`eventhubs-send`) and the message catch event "Inspection completed"
(correlated by the `inspections` subscription) ending at "Inspected", or the end event "In range", or the error end
event "Spoiled" (error code `shipment-spoiled`).

## Prerequisites

JDK 21, Docker (Compose, and Testcontainers for the tests).

**Licence terms.** `compose.yaml` sets `ACCEPT_EULA=Y` for the Event Hubs emulator and the test calls `acceptLicense()`:
starting them accepts [Microsoft's emulator licence](https://github.com/Azure/azure-event-hubs-emulator-installer/blob/main/EMULATOR_EULA.md)
on your behalf. Read it first and do not run them if you do not accept it.

**Throwaway credentials.** The database credentials `operaton` / `operaton`, the Operaton admin user `demo` / `demo`
(`application.yaml`), the emulator's key `SAS_KEY_VALUE` and the Azurite account `devstoreaccount1` with its public
well-known key are fixed development values, not secrets. The ports
are published on `127.0.0.1` only. For Azure, remove them and use Microsoft Entra ID as `application.yaml` describes.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/azure-eventhubs
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL, Azurite and the Event Hubs emulator
docker compose -f example/compose.yaml logs -f eventhubs   # wait for "Emulator Service is Successfully Up", then Ctrl+C
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
```

`up --wait` waits for PostgreSQL and Azurite to be healthy, but only for the emulator's container to run: the emulator
image has no shell to run a health check with, and it needs about 10 seconds more before it accepts connections. Start
the application after its log shows `Emulator Service is Successfully Up` (an application started earlier can fail its startup check
of the event hubs and stop).

The application listens on `127.0.0.1:8080`; set `SERVER_PORT` (for example `SERVER_PORT=8083 ./mvnw -pl example
spring-boot:run`) when 8080 is taken. Cockpit: <http://localhost:8080/operaton/app/cockpit/> (Tasklist and Admin beside
it under `/operaton/app/`), user `demo` / `demo`. The example includes the web applications only, not the REST API
(`/engine-rest` answers 404): follow the instances in Cockpit (Processes > cold-chain) and in the application's log.

## Walkthrough

Send the events with the example's [`EventTool`](src/main/java/io/github/kthoms/operaton/connector/azureeventhubs/example/EventTool.java)
from `connectors/azure-eventhubs`, in a second terminal while the application runs. It uses the emulator's connection
string from `compose.yaml` (or `EVENTHUBS_CONNECTION_STRING`):

```bash
# a warm reading: starts s-1, which sends an alert and waits for the inspection
./mvnw -q -pl example compile exec:java -Devent.hub=telemetry -Devent.body='{"shipmentId":"s-1","temperature":11.5}'
# the alert the process sent (partition key s-1, property severity)
./mvnw -q -pl example compile exec:java -Devent.read=alerts
# the inspector's report: correlated with s-1, which ends at "Inspected"
./mvnw -q -pl example compile exec:java -Devent.hub=inspections -Devent.body='{"shipmentId":"s-1","inspector":"maria"}'
# a reading in range and a spoiled shipment
./mvnw -q -pl example compile exec:java -Devent.hub=telemetry -Devent.body='{"shipmentId":"s-4","temperature":4}'
./mvnw -q -pl example compile exec:java -Devent.hub=telemetry -Devent.body='{"shipmentId":"s-2","temperature":31}'
```

Any other Event Hubs client works as well with the same connection string.

Happy path: publish `{"shipmentId":"s-1","temperature":11.5}` to the event hub `telemetry`. Instance `s-1` starts,
sends an alert (partition key `s-1`, property `severity`) to `alerts` after its commit and waits at `Inspection
completed`. Publish `{"shipmentId":"s-1","inspector":"maria"}` to `inspections`: the event is correlated with the waiting
instance, which ends at `Inspected` with the variable `inspector`. With `"temperature":4` the instance ends at `In range`
and no alert is sent.

Error path: publish `{"shipmentId":"s-2","temperature":31}`. The shipment is spoiled: the instance ends at the error end
event `Spoiled` (error code `shipment-spoiled`) and sends no alert. An inspection for a shipment that does not wait
starts nothing: the engine call fails and the event is retried in place with the `retry-backoff` (`on-failure: BLOCK`),
so that a report that arrives shortly before its shipment waits is still correlated. Until it is, the inspections
behind it in the same partition wait too (`inspections` has one partition), and every attempt is logged at ERROR: send
the shipment's warm reading, and the blocked report is correlated at the next attempt.

## How it works

- [`cold-chain.bpmn`](src/main/resources/bpmn/cold-chain.bpmn): the connector call (`eventhubs-send`) with partition key and
  application properties, the message event and the error end event.
- [`application.yaml`](src/main/resources/application.yaml): the connection (emulator and Azurite with `emulator: true`,
  and what to change for Azure) and the two subscriptions. Both set `load-balancing-interval: 2s` and
  `ownership-expiration: 10s`: a partition that the service ended with an error (or whose round failed) is read again
  within seconds instead of the SDK defaults' minutes (see the connector README, Rebalancing and several instances).
- [`eventhubs/Config.json`](eventhubs/Config.json): the event hubs and consumer groups of the emulator, used by
  `compose.yaml` and by the integration test.
- [`ColdChainIT`](src/test/java/io/github/kthoms/operaton/connector/azureeventhubs/example/ColdChainIT.java): the whole
  round trip against the emulator, and which end event each path reaches.

## Run the tests

```bash
./mvnw verify                 # from connectors/azure-eventhubs: the extension's tests and the example's Testcontainers integration test (ColdChainIT), Docker required
```
