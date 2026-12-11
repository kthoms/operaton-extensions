# AMQP connector — example

A payment process driven by RabbitMQ: a `payment.requested` message starts it, an approver decides, and a `payment.completed` or `payment.rejected` message is published after the engine transaction committed.

## What it shows

- an inbound subscription that declares the queue and its binding, starts the process, and takes business key, variables and the `traceparent` header from the message (`application.yaml`);
- the `amqp-publish` connector publishing after commit with publisher confirms, process headers and the propagated trace context (`payment-process.bpmn`);
- a poison message (not JSON) going to the dead-letter queue `payment-requested.dlq`.

## Process model

![Payment process](src/main/resources/bpmn/payment-process.png)

`src/main/resources/bpmn/payment-process.bpmn` (open it in bpmn.io or Cockpit): Payment requested, Approve payment (group `approvers`), gateway "Payment approved?", then Book payment, Publish payment-completed and Payment completed, or Publish payment-rejected and Payment rejected.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/amqp                                    # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton), RabbitMQ 5672, management UI 15672 (operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo); approver: alice / alice
```

Request a payment with the management UI (http://localhost:15672, exchange `payments`, routing key `payment.requested`) or the command line:

```bash
docker compose -f example/compose.yaml exec rabbitmq rabbitmqadmin -u operaton -p operaton publish exchange=payments routing_key=payment.requested \
  payload='{"paymentId":"p-1","amount":250,"customer":"alice"}'
```

Approve the task in Tasklist (log in as `alice`, set the variable `approved` to `true` when completing it) and read the result from the queue `payment-events`. A rejection (`approved` = `false`) ends in `payment.rejected`; a payload that is not JSON ends in `payment-requested.dlq`.

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.amqp` | broker and the `payment-requests` subscription |
| `payment-process.bpmn`, `Task_PublishCompleted` / `Task_PublishRejected` | the `amqp-publish` connector |
| `PaymentTopology` | the exchange `payments` and the queue `payment-events` that receives the events |
| `PaymentService` | the booking step and the event payload |
| `SeedUsers` | the approver `alice` |

## Test it

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; Testcontainers (PostgreSQL, RabbitMQ) integration test, Docker required
```
