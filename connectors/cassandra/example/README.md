# Apache Cassandra connector - example

A temperature sensor in a cold room sends a reading: the process looks the device up, claims the event so that a
redelivered message is ignored, stores the reading in two query tables with one logged batch, marks the event as stored
and raises an alert when the reading is above the device's limit, using `cassandra-select`, `cassandra-lwt` and
`cassandra-batch`. The engine's own data lives in PostgreSQL, the sensor data in Cassandra.

## What it shows

- `cassandra-select` with `SINGLE_ROW` and `emptyResultErrorCode` (an unknown device is a business outcome caught by an
  error boundary event, not an incident)
- `cassandra-lwt` with `INSERT ... IF NOT EXISTS` as an idempotency guard: the event id is claimed once with the status
  `RECEIVED` and set to `STORED` after the readings are written; a redelivery of a stored event branches to "Duplicate
  ignored" without writing again, a redelivery of a claimed but unfinished event stores the reading
- every write to the claim row is a lightweight transaction: *Mark event stored* is
  `UPDATE ... SET status = 'STORED' ... IF status = 'RECEIVED'`, not a plain `UPDATE`. A plain write after an LWT on the
  same row carries the client's timestamp, the LWT's write the server's Paxos timestamp; with the server's clock ahead
  of the client's, the plain write loses and the row stays `RECEIVED`. Never mix LWT and non-LWT writes on one row
- `cassandra-batch` writing the reading to a time series table and to a latest-value table together, with named
  parameters taken from process variables
- the connection configured with `operaton.extensions.connector.cassandra.connections.default.*`
- bound parameters: values are typed bind values, never part of the CQL text

## Process model

![Sensor reading intake](src/main/resources/bpmn/sensor-reading-intake.png)

Source: [`src/main/resources/bpmn/sensor-reading-intake.bpmn`](src/main/resources/bpmn/sensor-reading-intake.bpmn) (open
it in bpmn.io or the Operaton Modeler). The model has full diagram information, so Cockpit also shows it. Reading
received, *Look up device* (unknown device: Device rejected), *Claim event (once only)*, gateway *Reading still to
store?* (no: Duplicate ignored), *Store reading*, *Mark event stored*, gateway *Over limit?* (yes: Alert raised, no: Reading stored).

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/cassandra                               # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL (engine) and Cassandra (sensors)
docker compose -f example/compose.yaml wait cassandra-init   # the schema from initdb/schema.cql is applied (exit code 0)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Cassandra needs about a minute to be ready; `--wait` waits for it, but not for the one-off schema job, which starts
only then: `wait cassandra-init` blocks until the job has finished and exits with its exit code (non-zero: see
`docker compose -f example/compose.yaml logs cassandra-init`). Credentials (throwaway):
PostgreSQL `operaton` / `operaton` on port 5432. The local Cassandra has no authentication and listens on `127.0.0.1`
port 9042 only; a shared cluster needs `username`, `password` and `tls: true` in `application.yaml`.

## Walkthrough

Start the process `sensor-reading-intake` in Tasklist ("Start process") with the variables `eventId` (string),
`deviceId` (string), `ts` (string, ISO-8601 with an offset, for example `2026-12-24T10:15:30Z`) and `reading` (double).

- `d-100` (cold room, limit 8.0) with `reading` 4.5: ends in "Reading stored"; `SELECT * FROM sensors.readings` and
  `sensors.latest_readings` (`docker compose -f example/compose.yaml exec cassandra cqlsh`) show the reading.
- `d-100` with `reading` 11.25: ends in "Alert raised" (the reading is stored as well).
- `d-200` (boiler, limit 90.0) with `reading` 11.25: ends in "Reading stored".
- The same `eventId` a second time: ends in "Duplicate ignored" and `readings` still has one row for it.
- `d-999`: ends in "Device rejected"; the event is not claimed.

## Retry safety

The batch writes by primary key (`device_id`, `ts`), so running it again with the same inputs overwrites the same rows:
the writes are idempotent. The claim carries a status. `INSERT ... IF NOT EXISTS` stores `RECEIVED`; when the claim is
not applied, the `existing` row says how far the earlier attempt got. `STORED` (set by *Mark event stored* after the
batch) means the reading is safe: "Duplicate ignored". `RECEIVED` means an earlier attempt claimed the event and failed
before it finished, so the process stores the reading again (idempotent) and marks the event. Marking is conditional
(`IF status = 'RECEIVED'`): when it is not applied (`markedStored` is `false`), a concurrent attempt for the same event
has already set `STORED`, which is the state this step wants, so the process goes on; the status only ever moves from
`RECEIVED` to `STORED`. No failure between the
steps loses a reading or stores it twice; a retry of any step is safe. The test `aClaimedButUnfinishedEventIsCompletedByItsRedelivery`
simulates the failed attempt.

## How it works

- The four service tasks in [`sensor-reading-intake.bpmn`](src/main/resources/bpmn/sensor-reading-intake.bpmn) are
  connector calls (`cassandra-select`, `cassandra-lwt` twice, `cassandra-batch`); the error boundary
  event catches the `emptyResultErrorCode` of the device lookup.
- Connection: [`application.yaml`](src/main/resources/application.yaml)
  (`operaton.extensions.connector.cassandra.connections.default.*`); the engine database is `spring.datasource`.
- Schema: [`initdb/schema.cql`](initdb/schema.cql), applied by the `cassandra-init` service of `compose.yaml`.
- The connector registers through the starter's auto-configuration; no Java code is needed.
- [`ExampleApplicationIT`](src/test/java/io/github/kthoms/operaton/connector/cassandra/example/ExampleApplicationIT.java)
  runs the cases of the walkthrough against Testcontainers.

## Run the tests

```bash
./mvnw verify                 # from connectors/cassandra: the extension's tests and the example's Testcontainers integration tests, Docker required
```
