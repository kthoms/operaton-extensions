# Model Context Protocol (MCP) — example

An AI assistant files purchase requests through an MCP tool, and the purchase process checks each one against the budget by
calling another MCP tool of a finance server. The same application plays both roles, so no second system is needed.

## What it shows

- the inbound endpoint (`/mcp`, bearer authentication) with two tools: `request_purchase` starts the
  `purchase-request` process, `check_budget` starts the `budget-check` process; the built-in tool
  `get_process_instance_status` follows an instance to completion. The tool input schemas come from `application.yaml`;
- the `mcp` connector in `purchase-request.bpmn` (asynchronous, so a failure is an incident with retries): the task calls
  `check_budget` on the connection `finance` and maps the answer into `withinBudget` (`Budget` reads `structuredContent` and refuses a `truncated` answer: a tool answer beyond `max-result-chars` is cut and its `structuredContent` becomes null); a tool error becomes the BPMN error
  `MCP_TOOL_ERROR`, caught by a boundary event that sends the request to a manager for a manual budget check;
- two named clients with their own tokens and tool lists: `assistant` (token from `$ASSISTANT_TOKEN`) may call
  `request_purchase` and `get_process_instance_status`, `finance-loopback` (token from `$LOOPBACK_TOKEN`) only
  `check_budget`. Each sees only the process instances it started, and the instance records its client in `mcpClient`
  (the process can use it as the requester). The token the connector sends to the finance server (`FINANCE_MCP_TOKEN`)
  is a separate setting from the inbound tokens and never falls back to them; for the self-call the run commands set it
  to the value of `LOOPBACK_TOKEN`.

By default the "finance server" is the application itself (its own `server.port`, path `/mcp`). Set `FINANCE_MCP_URL` and
`FINANCE_MCP_TOKEN` to ask a real MCP server instead (it must offer a `check_budget` tool that returns the same structure
or you adapt `Budget` and the BPMN); without `FINANCE_MCP_TOKEN` the call carries no token, so your loopback token is not
sent to that server, and its refusal becomes an incident. `ASSISTANT_TOKEN` and `LOOPBACK_TOKEN` are the inbound tokens
and must be set: without them the application refuses to start.

## Process model

Purchase request (`src/main/resources/purchase-request.bpmn`), exposed as the tool `request_purchase`: Purchase requested,
Check budget with finance server (async, `mcp` connector) with the boundary error Budget check failed leading to Check budget
manually (group `managers`), then the gateway Within budget?: Yes to Approve purchase (group `managers`) and Purchase decided,
No to Purchase rejected (sets `approved=false`, `comment=Over budget`).

![Purchase request](src/main/resources/purchase-request.png)

Budget check (`src/main/resources/budget-check.bpmn`), exposed as the tool `check_budget`: Budget check requested, Calculate
remaining budget (`BudgetCheck`, a Java delegate; the remaining budget is `example.budget.remaining`, default 5000), Budget checked.

![Budget check](src/main/resources/budget-check.png)

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/mcp                                     # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
# the inbound tokens have no default (a published one would let anyone call /mcp); without them the application
# refuses to start. Generate them into example/.env (git-ignored) and load it; the self-call presents LOOPBACK_TOKEN
(umask 077; T=$(openssl rand -hex 32); printf 'export ASSISTANT_TOKEN=%s\nexport LOOPBACK_TOKEN=%s\nexport FINANCE_MCP_TOKEN=%s\n' \
  "$(openssl rand -hex 32)" "$T" "$T" > example/.env)
. example/.env
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; alice approves purchases, password = user id)
```

## Walkthrough

Talk to the endpoint like an MCP client does (Streamable HTTP; any MCP client works, the commands below show the wire).
Run the commands in a second terminal, also in `connectors/mcp`; `. example/.env` loads the tokens there too.

```bash
. example/.env                                        # ASSISTANT_TOKEN of the running application
mcp() { curl -s localhost:8080/mcp -H 'Content-Type: application/json' -H 'Accept: application/json, text/event-stream' \
  -H "Authorization: Bearer $ASSISTANT_TOKEN" -d "$1"; }
mcp '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'

# the assistant files a purchase; the answer holds the processInstanceId and status "running"
mcp '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"request_purchase",
  "arguments":{"item":"Laptop","amount":1800}}}'
```

After a moment the job executor has run the connector task, and "Approve purchase" is in Tasklist for alice. Complete it with
the variables `approved` (Boolean) and `comment` (String), then ask for the status:

```bash
mcp '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_process_instance_status",
  "arguments":{"processInstanceId":"<id>"}}}'
```

It reports `completed` with `approved` and `comment` as outputs. Business path: an amount above the budget (for example 90000)
is rejected without a human (`approved=false`, `comment=Over budget`). Error path: a negative amount makes `check_budget` fail
to start; the tool error becomes `MCP_TOOL_ERROR` and the request waits at "Check budget manually" (the variable `mcpErrorText`
holds the tool's message).

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.mcp.connections.finance` | the outbound connection |
| `application.yaml`, `operaton.extensions.connector.mcp.server` | the two tools, their inputs and outputs, the tokens |
| `purchase-request.bpmn`, `Task_CheckBudget` | the `mcp` connector, boundary error `Boundary_BudgetCheckFailed` |
| `budget-check.bpmn`, `BudgetCheck` | the finance logic behind `check_budget` |
| `Budget` | reads the tool's JSON answer for the gateway |

## Test it

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; PostgreSQL via Testcontainers, real HTTP between the SDK client, the endpoint and the connector; Docker required
```
