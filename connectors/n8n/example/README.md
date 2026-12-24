# n8n connector: example

An employee-onboarding process: a new employee starts an n8n workflow that creates their accounts, the process waits until n8n reports the result with a signed callback.

## What it shows

- A `trigger` from a service task (the `n8n` connector) that sends the employee data to a named webhook with an idempotency key, and keeps the execution id n8n answers with.
- A real n8n workflow ([`n8n/onboarding.workflow.json`](n8n/onboarding.workflow.json)): Webhook -> Respond to Webhook -> Set (builds the result) -> Crypto (HMAC-SHA256 of `<timestamp>.<body>`) -> HTTP Request (posts the signed callback, retried while the process has not reached its wait state yet).
- A message catch event that the signed callback correlates by business key, delivering the result as variables (`accountsCreated`, `mailbox`).
- The starter `n8n-connector-spring-boot-starter`: the plugin, registry, delegate and callback endpoint come from the `operaton.extensions.connector.n8n` properties in `application.yaml`.
- A webhook that is not registered (HTTP 404) failing the service task with the operation and the status in the message; an unsigned callback refused with 401.
- The integration test: the whole process against PostgreSQL and a pinned n8n container (`docker.n8n.io/n8nio/n8n`) that imports and activates the workflow at startup and calls back through `host.testcontainers.internal`. After the happy path the test sets up the n8n owner account and creates an API key over n8n's REST API (`POST /rest/owner/setup`, `POST /rest/api-keys`) and reads the triggered execution with `get-execution`.

## Process model

![Employee onboarding](src/main/resources/bpmn/employee-onboarding.png)

Start event `New employee` -> service task `Start account workflow in n8n` (connector `n8n`, operation `trigger`) -> message catch event `n8n reports the result` (message `n8n-result`) -> end event `Employee onboarded`. Open `src/main/resources/bpmn/employee-onboarding.bpmn` in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/n8n                                    # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait  # PostgreSQL 5432, n8n 5678 with the workflow imported
./mvnw install -Dmaven.test.skip                     # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080/operaton/app/ (demo / demo)
```

When port 5432 or 8080 is taken on your machine, change the published port in a copy of `compose.yaml` and point the application at it with `SPRING_DATASOURCE_URL` (for example `jdbc:postgresql://localhost:55432/operaton`) and `SERVER_PORT`; the workflow's callback URL (`:8080` in `n8n/onboarding.workflow.json`) must then use the same port.

The application listens on 127.0.0.1 by default (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`), so Cockpit (demo / demo) and the callback endpoint are not reachable from the network. The workflow calls back on `http://host.docker.internal:8080/operaton-n8n/callback` (`compose.yaml` maps the name to `host-gateway`); on Docker Desktop and Colima on macOS that reaches a loopback listener (checked by hand on Colima), but on Linux `host-gateway` is the docker bridge address, which a loopback listener does not answer. There set `SERVER_ADDRESS` to the bridge address (usually `172.17.0.1`) or to `0.0.0.0`, and set `N8N_CALLBACK_SECRET` first (in the application and in the Crypto node of the workflow): with the published throwaway secret and demo / demo, every host that can reach the port can sign callbacks and open Cockpit. The integration test binds `0.0.0.0` on a random port for the same reason.

n8n runs from the pinned image `docker.n8n.io/n8nio/n8n:2.50.18` on http://localhost:5678; its entrypoint (see `compose.yaml`) imports `n8n/onboarding.workflow.json`, publishes it and starts n8n, so the webhook `/webhook/onboarding-9f2c` is live without any setup in the editor. The workflow calls the application back on `http://host.docker.internal:8080/operaton-n8n/callback` with the throwaway secret `example-callback-secret-0123456789abcdef`, which `application.yaml` uses too; n8n's own state uses the throwaway encryption key `example-n8n-encryption-key-0123456789`; PostgreSQL uses the throwaway database, user and password `operaton` (`compose.yaml`, `application.yaml`). The n8n editor is at http://localhost:5678 (it asks for an owner account on first use; the workflow runs without one).

To use another n8n set `N8N_BASE_URL` and `N8N_CALLBACK_SECRET` together, put the webhook path of your workflow in the `webhooks` of `application.yaml`, and give your workflow's last node the same signature step as in the workflow file.

## Secrets and deduplication

- The callback secret in the workflow file is typed into the Crypto node and so stored in plain text in the workflow JSON. It is a throwaway for local use only; in a real workflow keep the secret in an n8n credential or an environment variable (see the main README, "Receive the callback").
- The demo workflow does not deduplicate on the `idempotencyKey` the connector sends (header `Idempotency-Key`): a trigger retried after a `5xx` or a failed job starts a second execution, up to (1 + `max-retries`) x job retries = 9 with the defaults. That is left out to keep the example short (a dedup step needs n8n static data or a data table, which the end-to-end test could not be re-run for here); the main README (the "Idempotency" design note and the warning on effects in n8n) explains why a workflow whose side effects must not run twice has to check that key itself.

## Walkthrough

Start process `employee-onboarding` in Tasklist ("Start process", add the variables as String) or from code with business key `emp-001` and the variables `workflow` = `onboarding`, `employee` (for example `Alice Example`) and `department`.

1. Happy path: the connector posts `{"idempotencyKey":"<instance>:<activity instance id of trigger-workflow>","processInstanceId":...,"businessKey":"emp-001","data":{...}}` to `/webhook/onboarding-9f2c`; the workflow answers `{"executionId":"<n>","message":"Workflow was started"}` at once, so `n8nExecutionId` is set and the process waits at "n8n reports the result". The workflow continues, signs its result and posts it to the callback endpoint; n8n retries every two seconds (up to five times) while the instance does not yet wait for the message.
2. The callback is answered `correlated`, `accountsCreated` is `3`, `mailbox` is `alice.example@example.com` and the process ends at "Employee onboarded". Look at the execution in the n8n editor (Executions).
3. Unsigned requests: `POST http://localhost:8080/operaton-n8n/callback` without the two signature headers is answered 401 and changes nothing.
4. Error path: start with `workflow` = `broken`. n8n answers 404 (no such webhook) and the start fails with `n8n trigger failed with HTTP 404: ... (not retryable)`. The service task runs synchronously in the start, so no instance is created.

## How it works

- [`employee-onboarding.bpmn`](src/main/resources/bpmn/employee-onboarding.bpmn): the model; the webhook is chosen by name, the base URL and the secrets are configuration.
- [`application.yaml`](src/main/resources/application.yaml): the starter's properties (base URL and callback secret from the environment, with the local defaults).
- [`EmployeeOnboardingApplication`](src/main/java/io/github/kthoms/operaton/connector/n8n/example/EmployeeOnboardingApplication.java): only starts Spring Boot; the starter registers the `N8nPlugin`, the delegate bean `n8nDelegate` and the callback endpoint.
- [`n8n/onboarding.workflow.json`](n8n/onboarding.workflow.json): the n8n workflow that `compose.yaml` and the test import.
- [`EmployeeOnboardingIT`](src/test/java/io/github/kthoms/operaton/connector/n8n/example/EmployeeOnboardingIT.java): the end-to-end test.

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's integration tests
# EmployeeOnboardingIT: PostgreSQL and the n8n container (the same workflow as compose.yaml) via Testcontainers; the first run pulls the n8n image
```
