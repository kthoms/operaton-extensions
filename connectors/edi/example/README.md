# EDI connector — example

A manufacturer receives purchase orders from a retailer as EDIFACT ORDERS. The process acknowledges each interchange with a CONTRL (accepted or rejected, checked against the ORDERS structure the manufacturer works with), reads an accepted order, and answers it with an ORDRSP that confirms the lines as ordered.

## What it shows

- `ACKNOWLEDGE` with the connector (`acknowledge`): a CONTRL addressed back to the sender, stored as the file variable `acknowledgement` (`resultVariable`); the output `accepted` drives the gateway. An order that breaks the schema is rejected (the CONTRL says where) and the process ends without an answer;
- `VALIDATE` with `failOnInvalid` and `bpmnErrorCode` (`checkOrder`): a document that is not readable EDI at all throws the BPMN error `ORDER_UNREADABLE`, caught by the boundary event. No output is mapped on that task, as the connector README advises for tasks with an error boundary event; the `acknowledge` task after it has the output mappings and no boundary event;
- `PARSE` (`parseOrder`): the order as a map (`orderInterchange`), the same schema applied again;
- the `buildResponse` delegate builds the ORDRSP map from the order: the parties swap sides, the BGM becomes a purchase order response (`231`, accepted without amendment `29`), the lines are kept;
- `WRITE` (`writeResponse`): the map is written as an interchange in ISO 8859-1 (`UNOC`) with computed trailers, stored as the file variable `orderResponse`;
- the `receiveOrder` delegate loads the reduced ORDERS D.96A schema (`src/main/resources/edi/orders-schema.xml`) as a file variable and picks the control number of the acknowledgement; a real system would take the schema from the partner agreement and the number from a sequence per partner;
- a second process, `order-intake-x12`, for the US variant (kept on purpose: issue #430 explicitly names the X12 850/855 variant, and it shows the 997, which the EDIFACT process cannot): an X12 850 purchase order is acknowledged with a **997** (no schema) and answered with an **855** that accepts every line (`BAK*00*AC`, `ACK*IA` per `PO1`); the `receiveX12Order` and `buildX12Response` delegates are the X12 counterparts of the EDIFACT ones; sample `src/test/resources/purchase-order.edi`;
- limits in `application.yaml` (`operaton.extensions.connector.edi`).

## Process model

![Order intake](src/main/resources/bpmn/order-intake.png)

Four connector tasks and two delegate tasks, one user task (the hand-over to the buyer is manual in the demo). `order`, `acknowledgement` and `orderResponse` are file variables; `orderInterchange` and `response` are maps.

The X12 process `order-intake-x12` has the same shape (`order-intake-x12.bpmn`, `order-intake-x12.png`) with the 997 and 855 in place of the CONTRL and ORDRSP.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/edi                                     # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; alice / alice and bob / bob, the password is the user id: throwaway users for local runs only)
```

## Walkthrough

Happy path: start the process with the order as the file variable `order` over the REST API (the API is unauthenticated in this demo and listens on 127.0.0.1 only: use it for local runs only, and do not set `SERVER_ADDRESS` to a public address, because the seeded users have trivial passwords):

```bash
curl -H 'Content-Type: application/json' \
  http://localhost:8080/engine-rest/process-definition/key/order-intake/start \
  -d "{\"variables\":{\"order\":{\"type\":\"File\",\"value\":\"$(base64 < example/src/test/resources/orders.edi | tr -d '\n')\",\"valueInfo\":{\"filename\":\"order.edi\",\"mimetype\":\"application/edifact\"}}}}"
```

The instance waits at `sendResponse` for the group `sales`. `GET /engine-rest/process-instance/{id}/variables/acknowledgement/data` is the CONTRL (`UCI+IC-1001+4012345000009:14+4098765000008:14+7'`: interchange accepted), `.../orderResponse/data` the ORDRSP (`BGM+231+R-PO-1001+29'`). Complete the task to end the process at `Order confirmed`.

Rejection: remove both `NAD` segments of `orders.edi` and fix the segment count in `UNT` (`UNT+10+1'`): the CONTRL says the message is rejected (`UCM+1+ORDERS:D:96A:UN+4'`, `UCS` and `UCD` naming the segment and the problem) and the process ends at `Order rejected` without an ORDRSP. Error path: a file that is no EDI ends at `Order unreadable` through the error boundary event of `checkOrder`. X12: start `order-intake-x12` with `purchase-order.edi` as `order`: the 997 (`AK5*A`, `AK9*A*1*1*1`) is `acknowledgement`, the 855 is `orderResponse`.

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.edi` | the limits |
| `order-intake.bpmn`, `order-intake-x12.bpmn`: `checkOrder`, `acknowledge`, `parseOrder`, `writeResponse` | the `edi` connector |
| `ReceiveOrder` | loads the schema, picks the acknowledgement's control number |
| `BuildResponse`, `BuildX12Response` | build the ORDRSP / 855 map from the order |
| `ReceiveX12Order` | checks the order, picks the 997's nine-digit control number |
| `SeedUsers` | the users `alice` and `bob` and the group `sales` (`demo` joins it) |

## Test it

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers (PostgreSQL) integration test, Docker required
```
