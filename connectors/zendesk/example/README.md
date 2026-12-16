# Zendesk connector — example

A customer complaint is received; the process makes sure it has exactly one Zendesk ticket: it adds an internal note to an open ticket of the complaint, or opens a ticket for the customer, waits for the support agent to approve the solution, sends the solution to the customer as a public comment and solves the ticket.

## What it shows

- `zendesk-search-tickets` (connector) to find an open ticket by the tag `complaint-<id>` before creating a duplicate; the fixed part (`status<solved`) is the `query`, the complaint tag is a bound `filter` value (an `operaton:map`), never concatenated into the query
- `zendesk-create-ticket` (connector) with the customer as requester, a priority, a type and tags, and `bpmnErrorOn` so that a rejected ticket ends at an error boundary event instead of an incident
- `zendesk-add-comment` (connector) as an internal note (`public=false`) on the existing ticket and as the public comment with the solution
- `zendesk-update-ticket` through the delegate bean `${zendeskUpdateTicketDelegate}` that solves the ticket
- one Zendesk instance in `application.yaml`, the token from the environment
- the integration tests: WireMock as the Zendesk Support API, PostgreSQL via Testcontainers

## Process model

![Complaint ticket](src/main/resources/bpmn/complaint-ticket.png)

`src/main/resources/bpmn/complaint-ticket.bpmn`: Complaint received, Find existing ticket, the gateway Ticket exists? leads to Comment on existing ticket and the end Linked to existing ticket, or to Open ticket, Approve solution (candidate group `support`) and the gateway Solution approved?. An approved solution is sent with Send solution to customer, then Solve ticket and Complaint solved; a rejected one gets an internal note (Add internal note) and ends at Solution rejected. The boundary error event on Comment on existing ticket catches `ZENDESK_NOT_FOUND` (Ticket not found), the one on Open ticket `ZENDESK_UNPROCESSABLE` (Ticket rejected). Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/zendesk                                 # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432, fake Zendesk (WireMock) 8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; bob/bob approves solutions, alice/alice is a second agent)
```

The requests land in WireMock: http://localhost:8089/__admin/requests. The stubs are in `wiremock/mappings`, in the shapes of the Zendesk API reference: a search finds nothing, except for the complaint `DUP-1`, which finds the ticket 4321, and `GONE-1`, which finds the ticket 404 that Zendesk no longer has; creating a ticket for the customer `blocked@example.test` is answered with a validation error; every other ticket is created with the id 35436. The throwaway credentials of the demo are `bot@example.test` and `demo-api-token` (in `application.yaml`). To talk to a real Zendesk account remove `base-url` and set `subdomain` of the instance (or the environment variables `ZENDESK_EMAIL` and `ZENDESK_API_TOKEN`, and `ZENDESK_BASE_URL` for a host-mapped account), and change the candidate group `support` in the model to yours.

## Walkthrough

Report a complaint from code, for example a controller or a test: `ComplaintService.report("C-1", "customer@example.test", "Casey Customer", "Parcel arrived damaged", "The box was crushed")`. The complaint id goes into a Zendesk tag and a search filter, so `report` accepts only letters, digits, `_` and `-`.

1. New complaint: the search finds nothing, the ticket 35436 is created with the customer as requester and the tags `complaint` and `complaint-c-1`; the process waits at "Approve solution". The ticket id and the URL are process variables.
2. Approved: bob completes the task with `approved=true` and the text `solution`; the text is added to the ticket as a public comment, the delegate solves the ticket and tags it `solved-by-process`. The process ends at "Complaint solved".
3. Not approved: bob completes the task with `approved=false`; an internal note is added, the ticket stays open and the process ends at "Solution rejected".
4. Repeated complaint: report `DUP-1`; the search finds the ticket 4321, an internal note is added to it and the process ends at "Linked to existing ticket" without a task.
5. Ticket gone: report `GONE-1`; Zendesk answers 404 for the note, and the process ends at "Ticket not found" with `errorCode` and `errorMessage`.
6. Rejected ticket: if Zendesk answers 422 for the create call (here the customer `blocked@example.test`) the process ends at "Ticket rejected" with `errorCode` and `errorMessage`, which names the rejected fields.
7. Outage: a 5xx or a network failure is not modelled; starting the complaint fails with the error, and with a job (after a wait state) it retries and finally shows an incident in Cockpit.

## How it works

- `complaint-ticket.bpmn`: connector, delegate and boundary event configuration per task.
- `application.yaml`: the Zendesk instance; the secret comes from the environment.
- `ComplaintService`: starts the process; `DemoUsers`: seeds alice, bob and the group `support`.

## Run the tests

```bash
./mvnw verify   # from the extension's root: its tests and the example's integration tests
# ComplaintTicketIT: PostgreSQL via Testcontainers (data directory on tmpfs), WireMock as the Zendesk Support API
```
