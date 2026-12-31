# Apache Solr — example

A document arrives in a records office: the process searches the Solr index for a document with the same file
checksum. A repeat is counted on the original and rejected; a new document has its metadata indexed, waits for an
approval, is marked approved, and the documents are counted by status. It uses `solr-query`, `solr-add` and
`solr-atomic-update`. The engine's own data lives in PostgreSQL, the document metadata in Solr.

## What it shows

- `solr-query` with the checksum bound as a request parameter (`{!term f=checksum_s v=$p_checksum}` with
  `parameters.p_checksum`): a hostile checksum is just a term that matches nothing
- `solr-atomic-update` with `inc` on the id of a hit (`${duplicates[0].id}`) and with `set` after the approval
- `solr-add` with a document built from process variables (text, an integer, an ISO-8601 date)
- `solr-query` with `rows: 0` and a facet field, mapped to a process variable (`${facets.status_s}`)
- `commit: soft` on the connection, so the next step and the next instance see what a step wrote
- the connection configured with `operaton.extensions.connector.solr.connections.default.*`

## Process model

![Document intake](src/main/resources/bpmn/document-intake.png)

Source: [`src/main/resources/bpmn/document-intake.bpmn`](src/main/resources/bpmn/document-intake.bpmn) (open it in
bpmn.io or the Operaton Modeler). Document received, *Search duplicates by checksum*, gateway *Already indexed?* (yes:
*Count the duplicate on the original*, Rejected as duplicate; no: *Index document metadata*, user task *Approve
document* for `demo`, *Mark approved*, *Count documents by status*, Document approved).

## Prerequisites

JDK 21 and Docker (Docker Compose for the demo, Testcontainers for the tests).

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/solr
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL (engine) and Solr (document metadata)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Credentials (throwaway): PostgreSQL `operaton` / `operaton` on port 5432, the web apps `demo` / `demo`. Solr runs
without authentication on `127.0.0.1:8983`, which is for this demo only; the compose file creates the collection
`documents` (the `_default` configset, schemaless).

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit
uses the demo user and any REST API is unauthenticated. Set `SERVER_ADDRESS` only on a machine nobody else can reach:
the demo user and the REST API are then open to that network.

## Walkthrough

Start the process `document-intake` in Tasklist ("Start process") with the variables `documentId`, `title`,
`checksum` (strings), `pages` (an integer) and `receivedAt` (an ISO-8601 timestamp string such as
`2026-12-30T08:15:00Z`).

- `DOC-1`, "Invoice 4711", `sha256:aa11`, `3`: the instance waits at *Approve document*;
  `curl 'localhost:8983/solr/documents/select?q=id:DOC-1'` shows the document with `status_s: received`. Complete the
  task: it ends in "Document approved", the document has `status_s: approved`, and the variable `statusCounts` is
  `{approved: 1}`.
- `DOC-2` with the same checksum `sha256:aa11`: ends at once in "Rejected as duplicate"; `DOC-1` now has
  `duplicates_i: 1`, and `DOC-2` is not in the index.
- `DOC-9` with the checksum `x" OR *:* OR "`: matches nothing and is indexed as a new document.
- `DOC-5` with `pages` = `many`: the start fails with `solr-add on collection 'documents' (connection 'default')
  failed with HTTP 400` (`pages_i` is an integer field); no instance and no document remain.

## Retry safety

Solr writes are not part of the engine transaction. If a later step fails, the job is retried and what Solr already
stored stays.

- *Index document metadata* writes under the document id: a repeat replaces the document with the same content.
- *Mark approved* sets a field: a repeat is harmless.
- *Count the duplicate* increments `duplicates_i`, so a retry of that one step counts twice. It is the last step of its
  branch, so only a failure of the call itself after Solr applied it can repeat it. Where an exact count matters, pass
  the stored `_version_` as `version`: a repeat then fails with 409 instead of counting again.

## How it works

- [`src/main/resources/bpmn/document-intake.bpmn`](src/main/resources/bpmn/document-intake.bpmn): the four connector
  tasks and their inputs and outputs.
- [`src/main/resources/application.yaml`](src/main/resources/application.yaml): the Solr connection (`base-url`,
  `collection`, `commit: soft`, `request-timeout`); the engine database is `spring.datasource`.
- No Java code uses the extension: the starter registers the connector through its auto-configuration, and the
  example adds `operaton-engine-plugin-connect` so that the engine runs `operaton:connector` tasks.

## Run the tests

```bash
./mvnw verify                 # from connectors/solr: the extension's tests and the example's Testcontainers integration tests, Docker required
```

`ExampleApplicationIT` runs the walkthrough above against PostgreSQL and Solr containers: a new document through
approval, two duplicates, a hostile checksum and a value Solr refuses.
