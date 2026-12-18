# Chat Connector — example

An approval request waits for a decision; when it becomes overdue the process alerts Slack and Mattermost, and when the approver finally decides it replies in the same threads.

## What it shows

- `chat-send` as a connector (Slack, Mattermost alerts and the Slack reply) and through the delegate bean `${chatSendDelegate}` (Mattermost reply)
- two named channels in `application.yaml`: `ops-slack` (Slack Web API) and `ops-mattermost` (REST API v4 with a team and a channel name)
- the thread id of the alert (`slackThreadId`, `mattermostThreadId`) saved in the process and used for the reply
- a non-interrupting timer boundary event as the escalation trigger
- the integration tests: WireMock as Slack, Teams and Mattermost, and a real Mattermost server

## Process model

![Approval with escalation](src/main/resources/bpmn/approval-escalation.png)

`src/main/resources/bpmn/approval-escalation.bpmn`: Approval requested, Approve request (candidate group `approvers`) with the non-interrupting timer Overdue (`overdueAfter`) leading to Alert Slack, Alert Mattermost and Escalation sent; after the decision the gateway Escalated? leads to Reply in Slack thread, Reply in Mattermost thread, or ends right away when handled in time. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker (Mattermost is an amd64 image: emulated on Apple silicon, give it a minute or two), curl and python3 for the setup script.

## Run it

```bash
cd connectors/chat                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432, Mattermost 8065, fake Slack (WireMock) 8089
eval "$(example/mattermost/setup.sh)"                 # admin / Admin-pass-1234!, team demo, channel approvals, access token
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; bob/bob approves, alice/alice requests)
```

Mattermost: http://localhost:8065, log in as `admin` / `Admin-pass-1234!` and open the team Demo, channel Approvals. The Slack requests land in WireMock: http://localhost:8089/__admin/requests. To talk to a real Slack set `SLACK_BASE_URL=https://slack.com`, `SLACK_BOT_TOKEN` and the channel id in `application.yaml`.

## Walkthrough

Start an approval from code, for example a controller or a test: `ApprovalService.request("REQ-1", "alice", "EUR 12,000", "PT1H")` (the last argument is the time until it counts as overdue; use `PT10S` to see it quickly).

1. Overdue: the timer fires; Slack (WireMock) and Mattermost receive the alert with title, colour bar, fields and a link button. The ids of both messages are process variables.
2. Handled: bob completes "Approve request" with a decision; both threads get the reply "Approval REQ-1 was handled: approved".
3. In time: completing the task before the timer sends nothing.
4. Failure: if Slack rejects the message (for example `channel_not_found`) the escalation job fails with that error, retries and finally shows an incident in Cockpit; Mattermost is not called.

## How it works

- `approval-escalation.bpmn`: connector and delegate configuration per task.
- `application.yaml`: the two channels; secrets come from the environment.
- `ApprovalService`: starts the process; `DemoUsers`: seeds alice, bob and the group `approvers`.
- `mattermost/setup.sh`: prepares the Mattermost server over its API.
- `pom.xml` adds Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`). Without it the delegate refuses a Mattermost API post whose answer may be longer than `string-variable-limit`, before the post is sent (see the connector README, "Long texts").

## Run the tests

```bash
./mvnw verify   # from the extension's root: its tests and the example's integration tests
# ApprovalEscalationIT: PostgreSQL via Testcontainers, WireMock as Slack, Teams and Mattermost
# MattermostServerIT:   PostgreSQL and a real Mattermost server via Testcontainers
```
