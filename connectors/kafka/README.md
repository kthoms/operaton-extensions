# Kafka connector

Produce to and consume from Apache Kafka in Operaton processes: send records after the engine transaction commits, start processes and correlate messages from records.

## When to use

- A process must **publish an event** (order confirmed, payment failed) to Kafka, and the event must only exist if the process state it announces was committed.
- Kafka records must **start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the record key, headers and JSON value.

Not for: exactly-once end to end (delivery is at-least-once, see below; use a transactional outbox when a lost record is not acceptable), streaming the engine's history (use a history plugin), Avro or Protobuf payloads (keys and values are UTF-8 text, JSON is understood), and Camunda 8 connectors (this is a fresh implementation for Operaton).

### Delivery semantics

| Side | Guarantee |
|---|---|
| Outbound, `AFTER_COMMIT` (default) | Queued by a transaction listener on `COMMITTED` and sent by the connector's own sender threads: nothing is sent when the transaction rolls back, and the committing thread (a job executor thread, a REST request) returns at once. It never waits for the broker and never holds the engine's database connection while the broker is down (the engine fires `COMMITTED` before it closes the connection, so a send inside the listener would). The commit and the send are not atomic: if the JVM dies in between, or the broker is unreachable or does not acknowledge within the timeout, the record is lost (or, after a timeout, possibly delivered anyway). The sender queue is bounded (`producer.after-commit.threads`, `producer.after-commit.queue-capacity`): a record that does not fit is reported at once. A failure is logged at ERROR and passed to the `DeliveryFailureHandler`. With `producer.failure-mode: THROW`, a record that cannot be queued (queue full or sender closed) is also thrown to the caller of the engine command, although the process state is already committed; the other deliveries of the transaction are made first and the first failure is thrown afterwards (further ones attached as suppressed exceptions). A send that fails on a sender thread is only logged in both modes, because the command has completed by then. All deliveries of a transaction share one `COMMITTED` listener and are made in order, and the default is **one sender thread**, so they reach broker in commit order, as they did when they ran inside the listener. With `producer.after-commit.threads` above 1 the sends run in parallel and their order, within a transaction too, is not defined (Kafka keeps the order per key and partition only for what reaches it in order). On shutdown the sender threads finish queued sends for `producer.after-commit.shutdown-timeout` (10 s); records still unsent after that are logged at ERROR with their topic (never the payload) and each is passed to the failure handler (`onFailure`, "not sent: the engine shut down"), so a handler that writes an outbox can replay them. **On a plain engine, call `plugin.close()` after closing the engine**: the sender threads are daemons, so a JVM that exits without it loses the queued records without any log line. With Spring the starter closes the plugin after the engine. |
| Outbound, `IMMEDIATE` | Sent synchronously inside the transaction; offset and partition are available as output; a rollback does not recall the record. |
| Inbound | At-least-once. A `correlate-message` subscription reaches **waiting process instances only**: when none waits for the message, the record fails (retry, then poison) and is never turned into a new process instance by a message start event that uses the same message name. The offset of a record is committed only after the engine call succeeded (or the record was dead-lettered or skipped). A crash between the engine call and the commit processes the record again: make starts idempotent (business key) and correlation tolerant. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.kafka</groupId>
  <artifactId>kafka-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin after the connect plugin, then close it after the engine:

```java
KafkaConnectorPlugin kafka = new KafkaConnectorPlugin();
kafka.setBootstrapServers("localhost:9092");
kafka.setSubscriptions(List.of(InboundSubscription.builder("orders")
    .topics("order-placed").startProcess("order-process").businessKey("$.orderId").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), kafka));
// ... after the engine is closed: kafka.close();   // sends the queued after-commit records, then closes the producer
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.kafka</groupId>
  <artifactId>kafka-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

and set `operaton.extensions.connector.kafka.bootstrap-servers`. The starter brings `operaton-engine-plugin-connect`, which the Operaton starter registers, so `kafka-produce` works in BPMN without further setup.

Shared engine: put `kafka-connector` and its dependencies (`kafka-clients`, `jackson-databind`) into the shared `lib/` and add `io.github.kthoms.operaton.connector.kafka.KafkaConnectorPlugin` as a process engine plugin in `bpm-platform.xml` with the properties of the table below. The Operaton Connect SPI keeps connectors in a JVM-wide registry: the `kafka-produce` connector uses the producer of the last plugin started in the JVM.

### Upgrading from 0.1.x

- **After-commit sends are asynchronous.** The `COMMITTED` listener only queues the record; the committing thread returns before it is sent. Code or tests that read the result of an `AFTER_COMMIT` send right after the command must wait for it. Use `deliveryMode: IMMEDIATE` where the send must happen inside the task.
- **Sender threads.** New settings `producer.after-commit.threads` (default **1**, so the records keep commit order as in 0.1.x), `.queue-capacity` (1000) and `.shutdown-timeout` (10 s). More than one thread gives up the send order, also within a transaction.
- **`THROW` means something else.** It no longer throws a failed send: a send that fails on a sender thread is only logged. It throws to the caller of the committed command what cannot be queued (queue full or closed), after all other deliveries of the transaction were made.
- **Custom `DeliveryFailureHandler`.** `onFailure` now runs on a sender thread: an exception it throws is logged and no longer fails the command, so a handler that relied on throwing from `onFailure` must throw from the new `onRejected` (default: calls `onFailure`; runs on the committing thread) instead. Keep `onFailure` short; it must not block.
- **A closed plugin refuses use.** After `close()`, the accessors of the plugin throw instead of creating new clients, and `close()` first sends the queued records (bounded by the shutdown timeout) and reports the rest to `onFailure`. On a plain engine, call `close()` after closing the engine.
- **Correlation never starts a process.** A `correlate-message` subscription reaches waiting instances only. In 0.1.x a message start event of the same message name could start a new instance when no instance waited; now the record fails (retry, then poison). To start processes use a `start-process` subscription.
- **Spin JSON and the `string-variable-limit`.** Without Spin JSON in the engine a text longer than the limit (default 2000) cannot be stored, which 0.1.x did not check: it stored strings up to the width of the database column, 4000 characters on every database except Oracle, where more than 2000 failed the transaction. A record that maps such a text to a variable is poison (dead-lettered or skipped). On a database other than Oracle, set `string-variable-limit` to `4000` to keep the old behaviour without Spin; the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer. The public `create(...)` of the consumers and the constructors of the handlers keep their signatures (they use the default limit and no engine configuration, so a longer text is poison); the overloads with the limit and the engine configuration are the ones the plugin uses.

## Usage

### Produce: connector `kafka-produce`

```xml
<serviceTask id="publish" name="Publish order-confirmed">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="topic">order-confirmed</operaton:inputParameter>
        <operaton:inputParameter name="key">${execution.processBusinessKey}</operaton:inputParameter>
        <operaton:inputParameter name="value">${confirmation}</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>kafka-produce</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

Parameters (the same for the delegate):

| Parameter | Meaning |
|---|---|
| `topic` | required |
| `key`, `value` | text; a map, list or bean is written as JSON, a Spin value as its JSON/XML text |
| `headers` | map of header name to value |
| `partition` | optional target partition |
| `timeoutMs` | wait for the acknowledgement, default `send-timeout` |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |
| `processHeaders` | add the headers below, default `true` |
| `traceparent`, `tracestate` | W3C trace context; default: the process variables of the same names, when `traceparent` is valid |
| `bootstrapServers`, `producerProperties` | connector only: a producer for this call, accepted only when no producer is configured on the engine (see below) |

`bootstrapServers` and `producerProperties` are refused with a `ConnectorRequestException` (naming the parameter, never its value) whenever the engine has a configured producer (plugin or starter), so a BPMN author or a process variable cannot redirect data to another broker or change client properties. `producerProperties` needs `bootstrapServers`. Only when no producer is configured, these parameters create a producer on first use; `producerProperties` may only set `acks`, `linger.ms`, `batch.size`, `compression.type`, `client.id`, `request.timeout.ms`, `delivery.timeout.ms`, `max.block.ms`, `retries`, `enable.idempotence` and `max.in.flight.requests.per.connection`; any other key (security, SASL, SSL, class names) is refused by key name. At most 8 distinct property combinations are kept, a ninth fails, and they are closed when the plugin closes. Once an engine producer was registered, the parameters stay refused for good, and after the plugin closes every call fails with "closed".

Headers added by default: `operaton-process-instance-id`, `operaton-process-definition-id`, `operaton-business-key`, `operaton-activity-id`, and `traceparent`/`tracestate`. Explicit `headers` win.

Output parameters of the connector: `deliveryMode`, `topic` and, for `IMMEDIATE`, `partition`, `offset`, `timestamp`.

### Produce: delegate

`operaton:delegateExpression="${kafkaProduce}"` (a Spring bean from the starter, an expression bean registered by the plugin on plain engines) with the parameters above as input parameters of the service task. For `IMMEDIATE` the task gets the local variables `sentPartition`, `sentOffset`, `sentTimestamp`.

### Consume: subscriptions

A subscription consumes topics and per record either starts a process (`start-process`) or correlates a message (`correlate-message`). Values come from **source expressions**:

| Source | Value |
|---|---|
| `key`, `value`, `topic`, `partition`, `offset`, `timestamp` | record key, whole value (text), metadata |
| `header:<name>` | last header with the name, as text |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON value: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional; a missing required value makes the record poison. Business key, correlation keys (message correlation: the target must have equal variables) and variables are mapped this way. Without `variables`, the whole value is set as `payload`.

Failure handling:

- A record that cannot be decoded as UTF-8, is not JSON where a path needs it, or lacks a required value is **poison**: it is published to the dead-letter topic with `x-dlt-reason`, `x-dlt-subscription`, `x-dlt-original-topic`, `-partition`, `-offset` headers (`on-poison: dead-letter`, default) or logged and skipped (`skip`). A JSON parse error names only the exception class and the line and column (for example `JsonParseException at line 1, column 14`), never the text of the payload, which may hold secrets.
- An **engine failure** (no process waits for the message, the process throws, optimistic locking; a message start event of the same name is deliberately not used) does not commit the offset: the partition is rewound to the record, paused for `retry-backoff` (polling continues, so the consumer stays in the group) and the record is retried, in order. After `max-attempts` (default 0 = never) it is poison.
- **Shutdown** wakes the consumers, finishes the record in progress, commits its offset and leaves the group.

### Long texts and the string variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the engine call when the transaction ends, so a long record would fail the process start or the correlation, and the record would be retried without end. Every text that a subscription maps to a variable (the whole `value`, the `key`, a scalar or an object of a JSON path, a header) and that is longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start; on a database other than Oracle you may raise it to 4000) is stored as an object value in the JSON data format, which reads back as the same `String` in expressions and delegates (`${payload}`, `execution.getVariable("payload")`). The record is never refused for its length. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`; the Spring Boot starter of Operaton registers the plugin when both are on the class path); without it the record is poison, so it is published to the dead-letter topic (`on-poison: dead-letter`, default) or logged and skipped (`skip`), with the reason (`variable 'x' cannot be stored: Cannot store a text of N characters ...`); retrying cannot help, so it is never retried, and the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer. On a database other than Oracle, set `string-variable-limit` to `4000` to keep storing texts up to 4000 characters without Spin. A text up to the limit stays a plain string variable. A converted text reads back as a `String` for the process either way. **Correlation keys:** `processInstanceVariableEquals` (the `correlation-keys` of a `correlate-message` subscription) never matches a variable that was stored as a JSON object value, that is a text converted because it was longer than the limit. Keep correlation keys short (an id), below the limit. The `kafka-produce` connector and delegate return only numbers (`sentPartition`, `sentOffset`, `sentTimestamp`), so they need no conversion.

## Configuration

Spring Boot properties `operaton.extensions.connector.kafka.*` (the plugin's setters have the same names in camel case, see `KafkaConnectorPlugin`):

| Property | Default | Meaning |
|---|---|---|
| `bootstrap-servers` | none (integration off) | `bootstrap.servers` |
| `string-variable-limit` | `2000` | Longest text a record maps to a string variable; longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit`. See [Long texts](#long-texts-and-the-string-variable-limit). |
| `producer.properties.<kafka property>` | | passed to the Kafka producer (defaults: `acks=all`, `max.block.ms`=send timeout; serializers are fixed) |
| `producer.send-timeout` | `30s` | wait for the acknowledgement |
| `producer.failure-mode` | `LOG` | `LOG` or `THROW`: for an after-commit record that cannot be queued (queue full) `THROW` also throws to the caller of the committed command; a failed send is logged in both |
| `producer.after-commit.threads` | `1` | sender threads of after-commit records, 1 to 256; the default keeps commit order, above 1 the send order is not defined |
| `producer.after-commit.queue-capacity` | `1000` | records that may wait for a free sender thread, 1 to 1,000,000 |
| `producer.after-commit.shutdown-timeout` | `10s` | wait for queued and running sends on close, at most 5 minutes; the rest is reported to the failure handler |
| `consumer.properties.<kafka property>` | | passed to every consumer (default `auto.offset.reset=earliest`; auto commit, deserializers and `group.id` are fixed) |
| `consumer.shutdown-timeout` | `15s` | wait for the record in progress on stop |
| `subscriptions[n].name` | required | unique name (threads, default group and dead-letter topic) |
| `subscriptions[n].topics` | required | topics |
| `subscriptions[n].group-id` | `operaton-<name>` | consumer group |
| `subscriptions[n].action` | required | `start-process` or `correlate-message` |
| `subscriptions[n].process-definition-key` | | for `start-process` |
| `subscriptions[n].message-name` | | for `correlate-message` |
| `subscriptions[n].tenant-id` | | tenant of the definition or message |
| `subscriptions[n].business-key` | | source of the business key |
| `subscriptions[n].correlation-keys.<variable>` | | sources for message correlation |
| `subscriptions[n].variables.<variable>` | `payload: value` | sources of the variables to set |
| `subscriptions[n].value-format` | `JSON` | `JSON` or `TEXT` (no `$` paths) |
| `subscriptions[n].concurrency` | `1` | consumer threads |
| `subscriptions[n].on-poison` | `dead-letter` | `dead-letter` or `skip` |
| `subscriptions[n].dead-letter-topic` | `<name>.dlt` | create it, or enable topic auto-creation |
| `subscriptions[n].max-attempts` | `0` | engine attempts before poison, 0 = unlimited |
| `subscriptions[n].retry-backoff` | `1s` | pause before a retry |
| `subscriptions[n].poll-timeout` | `500ms` | |
| `subscriptions[n].properties.<kafka property>` | | consumer properties of this subscription |

Plain engine plugin properties: `bootstrapServers`, `producerProperties`, `consumerProperties`, `sendTimeoutMillis`, `deliveryFailureMode`, `deliveryFailureHandler`, `afterCommitThreads`, `afterCommitQueueCapacity`, `afterCommitShutdownTimeoutMillis`, `subscriptions` (list of `InboundSubscription`), `shutdownTimeoutMillis`, `autoStartConsumers`, `registerDelegateBean`.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.0 | yes |
| 2.1 | yes |
| 2.2 | yes |

The starter is built against the Spring Boot version of the parent POM.

## Example

[`example/`](example/): an order process on Spring Boot, PostgreSQL and Kafka. An `order-placed` record starts it, a payment step decides, and `order-confirmed` or `order-rejected` is published after the commit.

## Development

```bash
cd connectors/kafka   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                   # needs Docker
./mvnw -B -pl kafka-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests use a real broker (`apache/kafka`) through Testcontainers and an embedded engine on H2.

Design decisions and best guesses:

- Fresh implementation; the Connect SPI registration was modelled on the way `operaton-connect-http-client` registers its provider. The only ported code is the long-text conversion (see below).
- **Long results:** `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven's `AgentResponseImpl`, Apache-2.0, see `NOTICE`) is the only ported code: the one place every text that becomes a String variable passes through.
- The connector gets its producer from the plugin through the JVM-wide connector registry (the SPI instantiates connectors without arguments), wired in `postProcessEngineBuild`, after the connect plugin loaded the connectors.
- The delegate reads its parameters from the task's input parameters (local variables) so the singleton bean holds no per-task state.
- Keys and values are bytes on the wire and UTF-8 text in mappings; no Avro, Protobuf or schema registry.
- `jackson-databind` 2.x is a compile dependency (JSON mapping); it is pinned to the 2.22 line because the engine's FEEL module refuses older databinds.
- Source expression syntax (`$.path`, `header:`, `const:`, `?`) is an own, small subset; it is not full JSONPath.
- After-commit failures default to `LOG`, because throwing after the commit would fail a job that has already completed.
- Known limitations: no outbox, no transactional (exactly-once) producer, no pattern subscriptions, no per-record parallelism inside a partition, and one Kafka configuration per JVM for the connector.
