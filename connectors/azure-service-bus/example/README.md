# Azure Service Bus connector — example

A shop's order process is driven by Azure Service Bus: an `order-placed` queue message starts it, a payment step approves or rejects the order, an `order-confirmed` or `order-rejected` event is sent to the `order-events` topic after the commit, and a `shipments` queue message is correlated with the waiting confirmed order.

## What it shows

- starting a process from a queue message (business key and variables mapped from the JSON body)
- sending from BPMN with the `servicebus-send` connector after the transaction commits, with a subject and application properties, to a topic with two subscriptions
- correlating a message from a queue with a waiting instance by business key (and that a shipment of an unknown order starts nothing)
- poison handling: a message that is not an order goes to the dead-letter queue with the reason

## Process model

![Order process](src/main/resources/bpmn/order-process.png)

The `orders` subscription (queue `order-placed`) starts `order-process` for each message. The service task "Charge payment" (`PaymentService`) approves orders up to 1000. The gateway then selects the task that sends the confirmed or the rejected event to the topic `order-events` with the `servicebus-send` connector; the `notifications` and `audit` subscriptions each get a copy. A confirmed order waits at "Shipment confirmed" until the `shipments` subscription correlates a message with it.

## Prerequisites

JDK 21, Docker (Compose, and Testcontainers for the tests).

**Licence terms.** `docker compose -f example/compose.yaml up` and the tests start Microsoft's Service Bus emulator and SQL Server (Azure SQL Edge on Apple Silicon), whose images are licensed under Microsoft's terms, not under this repository's licence. `compose.yaml` sets `ACCEPT_EULA: "Y"` and the tests call `acceptLicense()`, so they accept these terms on your behalf: by running them you accept the [Service Bus emulator licence](https://github.com/Azure/azure-service-bus-emulator-installer/blob/main/EMULATOR_EULA.txt), the [SQL Server licence terms](https://go.microsoft.com/fwlink/?linkid=857698) and, with Azure SQL Edge, the [Azure SQL Edge licence terms](https://go.microsoft.com/fwlink/?linkid=2139274). Do not run them if you do not accept these terms.

## Run it

```bash
cd connectors/azure-service-bus                       # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL and the Service Bus emulator (localhost:5672) with its queues and topic
# wait (at most 3 minutes) until the emulator has created its entities and accepts connections:
bash -c 'end=$((SECONDS+180)); until docker compose -f example/compose.yaml logs servicebus 2>&1 | grep -q "Emulator Service is Successfully Up"; do [ $SECONDS -lt $end ] || { echo "emulator not up after 180 s" >&2; exit 1; }; sleep 2; done; echo "emulator is up"'
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

`up --wait` waits for PostgreSQL and SQL Server to be healthy, but only for the emulator's container to run: the emulator image has no shell to run a health check with, and it needs about 30 seconds more (creating its entities) before it accepts connections. The wait command above blocks until the log shows `Emulator Service is Successfully Up` (and fails after 3 minutes); start the application only after it printed `emulator is up` (an application started earlier can fail its startup check of the queues and stop).

The emulator stores its state in SQL Server, which runs on amd64 only. On Apple Silicon start the services with `SQL_IMAGE=mcr.microsoft.com/azure-sql-edge:latest docker compose -f example/compose.yaml up -d --wait`. The queues `order-placed` and `shipments` (`MaxDeliveryCount` 3) and the topic `order-events` with the subscriptions `notifications` and `audit` are declared in `servicebus/Config.json`, which the emulator reads at start; the emulator has no management API. The database credentials are `operaton` / `operaton` and the SQL Server password and the emulator's connection string key are fixed development values (throwaway); the ports are published on `127.0.0.1` only, so that nobody else on the network can send to the emulator with that public key.

## Walkthrough

The emulator's connection string is `Endpoint=sb://localhost;SharedAccessKeyName=RootManageSharedAccessKey;SharedAccessKey=SAS_KEY_VALUE;UseDevelopmentEmulator=true;`. `UseDevelopmentEmulator=true` switches TLS off, so the connector accepts it only with `emulator: true` on the connection (set in `application.yaml`; remove both for Azure). The emulator speaks AMQP only, so send and read messages with an Azure Service Bus client (for example the Azure SDK for Java, .NET or Python, or Service Bus Explorer) using that connection string.

Happy path: send `{"orderId":"o-1","amount":250,"customer":"alice"}` to the queue `order-placed`. Process `o-1` runs to "Shipment confirmed" and waits; the subscriptions `notifications` and `audit` of `order-events` each receive an event with the subject `order-confirmed`, the application properties `status` and `operaton-business-key`, and the `transactionId`. Send `{"orderId":"o-1","trackingNumber":"TRACK-1"}` to the queue `shipments`: the message is correlated with the waiting order, which ends at "Order shipped" with the variable `trackingNumber`. With `"amount":5000` the order is rejected and an `order-rejected` event is sent.

Error paths: send `this is not json` to `order-placed`. The message is poison, so it is moved to the dead-letter queue of `order-placed` with the reason `operaton-mapping-failure` and a description. Send a shipment for an order that does not exist: no process is started, the engine call fails, the message is held for the `retry-backoff` of 5 seconds and delivered again, and after three deliveries (about 10 seconds) the queue dead-letters it with the reason `MaxDeliveryCountExceeded`. A shipment that arrives a few seconds before its order waits is thus still correlated.

## How it works

- [`order-process.bpmn`](src/main/resources/bpmn/order-process.bpmn): the `servicebus-send` connector tasks with `topic`, `message`, `subject` and `properties`, and the message catch event `shipment-confirmed`.
- [`application.yaml`](src/main/resources/application.yaml): the connection (emulator) and the `orders` and `shipments` subscriptions with their mapping.
- [`PaymentService`](src/main/java/io/github/kthoms/operaton/connector/azureservicebus/example/PaymentService.java): the payment decision and the event payload.
- [`servicebus/Config.json`](servicebus/Config.json): the entities of the emulator, used by `compose.yaml` and by the integration test.

## Run the tests

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; Testcontainers integration tests (PostgreSQL, SQL Server, Service Bus emulator), Docker required
```
