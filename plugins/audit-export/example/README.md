# Audit Export Plugin — example

A manager approves expense claims in Operaton, and the security team's SIEM receives who did what: every task action and every authorization change in the engine arrives at an HTTP collector as JSON, once the transaction has committed, even when the collector is down for a while.

## What it shows

* The Spring Boot starter exporting the user operation log (`sink: http`, `format: json`) with a durable cursor.
* An authorization change (`Authorization` / `Create` by `demo`) next to business operations (`Task` / `Complete` by `bob`).
* An outage of the collector: the cursor stays where it was, the same events are sent again when the collector is back, and the accepted requests contain each event once.

## Process model

![Expense claim process](src/main/resources/bpmn/expense-claim.png)

`alice` submits a claim; a member of the group `managers` (`bob`) approves or rejects it in the user task *Approve expense claim*; the gateway routes on the process variable `approved`. Every claim, assignment and completion is a row of the operation log, and the export sends those rows.

## Prerequisites

JDK 21 and Docker.

## Run it

```bash
cd plugins/audit-export                               # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, the SIEM stand-in (WireMock) on 8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo); users alice/alice and bob/bob are created at startup
```

The compose file starts PostgreSQL (user, password and database `operaton`) and a WireMock container that plays the SIEM's
HTTP collector: it accepts `POST /siem/events` and records every request.

## Walkthrough

1. Open Tasklist as `alice` and start the process *Expense claim*, then sign in as `bob`, claim and complete *Approve
   expense claim* (set `approved` to `true`). In Cockpit's administration, give `alice` an authorization.
2. Within `poll-interval` (5 s, after the 2 s `commit-lag`) look at what the collector received:
   `http://localhost:8089/__admin/requests`. The request bodies are JSON arrays; each element has an `id` (the dedupe
   key), `userId`, `entityType`, `operationType` and the ids of the process instance and task.
3. Error path: stop the collector (`docker compose -f example/compose.yaml stop siem`), approve another claim, and watch the application log:
   `audit-export: export cycle 1 failed, retrying in … ms`, with growing delays. Start it again
   (`docker compose -f example/compose.yaml start siem`): the missed events arrive in the next request, and the cursor
   (`select * from act_ge_property where name_ like 'audit-export%'`) moves on.

## How it works

* [`application.yaml`](src/main/resources/application.yaml): the plugin's properties (`sink`, `format`, `http.url`, poll interval and commit lag) and `history-level: full`, which the operation log needs.
* [`expense-claim.bpmn`](src/main/resources/bpmn/expense-claim.bpmn): the process; it contains nothing about the export.
* [`SeedUsers`](src/main/java/io/github/kthoms/operaton/plugin/auditexport/example/SeedUsers.java): `alice`, `bob` and the group `managers`.
* [`wiremock/mappings/siem-ingest.json`](wiremock/mappings/siem-ingest.json): the collector's stub.

## Test it

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers integration test (PostgreSQL and WireMock), Docker required
```

[`ExpenseClaimAuditExportIT`](src/test/java/io/github/kthoms/operaton/plugin/auditexport/example/ExpenseClaimAuditExportIT.java)
runs the process end to end, grants an authorization, and asserts the events at the collector; its second test makes the
collector answer 503, waits until the events were refused, restores it, and asserts that they arrive and that no event
id appears twice among the accepted requests.
