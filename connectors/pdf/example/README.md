# PDF connector — example

An order confirmation process for a trading company: a confirmed order becomes an invoice PDF from a template, the terms and conditions are rendered as a second PDF, both are merged into one bundle, the bundle's text is extracted for the archive index and an accountant reviews the bundle.

## What it shows

- `GENERATE` with the connector (`generateInvoice`): a configured template (`invoice`), the data map built by the `invoiceData` bean from the order variables, `resultVariable` storing the PDF as a file variable with name and mime type;
- `GENERATE` with the delegate `${pdf}` (`generateTerms`), the alternative to the connector with the same parameters;
- `MERGE` of two process variables by name (`documentVariables`);
- `EXTRACT_TEXT` of the bundle into a process variable (`archiveText`), the way a document would be handed to an index or a classifier (the bundle's text is short: the plain `${text}` mapping becomes a string variable, which the engine stores in at most 2000 characters on Oracle and 4000 elsewhere, so a document with more text needs the delegate and the typed mapping described in the [connector's README](../README.md#extract-text));
- templates, page size and margin in `application.yaml` (`operaton.extensions.connector.pdf`);
- the failure path: an order without a customer fails when the engine resolves the data, the process instance is rolled back.

## Process model

![Invoice bundle process](src/main/resources/bpmn/invoice-bundle.png)

Four service tasks (`generateInvoice`, `generateTerms`, `mergeBundle`, `extractArchiveText`) and a user task `reviewBundle` for the accounting group. The variables `invoice`, `terms` and `bundle` are file variables; open them in Cockpit or download them through the REST API.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/pdf                                     # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

## Walkthrough

Happy path: start the process with the order variables (Cockpit, or the REST API):

```bash
curl -u demo:demo -H 'Content-Type: application/json' \
  http://localhost:8080/engine-rest/process-definition/key/invoice-bundle/start \
  -d '{"variables":{"orderId":{"value":"SO-1001"},"customer":{"value":"ACME Corp"},"product":{"value":"Industrial widget"},"quantity":{"value":12},"unitPrice":{"value":19.5}}}'
```

The REST API (`/engine-rest`, from `operaton-bpm-spring-boot-starter-rest`) is unauthenticated in this demo: use it for local runs only.

The instance waits at `reviewBundle`. Its variable `bundle` is a two-page PDF (invoice and terms); `archiveText` holds the text of both pages. Download the PDF from `GET /engine-rest/process-instance/{id}/variables/bundle/data`. Completing the task ends the process.

Error path: start the same process without `customer`. The expression of `generateInvoice` cannot resolve it, the start fails with the message naming `customer` and no instance is created. A template that used a value the data does not provide would fail the same way, with the PDF connector's message (`Rendering the template failed: ...`).

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.pdf` | the named templates, page size and margin |
| `src/main/resources/templates/invoice.html`, `terms.html` | the templates: Mustache over the supported HTML subset |
| `invoice-bundle.bpmn`, `generateInvoice`, `mergeBundle`, `extractArchiveText` | the `pdf` connector |
| `invoice-bundle.bpmn`, `generateTerms` | the `${pdf}` delegate |
| `InvoiceData` | builds the template data (lines, net, VAT, total) from the order variables |

## Test it

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers (PostgreSQL) integration test, Docker required
```
