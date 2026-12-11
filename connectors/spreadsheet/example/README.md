# Spreadsheet connector — example

A purchasing department imports supplier price lists: the supplier sends an Excel workbook, the process reads the `Prices` sheet into typed rows, splits them into rows that can be imported and rows that need a human, writes the importable rows as a CSV file for the ERP import and the rest as an Excel report for a buyer to review.

## What it shows

- `READ` of an XLSX file variable (`readPriceList`): a named sheet, header mapping (`Item no.` becomes `sku`, `Unit price` becomes `price`) and typed columns (`DECIMAL`, `DATE`, `STRING`), result in the process variable `prices`;
- `WRITE` of a CSV file with the `${spreadsheet}` delegate (`writeAcceptedPrices`): a column selection and order and a semicolon delimiter. `escapeFormulas` is deliberately **not** set: this CSV goes to the ERP import, which would store the apostrophe of `'-5-pack` as part of the item number. Set it for a CSV that a person opens in Excel and that can hold text from outside (see the connector's README, Formula injection); the Excel report below needs no escaping, because XLSX text cells are never evaluated;
- `WRITE` of an XLSX file with the connector (`writeRejectionReport`): header texts from a mapping, a named sheet, the file stored with `resultVariable`;
- the `priceListValidator` bean that works on the rows as plain Java lists and maps;
- limits in `application.yaml` (`operaton.extensions.connector.spreadsheet`): document size, rows and decompressed size;
- the failure paths: a price that is not a number fails the task naming row and column but not the value, and a zip bomb is rejected before it is parsed.

## Process model

![Price list import process](src/main/resources/bpmn/price-list-import.png)

Three service tasks and a user task. The variables `priceList`, `acceptedPrices` and `rejectionReport` are file variables; `prices`, `accepted` and `rejected` are lists of maps.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/spreadsheet                             # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

## Walkthrough

Happy path: start the process with a workbook that has a sheet `Prices` with the columns `Item no.`, `Description`, `Unit price` and `Valid from`. The REST API takes the file as a variable of type `File`:

```bash
curl -u demo:demo -H 'Content-Type: application/json' \
  http://localhost:8080/engine-rest/process-definition/key/price-list-import/start \
  -d '{"variables":{"priceList":{"type":"File","value":"<base64 of the xlsx>","valueInfo":{"filename":"prices.xlsx","mimeType":"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"}}}}'
```

The REST API (`/engine-rest`, from `operaton-bpm-spring-boot-starter-rest`) is unauthenticated in this demo: use it for local runs only.

Without rejected rows the process ends at once, and `acceptedPrices` holds the CSV file. With rejected rows (no item number, no price, a price of zero or less, no valid-from date) the instance waits at `reviewRejectedRows` for the group `purchasing`, with the rejected rows and a `Reason` column in the file `rejectionReport`. Download either file from `GET /engine-rest/process-instance/{id}/variables/{name}/data`.

Error path: put text such as `on request` into a `Unit price` cell. The `readPriceList` task fails with `Row 3, column C ('Unit price'): the value is not a number (column type DECIMAL)`; the start is rolled back and no instance exists. The cell value is not part of the message, because messages are stored with the incident.

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.spreadsheet` | the limits |
| `price-list-import.bpmn`, `readPriceList`, `writeRejectionReport` | the `spreadsheet` connector |
| `price-list-import.bpmn`, `writeAcceptedPrices` | the `${spreadsheet}` delegate |
| `PriceListValidator` | splits the rows into `accepted` and `rejected` |

## Test it

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers (PostgreSQL) integration test, Docker required
```
