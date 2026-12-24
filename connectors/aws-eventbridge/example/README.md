# Amazon EventBridge connector — example

An order shipment: once an order is handed to the carrier, the process schedules a one-off delivery check three days ahead with EventBridge Scheduler and, after the engine transaction committed, puts an `OrderShipped` event on the event bus `orders`. A rule on the bus routes the event to the queue `order-events`, where other systems (here: the test) pick it up.

## What it shows

- the `eventbridge-schedule` connector creating a one-off schedule with its target, role and input, and returning its ARN into a process variable (`order-shipment.bpmn`);
- the `eventbridge-put-events` connector with `deliveryMode: AFTER_COMMIT`: the event leaves only after the process state is committed;
- a rule on the bus that routes the event (`localstack/init-aws.sh`);
- the failure path: a second shipment of the same order reuses the schedule name, the service answers `ConflictException`, the job fails, and after the retries an incident names the error code while nothing is announced.

## Process model

![Order shipment](src/main/resources/bpmn/order-shipment.png)

`src/main/resources/bpmn/order-shipment.bpmn` (open it in bpmn.io or Cockpit): Order handed to carrier, Schedule delivery check (asynchronous, so a failure is a job with retries and an incident), Publish OrderShipped event, Shipment announced.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/aws-eventbridge                         # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton), LocalStack 4566
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The credentials in `application.yaml` and `compose.yaml` (`test` / `test`, `operaton`, `demo`) are throwaway values for the local containers; none is a real secret, and nothing here is meant for production. The application listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}`): the demo user and the REST endpoint of the example are unauthenticated otherwise.

## Walkthrough

Ship an order and look at what arrived (the AWS CLI inside LocalStack is `awslocal`).

**Happy path.** Start a shipment:

```bash
curl -s -X POST http://localhost:8080/shipments -H 'Content-Type: application/json' \
  -d '{"orderId":"o-1","carrier":"parcel-post"}'
```

1. In Cockpit the instance runs through *Schedule delivery check* and *Publish OrderShipped event* and ends in *Shipment announced*.
2. The event is on `order-events`, routed there by the rule on the bus `orders`:

   ```bash
   docker compose -f example/compose.yaml exec localstack awslocal sqs receive-message \
     --queue-url http://localhost:4566/000000000000/order-events
   ```

   The message body is the EventBridge envelope with `source`, `detail-type` `OrderShipped` and the order in `detail`.
3. The one-off schedule of the delivery check was created:

   ```bash
   docker compose -f example/compose.yaml exec localstack awslocal scheduler get-schedule --name delivery-check-o-1
   ```

**Error path.** Send the same `curl` a second time. The second instance fails at *Schedule delivery check*: the schedule name `delivery-check-o-1` exists already, the service answers `ConflictException`, the job is retried and then an incident is raised that names the code (Cockpit, Incidents: `CreateSchedule failed: a schedule of this name exists already ... ConflictException`). Nothing is announced for the second shipment, because the event is put only after the commit of a step that never completed. On LocalStack this is also what a retry of the identical call returns; on AWS the identical call is idempotent (see the extension README).

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.aws-eventbridge` | the connection to LocalStack and the default bus |
| `order-shipment.bpmn`, `Task_ScheduleDeliveryCheck` | the `eventbridge-schedule` connector |
| `order-shipment.bpmn`, `Task_PublishShipped` | the `eventbridge-put-events` connector, after commit |
| `ShipmentController` | starts the process: `POST /shipments` |
| `localstack/init-aws.sh` | the bus, the rule, the two queues |

## Test it

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration test; Testcontainers (PostgreSQL, LocalStack), Docker required
```
