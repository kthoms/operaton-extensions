# Archive connector — example

A document submission portal for a permit office: an applicant uploads a ZIP with the application documents, the process checks that the required documents are there, extracts them into file variables for a clerk, and answers the decision with a ZIP of the decision letter and the submitted documents.

## What it shows

- `archive-list` (`listSubmission`) on the uploaded file variable by name (`archiveVariable`), the entries stored as a JSON variable (`entriesVariable`) and `fileCount` mapped to a process variable, before anything is extracted;
- a gateway that decides on the listed entries (`SubmissionDocuments.complete`): an upload without the required documents ends with the missing ones named, nothing extracted;
- `archive-extract` (`extractSubmission`) storing each file as a file variable `document1`, `document2`, ... (`variablePrefix`), with the entries naming the variable of each file;
- `archive-create` (`bundleDecision`) with `files` as an ordered map of entry path to content, built by the `submissionDocuments` bean from a generated letter and the extracted file variables;
- the limits of an upload portal in `application.yaml` (`operaton.extensions.connector.archive`);
- the failure path: a zip-slip upload (an entry `../../../etc/cron.d/payload`) fails `listSubmission`, an `asyncBefore` job with one retry, and ends in an incident whose message names the rule and the entry's position, not the path.

## Process model

![Document submission process](src/main/resources/bpmn/document-submission.png)

`listSubmission` reads the upload, the gateway `completeGateway` checks the required documents (`application-form.pdf`, `id-document.pdf`), `extractSubmission` stores the files, the user task `reviewSubmission` for the group `clerks` takes the variable `decision`, and `bundleDecision` creates `decisionBundle`, a file variable `decision-bundle.zip`. An incomplete upload goes to `recordMissing`, which stores `missingDocuments`.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/archive                                 # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user and the REST API is unauthenticated.

## Walkthrough

Happy path: build an upload and start the process with it as a file variable (the REST API takes file content as Base64):

```bash
mkdir -p /tmp/submission && cd /tmp/submission
echo 'application form' > application-form.pdf && echo 'passport copy' > id-document.pdf
zip -q APP-1001.zip application-form.pdf id-document.pdf
curl -u demo:demo -H 'Content-Type: application/json' \
  http://localhost:8080/engine-rest/process-definition/key/document-submission/start \
  -d '{"variables":{"applicationId":{"value":"APP-1001"},"submission":{"type":"File","value":"'"$(base64 < APP-1001.zip | tr -d '\n')"'","valueInfo":{"filename":"APP-1001.zip","mimetype":"application/zip"}}}}'
```

`listSubmission` is asynchronous: the job executor runs it a moment later. The instance then waits at `reviewSubmission`, with the file variables `document1` and `document2` and the JSON variable `documents`. Complete the task in Tasklist with a variable `decision` (for example `approved`); the instance ends with `decisionBundle`. Download it from `GET /engine-rest/history/variable-instance/{id}/data` (find the id with `GET /engine-rest/history/variable-instance?variableName=decisionBundle`).

Incomplete upload: start the process with a ZIP that has only `application-form.pdf`. The instance ends at `submissionIncomplete` with `missingDocuments` = `id-document.pdf`.

Error path: a ZIP with an entry that climbs out of the extraction directory (create it with Python: `python3 -c "import zipfile; z=zipfile.ZipFile('bad.zip','w'); z.writestr('application-form.pdf','x'); z.writestr('../../../etc/cron.d/payload','x'); z.close()"`). `listSubmission` fails, and after its one retry Cockpit shows the incident `Entry 2 (central directory) has a path with a '..' segment: parent-directory segments are refused (zip slip)`.

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.archive` | the limits for uploads: archive and entry size, entry count, total size, compression ratio, timeout |
| `document-submission.bpmn`, `listSubmission` | the `archive-list` connector |
| `document-submission.bpmn`, `extractSubmission` | the `archive-extract` connector |
| `document-submission.bpmn`, `bundleDecision` | the `archive-create` connector |
| `SubmissionDocuments` | the required documents and the content of the decision bundle |

## Test it

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers (PostgreSQL) integration test, Docker required
```

`DocumentSubmissionIT` runs the complete, incomplete and zip-slip submissions against PostgreSQL.
