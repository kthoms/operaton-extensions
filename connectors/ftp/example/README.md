# FTP Connector — example

A nightly order file import: a trading partner drops `orders-YYYYMMDD.csv` on an FTPS server; the file starts a process that imports the rows into PostgreSQL, the file is archived to `/archive` and a result report is uploaded to `/reports`.

## What it shows

- the inbound poller (Spring Boot starter, `operaton.extensions.connector.ftp.inbound.orders`): glob filter, stability check, business key from the file name, file as the file variable `ftpFile`, move to `/archive` after the process was started, quarantine in `/rejected`
- `ftp-put` as a connector (`Upload result report`) with parent directory creation
- a named server with **explicit TLS and certificate verification against a trust store** (the connector's default security)
- an incident when the file is not an order file; invalid rows are reported, valid rows imported, rows seen before counted as duplicates (at-least-once delivery)

The partner's FTPS server is a stand-in: a vsftpd container (the image `garethflowers/ftp-server`, pinned in `compose.yaml`) on `localhost:2121` with explicit FTPS required for logins and data connections, user `partner`, folders `/inbox /archive /rejected /reports` under `target/demo-ftps/files`. `DemoSetup` generates its throwaway certificate, private key, trust store and `vsftpd.conf` with the JDK's `keytool` (nothing secret is checked in). The private key is readable by its owner only; the partner's folders under `target/demo-ftps/files` are open for everyone because the FTP user in the container has another uid than you (a demo directory, never for real data). Against a real partner you drop the `ftps` service and `DemoSetup` and point `application.yaml` at the real host and trust store.

## Process model

![Order file import](src/main/resources/bpmn/order-file-import.png)

`src/main/resources/bpmn/order-file-import.bpmn`: Order file arrived (async), Import order rows (`OrderImporter`), Upload result report (`ftp-put`), Order file imported. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21 (a JDK, not a JRE: `keytool` is used), Docker (PostgreSQL and the FTPS server).

## Run it

The credentials in this example (`partner` / `partner-demo-pw` for the FTPS server, `operaton` / `operaton` for PostgreSQL, `demo` / `demo` for Cockpit) are throwaway example values: use your own, from your secret store, anywhere else.

```bash
cd connectors/ftp                                     # the extension's root, with its own Maven Wrapper
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
java -cp example/target/classes io.github.kthoms.operaton.connector.ftp.example.DemoSetup   # key, trust store, vsftpd.conf in example/target/demo-ftps
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, the FTPS stand-in on 2121 (passive data ports 21300-21309)
./mvnw -pl example spring-boot:run
# Cockpit: http://localhost:8080 (demo / demo)
```

## Walkthrough

1. Happy path: `printf 'order_id;customer;sku;quantity\nA-1;ACME;WIDGET;5\n' > example/target/demo-ftps/files/inbox/orders-20260101.csv` (the partner's files are plain files under that folder; an FTP client with explicit TLS works too: `localhost`, port 2121, user `partner`, password in `application.yaml`). Within ~20 s the process runs, the row is in the table `orders`, the file is in `archive/` and `reports/orders-20260101.csv.report.txt` exists.
2. Error path: put a file whose first line is not the order header into `inbox/` as `orders-bad.csv`; the process shows an incident in Cockpit (the file is archived, the file variable stays in the process for a retry).

## How it works

- `order-file-import.bpmn`: the service tasks.
- `application.yaml`: the `partner` server (TLS, trust store) and the `orders` poller.
- `OrderImporter`: parses the CSV, inserts with `ON CONFLICT DO NOTHING`, writes the report.
- `compose.yaml` and `DemoSetup`: the partner's FTPS server (vsftpd) and its certificate, key and configuration.
- `OrderImportApplication`: sets `jdk.tls.client.enableSessionTicketExtension=false`, see the README of the extension ("TLS session reuse"): vsftpd makes data connections resume the control connection's TLS session and the JDK can only do so by session id; `tls-protocols: TLSv1.2` in `application.yaml` for the same reason.
- `schema.sql`: the `orders` table.

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and OrderImportIT: PostgreSQL and the vsftpd image of `compose.yaml` via Testcontainers (Docker required)
```
