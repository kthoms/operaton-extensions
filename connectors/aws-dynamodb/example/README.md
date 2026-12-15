# AWS DynamoDB Connector — example

A parcel service tracks every shipment in DynamoDB: each scan of a parcel starts a process that registers an unknown shipment, updates the shipment state of a known one with an optimistic lock, records the scan and reads the scan history back.

## What it shows

- `aws-dynamodb-get` reading the shipment state with a consistent read, and an exclusive gateway on `found`.
- `aws-dynamodb-put` with the condition `attribute_not_exists(shipmentId)`, so two scans cannot both register the same shipment.
- `aws-dynamodb-update` with `version = :expected`: a scanner that works with an outdated version fails the condition, and the connector's `conditionFailedErrorCode` turns that into the BPMN error `VersionConflict`, caught by a boundary event.
- `aws-dynamodb-query` with a sort-key condition (`begins_with(entry, :scan)`), newest first, bounded by `maxItems`.

The table `shipment-tracking` holds two kinds of items per shipment under the same partition key `shipmentId`: one `STATE` item (status, location, version) and one `SCAN#<timestamp>` item per scan; the sort key is `entry`.

## Process model

![Shipment tracking process](src/main/resources/bpmn/shipment-tracking.png)

A scan starts the process. The shipment state is read; a known shipment is updated with the version check, an unknown one is registered. Both ways record the scan and load the scan history. A version conflict ends the process in "Update rejected".

## Prerequisites

JDK 21 and Docker.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/aws-dynamodb
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL and DynamoDB (LocalStack, table created at startup)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit: http://localhost:8080 (demo / demo)
```

Throwaway credentials, public by design: PostgreSQL `operaton` / `operaton` on `127.0.0.1:5432`; DynamoDB (LocalStack) on `127.0.0.1:4566` with access key `test` and secret key `test`. For AWS DynamoDB remove `endpoint`, `access-key` and `secret-key` from `application.yaml`; the credentials then come from the AWS default provider chain.

## Walkthrough

Start the process with a scan (REST API of the engine, or Cockpit):

```bash
curl -s -u demo:demo -H 'Content-Type: application/json' \
  http://localhost:8080/engine-rest/process-definition/key/shipment-tracking/start \
  -d '{"variables":{
        "shipmentId":{"value":"S-1001"},
        "location":{"value":"Hamburg"},
        "status":{"value":"IN_TRANSIT"},
        "scannedAt":{"value":"2026-03-01T08:00:00Z"}}}'
```

Happy path: the shipment is unknown, so it is registered with `version = 1`, the scan is recorded and the history has one entry (`scanCount = 1`). Start the process again for `S-1001` with `"location": "Berlin"`, `"status": "DELIVERED"` and a later `scannedAt`: the shipment is known, the state is updated to `version = 2` (`newVersion = 2`) and `scanCount = 2`, `latestLocation = Berlin`.

Error path: start the process for `S-1001` with an additional variable `"expectedVersion": {"value": 1, "type": "Long"}`. The shipment is at version 2, the condition `version = :expected` fails, the BPMN error `VersionConflict` is caught and the instance ends in "Update rejected"; the state and the scan history are unchanged. Without `expectedVersion` the process uses the version it just read, so a conflict only occurs when another worker updates the shipment between the read and the update.

## How it works

- [`shipment-tracking.bpmn`](src/main/resources/bpmn/shipment-tracking.bpmn): the four connector tasks and the boundary event. The condition, the update expression and the error code are inputs of the tasks.
- [`application.yaml`](src/main/resources/application.yaml): the connection `shipments` (`operaton.extensions.connector.aws-dynamodb.connections.shipments`).
- [`localstack/init-table.sh`](localstack/init-table.sh): creates the table when LocalStack starts; the integration test creates it through the AWS SDK.
- [`ShipmentTrackingApplication`](src/main/java/io/github/kthoms/operaton/connector/awsdynamodb/example/ShipmentTrackingApplication.java): the Spring Boot application; the starter registers the engine plugin and the connections, the process uses the connectors only.

## Run the tests

```bash
cd connectors/aws-dynamodb
./mvnw verify   # the extension's tests and the example's Testcontainers integration test (PostgreSQL, LocalStack), Docker required
```
