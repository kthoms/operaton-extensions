# Payments connector — example

A webshop collects payments through Mollie: an order process creates the payment and waits for Mollie's notification, the warehouse ships a paid order, and a failed payment ends the order. A second process refunds an order and hands a refund Mollie rejects to the finance team. Adyen and PayPal work the same way with a different connection; only the connection name in the model and the configuration change.

## What it shows

- Creating a payment from a service task with the delegate bean `paymentsCreateDelegate`, keeping the provider's payment id and the checkout URL as process variables, with `asyncAfter` so that a later failure never creates the payment again.
- Handing the checkout link to the customer: `Send checkout link to the customer` runs a delegate bean (`checkoutLinkMail`) that logs the mail it would send with `paymentCheckoutUrl`; a real shop sends a mail or shows the link on its confirmation page there.
- Waiting for the customer's payment at a message event correlated by the merchant reference (`paymentReference`), with a 30-minute timer that cancels the open payment at Mollie (`payments-cancel`; if Mollie refuses because the payment was paid meanwhile, the process checks the payment and ships), and looping back to the wait while the payment is not paid yet.
- Verifying a notification: Mollie's webhook carries only the payment id, so the connector fetches the payment with your key; the process then reads the payment again with `payments-status` before it ships anything.
- A failed payment leaving through a boundary error event that catches `PAYMENT_FAILED` only (`bpmnErrorOn`, with `errorRef`), a canceled, expired or already refunded one routed by the `Paid?` gateway, and a refund the provider rejects (`PAYMENT_REJECTED`) becoming a task for the finance team.

## Process model

![Order payment](src/main/resources/bpmn/order-payment.png)

`Create payment` (`paymentsCreateDelegate`, asynchronous after) creates the Mollie payment for `orderId`, `amount` and `currency`. `Send checkout link to the customer` hands `paymentCheckoutUrl` to the customer (in the example: a log line, see [`CheckoutLinkMail`](src/main/java/io/github/kthoms/operaton/connector/payments/example/CheckoutLinkMail.java)). The event-based gateway `Await payment` waits for `Payment notified` (flow `notified`, the message `payments-notification`) or `No payment within 30 minutes` (flow `30 minutes`, timer `PT30M`). After the timer, `Cancel open payment` (`paymentsCancelDelegate`) cancels the payment at Mollie and the process ends at `Payment timed out`; when Mollie refuses the cancel (HTTP 422, the payment was paid in the meantime) the BPMN error `PAYMENT_REJECTED` leaves through the boundary event `Cancel refused` into `Check payment`, which then ships a paid order. `Check payment` (asynchronous before, so the work after the notification runs in a job and not inside Mollie's webhook request) reads the payment and raises the BPMN error `PAYMENT_FAILED` for a `FAILED` payment (`bpmnErrorOn`), which the boundary event `Payment failed` (it catches exactly that error code) turns into `Order cancelled`. `Paid?` goes to the user task `Ship order` (group `warehouse`) when the status is `PAID`, to `Order cancelled` when it is `CANCELED` or `EXPIRED`, otherwise back to the wait.

![Order refund](src/main/resources/bpmn/order-refund.png)

`Refund payment` (`paymentsRefundDelegate`) refunds an amount of the payment; the BPMN error `PAYMENT_REJECTED` (Mollie answers HTTP 422, for example for an amount above the refundable amount) goes to the user task `Refund manually` (group `finance`).

## Prerequisites

JDK 21 and Docker.

## Run it

```bash
cd connectors/payments                                # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, WireMock playing the Mollie API on 8090
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; warehouse: alice / alice; finance: bob / bob)
```

The application listens on `127.0.0.1` only (`server.address`), so Cockpit with `demo / demo` is not reachable from the network. Set `SERVER_ADDRESS` (for example `0.0.0.0`) only on a machine nobody else can reach. The throwaway credentials are `operaton/operaton` (PostgreSQL) and, in `application.yaml`, the Mollie test key `test_demoKeyOnlySentToTheWireMockStandIn`, which is only ever sent to the WireMock stand-in (`test-base-url` points there; the connector accepts only loopback addresses for it).

To use your own Mollie **test** account instead, remove `test-base-url` from `application.yaml`, set `MOLLIE_API_KEY` to your test API key (`test_...`) and set `PAYMENTS_NOTIFICATION_URL` to a public URL that reaches `/operaton-payments/notifications/mollie` of this application (a tunnel on the same host); Mollie then calls it when you pay on the checkout page. Order ids must be letters and digits when WireMock plays Mollie (the stand-in derives the payment id `tr_<orderId>` from it).

## Walkthrough

Happy path: start the process `Order payment` in Tasklist, or call `OrderPayments.place("O1001", "49.90", "EUR")`, with the variables `orderId`, `amount` and `currency`. The payment goes to WireMock (see `http://localhost:8090/__admin/requests`) and the process waits. Play Mollie's notification, which is the form `id=<payment id>`:

```bash
curl -i -X POST http://localhost:8080/operaton-payments/notifications/mollie \
  -H 'Content-Type: application/x-www-form-urlencoded' --data 'id=tr_O1001'
```

The answer is `200`; the connector fetches `tr_O1001` from the stand-in (status `paid`), the process continues, reads the payment again and creates the task `Ship order` for the warehouse (alice). Complete it and the process ends at `Order shipped`. Start `Order refund` with `paymentId` `tr_O1001`, `refundReference`, `amount` `10.00` and `currency` `EUR`, or call `OrderPayments.refund`.

Error paths: an order id that contains `FAIL` (`OFAIL1`) is reported `failed` by the stand-in ([`mollie-get-payment-failed.json`](wiremock/mappings/mollie-get-payment-failed.json)); the notification makes `Check payment` throw `PAYMENT_FAILED`, which ends the order at `Order cancelled`. A payment nobody pays: the timer is due after 30 minutes (in Cockpit run the timer job at once); the process calls `DELETE /v2/payments/<id>` ([`mollie-cancel-payment.json`](wiremock/mappings/mollie-cancel-payment.json)) and ends at `Payment timed out`; an order id that contains `PAID` (`OPAID1`) is answered `422` to that cancel ([`mollie-cancel-payment-already-paid.json`](wiremock/mappings/mollie-cancel-payment-already-paid.json)), so `Check payment` reads it paid and the warehouse task `Ship order` is created. A refund of `999.00` is answered `422` ([`mollie-refund-too-high.json`](wiremock/mappings/mollie-refund-too-high.json)): the error `PAYMENT_REJECTED` creates the task `Refund manually` for the finance team. A notification for an order nobody waits for is answered `200` and logged; one that is not a Mollie notification is answered `400`; an unknown connection name `404`.

## How it works

- [`order-payment.bpmn`](src/main/resources/bpmn/order-payment.bpmn) and [`order-refund.bpmn`](src/main/resources/bpmn/order-refund.bpmn): the service tasks use the delegate beans `paymentsCreateDelegate`, `paymentsStatusDelegate`, `paymentsCancelDelegate` and `paymentsRefundDelegate` with their parameters as input parameters; the delegate writes `paymentId`, `paymentReference` (the correlation variable), `paymentCheckoutUrl` and `paymentStatus`.
- [`application.yaml`](src/main/resources/application.yaml): the connection `mollie`, the return-URL allow-list and the notification switch under `operaton.extensions.connector.payments`.
- [`OrderPayments`](src/main/java/io/github/kthoms/operaton/connector/payments/example/OrderPayments.java) starts the processes; [`DemoUsers`](src/main/java/io/github/kthoms/operaton/connector/payments/example/DemoUsers.java) creates the warehouse and finance users.
- [`wiremock/mappings`](wiremock/mappings): the Mollie stand-in the compose file mounts, with response templating: create, read (paid, failed and, for an order id with `CANC`, canceled), cancel (accepted, and refused for an order id with `PAID`), refund (accepted and too high).

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and the example's Testcontainers PostgreSQL test; Docker required
```

[`OrderPaymentIT`](src/test/java/io/github/kthoms/operaton/connector/payments/example/OrderPaymentIT.java) runs the paid order with its refund, the failed payment, the unpaid order canceled when the timer fires (and the one paid meanwhile), the rejected refund and the notification edge cases end to end against PostgreSQL, with the WireMock Mollie API loading the mappings of this folder, and delivers Mollie's notifications to the running application over HTTP.
