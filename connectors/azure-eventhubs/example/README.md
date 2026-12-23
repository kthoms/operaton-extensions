# Azure Event Hubs connector — example

A cold-chain monitor for refrigerated shipments. A temperature logger publishes a reading per shipment to the event hub
`telemetry`; every reading starts one `cold-chain` process instance (business key: the shipment id). A reading above
8 °C makes the process send an **alert to the event hub `alerts`** (partition key: the shipment id, so a shipment's
alerts stay in order) and wait; the inspector's report on the event hub `inspections` is **correlated with the waiting
shipment** by its business key and ends the instance. A reading in range ends the instance at once.

## Process model

![Cold chain process](src/main/resources/bpmn/example.png)

The event hub `telemetry` starts the process (subscription `readings`), the service task `Send alert to the alerts event
hub` is the connector `eventhubs-send` (sent after the engine transaction committed), the intermediate message event
`Inspection completed` is reached by the subscription `inspections` (action `correlate-message`).

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/azure-eventhubs
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL, Azurite and the Event Hubs emulator
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

**Licence terms.** `compose.yaml` sets `ACCEPT_EULA=Y` for the Event Hubs emulator: starting it accepts
[Microsoft's emulator licence](https://github.com/Azure/azure-event-hubs-emulator-installer/blob/main/EMULATOR_EULA.md) on
your behalf. Read it first.

Send a reading and an inspection with any Event Hubs client, for example the Azure SDK; the emulator's connection string
is the one in `src/main/resources/application.yaml`. A reading is a JSON event such as
`{"shipmentId":"s-1","temperature":11.5}`, an inspection `{"shipmentId":"s-1","inspector":"maria"}`.

## Test it

```bash
./mvnw verify                 # from connectors/azure-eventhubs: the extension's tests and the example's Testcontainers integration test (ColdChainIT), Docker required
```

## What to look at

- [`example.bpmn`](src/main/resources/bpmn/example.bpmn): the connector call (`eventhubs-send`) with partition key and
  application properties, and the message event.
- [`application.yaml`](src/main/resources/application.yaml): the connection (emulator and Azurite with `emulator: true`,
  and what to change for Azure) and the two subscriptions.
- [`ColdChainIT`](src/test/java/io/github/kthoms/operaton/connector/azureeventhubs/example/ColdChainIT.java): the whole
  round trip against the emulator.
