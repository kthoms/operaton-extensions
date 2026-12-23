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
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

## Walkthrough

![Cold chain process](src/main/resources/bpmn/cold-chain.png)

Send events with any Event Hubs client, for example the Azure SDK, using the emulator's connection string from
`src/main/resources/application.yaml`.

Happy path: publish `{"shipmentId":"s-1","temperature":11.5}` to the event hub `telemetry`. Instance `s-1` starts,
sends an alert (partition key `s-1`, property `severity`) to `alerts` after its commit and waits at `Inspection
completed`. Publish `{"shipmentId":"s-1","inspector":"maria"}` to `inspections`: the event is correlated with the waiting
instance, which ends at `Inspected` with the variable `inspector`. With `"temperature":4` the instance ends at `In range`
and no alert is sent.

Error path: publish `{"shipmentId":"s-2","temperature":31}`. The shipment is spoiled: the instance ends at the error end
event `Spoiled` (error code `shipment-spoiled`) and sends no alert. An inspection for a shipment that does not wait
starts nothing: the engine call fails and the event is retried in place with the `retry-backoff` (`on-failure: block`),
so that a report that arrives shortly before its shipment waits is still correlated.

## How it works

- [`cold-chain.bpmn`](src/main/resources/bpmn/cold-chain.bpmn): the connector call (`eventhubs-send`) with partition key and
  application properties, the message event and the error end event.
- [`application.yaml`](src/main/resources/application.yaml): the connection (emulator and Azurite with `emulator: true`,
  and what to change for Azure) and the two subscriptions.
- [`eventhubs/Config.json`](eventhubs/Config.json): the event hubs and consumer groups of the emulator, used by
  `compose.yaml` and by the integration test.
- [`ColdChainIT`](src/test/java/io/github/kthoms/operaton/connector/azureeventhubs/example/ColdChainIT.java): the whole
  round trip against the emulator, and which end event each path reaches.

## Run the tests

```bash
./mvnw verify                 # from connectors/azure-eventhubs: the extension's tests and the example's Testcontainers integration test (ColdChainIT), Docker required
```
