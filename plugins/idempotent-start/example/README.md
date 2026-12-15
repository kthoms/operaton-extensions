# Idempotent Start — example

A shop posts its orders to an order intake service, which starts one order process per order number; when the shop retries a post that timed out, or posts the same order twice at once, the idempotent start plugin refuses the second start and the service answers 409 Conflict with the order that already exists.

## What it shows

- The starter registers the plugin from `application.yaml`: the rule guards the process `order-intake` in `reject` mode with a finished window of 24 hours.
- `OrderController` starts the process with the order number as business key and answers 201; it maps the plugin's `DuplicateProcessInstanceException` to 409 with the existing process instance.
- A retry of an order that is still in review is a conflict with the running order process.
- The same order posted by several clients at the same moment starts exactly one order process: the uniqueness is a primary key in the engine database, not a check before the start.
- Error paths: an order posted again within 24 hours after it was accepted is still a conflict (`existingEnded: true`); an order without a number is refused with 400 before anything starts (a start without business key would not be guarded).

## Process model

![Order intake](src/main/resources/bpmn/order-intake.png)

`src/main/resources/bpmn/order-intake.bpmn`: Order received, Review order (user task for alice or bob), Order accepted. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker (Compose).

## Run it

```bash
cd plugins/idempotent-start                              # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL :5432 (operaton / operaton, throwaway credentials)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; alice / alice and bob / bob are seeded, throwaway passwords)
```

## Walkthrough

Happy path and a retry:

```bash
curl -i -X POST localhost:8080/orders -H 'Content-Type: application/json' \
     -d '{"orderNumber":"SO-1001","customer":"ACME Corp","amount":149.9}'
# 201 {"orderNumber":"SO-1001","processInstanceId":"<id>"}
curl -i -X POST localhost:8080/orders -H 'Content-Type: application/json' \
     -d '{"orderNumber":"SO-1001","customer":"ACME Corp","amount":149.9}'
# 409 {"orderNumber":"SO-1001","existingProcessInstanceId":"<id>","existingEnded":false,"message":"Duplicate start of ..."}
```

Cockpit shows one "Order intake" instance with the business key `SO-1001`; the guard row is in the table `OPR_IDEMPOTENT_START` (`docker compose -f example/compose.yaml exec postgres psql -U operaton -c 'select * from opr_idempotent_start'`).

Error path after acceptance: log in to Tasklist as alice and complete "Review order". The instance ends and its guard row is deleted, but the rule's finished window of 24 hours still counts it: posting `SO-1001` again answers 409 with `"existingEnded":true`. Posting `{"customer":"ACME Corp","amount":10}` without an order number answers 400 and starts nothing.

## How it works

- `application.yaml`: `operaton.extensions.plugin.idempotent-start.rules[0]` with `pattern: order-intake`, `mode: reject`, `finished-window: PT24H`.
- `OrderController.receive`: `runtimeService.startProcessInstanceByKey("order-intake", orderNumber, variables)`; nothing in the controller checks for duplicates.
- `OrderController.duplicate`: the `@ExceptionHandler` for `DuplicateProcessInstanceException` that answers 409 with `getExistingProcessInstanceId()` (empty when a concurrent post won the race a moment earlier) and `isExistingEnded()`.
- `SeedUsers`: creates alice and bob.

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify          # Testcontainers (PostgreSQL), Docker required
```

`OrderIntakeIT` posts orders over HTTP against PostgreSQL: an order, its retry (409 with the running instance), its acceptance and a post after it (409, ended), eight concurrent posts of one new order (one 201, seven 409, one process instance), an order without number (400), and a duplicate start inside a surrounding Spring transaction, which rolls that transaction back.
