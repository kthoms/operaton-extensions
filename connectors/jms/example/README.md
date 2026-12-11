# JMS connector — example

Order intake from a legacy JMS queue: an order message starts the `order-intake` process, which asks a credit service over request/reply and publishes the order status to the topic `order.status` after the engine transaction committed.

## What it shows

- an inbound subscription that starts the process from the queue `legacy.orders` and takes business key and variables from the JSON message (`application.yaml`); a message that is not an order goes to `legacy.orders.dlq`;
- the `jms-request` connector asking the queue `credit.check` and waiting for the reply on a temporary queue, with a timeout (`order-intake.bpmn`, `Task_CheckCredit`). The task is `asyncBefore`, so the inbound message is committed without waiting for the credit service, and a request is sent by the job executor; a request is not recalled and a failed job is retried, which sends it again (the responder here is stateless; a real one deduplicates on the `correlationId`, which is the order number);
- the `jms-send` connector publishing the status to a topic after the commit, with `JMSType`, correlation id and message properties a subscriber can select on (`Task_PublishAccepted`, `Task_PublishDeclined`);
- that the application only defines a `ConnectionFactory` bean: the connector uses it as it is.

## Process model

![Order intake](src/main/resources/bpmn/order-intake.png)

`src/main/resources/bpmn/order-intake.bpmn`: Order received from legacy queue, *Check credit (request/reply)*, gateway *Credit approved?*; an approved order is published at once (*Publish status ACCEPTED*, Order accepted), a declined one is first reviewed by an order clerk in Tasklist (*Review declined order*, group `orderClerks`), then published (*Publish status DECLINED*, Order declined). Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/jms                                     # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton), Artemis 61616 and console 8161 (operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo); order clerks: alice / alice and bob / bob
```

Send an order with the Artemis console (http://localhost:8161, queue `legacy.orders`, "Send message") or the command line:

```bash
docker compose -f example/compose.yaml exec artemis /var/lib/artemis-instance/bin/artemis producer --user operaton --password operaton \
  --destination queue://legacy.orders --message-count 1 \
  --message '{"orderNumber":"A-1001","customer":"acme","total":250}'
```

Orders up to a total of 1000 are approved by the credit service (`CreditCheckResponder`), larger ones are declined: the task `Review declined order` appears in Tasklist for `alice` and `bob` (group `orderClerks`), completing it publishes the status DECLINED. Watch the topic `order.status` with a subscriber (for example `artemis consumer --destination topic://order.status`) before you send the order; a topic without subscribers drops the message.

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.jms` | the `legacy-orders` subscription |
| `LegacyBrokerConfiguration` | the `ConnectionFactory` bean (Artemis) |
| `order-intake.bpmn`, `Task_CheckCredit` | the `jms-request` connector |
| `order-intake.bpmn`, `Task_PublishAccepted` / `Task_PublishDeclined` | the `jms-send` connector |
| `CreditCheckResponder` | stands in for the credit service behind `credit.check` |
| `SeedUsers` | the order clerks `alice` and `bob` |
| `OrderService` | the request and status payloads |

## Test it

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; Testcontainers (PostgreSQL, Artemis) integration test, Docker required
```
