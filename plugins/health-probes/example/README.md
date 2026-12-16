# Health Probes Plugin: example

An order-fulfillment service runs on Spring Boot and PostgreSQL behind Kubernetes-style liveness and readiness probes;
the plugin makes readiness fail while the job executor is stopped, orders pile up without retries, or the database stops
answering, and keeps liveness up when only the database is gone.

## What it shows

- The starter with one dependency and properties under `operaton.extensions.plugin.health-probes`.
- `/actuator/health/liveness` (job executor only) and `/actuator/health/readiness` (job executor, database, deployments,
  failed jobs), each answering 200 or 503.
- An error path: orders with an unknown article fail their job without retries; a third stuck order makes the service
  not ready.
- A database that does not answer: the probe still answers within the one-second database time-out.

## Process model

![Order fulfillment](src/main/resources/bpmn/order-fulfillment.png)

`src/main/resources/bpmn/order-fulfillment.bpmn`: Order received, Validate order (asynchronous, one try), Ship order,
Order shipped. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker (Compose).

## Run it

```bash
cd plugins/health-probes                                      # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait        # PostgreSQL on :5432
./mvnw install -Dmaven.test.skip                           # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit: http://localhost:8080 (demo / demo)
curl -i http://localhost:8080/actuator/health/liveness
curl -i http://localhost:8080/actuator/health/readiness
```

Throwaway credentials: PostgreSQL `operaton`/`operaton`, Cockpit `demo`/`demo`.

## Walkthrough

1. Both probes answer `200` with `"status":"UP"`; the readiness answer lists the checks `jobExecutor`, `database`,
   `deployments` and `failedJobs` with their status and detail.
2. Happy path: start an order with the REST API or Tasklist (`order-fulfillment`, variable `sku` = `SKU-1`); it ends at
   "Order shipped".
3. Error path: start three orders with `sku` = `UNKNOWN`. Each fails "Validate order" without retries. After the third,
   readiness answers `503` with "more than 2 jobs without retries left (threshold 2)" while liveness stays `200`. Cancel the three
   instances in Cockpit and readiness returns to `200`.
4. Database outage: `docker compose -f example/compose.yaml pause postgres`. Within about a second (the database time-out) readiness answers `503`
   ("timed out after 1000 ms") and liveness stays `200`, so Kubernetes stops sending traffic but does not restart the pod.
   `docker compose -f example/compose.yaml unpause postgres` and readiness recovers.

## How it works

- `application.yaml`: required process definition key `order-fulfillment`, failed-job threshold 2, database time-out 1 s,
  liveness `jobExecutor`, readiness `jobExecutor,database,deployments,failedJobs`, and `show-details: always` so the reasons
  are visible in the answers (production: `when-authorized`, the probes need only the status code).
- `ValidateOrderDelegate` throws for the article `UNKNOWN`; the model's `failedJobRetryTimeCycle` of `R1/PT0S` leaves the
  failed job without retries immediately.
- A Kubernetes container spec for the probes (with `timeoutSeconds` above the check time-outs) is in the plugin README under "Usage".
- The default result cache of 5 s applies when you run it, so a change shows up in the probes within about five seconds; the
  integration test sets `cache-ttl=0s` to see each change at once.

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify          # Testcontainers (PostgreSQL), Docker required
```

`OrderProbesIT` runs an order end to end and asserts the HTTP status and body of both probes with the job executor stopped,
with three stuck orders, and with the PostgreSQL container paused (`docker pause`).
