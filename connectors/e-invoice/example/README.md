# E-Invoice connector — example

A machine builder handles its invoices electronically: supplier invoices (ZUGFeRD, Factur-X or XRechnung) are validated, read and routed to the person who approves them, and its own orders become an XRechnung XML for a public sector customer (one with a buyer reference) or a ZUGFeRD PDF for everyone else.

## What it shows

- `VALIDATE` with the connector (`validate`): the supplier's document is the file variable `invoiceDocument`; an invoice that breaks a rule, or a document that is no invoice, is a result (`valid=false`, `findings`), and the gateway sends it back to the supplier;
- `PARSE` with the connector (`read`): the invoice becomes the map `invoice`; the `approvalRouting` delegate reads the gross total as a `BigDecimal` and picks the approver group: up to 5000.00 `accounting`, above it `management`;
- `CREATE_XML` with the connector (`createXRechnung`): the `billingData` delegate builds the invoice data from the order variables, the gateway `Public sector customer?` sends an order with a buyer reference here, and the connector writes an XRechnung 3.0 (`profile` `XRECHNUNG`, `version` `3.0`) and stores it as the file variable `invoiceFile`;
- `CREATE_PDF` with the connector (`createZugferd`): any other customer gets a ZUGFeRD PDF/A-3 (profile EN 16931, German layout), stored as the same variable;
- limits in `application.yaml` (`operaton.extensions.connector.e-invoice`);
- the failure path: a document that is no invoice never fails the process, it ends at `Return invoice to supplier` with a `SYNTAX-1` finding that holds no part of the document.

## Process model

![Incoming invoice](src/main/resources/bpmn/incoming-invoice.png)

![Outgoing invoice](src/main/resources/bpmn/outgoing-invoice.png)

`incoming-invoice`: three connector and delegate tasks around the approval user task. `outgoing-invoice`: a delegate, the gateway, one of two connector tasks and the user task that sends the file (the hand-over is manual in the demo). `invoiceDocument` and `invoiceFile` are file variables; `invoice`, `findings` and `invoiceData` are maps and lists.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/e-invoice                               # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; alice / alice, bob / bob and carol / carol, the password is the user id: throwaway users for local runs only)
```

## Walkthrough

Start `incoming-invoice` with the supplier's invoice as a file variable (the REST API is unauthenticated in this demo and listens on 127.0.0.1 only: use it for local runs only, and do not set `SERVER_ADDRESS` to a public address, because the seeded users have trivial passwords). `example/src/test/resources/supplier-invoice.xml` (the path is relative to `connectors/e-invoice`, run the command there) is a valid UBL XRechnung for 1190.00 EUR:

```bash
curl -H 'Content-Type: application/json' \
  http://localhost:8080/engine-rest/process-definition/key/incoming-invoice/start \
  -d "{\"variables\": {\"invoiceDocument\": {\"type\": \"File\", \"value\": \"$(base64 < example/src/test/resources/supplier-invoice.xml | tr -d '\n')\", \"valueInfo\": {\"filename\": \"invoice.xml\", \"mimetype\": \"application/xml\"}}}}"
```

The instance waits at `Approve invoice` for the group `accounting`. Remove the `BuyerReference` element and start again: the XRechnung rule `BR-DE-15` fails, `valid` is `false` and the instance waits at `Return invoice to supplier`; `findings` lists the rule and where it applies. Make the quantity 80 (and the amounts ten times higher): the gross total is above 5000.00 and the task goes to the group `management`.

`outgoing-invoice` starts with the variables `orderNumber`, `invoiceDate`, `dueDate`, `customer` (a map with the buyer's party keys and `buyerReference`) and `orderLines` (a list of maps with `product`, `quantity`, `price`, `vatRate`); the result is `invoiceFile`, `GET /engine-rest/process-instance/{id}/variables/invoiceFile/data`: an XRechnung XML when `customer` has a `buyerReference`, otherwise a PDF whose embedded XML reads back with `PARSE`. `dueDate` is optional in the connector only together with payment terms: an order without a due date fails with the rule `BR-CO-25`.

Over REST give `customer` and `orderLines` as JSON strings (type `String`); from Java a map and a list work as well:

```bash
curl -H 'Content-Type: application/json' \
  http://localhost:8080/engine-rest/process-definition/key/outgoing-invoice/start \
  -d '{"variables": {
        "orderNumber": {"value": "2026-0815", "type": "String"},
        "invoiceDate": {"value": "2026-03-15", "type": "String"},
        "dueDate": {"value": "2026-04-14", "type": "String"},
        "customer": {"type": "String", "value": "{\"name\": \"Stadtverwaltung Beispielstadt\", \"street\": \"Rathausplatz 2\", \"postalCode\": \"10115\", \"city\": \"Berlin\", \"country\": \"DE\", \"endpointId\": \"rechnung@beispielstadt.example\", \"buyerReference\": \"04011000-12345-34\"}"},
        "orderLines": {"type": "String", "value": "[{\"product\": \"Consulting day\", \"quantity\": \"3\", \"price\": \"1000.00\", \"vatRate\": \"19\"}]"}
      }}'
```

The instance waits at `Send invoice to customer`; with the `buyerReference` above `invoiceFile` is an XRechnung XML, without it a ZUGFeRD PDF.

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.e-invoice` | the limits |
| `incoming-invoice.bpmn`: `validate`, `read` | the `e-invoice` connector, `VALIDATE` and `PARSE` |
| `outgoing-invoice.bpmn`: `createXRechnung`, `createZugferd` | the `e-invoice` connector, `CREATE_XML` with `XRECHNUNG` and `CREATE_PDF` |
| `ApprovalRouting` | reads the gross total and sets the approver group |
| `BillingData` | prepares the invoice data from the order (an absent due date or buyer reference is an absent key) |
| `SeedUsers` | the users `alice`, `bob`, `carol` and the groups `accounting` and `management` (`demo` joins both) |

## Test it

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers (PostgreSQL) integration test, Docker required
```
