# Google Cloud Storage Connector — example

A document review process: an author submits a document, it is stored in Google Cloud Storage, a reviewer gets a task with a signed download link, and the decision archives (moves to `archive/` and marks the object as approved) or deletes the document.

## What it shows

- `gcs-put`, `gcs-signed-url` and `gcs-copy` (move, with new metadata) as connectors in a BPMN process, `gcs-delete` through its delegate bean (`${gcsDeleteDelegate}`)
- a file variable uploaded to a bucket, a signed URL in the task description, objects moved between prefixes
- the Spring Boot starter with a named store in `application.yaml`
- an incident when the call cannot succeed (no document variable)

## Process model

![Document review](src/main/resources/bpmn/document-review.png)

`src/main/resources/bpmn/document-review.bpmn`: Document submitted, Store document (async), Create review link, Review document (candidate group `reviewers`), Approved?, then Archive document or Delete rejected document. Open the file in bpmn.io or Cockpit to see it.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/gcs                                     # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, fake-gcs-server on 4443
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; bob/bob reviews, alice/alice submits)
```

The application creates the bucket `documents` at startup (`BucketInitializer`); the connector itself never creates buckets.

## Walkthrough

Start a review from code, for example a REST controller or a test, with `DocumentReviewService.submit("contract.txt", "text/plain", bytes, "alice")`.

1. Happy path: the object appears under `incoming/<id>/contract.txt` with the metadata `submitter=alice`. Bob finds "Review document" in Tasklist; the description holds the signed link (valid 1 hour). He completes it with `approved = true`; the object moves to `archive/<id>/contract.txt` with the metadata `state=approved`.
2. Rejection: `approved = false`; the object is deleted.
3. Failure: a process started without the `document` variable fails in "Store document" and shows an incident in Cockpit.

List the bucket with any client that speaks the JSON API against `http://127.0.0.1:4443`, for example `curl 'http://127.0.0.1:4443/storage/v1/b/documents/o'`.

## A signed URL is a bearer secret

Whoever holds the URL can read the object until it expires. The process stores the URL in the variable `reviewUrl` and in the task description, so it is persisted in the engine database and in history, and visible to everyone who can read the instance. That is why the example keeps the lifetime at one hour (`expiresIn` in the BPMN) instead of a day. For documents that must not be readable that way, create the URL when the reviewer asks for it (Java API `GcsStore.signedUrl(...)` from your own endpoint) and do not put it into a process variable.

## The demo signing key

Signed URLs need a service account key, and the emulator has no service accounts. `DemoSigningKey` therefore gives the `documents` store a throwaway RSA key generated in memory at every start (nothing is stored or committed); the emulator does not check signatures. Against Google Cloud Storage drop `endpoint` and `anonymous` from the store, set `credentials-file` (or leave the credentials unset for Application Default Credentials) and delete `DemoSigningKey`: a service account then signs the URLs itself.

## How it works

- `document-review.bpmn`: connector and delegate configuration per task.
- `application.yaml`: the `documents` store (emulator endpoint, bucket, limits). A real setup uses a service account instead of `anonymous`.
- `DocumentReviewService`: starts the process with a file variable.
- `BucketInitializer`: creates the bucket for the demo.
- `DemoSigningKey`: the throwaway signing key for the emulator.
- `DemoUsers`: seeds alice, bob and the group `reviewers`.
- `compose.yaml`: fake-gcs-server runs with `-public-host 127.0.0.1:4443`, because it serves signed URLs only for requests addressed to that host.

## Run the tests

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; DocumentReviewIT: PostgreSQL and fake-gcs-server via Testcontainers, Docker required
```
