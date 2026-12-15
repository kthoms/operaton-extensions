# Bash External Task Client - example

A loan request goes through a credit check: the Bash worker `credit-check` looks the customer up at a
simulated credit bureau (`bureau.csv`) and the process grants or declines the loan.

## What it shows

- subscribing a handler script to a topic with a variable filter and a process definition filter
- reading variables with `etc_var` and completing with typed variables (`Integer`, `Long`,
  `Boolean`, `Date`)
- a business outcome as BPMN error (`UNKNOWN_CUSTOMER`, caught by a boundary event)
- a transient failure retried by the engine (`flaky` customer fails twice, then succeeds)
- graceful shutdown on Ctrl-C

## Process model

![Process model](credit-check.png)

`credit-check.bpmn`: Loan requested - Check credit (external task, topic `credit-check`) -
Credit approved? - Loan granted / Loan declined; the boundary error event "Customer unknown" leads to
Request rejected. Open the file in Cockpit's viewer or [bpmn.io](https://bpmn.io) to see it.

## Prerequisites

Bash 4.3+ (macOS: `brew install bash`), `curl`, `jq` 1.7 or newer, `pgrep` (procps) and Docker.

## Run it

All commands run from `clients/bash`.

```bash
cd example && docker compose up -d --wait && cd ..   # Operaton on http://localhost:8080 (demo / demo)
example/run.sh deploy                                # deploy credit-check.bpmn
example/worker.sh                                    # run the worker (Ctrl-C stops it)
```

In a second terminal:

```bash
example/run.sh start alice 5000     # score 780, limit 90000: loan granted
example/run.sh start alice 500000   # above the limit: loan declined
example/run.sh start bob 100        # score 540: no loan, declined
example/run.sh start zed 100        # no record: BPMN error, request rejected
example/run.sh start flaky 1000     # fails twice (each retry within ~10 s: retry timeout 2 s, long poll 10 s), then granted
example/run.sh start carol 20000    # score 690, limit 45000: loan granted
```

Each `start` prints the id of the process instance. Show where it ended and its variables:

```bash
example/run.sh result <id>          # state, end event (for example "ended in: Loan granted") and variables
```

Cockpit is at http://localhost:8080/operaton/app/cockpit (demo / demo). The worker and `run.sh`
honour `OPERATON_URL`, `OPERATON_USER` and `OPERATON_PASSWORD`; `run.sh` passes the credentials to
`curl` through its configuration on stdin, so they do not show in the process list.

Stop the engine with `docker compose down` in `example/`.

## How it works

| Model element | Code |
|---|---|
| service task `Check credit`, topic `credit-check` | `etc_subscribe credit-check ...` in `worker.sh`, with `--vars customerId,amount` and `--process-definition-key credit-check` |
| handler of the task | `handlers/credit-check.sh`: reads `customerId` and `amount` with `etc_var`, looks the score up in `bureau.csv` |
| boundary error event `UNKNOWN_CUSTOMER` | `etc_bpmn_error UNKNOWN_CUSTOMER` for unknown customers, after `etc_set reason` |
| gateway condition `${approved}` | `etc_set approved ... Boolean` (limit: 500 per score point above 600) |
| result variables | `etc_set score ... Integer`, `limit ... Long`, `checkedAt ... Date` |
| retries | `exit 1` with a message on stderr for `flaky`; `--retries 3` and `--retry-timeout` (2000 ms, `EXAMPLE_RETRY_TIMEOUT`) in `worker.sh` |
