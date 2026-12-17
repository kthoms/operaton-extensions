# Apache Tika connector — example

A mail room: every incoming document (an e-mail, an Office file, an HTML page) arrives as a file variable, is read with Apache Tika and goes to the team that handles it: invoices to accounting, contracts to legal, everything else to the mail room, and a document no parser can read to manual review.

## What it shows

- `DETECT` with the connector (`detectMediaType`): the media type from the content, and `readable`, whether a parser exists, which the gateway `isReadable` routes on instead of an error path;
- `EXTRACT_TEXT` (`extractText`) with `maxChars` and `truncate=true`: the first 1500 characters are enough to route a document and stay a plain `String` variable, and `textTruncated` records that the text was cut;
- `EXTRACT_METADATA` (`extractMetadata`) into the map variable `metadata` (title, sender and date of an e-mail, author of a Word document);
- `DETECT_LANGUAGE` (`detectLanguage`) of the extracted text into `language`;
- the routing on the extracted text in the gateway `documentClass` (the invoice and contract keywords are English and German);
- limits in `application.yaml` (`operaton.extensions.connector.tika`): documents up to 10 MB, a parse that takes longer than 20 seconds fails;
- the failure path: an encrypted document cannot be read without its password, the step fails loudly and no process instance is left behind.

## Process model

![Document intake process](src/main/resources/bpmn/document-intake.png)

Four service tasks (`detectMediaType`, `extractText`, `extractMetadata`, `detectLanguage`), two gateways and four user tasks for the groups `accounting`, `legal` and `mailroom`. The variable `document` is a file variable; `text`, `metadata` and `language` are what the extraction leaves for the user tasks.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/tika                                    # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

## Walkthrough

Happy path: start the process with a document. `example/samples/` holds an invoice mail and a contract page; the REST call takes the file base64-encoded:

```bash
curl -u demo:demo -H 'Content-Type: application/json' \
  http://localhost:8080/engine-rest/process-definition/key/document-intake/start \
  -d "{\"variables\":{\"document\":{\"type\":\"File\",\"value\":\"$(base64 < example/samples/invoice-4711.eml | tr -d '\n')\",\"valueInfo\":{\"filename\":\"invoice-4711.eml\",\"mimetype\":\"message/rfc822\"}}}}"
```

The REST API (`/engine-rest`, from `operaton-bpm-spring-boot-starter-rest`) is unauthenticated in this demo: use it for local runs only.

The instance waits at `Book invoice`, a task for the group `accounting`. In Cockpit the variables are `mediaType` (`message/rfc822`), `readable` (`true`), `text`, `language` (`en`) and `metadata` (a JSON object value, readable in Cockpit: its fields `dc:title` = `Invoice 4711`, `Message:From-Email` = `dora@example.com` and `dcterms:created` = `2026-03-04T05:06:07Z`). Start it again with `contract-draft.html` (`text/html`) and it waits at `Review contract` for `legal`. Any other readable document, a plain text file for example, goes to `Sort document`. Completing a task ends the process.

Unreadable path: start it with an image. `readable` is `false`, the instance waits at `Review unreadable document` and nothing is extracted.

Error path: start it with a password-protected Word document. `detectMediaType` accepts it (`application/x-tika-ooxml-protected` has a parser), `extractText` fails with `'document' is encrypted and the 'password' parameter is missing or wrong`, the start fails with that message and no instance is created. To read such documents, add `<operaton:inputParameter name="password">` to the three extraction steps, from a transient variable.

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.tika` | the size and parse time limits |
| `document-intake.bpmn`, `detectMediaType`, `extractText`, `extractMetadata`, `detectLanguage` | the `tika` connector |
| `document-intake.bpmn`, `isReadable`, `documentClass` | the routing on `readable` and on the extracted text |
| `DocumentIntakeIT` | the process end to end: five routings, the truncation and the encrypted document |

## Test it

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers (PostgreSQL) integration test, Docker required
```
