# GraphQL connector — example

A support team onboards customers that signed up in a web shop: the process looks the customer up in the shop's GraphQL API by e-mail, creates an account with a mutation and treats a GraphQL error of the mutation ("Customer is blocked") as a business outcome, with the error list in a process variable. A fake GraphQL back end (WireMock) plays the shop.

## What it shows

- A query with a variable (`$email`) and `resultPointer` mapping the answer to `result`; an unknown customer (`null` answer) ends the process.
- A mutation with an input object built from process variables, marked `asyncBefore` so that the job executor, not the starting thread, calls the back end.
- GraphQL errors of the mutation become the BPMN error `GRAPHQL_ERRORS`, caught by a boundary event that stores `errorCode` and `errorList`.
- The endpoint, its bearer token and its timeouts are configuration (`application.yaml`); the model only has the query.

## Process model

![Customer onboarding](src/main/resources/bpmn/customer-onboarding.png)

`src/main/resources/bpmn/customer-onboarding.bpmn`: Onboarding requested, Look up customer ([`graphql` connector](src/main/resources/bpmn/customer-onboarding.bpmn)), the gateway Customer known? (yes / no), Create account with an error boundary event on `GRAPHQL_ERRORS`, and the ends Account created, Account rejected and Customer unknown.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/graphql
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 and the fake GraphQL back end on 8089 (throwaway credentials operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
GRAPHQL_TOKEN=demo-token ./mvnw -pl example spring-boot:run   # the token has no default: a missing one fails startup
# Cockpit / Tasklist: http://localhost:8080 (demo / demo); seed users alice / alice and bob / bob
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user and any REST API is unauthenticated. No step of this example needs the application reachable from elsewhere. The bearer token `demo-token` is only sent to the WireMock stand-in; `GRAPHQL_TOKEN` has no default, so for a real endpoint set `GRAPHQL_URL` and `GRAPHQL_TOKEN` in the environment.

## Walkthrough

Start the process with the Operaton REST API or Cockpit (Processes → customer-onboarding → start with the variables `email` and `plan`), or through `OnboardingService.onboard(email, plan)`:

```bash
curl -s -u demo:demo -H 'Content-Type: application/json' \
  -d '{"variables":{"email":{"value":"ada@acme.example"},"plan":{"value":"PRO"}}}' \
  http://localhost:8080/engine-rest/process-definition/key/customer-onboarding/start
```

| `email` | Back end answers (`wiremock/mappings/`) | Ends in |
|---|---|---|
| `ada@acme.example` | customer `C-1`, then `createAccount` → account `A-1001` | Account created (`accountId = A-1001`) |
| `blocked@globex.example` | customer `C-2`, then `errors: [Customer is blocked]` | Account rejected (`errorCode = GRAPHQL_ERRORS`, `errorList` has the error list as JSON) |
| anything else | `customerByEmail: null` | Customer unknown, no mutation sent |

Inspect the requests the back end got on <http://localhost:8089/__admin/requests>.

## How it works

- Model: [`customer-onboarding.bpmn`](src/main/resources/bpmn/customer-onboarding.bpmn); both service tasks use `connectorId` `graphql`.
- Configuration: [`application.yaml`](src/main/resources/application.yaml) (`operaton.extensions.connector.graphql.endpoints.backend`).
- Start: [`OnboardingService`](src/main/java/io/github/kthoms/operaton/connector/graphql/example/OnboardingService.java); users: [`DemoUsers`](src/main/java/io/github/kthoms/operaton/connector/graphql/example/DemoUsers.java).
- Back end: [`wiremock/mappings/`](wiremock/mappings), mounted by `compose.yaml` and used by the integration test.

## Run the tests

```bash
./mvnw verify   # from connectors/graphql: the extension's tests and the example's end-to-end tests (Docker required)
```

`CustomerOnboardingIT` runs the three paths and a hostile e-mail address (it stays one variable value and cannot change the query) against PostgreSQL (Testcontainers) and WireMock.
