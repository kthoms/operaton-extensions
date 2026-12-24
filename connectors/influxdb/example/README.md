# InfluxDB connector - example

A machine check: a process is started for a machine, queries the mean temperature of the last hour with `influxdb-query`,
and when it is above a threshold writes a maintenance marker point with `influxdb-write`. The engine's own data lives in
PostgreSQL, the sensor data in InfluxDB. The write is safe to run again (see "Retry safety").

## What it shows

- `influxdb-query` with a Flux query that is a literal in the model and a `params` map: the machine name is a value, never
  part of the Flux text (a hostile name is just a machine without readings)
- `influxdb-write` with a point built from process variables, with `tags`, `fields` and a `timestamp`
- the connection configured with `operaton.extensions.connector.influxdb.connections.default.*`
- a business outcome (no readings, within limits) that is a path through the model, not an incident

## Process model

![Machine check](src/main/resources/bpmn/machine-check.png)

Source: [`src/main/resources/bpmn/machine-check.bpmn`](src/main/resources/bpmn/machine-check.bpmn) (open it in bpmn.io
or the Operaton Modeler). The model has full diagram information, so Cockpit also shows it. Check requested, *Query last
hour of readings*, gateway *Readings found?* (no: No readings), gateway *Mean above threshold?* (no: Within limits),
*Write maintenance marker*, Marker written.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/influxdb                                # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL (engine) and InfluxDB (organisation plant, bucket sensors)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo); InfluxDB UI: http://localhost:8086 (operaton / operaton-throwaway)
```

Credentials (throwaway, for the compose services only): PostgreSQL `operaton` / `operaton` on port 5432; InfluxDB user
`operaton` / `operaton-throwaway`, API token `example-throwaway-token-0123456789`, on port 8086. Both ports listen on
loopback only. Outside this example use your own token, from the environment (`INFLUXDB_TOKEN` overrides it here).

## Walkthrough

Write a few readings (the timestamps are seconds, `precision=s`):

```bash
now=$(date +%s)
curl -sS -X POST "http://localhost:8086/api/v2/write?org=plant&bucket=sensors&precision=s" \
  -H "Authorization: Token example-throwaway-token-0123456789" \
  --data-binary "temperature,machine=press-1 celsius=71 $((now-1800))
temperature,machine=press-1 celsius=79 $((now-600))"
```

Start the process `machine-check` in Tasklist ("Start process") with the variables `machine` (string, `press-1`),
`threshold` (double, `70`) and `checkedAt` (string, an ISO-8601 instant with an offset and at most millisecond
resolution, for example `2026-03-04T10:15:30.123Z`; the connector refuses a finer timestamp instead of truncating it).

- `press-1` with threshold 70: the mean is 75, so it ends in "Marker written"; the `maintenance_marker` measurement in
  the `sensors` bucket now holds a point with `mean_celsius` and `threshold_celsius`.
- `press-1` with threshold 80: ends in "Within limits".
- a machine without readings in the last hour: ends in "No readings".
- start without the `machine` variable: starting the process fails with an error naming the variable, and no process
  instance is left behind.

## Retry safety

The connector's InfluxDB write is not part of the engine transaction. If a later step fails, the engine rolls back and
the job is retried, but what InfluxDB already stored stays. The marker point carries the process's `checkedAt` as its
timestamp and the machine as a tag, so a second run writes the same series and timestamp and InfluxDB overwrites the
point: there is still one marker. A point without a timestamp would get the server's time and be duplicated.

## How it works

- Query and write: the two service tasks in `machine-check.bpmn`.
- Connection: `src/main/resources/application.yaml`; the engine database is `spring.datasource`.
- The connector registers through the starter's auto-configuration; no Java code is needed.

## Run the tests

```bash
./mvnw -pl example verify    # from connectors/influxdb; Docker is needed (PostgreSQL and InfluxDB via Testcontainers)
```

`ExampleApplicationIT` seeds readings into a real InfluxDB 2.7 and runs the process for a machine above the threshold
(and checks the marker in InfluxDB), within it, without readings, with a hostile machine name and without the
`machine` variable.
