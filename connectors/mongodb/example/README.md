# MongoDB connector - example

An order arrives for a customer: the process looks the customer up in the business database, checks that the customer
is active and the order is within the credit limit, stores the order document (with its line items) and updates the
customer's statistics, using `mongodb-find`, `mongodb-update` and `mongodb-aggregate`. The engine's own data lives in
PostgreSQL, the business documents in MongoDB. The write steps are safe to run again (see "Retry safety").

## What it shows

- `mongodb-find` with `SINGLE_DOCUMENT` and `allowEmpty` (an unknown customer is a business outcome, not an incident)
- `mongodb-update` with `upsert` and `$setOnInsert` to store the order under a deterministic `_id` (the order number),
  built from process variables (a list of line items becomes an array)
- `mongodb-aggregate` with `$group` over `Decimal128` amounts, and `mongodb-update` with `$set` to write the result
  back: the statistics are recomputed, not incremented
- the connection configured with `operaton.extensions.connector.mongodb.connections.default.*`
- `{"$param": "name"}` placeholders: an injection attempt in the customer id is just an unknown customer

## Process model

![Order intake](src/main/resources/bpmn/order-intake.png)

Source: [`src/main/resources/bpmn/order-intake.bpmn`](src/main/resources/bpmn/order-intake.bpmn) (open it in bpmn.io
or the Operaton Modeler). The model has full diagram information, so Cockpit also shows it. Order received, *Look up
customer*, gateway *Customer known and active?* (no: Rejected: customer unknown or inactive), gateway *Within credit
limit?* (no: Rejected: credit limit exceeded), *Insert order (once per order number)*, *Summarise the customer's
orders*, *Set customer statistics*, Order placed.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/mongodb                                 # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL (engine) and MongoDB (business, seeded by initdb/01-business.js)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; seed users alice / alice and bob / bob)
```

Credentials (throwaway): PostgreSQL `operaton` / `operaton` on port 5432, MongoDB root user `operaton` / `operaton` on
port 27017.

## Walkthrough

Start the process `order-intake` in Tasklist ("Start process") with the variables `orderNumber` (string, the order's
`_id`), `customerId` (string), `orderTotal` and `items` (JSON, for example `[{"sku": "KB-1", "qty": 2}]`).

`orderTotal` must be a decimal (`java.math.BigDecimal`) to be stored as a `Decimal128`, as `ExampleApplicationIT` does.
A number entered in Tasklist is a `Double` and is stored as a BSON double, which loses the decimal exactness; start
the process from Java (`RuntimeService`) with a `BigDecimal` when amounts must be exact.

- `C-1000`, total up to 5000.00: ends in "Order placed"; `db.orders.find()` in the `business` database shows the
  document and the customer's `orderCount` and `totalOrdered` grew.
- `C-9999` (unknown) or `C-2000` (inactive): ends in "Rejected: customer unknown or inactive".
- `C-3000` with a total above 100.00: ends in "Rejected: credit limit exceeded".

## Retry safety

The connector's MongoDB writes are not part of the engine transaction. If a later step fails, the engine rolls back
and the job is retried (or you retry the incident), but what MongoDB already stored stays. So every write here
tolerates being run again with the same inputs:

- the order is written with `upsert` and `$setOnInsert` under `_id = orderNumber`: a second run finds the order and
  changes nothing, where a plain insert would store a duplicate;
- the customer statistics are recomputed from the orders with `$group` and written with `$set`, where `$inc` would
  count the order twice.

The order number must be unique per order and is supplied by the caller; a missing `orderNumber` fails the process
with an incident. Two orders of one customer finishing at the same moment recompute from the orders committed at that
time; the later write wins and the statistics converge once both orders are stored.

## How it works

- Lookup, store, summarise and update: the four service tasks in `order-intake.bpmn`.
- Connection: `src/main/resources/application.yaml`; the engine database is `spring.datasource`.
- The connector registers through the starter's auto-configuration; no Java code is needed.

## Run the tests

```bash
./mvnw verify                        # from the extension's root: extension tests and the example's Testcontainers integration tests, Docker required
```
