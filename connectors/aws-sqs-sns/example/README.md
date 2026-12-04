# AWS SQS and SNS connector — example

An order process driven by SQS and SNS: an `order-placed` message on an SQS queue starts it, a payment step approves or rejects the order, and an order event is published to the SNS topic `order-events` after the engine transaction committed; the topic fans it out to a notification queue and an audit queue.

## What it shows

- an inbound subscription that starts the process, taking business key and variables from the JSON message and deleting the message only after the process was started (`application.yaml`);
- the `sns-publish` connector publishing after commit, with a subject and a message attribute (`order-process.bpmn`);
- SNS to SQS fan-out: the notification queue has raw message delivery, the audit queue receives the SNS envelope (`localstack/init-aws.sh`);
- a message that is not an order going to the dead-letter queue `order-placed-dlq` with `x-dlq-*` attributes, while the queue's redrive policy bounds the retries of messages that fail in the engine.

## Process model

![Order process](src/main/resources/bpmn/order-process.png)

`src/main/resources/bpmn/order-process.bpmn` (open it in bpmn.io or Cockpit): Order placed, Charge payment, gateway "Payment approved?", then Publish order-confirmed event and Order confirmed, or Publish order-rejected event and Order rejected.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
chmod +x ../../../mvnw
docker compose up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton), LocalStack 4566 (test/test)
../../../mvnw spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Place an order and watch the result (the AWS CLI inside LocalStack is `awslocal`):

```bash
docker compose exec localstack awslocal sqs send-message \
  --queue-url http://localhost:4566/000000000000/order-placed \
  --message-body '{"orderId":"o-1","amount":250,"customer":"alice"}'
docker compose exec localstack awslocal sqs receive-message \
  --queue-url http://localhost:4566/000000000000/order-notifications --message-attribute-names All
```

An amount above 1000 is rejected and the event says `rejected`; a body that is not JSON ends in `order-placed-dlq`.

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.aws-sqs-sns` | the connection to LocalStack and the `orders` subscription |
| `order-process.bpmn`, `Task_PublishConfirmed` / `Task_PublishRejected` | the `sns-publish` connector |
| `PaymentService` | the payment step and the event payload |
| `localstack/init-aws.sh` | queues, redrive policy, topic and subscriptions |

## Test it

```bash
../../../mvnw verify          # Testcontainers (PostgreSQL, LocalStack) integration test, Docker required
```
