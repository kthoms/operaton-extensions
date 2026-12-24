# FTP Connector — example

A nightly order file import: a trading partner drops `orders-YYYYMMDD.csv` on an FTPS server; the file starts a process that imports the rows into PostgreSQL, the file is archived to `/archive` and a result report is uploaded to `/reports`.

## What it shows

- the inbound poller (Spring Boot starter, `operaton.extensions.connector.ftp.inbound.orders`): glob filter, stability check, business key from the file name, file as the file variable `ftpFile`, move to `/archive` after the process was started, quarantine in `/rejected`
- `ftp-put` as a connector (`Upload result report`) with parent directory creation
- a named server with **explicit TLS and certificate verification against a trust store** (the connector's default security)
- an incident when the file is not an order file; invalid rows are reported, valid rows imported, rows seen before counted as duplicates (at-least-once delivery)

The partner's FTPS server is a stand-in: `DemoFtpsServer` (Apache MINA FtpServer) starts with the application on `localhost:2121`, user `partner`, folders `/inbox /archive /rejected /reports` under `target/demo-ftps/files`, and generates a throwaway certificate and trust store with the JDK's `keytool` (nothing secret is checked in). Against a real partner you remove that class and its `main` lines and point `application.yaml` at the real host and trust store.

## Process model

![Order file import](src/main/resources/bpmn/order-file-import.png)

`src/main/resources/bpmn/order-file-import.bpmn`: Order file arrived (async), Import order rows (`OrderImporter`), Upload result report (`ftp-put`), Order file imported. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21 (a JDK, not a JRE: `keytool` is used), Docker (PostgreSQL).

## Run it

```bash
cd connectors/ftp                                     # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run                    # also starts the FTPS stand-in on 2121
# Cockpit: http://localhost:8080 (demo / demo)
```

## Walkthrough

1. Happy path: `printf 'order_id;customer;sku;quantity\nA-1;ACME;WIDGET;5\n' > example/target/demo-ftps/files/inbox/orders-20260101.csv` (the partner's files are plain files under that folder; an FTP client with explicit TLS works too: `localhost`, port 2121, user `partner`, password in `application.yaml`). Within ~20 s the process runs, the row is in the table `orders`, the file is in `archive/` and `reports/orders-20260101.csv.report.txt` exists.
2. Error path: put a file whose first line is not the order header into `inbox/` as `orders-bad.csv`; the process shows an incident in Cockpit (the file is archived, the file variable stays in the process for a retry).

## How it works

- `order-file-import.bpmn`: the service tasks.
- `application.yaml`: the `partner` server (TLS, trust store) and the `orders` poller.
- `OrderImporter`: parses the CSV, inserts with `ON CONFLICT DO NOTHING`, writes the report.
- `DemoFtpsServer`: the partner's FTPS server and its certificate.
- `schema.sql`: the `orders` table.

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and OrderImportIT: PostgreSQL via Testcontainers (Docker required) and the embedded FTPS server
```
