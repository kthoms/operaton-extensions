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

Ports already taken? Set other host ports for all three commands, for example `export POSTGRES_PORT=15432 LOCALSTACK_PORT=14566 SERVER_PORT=18080` before `docker compose ... up` (`compose.yaml` and `application.yaml` read the same variables). Stop the services with `docker compose -f example/compose.yaml down -v`.

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user and any REST API is unauthenticated. Set `SERVER_ADDRESS` only on a machine nobody else can reach; the demo user and the REST API are then open to that network. The example ships no inbound secret.

## Walkthrough

With the services and the application running (see "Run it"), in a second terminal in `connectors/aws-kinesis`. The AWS CLI inside LocalStack is `awslocal` (AWS CLI v1, which takes `--data` as plain text).

**Happy path: a hot reading commands a shutdown.** Put a reading:

```bash
docker compose -f example/compose.yaml exec -T localstack awslocal kinesis put-record \
  --stream-name sensor-readings --partition-key dev-1 --data '{"deviceId":"dev-1","temperature":97}'
```

Within a second the subscription `readings` starts an `alert-process` instance ("Sensor alert") with business key `dev-1`; it runs to the end event `End_Shutdown` in one transaction (it has no wait state, so it is in the history, not among the running instances), and after its commit the connector puts the command on `device-commands`. Read it:

```bash
SHARD=$(docker compose -f example/compose.yaml exec -T localstack awslocal kinesis list-shards \
  --stream-name device-commands --query 'Shards[0].ShardId' --output text)
ITER=$(docker compose -f example/compose.yaml exec -T localstack awslocal kinesis get-shard-iterator \
  --stream-name device-commands --shard-id "$SHARD" --shard-iterator-type TRIM_HORIZON \
  --query ShardIterator --output text)
docker compose -f example/compose.yaml exec -T localstack awslocal kinesis get-records --shard-iterator "$ITER" \
  --query 'Records[].Data' --output text | tr '\t' '\n' | while read -r d; do echo "$d" | base64 -d; echo; done
```

It prints `{"command":"shutdown","deviceId":"dev-1","temperature":97}` (the CLI returns `Data` as Base64, hence the decode). A temperature of 90 or less puts `monitor` instead.

**Error path: a reading without a device id holds its shard.** Put a reading that lacks `deviceId`, the source of the business key, and then a normal one behind it:

```bash
docker compose -f example/compose.yaml exec -T localstack awslocal kinesis put-record \
  --stream-name sensor-readings --partition-key dev-2 --data '{"temperature":120}'
docker compose -f example/compose.yaml exec -T localstack awslocal kinesis put-record \
  --stream-name sensor-readings --partition-key dev-3 --data '{"deviceId":"dev-3","temperature":50}'
```

The application log shows `ERROR ... record sensor-readings/shardId-000000000000/<sequence number> does not fit the mapping: ... source '$.deviceId' yields no value` and `shard shardId-000000000000 waits 1000 ms before it reads record ... again (on-failure BLOCK)`, repeated with a growing wait. No instance is started for it, and the reading of `dev-3` behind it waits too: `on-failure: BLOCK` (the default) keeps the order of the shard and loses nothing. The log names the stream, shard and sequence number, never the data. To let the shard go on in this example, stop the application, add `on-failure: SKIP` to the subscription in `application.yaml` and start it again: the bad reading is logged at ERROR (`... is SKIPPED and lost (on-failure SKIP)`), and `dev-3` starts its instance (it ends at `End_Monitor`). In production, alert on the ERROR line instead and fix the producer.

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
