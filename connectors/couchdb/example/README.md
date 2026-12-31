# Apache CouchDB connector - example

A site inspector carries out a planned field inspection: the process registers the inspection as a CouchDB document,
the inspector records the findings, and the process closes the inspection with the revision it read. If the site office
changed the document in the meantime, CouchDB reports a revision conflict, the connector turns it into a BPMN error, and
the process reloads the document and asks the inspector to review the change before it closes the inspection again.
Finally a Mango query finds the other open inspections of the site. It uses `couchdb-put`, `couchdb-get` and
`couchdb-find`. The engine's own data lives in PostgreSQL, the inspections in CouchDB.

## What it shows

- `couchdb-put` without `rev` to create a document under a known id, and with `rev` to write a new revision of it
- `conflictErrorCode` on `couchdb-put`: a revision conflict becomes the BPMN error `INSPECTION_CHANGED`, caught by an
  error boundary event; `operaton:errorMessageVariable` keeps CouchDB's conflict message for the review
- `couchdb-get` to reload the current revision (`${rev}`) and fields of the document (`${result.note}`)
- `couchdb-find` with a Mango selector, `fields` and `limit`, its `count` used in a gateway
- `{"$param": "..."}` placeholders for every value that comes from the process
- the connection configured with `operaton.extensions.connector.couchdb.connections.default.*`

## Process model

![Field inspection](src/main/resources/bpmn/field-inspection.png)

Source: [`src/main/resources/bpmn/field-inspection.bpmn`](src/main/resources/bpmn/field-inspection.bpmn) (open it in
bpmn.io or the Operaton Modeler). Inspection planned, *Register inspection*, *Record findings* (user task),
*Close inspection* with the error boundary event *Changed by someone else* (*Reload inspection*, *Review the concurrent
change*, back to *Close inspection*), *Find open inspections of the site*, gateway *More open inspections at the site?*
(yes: Site still has open inspections; no: Site cleared).

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/couchdb
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL (engine) and CouchDB (inspections, database created by the health check)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Credentials (throwaway, for this demo only): PostgreSQL `operaton` / `operaton` on port 5432, CouchDB `admin` /
`couchdb` on port 5984 (Fauxton: http://localhost:5984/_utils). Both ports are bound to `127.0.0.1`.

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit
uses the demo user and any REST API is unauthenticated. Set `SERVER_ADDRESS` (for example `0.0.0.0`) only on a machine
nobody else can reach: the demo user and the REST API are then open to that network.

## Walkthrough

Start the process `field-inspection` in Tasklist ("Start process") with the string variables `inspectionId`
(`insp-1`), `site` (`Plant North`) and `inspector` (`demo`).

- `curl -u admin:couchdb localhost:5984/inspections/insp-1` shows the document with `"status": "OPEN"` and its `_rev`.
- Complete *Record findings* with a string variable `findings` and a boolean `passed`: the document now has
  `"status": "CLOSED"`, the findings and a `2-…` revision; the process ends in "Site cleared".
- Start a second inspection `insp-2`, and before completing its task change the document in Fauxton (add a field
  `note`). Completing *Record findings* now ends in the conflict: the process shows *Review the concurrent change*
  with the variables `conflictMessage`, `currentNote` and the reloaded `inspectionRev`. Complete it, and the inspection
  is closed with the current revision. The closing write replaces the whole document, so it carries the reloaded `note`
  forward (`currentNote`): the closed revision keeps the office's change, and a first close writes `"note": null`.
- Start two inspections for the same site and close one: it ends in "Site still has open inspections".

## Retry safety

The connector's CouchDB writes are not part of the engine transaction. If a later step fails, the job is retried and
what CouchDB already stored stays.

- *Register inspection* creates the document under the inspection id without a revision: a repeat after the write
  succeeded is a revision conflict (status 409, an incident), so an inspection is never registered twice.
- *Close inspection* writes the revision the process read: a repeat after the write succeeded is a conflict, which here
  leads to the review path, where the reloaded revision shows the inspection already closed.

## How it works

- Register, close, reload and find: the four service tasks in `field-inspection.bpmn`.
- Connection: `src/main/resources/application.yaml` (the password can be overridden with `COUCHDB_PASSWORD`); the
  engine database is `spring.datasource`.
- The connector registers through the starter's auto-configuration; no Java code is needed.
- The `inspections` database is created by the CouchDB health check in `compose.yaml` (and by the test); the connector
  does not create databases.

## Test it

```bash
./mvnw verify                 # from connectors/couchdb: the extension's tests and the example's Testcontainers integration tests, Docker required
```

`ExampleApplicationIT` runs the happy path, the open-inspections branch and the conflict path (a concurrent change made
directly in CouchDB) against PostgreSQL and CouchDB 3.5.1 containers.
