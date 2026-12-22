# TypeScript / JavaScript REST API Client — example: expense approval

An accounting team approves employee expenses: a Node.js program deploys the `expense-approval`
process, submits two expenses, gives each approval task a due date, finds the ones due soon, decides
them, reads how each instance ended from the history, and shows what an error of the engine looks like
through the client.

## What it shows

- deploying a model from a file, keeping its name (`new File([bytes], "expense-approval.bpmn")`);
- starting instances with typed variables (`String`, `Double`);
- querying tasks, setting a due date (`Date`; `PUT /task/{id}` replaces the whole task, so the update
  starts from the task that was read) and finding tasks by it with the string date filter of
  `GET /task` through `formatDate`;
- completing tasks with a `Boolean` variable that a gateway decides on;
- reading the history: state, end event and variables;
- `OperatonApiError`: completing a task a second time raises it with the engine's status, `type` and
  message.

## Process model

`expense-approval.bpmn`: start event "Expense submitted" → user task "Approve expense" (candidate group
`accounting`) → exclusive gateway "Expense approved?" → flow "approved" (`${approved == true}`) to the end
event "Expense paid", default flow "rejected" to the end event "Expense rejected". Open it in Cockpit
(Deployments) or bpmn.io to see the diagram.

## Prerequisites

Node.js 22+, Docker.

## Run it

From this folder (`clients/js-rest/example`); the example uses the client from the folder above, which
has to be installed and built first:

```bash
npm ci --prefix ..            # the client's own dependencies (tsup builds it)
npm run build --prefix ..     # build the client (the example imports its dist/)
docker compose up -d --wait   # Operaton 2.2.3 on http://localhost:8080 (demo / demo)
npm install                   # the example's dependencies, the client from the folder above
npm start                     # runs the scenario
```

Set `OPERATON_URL` for another engine (default `http://localhost:8080/engine-rest`), and
`OPERATON_USER` and `OPERATON_PASSWORD` if its REST API uses basic authentication. Cockpit:
http://localhost:8080/operaton/app/cockpit/ (demo / demo). Clean up with `docker compose down`.

## Walkthrough

Output of a run:

```
deployed expense-approval (<deployment id>) at <time>
due within 36 hours: EXP-1001
EXP-1001: Expense paid; EXP-1002: Expense rejected
completing it again: 500 RestException: Cannot complete task <id>: Cannot find task with id <id>: task is null
```

- EXP-1001 (Alice, 89.90) gets a due date of tomorrow, EXP-1002 (Bob, 12,400.00) of the day after
  tomorrow; only the first is due within 36 hours. Both tasks are completed: the first as approved,
  the second as rejected; the instances end in "Expense paid" and "Expense rejected".
- The last line is the error path: the first task no longer exists, the engine answers with a status
  and its error, and the client raises `OperatonApiError` with them.

## How it works

[`src/expense-approval.ts`](https://github.com/kthoms/operaton-extensions/blob/main/clients/js-rest/example/src/expense-approval.ts) has the scenario as `runExpenseApproval(baseUrl)`,
with its steps numbered in the comments: 1 deploy, 2 start, 3 due dates, 4 decide, 5 history, 6 error; the
integration test of the client runs it against every verified Operaton version.

## Run the tests

The example is run end to end by `tests/integration/example.integration.test.ts` of the client
(`npm run test:integration` in `clients/js-rest` with `OPERATON_URL` and `OPERATON_VERSION` set, see
the [README](https://github.com/kthoms/operaton-extensions/tree/main/clients/js-rest#development)); it asserts both end events, the variables, the due-date
filter and the error.
