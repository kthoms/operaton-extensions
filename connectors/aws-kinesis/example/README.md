# Amazon Kinesis connector — example

Sensor alerts driven by Kinesis: a reading on the stream `sensor-readings` starts an alert process, and the process puts a `shutdown` command (above 90 degrees) or a `monitor` command on the stream `device-commands`, after the engine transaction committed.

## What it shows

- an inbound subscription that starts the process, taking the business key and the variables from the JSON reading, with a checkpoint in DynamoDB so a restart goes on after the last handled reading (`application.yaml`);
- the `kinesis-put-record` connector putting a command with the device id as partition key after the commit, so a command never exists for a process step that rolled back (`alert-process.bpmn`);
- two streams and a DynamoDB checkpoint table on LocalStack (`localstack/init-aws.sh`, the table is created by the connector with `create-checkpoint-table: true`).

## Process model

![Sensor alert process](src/main/resources/bpmn/alert-process.png)

`src/main/resources/bpmn/alert-process.bpmn` (open it in bpmn.io or Cockpit): Sensor reading received, gateway "Above 90 degrees?", then Command shutdown or Command monitoring, each a put on `device-commands`.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/aws-kinesis
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton), LocalStack 4566 (test/test)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user and any REST API is unauthenticated. Set `SERVER_ADDRESS` only on a machine nobody else can reach; the demo user and the REST API are then open to that network. The example ships no inbound secret.

Put a reading and read the command (the AWS CLI inside LocalStack is `awslocal`; the Kinesis CLI takes Base64 data):

```bash
docker compose -f example/compose.yaml exec localstack awslocal kinesis put-record \
  --stream-name sensor-readings --partition-key dev-1 \
  --data "$(printf '{"deviceId":"dev-1","temperature":97}' | base64)" --cli-binary-format raw-in-base64-out
SHARD=$(docker compose -f example/compose.yaml exec localstack awslocal kinesis list-shards \
  --stream-name device-commands --query 'Shards[0].ShardId' --output text)
ITER=$(docker compose -f example/compose.yaml exec localstack awslocal kinesis get-shard-iterator \
  --stream-name device-commands --shard-id "$SHARD" --shard-iterator-type TRIM_HORIZON \
  --query ShardIterator --output text)
docker compose -f example/compose.yaml exec localstack awslocal kinesis get-records --shard-iterator "$ITER"
```

A temperature above 90 puts `shutdown`, anything else `monitor`; the record's `Data` is Base64 in the CLI output.

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.aws-kinesis` | the connection to LocalStack and the `readings` subscription |
| `alert-process.bpmn`, `Task_Shutdown` / `Task_Monitor` | the `kinesis-put-record` connector |
| `localstack/init-aws.sh` | the two streams; the integration test runs the same script |

## Test it

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration test; Testcontainers (PostgreSQL, LocalStack), Docker required
```
