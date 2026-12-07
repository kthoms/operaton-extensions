# C# External Task Client — example

A fraud-check worker: a process model sends every incoming transaction to the external task topic `fraud-check`; the C# worker scores it, approves normal transactions and blocks suspicious ones with a BPMN error that the model routes to a "Transaction blocked" end event.

## What it shows

- subscribing with a variable list and a process definition filter;
- reading typed variables (`amount` as Double, `country` as String);
- a handler that completes with variables, throws a `BpmnErrorException` (BPMN error) and fails technically on malformed input (retries, then an incident);
- graceful shutdown on Ctrl-C.

## Process model

`FraudCheck/fraud-check.bpmn`: start event "Transaction received" -> external task "Check transaction" (topic `fraud-check`) -> end event "Transaction approved"; an error boundary event (`FRAUD_SUSPECTED`) on the task leads to the end event "Transaction blocked". Open it in Cockpit (Deployments) or bpmn.io to see the diagram.

## Prerequisites

.NET 8 SDK, Docker.

## Run it

```bash
docker compose up -d --wait                             # Operaton 2.2.2 on http://localhost:8080 (demo / demo)
dotnet run --project FraudCheck -- deploy               # deploys the BPMN, starts TX-1001 (small) and TX-1002 (risky)
dotnet run --project FraudCheck -- worker               # processes both, Ctrl-C to stop
```

Cockpit: http://localhost:8080/operaton/app/cockpit (demo / demo). Set `OPERATON_URL` for another engine and `OPERATON_USER` / `OPERATON_PASSWORD` for credentials (an empty `OPERATON_USER` means none).

## Walkthrough

- TX-1001 (120.50 from DE): score 0; the process ends in "Transaction approved" with `riskScore=0`, `decision=approved`.
- TX-1002 (25,000 from KP): score 90 (large amount and high-risk country), at or above the threshold of 80; the worker throws `FRAUD_SUSPECTED`, the process ends in "Transaction blocked" with `riskScore=90`.
- A transaction without `amount` fails technically: the task is retried (default 3 attempts) and then shows an incident in Cockpit.

## How it works

`FraudCheck/FraudAssessment.cs`: `RiskScore` is the pure scoring, `HandleAsync` the handler. `FraudCheck/Program.cs` configures the client, subscribes and runs until Ctrl-C (`worker`), or talks to the REST API (`deploy`). The project references the library by path; in your own project use `dotnet add package Kthoms.Operaton.ExternalTaskClient`.

## Tests

The scoring unit tests and the end-to-end test of this example (approved, blocked, incident) are part of the client's test project: `dotnet test -c Release --filter "Category!=Integration"` for the scoring, `OPERATON_URL=http://localhost:8080/engine-rest dotnet test -c Release --filter "Category=Integration"` for the end-to-end run, from `clients/dotnet`.
