# Stripe connector - example

A webshop creates a Stripe customer and a payment intent for every order, waits until the payment is confirmed, lets an employee check the order, and refunds the payment on request. A request that Stripe rejects ends the order as rejected instead of raising an incident.

## Process model

![Order payment](src/main/resources/bpmn/order-payment.png)

The start form takes the order. "Create customer" and "Create payment intent" are connector tasks (`stripe-customer-create`, `stripe-payment-intent-create`), both `asyncBefore` so that a retried job sends the same idempotency key; the payment task selects `INVALID_REQUEST` in `bpmnErrorOn`, which the boundary event `STRIPE_INVALID_REQUEST` catches. "Payment confirmed" waits for the message `payment-succeeded`; in production the [webhook connector](../../webhook/README.md) correlates it from Stripe's `payment_intent.succeeded` event. "Refund payment" is the `refundCreateDelegate` bean.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper. The compose file starts PostgreSQL (`operaton`/`operaton`) and stripe-mock on `http://localhost:12111`, which accepts any test key and answers with fixtures:

```bash
cd connectors/stripe
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

To use Stripe's test mode instead, skip the `stripe` service and set `STRIPE_API_KEY=sk_test_...` and `STRIPE_BASE_URL=https://api.stripe.com`.

## Walkthrough

1. In Tasklist start "Order payment" with the defaults. After a few seconds the instance waits at "Payment confirmed"; in Cockpit it has the variables `customerId` (`cus_...`), `paymentIntentId` (`pi_...`) and `paymentStatus`.
2. Correlate the payment the way the webhook connector would; the example includes the REST API for this, without authentication, as fits a local demo:

   ```bash
   curl -s -X POST http://localhost:8080/engine-rest/message -H 'Content-Type: application/json' \
     -d '{"messageName":"payment-succeeded","processInstanceId":"<id>"}'
   ```
3. Complete "Check order". Without the refund box the order ends as "Order paid"; with it, "Refund payment" runs and the order ends as "Order refunded" with `refundId` (`re_...`) and `refundStatus`.
4. Error path: start an order with the capture method `later`. Stripe answers 400 `invalid_request_error`; the instance ends as "Order rejected", and `paymentError` holds the message with the `Request-Id` and the idempotency key.

## How it works

- `src/main/resources/bpmn/order-payment.bpmn`: connector tasks, the boundary error, the delegate bean.
- `src/main/resources/application.yaml`: the `shop` account under `operaton.extensions.connector.stripe`.
- `OrderPaymentApplication`: the Spring Boot application; accounts, plugin and delegates come from the starter.

## Run the tests

```bash
./mvnw verify   # from connectors/stripe: the extension's tests and OrderPaymentIT, Docker required
```
