# JMS connector

Jakarta Messaging (JMS 3.x) for Operaton processes, independent of the broker: send to queues and topics after the engine transaction committed, request/reply over a temporary queue, and listeners that start processes or correlate messages and commit the JMS session only after the engine call succeeded.

## When to use

- A process must **send a message** (order accepted, status changed) to a JMS queue or topic, and the message must only exist if the process state it announces was committed.
- A process must **ask a service over JMS and wait for the answer** (request/reply with a temporary reply queue and a timeout).
- Messages in a queue or on a durable topic subscription must **start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the headers, properties and JSON body.
- The broker is whatever the application's `ConnectionFactory` points to: ActiveMQ Artemis, ActiveMQ Classic, IBM MQ or any other provider with a `jakarta.jms.ConnectionFactory` you build or inject yourself. The connector only uses `jakarta.jms` (JMS 3.x) and its simplified API. It registers an `ExceptionListener`, creates sessions with `createContext(int)` and uses transacted sessions, which the JMS specification forbids in the web and EJB containers of a Jakarta EE server: a connection factory from such a container is not supported (a connection that refuses the listener fails with `Cannot register the exception listener`).

Not for: exactly-once end to end (delivery is at-least-once, see below; use a transactional outbox when a lost message is not acceptable), XA transactions across the engine database and the broker, `javax.jms` (JMS 1.1/2.0) providers, `ObjectMessage` and `StreamMessage` bodies, and Camunda 8 connectors (this is a fresh implementation for Operaton). For RabbitMQ use the [AMQP connector](../amqp/), for Kafka the [Kafka connector](../kafka/).

### Delivery semantics

| Side | Guarantee |
|---|---|
| Outbound, `AFTER_COMMIT` (default) | Queued by a transaction listener on `COMMITTED` and sent by the plugin's own sender threads: nothing is sent when the transaction rolls back, and the committing thread (a job executor thread, a REST request) returns at once. It never waits for the broker and never holds the engine's database connection while the broker is down (the engine fires `COMMITTED` before it closes the connection, so a send inside the listener would). On a sender thread the send is synchronous; for a persistent message the JMS provider returns when the broker accepted it. The commit and the send are not atomic: if the JVM dies in between, or the broker is unreachable, the message is lost. The messages of one engine command are queued by one listener in the order they were sent, and with the default of one sender thread they leave in commit order (`publisher.threads` above 1 gives up that order). The sender queue is bounded (`publisher.threads`, `publisher.queue-capacity`): a message that does not fit is reported at once. A failure is logged at ERROR and passed to the `DeliveryFailureHandler`. With `publisher.failure-mode: THROW`, a message that cannot be queued (queue full or sender closed) is also thrown to the caller of the engine command, although the process state is already committed; a send that fails on a sender thread is only logged in both modes, because the command has completed by then. On shutdown the sender threads finish queued sends for `publisher.shutdown-timeout` (10 s); messages still unsent after that are logged at ERROR with their destination (never the body) and each is passed to the failure handler (`onFailure`, "not sent: the engine shut down"), so a handler that writes an outbox can replay them. **On a plain engine, call `plugin.close()` after closing the engine** (a shutdown hook is enough): the sender threads are daemons, so a JVM that exits without it loses the queued messages without any log line. With Spring the starter closes the plugin after the engine. After a failure on the connection the message may still have been delivered. |
| Outbound, `IMMEDIATE` | Sent synchronously inside the transaction; a failure fails the transaction; a rollback does not recall the message. |
| Request/reply | Always sent immediately and **not recalled** when the engine transaction rolls back, and blocks the thread until the reply arrives or the timeout passes (a timeout fails the command). Every retry of the job (or retry-in-place of an inbound message, up to `max-attempts`) that runs the request **sends it again**: make the responder idempotent on the request's `correlationId`, and put the request behind `asyncBefore` so that it does not run inside an inbound message's transaction (the example does). |
| Inbound | At-least-once, transacted session. The session is committed only after the engine call succeeded, or after the message was copied to the dead-letter queue (the copy and the consumption are one JMS transaction). A crash or lost connection between the engine call and the commit redelivers the message: make starts idempotent (business key) and correlation tolerant. |

## Installation

Plain engine or any JVM application, together with the JMS client library of your provider (for Artemis `org.apache.activemq:artemis-jakarta-client`):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.jms</groupId>
  <artifactId>jms-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin after the connect plugin, and close it after the engine:

```java
JmsConnectorPlugin jms = new JmsConnectorPlugin();
jms.setBrokers(Map.of("main", BrokerConfig.builder("main", connectionFactory).build()));
jms.setSubscriptions(List.of(JmsSubscription.builder("orders")
    .queue("legacy.orders").startProcess("order-intake").businessKey("$.orderNumber").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), jms));
// ... after the engine is closed: jms.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.jms</groupId>
  <artifactId>jms-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

The starter configures itself from the application's `jakarta.jms.ConnectionFactory` bean: with exactly one, it becomes the broker `default` and nothing needs to be configured. Several factories are named under `operaton.extensions.connector.jms.brokers.<name>.connection-factory`. The starter brings `operaton-engine-plugin-connect`, so `jms-send` and `jms-request` work in BPMN without further setup. Connection pooling, failover and TLS are the `ConnectionFactory`'s business.

Shared engine: put `jms-connector` and its dependencies (`jackson-databind`) into the shared `lib/` and add `io.github.kthoms.operaton.connector.jms.JmsConnectorPlugin` as a process engine plugin in `bpm-platform.xml`. The Operaton Connect SPI keeps connectors in a JVM-wide registry: `jms-send` and `jms-request` use the brokers of the last plugin started in the JVM.

## Usage

### Send: connector `jms-send`

```xml
<serviceTask id="send" name="Publish order status">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="destination">order.status</operaton:inputParameter>
        <operaton:inputParameter name="destinationType">TOPIC</operaton:inputParameter>
        <operaton:inputParameter name="body">${event}</operaton:inputParameter>
        <operaton:inputParameter name="properties">
          <operaton:map><operaton:entry key="status">ACCEPTED</operaton:entry></operaton:map>
        </operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>jms-send</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

Parameters (the same for the delegate):

| Parameter | Meaning |
|---|---|
| `broker` | broker name; optional when there is one broker or a default |
| `destination` | required: name of the queue or topic |
| `destinationType` | `QUEUE` (default) or `TOPIC` |
| `body` | text; bytes; a map, list or bean written as JSON (a Spin value as its JSON/XML text); a map for a map message |
| `messageType` | `TEXT`, `BYTES` or `MAP`; default `BYTES` for a byte array, else `TEXT` |
| `properties` | map of property name to text, number or boolean; names must be JMS identifiers (no `-` or `.`, no `JMS` prefix) |
| `correlationId`, `jmsType` | the `JMSCorrelationID` and `JMSType` headers |
| `replyTo`, `replyToType` | destination the responder answers to (`QUEUE` by default) |
| `persistent` | default `true` (`PERSISTENT` delivery mode) |
| `priority` | 0 to 9, default 4 |
| `timeToLiveMs` | expiry in milliseconds, default 0: never |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |
| `processProperties` | add the properties below, default `true` |
| `traceparent`, `tracestate` | W3C trace context; default: the process variables of the same names, when `traceparent` is valid |

Properties added by default: `operatonProcessInstanceId`, `operatonProcessDefinitionId`, `operatonBusinessKey`, `operatonActivityId`, and `traceparent`/`tracestate`. Explicit `properties` win.

Output parameters: `deliveryMode`, `broker`, `destination`, `destinationType`, `confirmed` (`true` for `IMMEDIATE`).

### Send: delegate

`operaton:delegateExpression="${jmsSend}"` (a Spring bean from the starter, an expression bean registered by the plugin on plain engines) with the parameters above as input parameters of the service task.

### Request/reply: connector `jms-request`

Sends the request with `JMSReplyTo` set to a temporary queue created for this call, waits for the reply on it and returns it. Parameters are those of `jms-send` except `replyTo`, `replyToType` and `deliveryMode`, plus `timeoutMs` (default 30000) and `maxReplyBytes` (default 10485760: a larger text or bytes reply fails with a `JmsDeliveryException`).

```xml
<operaton:inputParameter name="destination">credit.check</operaton:inputParameter>
<operaton:inputParameter name="body">${creditRequest}</operaton:inputParameter>
<operaton:inputParameter name="timeoutMs">5000</operaton:inputParameter>
<operaton:outputParameter name="creditDecision">${replyBody}</operaton:outputParameter>
<!-- <operaton:connectorId>jms-request</operaton:connectorId> -->
```

Output parameters: `broker`, `destination`, `destinationType`, `replyBody` (text, bytes or a map), `replyProperties`, `replyMessageId`, `replyCorrelationId`, `replyType`. The delegate `${jmsRequest}` writes them to the local variables `jmsReplyBody`, `jmsReplyProperties`, `jmsReplyMessageId`, `jmsReplyCorrelationId` and `jmsReplyType`. When no reply arrives in time a `JmsReplyTimeoutException` is thrown (the request was sent and may still be processed); put the task behind a retry or a boundary error handling as your process needs. The request blocks a thread, inside the transaction, for up to the timeout.

### Consume: subscriptions

A subscription consumes a queue or a topic and per message either starts a process (`start-process`) or correlates a message (`correlate-message`). Values come from **source expressions**:

| Source | Value |
|---|---|
| `body` | the whole body as text |
| `destination`, `messageId`, `correlationId`, `type`, `redelivered`, `deliveryCount`, `timestamp` | `JMSMessageID`, `JMSCorrelationID`, `JMSType`, the redelivery flag, the delivery attempt (1 for the first), `JMSTimestamp` in epoch milliseconds |
| `property:<name>` | message property as text |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON body: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional; a missing required value makes the message poison. Business key, correlation keys (the target must have equal variables) and variables are mapped this way. Without `variables`, the whole body is set as `payload`.

**`correlate-message` reaches waiting instances only.** The correlation never starts a process: when no instance waits for the message name (and the business key and correlation keys) the engine call fails and the message is handled like any engine failure (retried in place with back-off, then poison), even if a message start event with the same name is deployed. The engine's own correlation would otherwise fall back to that start event and start a new instance. This uses the engine's `MessageCorrelationBuilderImpl#executionsOnly()` (not public API; present in Operaton 2.0, 2.1 and 2.2, each covered by the build). A consumer whose engine cannot provide it refuses to start (`IllegalStateException`) instead of failing every message. A test deploys a message start event and a catch event with the same message name and asserts that a message without a waiting instance starts nothing and that a message with one continues it.

Message types: a `TextMessage` is its text (a body larger than `max-body-bytes`, default 10 MiB, is poison and is not read into memory), a `BytesMessage` must be valid UTF-8, a `MapMessage` is read as a JSON object of its entries (so `$.field` works). `ObjectMessage` and `StreamMessage` are poison: the connector does not deserialize them.

Destination: a queue is consumed by `concurrency` competing consumers. A topic is consumed through a **shared subscription** (JMS 2.0) named `subscription-name`: durable by default (the broker keeps the messages while the engine is down), shared by the `concurrency` consumers and by every engine node that uses the same name, so a message is processed once per subscription name. `selector` is a JMS message selector. JMS cannot declare queues or topics: they exist as the broker's auto-creation policy or an administrator makes them.

Failure handling:

- A message that is not decodable, not valid JSON where a path needs it, or lacks a required value is **poison**.
- An **engine failure** (no process waits for the message, the process throws, optimistic locking) leaves the message uncommitted and is retried in place with exponential back-off (`initial-backoff` x `backoff-multiplier`, up to `max-backoff`), up to `max-attempts` (default 5); then it is poison. A shutdown rolls back a message that is waiting for a retry.
- **Poison** with `on-poison: dead-letter` (default): a copy with the properties `dltReason`, `dltSubscription`, `dltOriginalDestination` and `dltOriginalMessageId` is sent to the queue `dead-letter-queue` (default `<destination>.dlq`) and the original is consumed, **in the same JMS transaction**. If that fails the transaction is rolled back and the message redelivered. With `on-poison: reject` the transaction is rolled back and the broker redelivers; the broker's own delivery limit (Artemis `max-delivery-attempts`, default 10, then its dead-letter address) decides when the message is dead-lettered, and a broker without a limit redelivers forever. Object and stream messages cannot be copied without deserializing them and are always handled like `reject`.
- **Shutdown** finishes the message in progress and commits it, rolls back everything else, closes the sessions.
- **Unexpected errors** (not an engine failure, not a decoding problem) roll the message back; after `max-attempts` of them for the same message id the message is poison (a message without an id is poison at once).
- **Connection loss**: every consumer has a connection of its own (not the one used for sends). When the broker drops it, the consumer closes its session, waits `recovery-interval` and reopens it; uncommitted messages are redelivered, committed ones are not. The shared send connection is reopened by the next send; a send that was in flight on the dropped connection fails with a `JmsDeliveryException` (it may still have been delivered). A test drops every connection of a live broker (Artemis management `closeConnectionsForUser`) and asserts that the consumer resumes, that a message sent afterwards is processed exactly once and that the next send succeeds. Whether a provider detects a silent network failure (no TCP reset) is up to its client library settings (for Artemis `connectionTTL`, `clientFailureCheckPeriod`), which you set on the `ConnectionFactory`.
- **Broker unreachable at start**: a broker that cannot be reached when the consumers start does not fail the start (the application starts, the consumers retry every `recovery-interval`, WARN in the log); this includes a broker that is down during a restart of the application. Failures that retrying does not fix fail the start loudly: rejected credentials, an unknown destination, an invalid selector. A consumer that hits one of them later stops and is logged at ERROR.

### String variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the transaction when it ends and the job or message retry repeats the call. The connector therefore stores every text longer than `string-variable-limit` (default `2000`, allowed `1` to `4000`; `0`, a negative value or `4001` stops the engine start with an explanation) as an object value in the JSON data format, which reads back as the same `String` in expressions and delegates. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`). On a database other than Oracle you may raise the limit up to 4000. Plugin setter `setStringVariableLimit` (plain value, so it also works as a property in `bpm-platform.xml`), starter property `string-variable-limit`.

- **Inbound subscriptions**: every variable a subscription maps from a message (body, `$.json.path`, `property:<name>`, `messageId`, ...) passes through this conversion, so a long message **is never refused for its length**: the process starts or the message correlates with the JSON object value. Without a JSON serializer in the engine the message is poison with the reason `variable '<name>' cannot be stored: ...`, and `on-poison` decides at once (the engine is not called, so no attempt is repeated): `dead-letter` copies it to the dead-letter queue in the same JMS transaction; `reject` rolls the JMS transaction back, so the broker **redelivers** it, every delivery fails the same way, until the broker's own redelivery limit moves it to the broker's dead-letter queue (`DLQ` on Artemis). Short messages are unaffected. At start the plugin logs one WARN when subscriptions exist and the engine has no JSON serializer.
- **Correlation keys**: `processInstanceVariableEquals` (the `correlation-keys` of a `correlate-message` subscription) never matches a variable that was stored as a JSON object value, that is a text converted because it was longer than the limit. Keep correlation keys short (an id), below the limit.
- **The delegate `${jmsRequest}`** converts `jmsReplyBody`, `jmsReplyMessageId`, `jmsReplyCorrelationId` and `jmsReplyType` (a map or bytes reply is not a string and is stored as before). A reply is not known before the request is sent, and a failure to store it afterwards would make every job retry send the request again, so the delegate **refuses before the send**, naming the cause, when the engine has no JSON serializer and a text reply may be longer than the limit (`maxReplyBytes`, default 10485760, is larger than the limit). Remedies: add Spin JSON, set `maxReplyBytes` to at most the limit (a longer text reply then fails with a `JmsDeliveryException`), or raise the limit up to 4000 together with `maxReplyBytes`. `jmsSend` writes only a boolean.
- **Reading the reply**: an output parameter `${jmsReplyBody}` unwraps the value to a plain `String` and so loses the conversion. Either leave the service task without `operaton:inputOutput` (the process variables are then the parameters, and `jmsReplyBody` stays a process variable that holds the stored value) or map JSON replies through Spin: `<operaton:outputParameter name="decision">${S(jmsReplyBody)}</operaton:outputParameter>`.
- **The connector `jms-request`** cannot do this conversion: an output mapping such as `${replyBody}` unwraps the value to a plain `String` whatever the connector returns. Map JSON replies through Spin, `<operaton:outputParameter name="decision">${S(replyBody)}</operaton:outputParameter>` (a JSON variable without a length limit), set `maxReplyBytes` to the limit of your database (2000 on Oracle, 4000 otherwise) so that a longer reply fails the call loudly, or use the delegate for replies that are not JSON.

## Configuration

Spring Boot properties `operaton.extensions.connector.jms.*`:

| Property | Default | Meaning |
|---|---|---|
| `brokers.<name>.connection-factory` | the only `ConnectionFactory` bean | name of the factory bean |
| `brokers.<name>.username` / `password` | factory's own credentials | `createContext(user, password)`; the password is never logged |
| `brokers.<name>.recovery-interval` | `5s` | pause between attempts of a consumer to reopen its connection |
| `default-broker` | the only broker | broker used when none is named |
| `string-variable-limit` | `2000` | Longest text a connector stores as a string variable (the reply of the request delegate, the variables a subscription maps); longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. See [String variable limit](#string-variable-limit). |
| `publisher.failure-mode` | `LOG` | `LOG` or `THROW`: for an after-commit message that cannot be queued (queue full) `THROW` also throws to the caller of the committed command; a failed send is logged in both |
| `publisher.threads` | `1` | sender threads of `AFTER_COMMIT` messages, 1-256. With 1 the messages leave in commit order, as the synchronous 0.1.x send did; more than 1 gives up that order |
| `publisher.queue-capacity` | `1000` | messages that may wait for a sender thread, 1-1000000 |
| `publisher.shutdown-timeout` | `10s` | wait for queued and running `AFTER_COMMIT` sends on close, at most 5 minutes |
| `consumer.shutdown-timeout` | `15s` | wait for the messages in progress on stop |
| `subscriptions[n].name` | required | unique name |
| `subscriptions[n].broker` | default broker | |
| `subscriptions[n].destination` | required | queue or topic name |
| `subscriptions[n].destination-type` | `QUEUE` | `QUEUE` or `TOPIC` |
| `subscriptions[n].subscription-name` | | name of the shared subscription, required for a `TOPIC` |
| `subscriptions[n].durable` | `true` | durable topic subscription |
| `subscriptions[n].selector` | | JMS message selector |
| `subscriptions[n].action` | required | `start-process` or `correlate-message` |
| `subscriptions[n].process-definition-key` | | for `start-process` |
| `subscriptions[n].message-name` | | for `correlate-message` |
| `subscriptions[n].tenant-id` | | |
| `subscriptions[n].business-key` | | source of the business key |
| `subscriptions[n].correlation-keys.<variable>` | | sources for message correlation |
| `subscriptions[n].variables.<variable>` | `payload: body` | sources of the variables to set |
| `subscriptions[n].value-format` | `JSON` | `JSON` or `TEXT` (no `$` paths) |
| `subscriptions[n].concurrency` | `1` | consumers (sessions, threads) |
| `subscriptions[n].on-poison` | `dead-letter` | `dead-letter` or `reject` |
| `subscriptions[n].dead-letter-queue` | `<destination>.dlq` | |
| `subscriptions[n].max-attempts` | `5` | engine attempts (and unexpected-error rollbacks) before poison |
| `subscriptions[n].max-body-bytes` | `10485760` | largest body accepted; a larger message is poison and is never copied to the dead-letter queue (it is rolled back for the broker's own redelivery limit) |
| `subscriptions[n].initial-backoff` / `backoff-multiplier` / `max-backoff` | `1s` / `2.0` / `30s` | |

Plain engine plugin properties: `stringVariableLimit`, `brokers` (map of `BrokerConfig`), `defaultBroker`, `deliveryFailureMode`, `deliveryFailureHandler`, `afterCommitThreads`, `afterCommitQueueCapacity`, `afterCommitShutdownTimeoutMillis`, `subscriptions` (list of `JmsSubscription`), `shutdownTimeoutMillis`, `autoStartConsumers`, `registerDelegateBean`.

**Locking.** The plugin never holds a lock while consumers start or stop. `getBrokers()` is lock-free once the brokers exist, so sends from a job thread or from an inbound handler keep working while consumers connect (which can take a while against an unreachable server) and while `close()` waits for the messages in progress. `startConsumers` called twice (or while a start is still running) fails with `IllegalStateException`; a `stopConsumers()` or `close()` during a start ends it early and the remaining consumers are not started, but the stop still waits until the broker connection attempt of the consumer being started finishes or times out (the timeout is a setting of your `ConnectionFactory`): start and stop of one consumer share a monitor. After `close()` the plugin refuses further use (`getBrokers()` throws "closed").

## Upgrading from 0.1.x

- **Spin JSON and the `string-variable-limit`.** Without Spin JSON in the engine a text longer than the limit (default 2000) cannot be stored, which 0.1.x did not check (it stored strings up to the width of the database column, 4000 on every database except Oracle). On a database other than Oracle, set `string-variable-limit` to `4000` to keep the old behaviour without Spin; the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer.
- **`AFTER_COMMIT` sends are asynchronous.** The `COMMITTED` listener only queues the message; one sender thread sends it (`publisher.threads`, default 1, keeps the commit order). The engine call no longer waits for the broker and no longer holds a database connection while it is down.
- **`failure-mode: THROW` changed meaning.** It throws to the caller only when a message cannot be queued (queue full or sender closed). All messages of one command are queued and every rejection is reported to the failure handler before the first failure is thrown (the others suppressed). A send that fails later is only logged.
- **`DeliveryFailureHandler.onFailure` runs on a sender thread** (and for messages abandoned at shutdown), not on the committing thread; an exception thrown there is logged and does not reach the engine. `onRejected` (default: `onFailure`) runs on the committing thread. The public `JmsPublisher` constructor without a dispatcher was removed: `JmsPublisher(broker, handler, dispatcher)`.
- **A closed plugin refuses use.** `getBrokers()`, `getSendDelegate()` and `getRequestDelegate()` throw `IllegalStateException` after `close()` instead of creating new brokers. Close the plugin after the engine so that queued messages are drained (`publisher.shutdown-timeout`).
- **`correlate-message` never starts a process.** A message that finds no waiting instance fails in the engine and is retried or dead-lettered, even where a message start event of the same name exists.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against ActiveMQ Artemis 2.44 with its Jakarta client; the connector itself uses only the `jakarta.jms` 3.1 API. The starter is built against the Spring Boot version of the parent POM.

## Example

[`example/`](example/): order intake on Spring Boot, PostgreSQL and ActiveMQ Artemis. An order message from a legacy queue starts the process, which asks a credit service over request/reply and publishes the order status to a topic after the commit.

## Development

```bash
cd connectors/jms   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                   # needs Docker
./mvnw -B -pl jms-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests use a real broker (`apache/activemq-artemis`) through Testcontainers and an embedded engine on H2.

Design decisions and best guesses:

- Fresh implementation modelled on the AMQP connector's design (named brokers, `AFTER_COMMIT`/`IMMEDIATE`, subscriptions with source expressions, poison handling); the only ported code is `internal/LongText.java` (CIB seven, Apache-2.0, via the AI LLM connector of this repository, see `NOTICE`): text over the `string-variable-limit` becomes a JSON object value. The JMS API `jakarta.jms:jakarta.jms-api` is `provided`; the application brings the provider's client.
- Broker-agnostic by construction: the connector never creates a provider-specific object. One shared connection per broker for sends and requests, opened on first use and reopened after a connection failure (a failure invalidates exactly the connection it happened on); every send gets its own session (a `JMSContext` created from the shared one). Every inbound consumer has a connection of its own with a transacted session, so a failed send can never roll back an inbound transaction (and a consumer reconnects on its own).
- Property names follow JMS rules (`operatonBusinessKey`, not `operaton-business-key`); the AMQP connector's `headers` became `properties`, and `routingKey`/`exchange` became `destination`/`destinationType`.
- The inbound consumer is a plain loop over `receive` in its own thread per consumer, not a container: this keeps transaction, retry-in-place and shutdown behaviour identical to the AMQP consumer and independent of Spring.
- Dead-lettering inside the consumer's JMS transaction is atomic, which the AMQP connector cannot offer; `reject` is the JMS counterpart of an AMQP reject and relies on the broker's redelivery limit.
- Topics use shared (durable) subscriptions so that `concurrency` and several engine nodes do not duplicate messages and no `clientID` is needed.
- JMS has no mandatory flag, so unroutable messages are not detected: a queue is auto-created by the broker or not, a topic without subscribers drops the message.
- Known limitations: no outbox, no XA/global transactions, no `ObjectMessage`/`StreamMessage`, one connector registry per JVM, a request holds a thread for up to its timeout, Jakarta EE container connection factories (they forbid the exception listener and transacted sessions), a message larger than `max-body-bytes` or an `ObjectMessage` that cannot be dead-lettered is redelivered by the broker until its own limit moves it (a broker without one redelivers forever), and the reply of a request is read completely into memory (bounded by `maxReplyBytes`).
