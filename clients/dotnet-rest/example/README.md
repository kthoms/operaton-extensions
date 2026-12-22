# C# / .NET REST API Client — example: expense approval

An accounting team approves employee expenses: a .NET program deploys the `expense-approval` process, submits two expenses, gives
each approval task a due date, finds the ones due soon, decides them, reads how each instance ended from the history, and shows
what an error of the engine looks like through the client.

## What it shows

- deploying a model from a file, keeping its name (`OperatonFile.FromBytes("expense-approval.bpmn", ...)`);
- starting instances with typed variables (`String`, `Double`);
- querying tasks, setting a due date (`DateTimeOffset`; `PUT /task/{id}` replaces the whole task, so the update starts from the task
  that was read) and finding tasks by it with the string date filter of `GET /task` through `OperatonDates.Format`;
- completing tasks with a `Boolean` variable that a gateway decides on;
- reading the history: state, end event and variables;
- `OperatonApiException`: completing a task a second time raises it with the engine's status, type and message.

## Process model

`ExpenseApproval/expense-approval.bpmn`: start event "Expense submitted" → user task "Approve expense" (candidate group `accounting`)
→ exclusive gateway "Expense approved?" → flow "approved" (`${approved == true}`) to the end event "Expense paid", default flow
"rejected" to the end event "Expense rejected". Open it in Cockpit (Deployments) or bpmn.io to see the diagram.

## Prerequisites

.NET 8 SDK, Docker.

## Run it

From this folder (`clients/dotnet-rest/example`); the project references the client by path, `dotnet run` restores what it needs:

```bash
docker compose up -d --wait               # Operaton 2.2.2 on http://localhost:8080 (demo / demo)
dotnet run --project ExpenseApproval      # runs the scenario
```

Set `OPERATON_URL` for another engine (default `http://localhost:8080/engine-rest`), and `OPERATON_USER` and `OPERATON_PASSWORD` if
its REST API uses basic authentication (credentials need https outside local use). Cockpit: http://localhost:8080/operaton/app/cockpit/
(demo / demo). Clean up with `docker compose down`.

## Walkthrough

Output of a run:

```
deployed expense-approval (<deployment id>) at <time>
due within 36 hours: EXP-1001
EXP-1001: Expense paid; EXP-1002: Expense rejected
completing it again: 500 RestException: Cannot complete task <id>: Cannot find task with id <id>: task is null
```

- EXP-1001 (Alice, 89.90) gets a due date of tomorrow, EXP-1002 (Bob, 12,400.00) of the day after tomorrow; only the first is due
  within 36 hours. Both tasks are completed: the first as approved, the second as rejected.
- The last line is the error path: the first task no longer exists, the engine answers with a status and its error, and the client
  raises `OperatonApiException` with them.

## Run the tests

The scenario is run by the integration test of the client, which is part of the client's test project (`ExampleIntegrationTests`): from
`clients/dotnet-rest`, with an engine up (`docker compose -f example/compose.yaml up -d --wait`):

```bash
OPERATON_URL=http://localhost:8080/engine-rest OPERATON_VERSION=2.2.2 dotnet test -c Release --filter "FullyQualifiedName~ExampleIntegrationTests"
```

`OPERATON_VERSION` is the image tag of the engine. The other tests of the client (`--filter "Category!=Integration"`) need no engine.

## How it works

`ExpenseApproval/ExpenseApprovalScenario.cs` has the scenario as `RunAsync(client, log)`, with its steps numbered in the comments:
1 deploy, 2 start, 3 due dates, 4 decide, 5 history, 6 error; `Program.cs` creates the client and calls it. The integration test of
the client (`ExampleIntegrationTests`) runs it against every verified Operaton version.
