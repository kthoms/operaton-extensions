# Micrometer Metrics Plugin — example

An order fulfillment process runs on Spring Boot and PostgreSQL; the plugin exposes its engine metrics, job backlog, incidents and
instance counters on `/actuator/prometheus`, Prometheus scrapes them and a provisioned Grafana dashboard shows them.

## What it shows

- The starter with a Prometheus registry: one dependency, properties under `operaton.extensions.plugin.micrometer-metrics`.
- Counters for started and ended orders, gauges for running orders, the job backlog and open incidents.
- An error path: an order with an unknown article fails its job without retries and shows up as an incident.

## Process model

![Order fulfillment](src/main/resources/bpmn/order-fulfillment.png)

`src/main/resources/bpmn/order-fulfillment.bpmn`: Order received, Validate order (async service task, one try), gateway
"Large order?" (amount above 1000 goes to the user task Approve order), Ship order, Order shipped. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker (Compose).

## Run it

```bash
cd plugins/micrometer-metrics                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait        # PostgreSQL :5432, Prometheus :9090, Grafana :3000
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
# Metrics:            http://localhost:8080/actuator/prometheus
# Prometheus:         http://localhost:9090      Grafana: http://localhost:3000 (admin / admin), dashboard "Operaton"
```

Throwaway credentials: PostgreSQL `operaton`/`operaton`, Grafana `admin`/`admin`. Prometheus reaches the application on the
host through `host.docker.internal:8080` (set via `extra_hosts` to `host-gateway`).

The application listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}`). With Colima, Prometheus reaches the application on `127.0.0.1` as before (the target `host.docker.internal:8080` is `up`; verified there). On Linux with Docker Engine, `host-gateway` resolves to the bridge gateway address according to Docker's documentation (the daemon's `host-gateway-ip`, [Docker docs](https://docs.docker.com/reference/cli/dockerd/)), which a `127.0.0.1`-bound application does not listen on; the step below follows from that and was not run on Linux. With Docker Desktop this was not tried. If Prometheus cannot reach the application, start it with `SERVER_ADDRESS` set to the address the target resolves to, so that only containers on the host reach it:

```bash
SERVER_ADDRESS=$(docker network inspect bridge -f '{{(index .IPAM.Config 0).Gateway}}') ./mvnw -pl example spring-boot:run   # typically 172.17.0.1
```

Cockpit and the metrics are then at that address instead of `localhost` (Prometheus and Grafana stay on `127.0.0.1`).

## Walkthrough

An `OrderSimulator` (switch off with `example.simulator.enabled=false`) starts an order every two seconds: every third is large
and waits for approval (the simulator approves after a few seconds), every seventh has an unknown article and ends as a
`failedJob` incident. Watch the Grafana panels: started/ended per minute, running instances, job backlog, open incidents.
Resolve it in Cockpit (Incidents, retry after fixing the article variable) or cancel the instance: `operaton_incidents_open`
drops and `operaton_incidents_resolved_total` / `operaton_incidents_deleted_total` rise.

## How it works

- `application.yaml`: exposes the `prometheus` endpoint, history level `full` (needed for incident counters) and the plugin properties
  (`running-instances-enabled` is switched on for the instances gauge).
- `ValidateOrderDelegate` throws for an unknown article; `OrderSimulator` produces the load.
- `compose/prometheus.yml` and `compose/grafana/` hold the scrape config, data source and the dashboard JSON.

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify          # Testcontainers (PostgreSQL), Docker required
```

`OrderMetricsIT` runs happy and error orders end to end and asserts the metric values on `/actuator/prometheus`.
