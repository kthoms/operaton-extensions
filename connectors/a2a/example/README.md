# Agent2Agent (A2A) — example

A product-brief process delegates its research step to a remote agent over A2A, and the same application exposes a
market-research process and a human expense approval as A2A skills that other agents can call.

## What it shows

- the `a2a` connector in `product-brief.bpmn` (asynchronous, so a failure is an incident with retries): discovery through the Agent Card, `SendMessage`, polling, the
  answer in `research`, and a boundary error event for a failed or refused task;
- the inbound endpoint (`/.well-known/agent-card.json`, `/a2a`) with two skills: `research-summary` completes
  by itself, `approve-expense` stays `working` until a manager completes the user task, then returns `approved` and
  `comment` as artifacts;
- bearer authentication on both sides (the token you set in `AGENT_TOKEN`).

By default the "remote" agent is the application itself, so no second system is needed; for that self-call the run
commands set `RESEARCH_AGENT_TOKEN` to the value of `AGENT_TOKEN`. Set `RESEARCH_AGENT_URL` and `RESEARCH_AGENT_TOKEN` to
delegate to a real agent. The connection never falls back to `AGENT_TOKEN`, so your inbound token is not sent to a
remote agent; without `RESEARCH_AGENT_TOKEN` the call carries no token and the agent's refusal becomes an incident.

## Process model

Product brief (`src/main/resources/product-brief.bpmn`): Brief requested, Delegate research to remote agent (async, `a2a` connector) with the boundary error Agent failed or refused leading to Research manually, then Review brief (group `product`) and Brief done; Brief done manually after the manual research. Open the models in bpmn.io or Cockpit.

![Product brief](src/main/resources/product-brief.png)

Market research (`src/main/resources/market-research.bpmn`), exposed as the skill `research-summary`: Research requested, Summarize market, Summary ready.

![Market research](src/main/resources/market-research.png)

Expense approval (`src/main/resources/expense-approval.bpmn`), exposed as the skill `approve-expense`: Expense requested, Approve expense (group `managers`), Decision made.

![Expense approval](src/main/resources/expense-approval.png)

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/a2a                                     # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
# the token callers of /a2a must present has no default (a published one would let anyone call /a2a); without it the
# application refuses to start. Generate one into example/.env (git-ignored) and load it; the self-call presents it too
(umask 077; T=$(openssl rand -hex 32); printf 'export AGENT_TOKEN=%s\nexport RESEARCH_AGENT_TOKEN=%s\n' "$T" "$T" > example/.env)
. example/.env
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; alice approves expenses, bob reviews briefs, password = user id)
```

## Walkthrough

Delegate research (happy path): start `product-brief` with the variable `topic` (Cockpit or REST); the task
"Delegate research to remote agent" calls the endpoint, and "Review brief" appears for bob with the variable `research`.

Run the commands in a second terminal, also in `connectors/a2a`; `. example/.env` loads the token there too.

```bash
. example/.env                                        # AGENT_TOKEN of the running application
curl -s localhost:8080/.well-known/agent-card.json

# an external agent asks for an expense approval; the task stays working
curl -s localhost:8080/a2a -H 'Content-Type: application/json' -H 'A2A-Version: 1.0' \
  -H "Authorization: Bearer $AGENT_TOKEN" -d '{"jsonrpc":"2.0","id":1,"method":"SendMessage","params":{"message":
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
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; PostgreSQL via Testcontainers, real HTTP between connector and endpoint; Docker required
```
