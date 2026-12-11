# SFTP Connector — example

A nightly order file import: a trading partner drops `orders-YYYYMMDD.csv` on an SFTP server; the file starts a process that imports the rows into PostgreSQL, the file is archived to `/archive` and a result report is uploaded to `/reports`.

## What it shows

- the inbound poller (Spring Boot starter, `operaton.extensions.connector.sftp.inbound.orders`): glob filter, stability check, business key from the file name, file as the file variable `sftpFile`, move to `/archive` after the process was started, quarantine in `/rejected`
- `sftp-put` as a connector (`Upload result report`) with parent directory creation
- a named server with a pinned host key fingerprint (throwaway key in `sftp/`)
- an incident when the file is not an order file; invalid rows are reported, valid rows imported, rows seen before counted as duplicates (at-least-once delivery)

## Process model

![Order file import](src/main/resources/bpmn/order-file-import.png)

`src/main/resources/bpmn/order-file-import.bpmn`: Order file arrived (async), Import order rows (`OrderImporter`), Upload result report (`sftp-put`), Order file imported. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/sftp                                    # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, SFTP on 2222 (partner / partner)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit: http://localhost:8080 (demo / demo)
```

## Walkthrough

1. Happy path: `printf 'order_id;customer;sku;quantity\nA-1;ACME;WIDGET;5\n' > orders-20260101.csv`, upload it: `sftp -P 2222 partner@localhost` (password `partner`, host key fingerprint is in `application.yaml`), `put orders-20260101.csv inbox/`. Within ~20 s the process runs, the row is in the table `orders`, the file is in `/archive` and `/reports/orders-20260101.csv.report.txt` exists.
2. Error path: upload a file whose first line is not the order header; the process shows an incident in Cockpit (the file is archived, the file variable stays in the process for a retry).

## How it works

- `order-file-import.bpmn`: the service tasks.
- `application.yaml`: the `partner` server and the `orders` poller.
- `OrderImporter`: parses the CSV, inserts with `ON CONFLICT DO NOTHING`, writes the report.
- `schema.sql`: the `orders` table.

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and OrderImportIT: PostgreSQL and an SFTP server via Testcontainers, Docker required
```
