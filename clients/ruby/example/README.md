# Ruby External Task Client — example

A support ticket triage worker: a process model sends every incoming ticket to the external task topic `classify-ticket`; the Ruby worker routes it to a team with a priority and a due date, or discards spam with a BPMN error that the model routes to a "Ticket discarded" end event.

## What it shows

- subscribing with a variable list and a process definition filter;
- reading typed variables (`subject` and `body` as String, `customer` as Json, `receivedAt` as Date);
- completing with typed variables (String, Integer, Date, Json);
- a handler that raises `BpmnError` (spam) and ends a technically broken ticket with `handle_failure` and no retries, which opens an incident;
- graceful shutdown on Ctrl-C.

## Process model

![Ticket triage process](ticket-triage.png)

`ticket-triage.bpmn`: start event "Ticket received" -> external task "Classify ticket" (topic `classify-ticket`) -> end event "Ticket routed"; an error boundary event (`SPAM`) on the task leads to the end event "Ticket discarded". Open it in Cockpit (Deployments) or bpmn.io.

## Prerequisites

Ruby 3.2+ with Bundler (or the `ruby:3` Docker image), Docker for the engine.

## Run it

```bash
docker compose up -d --wait         # Operaton 2.2.3 on http://localhost:8080 (demo / demo)
bundle install
bundle exec ruby deploy_and_start.rb    # deploys the BPMN, starts T-1001, T-1002 and T-1003
bundle exec ruby worker.rb              # processes all three, Ctrl-C to stop
```

Cockpit: http://localhost:8080/operaton/app/cockpit (demo / demo). Set `OPERATON_URL` for another engine. If the REST API is protected, set `OPERATON_USER` and `OPERATON_PASSWORD` (basic authentication; a user without a password stops the worker at start) or `OPERATON_TOKEN` (bearer token); the demo credentials are throwaway values of the example engine image.

## Walkthrough

- T-1001 (refund for an invoice, silver customer): team `billing`, priority `normal`, `slaHours` 24, `dueAt` is `receivedAt` plus 24 hours; the process ends in "Ticket routed".
- T-1002 (checkout crashes, gold customer): team `engineering`, priority `high` raised to `urgent` for the gold tier, `slaHours` 2.
- T-1003 ("You are a winner ... free money"): the worker raises `BpmnError("SPAM")`, the process ends in "Ticket discarded" with `spamReason` set.
- A ticket without a `subject` cannot be classified: the worker calls `handle_failure` with `retries: 0` and Cockpit shows an incident on "Classify ticket".
- Stop the worker while it runs a task and start it again: the unfinished task is fetched once its lock expires.

## How it works

`worker.rb`: `TicketTriage.classify` is the handler (`service.complete` with typed variables, a raised `BpmnError` becomes `handle_bpmn_error`), `TicketTriage.build_client` configures the client and subscribes, and `client.run` polls until a signal arrives. `deploy_and_start.rb` talks to the REST API with Net::HTTP and uses `Variables.from(...).dirty_wire` (see the README's Variables section) for the typed start variables. The example's `Gemfile` references the gem by path; in your own project use `gem "operaton-external-task-client"`.

## Tests

`test/integration/example_test.rb` of the gem deploys this model and runs this worker against a real engine (`rake test:integration`, `OPERATON_URL` and `OPERATON_VERSION`): the three tickets end in the states above and the broken ticket has an incident.
