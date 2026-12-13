# PagerDuty connector: example

A deployment-incident process: a failed deployment pages the on-call engineer through PagerDuty, the engineer investigates in a user task and the process resolves the incident with the same dedup key.

## What it shows

- A `trigger` event from a service task (the `pagerduty` connector), with severity, source and custom details, and the deployment id as dedup key.
- A user task in between.
- A `resolve` event through the `PagerDutyDelegate` with the same dedup key, writing `resolveStatus`, `resolveMessage` and `resolveDedupKey`.
- The starter `pagerduty-connector-spring-boot-starter`: the plugin, registry and delegate come from the `operaton.extensions.connector.pagerduty` properties in `application.yaml`.
- A rejected event (HTTP 400) failing the service task with the operation and the status in the message, and a rate-limited one (HTTP 429) that is retried inside the call before it fails.
- The integration test: the whole process against PostgreSQL with a WireMock container standing in for the PagerDuty Events API (there is no PagerDuty emulator image; the stubs follow the Events API v2 reference).

## Process model

![Deployment incident](src/main/resources/bpmn/deployment-incident.png)

Start event `Deployment failed` -> service task `Page on-call engineer` (connector `pagerduty`, operation `trigger`) -> user task `Investigate the failed deployment` -> service task `Resolve the incident` (class `PagerDutyDelegate`, operation `resolve`) -> end event `Incident resolved`. Open `src/main/resources/bpmn/deployment-incident.bpmn` in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/pagerduty                              # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait  # PostgreSQL 5432, fake PagerDuty Events API (WireMock) 8089
./mvnw install -Dmaven.test.skip                     # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

PagerDuty is played by WireMock on http://localhost:8089 with a throwaway routing key (`abc123def456ghi789jkl012mno345pq`); PostgreSQL uses the throwaway database, user and password `operaton` (`compose.yaml`, `application.yaml`). The requests WireMock received are at http://localhost:8089/__admin/requests. The stubs are in `wiremock/mappings`: `POST /v2/enqueue` answers HTTP 202 `{"status":"success","message":"Event processed","dedup_key":"<the request's dedup key>"}`, except for the dedup key `deploy-rejected`, which is answered with HTTP 400 `{"status":"invalid event","message":"Event object is invalid","errors":[...]}`, and `deploy-throttled`, which is always answered with HTTP 429 and `Retry-After: 0`. The process uses no change events, so `/v2/change/enqueue` is not stubbed.

To use the real API set `PAGERDUTY_BASE_URL=https://events.pagerduty.com` and `PAGERDUTY_ROUTING_KEY` (the integration key of an Events API v2 integration on a service). Set both together: `application.yaml` falls back to WireMock for each one separately, so a real key set alone would be sent to WireMock and kept in its request journal.

## Walkthrough

Start process `deployment-incident` in Tasklist ("Start process", then add the variables as String) or from code with the variables `summary` (for example `Deployment of order-service 4.2 failed`) and `deploymentId` (for example `deploy-42`).

1. Happy path: the connector sends `trigger` with `dedup_key` `deploy-42`, severity `critical`, source `operaton-deployment` and the custom detail `deploymentId`; WireMock answers 202 and `pageStatus` is `success`. The process waits at "Investigate the failed deployment".
2. Resolved: complete the task in Tasklist; the delegate sends `resolve` with the same `dedup_key` `deploy-42`, `resolveStatus`, `resolveMessage` and `resolveDedupKey` are set and the process ends at "Incident resolved". Check both requests (with the routing key) at http://localhost:8089/__admin/requests.
3. Error path: start the process with `deploymentId` = `deploy-rejected`. WireMock answers HTTP 400 and the connector fails the service task with `PagerDuty trigger failed with HTTP 400: Event object is invalid; <PagerDuty's errors> (not retryable)`. The task runs synchronously in the start, so starting the process fails with that error and no instance is created; a 4xx other than 429 is never retried. With `deploymentId` = `deploy-throttled` the 429 is retried inside the call (`max-retries`, default 2, so three requests) and then fails the start with `... HTTP 429 ... (retryable)`.

## How it works

- [`deployment-incident.bpmn`](src/main/resources/bpmn/deployment-incident.bpmn): the model; the routing key is configuration, the parameters come from process variables.
- [`application.yaml`](src/main/resources/application.yaml): the starter's properties (routing key and base URL from the environment, with the fake as default).
- [`ExampleApplication`](src/main/java/io/github/kthoms/operaton/connector/pagerduty/example/ExampleApplication.java): only starts Spring Boot; the starter registers the `PagerDutyPlugin` and the delegate bean `pagerDutyDelegate`.
- [`wiremock/mappings`](wiremock/mappings): the fake PagerDuty of `compose.yaml` and of the test.
- [`DeploymentIncidentIT`](src/test/java/io/github/kthoms/operaton/connector/pagerduty/example/DeploymentIncidentIT.java): the end-to-end test.

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's integration tests
# DeploymentIncidentIT: PostgreSQL and WireMock (the same mappings as compose.yaml) via Testcontainers
```
