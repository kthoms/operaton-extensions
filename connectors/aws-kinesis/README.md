# Amazon Kinesis connector

Puts records to Amazon Kinesis Data Streams from BPMN after the engine transaction commits and starts processes or correlates messages from stream records.

## When to use

- A process must **put a record on a Kinesis stream** (an event, a command, a telemetry item), and the record must only exist if the process state it announces was committed.
- Stream records must **start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the record (JSON path, partition key, shard id, sequence number, arrival time).
- Several engine nodes should share the shards of a stream without a separate consumer framework.

Not for: exactly-once end to end (delivery is at-least-once in both directions, see below; use a transactional outbox when a lost record is not acceptable), enhanced fan-out and the Kinesis Client Library (this reads shards with `GetRecords`, five reads per second and shard are shared with every other consumer of the stream), aggregated records of the Kinesis Producer Library (they are not de-aggregated: the record is handled as one binary blob), streams with more than 1000 shards per subscription, and Camunda 8 connectors (this is a fresh implementation for Operaton). What to do instead:

- **Enhanced fan-out:** when other consumers use up the shared read limit (the connector logs throttled reads at WARN and then ERROR), raise `poll-interval` so the subscription takes fewer of the five reads per second, or let an enhanced fan-out consumer (KCL, a Lambda function) read the stream and forward the records to the engine, for example by putting them on a stream of their own that this connector reads.
- **KPL aggregation:** let the producer put plain records (`AggregationEnabled=false` in the Kinesis Producer Library), or read the aggregated records with `body-format: BASE64` and de-aggregate them in a process step (a Java delegate with the `kinesis-aggregation` library); a mapping by `$` path does not work on them.
- **More than 1000 shards:** a subscription refuses such a stream at start (`max-shards`). Read it with the Kinesis Client Library, or split the producers over several streams of at most 1000 shards, each with its own subscription.

### Delivery semantics

| Side | Guarantee |
|---|---|
| Outbound, `AFTER_COMMIT` (default) | Queued by a transaction listener on `COMMITTED` and put by the connector's own sender threads: nothing is put when the transaction rolls back, and the committing thread returns at once. It never waits for AWS and never holds the engine's database connection while AWS is unreachable. The records are validated (stream name, sizes, partition key, hash key) while the task runs, so a bad record fails the task and rolls back. The commit and the put are not atomic: if the JVM dies in between, or AWS stays unreachable, the records are lost. A failure is logged at ERROR (operation, stream, record count, the AWS error code; never the data or the partition keys) and passed to the `DeliveryFailureHandler`. The sender queue is bounded (`delivery.after-commit.queue-capacity`); with `delivery.failure-mode: THROW` records that cannot be queued are also thrown to the caller of the committed command. The default is **one sender thread**, so the records reach Kinesis in commit order. On a plain engine, call `plugin.close()` after closing the engine: the sender threads are daemons, so a JVM that exits without it loses the queued records without any log line. There is no result (shard id and sequence number are not known yet). |
| Outbound, `IMMEDIATE` | Put synchronously inside the transaction; `shardId` and `sequenceNumber` are available; a rollback does not recall the record. A failure fails the task (see "Failures" below). |
| Inbound | At-least-once. The checkpoint is written after a batch was handed to the engine, so a crash in between delivers the records again. A `START_PROCESS` or `START_BY_MESSAGE` subscription drops a record it already started an instance for (process variable `kinesisEventId`, `deduplicate: true`; a running instance is always found, an ended one only while the engine keeps variable history in its database, that is not at history level `none` or `activity` and not with the default DB history event handler switched off, see "Duplicate check per record" below). A `CORRELATE_MESSAGE` subscription cannot: the second delivery fails as "no waiting instance". Records of one shard are handled in order; one failing record holds back its shard only (see "Failure handling"). |

### Failures

- An `IMMEDIATE` put that fails (the stream does not exist, throttling beyond the SDK retries, a timeout, a network error) throws `AwsDeliveryException` from the task: the job retries and ends as an **incident** after its retries. The connector raises **no BPMN error**; a caller that wants to branch on a failed put catches the incident or models the put with an error boundary on its own delegate.
- A `PutRecords` call that Kinesis answers with partly rejected records (`FailedRecordCount`) sends only the rejected records again, up to `put-records-max-attempts` times with a growing wait and never past `max-call-duration`; when records are still rejected, or the time is up, the call fails with `AwsDeliveryException` naming the error codes and the indexes of the records that were not confirmed. **The records Kinesis stored stay stored**: a retry of the job puts them again (duplicates), because Kinesis has no idempotency key for puts. Keep consumers tolerant, or use `PutRecord` where a duplicate is not acceptable.
- A put the SDK retried after a timeout may have stored the record although the call reported a failure (at-least-once).
- **After a put Kinesis confirmed, no later step fails the job.** If the answer carries no readable shard id or sequence number, a `WARN` naming the stream and the AWS connection is logged, `<prefix>ShardId` and `<prefix>SequenceNumber` stay unset, and the task completes. If writing the result variables fails after a confirmed put, the same applies: a `WARN` and the variables stay unset. Test your process for unset result variables when you use `IMMEDIATE`.
- Exception messages and logs never contain record data, partition keys or text of the AWS error message (which can echo parts of a request): they carry the AWS error code, the HTTP status, the request id, `timeout` or `I/O error`.

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.aws-kinesis</groupId>
  <artifactId>aws-kinesis-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the plugin with the connect plugin, then close it after the engine:

```java
AwsConnectionConfig aws = new AwsConnectionConfig();
aws.setRegion("eu-central-1");                       // credentials: the AWS default provider chain
AwsKinesisConnectorPlugin plugin = new AwsKinesisConnectorPlugin();
plugin.setConnections(Map.of("aws", aws));
plugin.setSubscriptions(List.of(InboundSubscription.builder("alerts")
    .stream("alerts").startProcess("alert-process").businessKey("$.alertId").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin));
// ... after the engine is closed: plugin.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.aws-kinesis</groupId>
  <artifactId>aws-kinesis-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

and configure at least one connection under `operaton.extensions.connector.aws-kinesis.connections` (the application refuses to start without one; `enabled: false` switches the integration off). The starter brings `operaton-engine-plugin-connect`, which the Operaton Spring Boot starter registers, so the connectors work in BPMN without further setup; the engine itself comes from the Operaton starter of the application.

Shared engine (Tomcat, WildFly): put `aws-kinesis-connector` and its dependencies (AWS SDK `kinesis`, `dynamodb`, `apache-client` and what they bring) into the shared `lib/`. A shared engine registers a plugin in `bpm-platform.xml`, which can set only text, number and boolean properties. Settings for plain values go there; connections (a map) and subscriptions (a list) cannot be written in XML, and secrets should come from the environment rather than from the file. Both are set in a small subclass of the plugin that the container instantiates by its class name (the engine test `SharedEnginePluginTest` registers one without any property):

```java
package com.example;

public class PartnerKinesisPlugin extends AwsKinesisConnectorPlugin {
    public PartnerKinesisPlugin() {
        AwsConnectionConfig aws = new AwsConnectionConfig();
        aws.setRegion("eu-central-1");
        aws.setAccessKey(System.getenv("KINESIS_ACCESS_KEY"));   // or leave both unset for the default provider chain
        aws.setSecretKey(System.getenv("KINESIS_SECRET_KEY"));
        setConnections(Map.of("aws", aws));
        setSubscriptions(List.of(InboundSubscription.builder("alerts")
            .stream("alerts").startProcess("alert-process").businessKey("$.alertId").build()));
    }
}
```

```xml
<process-engine name="default">
  <plugins>
    <plugin>
      <class>org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin</class>
    </plugin>
    <plugin>
      <class>com.example.PartnerKinesisPlugin</class>
      <properties>
        <property name="defaultConnection">aws</property>
        <property name="stringVariableLimit">4000</property>
        <property name="shutdownTimeoutMillis">30000</property>
      </properties>
    </plugin>
  </plugins>
</process-engine>
```

The connectors find their connections through the plugin of the engine that runs the task, so several engines in one JVM work. The jar of the subclass goes into `lib/` as well. A shared engine has no hook to close the plugin after the engine: the sender threads are daemons, so records queued at shutdown can be lost, which is the at-least-once caveat above.

### IAM permissions

Kinesis: `kinesis:PutRecord`, `kinesis:PutRecords` (outbound); `kinesis:ListShards`, `kinesis:GetShardIterator`, `kinesis:GetRecords` (inbound). DynamoDB, on the checkpoint table only: `dynamodb:DescribeTable`, `dynamodb:GetItem`, `dynamodb:UpdateItem`, and `dynamodb:CreateTable` only with `create-checkpoint-table: true`.

## Usage

**Who can use what.** The connectors and delegates act with the credentials of the connection, never with any of the caller: whoever can deploy a BPMN model, or start a process whose model takes the stream from a variable, can put records on every stream those credentials allow. Give each connection an IAM policy limited to the streams and actions it needs (see "IAM permissions"), use separate connections for separate trust levels, and do not take the stream name from untrusted input. A subscription reaches only the process definitions and messages named in its configuration, but any party that can write to its stream starts those processes or correlates those messages: secure who may `PutRecord` to it.

### Put a record: connector `kinesis-put-record`

```xml
<serviceTask id="publish" name="Publish order event">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="stream">order-events</operaton:inputParameter>
        <operaton:inputParameter name="partitionKey">${orderId}</operaton:inputParameter>
        <operaton:inputParameter name="data">${event}</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>kinesis-put-record</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| Parameter | Meaning |
|---|---|
| `connection` | name of the AWS connection; default: the default connection |
| `stream` | required: the stream name (1 to 128 characters of letters, digits, `_`, `.`, `-`) |
| `data` | required: text; a map, list or bean is written as JSON, a Spin value as its JSON/XML text, a `byte[]` as it is |
| `partitionKey` | required: 1 to 256 characters; records with one key go to one shard in order |
| `explicitHashKey` | optional: a decimal number from 0 to 2^128-1 that chooses the shard instead of the hash of the partition key |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |

Unknown parameters fail the connector call. Output parameters: `deliveryMode`, `recordCount` and, for `IMMEDIATE`, `shardId` and `sequenceNumber` (absent when Kinesis confirmed the record but the answer could not be read).

### Put several records: connector `kinesis-put-records`

```xml
<serviceTask id="publishAll" name="Publish order lines">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="stream">order-events</operaton:inputParameter>
        <operaton:inputParameter name="partitionKey">${orderId}</operaton:inputParameter>
        <operaton:inputParameter name="records">${orderLines}</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>kinesis-put-records</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

Parameters: `connection`, `stream`, `records` (required: a list; each item is the data itself or a map with `data`, `partitionKey`, `explicitHashKey`), `partitionKey` (the default key of items that have none) and `deliveryMode`. Output parameters: `deliveryMode`, `recordCount`.

### Delegates

`operaton:delegateExpression="${kinesisPutRecord}"` and `${kinesisPutRecords}` (Spring beans from the starter, expression beans registered by the plugin on plain engines), or `operaton:class` with `KinesisPutRecordDelegate` / `KinesisPutRecordsDelegate` (they find the connections through the engine). The parameters are the same, given as input parameters of the service task, and for `IMMEDIATE` the delegates set `<prefix>ShardId` and `<prefix>SequenceNumber` (put-record) or `<prefix>RecordCount` (put-records) as process variables; the prefix is the parameter `resultPrefix`, default `kinesis`. A shard id has at most 128 and a sequence number at most 129 characters: with a `string-variable-limit` below 129 an `IMMEDIATE` put through `KinesisPutRecordDelegate` or `KinesisPutRecordsDelegate` (the refusal is a check of the delegates only) on an engine without Spin JSON is refused before the call (a record that was put cannot be recalled).

Credentials are never accepted per call: any local variable of the calling execution whose name looks like a credential or a connection setting (`accessKey`, `secretKey`, `sessionToken`, `endpoint`, `region`, `profile`, `url`, `token`, `password`, ...) fails the task, whether or not the connector reads it (this scan of the local variables is done by the delegates; the connectors `kinesis-put-record` and `kinesis-put-records` refuse inputs with a credential-like name, `Params.requireKnown`); this is deliberately wider than the declared inputs (the `azure-eventhubs` connector does the same), so rename such a variable or set it on an execution that does not call the connector.

### Consume: subscriptions

A subscription reads all shards of one stream and per record either starts a process (`START_PROCESS`), correlates a message to waiting instances (`CORRELATE_MESSAGE`) or starts a process through a message start event (`START_BY_MESSAGE`). Values come from **source expressions**:

| Source | Value |
|---|---|
| `body` | the data as text (UTF-8, or Base64 with `body-format: BASE64`) |
| `partitionKey`, `stream`, `shardId` | text |
| `sequenceNumber` | text (up to 129 digits) |
| `arrivalTime` | epoch milliseconds (number) |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON body: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional; a missing required value is a mapping failure. Business key, correlation keys (message correlation: the target must have equal variables) and variables are mapped this way. Without `variables`, the whole body is set as `payload`. Every started instance carries the process variable `kinesisEventId` (`connection/subscription/stream/shard/sequenceNumber`) when `deduplicate` is on, the key of the de-duplication; the name is reserved: a subscription cannot map a variable of that name.

```yaml
operaton.extensions.connector.aws-kinesis:
  default-connection: aws
  connections:
    aws:
      region: eu-central-1
      checkpoint-table: operaton-kinesis-checkpoints
  subscriptions:
    - name: alerts
      stream: sensor-alerts
      action: start-process
      process-definition-key: alert-process
      business-key: "$.deviceId"
      variables:
        temperature: "$.temperature"
```

**Checkpoints and shard leases.** Kinesis has no consumer groups or offsets, so the connector keeps them itself in a DynamoDB table (default `operaton-kinesis-checkpoints`, partition key `leaseKey` of type string; with `create-checkpoint-table: true` the connector creates it with on-demand capacity, otherwise a missing table stops the start). A node reads a shard only while it holds the shard's lease (conditional updates, `lease-duration`, default 30 s, renewed every third of it): several engine nodes with the same subscription name share the shards, and a node that stops or dies loses them after the lease expired. The key of a shard is `<subscription name>#<stream>#<shard id>`: **renaming a subscription starts it from `start-position` again, and two subscriptions with different names each get every record.** Leases use the clock of each node; keep clocks within a few seconds (NTP), far below `lease-duration`. `checkpoint-store: MEMORY` keeps them in the JVM instead (lost on restart, not shared): for tests and single-node trials only.

**Start position.** A shard without a checkpoint starts at `start-position`: `LATEST` (default, from now on) or `EARLIEST` (the oldest record still retained). Under `LATEST` the start time of a shard is stored in the checkpoint table (as the checkpoint `AT_TIMESTAMP:<epoch ms>`) before the shard is first read, and stays there until the first record was handled; a node that takes the shard over, and an iterator built again after a failed read, read from that time (`AT_TIMESTAMP`), so records that arrive during a rolling deploy or a lease handover are not skipped. The start time is the node's clock minus `clock-skew-margin` (default 5 minutes), because Kinesis compares it with its own arrival times: in those cases records that arrived up to that margin before the start are handed to the engine too (at-least-once), while a node clock ahead of AWS by more than the margin would lose records. Under `LATEST` a shard that was already closed (resharded) and has neither a checkpoint nor a stored start time when the subscription first starts is skipped; a closed shard with a stored start time (split while every node was down) is read to its end, and its children then from their oldest record.

**Resharding.** The shard list is read every `shard-refresh-interval` (default 60 s). A child shard is read only after its parent was read to its end, so the order per partition key holds across a split or merge; children appear in the subscription at the latest after the refresh interval. A stream with more than `max-shards` shards (default 100, at most 1000) stops the start.

Failure handling:

- A record that is not valid UTF-8 (for `JSON` and `TEXT`), not JSON where a `$` path needs JSON, nested deeper than `max-json-depth` (default 64), larger than `max-body-bytes` (default 1 MiB) or that lacks a required value is a **mapping failure**; an **engine failure** is a different class (no process waits for the message, the process throws, optimistic locking; a message start event of the same name is deliberately not used by `CORRELATE_MESSAGE`).
- `on-failure: BLOCK` (default) holds **only that shard** at the failing record: it is read again after `retry-backoff` (default 1 s, doubling up to `max-retry-backoff`, default 30 s), the other shards go on, and nothing is lost. The failure is logged at ERROR with stream, shard and sequence number, never with the data. A permanently failing record blocks its shard until the data expires from the stream (24 hours by default): alert on that log line.
- `on-failure: SKIP` gives a record up and logs it at ERROR as lost and moves on: an engine failure after `max-attempts` attempts (default 5), a mapping failure (`MappingException`) at once, on the first attempt.
- A failing AWS call (reading, the checkpoint table) is logged at WARN and ERROR after five failures in a row and retried with a growing backoff; the consumer survives an outage. A throttled read (`ProvisionedThroughputExceededException`: the shard's read limit is shared with every consumer of the stream) waits at least a poll interval, longer as it repeats; it is counted per shard, logged at WARN after five in a row and at ERROR after ten (with the AWS error code, never data), and the count starts again with the next successful read. A checkpoint that cannot be written pauses reading of that shard until it can, so the replay window does not grow.
- A stream or checkpoint table that does not exist, or a missing permission, stops the application start.
- **Shutdown** stops the thread after the record in progress (bounded by `consumer.shutdown-timeout`, then it is interrupted) and releases the leases.

### Long texts and the string variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle, 4000 on the other databases. Every text that a subscription maps to a variable and that is longer than `string-variable-limit` (default 2000, 1 to 4000; never hard-code 4000) is stored as an object value in the JSON data format, which reads back as the same `String`. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`); without it such a record is a mapping failure. `processInstanceVariableEquals` (the `correlation-keys`) never matches a variable stored that way: keep correlation keys short. The `kinesisEventId` is checked against the limit at start.

## Configuration

Spring Boot properties `operaton.extensions.connector.aws-kinesis.*` (the plugin's setters have the same names in camel case, see `AwsKinesisConnectorPlugin`). Every size, count and time is bounded; a value outside its bound stops the start and the message names the property.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | switches the starter off |
| `default-connection` | | connection used when a call names none; optional with exactly one connection |
| `string-variable-limit` | `2000` | longest text stored as a string variable, 1 to 4000 |
| `connections.<name>.endpoint` | AWS | endpoint override for Kinesis (and DynamoDB unless `dynamo-db-endpoint` is set): LocalStack, VPC endpoint; a user-info part is refused |
| `connections.<name>.dynamo-db-endpoint` | `endpoint` | endpoint override for DynamoDB only |
| `connections.<name>.allow-insecure-http` | `false` | allows an `http://` endpoint for a host that is not a loopback address (logs a warning); without it plain http is accepted for `localhost`, `127.x.x.x` and `::1` only |
| `connections.<name>.region` | `us-east-1` with an endpoint, else the AWS region chain | |
| `connections.<name>.access-key`, `secret-key`, `session-token` | | static credentials (`access-key` and `secret-key` are set together; `session-token` requires both); never accepted per call, never logged |
| `connections.<name>.profile` | | profile of the shared credentials file (not with `access-key`); without either: the default provider chain |
| `connections.<name>.connect-timeout` | `10s` | at most 10 minutes |
| `connections.<name>.socket-timeout` | `30s` | at most 10 minutes |
| `connections.<name>.api-call-attempt-timeout` | `30s` | one attempt of an SDK call, at most 10 minutes |
| `connections.<name>.api-call-timeout` | `60s` | all attempts of an SDK call, at least the attempt timeout, at most 10 minutes |
| `connections.<name>.max-call-duration` | `4m` | the whole `kinesis-put-records` call (`kinesis-put-record` is bounded by `api-call-timeout` only), including the attempts for rejected records and the waits between them; each attempt's `api-call-timeout` is cut to the time left. At least `api-call-timeout`, at most 10 minutes. The default covers the slowest call of the defaults (3 attempts of 60 s plus 0.3 s of waits) and stays below the 5 minutes for which the job executor locks a job by default |
| `connections.<name>.max-connections` | `50` | HTTP pool size, 1 to 1000 |
| `connections.<name>.max-record-bytes` | `1048576` | data plus partition key of one record, up to 10 MiB (Kinesis accepts 1 MiB of data per record by default) |
| `connections.<name>.max-batch-records` | `500` | records of one `PutRecords`, 1 to 500 |
| `connections.<name>.max-batch-bytes` | `5242880` | bytes of one `PutRecords`, from `max-record-bytes` to 10 MiB |
| `connections.<name>.put-records-max-attempts` | `3` | attempts for records `PutRecords` rejected, 1 to 10 |
| `connections.<name>.checkpoint-store` | `DYNAMODB` | `DYNAMODB` or `MEMORY` |
| `connections.<name>.checkpoint-table` | `operaton-kinesis-checkpoints` | DynamoDB table of checkpoints and leases; 3 to 255 characters of `[a-zA-Z0-9_.-]` (checked for `DYNAMODB`) |
| `connections.<name>.create-checkpoint-table` | `false` | create a missing table (on-demand capacity) at start |
| `connections.<name>.worker-id` | random | the node's name in the leases; set it to see which node owns a shard |
| `delivery.failure-mode` | `LOG` | `LOG` or `THROW` for after-commit records that cannot be queued |
| `delivery.after-commit.threads` | `1` | sender threads, 1 to 256; above 1 the put order is not defined |
| `delivery.after-commit.queue-capacity` | `1000` | records that may wait for a sender thread, 1 to 1,000,000 |
| `delivery.after-commit.shutdown-timeout` | `10s` | wait for queued puts on close, at most 5 minutes; the rest is reported to the failure handler |
| `consumer.shutdown-timeout` | `30s` | wait for the record in progress on stop, 1 ms to 5 minutes |
| `subscriptions[n].name` | required | unique name (threads, logs, checkpoint key) |
| `subscriptions[n].connection` | default | AWS connection |
| `subscriptions[n].stream` | required | stream name |
| `subscriptions[n].action` | required | `start-process`, `correlate-message` or `start-by-message` (Spring also accepts the enum names `START_PROCESS`, ...) |
| `subscriptions[n].process-definition-key` | | for `START_PROCESS` |
| `subscriptions[n].message-name` | | for `CORRELATE_MESSAGE` and `START_BY_MESSAGE` |
| `subscriptions[n].tenant-id` | | tenant of the definition or message |
| `subscriptions[n].business-key` | | source of the business key |
| `subscriptions[n].correlation-keys.<variable>` | | sources for message correlation |
| `subscriptions[n].variables.<variable>` | `payload: body` | sources of the variables to set |
| `subscriptions[n].body-format` | `JSON` | `JSON`, `TEXT` or `BASE64` (no `$` paths for the last two) |
| `subscriptions[n].start-position` | `LATEST` | `LATEST` or `EARLIEST` for a shard without checkpoint |
| `subscriptions[n].max-records` | `100` | records per read of a shard, 1 to 10000 |
| `subscriptions[n].poll-interval` | `1s` | time between reads of a shard, 200 ms to 1 minute (Kinesis allows 5 reads per second and shard for all consumers) |
| `subscriptions[n].retry-backoff` | `1s` | first delay after a failed record, doubling; at most 1 hour |
| `subscriptions[n].max-retry-backoff` | `30s` | longest delay, at least `retry-backoff`, at most 1 hour |
| `subscriptions[n].max-attempts` | `5` | attempts before `SKIP` gives a record up, 1 to 1000 |
| `subscriptions[n].on-failure` | `BLOCK` | `BLOCK` or `SKIP` |
| `subscriptions[n].max-body-bytes` | `1048576` | largest data blob handled, 1 to 10 MiB |
| `subscriptions[n].max-json-depth` | `64` | deepest JSON nesting, 1 to 1000 |
| `subscriptions[n].deduplicate` | `true` | drop a record whose instance a start route already started |
| `subscriptions[n].lease-duration` | `30s` | shard lease, 5 s to 10 minutes, at least three poll intervals. The lease is renewed between records (every third of it); when the checkpoint table cannot be reached for two thirds of the lease the node stops handing records to the engine and gives the shard up. Keep it well above 1.5 times the longest engine call of one record: a single call that outlasts the lease lets another node take the shard while the record is in progress (a duplicate) |
| `subscriptions[n].clock-skew-margin` | `5m` | how far before the node's clock the stored start time of a `LATEST` shard lies, 0 to 1 hour (see "Start position") |
| `subscriptions[n].shard-refresh-interval` | `60s` | how often the shard list is read, 1 s to 1 hour |
| `subscriptions[n].max-shards` | `100` | most shards accepted, 1 to 1000 |

Per `action`, a subscription requires and forbids (a violation stops the start and names the subscription):

| `action` | required | forbidden |
|---|---|---|
| `start-process` | `process-definition-key` | `message-name`, `correlation-keys` |
| `correlate-message` | `message-name`, and `business-key` or at least one `correlation-keys` entry | `process-definition-key` |
| `start-by-message` | `message-name` | `process-definition-key`, `correlation-keys` |

The variable name `kinesisEventId` is reserved for the record id and cannot be mapped in `variables`. The items of the `records` parameter of `kinesis-put-records` accept the keys `data`, `partitionKey` and `explicitHashKey` only; any other key fails the call.

Plain engine plugin properties: `connections`, `defaultConnection`, `deliveryFailureMode`, `deliveryFailureHandler`, `afterCommitThreads`, `afterCommitQueueCapacity`, `afterCommitShutdownTimeoutMillis` (these only when the plugin creates its own registry), `subscriptions` (list of `InboundSubscription`), `shutdownTimeoutMillis`, `autoStartConsumers` (default `true`), `registerDelegateBeans` (default `true`) and `stringVariableLimit`.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

Each row is built and tested in CI against the latest patch of that minor (the pins in `compatibility/`). The tests run against LocalStack 3.8 (Kinesis and DynamoDB emulation). The starter is built against the Spring Boot version of the parent POM.

## Example

[`example/`](example/): sensor alerts on Spring Boot, PostgreSQL and LocalStack. A reading on the stream `sensor-readings` starts an alert process, and a `shutdown` or `monitor` command is put on the stream `device-commands` after the commit.

## Development

```bash
cd connectors/aws-kinesis   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                   # needs Docker
./mvnw -B -pl aws-kinesis-connector,aws-kinesis-connector-spring-boot-starter -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.

**Tested against** LocalStack `localstack/localstack:3.8` (an emulation of Kinesis and DynamoDB with the real wire protocol) through Testcontainers and an embedded engine on H2: puts after commit and on rollback, hash keys, `PutRecords`, start, correlation and message start from records, restart from the checkpoint, two nodes sharing shards through the lease, a `LATEST` shard taken over by another node before any record and an iterator rebuilt after a failed first read (both from the stored start time, the requested iterator types recorded), a node that gives its shard up when the lease cannot be renewed, `BLOCK`/`SKIP`, a shard split, and every size cap at the cap and one above. A local stub server of the Kinesis protocol (CBOR over HTTP) covers what LocalStack cannot be told to do: an accepted record with an unreadable answer, an error message that echoes the payload, rejected `PutRecords` entries and an answer that never comes. LocalStack is not real AWS: throttling, shard limits and iterator expiry are not reproduced.

Design decisions and best guesses:

- Fresh implementation on the AWS SDK for Java v2 (Apache HTTP client, `netty-nio-client` excluded), shaped like `connectors/aws-sqs-sns` (named connections, the after-commit sender and its failure handler; copied, not shared, as extensions are self-contained). The only ported code is `internal/LongText.java` (see `NOTICE`).
- **Checkpoints.** The Kinesis Client Library is not used (it is a heavy framework with its own thread model); a small `CheckpointStore` with a DynamoDB implementation (conditional updates on `leaseOwner` and `leaseExpiresAt`) covers what a subscription needs: a lease per shard and a checkpoint. A checkpoint after each batch makes the delivery at-least-once. The memory store is an explicit opt-in.
- **One thread per subscription** serves all its shards one after the other; a blocked shard waits for its backoff without holding the others. A subscription with many busy shards is limited by that thread, so raise `max-records` and lower `poll-interval` first. Splitting a stream's shards between several subscriptions is not possible: subscriptions with different names each get every record.
- **Start position of a shard.** After a record was handled a rebuilt iterator starts after it (in the consumer, and from the stored checkpoint on another node), and a blocked record is read again from itself. Under `LATEST` the start time is fixed and stored in the checkpoint table before the first read (see "Start position"): every later iterator of that shard, on this node or on the node that takes it over, reads `AT_TIMESTAMP` from it until the first record's checkpoint replaces it, so a record that arrives while the shard is blocked, the iterator expired or the lease changed hands is not skipped (as long as the node's clock is not ahead of AWS by more than `clock-skew-margin`). A child of a shard that was read to its end, and a shard that appeared after the start, starts at its oldest record; under `LATEST` that is stored too (the checkpoint `TRIM_HORIZON`, until the first record's checkpoint replaces it), so a restart in the middle of a split, or a node that takes over a quiet child after its parent was trimmed away, still reads it from its oldest record. A checkpoint in the table that the connector did not write (not a sequence number, `SHARD_END`, `TRIM_HORIZON` or a well-formed `AT_TIMESTAMP:<epoch ms>`, including an empty text and a `checkpoint` attribute that is not a DynamoDB string) is never read as "no checkpoint" and never replaced by a new start, since that would skip records under `LATEST` or replay the shard under `EARLIEST`: the shard is not read, its lease is given back, and an ERROR naming the shard (never the stored text) repeats after the lease duration or `max-retry-backoff`, whichever is longer, until the entry is fixed or deleted. `workerId` must be unique per node (the default is random): two nodes with the same id would both treat the lease as theirs.
- **Waiting for a parent and the cost of it.** A child shard that waits for its parent asks the checkpoint table at most every third of the lease duration (10 s by default), not every poll; a parent this node reads itself needs no read.
- **Duplicate check per record.** With `deduplicate` (default) every record that starts a process needs up to two variable-value queries for its event id: the runtime variables first (a running instance), then the historic ones (an ended instance). History is not trusted for running instances, because with the engine's default DB history event handler switched off (for example by `plugins/history-kafka`), or at history level `none` or `activity` (which record no variable history), the historic variables stay empty. In that setup **a record delivered again after its instance ended is not detected and starts a second instance**; the subscription logs a WARN at its start. Correlation needs no query.
- **LocalStack and `LATEST`.** Against `localstack/localstack:3.8` a raw `GetShardIterator(LATEST)` followed by a put returned exactly the new record in 20 of 20 tries, and `AT_TIMESTAMP` with the time of the call returned only the later record in 20 of 20 tries (with the CLI's own delay between the calls). The flaky failure of the earlier `LATEST` test did reproduce in isolation (1 of 6 runs on 2.0.0): the consumer's log showed the iterator made as `LATEST` and then the record written 3 s before the start coming back from `GetRecords` anyway, and once more on the next read; the connector had asked for exactly `LATEST`, so this is the stub's behaviour. What `LATEST` leaves out is decided by the service, so the test asserts what the connector controls (reading from the start on, each new record once) and not that LocalStack leaves the old record out; the test also waits for the consumer's first read instead of sleeping, and the production hole behind it (a rebuilt iterator re-resolving `LATEST`) is closed as described above.
- **`PutRecords` failures.** A batch that is still partly rejected after `put-records-max-attempts`, or when `max-call-duration` leaves no time for another attempt and its wait, fails the call with the error codes and the indexes (counted from 0 in the call, at most 50 shown) of the rejected records, never their data; the others were stored and stay stored.
- **The consumer survives its own bugs.** A failure that escapes a round is logged at ERROR (type and our own text, never record data) and the round is repeated after a growing backoff; the thread never ends silently. An expired shard iterator is logged at WARN and rebuilt after one poll interval.
- Ordering inside a shard is kept: a failing record holds back the records behind it, and a child shard waits for its parent.
- **Engine API (internal types, listed for transparency; the approval process of `docs/conventions/internal-api.md` covers plugins only).** `AbstractProcessEnginePlugin`, `ProcessEnginePlugin`, `CompositeProcessEnginePlugin` and `ProcessEngineConfigurationImpl` (plugin hooks, finding the plugin, the JSON serializer check of `LongText`, the history level), `Context` (the running command), `CommandContext`, `CommandContextListener` and `TransactionState` (the after-commit batch), `MessageCorrelationBuilderImpl` (`executionsOnly()`), `HistoryLevel` (`org.operaton.bpm.engine.impl.history.HistoryLevel`, reached through `ProcessEngineConfigurationImpl.getHistoryLevel()`) and `HistoryEventTypes` (the check whether the duplicate check can find a variable in the history: `isHistoryEventProduced(HistoryEventTypes.VARIABLE_INSTANCE_CREATE, null)`), and Connect's `AbstractConnector`, `AbstractConnectorRequest`, `AbstractConnectorResponse` and `AbstractRequestInvocation` (`org.operaton.connect.impl`). Details: the after-commit listener uses the engine's `CommandContext` and `TransactionState`, and the message correlation uses `MessageCorrelationBuilderImpl.executionsOnly()` so that a correlation never starts a process through a message start event; both are internal engine classes (as in the other messaging connectors of this repository), checked by the tests on all three minors. `LongText` uses `ProcessEngineConfigurationImpl`.
- Stream names, partition keys and data from process data are never quoted in an exception message; logs may carry the stream name (validated against Kinesis's alphabet) and record coordinates, never the data.
- JSON mapping uses the `jackson-databind` of the engine; it is deliberately not declared or pinned, because the engine's FEEL module refuses a databind of another minor line, which differs between Operaton 2.0, 2.1 and 2.2.
- Known limitations: no outbox, no Kinesis Producer Library de-aggregation, no enhanced fan-out, at most 1000 shards per subscription (the mitigations of these three are under "When to use"), no KMS or cross-account helper (use the default credentials chain or a profile), a subscription handles its shards on one thread, and `AFTER_COMMIT` puts have no shard id or sequence number.
- **Connector ids with the `kinesis-` prefix** (`kinesis-put-record`, `kinesis-put-records`) and delegate names `kinesisPutRecord`, `kinesisPutRecords`: the connector registry of the engine is one flat namespace for every connector on the classpath, and the sibling AWS connectors use their service as prefix (`sqs-`, `sns-`, `eventbridge-`), so the service name keeps them unique and says which API a task calls; `aws-kinesis-` would only repeat the vendor.
