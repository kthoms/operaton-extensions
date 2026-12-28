# BigQuery connector — example

A month-end report: when a month is closed, a process totals that month's orders in BigQuery with a named, parameterised query and records the total in an audit table. Both steps run in their own job, so a retry after a failure never repeats either. The example runs against the BigQuery emulator, no Google Cloud project needed.

## What it shows

- A parameterised BigQuery query from a named configuration entry: the process supplies parameters only, never SQL.
- A streaming insert, with insert ids derived from the engine job, so a job retry does not duplicate the row.
- Each step in its own job (`asyncBefore`), the precondition for those derived keys.
- A failure that BigQuery reports (a missing table) ending as a job retry and then an incident, with the reason in the message.

## Process model

![Month-end report](src/main/resources/bpmn/month-end-report.png)

`src/main/resources/bpmn/month-end-report.bpmn`: *Month closed* starts the process with the variable `month` (`2026-01`). *Total the month's orders* (`bigquery-query`, async) runs the configured query `monthly-totals` with `month` as a query parameter. *Record the report* (`bigquery-insert`, async) writes one row into `sales.audit`; the row is built from the query result by `ReportData`.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/bigquery
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, the BigQuery emulator on 9050
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Throwaway credentials, for this example only: PostgreSQL database, user and password `operaton`; Cockpit user `demo`, password `demo`; the emulator needs none.

At startup `DemoData` creates the dataset `sales` with the tables `orders` and `audit` and four orders in the emulator (the connector itself never creates datasets or tables).

## Walkthrough

Start the process from Cockpit ("Start process", variable `month` = `2026-01`, type String) or from code with `runtimeService.startProcessInstanceByKey("month-end-report", Map.of("month", "2026-01"))`.

1. The first job runs the query. Its `totalsJson` is `[{"orders":3,"total":"115.49"}]`; and `queryJobId` is `operaton-q-…`. The statistics of the job (`bytesBilled` and others) are not mapped: they may be unset (see the connector README), so the model leaves them out.
2. The second job inserts `2026-01 | 115.49 | 3` into `sales.audit`; the instance ends.
3. Failure: start with the additional variable `auditTable` = `no_such_table`. The insert fails with `insert into sales.no_such_table failed: HTTP 404 ...`, the job retries and finally becomes an incident in Cockpit. Nothing was written.
4. Retry safety: the job ids and the insert ids come from the instance and the job, so the same job running twice sends the same ids.

Query the emulator directly, for example `curl 'http://127.0.0.1:9050/projects/example-project/datasets/sales/tables/audit/data'`.

## How it works

- `month-end-report.bpmn`: connector id, parameters (`queryName`, `parameters`, `rows`) and the output mapping per task.
- `application.yaml`: the connection `reporting` (emulator endpoint) and the named query `monthly-totals`. A real setup drops `endpoint` and `anonymous`, sets the project and uses Application Default Credentials.
- `ReportData`: builds the query parameters and the audit row; the SQL stays in the configuration.
- `DemoData`: seeds the emulator; delete it for a real project.
- `ExampleApplicationIT`: the happy path and the failing insert, end to end.

## Run the tests

```bash
./mvnw verify    # from connectors/bigquery: the extension's tests and this example's Testcontainers integration test, Docker required
```
