# Jira connector — example

An incident is reported; the process makes sure it has exactly one Jira ticket: it comments on an open ticket of the incident, or creates one, assigns it to the engineer on call, waits for the resolution and closes the ticket with it.

## What it shows

- `jira-search-issues` (connector) to find an open ticket by the label `incident-<id>` before creating a duplicate
- `jira-create-issue` (connector) with a summary, a multi-line description (sent as Atlassian Document Format), a priority and a label, and `bpmnErrorOn` so that a rejected ticket ends at an error boundary event instead of an incident
- `jira-assign-issue` through the delegate bean `${jiraAssignIssueDelegate}`
- `jira-transition-issue` (connector) that closes the ticket by the transition name `Done` and adds the resolution as a comment
- `jira-add-comment` (connector) on the existing ticket
- one Jira instance in `application.yaml`, the token from the environment
- the integration tests: WireMock as Jira Cloud, PostgreSQL via Testcontainers

## Process model

![Incident ticket](src/main/resources/bpmn/incident-ticket.png)

`src/main/resources/bpmn/incident-ticket.bpmn`: Incident reported, Find open ticket, the gateway Ticket exists? leads to Comment on existing ticket and the end Linked to existing ticket, or to Create ticket, Assign to on-call engineer, Resolve incident (candidate group `engineers`), Close ticket and Incident closed. The boundary error event on Create ticket catches `JIRA_BAD_REQUEST` and `JIRA_FORBIDDEN` and ends at Ticket not created. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/jira                                    # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432, fake Jira Cloud (WireMock) 8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; bob/bob resolves, alice/alice reports)
```

The requests land in WireMock: http://localhost:8089/__admin/requests. The stubs are in `wiremock/mappings`: a search finds nothing, except for the incident `DUP-1`, which finds the ticket `OPS-42`. To talk to a real Jira Cloud set `JIRA_BASE_URL`, `JIRA_EMAIL` and `JIRA_API_TOKEN`, and change the project key `OPS` and the transition name `Done` in the model to yours.

## Walkthrough

Report an incident from code, for example a controller or a test: `IncidentService.report("INC-1", "Checkout is down", "SEV2", "High", "acc-oncall", "Customers cannot pay")`. The incident id goes into a JQL string and a Jira label, so `report` accepts only letters, digits, `_` and `-`.

1. New incident: the search finds nothing, the ticket `OPS-43` is created and assigned; the process waits at "Resolve incident". The key and the URL are process variables.
2. Resolved: bob completes the task with a resolution; the ticket is moved by the transition `Done` and the resolution is added as a comment. The process ends at "Incident closed".
3. Repeated incident: report `DUP-1`; the search finds `OPS-42`, a comment is added to it and the process ends at "Linked to existing ticket" without a task.
4. Rejected ticket: if Jira answers 400 or 403 for the create call (for example an unknown priority name) the process ends at "Ticket not created" with `ticketErrorCode` and `ticketErrorMessage`, which names the rejected fields.
5. Outage: a 5xx or a network failure is not modelled; starting the incident fails with the error, and with a job (after a wait state) it retries and finally shows an incident in Cockpit.

## How it works

- `incident-ticket.bpmn`: connector, delegate and boundary event configuration per task.
- `application.yaml`: the Jira instance; the secret comes from the environment.
- `IncidentService`: starts the process; `DemoUsers`: seeds alice, bob and the group `engineers`.

## Run the tests

```bash
./mvnw verify   # from the extension's root: its tests and the example's integration tests
# IncidentTicketIT: PostgreSQL via Testcontainers, WireMock as Jira Cloud
```
