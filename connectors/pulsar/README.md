# Apache Pulsar connector

Produce to Apache Pulsar topics from BPMN after the engine transaction commits, and start processes or correlate messages from Pulsar subscriptions, acknowledging a message only after the engine call succeeded.

## When to use

- A process must **publish an event** (order confirmed, payment failed) to Pulsar, and the event must only exist if the process state it announces was committed. Keys, properties and **delayed delivery** (`deliverAfterMs`, `deliverAt`) are available per message, for example a reminder that becomes visible to consumers in a week.
- Pulsar messages must **start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the message key, properties and JSON payload, consumed through **shared, key-shared, failover or exclusive** subscriptions.

Not for: exactly-once end to end (delivery is at-least-once, see below; use a transactional outbox when a lost message is not acceptable), Pulsar transactions, schemas other than UTF-8 text (JSON is understood; Avro or Protobuf payloads are not decoded), streaming the engine's history (use a history plugin), and Camunda 8 connectors (this is a fresh implementation for Operaton).

### Delivery semantics

| Side | Guarantee |
|---|---|
| Outbound, `AFTER_COMMIT` (default) | Queued by a transaction listener on `COMMITTED` and sent by the plugin's own sender threads: nothing is sent when the transaction rolls back, and the committing thread (a job executor thread, a REST request) returns at once. It never waits for the broker and never holds the engine's database connection while the broker is down (the engine fires `COMMITTED` before it closes the connection, so a send inside the listener would). On a sender thread the send is synchronous and waits for the broker's acknowledgement (up to `producer.send-timeout`). The commit and the send are not atomic: if the JVM dies in between, or the broker is unreachable or does not acknowledge within the timeout, the message is lost (or, after a timeout, possibly persisted anyway). The messages of one engine command are queued by one listener in the order they were sent, and with the default of one sender thread they leave in commit order (`producer.threads` above 1 gives up that order). The sender queue is bounded (`producer.threads`, `producer.queue-capacity`): a message that does not fit is reported at once. A failure is logged at ERROR and passed to the `DeliveryFailureHandler`. With `producer.failure-mode: THROW`, a message that cannot be queued (queue full or sender closed) is also thrown to the caller of the engine command, although the process state is already committed; a send that fails on a sender thread is only logged in both modes, because the command has completed by then. On shutdown the sender threads finish queued sends for `producer.shutdown-timeout` (10 s); messages still unsent after that are logged at ERROR with their topic (never the body) and each is passed to the failure handler (`onFailure`, "not sent: the engine shut down"), so a handler that writes an outbox can replay them. **On a plain engine, call `plugin.close()` after closing the engine** (a shutdown hook is enough): the sender threads are daemons, so a JVM that exits without it loses the queued messages without any log line. With Spring the starter closes the plugin after the engine. |
| Outbound, `IMMEDIATE` | Sent synchronously inside the transaction; the message id is available as output; a rollback does not recall the message. |
| Inbound | At-least-once. A message is acknowledged only after the engine call succeeded (or the message was dead-lettered or skipped). When the engine call fails the message is **negatively acknowledged** and the broker redelivers it after `retry-backoff`. A crash between the engine call and the acknowledgement processes the message again: make starts idempotent (business key) and correlation tolerant. A redelivered message can overtake later ones, also on failover subscriptions. See "Dead-lettering" below for the duplicate windows of poison handling. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.pulsar</groupId>
  <artifactId>pulsar-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin after the connect plugin, then close it after the engine:

```java
PulsarConnectorPlugin pulsar = new PulsarConnectorPlugin();
pulsar.setServiceUrl("pulsar://localhost:6650");
pulsar.setSubscriptions(List.of(InboundSubscription.builder("orders")
    .topics("order-placed").startProcess("order-process").businessKey("$.orderId").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), pulsar));
// ... after the engine is closed: pulsar.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.pulsar</groupId>
  <artifactId>pulsar-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

and set `operaton.extensions.connector.pulsar.service-url`. The starter brings `operaton-engine-plugin-connect`, which the Operaton starter registers, so `pulsar-produce` works in BPMN without further setup.

Shared engine: put `pulsar-connector` and its dependencies (`pulsar-client`, `jackson-databind`) into the shared `lib/` and add `io.github.kthoms.operaton.connector.pulsar.PulsarConnectorPlugin` as a process engine plugin in `bpm-platform.xml` with the properties of the table below. The Operaton Connect SPI keeps connectors in a JVM-wide registry: the `pulsar-produce` connector uses the sender of the last plugin started in the JVM.

## Usage

### Produce: connector `pulsar-produce`

```xml
<serviceTask id="publish" name="Publish order-confirmed">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="topic">order-confirmed</operaton:inputParameter>
        <operaton:inputParameter name="key">${execution.processBusinessKey}</operaton:inputParameter>
        <operaton:inputParameter name="value">${confirmation}</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>pulsar-produce</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

Parameters (the same for the delegate):

| Parameter | Meaning |
|---|---|
| `topic` | required; a short name or `persistent://tenant/namespace/topic` |
| `key`, `value` | text; a map, list or bean is written as JSON, a Spin value as its JSON/XML text; no `value` is an empty payload |
| `properties` | map of property name to value (no `null` values) |
| `deliverAfterMs` | delay in milliseconds before the message becomes visible; works for `shared` and `key-shared` subscriptions only (Pulsar ignores it for exclusive and failover) |
| `deliverAt` | absolute time of visibility: epoch milliseconds, an ISO-8601 instant or a `java.util.Date`; exclusive with `deliverAfterMs` |
| `eventTime` | application event time, same formats as `deliverAt` |
| `timeoutMs` | wait for the acknowledgement, default `send-timeout` |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |
| `processProperties` | add the properties below, default `true` |
| `traceparent`, `tracestate` | W3C trace context; default: the process variables of the same names, when `traceparent` is valid |
| `serviceUrl`, `clientProperties` | connector only, and only when **no** client is configured on the engine (the plugin or starter is not used): then a client for this call, cached, at most 8 distinct ones, and `clientProperties` limited to `operationTimeoutMs`, `connectionTimeoutMs`, `requestTimeoutMs` (no authentication, no TLS settings, so such a client is for local experiments only). With a configured client both parameters are refused with an error, so that process data cannot redirect messages to another broker. The delegate ignores input parameters it does not know (the repository convention for delegates); the connector rejects unknown parameters. |

Properties added by default: `operaton-process-instance-id`, `operaton-process-definition-id`, `operaton-business-key`, `operaton-activity-id`, and `traceparent`/`tracestate`. Explicit `properties` win.

Output parameters of the connector: `deliveryMode`, `topic` and, for `IMMEDIATE`, `messageId`.

### Produce: delegate

`operaton:delegateExpression="${pulsarProduce}"` (a Spring bean from the starter, an expression bean registered by the plugin on plain engines) with the parameters above as input parameters of the service task. For `IMMEDIATE` the task gets the local variable `sentMessageId`.

### Consume: subscriptions

A subscription consumes topics and per message either starts a process (`start-process`) or correlates a message (`correlate-message`). Values come from **source expressions**:

| Source | Value |
|---|---|
| `key`, `value`, `topic`, `messageId` | message key, whole payload (text), metadata (text) |
| `publishTime`, `eventTime`, `redeliveryCount` | numbers (epoch milliseconds for the times; an unset event time is no value) |
| `property:<name>` | the message property with the name, as text |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON payload: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional; a missing required value makes the message poison. Business key, correlation keys (message correlation: the target must have equal variables) and variables are mapped this way. Without `variables`, the whole payload is set as `payload`.

**`correlate-message` reaches waiting instances only.** The correlation never starts a process: when no instance waits for the message name (and the business key and correlation keys) the engine call fails and the message is handled like any engine failure (negatively acknowledged and redelivered after `retry-backoff`), even if a message start event with the same name is deployed. The engine's own correlation would otherwise fall back to that start event and start a new instance. This uses the engine's `MessageCorrelationBuilderImpl#executionsOnly()` (not public API; present in Operaton 2.0, 2.1 and 2.2, each covered by the build). A consumer whose engine cannot provide it refuses to start (`IllegalStateException`) instead of failing every message. A test deploys a message start event and a catch event with the same message name and asserts that a message without a waiting instance starts nothing and that a message with one continues it.

Subscription types (`subscription-type`): `shared` (default; spread over the consumers, no ordering), `key-shared` (same key to the same consumer), `failover` (one active consumer per partition, the others stand by), `exclusive` (one consumer; `concurrency` must be 1). A new subscription starts at the `earliest` message (`initial-position`, or `latest`).

Failure handling:

- A message that cannot be decoded as UTF-8, is not JSON where a path needs it, or lacks a required value is **poison**: it is published to the dead-letter topic (`on-poison: dead-letter`, default), or logged and skipped (`skip`), and then acknowledged. A JSON parse error names only the exception class and the line and column (for example `JsonParseException at line 1, column 14`), never the text of the payload, which may hold secrets.
- An **engine failure** (no process waits for the message, the process throws, optimistic locking) negatively acknowledges the message; the broker redelivers it after `retry-backoff` (default 5s; every subscription type). After `max-attempts` deliveries (default **10**, so about 45 s; `0` = never, then a permanent failure such as a wrong process key loops forever with one WARN per redelivery) it is poison.
- **Attempt counting.** The count is the higher of a per-worker in-memory count per message id and the broker's redelivery count plus one; the WARN log shows both. The in-memory count is lost on a JVM restart and not shared between workers or JVMs; the broker's redelivery count is only reliable on shared and key-shared subscriptions (the ones Pulsar's own dead-letter policy supports; on a failover subscription the tests observe it staying 0 across negative acknowledgements, because the client redelivers through a different path there; exclusive behaves like failover). Therefore on failover and exclusive subscriptions, and with several consumers on one subscription, a message can be tried more than `max-attempts` times in total. A test covers nack, redelivery and `max-attempts` on a failover subscription.
- **Worker failure.** A consumer worker that fails (client error, lost subscription) logs at ERROR, closes its consumer and subscribes again after `retry-backoff`, until it works or the consumer is stopped. While it fails, `PulsarConnectorPlugin.isHealthy()` is `false` and `getConsumerFailures()` names the errors (the siblings have no health indicator, so the starter adds none; call these from your own check).
- **Shutdown** stops receiving, finishes the message in progress and acknowledges it, and closes the consumers; messages that were received but not handled are redelivered by the broker. Stopping waits `shutdown-timeout`, but at least the send timeout plus five seconds when poison messages are dead-lettered, so that a dead-letter publish in flight is not interrupted.

### Dead-lettering

The extension publishes poison messages itself, instead of using Pulsar's `DeadLetterPolicy` (the same approach as the gcp-pubsub connector of this repository). Reasons: the native policy only works for shared and key-shared subscriptions and counts redeliveries after negative acknowledgements, so it cannot dead-letter an undecodable or unmappable message at once, and not at all on failover or exclusive subscriptions; `deadLetterPolicy` and `retryEnable` are therefore reserved consumer properties and refused. Consequences, stated as facts:

- Order: publish to the dead-letter topic (waiting for the broker's acknowledgement), **then** acknowledge. A message is never lost, but there are windows with duplicates in the dead-letter topic: a crash between publish and acknowledge; an acknowledge that fails after a successful publish (the message is negatively acknowledged and handled again: it can be dead-lettered a second time, or, if the engine call now succeeds, processed after it was dead-lettered); a shutdown that interrupts a publish after the broker stored the message (the wait above makes that rare). Consumers of the dead-letter topic must de-duplicate on the `x-dlt-original-message-id` property.
- If the publish fails, the message is negatively acknowledged and the worker does not run it through the engine again; it retries the publish on the next delivery.
- The dead-letter message keeps the original payload, key and properties and adds `x-dlt-reason` (the exception class, plus the message for the extension's own mapping and decoding errors; engine messages are left out because they can carry business keys and variable values, the full text is in the log), `x-dlt-subscription`, `x-dlt-original-topic` and `x-dlt-original-message-id`. It does not carry the event time or Pulsar's `REAL_TOPIC`/`ORIGIN_MESSAGE_ID` properties, and the default topic is `<name>.dlt` instead of Pulsar's `<topic>-<subscription>-DLQ`; tools that expect the native conventions do not recognise these messages.

### String variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the transaction when it ends and the redelivery or job retry repeats the call. The connector therefore stores every text longer than `string-variable-limit` (default `2000`, allowed `1` to `4000`; `0`, a negative value or `4001` stops the engine start with an explanation) as an object value in the JSON data format, which reads back as the same `String` in expressions and delegates. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`). On a database other than Oracle you may raise the limit up to 4000. Plugin setter `setStringVariableLimit` (plain value, so it also works as a property in `bpm-platform.xml`), starter property `string-variable-limit`.

- **Inbound subscriptions**: every variable a subscription maps from a message (`value`, `$.json.path`, `property:<name>`, `key`, ...) passes through this conversion, so a long message **is never refused for its length**: the process starts or the message correlates with the JSON object value. Without a JSON serializer in the engine the message is poison with the reason `variable '<name>' cannot be stored: ...`, and `on-poison` decides at once (the engine is not called): `dead-letter` publishes it to the dead-letter topic and acknowledges the original; `skip` logs it and acknowledges it, so the message is **lost**. Short messages are unaffected. At start the plugin logs one WARN when subscriptions exist and the engine has no JSON serializer.
- **Correlation keys**: `processInstanceVariableEquals` (the `correlation-keys` of a `correlate-message` subscription) never matches a variable that was stored as a JSON object value, that is a text converted because it was longer than the limit. Keep correlation keys short (an id), below the limit.
- **The delegate `${pulsarProduce}`** writes `sentMessageId`, the text form of the message id (`ledger:entry:partition[:batch]`, at most 65 characters: [`MessageIdImpl.toString`](https://github.com/apache/pulsar/blob/master/pulsar-client/src/main/java/org/apache/pulsar/client/impl/MessageIdImpl.java) and [`BatchMessageIdImpl.toString`](https://github.com/apache/pulsar/blob/master/pulsar-client/src/main/java/org/apache/pulsar/client/impl/BatchMessageIdImpl.java)) for `deliveryMode=IMMEDIATE`. With a limit below 65 the id is stored as a JSON object value, and an `IMMEDIATE` send is refused before the call when the engine has no JSON serializer, because storing the id after the broker accepted the message would otherwise make every job retry send it again. At the default limit nothing changes.
- **The connector `pulsar-produce`** cannot do this conversion (an output mapping such as `${messageId}` unwraps the value to a plain `String`), and the message id is not JSON, so `${S(...)}` does not apply. It needs nothing at the default limit, because the id is shorter than 2000 characters; a limit below 65 is only useful together with the delegate.

## Configuration

Spring Boot properties `operaton.extensions.connector.pulsar.*` (the plugin's setters have the same names in camel case, see `PulsarConnectorPlugin`):

| Property | Default | Meaning |
|---|---|---|
| `service-url` | none (integration off) | `pulsar://host:6650`, `pulsar+ssl://...` or `http(s)://...` |
| `auth-token` | | JWT for token authentication; never logged |
| `string-variable-limit` | `2000` | Longest text a connector stores as a string variable (the message id of the produce delegate, the variables a subscription maps); longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. See [String variable limit](#string-variable-limit). |
| `client.properties.<name>` | | Pulsar client configuration, by the field names of the client's configuration data (for example `tlsTrustCertsFilePath`, `authPluginClassName`, `authParams`, `operationTimeoutMs`); an unknown name fails the start |
| `producer.properties.<name>` | | Pulsar producer configuration for every producer, by field name (defaults: `batchingEnabled=false`, `blockIfQueueFull=true`, `sendTimeoutMs` = send timeout; for example `compressionType`) |
| `producer.send-timeout` | `30s` | wait for the acknowledgement; also the client's operation timeout unless set in `client.properties` |
| `producer.failure-mode` | `LOG` | `LOG` or `THROW`: for an after-commit message that cannot be queued (queue full) `THROW` also throws to the caller of the committed command; a failed send is logged in both |
| `producer.threads` | `1` | sender threads of `AFTER_COMMIT` messages, 1-256. With 1 the messages leave in commit order, as the synchronous 0.1.x send did; more than 1 gives up that order |
| `producer.queue-capacity` | `1000` | messages that may wait for a sender thread, 1-1000000 |
| `producer.shutdown-timeout` | `10s` | wait for queued and running `AFTER_COMMIT` sends on close, at most 5 minutes |
| `consumer.shutdown-timeout` | `15s` | wait for the message in progress on stop (at least the send timeout plus 5 s when dead-lettering) |
| `subscriptions[n].name` | required | unique name (threads, default subscription name and dead-letter topic) |
| `subscriptions[n].topics` | required | topics |
| `subscriptions[n].subscription-name` | `operaton-<name>` | the Pulsar subscription |
| `subscriptions[n].subscription-type` | `shared` | `exclusive`, `failover`, `shared`, `key-shared` |
| `subscriptions[n].initial-position` | `earliest` | `earliest` or `latest` for a new subscription |
| `subscriptions[n].action` | required | `start-process` or `correlate-message` |
| `subscriptions[n].process-definition-key` | | for `start-process` |
| `subscriptions[n].message-name` | | for `correlate-message` |
| `subscriptions[n].tenant-id` | | tenant of the definition or message |
| `subscriptions[n].business-key` | | source of the business key |
| `subscriptions[n].correlation-keys.<variable>` | | sources for message correlation |
| `subscriptions[n].variables.<variable>` | `payload: value` | sources of the variables to set |
| `subscriptions[n].value-format` | `JSON` | `JSON` or `TEXT` (no `$` paths) |
| `subscriptions[n].concurrency` | `1` | consumers (threads) of this subscription in this JVM |
| `subscriptions[n].on-poison` | `dead-letter` | `dead-letter` or `skip` |
| `subscriptions[n].dead-letter-topic` | `<name>.dlt` | created by the broker on first use when topic auto-creation is on |
| `subscriptions[n].max-attempts` | `10` | deliveries before poison, 0 = unlimited (a permanent failure then loops forever) |
| `subscriptions[n].retry-backoff` | `5s` | negative-acknowledgement redelivery delay; also the wait before a failed worker subscribes again |
| `subscriptions[n].receive-timeout` | `500ms` | how long one receive waits before checking for shutdown |
| `subscriptions[n].properties.<name>` | | Pulsar consumer configuration by field name (for example `receiverQueueSize`); the extension sets the topics, subscription name, type, initial position, redelivery delay and consumer name itself |

Plain engine plugin properties: `serviceUrl`, `stringVariableLimit`, `authToken`, `clientProperties`, `producerProperties`, `sendTimeoutMillis`, `deliveryFailureMode`, `deliveryFailureHandler`, `afterCommitThreads`, `afterCommitQueueCapacity`, `afterCommitShutdownTimeoutMillis`, `subscriptions` (list of `InboundSubscription`), `shutdownTimeoutMillis`, `autoStartConsumers`, `registerDelegateBean`.

**Locking.** The plugin never holds a lock while consumers start or stop. `getSender()` is lock-free once the sender exists, so sends from a job thread or from an inbound handler keep working while consumers connect (which can take a while against an unreachable server) and while `close()` waits for the messages in progress. `startConsumers` called twice (or while a start is still running) fails with `IllegalStateException`; a `stopConsumers()` or `close()` during a start ends it early and the remaining consumers are not started, but the stop still waits until the subscribe of the consumer being started finishes or times out (the client's `operationTimeoutMs`, 30 s by default): start and stop of one consumer share a monitor. After `close()` the plugin refuses further use (`getSender()` throws "closed").

## Upgrading from 0.1.x

- **`AFTER_COMMIT` sends are asynchronous.** The `COMMITTED` listener only queues the message; one sender thread sends it (`producer.threads`, default 1, keeps the commit order). The engine call no longer waits for the broker and no longer holds a database connection while it is down. A `pulsar-produce` call with its own `serviceUrl` gets sender threads of its own for that client (defaults).
- **`failure-mode: THROW` changed meaning.** It throws to the caller only when a message cannot be queued (queue full or sender closed). All messages of one command are queued and every rejection is reported to the failure handler before the first failure is thrown (the others suppressed). A send that fails later is only logged.
- **`DeliveryFailureHandler.onFailure` runs on a sender thread** (and for messages abandoned at shutdown), not on the committing thread; an exception thrown there is logged and does not reach the engine. `onRejected` (default: `onFailure`) runs on the committing thread. `PulsarMessageSender.create(...)` and the constructor on an existing client keep their signatures (sender threads with defaults) and gained overloads that take an `AfterCommitDispatcher`, which the sender owns and closes with itself.
- **A closed plugin refuses use.** `getSender()` and `getProduceDelegate()` throw `IllegalStateException` after `close()`; a sender handle handed out earlier fails a later send in the command with `IllegalStateException` (\"closed\"), before the transaction commits. Close the plugin after the engine so that queued messages are drained (`producer.shutdown-timeout`).
- **Spin JSON and the `string-variable-limit`.** Without Spin JSON in the engine a text longer than the limit (default 2000) cannot be stored, which 0.1.x did not check (it stored strings up to the width of the database column, 4000 on every database except Oracle). On a database other than Oracle, set `string-variable-limit` to `4000` to keep the old behaviour without Spin; the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.0 | yes |
| 2.1 | yes |
| 2.2 | yes |

The starter is built against the Spring Boot version of the parent POM.

## Example

[`example/`](example/): an order process on Spring Boot, PostgreSQL and Pulsar. An `order-placed` message starts it, a payment step decides, `order-confirmed` or `order-rejected` is published after the commit, and a satisfaction survey message is scheduled with delayed delivery.

## Development

```bash
cd connectors/pulsar   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                  # needs Docker
./mvnw -B -pl pulsar-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests use a real broker (`apachepulsar/pulsar` standalone, one container per test class) through Testcontainers and an embedded engine on H2.

Design decisions and best guesses:

- Fresh implementation, shaped like the Kafka connector of this repository; the only ported code is `internal/LongText.java` (CIB seven, Apache-2.0, via the AI LLM connector of this repository, see `NOTICE`): text over the `string-variable-limit` becomes a JSON object value. The only runtime dependency is the official `pulsar-client` (Apache-2.0), the `pulsar-client` artifact with its shaded dependencies; the version follows the line Spring Boot manages.
- The connector gets its sender from the plugin through the JVM-wide connector registry (the SPI instantiates connectors without arguments), wired in `postProcessEngineBuild`, after the connect plugin loaded the connectors.
- After-commit sends register a transaction listener through `Context.getCommandContext()`, which Operaton 2.2 throws from outside a command (2.0 and 2.1 return `null`); the sender handles both and fails with an explicit "no engine command is active" error.
- One producer per topic is created on first use, with batching off, because the send is synchronous (batching would only add latency). Keys are text, payloads are bytes on the wire and UTF-8 text in mappings; no schemas.
- Poison messages are dead-lettered by the extension instead of Pulsar's `DeadLetterPolicy`, see "Dead-lettering" under Usage.
- `max-attempts` defaults to 10 (not unlimited) with a 5 s backoff, so a permanently failing message reaches the dead-letter topic instead of looping with a WARN per redelivery.
- Closing the plugin detaches the `pulsar-produce` connector from the closed sender and closes the clients it created for requests without a configured client.
- A payload is always decoded as strict UTF-8, also when no mapping reads it: a binary message is poison. The whole payload is the default `payload` variable without a size limit; map `variables` explicitly for large messages.
- Pass-through client, producer and consumer configuration is loaded by Pulsar's own configuration loader; names are checked against the fields of the configuration classes first so that a typo fails with the list of unknown names.
- `jackson-databind` 2.x is a provided dependency (JSON mapping), pinned to the 2.23 line because the engine's FEEL module refuses older databinds.
- Source expression syntax (`$.path`, `property:`, `const:`, `?`) is an own, small subset; it is not full JSONPath.
- After-commit failures default to `LOG`, because throwing after the commit would fail a job that has already completed.
- Known limitations: no outbox, no Pulsar transactions, no topic pattern subscriptions, no schema registry, no partition-ordered retry (a failed message is redelivered later and can overtake others), attempts are counted per JVM plus the broker's redelivery count, and one Pulsar configuration per JVM for the connector.
