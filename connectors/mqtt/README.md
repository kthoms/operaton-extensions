# MQTT connector

Publishes MQTT messages (3.1.1 and 5, QoS 0, 1 and 2) from processes after the engine transaction committed, and starts processes or correlates messages from subscribed topics, acknowledging a message only after the engine call succeeded.

## When to use

- A process must **publish a message** (alarm raised, setpoint changed, status updated) to an MQTT broker, and the message must only exist if the process state it announces was committed.
- Messages from **devices and gateways** (sensor readings, machine events) must **start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the topic, the MQTT 5 properties and the JSON payload.
- Either side must work against the brokers IoT installations run (Eclipse Mosquitto, HiveMQ, EMQX, VerneMQ, ...), over MQTT 3.1.1 or MQTT 5, with username/password and TLS, with a private CA (CA certificate or trust store) and with a client certificate (key store, mutual TLS). Tested: Eclipse Mosquitto (see Compatibility). Brokers that authenticate with a client certificate, such as AWS IoT Core on port 8883, or with a token as the password, such as Azure IoT Hub's MQTT endpoint, only need the settings this connector has (`tls.key-store`, `username`/`password`), but they are **not part of the test matrix**: no test runs against them.

Not for: exactly-once end to end (delivery is at-least-once, see below; use a transactional outbox when a lost message is not acceptable), MQTT-SN, WebSocket transport, will messages, binary payloads in mappings (payloads are read as UTF-8 text; publishing binary is possible), request/response over MQTT 5 *waiting* for the response in one task (publish with `responseTopic` and correlate the answer with a subscription), and Camunda 8 connectors (this is a fresh implementation for Operaton). For AMQP brokers use the [AMQP connector](../amqp/), for JMS brokers the [JMS connector](../jms/), for Kafka the [Kafka connector](../kafka/).

### Delivery semantics

| Side | Guarantee |
|---|---|
| Outbound, `AFTER_COMMIT` (default) | Queued by a transaction listener on `COMMITTED` and published by the plugin's own sender threads: nothing is published when the transaction rolls back, and the committing thread (a job executor thread, a REST request) returns at once. It never waits for the broker and never holds the engine's database connection while the broker is down (the engine fires `COMMITTED` before it closes the connection, so a publish inside the listener would). On a sender thread the publish is synchronous: for QoS 1 and 2 the call returns when the broker acknowledged the message (PUBACK, PUBCOMP) and fails when the connection fails, the broker refuses the message (for example not authorized; **MQTT 5 only**: an MQTT 3.1.1 PUBACK carries no reason code, so a 3.1.1 broker that refuses a QoS 1 message by ACL acknowledges it anyway and the message is lost without an error: allow the publish on the broker, or use MQTT 5) or does not answer within `publish-timeout`. QoS 0 is only written to the socket: no acknowledgement exists, a failure after that is not seen. The commit and the publish are not atomic: if the JVM dies in between, or the broker is unreachable, the message is lost. The messages of one engine command are queued by one listener in the order they were published, and with the default of one sender thread they leave in commit order (`publisher.threads` above 1 gives up that order). The sender queue is bounded (`publisher.threads`, `publisher.queue-capacity`): a message that does not fit is reported at once. A failure is logged at ERROR and passed to the `DeliveryFailureHandler`. With `publisher.failure-mode: THROW`, a message that cannot be queued (queue full or sender closed) is also thrown to the caller of the engine command, although the process state is already committed; a publish that fails on a sender thread is only logged in both modes, because the command has completed by then. After a timeout the message may still be delivered. On shutdown the sender threads finish queued publishes for `publisher.shutdown-timeout` (10 s); messages still unsent after that are logged at ERROR with their topic (never the body) and each is passed to the failure handler (`onFailure`, "not sent: the engine shut down"), so a handler that writes an outbox can replay them. **On a plain engine, call `plugin.close()` after closing the engine** (a shutdown hook is enough): the sender threads are daemons, so a JVM that exits without it loses the queued messages without any log line. With Spring the starter closes the plugin after the engine. |
| Outbound, `IMMEDIATE` | Published synchronously inside the transaction; a failure fails the transaction; a rollback does not recall the message. |
| Inbound, QoS 1 and 2 | At-least-once with **manual acknowledgement**: PUBACK (PUBREC) is sent only after the engine call succeeded, or after the message was dead-lettered or skipped. While the engine call fails the message stays unacknowledged and is retried in place. If the connection is lost before the acknowledgement, the broker redelivers the message after the reconnect, provided it kept the session (the default: persistent session, MQTT 5 session expiry 1 day). A crash between the engine call and the acknowledgement processes a message again: make starts idempotent and correlation tolerant. A business key does **not** de-duplicate: the engine allows several instances with the same business key, so a redelivered start message starts a second instance unless the process (or the code before it) checks for an existing instance, for example with `runtimeService.createProcessInstanceQuery().processInstanceBusinessKey(key)`, or the first steps are idempotent. |
| Inbound, QoS 0 | No acknowledgement exists and the broker never redelivers: a message that arrives while the engine is down, or while the connection is being reopened, is lost. An engine failure is still retried in place while the consumer runs. |

The messages of one subscription are handled **one at a time, in the order the broker delivered them**: MQTT requires acknowledgements in that order, so one slow message delays the ones behind it (when `prefetch` messages wait, the subscription's own callback thread waits for room and the broker's flow control stops it from sending more; the client library's shared scheduler thread, which also completes the publish acknowledgements, is never blocked). Use several subscriptions on different topic filters, or an MQTT 5 shared subscription on several engine nodes, for parallelism.

## Installation

Plain engine or any JVM application. The artifact brings the [HiveMQ MQTT client](https://github.com/hivemq/hivemq-mqtt-client) (Apache-2.0, with Netty and RxJava):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.mqtt</groupId>
  <artifactId>mqtt-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin after the connect plugin, and close it after the engine:

```java
MqttConnectorPlugin mqtt = new MqttConnectorPlugin();
mqtt.setBrokers(Map.of("main", BrokerConfig.builder("main", "broker.example.com").build()));
mqtt.setSubscriptions(List.of(MqttSubscription.builder("readings")
    .topicFilter("sensors/+/reading").startProcess("reading-process").businessKey("$.readingId").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), mqtt));
// ... after the engine is closed: mqtt.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.mqtt</groupId>
  <artifactId>mqtt-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

and configure at least one broker under `operaton.extensions.connector.mqtt.brokers.<name>`; without one the starter does nothing. The starter brings `operaton-engine-plugin-connect`, so the `mqtt-publish` connector works in BPMN without further setup. If the application also uses Netty from the Spring Boot BOM, the client runs with that version (the client declares Netty 4.1 and works with the 4.1 and 4.2 lines).

Shared engine: put `mqtt-connector` and its dependencies (`hivemq-mqtt-client` with Netty, RxJava, Dagger and `jackson-databind`) into the shared `lib/` and add `io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin` as a process engine plugin in `bpm-platform.xml`. The Operaton Connect SPI keeps connectors in a JVM-wide registry: `mqtt-publish` uses the brokers of the last plugin started in the JVM.

## Usage

### Publish: connector `mqtt-publish`

```xml
<serviceTask id="alarm" name="Publish alarm">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="topic">coldchain/alerts</operaton:inputParameter>
        <operaton:inputParameter name="qos">1</operaton:inputParameter>
        <operaton:inputParameter name="body">
          <operaton:map>
            <operaton:entry key="sensor">${sensor}</operaton:entry>
            <operaton:entry key="celsius">${celsius}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>mqtt-publish</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| Parameter | Meaning |
|---|---|
| `broker` | name of the broker; optional with a default broker |
| `topic` | required; a topic name, no wildcards |
| `body` | text, bytes, or a map, list or bean written as JSON; default empty |
| `qos` | `0`, `1` (default) or `2`; a fraction such as `1.7` is rejected, not truncated |
| `retain` | retained message, default `false` |
| `contentType` | MQTT 5; default `application/json` for a map, list or bean body |
| `messageExpiryInterval` | MQTT 5: seconds the broker keeps the message for subscribers that are not connected |
| `responseTopic`, `correlationData` | MQTT 5 request/response properties |
| `userProperties` | MQTT 5: map of name to text, number or boolean |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |
| `processProperties` | MQTT 5: add the user properties `operatonProcessInstanceId`, `operatonProcessDefinitionId`, `operatonBusinessKey`, `operatonActivityId`; default `true` with MQTT 5 |
| `traceparent`, `tracestate` | MQTT 5: W3C trace context as user properties; by default the process variables of the same name when `traceparent` is valid |

A parameter that needs MQTT 5 is **rejected** for a broker configured with `version: V3_1_1`, not silently dropped (by default `processProperties` and the trace context are off with 3.1.1; setting `processProperties`, `traceparent`, `tracestate`, `contentType`, `messageExpiryInterval`, `responseTopic`, `correlationData` or `userProperties` explicitly with a 3.1.1 broker fails the task). Output parameters: `deliveryMode`, `broker`, `topic`, `qos` and `confirmed` (`true` when the broker already acknowledged the message, which only `IMMEDIATE` with QoS 1 or 2 can say). Invalid parameters (unknown name, QoS 3, a wildcard topic, a missing topic) fail the task with a clear message.

### Publish: delegate

The same parameters work as input parameters of a service task with `operaton:delegateExpression="${mqttPublish}"`; for `IMMEDIATE` with QoS 1 or 2 the activity gets the local variable `mqttConfirmed`.

### Consume: subscriptions

A subscription subscribes to a topic filter and per message either starts a process (`start-process`) or correlates a message (`correlate-message`). Values come from **source expressions**:

| Source | Value |
|---|---|
| `body` | the whole payload as UTF-8 text |
| `topic`, `topic:<n>` | the topic; its level with index n (0 is the first) |
| `qos`, `retained` | the quality of service (0, 1, 2); whether the broker sent a retained message |
| `contentType`, `correlationData`, `responseTopic` | the MQTT 5 properties (no value with MQTT 3.1.1) |
| `property:<name>` | the MQTT 5 user property as text |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON payload: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional; a missing required value makes the message poison. **Exception: the business key of `correlate-message`**: a correlation without the key would match any waiting instance of the message name, so a message whose business key source has no value is poison even when the source is optional (`start-process` starts without a business key then). Business key, correlation keys (the target must have equal variables) and variables are mapped this way. Without `variables`, the whole payload is set as `payload`.

**`correlate-message` reaches waiting instances only.** The correlation never starts a process: when no instance waits for the message name (and the business key and correlation keys) the engine call fails and the message is handled like any engine failure (retried in place with back-off, then poison), even if a message start event with the same name is deployed. The engine's own correlation would otherwise fall back to that start event and start a new instance. This uses the engine's `MessageCorrelationBuilderImpl#executionsOnly()` (not public API; present in Operaton 2.0, 2.1 and 2.2, each covered by the build). A consumer whose engine cannot provide it refuses to start (`IllegalStateException`) instead of failing every message. A test deploys a message start event and a catch event with the same message name and asserts that a message without a waiting instance starts nothing and that a message with one continues it.

The subscription connects as `<client-id-prefix>-<name>` with a **persistent session** (`clean-start: false`): the broker keeps QoS 1 and 2 messages while the engine is down and delivers them when it reconnects. A client identifier must be unique on the broker, so use a different `client-id-prefix` on every engine node, or an MQTT 5 shared subscription (`$share/<group>/<filter>` as the topic filter) to spread the messages over several nodes. The publisher uses its own connection with a random identifier.

Failure handling:

- A message that is not UTF-8 text, not valid JSON where a path needs it, or lacks a required value is **poison**.
- **Size limit `max-body-bytes`** (default 10 MiB), per protocol version:
  - **MQTT 5**: the limit is sent to the broker as the CONNECT *maximum packet size*, plus an allowance of 73,741 bytes for the fixed header, the topic (up to 65,535 bytes), the packet identifier and 8 KiB of properties, so a payload of exactly `max-body-bytes` is still delivered. The broker then **never delivers a larger message to this client**: the message does not reach the subscription, **is not dead-lettered and is not logged by the connector** (the broker drops it, Mosquitto logs it). A message whose topic and properties need more than the allowance is dropped the same way even though its payload fits. A payload above `max-body-bytes` that still fits the allowance is delivered and stopped by the check after receipt: it is poison (dead-lettered with an empty payload).
  - **MQTT 3.1.1** has no such field: every message reaches the client, and the check after receipt makes a payload above `max-body-bytes` poison (dead-lettered with an empty payload). A WARN at start says so. The memory a subscription can hold is then about `prefetch` x the largest message the broker accepts, so set the broker's message size limit (Mosquitto `message_size_limit` or `max_packet_size`, other brokers: their equivalent).
- An **engine failure** (no process waits for the message, the process throws, optimistic locking) leaves the message unacknowledged and is retried in place with exponential back-off (`initial-backoff` x `backoff-multiplier`, up to `max-backoff`), up to `max-attempts` (default 5); then it is poison. A shutdown leaves a message that is waiting for a retry unacknowledged.
- **Poison** with `on-poison: dead-letter` (default): a copy of the payload (user properties and `contentType` kept, plus `dltReason`, `dltSubscription` and `dltOriginalTopic` with MQTT 5; a 3.1.1 copy carries only the payload, the reason is in the log) is published to `dead-letter-topic` (default `deadletter/<name>`) with QoS 1, and after the broker acknowledged it the original is acknowledged. A payload above `max-body-bytes` that reaches the check after receipt (see the size limit above) is dead-lettered with an **empty payload** (the reason says why). If the broker **refuses** the copy (for example the topic is not authorized) the original stays unacknowledged and the consumer **stops with an error** (ERROR log, `failures()`), so the message is redelivered after a restart and nothing is lost silently (**MQTT 5 only**: with MQTT 3.1.1 a PUBACK has no reason code, so a refusal cannot be detected, the original is acknowledged and the poison message is lost; every 3.1.1 subscription with `on-poison: dead-letter` logs a WARN at start, and the broker's ACL must permit the publish to the dead-letter topic). A copy that fails for another reason (the publish connection is down, a timeout, a server DISCONNECT such as "server shutting down", a transient reason code such as quota exceeded or server busy) is retried every `recovery-interval` with the original unacknowledged; the consumer keeps running. While the dead-letter path is down the subscription **stalls on that message**: the retry has no cap (WARN every interval), which includes a QoS 0 poison message. A retry after a publish timeout can publish the dead-letter copy **twice** (the first one may still have been delivered): consumers of the dead-letter topic must tolerate duplicates. `dltReason` is at most 1 KiB, and for an engine failure it names the exception class and the first line of its message only (cut at 120 characters), not the full engine text. The dead-letter topic still carries the payload and the user properties of the original message: give it **ACLs at least as strict as the source topic's**. A `dead-letter-topic` that the subscription's own topic filter matches (for example `deadletter/<name>` under the filter `#`) is rejected at configuration time, because the consumer would read its own dead letters forever; so are subscriptions on the same broker whose dead letters feed each other's filters (A `x/#` dead-letters to `y/dl`, B `y/#` to `x/dl`), checked when the plugin initialises. `$share/<group>/` and EMQX's `$queue/` prefixes are ignored for that check. With `on-poison: discard` the message is acknowledged and **lost**, logged at ERROR with topic and reason (never the payload).
- **Retained messages**: when a subscription is made the broker sends the retained message of each matching topic, and the subscription is made again after every reconnect. With `retained-messages: IGNORE` (default) such messages are acknowledged and skipped (INFO log), so a reconnect does not start a process again; `PROCESS` handles them like any other message.
- **Shutdown** finishes the message in progress and acknowledges it; queued messages are dropped unprocessed and, with a persistent session, redelivered later; the connection is closed.
- **QoS 2 across reconnects**: every reconnect uses a fresh client, so the client's QoS 2 exactly-once state does not survive it. A QoS 2 message whose exchange was half finished when the connection broke can be delivered to the engine twice; processing stays at-least-once (see "Delivery semantics"). Messages that arrived on an old connection are never processed after the reconnect: the broker redelivers them.
- **Unexpected error in the worker** (a bug, an unchecked failure of the client library): the consumer stops explicitly, logs at ERROR and shows the exception in `failures()`; the unacknowledged message is redelivered after a restart.
- **Trust model**: whoever may publish to a subscribed topic filter can start process instances or correlate messages and set the mapped variables, and the business key and variables come from that (device) payload. Restrict publish rights on those topics with broker ACLs.
- **Connection loss**: the consumer notices the broken connection, waits `recovery-interval`, reconnects and subscribes again, with a fresh client for every reconnect (a broker that restarted without persistence has no session left, and the client library ends its message flow with the session). A server DISCONNECT, and the reason codes unspecified error, implementation specific error, quota exceeded, server busy/unavailable/shutting down, use another server, server moved, connection rate exceeded, keep alive timeout and session taken over, are treated as transient everywhere (connect, subscribe, publish); only authorization, bad credentials, invalid topic and packet-level refusals are fatal. Messages of the dead connection that were not acknowledged are not processed on it; the broker redelivers them. A test makes the broker close a live consumer's connection (a second client takes over its identifier) and asserts that the consumer resumes and processes the next message.
- **Broker unreachable at start**: does not fail the start (WARN, the consumer retries every `recovery-interval`). Failures that retrying does not fix fail the start loudly: rejected credentials, a refused subscription. A consumer that hits one of them later stops and is logged at ERROR.

### String variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the transaction when it ends and the redelivery repeats the call. The connector therefore stores every text longer than `string-variable-limit` (default `2000`, allowed `1` to `4000`; `0`, a negative value or `4001` stops the engine start with an explanation) as an object value in the JSON data format, which reads back as the same `String` in expressions and delegates. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`). On a database other than Oracle you may raise the limit up to 4000. Plugin setter `setStringVariableLimit` (plain value, so it also works as a property in `bpm-platform.xml`), starter property `string-variable-limit`.

- **Inbound subscriptions**: every variable a subscription maps from a message (body, `$.json.path`, `property:<name>`, `topic`, ...) passes through this conversion, so a long message **is never refused for its length**: the process starts or the message correlates with the JSON object value. Without a JSON serializer in the engine the message is poison with the reason `variable '<name>' cannot be stored: ...`, and `on-poison` decides at once (the engine is not called): `dead-letter` publishes a copy to the dead-letter topic and acknowledges the original; `discard` acknowledges it and the message is **lost** (ERROR log with topic and reason). Short messages are unaffected. At start the plugin logs one WARN when subscriptions exist and the engine has no JSON serializer.
- **Correlation keys**: `processInstanceVariableEquals` (the `correlation-keys` of a `correlate-message` subscription) never matches a variable that was stored as a JSON object value, that is a text converted because it was longer than the limit. Keep correlation keys short (an id), below the limit.
- **The publish delegate and connector** write no text to variables (`mqttConfirmed` is a boolean; the connector returns `deliveryMode`, `broker`, `topic`, `qos`, `confirmed`, all short names), so nothing else is converted.
- **The connector `mqtt-publish`** returns only short values, so it needs nothing.

## Configuration

Spring Boot properties `operaton.extensions.connector.mqtt.*`:

| Property | Default | Meaning |
|---|---|---|
| `brokers.<name>.host` | required | host name or address |
| `brokers.<name>.port` | `1883`, `8883` with TLS | |
| `brokers.<name>.tls.enabled` | `false` | connect over TLS; the server certificate and its **host name are always verified** (there is no switch) |
| `brokers.<name>.tls.ca-certificate` | JVM trust store | PEM file with the CA certificate(s) that sign the server certificate; not combinable with `trust-store` |
| `brokers.<name>.tls.trust-store` / `trust-store-password` | JVM trust store | trust store (alternative to `ca-certificate`); the password is never logged |
| `brokers.<name>.tls.key-store` / `key-store-password` | none | key store with the client certificate and key (mutual TLS, for example AWS IoT Core); the password is never logged |
| `brokers.<name>.tls.store-type` | `PKCS12` | `PKCS12` or `JKS`; one setting for **both** stores (a JKS trust store with a PKCS12 key store cannot be configured). The key in the key store must have the key store's password (there is no separate key password). A store password without its store fails at startup. |
| `brokers.<name>.version` | `V5` | `V5` or `V3_1_1` |
| `brokers.<name>.username` / `password` | anonymous | the password is never logged |
| `brokers.<name>.client-id-prefix` | `operaton` | prefix of the client identifiers; unique per engine node |
| `brokers.<name>.connect-timeout` | `10s` | connecting and subscribing |
| `brokers.<name>.publish-timeout` | `10s` | wait for the broker's acknowledgement |
| `brokers.<name>.keep-alive` | `30s` | MQTT keep alive |
| `brokers.<name>.session-expiry` | `1d` | how long the broker keeps a disconnected subscription's session (MQTT 5; with 3.1.1 the broker's policy applies) |
| `brokers.<name>.recovery-interval` | `5s` | pause between attempts of a consumer to reconnect |
| `default-broker` | the only broker | broker used when none is named |
| `string-variable-limit` | `2000` | Longest text a subscription stores as a string variable; longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. See [String variable limit](#string-variable-limit). |
| `publisher.failure-mode` | `LOG` | `LOG` or `THROW`: for an after-commit message that cannot be queued (queue full) `THROW` also throws to the caller of the committed command; a failed publish is logged in both |
| `publisher.threads` | `1` | sender threads of `AFTER_COMMIT` messages, 1-256. With 1 the messages leave in commit order, as the synchronous 0.1.x publish did; more than 1 gives up that order |
| `publisher.queue-capacity` | `1000` | messages that may wait for a sender thread, 1-1000000 |
| `publisher.shutdown-timeout` | `10s` | wait for queued and running `AFTER_COMMIT` publishes on close, at most 5 minutes |
| `consumer.shutdown-timeout` | `15s` | wait for the message in progress on stop |
| `subscriptions[n].name` | required | unique name (thread, client identifier, logs) |
| `subscriptions[n].broker` | default broker | |
| `subscriptions[n].topic-filter` | required | with `+` and `#`; `$share/<group>/<filter>` for MQTT 5 |
| `subscriptions[n].qos` | `1` | `0`, `1` or `2` |
| `subscriptions[n].clean-start` | `false` | discard the broker's session at every connect |
| `subscriptions[n].action` | required | `start-process` or `correlate-message` |
| `subscriptions[n].process-definition-key` | | for `start-process` |
| `subscriptions[n].message-name` | | for `correlate-message` |
| `subscriptions[n].tenant-id` | | |
| `subscriptions[n].business-key` | | source of the business key |
| `subscriptions[n].correlation-keys.<variable>` | | sources for message correlation |
| `subscriptions[n].variables.<variable>` | `payload: body` | sources of the variables to set |
| `subscriptions[n].value-format` | `JSON` | `JSON` or `TEXT` (no `$` paths) |
| `subscriptions[n].retained-messages` | `IGNORE` | `IGNORE` or `PROCESS` |
| `subscriptions[n].on-poison` | `dead-letter` | `dead-letter` or `discard` |
| `subscriptions[n].dead-letter-topic` | `deadletter/<name>` | |
| `subscriptions[n].max-attempts` | `5` | engine attempts before poison |
| `subscriptions[n].max-body-bytes` | `10485760` | largest payload accepted; with MQTT 5 sent to the broker as the maximum packet size (larger messages are never delivered), with 3.1.1 a larger message is poison after receipt |
| `subscriptions[n].prefetch` | `100` | messages that may wait for the worker before the client stops reading |
| `subscriptions[n].initial-backoff` / `backoff-multiplier` / `max-backoff` | `1s` / `2.0` / `30s` | |

Plain engine plugin properties: `stringVariableLimit`, `brokers` (map of `BrokerConfig`; TLS through `BrokerConfig.builder(...).tls(BrokerConfig.Tls...)`), `defaultBroker`, `deliveryFailureMode`, `deliveryFailureHandler`, `afterCommitThreads`, `afterCommitQueueCapacity`, `afterCommitShutdownTimeoutMillis`, `subscriptions` (list of `MqttSubscription`), `shutdownTimeoutMillis`, `autoStartConsumers`, `registerDelegateBean`. `brokers`, `defaultBroker`, `deliveryFailureMode`, `deliveryFailureHandler`, `afterCommitThreads`, `afterCommitQueueCapacity` and `afterCommitShutdownTimeoutMillis` must be set before the plugin is initialised: a later call throws `IllegalStateException` instead of being ignored. After `close()` the `mqtt-publish` connector fails with "No MQTT broker configured" and a broker handle that was handed out earlier refuses to publish ("closed"). The plugin can be configured and initialised again after `close()`.

**Locking.** The plugin never holds a lock while consumers start or stop. `getBrokers()` is lock-free once the brokers exist, so sends from a job thread or from an inbound handler keep working while consumers connect (which can take a while against an unreachable server) and while `close()` waits for the messages in progress. `startConsumers` called twice (or while a start is still running) fails with `IllegalStateException`; a `stopConsumers()` or `close()` during a start ends it early and the remaining consumers are not started, but the stop still waits until the connect and subscribe of the consumer being started finishes or times out (`brokers.<name>.connect-timeout`, 10 s): start and stop of one consumer share a monitor.

## Upgrading from 0.1.x

- **`AFTER_COMMIT` publishes are asynchronous.** The `COMMITTED` listener only queues the message; one sender thread publishes it (`publisher.threads`, default 1, keeps the commit order). The engine call no longer waits for the broker and no longer holds a database connection while it is down.
- **`failure-mode: THROW` changed meaning.** It throws to the caller only when a message cannot be queued (queue full or sender closed). All messages of one command are queued and every rejection is reported to the failure handler before the first failure is thrown (the others suppressed). A publish that fails later is only logged.
- **`DeliveryFailureHandler.onFailure` runs on a sender thread** (and for messages abandoned at shutdown), not on the committing thread; an exception thrown there is logged and does not reach the engine. `onRejected` (default: `onFailure`) runs on the committing thread. The public constructor `MqttPublisher(broker, session, handler)` was replaced by `MqttPublisher(broker, session, handler, dispatcher)`; `MqttBrokers(configs, default, handler)` still works and brings sender threads of its own (defaults), `MqttBrokers(..., dispatcher)` takes configured ones and closes them with itself.
- **Closing drains, and a closed handle refuses.** `close()` drains the sender threads first (`publisher.shutdown-timeout`); a publisher handle handed out earlier fails a later publish in the command with `IllegalStateException` (\"closed\"), before the transaction commits. As before, the plugin itself can be configured and initialised again after `close()`, which creates new sender threads.
- **Spin JSON and the `string-variable-limit`.** Without Spin JSON in the engine a text longer than the limit (default 2000) cannot be stored, which 0.1.x did not check (it stored strings up to the width of the database column, 4000 on every database except Oracle). On a database other than Oracle, set `string-variable-limit` to `4000` to keep the old behaviour without Spin; the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against Eclipse Mosquitto 2.1.4 over MQTT 5 and MQTT 3.1.1 (and over TLS with a CA generated at test time) with the HiveMQ MQTT client 1.4. The starter is built against the Spring Boot version of the parent POM.

## Example

[`example/`](example/): a cold-chain monitor on Spring Boot, PostgreSQL and Eclipse Mosquitto. A temperature reading published by a sensor starts a process; a reading above the limit publishes an alarm after the commit and waits for a technician's acknowledgement message.

## Development

```bash
cd connectors/mqtt   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                   # needs Docker
./mvnw -B -pl mqtt-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests use a real broker (`eclipse-mosquitto:2.1.4-alpine`) through Testcontainers and an embedded engine on H2.

Design decisions and best guesses:

- **Client library: HiveMQ MQTT client** (`com.hivemq:hivemq-mqtt-client`, Apache-2.0, checked with `gh api repos/hivemq/hivemq-mqtt-client`). It speaks MQTT 3.1.1 and 5 and supports the manual acknowledgement of received QoS 1 and 2 messages, which the inbound guarantee needs. Eclipse Paho (EPL 2.0 / EDL 1.0) would also be usable as a dependency, but its manual-acknowledgement support is weaker and the weak-copyleft EPL adds a license to the combined work for no gain. No third-party code was copied; the design follows the repository's JMS, AMQP and Redis connectors (named brokers, `AFTER_COMMIT`/`IMMEDIATE`, subscriptions with source expressions, poison handling).
- The client is a compile dependency (it is the implementation, not an API the application chooses). The connector's public types never expose it.
- **No automatic reconnect in the client**: the consumer's worker owns the reconnect loop so that the interval, the log and the fatal-error rule are the same as in the other connectors, and so that it can tell messages of a dead connection (not acknowledgeable, redelivered by the broker) from live ones. The publisher connects on demand and does not reconnect by itself, so a publish never sits in a client-side queue and then goes out later than the failure handler reported.
- One connection per subscription and one worker thread: the in-order acknowledgement rule of MQTT makes concurrent handling of one connection's messages unsafe, so there is no `concurrency` property.
- Dead-lettering is a publish followed by the acknowledgement, not one transaction (MQTT has none): a crash in between leaves a copy and a redelivered original.
- The only ported code is `internal/LongText.java` (CIB seven, Apache-2.0, via the AI LLM connector of this repository, see `NOTICE`): text over the `string-variable-limit` becomes a JSON object value in the inbound handler.
- QoS 0 inbound is supported but documented as lossy. `retained-messages: IGNORE` is the default because the subscription is repeated after every reconnect.
- Known limitations: MQTT 3.1.1 cannot detect a refused QoS 1 publish or a refused dead-letter copy (no PUBACK reason code), no outbox, no will message, no WebSocket, no MQTT-SN, no enhanced authentication (MQTT 5 `AUTH`), payloads in mappings are UTF-8 text, one connector registry per JVM, a message that is retried in the engine holds the subscription's worker for up to the retry time, topic aliases and subscription identifiers are not used.
