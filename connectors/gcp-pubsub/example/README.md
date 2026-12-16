# Google Cloud Pub/Sub connector — example

A shop's order process is driven by Pub/Sub: an `order-placed` message starts it, a payment step approves or rejects the order, and an `order-confirmed` or `order-rejected` event is published to the `order-events` topic after the commit, with the customer as ordering key.

## What it shows

- starting a process from a Pub/Sub message (business key and variables mapped from the JSON data)
- publishing from BPMN with the `pubsub-publish` connector after the transaction commits, with attributes and an ordering key
- poison handling: a message that is not an order goes to the dead-letter topic with the reason

## Process model

![Order process](src/main/resources/bpmn/order-process.png)

The `order-placed-engine` subscription starts `order-process` for each message. The service task "Charge payment" (`PaymentService`) approves orders up to 1000. The gateway then selects the task that publishes the confirmed or the rejected event with the `pubsub-publish` connector; the customer is the ordering key, so the `order-notifications` and `order-audit` subscriptions (both with message ordering enabled) see the events of one customer in order.

## Prerequisites

JDK 21, Docker (Compose, and Testcontainers for the tests).

## Run it

```bash
cd connectors/gcp-pubsub                              # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL, the Pub/Sub emulator (localhost:8085, project demo) and the topics
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

`pubsub-init` creates the topics `order-placed`, `order-events`, `order-placed-dlq` and their subscriptions (see `pubsub/init-pubsub.sh`) and then exits. The database credentials are `operaton` / `operaton` (throwaway).

## Walkthrough

Publish an order to the emulator through its REST API and watch the process in Cockpit:

```bash
curl -X POST localhost:8085/v1/projects/demo/topics/order-placed:publish -H 'Content-Type: application/json' \
  -d "{\"messages\":[{\"data\":\"$(printf '{"orderId":"o-1","amount":250,"customer":"alice"}' | base64)\"}]}"
```

Happy path: process `o-1` runs to "Order confirmed"; pull the event with
`curl -X POST localhost:8085/v1/projects/demo/subscriptions/order-notifications:pull -H 'Content-Type: application/json' -d '{"maxMessages":1}'`
(the data is Base64; the attributes show `status`, `operaton-business-key` and the `orderingKey` is `alice`).
With `"amount":5000` the order is rejected and an `order-rejected` event is published.

Error path: publish `not json`. The message is poison, so it is published to `order-placed-dlq` with the attributes `x-dlq-reason` and `x-dlq-subscription` and acknowledged; pull it from `order-placed-dlq-inspect`.

## How it works

- [`order-process.bpmn`](src/main/resources/bpmn/order-process.bpmn): the `pubsub-publish` connector tasks with `topic`, `message`, `orderingKey` and `attributes`.
- [`application.yaml`](src/main/resources/application.yaml): the connection (emulator) and the `orders` subscription with its mapping and dead-letter topic.
- [`PaymentService`](src/main/java/io/github/kthoms/operaton/connector/gcppubsub/example/PaymentService.java): the payment decision and the event payload.

## Run the tests

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; Testcontainers integration tests (PostgreSQL, Pub/Sub emulator), Docker required
```
