# Shopify connector — example

When a customer places an order, Shopify calls the shop's order fulfilment process through the `orders/create` webhook; the process checks that the call really comes from Shopify, books out the picked stock, tags the order for the warehouse and, once the parcel is packed, creates the fulfillment with the tracking number so that the customer is notified.

## What it shows

- the webhook endpoint (`OrderWebhookController`): the raw body as a byte array, the `X-Shopify-Hmac-Sha256` signature verified by the first task (`shopifyWebhookDelegate`, `bpmnErrorCodes=INVALID_WEBHOOK`) within the request, 401 for a forged call, 200 for an authentic one before any Shopify call ran
- at-least-once delivery: the `X-Shopify-Webhook-Id` is the business key, and a delivery Shopify repeats after a verified one starts no second fulfilment
- `shopify` connector operations `getOrder`, `adjustInventory`, `addTags` and `createFulfillment` in one process
- the order kept as a Spin JSON variable (`${S(orderJson)}`) and a sequential multi-instance task over the fulfillment order's lines (`order.jsonPath(…).elementList()`), one inventory adjustment per line with a stable idempotency key (`${execution.processInstanceId}-<line id>`), so a retried job cannot book out twice
- one job per Shopify task (`operaton:asyncBefore`): a failing task is retried on its own and never repeats an earlier one
- the opt-in BPMN error: `bpmnErrorCodes=USER_ERROR` on the fulfillment and a boundary event that hands a rejected fulfillment to a person
- throttling: a `THROTTLED` answer is waited out by the cost extension's numbers and retried inside the task
- the shop `store` in `application.yaml` (the fake Shopify of `compose.yaml` by default)
- the integration test: the whole process against PostgreSQL with a WireMock container standing in for Shopify (there is no Shopify emulator image; the stubs follow the Admin GraphQL API reference)

## Process model

![Order fulfilment](src/main/resources/bpmn/order-fulfilment.png)

`src/main/resources/bpmn/order-fulfilment.bpmn`: Order created webhook, Verify webhook signature (error boundary Not authentic leading to Webhook rejected), Read order, Book out picked stock (sequential multi-instance per fulfillment order line), Tag order as picked, Pack and ship parcel (user task with carrier and tracking number), Create fulfillment (error boundary Rejected by Shopify leading to Check fulfillment in Shopify admin), Order fulfilled. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker; `openssl` and `curl` to sign and send a test webhook.

## Run it

```bash
cd connectors/shopify                               # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait # PostgreSQL 5432, fake Shopify (WireMock) 8089
./mvnw install -Dmaven.test.skip                    # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Shopify is played by WireMock on http://localhost:8089 with throwaway credentials (token `demo-admin-api-token`, client secret `demo-client-secret`); PostgreSQL uses the throwaway database, user and password `operaton` (`compose.yaml`, `application.yaml`); the requests WireMock received are at http://localhost:8089/__admin/requests.

Send the sample webhook (`webhooks/orders-create.json`) signed as Shopify signs it:

```bash
cd example
BODY=webhooks/orders-create.json
HMAC=$(openssl dgst -sha256 -hmac demo-client-secret -binary "$BODY" | base64)
curl -i http://localhost:8080/webhooks/shopify/orders-create \
  -H 'Content-Type: application/json' \
  -H "X-Shopify-Hmac-Sha256: $HMAC" \
  -H 'X-Shopify-Shop-Domain: demo-shop.myshopify.com' \
  -H 'X-Shopify-Topic: orders/create' \
  -H "X-Shopify-Webhook-Id: $(uuidgen)" \
  --data-binary @"$BODY"
```

To use a real shop (a development store): create an app with the scopes `read_orders`, `write_orders`, `write_inventory` and `write_merchant_managed_fulfillment_orders`, subscribe it to `orders/create` with the address of this application (reachable over HTTPS, for example through a tunnel), and set `SHOPIFY_SHOP_DOMAIN`, `SHOPIFY_BASE_URL=https://<shop>.myshopify.com`, `SHOPIFY_ACCESS_TOKEN` and `SHOPIFY_WEBHOOK_SECRET` (the app's client secret). Set them together: `application.yaml` falls back to WireMock for each one separately, so a real token set alone would be sent to WireMock and kept in its request journal. Shopify already reduces the `available` quantity when an order is placed; in a real shop use the booking step for what your warehouse books separately (for example another `quantityName`), or remove it.

## Walkthrough

The compose stubs (`wiremock/mappings/`) play the happy path (steps 1 and 2). Steps 3 to 6 are what `OrderFulfilmentIT` reproduces with its own stubs.

1. Authentic webhook: the endpoint answers `200 accepted`. In jobs a moment later the order `#1001` is read, the stock of both fulfillment order lines is booked out (`-2` engine mugs, `-1` coaster at the order's location), and the order is tagged `picked`. A "Pack and ship parcel" task waits in Tasklist.
2. Complete the task with carrier and tracking number: the fulfillment is created for the whole fulfillment order with the tracking information and `notifyCustomer=true`; `fulfillmentId` is a process variable and the process ends in "Order fulfilled".
3. Forged webhook (wrong signature): the endpoint answers `401 rejected`, the process ends in "Webhook rejected", Shopify is never called.
4. The same webhook id again: the endpoint answers `200 duplicate` and starts nothing.
5. Throttled: Shopify answers `THROTTLED` for the order read; the task waits until the bucket has refilled enough, repeats the call and goes on.
6. Shopify rejects the fulfillment (a user error, for example an already closed fulfillment order): the BPMN error hands it to "Check fulfillment in Shopify admin". Any other error (for example `ACCESS_DENIED` for a missing scope) fails the task's job; the engine retries it (3 attempts, the engine default) and then raises an incident on that task, whose message names the operation and the error code, never order data. After fixing the cause, retry the job in Cockpit: the process continues from that task.

## How it works

- `order-fulfilment.bpmn`: the webhook delegate first and synchronous (no `asyncBefore`), so the endpoint knows the outcome; the connector tasks each in their own job; the order as Spin JSON (`${S(orderJson)}`) and the fulfillment order id picked from the connector's result map in the output mapping.
- `pom.xml`: the starter; Connect (`operaton-engine-plugin-connect`) runs the connector; Spin (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) stores the order as JSON.
- `application.yaml`: the shop `store`; domain, base URL, token and client secret come from the environment.
- `OrderWebhookController`: receives the webhook, deduplicates by webhook id, starts the process and answers 200 or 401.
- `wiremock/mappings/`: the fake Shopify of `compose.yaml` (order read, inventory adjustment, tags, fulfillment); `webhooks/orders-create.json`: a sample webhook body.

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's integration tests
# OrderFulfilmentIT: PostgreSQL and WireMock (as Shopify) via Testcontainers
```
