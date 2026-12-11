# GraphQL API - example

A loan desk: a clerk starts loan applications and reports the received documents, an underwriter claims the review task and approves or rejects, all through the GraphQL endpoint with HTTP Basic, and the engine's authorization keeps the clerk away from the underwriter's tasks.

## What it shows

- The starter (`graphql-api-plugin-spring-boot-starter`) configured through `application.yaml`: path `/api/graphql`, paging limits, engine authorization enabled (the plugin refuses to start on an engine without it, unless `allow-without-authorization=true` is set; the default query depth and complexity limits and the disabled schema introspection apply).
- Queries and mutations as a real client uses them (`HttpSyncGraphQlClient` in the IT): start with typed variables, correlate a message, find a task by candidate group with its variables, claim, complete, read the history.
- Authentication by HTTP Basic against the engine's users (no Spring Security in this application), and per-user visibility from the engine's authorization.

## Process model

![Loan application](src/main/resources/bpmn/loan-application.png)

`src/main/resources/bpmn/loan-application.bpmn`: Application received, Documents received (message `documents-received`), Review application (candidate group `underwriters`), Approved? (variable `approved`), Loan approved / Loan rejected. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd plugins/graphql-api                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait        # PostgreSQL :5432 (operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
# GraphQL endpoint:   http://localhost:8080/api/graphql  (alice/alice underwriter, bob/bob clerk)
```

## Walkthrough

Happy path (as bob, the clerk, then alice, the underwriter; `-u` is HTTP Basic):

```bash
gql() { curl -s -u "$1" -H 'Content-Type: application/json' -d "$(jq -n --arg q "$2" '{query:$q}')" http://localhost:8080/api/graphql; }
gql bob:bob 'mutation { startProcessInstance(processDefinitionKey: "loan-application", businessKey: "loan-1",
   variables: [{key: "amount", value: "25000", valueType: INTEGER}]) { id } }'
gql bob:bob 'mutation { correlateMessage(messageName: "documents-received", businessKey: "loan-1") { resultType } }'
gql alice:alice '{ tasks(candidateGroup: "underwriters") { id name variables { key value valueType } } }'
gql alice:alice 'mutation { claimTask(taskId: "<id>") { assignee } }'
gql alice:alice 'mutation { completeTask(taskId: "<id>", variables: [{key: "approved", value: "true", valueType: BOOLEAN}]) { id } }'
gql alice:alice '{ historicProcessInstances(finished: true) { businessKey state activityInstances { activityId } } }'
```

Error path: as bob, `{ tasks { id } }` returns nothing and `completeTask` on alice's task reports that the task is not visible; a wrong password gets HTTP 401. With `approved` set to `false` the instance ends in "Loan rejected".

## How it works

| Where | What |
|---|---|
| `loan-application.bpmn` | the process; `candidateGroups="underwriters"` decides who finds the task |
| `DeskSeed` | creates alice (underwriters) and bob (clerks) and the engine authorizations for both groups |
| `application.yaml` | `operaton.bpm.authorization.enabled=true` and `operaton.extensions.plugin.graphql-api.*` |
| `ExampleApplicationIT` | the scenario above through `HttpSyncGraphQlClient` |

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify               # Testcontainers (PostgreSQL); on Colima export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```
