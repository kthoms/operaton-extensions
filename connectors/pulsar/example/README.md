# Apache Pulsar connector — example

An order process driven by Pulsar: an `order-placed` message starts it, a payment step approves or rejects the order, an `order-confirmed` or `order-rejected` message is published after the engine transaction committed, and for a confirmed order a satisfaction survey message is scheduled with delayed delivery.

## Process model

![Order process](src/main/resources/bpmn/order-process.png)

`src/main/resources/bpmn/order-process.bpmn` (open it in bpmn.io or Cockpit): Order placed, Charge payment, gateway "Payment approved?", then Publish order-confirmed, Schedule satisfaction survey and Order confirmed, or Publish order-rejected and Order rejected.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/pulsar                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton), Pulsar 6650 (HTTP admin on 8081)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Place an order and watch the result:

```bash
docker compose -f example/compose.yaml exec pulsar bin/pulsar-client produce order-placed -k o-1 \
  -m '{"orderId":"o-1","amount":250,"customer":"alice"}'
docker compose -f example/compose.yaml exec pulsar bin/pulsar-client consume order-confirmed -s watch -n 1 -p Earliest
```

An amount above 1000 is rejected and ends in `order-rejected`; a message that is not JSON ends in `order-placed-dlt`. The survey message goes to `order-survey` and is invisible to shared subscriptions for a week (`surveyDelayMs` in `application.yaml`).

## What to look at

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.pulsar` | broker and the `orders` subscription: shared, with dead-lettering and at most five deliveries (the default is ten) |
| `order-process.bpmn`, `Task_PublishConfirmed` / `Task_PublishRejected` | the `pulsar-produce` connector, keyed by the business key |
| `order-process.bpmn`, `Task_ScheduleSurvey` | delayed delivery with `deliverAfterMs` |
| `PaymentService` | the payment step and the event payload |

## Test it

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers (PostgreSQL, Pulsar) integration test, Docker required
```
