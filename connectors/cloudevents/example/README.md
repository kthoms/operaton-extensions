# CloudEvents connector - order fulfilment example

A shop's fulfilment service receives an `order.placed` CloudEvent, reserves stock, waits for a `payment.received` CloudEvent for that order, and announces `order.shipped` (or `order.rejected` when the stock is short) as a CloudEvent to a notifications service.

## What it shows

- **Receiving**: one endpoint, `POST /operaton-cloudevents`, with a bearer token; two routes by event type: `order.placed` starts the process (business key = order id), `payment.received` correlates a message to the waiting instance by the event's `subject`;
- both content modes: the order arrives in binary mode (`ce-*` headers), the payment in structured mode (`application/cloudevents+json`);
- **idempotency**: a redelivered event id is acknowledged and starts nothing (the ids are kept in PostgreSQL);
- **sending**: a service task with the `cloudevents` delegate announces the outcome, structured, after the engine transaction committed; a boundary error event models "out of stock";
- the sender's view of failures: 403 for a wrong token, 404 for a payment that arrives before its order, and a notifications outage that is retried and logged but does not undo the fulfilment.

## Process model

![Order fulfillment](src/main/resources/bpmn/order-fulfillment.png)

`src/main/resources/bpmn/order-fulfillment.bpmn`: Order placed, Reserve stock (`StockService`; more than 100 items is the error `OUT_OF_STOCK`), Payment received (message catch event `payment_received`), Announce shipment (`cloudevents` delegate, `com.example.shop.order.shipped`), Order shipped; the boundary error leads to Announce rejection (`com.example.shop.order.rejected`) and Order rejected.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/cloudevents                             # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432 (operaton / operaton / operaton), notifications (WireMock) on 8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
# the token senders present has no default (a published one would let anyone send events); without it the
# application refuses to start. Generate one into example/.env (git-ignored) and load it
(umask 077; printf 'export CLOUDEVENTS_TOKEN=%s\n' "$(openssl rand -hex 32)" > example/.env)
. example/.env
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

## Walkthrough

Run the commands in a second terminal, also in `connectors/cloudevents`; `. example/.env` loads the token there too.
An order arrives (binary mode, with the token from `CLOUDEVENTS_TOKEN`):

```bash
. example/.env                                        # CLOUDEVENTS_TOKEN of the running application
curl -i -X POST localhost:8080/operaton-cloudevents \
  -H "Authorization: Bearer $CLOUDEVENTS_TOKEN" \
  -H 'ce-specversion: 1.0' -H 'ce-id: evt-1' -H 'ce-source: https://shop.example.com/storefront' \
  -H 'ce-type: com.example.shop.order.placed' -H 'ce-subject: ord-1001' \
  -H 'Content-Type: application/json' \
  -d '{"orderId":"ord-1001","customer":"Ada Lovelace","quantity":3}'
```

`202` with the process instance id. Sending the same command again answers `200` with `"status":"duplicate"` and starts nothing. The process waits for the payment (structured mode):

```bash
curl -i -X POST localhost:8080/operaton-cloudevents \
  -H "Authorization: Bearer $CLOUDEVENTS_TOKEN" \
  -H 'Content-Type: application/cloudevents+json' \
  -d '{"specversion":"1.0","id":"evt-2","source":"https://payments.example.com","type":"com.example.shop.payment.received","subject":"ord-1001","datacontenttype":"application/json","data":{"paymentId":"pay-77","amount":4900}}'
```

`200` with `"status":"correlated"`; the process ends and the notifications service has received the shipment announcement:

```bash
curl -s localhost:8089/__admin/requests | python3 -m json.tool | grep -A3 '"type"'
```

Error paths: a wrong token gives `403`, the payment before the order `404` (`no_correlation_target`, the payment service retries), an order with `"quantity":500` takes the boundary error and announces `order.rejected`. Stop the notifications service (`docker compose -f example/compose.yaml stop notifications`) and complete an order: the answer is still `200`, the process is finished, and the application log shows the undelivered event at `ERROR` after three attempts.

## How it works

- Targets, routes, token and the PostgreSQL idempotency store: `src/main/resources/application.yaml` (the token from `CLOUDEVENTS_TOKEN`, a demo default for local use only).
- Process: `order-fulfillment.bpmn`, delegates `stockService` (`StockService`) and `cloudevents` (from the starter).
- Test: `OrderFulfillmentIT` sends real CloudEvents over HTTP to the running application; WireMock is the notifications endpoint.

## Run the tests

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; Testcontainers PostgreSQL, Docker required
```
