# Elasticsearch connector - example

A support ticket arrives for a customer: the process searches the open tickets of that customer for one with a similar
subject. If there is one, the new report is counted on it; if not, the ticket is stored and the open tickets are
counted by priority. It uses `elasticsearch-search`, `elasticsearch-update` and `elasticsearch-index`. The engine's own data
lives in PostgreSQL, the tickets in Elasticsearch.

## What it shows

- `ignoreUnavailable` on the first search: the `tickets` index does not exist before the first ticket is stored
- `elasticsearch-search` with a `bool` query (a `term` filter and a full-text `match` that needs two of the subject's words), a `sort`, `includeId` and
  `{"$param": "..."}` placeholders: a hostile subject is just text that matches nothing
- `elasticsearch-update` with a painless `script` on the id of a hit (`${similar[0]._id}`)
- `elasticsearch-index` with `createOnly`: a ticket id is stored once, a repeated or colliding id fails with status 409
  instead of replacing the ticket
- `elasticsearch-search` with `size: 0` and an `aggregations` terms bucket, mapped to process variables
- the connection configured with `operaton.extensions.connector.elasticsearch.connections.default.*`

## Process model

![Ticket intake](src/main/resources/bpmn/ticket-intake.png)

Source: [`src/main/resources/bpmn/ticket-intake.bpmn`](src/main/resources/bpmn/ticket-intake.bpmn) (open it in bpmn.io
or the Operaton Modeler). Ticket received, *Find similar open tickets*, gateway *Already reported?* (yes: *Count a
mention on the oldest ticket*, Merged into existing ticket; no: *Store ticket (once per ticket id)*, *Count open
tickets by priority*, Ticket created).

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/elasticsearch                              # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL (engine) and Elasticsearch (tickets)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Credentials (throwaway): PostgreSQL `operaton` / `operaton` on port 5432; Elasticsearch has its security plugin switched
off on port 9200, which is for this demo only.

## Walkthrough

Start the process `ticket-intake` in Tasklist ("Start process") with the string variables `ticketId`, `customerId`,
`subject`, `priority` and `createdAt` (an ISO-8601 timestamp, for example `2026-12-06T10:00:00Z`).

- `T-1`, `C-1`, "Printer on fire", `HIGH`: ends in "Ticket created"; `curl localhost:9200/tickets/_doc/T-1` shows it.
- `T-2`, `C-1`, "printer fire again": ends in "Merged into existing ticket"; `T-1` now has `mentions: 2` and `T-2` does not
  exist.
- `T-3`, `C-2`, "Printer on fire": another customer, so a new ticket.
- `T-1` again with any subject: fails with an incident, `version_conflict_engine_exception` (see "Retry safety").

## Retry safety

The connector's Elasticsearch writes are not part of the engine transaction. If a later step fails, the job is retried and
what Elasticsearch already stored stays.

- *Store ticket* writes under the ticket id with `createOnly`: a retry after the write succeeded fails with 409 instead of
  storing a second ticket, and the incident shows that the ticket exists.
- *Count a mention* runs a script that increments `mentions`, so a retry of that one step counts the report twice. The
  step is the last one of its branch, so only a failure of the call itself before it is acknowledged can repeat it.
  Where an exact count matters, compute it and write it with `elasticsearch-update` and a `document`.

## How it works

- Search, update, store and count: the four service tasks in `ticket-intake.bpmn`.
- Connection: `src/main/resources/application.yaml`; the engine database is `spring.datasource`. `refresh: wait_for`
  makes a stored ticket searchable when its task completes, so the next process instance sees it.
- The connector registers through the starter's auto-configuration; no Java code is needed.
- The first write creates the `tickets` index with dynamic mapping, which gives every text field a `.keyword` sibling
  for the exact `term` filters.

## Run the tests

```bash
./mvnw verify                        # from the extension's root: extension tests and the example's Testcontainers integration tests, Docker required
```
