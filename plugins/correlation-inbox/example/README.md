# Correlation Inbox — example

A shop starts an order process that waits for the payment provider's confirmation; the provider calls a webhook that can arrive before the order is confirmed, and the correlation inbox delivers the payment to the order anyway.

## What it shows

- The starter registers the plugin from `application.yaml`; the application only injects `CorrelationInbox`.
- A webhook (`PaymentWebhook`) that does not correlate but stores the confirmation with `submit(...)` and answers 202: the payment id is the idempotency id, so a repeated call is recognised.
- A message that arrives before the process waits for it: the first delivery attempts find no match and back off; once alice has confirmed the order the next attempt delivers the payment and the order moves on to bob.
- Error paths: an ambiguous payment (the same order id twice) goes to the dead state instead of being delivered to a guess, and an operator resolves it with `retry`; a payment for an order that never comes expires after its time to live.

## Process model

![Order fulfilment](src/main/resources/bpmn/order-fulfilment.png)

`src/main/resources/bpmn/order-fulfilment.bpmn`: Order placed, Confirm order (user task, alice), Payment received (message catch event `payment-received`), Ship order (user task, bob), Order shipped. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker (Compose).

## Run it

```bash
cd plugins/correlation-inbox                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait        # PostgreSQL :5432 (operaton / operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; alice / alice and bob / bob are seeded)
```

## Walkthrough

Happy path with an early payment:

```bash
curl -X POST localhost:8080/orders   -H 'Content-Type: application/json' -d '{"orderId":"order-1"}'
curl -X POST localhost:8080/payments -H 'Content-Type: application/json' \
     -d '{"paymentId":"pay-1","orderId":"order-1","amount":49.9}'
# {"entryId":"...","state":"PENDING","duplicate":false}
```

The payment is stored but the order does not wait for it yet (alice has not confirmed): watch the entry's `attempts` grow in the `OPR_CORRELATION_INBOX` table (`docker compose -f example/compose.yaml exec postgres psql -U operaton -c 'select state_, attempts_, next_attempt_at_ from opr_correlation_inbox'`). Log in to Tasklist as alice and complete "Confirm order": within a few seconds the payment is delivered (`DELIVERED`) and "Ship order" appears for bob with the variables `paymentId` and `amount`. Calling the webhook again with `pay-1` answers `"duplicate":true` and changes nothing.

Error path: place `order-2` twice and confirm both, then send its payment: the entry becomes `DEAD` with the reason `AMBIGUOUS` and neither order moves. Cancel one of the two instances in Cockpit and retry the entry with the operator endpoint (`curl -X POST localhost:8080/payments/inbox/<entryId>/retry`, the `entryId` is in the webhook's answer; it calls `CorrelationInbox.retry`): it is delivered to the remaining order. A payment for an order that never exists ends as `DEAD` / `EXPIRED` after its time to live (two days in the webhook).

## How it works

- `PaymentWebhook`: builds a `CorrelationRequest` (message `payment-received`, message id = payment id, correlation key `orderId`, the payment as variables, two days to live) and submits it; the answer is the entry's state.
- `PaymentWebhook.retry`: `POST /payments/inbox/{entryId}/retry`, the operator's way to give a dead entry a fresh start.
- `OrderService`: starts the process with the order id as variable, the key the payment correlates on.
- `SeedUsers`: creates alice and bob.
- `application.yaml`: the job executor looks for due jobs every half second (otherwise its idle backoff would delay a retry), and the inbox retries after 2 s, 4 s, ... up to one minute, at most 30 attempts (`operaton.extensions.plugin.correlation-inbox.*`).

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify          # Testcontainers (PostgreSQL), Docker required
```

`OrderFulfilmentIT` calls the webhook over HTTP against PostgreSQL with the real job executor: the early payment, a repeated webhook, the ambiguous payment with the operator's retry endpoint, and the expiring payment.
