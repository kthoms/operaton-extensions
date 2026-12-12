# PagerDuty connector: example

A deployment-incident process: a failed deployment pages the on-call engineer through PagerDuty, the engineer investigates in a user task and the process resolves the incident with the same dedup key.

## What it shows

- A `trigger` event from a service task (the `pagerduty` connector), with custom details.
- A user task in between.
- A `resolve` event through the `PagerDutyDelegate`.

## Process model

![Deployment incident](src/main/resources/bpmn/deployment-incident.png)

Start event `Deployment failed` -> service task `Page on-call engineer` (connector `pagerduty`, operation `trigger`) -> user task `Investigate the failed deployment` -> service task `Resolve the incident` (class `PagerDutyDelegate`, operation `resolve`) -> end event `Incident resolved`.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/pagerduty
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
export PAGERDUTY_ROUTING_KEY=<your integration key>  # optional: the example value is a throwaway
./mvnw -pl example spring-boot:run
```

Cockpit / Tasklist: http://localhost:8080 (demo / demo). Start process `deployment-incident` with the variables `summary` and `deploymentId`, then complete the investigation task.

## Walkthrough

Happy path: the process pages PagerDuty, waits for the investigation task and resolves the incident with the deployment id as dedup key. Error path: when PagerDuty rejects the event (HTTP 400), the service task raises an incident in the engine instead of continuing silently.

## How it works

- [`deployment-incident.bpmn`](src/main/resources/bpmn/deployment-incident.bpmn): the model; the routing key is configuration, the parameters come from process variables.
- [`ExampleApplication`](src/main/java/io/github/kthoms/operaton/connector/pagerduty/example/ExampleApplication.java): registers the `PagerDutyPlugin` bean with the routing key and base URL from `application.yaml`.
- [`DeploymentIncidentIT`](src/test/java/io/github/kthoms/operaton/connector/pagerduty/example/DeploymentIncidentIT.java): the end-to-end test.

## Test it

```bash
./mvnw verify
```

The integration test needs Docker: it starts PostgreSQL in a Testcontainer and a WireMock server that stands in for the hosted PagerDuty API (the example credentials are throwaway values).
