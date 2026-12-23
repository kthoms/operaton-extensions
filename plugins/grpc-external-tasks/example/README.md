# gRPC External Tasks Plugin - example

An order process whose external tasks are worked by a Java gRPC worker: it reserves stock, charges the payment and ships the order, and reports an out-of-stock order and a declined payment as BPMN errors.

## What it shows

- The starter (`grpc-external-tasks-plugin-spring-boot-starter`) configured in `application.yaml`: loopback port 9090, the bearer token of the engine user `worker` (from `GRPC_WORKER_TOKEN`, no default), the engine's authorization enabled (the plugin refuses to start without it).
- A worker that is a plain Java program (`OrderWorker`) using the plugin's client: no engine classes, no REST. It waits on long-polling streams before the first order exists.
- The engine's authorization for workers: `WorkerSeed` creates the user `worker` and grants its group exactly `READ`, `READ_INSTANCE` and `UPDATE_INSTANCE` on the order process. A user with a valid token and no permissions gets no tasks (tested).

## Process model

![Order fulfilment](src/main/resources/bpmn/order-fulfilment.png)

`order-fulfilment`: Order received, Reserve stock (topic `reserve-stock`, error boundary `OUT_OF_STOCK` to Order rejected), Charge payment (topic `charge-payment`, error boundary `PAYMENT_DECLINED` to Release stock (topic `release-stock`) and Order cancelled), Ship order (topic `ship-order`), Order shipped.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd plugins/grpc-external-tasks                        # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL :5432 (operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
# the worker's bearer token has no default (a published one would let anyone fetch and complete its tasks); without
# it the plugin refuses to start. Generate one into example/.env (git-ignored) and load it
(umask 077; printf 'export GRPC_WORKER_TOKEN=%s\n' "$(openssl rand -hex 32)" > example/.env)
. example/.env
./mvnw -pl example spring-boot:run                    # engine with the gRPC server on localhost:9090
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

In a second shell, also in the extension's root, the worker with the same token (`. example/.env` loads it there):

```bash
. example/.env
GRPC_TOKEN="$GRPC_WORKER_TOKEN" \
  ./mvnw -pl example -q compile exec:java -Dexec.mainClass=io.github.kthoms.operaton.plugin.grpcexternaltasks.example.worker.OrderWorker
```

## Walkthrough

Start orders in Cockpit (Processes, Order fulfilment, start with variables `customer` String, `sku` String, `quantity` Integer, `amount` Double) or from a test.

- Happy path: `sku=widget`, `quantity=2`, `amount=99.5`: the worker reserves, charges and ships; the instance ends in Order shipped with `reservationId`, `receiptId` and `trackingNumber`.
- Out of stock: `sku=gadget`, `quantity=5`: the worker throws `OUT_OF_STOCK`; the instance ends in Order rejected with `rejectionReason`.
- Declined payment: `amount=900.0` (the limit is 500): the worker throws `PAYMENT_DECLINED`, releases the stock and the instance ends in Order cancelled with `declineReason`.
- Wrong token: a worker with another token is refused with UNAUTHENTICATED and its subscription ends.

## How it works

| Where | What |
|---|---|
| `order-fulfilment.bpmn` | the process; the `operaton:topic` of each service task is what the worker subscribes to |
| `application.yaml` | `operaton.bpm.authorization.enabled` and `operaton.extensions.plugin.grpc-external-tasks.*` |
| `WorkerSeed` | the engine user, group and authorization of the worker |
| `worker/OrderWorker` | the four handlers; returns `TaskResult.complete(...)` or `TaskResult.BpmnError(...)` |
| `worker/Warehouse` | the in-memory stock the handlers use |
| `OrderFulfilmentIT` | the scenarios above, with the worker connected over gRPC |

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify                     # Testcontainers (PostgreSQL); on Colima export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```
