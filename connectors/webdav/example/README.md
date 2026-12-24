# WebDAV Connector — example

A contract scan intake: a scanner or a colleague drops `contract-ACME-2026-001.pdf` in the `/inbox` folder of a WebDAV server; the file starts a process that registers the contract in PostgreSQL, creates the customer folder `/contracts/ACME` and stores the scan there. The poller moves the dropped file to `/processed`.

## What it shows

- the inbound poller (Spring Boot starter, `operaton.extensions.connector.webdav.inbound.contracts`): glob filter, stability check, business key from the file name, the file as the file variable `webdavFile`, move to `/processed` after the process was started, quarantine in `/rejected`
- `webdav-mkcol` and `webdav-put` as connectors, with the file variable handed on unchanged
- a named server with throwaway credentials against a local Apache httpd with `mod_dav`
- an incident when the file name is not a contract scan; a contract registered before (the poller delivers at-least-once) is left alone instead of failing

## Process model

![Contract scan intake](src/main/resources/bpmn/contract-intake.png)

`src/main/resources/bpmn/contract-intake.bpmn`: Contract scan arrived (async), Register contract (`ContractRegistrar`), Create customer folder (`webdav-mkcol`), Store contract scan (`webdav-put`), Contract stored. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/webdav
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, WebDAV on 127.0.0.1:8081 (demo / demo)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The credentials of the WebDAV stand-in (`demo` / `demo`, `webdav/htpasswd`) and of PostgreSQL and Cockpit are throwaway values for this example; never use them on a server anyone else can reach. The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user and any REST API is unauthenticated. Set `SERVER_ADDRESS` only on a machine nobody else can reach; the demo user and the REST API are then open to that network.

## Walkthrough

1. Happy path: `printf '%%PDF-1.7 demo scan' > contract-ACME-2026-001.pdf`, then `curl -u demo:demo -T contract-ACME-2026-001.pdf http://127.0.0.1:8081/dav/inbox/`. Within about 20 seconds the process runs: the row is in the table `contracts`, the scan is in `/contracts/ACME/`, and the dropped file is in `/processed`.
2. Error path: upload `contract-bad_name-2026.pdf` the same way; the process shows an incident in Cockpit ("is not a contract scan"), nothing is stored. The poller moved the file because the engine call succeeded; the process instance holds the file variable for a retry.

## How it works

- `contract-intake.bpmn`: the service tasks.
- `application.yaml`: the `files` server and the `contracts` poller.
- `ContractRegistrar`: parses the file name, inserts with `ON CONFLICT DO NOTHING`, sets `customer` and `contractNo`.
- `schema.sql`: the `contracts` table.
- `compose.yaml` and `webdav/`: PostgreSQL and the Apache httpd stand-in (`httpd.conf`, `htpasswd`).

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and ContractIntakeIT: PostgreSQL and the same Apache httpd configuration as compose.yaml via Testcontainers, Docker required
```
