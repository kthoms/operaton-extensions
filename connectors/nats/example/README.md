# NATS connector — example

Order intake from a JetStream stream: an order message in `ORDERS` starts the `order-intake` process, which asks a credit service over request/reply and publishes the order status to the stream `ORDER_STATUS` after the engine transaction committed.

## What it shows

- an inbound subscription (durable consumer `order-intake` on the stream `ORDERS`) that starts the process and takes business key and variables from the JSON message (`application.yaml`); a message that is not an order goes to the stream `DEAD_LETTERS` with `Dlt-*` headers;
- the `nats-request` connector asking the subject `credit.check` and waiting for the reply with a timeout (`order-intake.bpmn`, `Task_CheckCredit`). The task is `asyncBefore`, so the inbound message is acknowledged without waiting for the credit service, and a request is sent by the job executor; a request is not recalled and a failed job is retried, which sends it again (the responder here is stateless; a real one is idempotent on the order number);
- the `nats-publish` connector publishing the status with JetStream after the commit, with `Nats-Msg-Id` set to order number and status so that a repeated publish is deduplicated by the stream (`Task_PublishAccepted`, `Task_PublishDeclined`);
- that streams are infrastructure: `JetStreamSetup` creates them for the example, the connector never does.

## Process model

![Order intake process](src/main/resources/bpmn/order-intake.png)

Start, check credit, gateway; an approved order is published at once, a declined one is first reviewed by an order clerk in Tasklist, then published; two end events.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/nats                                    # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton), NATS 4222 with JetStream and monitoring 8222
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo); order clerks: alice / alice and bob / bob
```

## Walkthrough

Publish an order with the [`nats` CLI](https://github.com/nats-io/natscli) (or any client):

```bash
nats --server nats://localhost:4222 pub orders.received '{"orderNumber":"A-1001","customer":"acme","total":250}'
nats --server nats://localhost:4222 stream view ORDER_STATUS
```

Happy path: orders up to a total of 1000 are approved by the credit service (`CreditCheckResponder`); the status `ACCEPTED` appears in `ORDER_STATUS` on `orders.status.accepted`.

Error paths: a total above 1000 is declined: the task `Review declined order` appears in Tasklist for `alice` and `bob` (group `orderClerks`), completing it publishes the status `DECLINED`. A message that is not JSON (`nats pub orders.received 'oops'`) ends in `DEAD_LETTERS` on `dlq.orders` with the reason in the header `Dlt-Reason`.

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.nats` | the server and the `shop-orders` subscription |
| `JetStreamSetup` | creates the streams `ORDERS`, `ORDER_STATUS`, `DEAD_LETTERS` |
| `order-intake.bpmn`, `Task_CheckCredit` | the `nats-request` connector |
| `order-intake.bpmn`, `Task_PublishAccepted` / `Task_PublishDeclined` | the `nats-publish` connector |
| `CreditCheckResponder` | stands in for the credit service behind `credit.check` |
| `SeedUsers` | the order clerks `alice` and `bob` |
| `OrderService` | the request and status payloads |

## Run the tests

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers (PostgreSQL, NATS) integration test, Docker required
```
