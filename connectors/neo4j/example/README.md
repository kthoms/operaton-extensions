# Neo4j connector - example

A payment arrives for a customer. The process records the payment in a Neo4j graph (customer, payment, merchant),
counts the customer's payments, looks for paths from the customer to a flagged customer through a shared device, and
holds the payment for review or approves it, using `neo4j-write`, `neo4j-value` and `neo4j-query`. The engine's own
data lives in PostgreSQL, the graph in Neo4j. The write steps are safe to run again (see "Retry safety").

## What it shows

- `neo4j-write` with `MERGE` to record the payment under its id, with Cypher parameters from process variables
- `neo4j-value` to read a single count
- `neo4j-query` with a path pattern: the result rows hold the flagged customer's id and the path as a map of nodes and
  relationships, limited by `maxRows`
- the connection configured with `operaton.extensions.connector.neo4j.connections.default.*`
- an injection attempt in the customer id is only a parameter value: it creates a customer node with a strange id

## Process model

![Payment fraud check](src/main/resources/bpmn/payment-check.png)

Source: [`src/main/resources/bpmn/payment-check.bpmn`](src/main/resources/bpmn/payment-check.bpmn) (open it in bpmn.io
or the Operaton Modeler). Payment received, *Record payment (once per payment id)*, *Count the customer's payments*,
*Find links to flagged customers*, gateway *Suspicious?* (more than 3 payments, or a link to a flagged customer: *Mark
payment held*, Payment held for review; otherwise *Mark payment approved*, Payment approved).

## Prerequisites

- JDK 21
- Docker (Compose), for PostgreSQL and Neo4j

## Run it

```bash
cd connectors/neo4j                                   # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL (engine) and Neo4j (graph)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; seed users alice / alice and bob / bob)
# Neo4j Browser: http://localhost:7474 (neo4j / example-password)
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit
uses the demo user and any REST API is unauthenticated. Set `SERVER_ADDRESS` only on a machine nobody else can reach.

Credentials (throwaway, local only): PostgreSQL `operaton` / `operaton` on port 5432, Neo4j `neo4j` / `example-password`
on port 7687. The application seeds the graph at startup with `MERGE` statements (running it again changes nothing):
customer `C-666` is flagged and shares device `D-1` with `C-2`; `C-1` shares nothing; `C-3` has four earlier payments.

## Walkthrough

Start the process `payment-check` with the variables `paymentId` (string, unique per payment), `customerId` (string),
`merchantId` (string) and `amountCents` (long).

- `C-1`: ends in "Payment approved"; `MATCH (p:Payment {id: ...}) RETURN p` shows status `APPROVED`.
- `C-2`: shares a device with the flagged `C-666`: ends in "Payment held for review".
- `C-3`: more than three payments: ends in "Payment held for review".

## Retry safety

The connector's Neo4j writes are not part of the engine transaction. If a later step fails, the engine rolls back and
the job is retried, but what Neo4j already stored stays. Every write here tolerates being run again with the same
inputs: the payment, its relationships and the status are written with `MERGE` and `SET`, where `CREATE` would store a
duplicate. The payment id must be unique per payment and is supplied by the caller; a missing `paymentId` makes the start of the
process fail with a `ProcessEngineException` (the expression `${paymentId}` cannot be resolved, so nothing is sent to
Neo4j): there is no process instance, no incident and no change in the graph.

## How it works

- The five service tasks in `payment-check.bpmn`; the Cypher text is literal, data goes through parameters.
- Connection: `src/main/resources/application.yaml`; the engine database is `spring.datasource`.
- The connector registers through the starter's auto-configuration. `ExampleApplication` only seeds users and the graph.

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's Testcontainers integration tests, Docker required
```
