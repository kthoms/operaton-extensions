# Shopify connector — example

When a customer places an order, Shopify calls the shop's `orders/create` webhook; the endpoint checks that the call really comes from Shopify and starts the order fulfilment, which books out the picked stock, tags the order for the warehouse and, once the parcel is packed, creates the fulfillment with the tracking number so that the customer is notified.

## What it shows

- the webhook endpoint (`OrderWebhookController`): the body read up to 1 MiB (413 above), its `X-Shopify-Hmac-Sha256` signature checked with the connector's `verifyWebhook` operation (`ShopifyRegistry.execute`) before anything is stored, 401 for a forged or tampered call without starting a process instance, 200 for an authentic one before any Shopify call ran
- at-least-once delivery and replay: the business key is built from signed content (`orders/create:` plus the body's `admin_graphql_api_id`), not from the unsigned `X-Shopify-Webhook-Id`, so neither Shopify's retry nor a replay of a captured delivery with a new id starts a second fulfilment
- `shopify` connector operations `getOrder`, `adjustInventory`, `addTags` and `createFulfillment` in one process
- the order kept as a Spin JSON variable (`${S(orderJson)}`) and a sequential multi-instance task over the fulfillment order's lines (`order.jsonPath(…).elementList()`), one inventory adjustment per line with a stable idempotency key (`${execution.processInstanceId}-<line id>`), so a retried job cannot book out twice
- one job per Shopify task (`operaton:asyncBefore`): a failing task is retried on its own and never repeats an earlier one
- the opt-in BPMN error: `bpmnErrorCodes=USER_ERROR` on the fulfillment and a boundary event that hands a rejected fulfillment to a person
- throttling: a `THROTTLED` answer is waited out by the cost extension's numbers and retried inside the task
- the shop `store` in `application.yaml` (the fake Shopify of `compose.yaml` by default)
- the integration test: the whole process against PostgreSQL with a WireMock container standing in for Shopify (there is no Shopify emulator image; the stubs follow the Admin GraphQL API reference)

## Process model

![Order fulfilment](src/main/resources/bpmn/order-fulfilment.png)

`src/main/resources/bpmn/order-fulfilment.bpmn`: Authentic order webhook (started by the endpoint after the signature check), Read order, Book out picked stock (sequential multi-instance per fulfillment order line), Tag order as picked, Pack and ship parcel (user task with carrier and tracking number), Create fulfillment (error boundary Rejected by Shopify leading to Check fulfillment in Shopify admin), Order fulfilled. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker; `openssl` and `curl` to sign and send a test webhook.

## Run it

```bash
cd connectors/shopify                               # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait # PostgreSQL 5432, fake Shopify (WireMock) 8089
./mvnw install -Dmaven.test.skip                    # the extension's artifacts the example uses
SHOPIFY_WEBHOOK_SECRET=demo-client-secret ./mvnw -pl example spring-boot:run   # no default: required
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Shopify is played by WireMock on http://localhost:8089 with a throwaway token (`demo-admin-api-token`, accepted only by WireMock). The webhook secret has no default in `application.yaml`, so the application does not start without `SHOPIFY_WEBHOOK_SECRET`; any value works with the fake Shopify as long as the test webhook is signed with it; PostgreSQL uses the throwaway database, user and password `operaton` (`compose.yaml`, `application.yaml`); the requests WireMock received are at http://localhost:8089/__admin/requests.

Send the sample webhook (`webhooks/orders-create.json`) signed as Shopify signs it:

```bash
cd example
BODY=webhooks/orders-create.json
HMAC=$(openssl dgst -sha256 -hmac demo-client-secret -binary "$BODY" | base64)   # the SHOPIFY_WEBHOOK_SECRET
curl -i http://localhost:8080/webhooks/shopify/orders-create \
  -H 'Content-Type: application/json' \
  -H "X-Shopify-Hmac-Sha256: $HMAC" \
  -H 'X-Shopify-Shop-Domain: demo-shop.myshopify.com' \
  -H 'X-Shopify-Topic: orders/create' \
  -H "X-Shopify-Webhook-Id: $(uuidgen)" \
  --data-binary @"$BODY"
```

The other samples in `webhooks/` play the error paths of the walkthrough with the same command: `orders-create-throttled.json`, `orders-create-closed.json` and `orders-create-missing-scope.json`. Each order is fulfilled once: sending a sample again answers `duplicate` (restart WireMock and use a fresh database, or edit the order id, to replay it).

To use a real shop (a development store): create an app with the scopes `read_orders`, `write_orders`, `write_inventory` and `write_merchant_managed_fulfillment_orders`, subscribe it to `orders/create` with the address of this application (reachable over HTTPS, for example through a tunnel), and set `SHOPIFY_SHOP_DOMAIN`, `SHOPIFY_BASE_URL=https://<shop>.myshopify.com`, `SHOPIFY_ACCESS_TOKEN` and `SHOPIFY_WEBHOOK_SECRET` (the app's client secret). Set them together: `application.yaml` falls back to WireMock for each one separately, so a real token set alone would be sent to WireMock and kept in its request journal. Shopify already reduces the `available` quantity when an order is placed; in a real shop use the booking step for what your warehouse books separately (for example another `quantityName`), or remove it.

## Walkthrough

The stubs of `wiremock/mappings/` serve every path below, keyed by the order id of the sample webhook; `OrderFulfilmentIT` runs against the same files.

1. Authentic webhook (`orders-create.json`, order `#1001`): the endpoint answers `200 accepted`. In jobs a moment later the order is read, the stock of both fulfillment order lines is booked out (`-2` engine mugs, `-1` coaster at the order's location), and the order is tagged `picked`. A "Pack and ship parcel" task waits in Tasklist.
2. Complete the task with carrier and tracking number: the fulfillment is created for the whole fulfillment order with the tracking information and `notifyCustomer=true`; `fulfillmentId` is a process variable and the process ends in "Order fulfilled".
3. Forged or tampered webhook (wrong signature, or a body changed after signing): the endpoint answers `401 rejected`; no process instance is started, nothing is stored and Shopify is never called. A body over 1 MiB is answered with `413` before it is read in full.
4. The same order again, whether Shopify retries the delivery (same webhook id) or someone replays it with a new id: the endpoint answers `200 duplicate` and starts nothing, because the business key comes from the signed body.
5. Throttled (`orders-create-throttled.json`, order `#1002`): Shopify answers `THROTTLED` for the order read; the task waits until the bucket has refilled enough, repeats the call and goes on.
6. Rejected fulfillment (`orders-create-closed.json`, order `#1004`): after the parcel is packed, Shopify answers a user error (the fulfillment order is already closed); the BPMN error hands it to "Check fulfillment in Shopify admin".
7. Missing scope (`orders-create-missing-scope.json`, order `#1003`): tagging answers `ACCESS_DENIED`; the task's job fails, the engine retries it (3 attempts, the engine default) and then raises an incident on "Tag order as picked", whose message names the operation and the error code, never order data. The stock booked before is not booked again. After fixing the cause, retry the job in Cockpit: the process continues from that task.

## How it works

- `OrderWebhookController`: reads the body (at most 1 MiB), verifies it through the `ShopifyRegistry` bean of the starter (`verifyWebhook` with `failOnInvalid=false`), answers 401 for a forged call, derives the business key from the signed body, and under one lock checks for an earlier instance with that key and starts the process with the order's global id. The lock covers one application instance; several instances behind a load balancer need a shared unique constraint (for example a table keyed by the business key, written in the start transaction).
- `order-fulfilment.bpmn`: the connector tasks each in their own job (`asyncBefore`); the order as Spin JSON (`${S(orderJson)}`) and the fulfillment order id picked from the connector's result map in the output mapping.
- `pom.xml`: the starter; Connect (`operaton-engine-plugin-connect`) runs the connector; Spin (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) stores the order as JSON.
- `application.yaml`: the shop `store`; domain, base URL and token come from the environment with WireMock defaults, the webhook secret only from the environment.
- `wiremock/mappings/`: the fake Shopify of `compose.yaml` and of the IT (order reads, one throttled; inventory adjustment; tags, one without the scope; fulfillment, one rejected); `webhooks/`: the sample webhook bodies.

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's integration tests
# OrderFulfilmentIT: PostgreSQL and WireMock (as Shopify) via Testcontainers
```
