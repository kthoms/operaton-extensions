# Stripe Billing connector - example

A SaaS company bills customers through Stripe subscriptions: it creates a subscription with a trial, changes the seats with proration, and cancels it at the end of the paid period or at once; separately, its shop captures an authorized payment when an order ships, or releases the authorization when it cannot be delivered. A request that Stripe rejects ends the process in a rejected state instead of raising an incident.

## What it shows

Subscriptions (create with price items, trial and metadata; update an item's quantity with a proration behaviour; cancel at period end; cancel now), payment intent capture (full or partial) and cancel, the job-derived idempotency keys, and the BPMN error `STRIPE_INVALID_REQUEST`. Payouts are covered by the extension's tests and README only, the scenario has no finance process.

## Process model

![Subscription lifecycle](src/main/resources/bpmn/subscription-lifecycle.png)

"Create subscription", "Change seats" and "Cancel at period end" are connector tasks (`stripe-billing-subscription-create`, `-update`, `-cancel-at-period-end`), all `asyncBefore` so that a retried job sends the same idempotency key; "Create subscription" selects `INVALID_REQUEST` in `bpmnErrorOn`, which the boundary event `STRIPE_INVALID_REQUEST` catches. "Cancel subscription now" is the `subscriptionCancelDelegate` bean (a DELETE, no key). "Review subscription" is a user task: type `keep`, `changeSeats` (with the new number of seats), `cancelAtPeriodEnd` or `cancelNow` as the decision.

![Order shipment](src/main/resources/bpmn/order-shipment.png)

"Capture payment" is the connector `stripe-billing-payment-intent-capture` (the amount to capture is optional: empty captures everything), whose card and invalid-request failures are caught by boundary errors; "Release payment" is the `paymentIntentCancelDelegate` bean.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper. The compose file starts PostgreSQL (`operaton`/`operaton`) and stripe-mock on `http://localhost:12111`, which accepts any test key and answers with fixtures:

```bash
cd connectors/stripe-billing
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080/operaton/app/ (demo / demo)
```

The credentials in this example are throwaway values for stripe-mock and the local compose database, not secrets: the Stripe API key defaults to `sk_test_exampleonly123` (`STRIPE_API_KEY`), and the engine's web login is `demo` / `demo`. Never reuse them, and set a real `STRIPE_API_KEY` from your environment for anything but stripe-mock.

To use Stripe's test mode instead, skip the `stripe` service and set `STRIPE_API_KEY=sk_test_...` and `STRIPE_BASE_URL=https://api.stripe.com`; the customer, price and payment intent ids of the start forms must then exist in your test account.

## Walkthrough

1. In Tasklist start "Subscription lifecycle" with the defaults. After a few seconds the instance waits at "Review subscription"; in Cockpit it has `subscriptionId` (`sub_...`), `subscriptionStatus` and `itemId` (`si_...`, read from the answer by the bean `subscriptionItems`).
2. Complete the task with `changeSeats` and `newQuantity` 8: "Change seats" sends the new quantity with `create_prorations`, and the review task comes back with `quantity` 8.
3. Complete it with `cancelAtPeriodEnd`: the instance ends as "Cancellation scheduled". With `cancelNow` it ends as "Subscription cancelled" and `cancelledId` / `cancelledStatus` hold the answer; with `keep` it ends as "Subscription active".
4. Error path: start a subscription with the trial end `tomorrow` (neither `now` nor a Unix timestamp). Stripe answers 400 `invalid_request_error`; the instance ends as "Subscription rejected", and `subscriptionError` holds the message with the request id (`request req_…`) and the idempotency key.
5. Start "Order shipment" with the defaults and complete "Pack and ship order" with `shipped` ticked: "Capture payment" ends the instance as "Payment captured". Without the tick, "Release payment" runs and `releasedId` / `releasedStatus` hold the cancelled payment intent.

## How it works

- `src/main/resources/bpmn/subscription-lifecycle.bpmn`, `order-shipment.bpmn`: connector tasks, the boundary errors, the delegate beans.
- `src/main/resources/application.yaml`: the `shop` account under `operaton.extensions.connector.stripe-billing`.
- `SubscriptionItems`: the bean that reads the first subscription item's id from `responseJson` in an output mapping.
- `StripeBillingApplication`: the Spring Boot application; accounts, plugin and delegates come from the starter.

## Run the tests

```bash
./mvnw verify   # from connectors/stripe-billing: the extension's tests and StripeBillingIT, Docker required
```
