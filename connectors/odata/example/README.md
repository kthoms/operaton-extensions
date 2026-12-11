# OData connector — example

An order arrives from a web shop; the process finds the customer in the ERP by name (creating it when it is new), creates a sales order, releases it with an OData action, and cancels the order when the ERP refuses the release.

## What it shows

- `query` with a `$filter` template, `Name eq @name`, and the customer name bound as a literal: a name such as `x' or Name ne 'y` stays one string literal and cannot change the filter
- `create` of a customer (the ERP answers HTTP 204 with `OData-EntityId`; the process reads the new key from `entityKey`) and of the sales order (the ERP answers the created entity and an ETag)
- `action` `Sales.Release`, bound to the order, with `keyType=int` for the key that is text in the process; `bpmnErrorOn=CONFLICT` turns HTTP 409 into the BPMN error `ODATA_CONFLICT`, caught by an error boundary event
- `delete` of the order with `If-Match` set to the ETag of the creation
- one OData service in `application.yaml` with OAuth 2.0 client credentials, the secrets from the environment
- the integration tests: WireMock as the ERP and its token endpoint, PostgreSQL via Testcontainers

## Process model

![Order release](src/main/resources/bpmn/order-release.png)

`src/main/resources/bpmn/order-release.bpmn`: Order received, Find customer, the gateway Customer known? leads to Create sales order directly (yes) or through Create customer (no), then Release order. The boundary error event Release refused on Release order leads to Cancel order and the end Order cancelled; otherwise the process ends at Order released. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/odata                                 # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait # PostgreSQL 5432, fake ERP (WireMock) with an OData v4 service and a token endpoint on 8089
./mvnw install -Dmaven.test.skip                    # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The requests land in WireMock: http://localhost:8089/__admin/requests. The stubs are in `wiremock/mappings`: the customers `Acme` (`C-1`) and `Blocked Ltd` (`C-2`) exist, any other name is new; an order of `Blocked Ltd` (order 5002) cannot be released (HTTP 409 `Sales.CreditBlocked`), every other order (5001) can. To talk to a real service set `ERP_SERVICE_ROOT`, `ERP_TOKEN_URL`, `ERP_CLIENT_ID`, `ERP_CLIENT_SECRET` and `ERP_SCOPE`, and change the entity sets, properties and the action name in the model to yours.

## Walkthrough

Receive an order from code, for example a controller or a test: `OrderService.receive("Acme", "P-100", 3)`. The customer name is free text from the shop; it is only ever a value of the filter.

1. Known customer: `Acme` is found (`GET Customers?$filter=Name eq 'Acme'&$select=Id,Name`), the order is created for `C-1` and released. The process ends at "Order released" with `orderKey` `5001` and `orderState` `RELEASED`.
2. New customer: `Newcomer GmbH` is not found, the customer is created (`customerId` is the key from `OData-EntityId`), then the order is created and released.
3. Hostile name: `x' or Name ne 'y` is sent as `Name eq 'x'' or Name ne ''y'`; the ERP sees one literal.
4. Refused release: the order of `Blocked Ltd` is created, the release answers HTTP 409; the error boundary event catches `ODATA_CONFLICT` (`releaseErrorCode`, `releaseErrorMessage` with the HTTP status and the ERP error code `Sales.CreditBlocked`, no ERP text), the order is deleted with its ETag and the process ends at "Order cancelled".
5. Outage: a 5xx answer or a network failure is not modelled. The tasks with a remote side effect (`createCustomer`, `createOrder`, `releaseOrder`, `cancelOrder`) are `asyncBefore`, so each one runs as a job: the failure rolls back only that job, the job is retried (`failedJobRetryTimeCycle` `R2/PT1S`: two attempts, one second apart) and then shows as an incident in Cockpit, while the customer and the order created before stay in the ERP. A `create` is not idempotent: a retry of `createOrder` after the ERP accepted the first request creates a second order (see the connector README, Usage).

## How it works

- `order-release.bpmn`: connector configuration per task (`operaton:connectorId` `odata`, the parameters as input parameters, the results as output parameters).
- `application.yaml`: the OData service; the secrets come from the environment.
- `OrderService`: starts the process; `DemoUsers`: seeds alice and bob.

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's integration tests
# OrderReleaseIT: PostgreSQL via Testcontainers, WireMock as the ERP
```
