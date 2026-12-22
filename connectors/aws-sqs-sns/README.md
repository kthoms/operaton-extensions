# AWS SQS and SNS connector

Send to Amazon SQS and publish to SNS from BPMN after the engine transaction commits, and start processes or correlate messages from SQS queues.

## When to use

- A process must **send a message to an SQS queue or publish an event to an SNS topic**, and the message must only exist if the process state it announces was committed.
- SQS messages must **start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the message body (JSON), message attributes or system attributes, optionally unwrapping the SNS envelope of SNS to SQS fan-out.

Not for: exactly-once end to end (delivery is at-least-once, see below; use a transactional outbox when a lost message is not acceptable), Lambda or EventBridge, payloads larger than SQS allows (no extended-client S3 offloading), and Camunda 8 connectors (this is a fresh implementation for Operaton).

### Delivery semantics

| Side | Guarantee |
|---|---|
| Outbound, `AFTER_COMMIT` (default) | Queued by a transaction listener on `COMMITTED` and sent by the connector's own sender threads: nothing is sent when the transaction rolls back, and the committing thread (a job executor thread, a REST request) returns at once. It never waits for AWS and never holds the engine's database connection while AWS is unreachable (the engine fires `COMMITTED` before it closes the connection, so a send inside the listener would, for the SDK's retries and timeouts). The message is validated (limits, FIFO fields) and the queue is resolved while the task runs, so a bad message fails the task and rolls back. The commit and the send are not atomic: if the JVM dies in between, or AWS is unreachable, the message is lost. The sender queue is bounded (`delivery.after-commit.threads`, `delivery.after-commit.queue-capacity`): a message that does not fit is reported at once. A failure is logged at ERROR and passed to the `DeliveryFailureHandler`. With `delivery.failure-mode: THROW`, a message that cannot be queued (queue full or sender closed) is also thrown to the caller of the engine command, although the process state is already committed; the other deliveries of the transaction are made first and the first failure is thrown afterwards (further ones attached as suppressed exceptions). A send that fails on a sender thread is only logged in both modes, because the command has completed by then. All deliveries of a transaction share one `COMMITTED` listener and are made in order, and the default is **one sender thread**, so they reach AWS in commit order, as they did when they ran inside the listener. With `delivery.after-commit.threads` above 1 the sends run in parallel and their order, within a transaction too, is not defined (a FIFO queue keeps the order per message group only for what reaches it in order). On shutdown the sender threads finish queued sends for `delivery.after-commit.shutdown-timeout` (10 s); messages still unsent after that are logged at ERROR with their service and destination (never the payload) and each is passed to the failure handler (`onFailure`, "not sent: the engine shut down"), so a handler that writes an outbox can replay them. **On a plain engine, call `plugin.close()` after closing the engine**: the sender threads are daemons, so a JVM that exits without it loses the queued messages without any log line. With Spring the starter closes the registry after the engine. The message id is not known yet, so there is no result. |
| Outbound, `IMMEDIATE` | Sent synchronously inside the transaction; `messageId` and, for FIFO, `sequenceNumber` are available; a rollback does not recall the message. |
| Inbound | At-least-once. A `correlate-message` subscription reaches **waiting process instances only**: when none waits for the message, it fails (retry, then poison) and is never turned into a new process instance by a message start event that uses the same message name. A message is deleted only after the engine call succeeded (or it was dead-lettered or dropped as poison). A crash between the engine call and the delete, or a visibility timeout shorter than the engine call, processes the message again: make starts idempotent (business key) and correlation tolerant. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.aws-sqs-sns</groupId>
  <artifactId>aws-sqs-sns-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

Register the plugin with the connect plugin, then close it after the engine:

```java
AwsConnectionConfig aws = new AwsConnectionConfig();
aws.setRegion("eu-central-1");                       // credentials: the AWS default provider chain
AwsSqsSnsConnectorPlugin plugin = new AwsSqsSnsConnectorPlugin();
plugin.setConnections(Map.of("aws", aws));
plugin.setSubscriptions(List.of(InboundSubscription.builder("orders")
    .queue("order-placed").startProcess("order-process").businessKey("$.orderId").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin));
// ... after the engine is closed: plugin.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.aws-sqs-sns</groupId>
  <artifactId>aws-sqs-sns-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

and configure at least one connection under `operaton.extensions.connector.aws-sqs-sns.connections` (the application refuses to start without one; `enabled: false` switches the integration off). The starter brings `operaton-engine-plugin-connect`, which the Operaton starter registers, so the connectors work in BPMN without further setup.

Shared engine: put `aws-sqs-sns-connector` and its dependencies (AWS SDK `sqs`, `sns`, `apache-client`) into the shared `lib/` and add `io.github.kthoms.operaton.connector.awssqssns.AwsSqsSnsConnectorPlugin` as a process engine plugin in `bpm-platform.xml` with the properties of the table below. The connectors find their connections through the plugin of the engine that runs the task, so several engines in one JVM work.

### Upgrading from 0.1.x

- **After-commit sends are asynchronous.** The `COMMITTED` listener only queues the message; the committing thread returns before it is sent. Code or tests that read the result of an `AFTER_COMMIT` send right after the command must wait for it. Use `deliveryMode: IMMEDIATE` where the send must happen inside the task.
- **Sender threads.** New settings `delivery.after-commit.threads` (default **1**, so the messages keep commit order as in 0.1.x), `.queue-capacity` (1000) and `.shutdown-timeout` (10 s). More than one thread gives up the send order, also within a transaction.
- **`THROW` means something else.** It no longer throws a failed send: a send that fails on a sender thread is only logged. It throws to the caller of the committed command what cannot be queued (queue full or closed), after all other deliveries of the transaction were made.
- **Custom `DeliveryFailureHandler`.** `onFailure` now runs on a sender thread: an exception it throws is logged and no longer fails the command, so a handler that relied on throwing from `onFailure` must throw from the new `onRejected` (default: calls `onFailure`; runs on the committing thread) instead. Keep `onFailure` short; it must not block.
- **A closed plugin refuses use.** After `close()`, the accessors of the plugin throw instead of creating new clients, and `close()` first sends the queued messages (bounded by the shutdown timeout) and reports the rest to `onFailure`. On a plain engine, call `close()` after closing the engine.
- **Correlation never starts a process.** A `correlate-message` subscription reaches waiting instances only. In 0.1.x a message start event of the same message name could start a new instance when no instance waited; now the message fails (retry, then poison). To start processes use a `start-process` subscription.
- **Spin JSON and the `string-variable-limit`.** Without Spin JSON in the engine a text longer than the limit (default 2000) cannot be stored, which 0.1.x did not check: it stored strings up to the width of the database column, 4000 characters on every database except Oracle, where more than 2000 failed the transaction. A message that maps such a text to a variable is poison (dead-lettered or deleted). An `IMMEDIATE` send with a limit below 64 is refused before the call on an engine without Spin (the message id is stored through the same conversion). On a database other than Oracle, set `string-variable-limit` to `4000` to keep the old behaviour without Spin; the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer. The public `create(...)` of the consumers and the constructors of the handlers keep their signatures (they use the default limit and no engine configuration, so a longer text is poison); the overloads with the limit and the engine configuration are the ones the plugin uses.

## Usage

### Send to SQS: connector `sqs-send`

```xml
<serviceTask id="notify" name="Send order event">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="queue">order-events</operaton:inputParameter>
        <operaton:inputParameter name="body">${event}</operaton:inputParameter>
        <operaton:inputParameter name="attributes">
          <operaton:map><operaton:entry key="status">confirmed</operaton:entry></operaton:map>
        </operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>sqs-send</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| Parameter | Meaning |
|---|---|
| `connection` | name of the AWS connection; default: the default connection |
| `queue` | required: a queue name (resolved once per connection) or a queue URL |
| `body` | required: text; a map, list or bean is written as JSON, a Spin value as its JSON/XML text |
| `attributes` | map of name to value: numbers are sent as `Number`, byte arrays as `Binary`, everything else as `String`; at most 10 including the process attributes |
| `delaySeconds` | 0 to 900; not for FIFO queues |
| `messageGroupId` | required for FIFO queues (`.fifo`) |
| `messageDeduplicationId` | for FIFO queues without content-based deduplication |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |
| `processAttributes` | add the message attributes below, default `true` |

Attributes added by default: `operaton-process-instance-id`, `operaton-process-definition-id`, `operaton-business-key`, `operaton-activity-id`. Explicit `attributes` win. Unknown parameters fail the connector call.

Output parameters of the connector: `deliveryMode`, `queueUrl` and, for `IMMEDIATE`, `messageId` and (FIFO) `sequenceNumber`.

### Publish to SNS: connector `sns-publish`

Parameters: `connection`, `topicArn` (required), `message` (required, like `body`), `subject` (up to 100 characters), `attributes`, `messageGroupId` (required for FIFO topics), `messageDeduplicationId`, `deliveryMode`, `processAttributes`. Output parameters: `deliveryMode`, `topicArn` and, for `IMMEDIATE`, `messageId` and (FIFO) `sequenceNumber`.

### Delegates

`operaton:delegateExpression="${sqsSend}"` and `${snsPublish}` (Spring beans from the starter, expression beans registered by the plugin on plain engines), or `operaton:class` with `SqsSendDelegate` / `SnsPublishDelegate` (they find the connections through the engine). The parameters are the same, given as input parameters of the service task. For `IMMEDIATE` the delegates set the process variables `<prefix>MessageId` and `<prefix>SequenceNumber`; the prefix is the parameter `resultPrefix`, default `sqs` or `sns`.

### Consume: subscriptions

A subscription long-polls one SQS queue and per message either starts a process (`start-process`) or correlates a message (`correlate-message`). Values come from **source expressions**:

| Source | Value |
|---|---|
| `body` | the whole payload as text (after the SNS envelope was removed) |
| `messageId`, `queue` | SQS message id, queue URL |
| `receiveCount`, `sentTimestamp` | numbers from `ApproximateReceiveCount`, `SentTimestamp` |
| `attribute:<name>` | a message attribute: text, a number for `Number`, Base64 for `Binary` |
| `system:<name>` | an SQS system attribute as text (`SenderId`, `MessageGroupId`, `SequenceNumber`, `AWSTraceHeader`, ...) |
| `sns:topicArn`, `sns:messageId`, `sns:subject`, `sns:timestamp` | fields of the SNS notification (`envelope: sns` only) |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON body: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional; a missing required value makes the message poison. Business key, correlation keys (message correlation: the target must have equal variables) and variables are mapped this way. Without `variables`, the whole body is set as `payload`.

**SNS to SQS.** With raw message delivery the SQS body is the published message and its attributes are SQS message attributes (`envelope: raw`, default). Without it SNS wraps the message in a JSON notification: set `envelope: sns` and the subscription uses the notification's `Message` as the body, its `MessageAttributes` as attributes (they win over SQS attributes of the same name) and offers the `sns:*` sources. A message that is not a notification is poison.

Failure handling:

- A message whose envelope or JSON cannot be read, or that lacks a required value, is **poison**: with a `dead-letter-queue` it is sent there with the original body and attributes plus `x-dlq-reason`, `x-dlq-subscription`, `x-dlq-source-queue`, `x-dlq-message-id` (SQS allows 10 attributes: of the original ones at most 6 are copied, the rest is logged), then deleted; without one it is logged at ERROR (id and reason, never the payload) and deleted (`on-poison: delete`). If the dead-letter send fails the message stays and is retried. A JSON parse error names only the exception class and the line and column (for example `JsonParseException at line 1, column 14`), never the text of the payload, which may hold secrets.
- An **engine failure** (no process waits for the message, the process throws, optimistic locking; a message start event of the same name is deliberately not used) does not delete the message: its visibility timeout is set to `retry-backoff`, so it is received again after that time. After `max-attempts` receives (SQS `ApproximateReceiveCount`, so it holds across restarts and consumers; default 0 = never) it is poison. Independently, the queue's own **redrive policy** (`maxReceiveCount` to a dead-letter queue) moves messages that keep failing; that is the way to bound retries without `max-attempts`.
- **Visibility.** The visibility timeout (`visibility-timeout`, else the queue's) must exceed the longest engine call. Messages of a receive batch whose visibility is nearly used up before their turn are skipped and reappear by themselves.
- **FIFO queues.** A failed message holds back the later messages of its group in the same batch, so the order of a group is kept.
- **Concurrency.** `concurrency` polling threads per subscription; a message is handled by one thread.
- **Shutdown** stops the threads after the message in progress. A thread inside a long poll returns when the poll ends (at most `wait-time`, so lower it for faster shutdown); messages it receives after the stop are released at once.
- A failed receive call (network, credentials) is logged at ERROR and retried after `error-backoff`; a queue that does not exist stops the start.

### Long texts and the string variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the engine call when the transaction ends, so a long message would fail the process start or the correlation, and the message would be retried without end. Every text that a subscription maps to a variable (the whole `body`, a scalar or an object of a JSON path, a message attribute) and that is longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start; on a database other than Oracle you may raise it to 4000) is stored as an object value in the JSON data format, which reads back as the same `String` in expressions and delegates (`${payload}`, `execution.getVariable("payload")`). The message is never refused for its length. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`; the Spring Boot starter of Operaton registers the plugin when both are on the class path); without it the message is poison, so it is sent to the dead-letter queue (`on-poison: dead-letter`) or deleted (`delete`), with the reason (`variable 'x' cannot be stored: Cannot store a text of N characters ...`); retrying cannot help, so it is never retried, and the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer. On a database other than Oracle, set `string-variable-limit` to `4000` to keep storing texts up to 4000 characters without Spin. A text up to the limit stays a plain string variable. A converted text reads back as a `String` for the process either way. **Correlation keys:** `processInstanceVariableEquals` (the `correlation-keys` of a `correlate-message` subscription) never matches a variable that was stored as a JSON object value, that is a text converted because it was longer than the limit. Keep correlation keys short (an id), below the limit. **Outbound:** `IMMEDIATE` sends return a message id (a UUID, and for FIFO queues a sequence number of up to 39 digits, so far below the limit): the delegates (`sqsSend`, `snsPublish`) pass it through the same conversion, and a send with a limit below 64 on an engine without a JSON serializer is refused before the call (a sent message cannot be recalled, and a failure to store its id would make every job retry send it again; the bound of 64 is an assumption, the AWS API reference states no maximum). The connectors write the id as it is. **Connectors** cannot convert: an output mapping such as `${messageId}` unwraps the value to a plain `String`; the ids are short, and a text that would be JSON can be mapped through Spin, `${S(x)}`, a JSON variable without a length limit.

## Configuration

Spring Boot properties `operaton.extensions.connector.aws-sqs-sns.*` (the plugin's setters have the same names in camel case, see `AwsSqsSnsConnectorPlugin`):

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | switches the starter off |
| `default-connection` | | connection used when a call names none; optional with exactly one connection |
| `string-variable-limit` | `2000` | Longest text a message or a delegate result stores as a string variable; longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit` (refused once the registry exists); with an `AwsConnectionRegistry` passed to the plugin, the fifth constructor argument. See [Long texts](#long-texts-and-the-string-variable-limit). |
| `connections.<name>.endpoint` | AWS | endpoint override for SQS and SNS (LocalStack, ElasticMQ, VPC endpoint) |
| `connections.<name>.allow-insecure-http` | `false` | Allows an `http://` endpoint for a host that is not a loopback address, and logs a warning at startup. Without it, plain http is accepted for `localhost`, `127.x.x.x`, `::1` and `0:0:0:0:0:0:0:1` only (LocalStack or ElasticMQ on the same machine), so credentials and signed requests do not travel in clear text. Only `http` and `https` endpoints are accepted either way Upgrading from earlier versions: a plain `http://` URL to a non-loopback host (for example a Docker service name such as `http://minio:9000`) is now refused at startup; set `allow-insecure-http=true` for it, or use `https`. |
| `connections.<name>.region` | `us-east-1` with an endpoint, else the AWS region chain | |
| `connections.<name>.access-key`, `secret-key`, `session-token` | | static credentials (set together); never accepted per call, never logged |
| `connections.<name>.profile` | | profile of the shared AWS credentials file (not with `access-key`); without either: the default provider chain |
| `connections.<name>.connect-timeout` | `10s` | |
| `connections.<name>.socket-timeout` | `60s` | must be at least `wait-time` + 5s of the subscriptions on the connection |
| `connections.<name>.max-connections` | `50` | HTTP pool size, shared by SQS and SNS |
| `delivery.failure-mode` | `LOG` | `LOG` or `THROW`: for an after-commit message that cannot be queued (queue full) `THROW` also throws to the caller of the committed command; a failed send is logged in both |
| `delivery.after-commit.threads` | `1` | sender threads of after-commit messages, 1 to 256; the default keeps commit order, above 1 the send order is not defined |
| `delivery.after-commit.queue-capacity` | `1000` | messages that may wait for a free sender thread, 1 to 1,000,000 |
| `delivery.after-commit.shutdown-timeout` | `10s` | wait for queued and running sends on close, at most 5 minutes; the rest is reported to the failure handler |
| `consumer.shutdown-timeout` | `30s` | wait for the poll and message in progress on stop |
| `subscriptions[n].name` | required | unique name (threads, logs) |
| `subscriptions[n].connection` | default | AWS connection |
| `subscriptions[n].queue` | required | queue name or URL |
| `subscriptions[n].action` | required | `start-process` or `correlate-message` |
| `subscriptions[n].process-definition-key` | | for `start-process` |
| `subscriptions[n].message-name` | | for `correlate-message` |
| `subscriptions[n].tenant-id` | | tenant of the definition or message |
| `subscriptions[n].business-key` | | source of the business key |
| `subscriptions[n].correlation-keys.<variable>` | | sources for message correlation |
| `subscriptions[n].variables.<variable>` | `payload: body` | sources of the variables to set |
| `subscriptions[n].body-format` | `JSON` | `JSON` or `TEXT` (no `$` paths) |
| `subscriptions[n].envelope` | `RAW` | `RAW` or `SNS` |
| `subscriptions[n].concurrency` | `1` | polling threads |
| `subscriptions[n].max-messages` | `10` | messages per receive call (1 to 10) |
| `subscriptions[n].wait-time` | `20s` | long-poll wait, whole seconds 0 to 20 |
| `subscriptions[n].visibility-timeout` | queue's | visibility of received messages, 1s to 12h |
| `subscriptions[n].on-poison` | `dead-letter` with a queue, else `delete` | `delete` or `dead-letter` |
| `subscriptions[n].dead-letter-queue` | | queue name or URL for poison messages (a FIFO source needs a FIFO one) |
| `subscriptions[n].max-attempts` | `0` | receives before poison, 0 = unlimited |
| `subscriptions[n].retry-backoff` | `5s` | invisibility after a failed engine call, whole seconds |
| `subscriptions[n].error-backoff` | `5s` | pause after a failed receive call |

Plain engine plugin properties: `connections`, `defaultConnection`, `deliveryFailureMode`, `deliveryFailureHandler`, `afterCommitThreads`, `afterCommitQueueCapacity`, `afterCommitShutdownTimeoutMillis` (these three only when the plugin creates its own registry; with a registry bean they belong to the bean), `subscriptions` (list of `InboundSubscription`), `shutdownTimeoutMillis`, `autoStartConsumers`, `registerDelegateBeans`.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.0 | yes |
| 2.1 | yes |
| 2.2 | yes |

The starter is built against the Spring Boot version of the parent POM.

## Example

[`example/`](example/): an order process on Spring Boot, PostgreSQL and LocalStack. An `order-placed` SQS message starts it, a payment step decides, and an order event is published to an SNS topic after the commit and fanned out to two SQS queues.

## Development

```bash
cd connectors/aws-sqs-sns   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                   # needs Docker
./mvnw -B -pl aws-sqs-sns-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests use LocalStack (`localstack/localstack:3.8`, the tag of the S3 connector) through Testcontainers and an embedded engine on H2.

Design decisions and best guesses:

- Fresh implementation; the only ported code is the long-text conversion (see below). The Connect SPI registration, the after-commit sender and the source expressions follow the Kafka connector of this repository (copied, not shared, as extensions are self-contained); the named connections follow the S3 connector. AWS SDK for Java v2 with the Apache HTTP client, as in the S3 connector.
- **Long results:** `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven's `AgentResponseImpl`, Apache-2.0, see `NOTICE`) is the only ported code: the one place every text that becomes a String variable passes through.
- The connectors are stateless singletons and find the connections through the plugin of the engine that runs the task (like the S3 connector), not through a JVM-wide registry.
- Queue names are resolved while the task runs (and cached), so an unknown queue fails and rolls back the task instead of losing the message after the commit.
- The attempt counter is SQS's `ApproximateReceiveCount`, so no state is kept in the poller. It counts every receive, also those of consumers that crashed.
- Retry delay uses `ChangeMessageVisibility`, so it is whole seconds. A message that is deleted after the engine call but whose delete fails is processed again (logged at ERROR).
- Shutdown does not abort a running long poll (the blocking HTTP call cannot be interrupted reliably); it waits up to `shutdown-timeout` and releases what the poll returns.
- Poison messages default to deletion without a dead-letter queue because the alternative, leaving them on the queue, relies on the queue's redrive policy that the connector cannot see; configure a redrive policy and/or a dead-letter queue in production.
- JSON mapping uses the `jackson-databind` that the engine brings; it is deliberately not declared or pinned, because the engine's FEEL module (Scala) refuses a databind of another minor line than its own, which differs between Operaton 2.0, 2.1 and 2.2. The AWS SDK's async client (`netty-nio-client`) is excluded.
- Known limitations: no outbox, no batch send, no S3 offloading of large payloads, no automatic visibility extension while a long engine call runs (set a sufficient visibility timeout), no trace context propagation, SNS to SQS envelope only for notifications (no EventBridge format), and `AFTER_COMMIT` sends have no message id.
