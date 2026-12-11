# ServiceNow connector — example

A monitoring system reports an incident; the process makes sure it has exactly one ServiceNow incident: it adds a work note to the open incident of the same `correlation_id`, or creates one, assigns it to the engineer on call, waits for the resolution and resolves the incident in ServiceNow with it.

## What it shows

- `servicenow` connector, operation `query` with a `filter` map: finds the open incident of the reported incident id before creating a duplicate
- operation `create` with a record map and `bpmnErrorCodes`, so that a rejected incident (HTTP 400 or 403, for example a business rule) ends at an error boundary event instead of an incident in Cockpit
- operation `update` through the delegate bean `${servicenowDelegate}` (assignment), through the connector (resolution with `close_code` and `close_notes`) and as a work note
- one instance with OAuth 2.0 client credentials in `application.yaml`, the secret from the environment, restricted to the table `incident`
- the integration tests: WireMock as ServiceNow (there is no ServiceNow image), PostgreSQL via Testcontainers

## Process model

![Incident to ServiceNow](src/main/resources/bpmn/incident-to-servicenow.png)

`src/main/resources/bpmn/incident-to-servicenow.bpmn`: Incident reported, Find open incident, the gateway Incident exists? leads to Add work note to existing incident and the end Linked to existing incident, or to Create incident, Assign to on-call engineer, Resolve incident (candidate group `engineers`), Close incident and Incident closed. The boundary error event on Create incident catches `BAD_REQUEST` and `FORBIDDEN` and ends at Incident not created. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/servicenow                            # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait # PostgreSQL 5432, fake ServiceNow (WireMock) 8089
./mvnw install -Dmaven.test.skip                    # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; bob/bob resolves, alice/alice reports)
```

The requests land in WireMock: http://localhost:8089/__admin/requests. The stubs are in `wiremock/mappings`: the token endpoint, a query that finds nothing except for the incident `DUP-1` (which finds `INC0010042`), the creation of `INC0010043` and the update of an incident. To talk to a real instance set `SERVICENOW_URL`, `SERVICENOW_CLIENT_ID` and `SERVICENOW_CLIENT_SECRET` (an Application Registry "OAuth API endpoint for external clients" record, client credentials enabled), and change `allowed-tables` and the urgency choices if your instance differs. The throwaway credentials of the fake are `demo-client-id` and `demo-client-secret`.

## Walkthrough

Report an incident from code, for example a controller or a test: `IncidentService.report("INC-1", "Checkout is down", "SEV2", "2", "<sys_id of the on-call user>", "Customers cannot pay")`. The incident id goes into a ServiceNow query and the `correlation_id` field, so `report` accepts only letters, digits, `_` and `-`.

1. New incident: the query finds nothing, `INC0010043` is created and assigned; the process waits at "Resolve incident". The `sys_id` and the number are process variables.
2. Resolved: bob completes the task with a resolution; the incident is set to state 6 (Resolved) with close code and notes. The process ends at "Incident closed".
3. Repeated incident: report `DUP-1`; the query finds `INC0010042`, a work note is added to it and the process ends at "Linked to existing incident" without a task.
4. Rejected incident: if ServiceNow answers 400 or 403 for the create call (for example a business rule in a freeze window) the process ends at "Incident not created" with `createErrorCode` and `createErrorMessage`, which carry the status only, never ServiceNow's text.
5. Outage: a 5xx or a network failure is not modelled; starting the incident fails with the error, and with a job (after a wait state) it retries and finally shows an incident in Cockpit.

## How it works

- `incident-to-servicenow.bpmn`: connector, delegate and boundary event configuration per task.
- `application.yaml`: the ServiceNow instance; the secret comes from the environment.
- `IncidentService`: starts the process; `DemoUsers`: seeds alice, bob and the group `engineers`.

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's integration tests
# IncidentToServiceNowIT: PostgreSQL via Testcontainers, WireMock as ServiceNow
```
