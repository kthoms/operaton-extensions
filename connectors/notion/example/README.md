# Notion connector — example

A support team escalates a customer problem: the process makes sure the escalation has exactly one page in the team's Notion database, waits for an engineer to resolve it, marks the page done and appends the resolution to it.

## What it shows

- `notion` connector, operation `createPage`: page properties from process variables (`properties` with a `propertyTypes` map), the description as the page text, and `dedupeBy: Ticket`, which looks for a page of the same ticket first, so a repeated report or a job retry does not create a second page
- `bpmnErrorCodes` on `createPage`, so that a page Notion rejects (`validation_error`, `restricted_resource`) ends at an error boundary event instead of an incident in Cockpit
- operation `updatePage` through the delegate bean `${notionDelegate}` (status `Done`) and operation `appendBlocks` through the connector (a paragraph with the resolution)
- one workspace in `application.yaml` with the integration token from the environment
- the integration tests: WireMock as the Notion API (there is no Notion image), PostgreSQL via Testcontainers; the 429 rate limit with `Retry-After` is part of them

## Process model

![Escalation to Notion](src/main/resources/bpmn/escalation-to-notion.png)

`src/main/resources/bpmn/escalation-to-notion.bpmn`: Escalation reported, Create escalation page, Resolve escalation (candidate group `engineers`), Mark page done, Append resolution and Escalation closed. The boundary error event on Create escalation page catches `VALIDATION_ERROR` and `RESTRICTED_RESOURCE` and ends at Escalation not recorded. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/notion                                # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait # PostgreSQL 5432, fake Notion API (WireMock) 8089
./mvnw install -Dmaven.test.skip                    # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; bob/bob resolves, alice/alice reports)
```

The requests land in WireMock: http://localhost:8089/__admin/requests. The stubs are in `wiremock/mappings`: a database query that finds nothing except for the ticket `DUP-1` (which finds an existing page), the creation of a page, the update of a page and the appending of a block. To talk to the real API set `NOTION_BASE_URL=https://api.notion.com` and `NOTION_TOKEN` (the secret of an internal integration that is connected to the database), and replace the database id in the BPMN file with your own; the database needs the properties `Name` (title), `Ticket` (text), `Severity` (select) and `Status` (status). The throwaway token of the fake is `secret_demo_token`.

## Walkthrough

Report an escalation from code, for example a controller or a test: `EscalationService.escalate("INC-1", "Checkout is down", "High", "Customers cannot pay")`.

1. New escalation: the query finds no page with `Ticket` = `INC-1`, the page is created with the title, ticket, severity and the description as text; the process waits at "Resolve escalation". The page id and URL are process variables.
2. Resolved: bob completes the task with a resolution; the page gets `Status` = `Done` and a paragraph "Resolution: ...". The process ends at "Escalation closed".
3. Repeated escalation: report `DUP-1`; the query finds the existing page, nothing is created (`pageCreated` is `false`) and the process continues with that page.
4. Rejected page: if Notion answers `validation_error` or `restricted_resource` for the create call (for example the integration is not connected to the database) the process ends at "Escalation not recorded" with `createErrorCode` and `createErrorMessage`, which carry the status and Notion's error code only, never Notion's text.
5. Rate limit: on HTTP 429 the connector waits for `Retry-After` (at most `max-retry-wait`) and repeats the call; the page is only created once because Notion did not process the limited request.
6. Outage: a 5xx or a network failure is not modelled; starting the escalation fails with the error, and with a job (after a wait state) it retries and finally shows an incident in Cockpit. A failed create is not repeated inside the call, because the page may exist: the retry of the job finds it through `dedupeBy`.

## How it works

- `escalation-to-notion.bpmn`: connector, delegate and boundary event configuration per task.
- `application.yaml`: the Notion workspace; the token comes from the environment.
- `EscalationService`: starts the process; `DemoUsers`: seeds alice, bob and the group `engineers`.

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's integration tests
# EscalationToNotionIT: PostgreSQL via Testcontainers, WireMock as the Notion API
```
