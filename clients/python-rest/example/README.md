# Python REST API Client — example

Invoice approval: invoices arrive with an amount, an accountant approves or rejects each one in a user
task, and the program drives the whole process through the REST API with the Python client.

## What it shows

- deploying a BPMN model from a file, keeping its file name;
- starting instances with typed variables (`String`, `Double`, `Date`) and a business key;
- querying the task by process instance and candidate group;
- setting the due date of the task and reading it back, as the engine stores it (milliseconds);
- completing the task with a variable, and reading the process instance and its variables from the history;
- handling an error of the engine (`NotFoundException` with the engine's `type` and `message`).

## Process model

`invoice-approval.bpmn`: start event "Invoice received" -> user task "Approve invoice" (candidate group
`accounting`) -> exclusive gateway "Approved?" -> end event "Invoice approved" (`${approved}`) or, by default,
"Invoice rejected". Open it in Cockpit (Deployments) or bpmn.io to see the diagram.

## Prerequisites

Python 3.10+, Docker.

## Run it

```bash
docker compose up -d --wait          # an Operaton engine on http://localhost:8080
python3 -m venv .venv && . .venv/bin/activate
pip install -e ..                    # from the repository; `pip install -r requirements.txt` works
                                     # only after the package has been released
python invoice_approval.py
```

Set `OPERATON_URL` for another engine, and `OPERATON_USER` / `OPERATON_PASSWORD` if its REST API is
protected. Cockpit: http://localhost:8080/operaton/app/cockpit (demo / demo).

## Walkthrough

- INV-1001 (1,820.50): the task is found by candidate group, due in three days, approved; the process ends in
  "Invoice approved" and the history has `approved=True`.
- INV-1002 (25,000): the same, rejected; the process ends in "Invoice rejected" with `approved=False`.
- The program ends by asking for a task that does not exist: the engine answers 404, and the program prints
  the status, its `type` (`TaskNotFoundException` on 2.x) and the `message`.

## How it works

`invoice_approval.py`: `build_client` configures the client from the environment, `deploy`, `start`,
`approve` and `history` are the steps, `main` runs them and the error case.

## Tests

`tests/test_example_integration.py` in the parent project runs these functions against a real engine
(`pytest -m integration`, `OPERATON_URL`).
