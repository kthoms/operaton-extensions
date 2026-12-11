# Scenario Testing — example

An order fulfilment process tested with scenarios: stock is reserved, high-value orders need a review by sales, payment is an external task, and the shipment confirmation competes with a three-day timeout.

## What it shows

- Scenarios that say how the process waits ("when the process is at *Review order*, approve it") and then assert the path taken, on the Spring Boot engine and PostgreSQL.
- Deferred actions and the simulated clock: the shipment is confirmed six hours later, an unshipped order is cancelled after exactly three days, and nothing waits in real time.
- A call activity run with its own sub-scenario (*Notify customer*).
- A wait state without an action: the scenario fails and names the activity.

## Process model

![Order fulfilment](src/main/resources/bpmn/order-fulfilment.png)

[`bpmn/order-fulfilment.bpmn`](src/main/resources/bpmn/order-fulfilment.bpmn): Order received, *Reserve stock* (Java delegate) and a gateway *Stock available?* (no: Order rejected), *Review order* (user task for group `sales`, only when the amount is above 1000; a declined order goes to *Cancel order and release stock*), *Charge payment* (external task `charge-payment`), an event-based gateway *Shipment confirmed or 3 days passed?* with the message *Shipment confirmed* (`shipment-confirmed`) or the timer *No shipment in 3 days* (`P3D`), *Notify customer* (call activity of `customer-notification`) and *Cancel order and release stock*. Open it in bpmn.io or Cockpit.

![Customer notification](src/main/resources/bpmn/customer-notification.png)

[`bpmn/customer-notification.bpmn`](src/main/resources/bpmn/customer-notification.bpmn), the called process: Notification requested, *Send confirmation email* (external task `send-confirmation-email`), Customer notified.

## Prerequisites

JDK 21, Docker (Compose).

## Run it

```bash
cd plugins/scenario-testing                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL :5432 (operaton / operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Start `order-fulfilment` in Tasklist (*Start process*) with the variables `sku` (`laptop` or `monitor`), `quantity` and `amount`. The review task is offered to the group `sales`; `demo` is an administrator, so it finds the task under the *All tasks* filter. The application has no other users.

## Walkthrough

Happy path: a monitor order of 300 skips the review, the payment external task `charge-payment` is completed by a worker (in the tests: by the scenario), the shipment confirmation ends the wait, the customer is notified and the order is completed.

Error and edge paths: a laptop order of 9 units is rejected for stock without any wait state; an order above 1000 waits for the review and is cancelled with the stock released when it is declined; an order that nobody ships is cancelled after three days; an unknown article (`toaster`) fails with `unknown article 'toaster'` instead of being rejected for stock; a wait state the scenario does not know fails with `waits at an unexpected ...`.

## How it works

- `OrderFulfilmentScenarioIT`: one test per path; each stubs the wait states it passes (`when(order.waitsAtUserTask("reviewOrder")).thenReturn(...)`) and asserts the activities with `verify`/`inOrder` and the effect on the stock. The job executor is off (`operaton.bpm.job-execution.enabled=false`) because the runner fires timers itself on the simulated clock.
- `ReserveStockDelegate`, `CancelOrderDelegate`, `StockService`: the delegates and the in-memory warehouse the scenarios assert against.
- `OrderFulfilmentApplication`: the Spring Boot entry point.

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify          # the scenarios, PostgreSQL via Testcontainers, Docker required
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.
