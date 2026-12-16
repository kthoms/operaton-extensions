# SMB Connector — example

A payroll payment: the process exports the month's payroll from PostgreSQL, uploads it to the bank's SMB share, waits for the acknowledgement file the bank writes back, and archives the export when the bank accepted the total or withdraws it when not.

## What it shows

- `smb-put` as a connector (`Upload payroll export`): an atomic upload of a file variable, with parent directory creation
- the inbound poller (Spring Boot starter, `operaton.extensions.connector.smb.inbound.acknowledgements`): glob filter, stability check, business key from the file name (`payroll-2026-12.ack` gives `2026-12`), message correlation to the waiting process, file as the file variable `smbFile`, move to `/acknowledgements/processed` after the process continued
- `smb-move` (`Archive payroll export`) and `smb-delete` (`Withdraw payroll export`) as connectors
- a named server on SMB 3 with signed messages, the defaults of the connector
- an incident when the payroll has no lines or when the bank's file is not an acknowledgement

## Process model

![Payroll payment](src/main/resources/bpmn/payroll-payment.png)

`src/main/resources/bpmn/payroll-payment.bpmn`: Payroll approved (async), Export payroll (`PayrollExporter`), Upload payroll export (`smb-put`), Receive bank reply (message `bank-acknowledgement`), Evaluate bank reply (async, `AcknowledgementEvaluator`), Bank accepted?, then Archive payroll export (`smb-move`) and Payroll paid, or Withdraw payroll export (`smb-delete`) and Payroll rejected. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/smb                                    # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, Samba on 1445 (share bank, user payroll / password payroll)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit: http://localhost:8080 (demo / demo)
```

The credentials are throwaway values for the example; the share lives in memory and is empty again after the container restarts.

## Walkthrough

1. Happy path: start the payroll of December (the database holds three lines for it):
   `curl -u demo:demo -H 'Content-Type: application/json' -d '{"businessKey":"2026-12","variables":{"period":{"value":"2026-12","type":"String"}}}' http://localhost:8080/engine-rest/process-definition/key/payroll-payment/start`.
   The process uploads `/outbox/payroll-2026-12.csv` and waits. Let the bank answer: write a file `payroll-2026-12.ack` with the content `STATUS=ACCEPTED;TOTAL=13150.50` to `/acknowledgements` of the share (the share is empty at first, and the poller logs that it cannot read `/acknowledgements` until the bank has created it: `docker compose -f example/compose.yaml exec samba sh -c "echo 'STATUS=ACCEPTED;TOTAL=13150.50' > /tmp/payroll-2026-12.ack && smbclient //localhost/bank -U payroll%payroll -c 'mkdir acknowledgements; put /tmp/payroll-2026-12.ack acknowledgements/payroll-2026-12.ack'"`). Within about 20 seconds the process ends at "Payroll paid", the export is in `/archive`, and the acknowledgement is in `/acknowledgements/processed`.
2. Rejection: do the same for `2026-11` and answer with `STATUS=REJECTED;REASON=Account closed`, or with `STATUS=ACCEPTED;TOTAL=1.00` (the total does not match): the export is withdrawn from `/outbox` and the process ends at "Payroll rejected" with the variable `rejectionReason`.
3. Error path: start a period without lines (`2027-01`): "Export payroll" fails and Cockpit shows an incident; nothing is uploaded. A file that is not an acknowledgement (`hello bank`) fails "Evaluate bank reply" the same way; the poller has already moved the file, the process holds it as the variable `smbFile`.

## How it works

- `payroll-payment.bpmn`: the process; the three connector tasks use `smb-put`, `smb-move` and `smb-delete`.
- `application.yaml`: the `bank` server and the `acknowledgements` poller.
- `PayrollExporter`: reads `payroll_line`, builds the CSV file variable `export` and the `total`.
- `AcknowledgementEvaluator`: reads `smbFile` (`STATUS=ACCEPTED;TOTAL=...` or `STATUS=REJECTED;REASON=...`) and sets `accepted`.
- `schema.sql`: the table and the demo payroll data.
- `samba/config.yml`: the Samba user and share of `compose.yaml` and of the test.

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and PayrollPaymentIT: PostgreSQL and Samba via Testcontainers, Docker required
```
