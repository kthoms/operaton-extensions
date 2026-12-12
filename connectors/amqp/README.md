# AMQP connector

Publish to and consume from RabbitMQ (AMQP 0-9-1) in Operaton processes: publish with confirms after the engine transaction commits, start processes and correlate messages from queues with acknowledgement only after the engine call succeeded.

## When to use

- A process must **publish an event** (payment completed, order shipped) to a RabbitMQ exchange, and the event must only exist if the process state it announces was committed.
- Messages in a queue must **start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the routing key, headers, properties and JSON body.
- Several brokers (virtual hosts, clusters) are used from one engine: brokers are named and selected per task or subscription.

Not for: exactly-once end to end (delivery is at-least-once, see below; use a transactional outbox when a lost message is not acceptable), AMQP 1.0 (this uses the RabbitMQ Java client for AMQP 0-9-1), binary or schema-based payloads (bodies are UTF-8 text, JSON is understood), RabbitMQ Streams, and Camunda 8 connectors (this is a fresh implementation for Operaton).

### Delivery semantics

| Side | Guarantee |
|---|---|
| Outbound, `AFTER_COMMIT` (default) | Queued by a transaction listener on `COMMITTED` and published by the connector's own sender threads: nothing is published when the transaction rolls back, and the committing thread (a job executor thread, a REST request) returns at once. It never waits for the broker and never holds the engine's database connection while the broker is down (the engine fires `COMMITTED` before it closes the connection, so a publish inside the listener would, up to the connection timeout and `confirm-timeout`). The publish waits for the broker's **publisher confirm** (`confirm-timeout`) and uses `mandatory`: a message that no queue accepts is returned by the broker and fails the publish. The commit and the publish are not atomic: if the JVM dies in between, or the broker is unreachable, nacks or does not confirm in time, the message is lost (after a confirm timeout it may still arrive). The sender queue is bounded (`publisher.after-commit.threads`, `publisher.after-commit.queue-capacity`): a message that does not fit is reported at once. A failure is logged at ERROR and passed to the `DeliveryFailureHandler`. With `publisher.failure-mode: THROW`, a message that cannot be queued (queue full or sender closed) is also thrown to the caller of the engine command, although the process state is already committed; the other deliveries of the transaction are made first and the first failure is thrown afterwards (further ones attached as suppressed exceptions). A publish that fails on a sender thread is only logged in both modes, because the command has completed by then. All deliveries of a transaction share one `COMMITTED` listener and are made in order, and the default is **one sender thread**, so they reach the broker in commit order, as they did when they ran inside the listener. With `publisher.after-commit.threads` above 1 the sends run in parallel and their order, within a transaction too, is not defined (a queue keeps the order of what reaches it). On shutdown the sender threads finish queued publishes for `publisher.after-commit.shutdown-timeout` (10 s); messages still unsent after that are logged at ERROR with their exchange and routing key (never the payload) and each is passed to the failure handler (`onFailure`, "not sent: the engine shut down"), so a handler that writes an outbox can replay them. **On a plain engine, call `plugin.close()` after closing the engine**: the sender threads are daemons, so a JVM that exits without it loses the queued messages without any log line. With Spring the starter closes the plugin after the engine. |
| Outbound, `IMMEDIATE` | Published and confirmed synchronously inside the transaction; a failure fails the transaction; a rollback does not recall the message. |
| Inbound | At-least-once, manual acknowledgement. A `correlate-message` subscription reaches **waiting process instances only**: when none waits for the message, it fails (retry, then poison) and is never turned into a new process instance by a message start event that uses the same message name. `basic.ack` is sent only after the engine call succeeded (or the message was dead-lettered). A crash or lost connection between the engine call and the ack redelivers the message: make starts idempotent (business key) and correlation tolerant. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.amqp</groupId>
  <artifactId>amqp-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin after the connect plugin, and close it after the engine:

```java
AmqpConnectorPlugin amqp = new AmqpConnectorPlugin();
amqp.setBrokers(Map.of("main", BrokerConfig.builder("main").host("localhost").username("app").password("...").build()));
amqp.setSubscriptions(List.of(AmqpSubscription.builder("payments")
    .queue("payment-requested").startProcess("payment-process").businessKey("$.paymentId").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), amqp));
// ... after the engine is closed: amqp.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.amqp</groupId>
  <artifactId>amqp-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

and configure at least one broker under `operaton.extensions.connector.amqp.brokers.<name>`. The starter brings `operaton-engine-plugin-connect`, so `amqp-publish` works in BPMN without further setup.

Shared engine: put `amqp-connector` and its dependencies (`amqp-client`, `jackson-databind`) into the shared `lib/` and add `io.github.kthoms.operaton.connector.amqp.AmqpConnectorPlugin` as a process engine plugin in `bpm-platform.xml`. The Operaton Connect SPI keeps connectors in a JVM-wide registry: `amqp-publish` uses the brokers of the last plugin started in the JVM.

### Upgrading from 0.1.x

- **After-commit sends are asynchronous.** The `COMMITTED` listener only queues the message; the committing thread returns before it is sent. Code or tests that read the result of an `AFTER_COMMIT` send right after the command must wait for it. Use `deliveryMode: IMMEDIATE` where the send must happen inside the task.
- **Sender threads.** New settings `publisher.after-commit.threads` (default **1**, so the messages keep commit order as in 0.1.x), `.queue-capacity` (1000) and `.shutdown-timeout` (10 s). More than one thread gives up the send order, also within a transaction.
- **`THROW` means something else.** It no longer throws a failed send: a send that fails on a sender thread is only logged. It throws to the caller of the committed command what cannot be queued (queue full or closed), after all other deliveries of the transaction were made.
- **Custom `DeliveryFailureHandler`.** `onFailure` now runs on a sender thread: an exception it throws is logged and no longer fails the command, so a handler that relied on throwing from `onFailure` must throw from the new `onRejected` (default: calls `onFailure`; runs on the committing thread) instead. Keep `onFailure` short; it must not block.
- **A closed plugin refuses use.** After `close()`, the accessors of the plugin throw instead of creating new clients, and `close()` first sends the queued messages (bounded by the shutdown timeout) and reports the rest to `onFailure`. On a plain engine, call `close()` after closing the engine.
- **Correlation never starts a process.** A `correlate-message` subscription reaches waiting instances only. In 0.1.x a message start event of the same message name could start a new instance when no instance waited; now the message fails (retry, then poison). To start processes use a `start-process` subscription.
- **Spin JSON and the `string-variable-limit`.** Without Spin JSON in the engine a text longer than the limit (default 2000) cannot be stored, which 0.1.x did not check: it stored strings up to the width of the database column, 4000 characters on every database except Oracle, where more than 2000 failed the transaction. A message that maps such a text to a variable is poison (dead-lettered or rejected). On a database other than Oracle, set `string-variable-limit` to `4000` to keep the old behaviour without Spin; the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer. The public `create(...)` of the consumers and the constructors of the handlers keep their signatures (they use the default limit and no engine configuration, so a longer text is poison); the overloads with the limit and the engine configuration are the ones the plugin uses.

## Usage

### Publish: connector `amqp-publish`

```xml
<serviceTask id="publish" name="Publish payment-completed">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="exchange">payments</operaton:inputParameter>
        <operaton:inputParameter name="routingKey">payment.completed</operaton:inputParameter>
        <operaton:inputParameter name="body">${event}</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>amqp-publish</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

Parameters (the same for the delegate):

| Parameter | Meaning |
|---|---|
| `broker` | broker name; optional when there is one broker or a default |
| `exchange`, `routingKey` | default: the default exchange (routing key = queue name) and an empty key |
| `body` | bytes, text, or a map, list or bean written as JSON; a Spin value as its JSON/XML text |
| `contentType` | default from the body: `application/json`, `application/xml`, `application/octet-stream` or `text/plain` |
| `headers` | map of header name to text, number or boolean |
| `persistent` | default `true` (`delivery-mode` 2) |
| `mandatory` | default `true`: an unroutable message fails the publish |
| `confirmTimeoutMs` | wait for the broker's confirm, default `confirm-timeout` of the broker |
| `messageId`, `correlationId` | message properties |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |
| `processHeaders` | add the headers below, default `true` |
| `traceparent`, `tracestate` | W3C trace context; default: the process variables of the same names, when `traceparent` is valid |

Headers added by default: `operaton-process-instance-id`, `operaton-process-definition-id`, `operaton-business-key`, `operaton-activity-id`, and `traceparent`/`tracestate`. Explicit `headers` win.

Output parameters of the connector: `deliveryMode`, `broker`, `exchange`, `routingKey`, `confirmed` (`true` for `IMMEDIATE`).

### Publish: delegate

`operaton:delegateExpression="${amqpPublish}"` (a Spring bean from the starter, an expression bean registered by the plugin on plain engines) with the parameters above as input parameters of the service task.

### Consume: subscriptions

A subscription consumes a queue and per message either starts a process (`start-process`) or correlates a message (`correlate-message`). Values come from **source expressions**:

| Source | Value |
|---|---|
| `body` | the whole body (UTF-8 text) |
| `routingKey`, `exchange`, `queue`, `messageId`, `correlationId`, `contentType`, `redelivered`, `timestamp` | delivery metadata and properties |
| `header:<name>` | header value as text |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON body: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional; a missing required value makes the message poison. Business key, correlation keys (the target must have equal variables) and variables are mapped this way. Without `variables`, the whole body is set as `payload`.

Topology: the queue must exist (checked at start) unless `declare-queue` is set (durable; `queue-arguments`, for example `x-queue-type: quorum`). `bindings` bind it to exchanges; an `exchange-type` declares the exchange (durable).

Failure handling:

- A message that is not valid UTF-8 or JSON where a path needs it, or lacks a required value, is **poison**. A JSON parse error names only the exception class and the line and column (for example `JsonParseException at line 1, column 14`), never the text of the payload, which may hold secrets.
- An **engine failure** (no process waits for the message, the process throws, optimistic locking; a message start event of the same name is deliberately not used) leaves the message unacknowledged and is retried in place with exponential back-off (`initial-backoff` x `backoff-multiplier`, up to `max-backoff`), in order, up to `max-attempts` (default 5); then it is poison. A shutdown requeues a message that is waiting for a retry.
- **Poison** with `on-poison: dead-letter` (default): a copy with `x-dlt-reason`, `x-dlt-subscription`, `x-dlt-original-queue`, `x-dlt-original-exchange` and `x-dlt-original-routing-key` headers is published (confirmed) to `dead-letter-exchange` (default: the default exchange) with `dead-letter-routing-key` (default `<queue>.dlq`, declared with the queue when `declare-queue` is set), then the original is acknowledged. If that publish fails the original is requeued. With `on-poison: reject` the message is rejected without requeue, and the broker dead-letters it when the queue has an `x-dead-letter-exchange` (queue argument or policy) and drops it otherwise.
- **Shutdown** cancels the consumers, finishes the messages in progress and acknowledges them, requeues prefetched ones, closes the channels.
- **Connection loss**: the client recovers the connection, the declarations and the consumers automatically (`recovery-interval`); unacknowledged messages are redelivered.

### Long texts and the string variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the engine call when the transaction ends, so a long message would fail the process start or the correlation, and the message would be retried without end. Every text that a subscription maps to a variable (the whole `body`, a scalar or an object of a JSON path, a header) and that is longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start; on a database other than Oracle you may raise it to 4000) is stored as an object value in the JSON data format, which reads back as the same `String` in expressions and delegates (`${payload}`, `execution.getVariable("payload")`). The message is never refused for its length. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`; the Spring Boot starter of Operaton registers the plugin when both are on the class path); without it the message is poison, so it is published to the dead-letter exchange and routing key (`on-poison: dead-letter`) or rejected for the broker to dead-letter or discard (`reject`), with the reason (`variable 'x' cannot be stored: Cannot store a text of N characters ...`); retrying cannot help, so it is never retried, and the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer. On a database other than Oracle, set `string-variable-limit` to `4000` to keep storing texts up to 4000 characters without Spin. A text up to the limit stays a plain string variable. A converted text reads back as a `String` for the process either way. **Correlation keys:** `processInstanceVariableEquals` (the `correlation-keys` of a `correlate-message` subscription) never matches a variable that was stored as a JSON object value, that is a text converted because it was longer than the limit. Keep correlation keys short (an id), below the limit. The `amqp-publish` connector and delegate return only a boolean (`amqpConfirmed`), so they need no conversion.

## Configuration

Spring Boot properties `operaton.extensions.connector.amqp.*`:

| Property | Default | Meaning |
|---|---|---|
| `brokers.<name>.host` / `port` | `localhost` / 5672 (5671 with TLS) | broker address |
| `brokers.<name>.uri` | | `amqp[s]://user:password@host:port/vhost`; not combinable with host, port, virtual-host, username, password |
| `brokers.<name>.virtual-host` | `/` | |
| `brokers.<name>.username` / `password` | `guest` / `guest` | the password is never logged |
| `brokers.<name>.tls.enabled` | `false` | also on for `amqps://` |
| `brokers.<name>.tls.verify-hostname` | `true` | |
| `brokers.<name>.tls.protocol` | `TLSv1.2` | SSL context protocol |
| `brokers.<name>.tls.trust-store` / `trust-store-password` | JVM default | CA of the broker |
| `brokers.<name>.tls.key-store` / `key-store-password` | none | client certificate (mutual TLS) |
| `brokers.<name>.tls.store-type` | `PKCS12` | |
| `brokers.<name>.connection-timeout` | `30s` | |
| `brokers.<name>.heartbeat` | `30s` | `0` disables |
| `brokers.<name>.recovery-interval` | `5s` | pause between recovery attempts |
| `brokers.<name>.confirm-timeout` | `10s` | wait for a publisher confirm |
| `default-broker` | the only broker | broker used when none is named |
| `string-variable-limit` | `2000` | Longest text a message maps to a string variable; longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit`. See [Long texts](#long-texts-and-the-string-variable-limit). |
| `publisher.failure-mode` | `LOG` | `LOG` or `THROW`: for an after-commit message that cannot be queued (queue full) `THROW` also throws to the caller of the committed command; a failed publish is logged in both |
| `publisher.after-commit.threads` | `1` | sender threads of after-commit messages, 1 to 256; the default keeps commit order, above 1 the send order is not defined |
| `publisher.after-commit.queue-capacity` | `1000` | messages that may wait for a free sender thread, 1 to 1,000,000 |
| `publisher.after-commit.shutdown-timeout` | `10s` | wait for queued and running publishes on close, at most 5 minutes; the rest is reported to the failure handler |
| `consumer.shutdown-timeout` | `15s` | wait for the messages in progress on stop |
| `subscriptions[n].name` | required | unique name |
| `subscriptions[n].broker` | default broker | |
| `subscriptions[n].queue` | required | |
| `subscriptions[n].declare-queue` | `false` | declare the queue (durable) |
| `subscriptions[n].queue-arguments.<arg>` | | arguments of the declared queue |
| `subscriptions[n].bindings[m].exchange` / `routing-key` / `exchange-type` | | bind the queue; declare the exchange when a type is given |
| `subscriptions[n].action` | required | `start-process` or `correlate-message` |
| `subscriptions[n].process-definition-key` | | for `start-process` |
| `subscriptions[n].message-name` | | for `correlate-message` |
| `subscriptions[n].tenant-id` | | |
| `subscriptions[n].business-key` | | source of the business key |
| `subscriptions[n].correlation-keys.<variable>` | | sources for message correlation |
| `subscriptions[n].variables.<variable>` | `payload: body` | sources of the variables to set |
| `subscriptions[n].value-format` | `JSON` | `JSON` or `TEXT` (no `$` paths) |
| `subscriptions[n].concurrency` | `1` | consumer channels |
| `subscriptions[n].prefetch` | `10` | unacknowledged messages per channel |
| `subscriptions[n].on-poison` | `dead-letter` | `dead-letter` or `reject` |
| `subscriptions[n].dead-letter-exchange` / `dead-letter-routing-key` | default exchange / `<queue>.dlq` | |
| `subscriptions[n].max-attempts` | `5` | engine attempts before poison |
| `subscriptions[n].initial-backoff` / `backoff-multiplier` / `max-backoff` | `1s` / `2.0` / `30s` | |

Plain engine plugin properties: `brokers` (map of `BrokerConfig`), `defaultBroker`, `deliveryFailureMode`, `deliveryFailureHandler`, `afterCommitThreads`, `afterCommitQueueCapacity`, `afterCommitShutdownTimeoutMillis`, `subscriptions` (list of `AmqpSubscription`), `shutdownTimeoutMillis`, `autoStartConsumers`, `registerDelegateBean`.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.0 | yes |
| 2.1 | yes |
| 2.2 | yes |

The starter is built against the Spring Boot version of the parent POM.

## Example

[`example/`](example/): a payment process on Spring Boot, PostgreSQL and RabbitMQ. A `payment.requested` message starts it, an approver decides, and `payment.completed` or `payment.rejected` is published after the commit.

## Development

```bash
cd connectors/amqp   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                   # needs Docker
./mvnw -B -pl amqp-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests use a real broker (`rabbitmq:4-management`) through Testcontainers and an embedded engine on H2.

Design decisions and best guesses:

- Fresh implementation modelled on the Kafka connector's design; the only ported code is the long-text conversion (see below). The RabbitMQ Java client `com.rabbitmq:amqp-client` is a dependency (tri-licensed Apache-2.0 / MPL-2.0 / GPL-2.0; used under Apache-2.0).
- **Long results:** `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven's `AgentResponseImpl`, Apache-2.0, see `NOTICE`) is the only ported code: the one place every text that becomes a String variable passes through.
- Connections are named brokers; one connection per broker with automatic connection and topology recovery, opened on first use (publish) or at consumer start (an unreachable broker then fails the start loudly).
- The publisher keeps a small pool of confirm-mode channels; each publish waits for its confirm (`waitForConfirms`), so throughput is bounded by one round trip per publish. `basic.return` is processed before the ack, which is how an unroutable message is detected.
- `mandatory` defaults to `true` and `persistent` to `true`: fail loudly over silent loss.
- Engine failures are retried in place (the message stays unacknowledged and blocks its channel), which keeps order and needs no retry queues; a long back-off therefore holds the prefetch window.
- The URI is parsed by the extension, not by the client: the client's `amqps` handling would trust every certificate.
- Declarations of a subscription are made on the first consumer channel, which stays open so the client can replay them after a broker restart.
- Bodies are UTF-8 text; headers read from a message are their text form.
- Known limitations: no outbox, no transactional publishing, no RabbitMQ Streams, no per-call ad-hoc broker (brokers are configured), one broker registry per JVM for the connector, and no initial-connect retry for consumers.
