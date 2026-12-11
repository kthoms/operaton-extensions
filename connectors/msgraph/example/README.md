# Microsoft Graph connector — example

A contract approval process: legal approves a signed contract, the process files the PDF in a SharePoint library and announces it in a Teams channel; a rejection mails the author.

## What it shows

- `msgraph-drive-upload` and `msgraph-teams-post-message` as connectors in a BPMN process, `msgraph-mail-send` through its delegate bean (`${mailSendDelegate}`)
- a file variable uploaded to SharePoint with `conflictBehavior=fail`, and the resulting `409` caught as the BPMN error `MSGRAPH_CONFLICT` by an error boundary event (`bpmnErrorOn`)
- two accounts in `application.yaml`: `contracts` (application permissions, client secret) for files and mail, and `teams` (a refresh token of a service user), because Graph does not let an application post channel messages
- an incident when Graph stays unavailable after the bounded retries

## Process model

![Contract approval](src/main/resources/bpmn/contract-approval.png)

`src/main/resources/bpmn/contract-approval.bpmn`: Signed contract received, Approve contract (candidate group `legal`), Approved?, then File signed contract (async; error boundary "Name taken" leads to Resolve filing conflict), Notify Teams channel, Contract filed; or Mail rejection to author, Contract rejected. Open the file in bpmn.io or Cockpit to see it.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/msgraph                                 # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, WireMock as a fake Microsoft 365 on 8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; bob/bob approves, alice/alice submits)
```

Without further configuration the example talks to the WireMock stub: it answers the token request, the upload, the Teams message and the mail with canned documents, and records every request at `http://localhost:8089/__admin/requests`. To run against a real tenant, skip the `graph` service and set these environment variables (see `application.yaml`): `MSGRAPH_TENANT_ID`, `MSGRAPH_CLIENT_ID`, `MSGRAPH_CLIENT_SECRET`, `MSGRAPH_AUTHORITY=https://login.microsoftonline.com`, `MSGRAPH_BASE_URL=https://graph.microsoft.com/v1.0`, `MSGRAPH_SITE_ID`, `MSGRAPH_MAIL_USER`, `MSGRAPH_TEAMS_REFRESH_TOKEN`, `MSGRAPH_TEAM_ID`, `MSGRAPH_CHANNEL_ID`. The app registration needs the application permissions `Files.ReadWrite.All` (or `Sites.ReadWrite.All`) and `Mail.Send`, and the user behind the refresh token the delegated permission `ChannelMessage.Send` (with `offline_access`).

## Walkthrough

Start an approval from code, for example a REST controller or a test, with `ContractService.submit("C-100", "nda.pdf", bytes, "alice@contoso.com")`.

1. Happy path: bob finds "Approve contract" in Tasklist and completes it with `approved = true`. The PDF is uploaded to `Contracts/C-100/nda.pdf` in the library (the variable `filedUrl` holds its SharePoint URL) and the channel gets a message with the link.
2. Rejection: `approved = false`; the author gets a mail from the shared mailbox and nothing is filed.
3. Name conflict: when the library already holds `Contracts/C-100/nda.pdf` Graph answers 409, the process leaves "File signed contract" through the error boundary event and waits in "Resolve filing conflict"; the variable `filingProblem` holds the error message (HTTP status, Graph error code, request-id; never Graph's free text).
4. Outage: when Graph keeps answering 429 the connector retries (`max-retries`); a 503 on this upload (`conflictBehavior=fail`) is not retried inside the call, because a repeat could find its own earlier upload. Either way the job fails and, after the job retry cycle `R1/PT1S`, shows an incident in Cockpit.

## How it works

- `contract-approval.bpmn`: connector and delegate configuration per task.
- `application.yaml`: the two accounts (tenant, client, secret or refresh token, endpoints for the stub).
- `ContractService`: starts the process with a file variable.
- `DemoUsers`: seeds alice, bob and the group `legal`.
- `wiremock/mappings`: the stubbed token endpoint and Graph used by `compose.yaml`.

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and ContractApprovalIT: PostgreSQL via Testcontainers (Docker required) and WireMock as Entra ID and Graph
```
