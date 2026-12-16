# AWS Lambda connector — example

An order process: a synchronous Lambda call checks the customer's credit, a rejection comes back as a BPMN error and ends the order, an approved order is handed to the warehouse with an asynchronous Lambda call.

## What it shows

- `lambda-invoke` as a connector with a map payload and the response mapped to a variable
- a function error (`CreditRejected` raised by the function) caught by a boundary error event with the same error code, the function's message in `rejectionReason`
- a second, catch-all boundary event ("Credit check failed") for every other function error, because a BPMN error that nothing catches ends the process instance silently; its error code and message land in `failureCode` and `failureReason`. `onFunctionError: bpmnError` is set on the task for this: with the default, a crashing function would instead fail the job and show up as an incident
- an asynchronous invocation (`invocationType: Event`) that completes at once with the request id
- the Spring Boot starter with a named connection in `application.yaml`

## Process model

![Order credit check](src/main/resources/bpmn/order-credit-check.png)

`src/main/resources/bpmn/order-credit-check.bpmn`: Order received, Check credit (function `credit-check`, error boundary "Credit rejected" to Order rejected, catch-all error boundary "Credit check failed" to Credit check failed), Notify warehouse (function `notify-warehouse`, asynchronous), Order accepted. Open the file in bpmn.io or Cockpit to see it.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/aws-lambda                              # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, LocalStack Lambda on 127.0.0.1:4566 (loopback only, credentials test/test), both functions deployed
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit: http://localhost:8080 (demo / demo)
```

LocalStack starts the function runtimes as containers, so `compose.yaml` mounts the Docker socket; the first start pulls the Python Lambda runtime image.

## Walkthrough

Start an order from code, for example a REST controller or a test, with `OrderService.submit("order-1001", "ACME", 250)`.

1. Happy path: `credit-check` approves (`creditDecision` holds `{"approved": true, "orderId": "order-1001", "remainingCredit": 750}`), "Notify warehouse" completes at once with `warehouseRequestId`, and the instance ends in "Order accepted". The warehouse function logs `PICK order=order-1001 customer=ACME` a moment later: `docker compose -f example/compose.yaml exec lambda awslocal logs filter-log-events --log-group-name /aws/lambda/notify-warehouse`.
2. Rejection: `OrderService.submit("order-1002", "ACME", 5000)` exceeds the limit of 1000; the function raises `CreditRejected`, the boundary event catches it, `rejectionReason` holds the function's message and the instance ends in "Order rejected".
3. Bug in the function: `OrderService.submit("order-1003", "UNKNOWN", 100)`; the function has no credit limit for an unknown customer and fails with a `KeyError`. That is not a rejection: the catch-all boundary event routes it, `failureCode` is `KeyError`, `failureReason` names the customer and the instance ends in "Credit check failed". Remove the catch-all boundary event and set `onFunctionError` back to its default to see the other option: the job fails, retries and ends in an incident that Cockpit shows.

## How it works

- `order-credit-check.bpmn`: connector configuration per task; the first error boundary event uses the function's exception class as error code, the second catches everything else.
- `application.yaml`: the `orders` connection (endpoint, credentials; drop them for real AWS).
- `localstack/functions/*/handler.py`: the two functions (timeout set to 10 s explicitly, in compose and in the test), deployed by `localstack/init-functions.sh` (compose) and by the test (SDK) from the same files.
- `OrderService`: starts the process.

## Run the tests

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; OrderCreditCheckIT: PostgreSQL and LocalStack via Testcontainers, Docker required
```
