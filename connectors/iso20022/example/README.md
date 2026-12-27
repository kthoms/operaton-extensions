# ISO 20022 connector — example

A machine builder pays its supplier invoices once a month: the process collects the open invoices, generates a SEPA credit transfer file (pain.001) for the bank, and when the bank's statement (camt.053) arrives, matches its entries with the payments by end-to-end id and hands the differences to accounting.

## What it shows

- `GENERATE_PAIN001` with the connector (`generatePaymentFile`): the payments come from the process variables set by the `openInvoices` delegate; the file is stored as the file variable `paymentFile` (`resultVariable`), and the control sum and the number of payments are mapped to variables;
- `PARSE_CAMT053` with the connector (`parseStatement`): the statement is the file variable `statement`, the entries are mapped to the variable `entries`; the task runs synchronously: a bad statement rolls back the completion of `importStatement`, which stays open;
- the `reconciliation` delegate matches the entries with the payments by end-to-end id **and** amount (a `BigDecimal` comparison): a payment matches exactly one debit that is not a reversal. A missing, duplicate, reversed or differently valued debit, a credit with a payment's id, and an entry without a payment (a bank fee, an incoming payment) are differences, listed by entry reference (else account servicer reference, else position);
- limits in `application.yaml` (`operaton.extensions.connector.iso20022`);
- the failure path: a hostile statement (a `DOCTYPE` with an external entity) fails the import, the task stays open and no content of the statement is in the error.

## Process model

![Month-end payment run](src/main/resources/bpmn/month-end-payment-run.png)

Two connector tasks and two delegate tasks around three user tasks (the bank hand-over is manual in the demo). `paymentFile` and `statement` are file variables; `payments` and `entries` are lists of maps.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/iso20022                                # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; alice / alice and bob / bob, the password is the user id: throwaway users for local runs only)
```

## Walkthrough

Happy path: start the process (the REST API is unauthenticated in this demo, it listens on 127.0.0.1 only: use it for local runs only, and do not set `SERVER_ADDRESS` to a public address, because the seeded users have trivial passwords):

```bash
curl -H 'Content-Type: application/json' \
  http://localhost:8080/engine-rest/process-definition/key/month-end-payment-run/start -d '{}'
```

The instance waits at `sendToBank`; the file is `GET /engine-rest/process-instance/{id}/variables/paymentFile/data` (five payments, control sum 2130.15). Complete `sendToBank`, then attach a camt.053 statement as the file variable `statement` and complete `importStatement`. With `example/src/test/resources/camt053-month-end.xml` four payments match; `INV-2026-1005` was not debited, and the entries `0004` (a fee) and `0005` (an incoming payment) belong to no payment: `differenceCount` is 3 and the instance waits at `clearDifferences` for the group `accounting`. A statement that matches every payment ends the run at `Run reconciled`.

Error path: a statement with a `DOCTYPE` fails `importStatement` with `The message contains a DOCTYPE declaration; DTDs are not accepted`; the completion is rolled back, the task stays open, and the message holds no part of the statement. To branch on such a failure instead, set `bpmnErrorCode` on the task and attach an error boundary event (see the connector README for the one restriction on output mappings).

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.iso20022` | the limits |
| `month-end-payment-run.bpmn`, `generatePaymentFile`, `parseStatement` | the `iso20022` connector |
| `OpenInvoices` | prepares the run: id, debtor, execution date and the payments |
| `SeedUsers` | the users `alice` and `bob` and the group `accounting` (`demo` joins it) |
| `Reconciliation` | matches entries and payments, sets the difference variables |

## Test it

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers (PostgreSQL) integration test, Docker required
```
