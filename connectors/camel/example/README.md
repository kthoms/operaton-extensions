# Apache Camel — example

Order fulfilment with Camel routes around an Operaton process: JSON order files dropped into an inbox folder start the process, a service task asks a credit-check route, large orders wait for an approver, and a route that works the external task topic `ship-order` writes the shipping label.

## What it shows

- a Camel route that **starts a process** (`from("file:...") ... to("operaton-bpm:start?processDefinitionKey=order-fulfilment")`) with the order as variables and the order id as business key (`OrderRoutes`, route `order-inbox`);
- a service task that **calls a Camel route** through `${camelSend}` and takes the reply as process variables; the route raises the BPMN error `CUSTOMER_BLOCKED` with a reply header (route `credit-check`, `Task_CheckCredit`);
- a route that **works an external task** (`from("operaton-bpm:poll-externalTasks?topic=ship-order...")`): its result completes the task, a `BpmnError` of the route raises the BPMN error `INVALID_ADDRESS` that sends the order to `bob` (route `ship-order`, `Task_ShipOrder`);
- a file that is not a valid order moved to `.failed` with no process started.

## Process model

![Order fulfilment](src/main/resources/bpmn/order-fulfilment.png)

`src/main/resources/bpmn/order-fulfilment.bpmn`: Order received, *Check credit* (boundary error *Customer blocked* ends in Credit refused), gateway *Approval needed?* (yes: user task *Approve order* for group `approvers`, then *Approved?*, no: Order rejected), *Ship order* (external task `ship-order`; boundary error *Invalid address* leads to the user task *Correct address* for group `support`, which returns to *Ship order*), Order shipped; three end events. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/camel                                   # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo); approver: alice / alice, support agent: bob / bob
```

Drop an order into the inbox folder (`example/target/orders/inbox`, created on the first start; the routes pick files up every 500 ms):

```bash
mkdir -p example/target/orders/inbox
echo '{"orderId":"o-1","customer":"acme","total":250,"address":"1 Main Street, Springfield"}' > example/target/orders/inbox/o-1.json
cat example/target/orders/outbox/o-1.label            # the shipping label, a moment later
```

## Walkthrough

- **Happy path.** The order `o-1` above (total up to 1000) starts the process, the credit check passes, the order is shipped: the label `example/target/orders/outbox/o-1.label` exists and the instance has ended at "Order shipped". The processed file moves to `example/target/orders/inbox/.done`.
- **Approval.** An order with `"total":4500` stops at "Approve order": log in to Tasklist as `alice`, claim the task and complete it with the variable `approved` set to `true` (shipped) or `false` ("Order rejected", no label).
- **Business error.** An order of the customer `blocked-corp` is refused by the credit check: the route answers with the header `CamelOperatonBpmErrorCode=CUSTOMER_BLOCKED`, the boundary event catches it and the instance ends at "Credit refused".
- **Invalid address.** An order with an empty `"address"` makes the shipping route throw a `BpmnError`: the instance moves to "Correct address" for `bob`; complete the task with the variable `address` set and the order is shipped.
- **Broken file.** A file that is not JSON (or lacks a field) is moved to `example/target/orders/inbox/.failed`; Camel logs the error and no instance is started.

## How it works

| Where | What |
|---|---|
| `OrderRoutes`, `order-inbox` | reads the file (JSON data only, no type information), sets the business key, `operaton-bpm:start` |
| `order-fulfilment.bpmn`, `Task_CheckCredit` | `operaton:delegateExpression="${camelSend}"` with the input parameters `endpoint`, `variables`, `replyAsVariables` |
| `OrderRoutes`, `credit-check` | the route behind `direct:check-credit`: `approvalNeeded`, or the error code header |
| `order-fulfilment.bpmn`, `Task_ShipOrder` | external task, topic `ship-order`, with the boundary error `INVALID_ADDRESS` |
| `OrderRoutes`, `ship-order` | `operaton-bpm:poll-externalTasks`, `retries=2&retryTimeout=5s` (the retry policy for an unexpected exception: not triggered by this example, see the connector README), writes the label with the file component; the Map body sets the variable `trackingNumber` |
| `application.yaml` | datasource, the folders `order.inbox` and `order.outbox` |
| `SeedUsers` | `alice` (group `approvers`) and `bob` (group `support`) |

## Test it

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; Testcontainers (PostgreSQL) integration test, Docker required
```

`OrderProcessIT` runs all paths above end to end: the folder files are real, the process runs on PostgreSQL.
