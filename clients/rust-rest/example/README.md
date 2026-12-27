# Rust REST API Client — example: expense approval

An accounting team approves employee expenses: a Rust program deploys the `expense-approval` process,
submits two expenses with typed variables, gives each approval task a due date, finds the ones due
soon, decides them, reads how each instance ended from the history, and shows what an error of the
engine looks like through the client.

## What it shows

- deploying a model from memory, keeping its file name (`Upload::from_bytes`);
- starting instances with typed variables (`String`, `Double`);
- querying tasks, setting a due date starting from the task that was read (`PUT /task` replaces the
  whole task) and finding tasks by it with the string date filter of `GET /task` through `format_date`;
- completing tasks with a `Boolean` variable that a gateway decides on;
- reading the history: the end event of each finished instance;
- `Error::ResponseError`: completing a task a second time returns the engine's status, `type` and message.

## Process model

`expense-approval.bpmn`: start event "Expense submitted" → user task "Approve expense" (candidate group
`accounting`) → exclusive gateway "Expense approved?" → flow "approved" (`${approved == true}`) to the end
event "Expense paid", default flow "rejected" to the end event "Expense rejected". Open it in Cockpit
(Deployments) or bpmn.io to see the diagram.

## Prerequisites

A Rust toolchain (stable), Docker.

## Run it

From this folder (`clients/rust-rest/example`):

```bash
docker compose up -d --wait   # Operaton 2.2.3 on http://localhost:8080 (demo / demo)
cargo run                     # runs the scenario (uses the client from the folder above)
```

The image's invoice demo moves the engine's clock while it starts, after `docker compose up --wait`
already returns; `cargo run` therefore waits (at most 180 s) until the demo data is complete. Set
`OPERATON_WITHOUT_DEMO=1` for an engine without the demo.

Set `OPERATON_URL` for another engine (default `http://localhost:8080/engine-rest`), and
`OPERATON_USER` and `OPERATON_PASSWORD` if its REST API uses basic authentication. Cockpit:
http://localhost:8080/operaton/app/cockpit/ (demo / demo). Clean up with `docker compose down`.

## Walkthrough

Output of a run:

```
deployed expense-approval (<deployment id>)
due within 36 hours: EXP-1001
EXP-1001: Expense paid; EXP-1002: Expense rejected
completing it again: <status> <type>: <message>
```

- EXP-1001 (Alice, 89.90) gets a due date of tomorrow, EXP-1002 (Bob, 12,400.00) of the day after;
  only the first is due within 36 hours. The first task is completed as approved, the second as
  rejected; the instances end in the end events "Expense paid" and "Expense rejected".
- The last line is the error path: the first task no longer exists and the client returns the
  engine's answer (status 500, type `RestException`, "Cannot find task with id …" on the verified
  versions).
- Tasks are matched to their instance by the instance id that each start returned, and the
  deployment (with every instance) is deleted at the end of the run, also when a step fails.

## How it works

[`src/lib.rs`](src/lib.rs) has the scenario as `run(base_url)`, numbered 1 to 6 as the steps above;
`src/main.rs` calls it.

## Run the tests

`tests/example.rs` runs the scenario and asserts the end events, the due-date filter, the due date
that was set (exactly) and the error (exact status):
`OPERATON_URL=http://localhost:8080/engine-rest cargo test --features integration` in this folder.
The integration tests of the client (`tests/example.rs` there) run it against every verified Operaton
version.
