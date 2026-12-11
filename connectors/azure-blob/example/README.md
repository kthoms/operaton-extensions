# Azure Blob Storage connector — example

A document review process: an author submits a document, it is stored in Azure Blob Storage, a reviewer gets a task with a SAS download link, and the decision archives (moves to `archive/` and marks the blob as approved) or deletes the document.

## What it shows

- `azure-blob-put`, `azure-blob-sas` and `azure-blob-copy` (move, with new metadata) as connectors in a BPMN process, `azure-blob-delete` through its delegate bean (`${azureBlobDeleteDelegate}`)
- a file variable uploaded to a container, a SAS URL in the task description, blobs moved between prefixes
- the Spring Boot starter with a named store in `application.yaml`
- an incident when the call cannot succeed (no document variable)

## Process model

![Document review](src/main/resources/bpmn/document-review.png)

`src/main/resources/bpmn/document-review.bpmn`: Document submitted, Store document (async), Create review link, Review document (candidate group `reviewers`), Approved?, then Archive document or Delete rejected document. Open the file in bpmn.io or Cockpit to see it.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/azure-blob                              # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, Azurite blob service on 10000 (development account devstoreaccount1)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; bob/bob reviews, alice/alice submits)
```

The application creates the container `documents` at startup (`ContainerInitializer`); the connector itself never creates containers.

## Walkthrough

Start a review from code, for example a REST controller or a test, with `DocumentReviewService.submit("contract.txt", "text/plain", bytes, "alice")`.

1. Happy path: the blob appears under `incoming/<id>/contract.txt` with the metadata `submitter=alice`. Bob finds "Review document" in Tasklist; the description holds the SAS link (valid 1 hour). He completes it with `approved = true`; the blob moves to `archive/<id>/contract.txt` with the metadata `state=approved`.
2. Rejection: `approved = false`; the blob is deleted.
3. Failure: a process started without the `document` variable fails in "Store document" and shows an incident in Cockpit.

List the container with any Azure Storage client against `http://127.0.0.1:10000/devstoreaccount1` (connection string in `application.yaml`), for example Azure Storage Explorer.

## A SAS URL is a bearer secret

Whoever holds the URL can read the blob until it expires. The process stores the URL in the variable `reviewUrl` and in the task description, so it is persisted in the engine database and in history, and visible to everyone who can read the instance. That is why the example keeps the lifetime at one hour (`expiresIn` in the BPMN) instead of a day. For documents that must not be readable that way, create the SAS when the reviewer asks for it (Java API `AzureBlobStore.sas(...)` from your own endpoint) and do not put it into a process variable.

## How it works

- `document-review.bpmn`: connector and delegate configuration per task.
- `application.yaml`: the `documents` store (connection string for Azurite, container, limits). A real setup uses `account-name` with `managed-identity: true` or a client secret instead of a connection string.
- `DocumentReviewService`: starts the process with a file variable.
- `ContainerInitializer`: creates the container for the demo.
- `DemoUsers`: seeds alice, bob and the group `reviewers`.

## Run the tests

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; DocumentReviewIT: PostgreSQL and Azurite via Testcontainers, Docker required
```
