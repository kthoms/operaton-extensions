# Secrets Provider — example

A web shop onboards each new customer by registering them in its CRM; the CRM's API token lives in HashiCorp
Vault, and the process reads it with `${secret('crm/api-token')}` without ever storing it.

## What it shows

* The Spring Boot starter configured for Vault in `application.yaml` (`providers: [vault]`, token auth, a 10 minute
  cache).
* `${secret('crm/api-token')}` in an input parameter of the service task "Register customer in CRM": the delegate
  `CrmRegistration` reads `crmApiToken` like any variable, and the variable is transient, so the token is in no
  table of the database, neither runtime nor history.
* A token missing from Vault: the job fails, is retried by the job executor and ends in an incident that names the
  secret and where it was looked for. Putting the token back and retrying the job continues the process.
* Explicit cache invalidation after a rotation (`POST /api/secrets/invalidate?name=crm/api-token`, which calls
  `SecretsProviderPlugin.invalidate`).

## Process model

![Customer onboarding](src/main/resources/bpmn/customer-onboarding.png)

[`customer-onboarding.bpmn`](src/main/resources/bpmn/customer-onboarding.bpmn) (open it in Cockpit or bpmn.io):
Customer signed up, Register customer in CRM (asynchronous, so a failure becomes a retried job and an incident),
Make welcome call by the group `sales`, Customer onboarded.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd plugins/secrets-provider
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432, Vault 8200, CRM stub 8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; sales: alice / alice)
```

All credentials are throwaway values for this example: PostgreSQL `operaton/operaton`, the Vault dev server's root
token `dev-only-root-token` (in `compose.yaml` and `application.yaml`), and the CRM token `crm-demo-token-2026`, which
`vault/start.sh` stores at `secret/crm` (key `api-token`) and which the CRM stub (`wiremock/mappings`) accepts. The
Vault dev server keeps everything in memory. The CRM is a WireMock stand-in for the shop's CRM API; Vault is real.

## Walkthrough

Happy path: sign a customer up.

```bash
curl -s -X POST localhost:8080/api/customers -H 'Content-Type: application/json' \
  -d '{"name":"Ada Lovelace","email":"ada@example.org"}'
# {"processInstanceId":"..."}
```

The job registers the customer in the CRM (`crmCustomerId` = `CRM-1001`) and a task "Make welcome call" appears in
Tasklist for `alice`. Cockpit shows the variables `customerName`, `customerEmail` and `crmCustomerId`, but no
`crmApiToken`. In `psql` (`docker compose -f example/compose.yaml exec postgres psql -U operaton`),
`select count(*) from act_hi_varinst where name_ = 'crmApiToken';` returns 0.

Error path: remove the token from Vault and drop it from the cache.

```bash
docker compose -f example/compose.yaml exec -e VAULT_ADDR=http://127.0.0.1:8200 -e VAULT_TOKEN=dev-only-root-token \
  vault vault kv delete secret/crm
curl -s -X POST 'localhost:8080/api/secrets/invalidate?name=crm/api-token'
curl -s -X POST localhost:8080/api/customers -H 'Content-Type: application/json' \
  -d '{"name":"Charles Babbage","email":"charles@example.org"}'
```

After the job executor's retries Cockpit shows an incident at "Register customer in CRM":
`Secret 'crm/api-token' was not found (vault: vault has no secret at 'secret/crm' (latest version deleted))`. Put the
token back (`... vault vault kv put secret/crm api-token=crm-demo-token-2026`) and click "Retry" in Cockpit: the
process continues to the welcome call.

## How it works

* [`customer-onboarding.bpmn`](src/main/resources/bpmn/customer-onboarding.bpmn): the input parameter
  `crmApiToken` = `${secret('crm/api-token')}` of "Register customer in CRM", and the output parameter
  `crmCustomerId`.
* [`CrmRegistration`](src/main/java/io/github/kthoms/operaton/plugin/secretsprovider/example/CrmRegistration.java):
  sends `Authorization: Bearer <token>` to the CRM; it never stores or logs the token.
* [`application.yaml`](src/main/resources/application.yaml): the plugin's settings
  (`operaton.extensions.plugin.secrets-provider.*`) and the CRM address.
* [`OnboardingController`](src/main/java/io/github/kthoms/operaton/plugin/secretsprovider/example/OnboardingController.java):
  starts the process and invalidates a cached secret.
* [`compose.yaml`](compose.yaml), [`vault/start.sh`](vault/start.sh),
  [`wiremock/mappings/crm-customers.json`](wiremock/mappings/crm-customers.json): the services.

## Run the tests

```bash
./mvnw verify   # from plugins/secrets-provider: the extension's tests and the example's Testcontainers integration test, Docker required
```

`CustomerOnboardingIT` runs on PostgreSQL with a real Vault and the CRM stub (Testcontainers): it asserts that the
CRM received the token from Vault, that `crmCustomerId` is stored and the token is in no text or byte column of any
engine table, and that a token missing from Vault ends in an incident naming it, which a retry resolves once the
token is back.
