# SLA Deadlines Plugin - example

A support desk handles tickets: the first response is promised within 4 hours and the resolution within 24 hours; when the first response is late, the ticket is escalated and the breach is counted for the operations dashboard.

## What it shows

- The starter (`sla-deadlines-plugin-spring-boot-starter`) with no configuration at all: the SLAs are `sla.*` properties in the BPMN file.
- A `SlaBreachListener` bean (`FirstResponseEscalation`) that raises the priority of the late task and sets a process variable.
- The counter `operaton_sla_breaches_total` on `/actuator/prometheus`, registered by the starter in the application's `MeterRegistry`.
- The breach job of a task that is completed in time is removed, the resolution SLA stays armed after a first-response breach.

## Process model

![Support ticket](src/main/resources/bpmn/support-ticket.png)

`src/main/resources/bpmn/support-ticket.bpmn`: Ticket received, Triage ticket (SLA `first-response`, `PT4H`), Resolve ticket, Ticket closed. The process carries the SLA `resolution`, `PT24H`. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd plugins/sla-deadlines                                    # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait         # PostgreSQL on 127.0.0.1:5432 (user, password and database: operaton)
./mvnw install -Dmaven.test.skip                            # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo), metrics: http://localhost:8080/actuator/prometheus
```

## Walkthrough

Happy path: start the process `support-ticket` with business key `T-1001` (Cockpit, or `POST /engine-rest/process-definition/key/support-ticket/start`), complete "Triage ticket" and "Resolve ticket" in Tasklist. The two breach jobs (due in 4 h and 24 h) exist after the start, one is left after the triage and none after the end; `SupportTicketSlaIT` asserts that through the `ManagementService`. The task SLA is an engine timer (found by process instance id); the process SLA is a job that carries the instance id only in its configuration.

Error path: leave "Triage ticket" open for 4 hours (or move the clock in a test, as `SupportTicketSlaIT` does). The application log shows a line starting with `sla.breach sla=first-response`, the task has priority 100, the instance has the variable `firstResponseBreached=true`, and `/actuator/prometheus` shows `operaton_sla_breaches_total{...,scope="TASK",sla="first-response"} 1.0`. The ticket goes on; the 24-hour timer is still armed and breaches the `resolution` SLA the same way if the ticket is not closed in time.

## How it works

| Where | What |
|---|---|
| `support-ticket.bpmn`, `<process>` and `triageTicket` | `sla.name` and `sla.duration` extension properties |
| `FirstResponseEscalation` | a `SlaBreachListener` bean; the starter hands it every breach |
| `application.yaml` | PostgreSQL, the Prometheus endpoint; nothing for the plugin |
| the starter on the classpath with Micrometer and Actuator | registers the plugin and the counter listener |

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify               # Testcontainers (PostgreSQL); on Colima export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```
