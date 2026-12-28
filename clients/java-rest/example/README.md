# Java REST API Client — example

A sales clerk approves an order and logistics ships it, and a plain Java program on the outside drives that process through the Operaton REST API with the Java REST API Client.

## What it shows

`OrderApprovalExample` deploys the model, starts an order with typed variables and a business key, queries the open task of the
group `sales`, sets its due date (keeping the task's other fields), claims and completes it with the decision as a variable, completes the shipping task of
`logistics`, reads the process instance and its variables from the history, and finally handles the error the engine answers
when a finished task is completed again. There is no Spring Boot and no engine in the program's process: the engine runs in a container.

## Process model

![Order approval](src/main/resources/bpmn/order-approval.png)

The order is reviewed by sales (user task `Review order`); the gateway `Order approved?` sends an approved order to
`Ship order` (user task of logistics) and the end event `Order shipped`, and any other order to `Order rejected`.

## Prerequisites

JDK 17 or newer and Docker. The scenario needs only the engine, so
`compose.yaml` has one service, `operaton/operaton:2.2.2` (its built-in H2 database holds the data, so there is no PostgreSQL);
the credentials of the engine image are `demo` / `demo`, and the REST API of the image needs none.

## Run it

```bash
cd clients/java-rest                                   # the extension's root, with its own ./mvnw
docker compose -f example/compose.yaml up -d --wait    # the engine on http://127.0.0.1:8080
./mvnw install -Dmaven.test.skip                       # the client's artifact the example uses
./mvnw -pl example exec:java                           # runs OrderApprovalExample
docker compose -f example/compose.yaml down
```

The program reads the engine's address from `OPERATON_URL` (default `http://localhost:8080/engine-rest`). Cockpit and Tasklist
of the image are on <http://localhost:8080> (`demo` / `demo`).

## Walkthrough

The output of a run:

```text
deployment 73120bfd-fde0-11f1-b854-3a0362c580ae
process instance 73271aa0-fde0-11f1-b854-3a0362c580ae (business key order-8b1d3196-1756-4b6d-8199-d05607663713)
due date set on the review task: 2026-12-24T08:19:47.000+0000
history: COMPLETED, variables {amount=1299.9, approved=true, customer=ACME Corp., items=3}
completing the finished task again: HTTP 500, type RestException, message "Cannot complete task 733fabc2-fde0-11f1-b854-3a0362c580ae: Cannot find task with id 733fabc2-fde0-11f1-b854-3a0362c580ae: task is null"
```

- **Happy path**: the order is approved (`approved=true`), shipped, and the history shows the instance `COMPLETED` with its variables.
- **Error path**: the second `complete` of the shipping task raises an `ApiException`; the client's `getEngineErrorType()` and
  `getEngineErrorMessage()` return the engine's `type` and `message`, and `getCode()` the HTTP status (this engine answers `500`).

## How it works

| Step | Code in [`OrderApprovalExample`](src/main/java/io/github/kthoms/operaton/client/javarest/example/OrderApprovalExample.java) | Model element |
|---|---|---|
| Deploy | `DeploymentApi.createDeployment` with `BinaryContent` of [`order-approval.bpmn`](src/main/resources/bpmn/order-approval.bpmn) | |
| Start | `ProcessDefinitionApi.startProcessInstanceByKey` with `VariableValueDto` | `Order received` |
| Query | `TaskApi.getTasks` with `candidateGroup` | `Review order` |
| Due date | `TaskApi.updateTask` with `copyOf(task).due(OffsetDateTime)`: `updateTask` replaces the whole task, so the update starts from the task that was read and copies every field the engine accepts; the date is sent in the engine's date form | `Review order` |
| Claim and complete | `TaskApi.claim`, `TaskApi.complete` with `approved` | `Order approved?` |
| Ship | `TaskApi.complete` | `Ship order` |
| History | `HistoricProcessInstanceApi`, `HistoricVariableInstanceApi` | `Order shipped` |
| Error | `ApiException.getEngineErrorType()` | |

## Run the tests

```bash
./mvnw verify    # from clients/java-rest: the client's tests and the example's integration test (Docker required)
```

`OrderApprovalExampleIT` starts `operaton/operaton:<operaton.version>` with Testcontainers, runs the program and asserts the
activities of the history in order, the end state, the variables and the engine's error.
