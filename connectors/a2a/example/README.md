# Agent2Agent (A2A) — example

A product-brief process delegates its research step to a remote agent over A2A, and the same application exposes a
market-research process and a human expense approval as A2A skills that other agents can call.

## What it shows

- the `a2a` connector in `product-brief.bpmn` (asynchronous, so a failure is an incident with retries): discovery through the Agent Card, `SendMessage`, polling, the
  answer in `research`, and a boundary error event for a failed or refused task;
- the inbound endpoint (`/.well-known/agent-card.json`, `/a2a`) with two skills: `research-summary` completes
  by itself, `approve-expense` stays `working` until a manager completes the user task, then returns `approved` and
  `comment` as artifacts;
- bearer authentication on both sides (`demo-agent-token`).

By default the "remote" agent is the application itself, so no second system is needed. Set `RESEARCH_AGENT_URL` and
`RESEARCH_AGENT_TOKEN` to delegate to a real agent.

Process models: `src/main/resources/product-brief.bpmn` (start, delegate research, review, boundary error to manual
research), `market-research.bpmn`, `expense-approval.bpmn`; open them in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
chmod +x ../../../mvnw
docker compose up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton)
../../../mvnw spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; alice approves expenses, bob reviews briefs, password = user id)
```

## Walkthrough

Delegate research (happy path): start `product-brief` with the variable `topic` (Cockpit or REST); the task
"Delegate research to remote agent" calls the endpoint, and "Review brief" appears for bob with the variable `research`.

```bash
curl -s localhost:8080/.well-known/agent-card.json

# an external agent asks for an expense approval; the task stays working
curl -s localhost:8080/a2a -H 'Content-Type: application/json' -H 'A2A-Version: 1.0' \
  -H 'Authorization: Bearer demo-agent-token' -d '{"jsonrpc":"2.0","id":1,"method":"SendMessage","params":{"message":
  {"messageId":"m-1","role":"ROLE_USER","parts":[{"text":"Laptop for Dana, 1800 EUR"}],"metadata":{"skillId":"approve-expense"}},
  "configuration":{"returnImmediately":true}}}'
```

Alice completes "Approve expense" in Tasklist with the variables `approved` (Boolean) and `comment` (String); then `GetTask`
with the task id returns `TASK_STATE_COMPLETED` and both artifacts. Error path: a topic containing "classified" makes the
research skill's process fail; the connector task is asynchronous, so after its retries the engine raises an incident on
"Delegate research to remote agent" (Cockpit) whose message carries the JSON-RPC error -32603. A task the agent
reports as failed or rejected would instead follow the boundary event to "Research manually".

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.a2a.connections.research` | the outbound connection |
| `application.yaml`, `operaton.extensions.connector.a2a.allowed-urls` | the agent URLs the `url` input may call (the example uses the named connection, so it lists the agent for illustration) |
| `application.yaml`, `operaton.extensions.connector.a2a.server` | the two skills, the token |
| `product-brief.bpmn`, `Task_Research` | the `a2a` connector, boundary error `Boundary_ResearchFailed` |
| `market-research.bpmn`, `ResearchService` | the research skill's logic |
| `expense-approval.bpmn` | the approval skill: a user task |

## Test it

```bash
../../../mvnw verify          # PostgreSQL via Testcontainers, real HTTP between connector and endpoint; Docker required
```
