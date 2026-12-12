# NATS connector

Publishes to NATS subjects and JetStream streams after the engine transaction committed (JetStream publish with acknowledgement), requests and awaits replies, and starts processes or correlates messages from JetStream durable consumers, acknowledging only after the engine call succeeded.

## When to use

- A process must **publish an event** (order accepted, status changed) to a NATS subject or a JetStream stream, and the message must only exist if the process state it announces was committed.
- A process must **ask a service over NATS and wait for the answer** (request/reply with a timeout).
- Messages in a JetStream stream must **start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the headers and the JSON body, and a message must stay in the stream until the engine has accepted it.
- The server is whatever the connector's server settings point to: a single `nats-server`, a cluster, Synadia Cloud; user/password, token, `.creds` file, TLS with a CA or trust store, mutual TLS, or any `io.nats.client.Options` you build yourself. The client is the official [jnats](https://github.com/nats-io/nats.java) (Apache-2.0).

Not for: exactly-once end to end (delivery is at-least-once, see below; use a transactional outbox when a lost message is not acceptable), XA transactions across the engine database and NATS, **core NATS subscriptions as an inbound source** (see below), NATS Key/Value and Object Store, JetStream push consumers, and Camunda 8 connectors (this is a fresh implementation for Operaton). For Kafka use the [Kafka connector](../kafka/), for RabbitMQ the [AMQP connector](../amqp/), for a JMS broker the [JMS connector](../jms/).

### Delivery semantics

| Side | Guarantee |
|---|---|
| Outbound, `AFTER_COMMIT` (default) | Queued by a transaction listener on `COMMITTED` and published by the plugin's own sender threads: nothing is published when the transaction rolls back, and the committing thread (a job executor thread, a REST request) returns at once. It never waits for the server and never holds the engine's database connection while the server is down (the engine fires `COMMITTED` before it closes the connection, so a publish inside the listener would). On a sender thread a **JetStream** publish returns when a stream stored the message and acknowledged it; it fails when no stream stores the subject, `stream` does not match, or the acknowledgement does not arrive within `timeoutMs`. A **core** publish returns when the server took the message (the connection is flushed); core NATS is **at-most-once** toward subscribers: without a subscriber the message is dropped, and no subscriber is acknowledged. The commit and the publish are not atomic: if the JVM dies in between, or the server is unreachable, the message is lost. The messages of one engine command are queued by one listener in the order they were published, and with the default of one sender thread they leave in commit order (`publisher.threads` above 1 gives up that order). The sender queue is bounded (`publisher.threads`, `publisher.queue-capacity`): a message that does not fit is reported at once. A failure is logged at ERROR and passed to the `DeliveryFailureHandler`. With `publisher.failure-mode: THROW`, a message that cannot be queued (queue full or sender closed) is also thrown to the caller of the engine command, although the process state is already committed; a publish that fails on a sender thread is only logged in both modes, because the command has completed by then. After a timeout the message may still have been stored: set `messageId` and the stream deduplicates a repeat within its duplicate window (default two minutes). A sender thread waits at most `timeoutMs` per publish (capped at 60000, default 5000; a first connection also waits up to `connection-timeout`, 5 s), there is one attempt and no retry loop. On shutdown the sender threads finish queued publishes for `publisher.shutdown-timeout` (10 s); messages still unsent after that are logged at ERROR with their subject (never the body) and each is passed to the failure handler (`onFailure`, "not sent: the engine shut down"), so a handler that writes an outbox can replay them. **On a plain engine, call `plugin.close()` after closing the engine** (a shutdown hook is enough): the sender threads are daemons, so a JVM that exits without it loses the queued messages without any log line. With Spring the starter closes the plugin after the engine. |
| Outbound, `IMMEDIATE` | Published synchronously inside the transaction; a failure fails the transaction; a rollback does not recall the message. |
| Request/reply | Core NATS request. Always sent immediately and **not recalled** when the engine transaction rolls back, and blocks the thread until the reply arrives or `timeoutMs` passes (default 30000, at most 300000). No subscriber on the subject fails at once (`NatsNoRespondersException`); no reply in time fails with `NatsReplyTimeoutException` (the request was sent and may still be processed). Every retry of the job (or retry-in-place of an inbound message) that runs the request **sends it again**: make the responder idempotent, and put the request behind `asyncBefore`. |
| Inbound | JetStream pull consumer with explicit acknowledgements, **at-least-once**. A message is acknowledged (and the server's confirmation awaited) only after the engine call succeeded, or after it was published to the dead-letter subject. A crash between the engine call and the acknowledgement, or an acknowledgement the server did not confirm, redelivers the message after `ack-wait`: make starts idempotent (business key) and correlation tolerant. |

**Why no core subscriptions inbound.** A core subscription is at-most-once: a message that arrives while the engine is down, restarting or failing the engine call is gone, and there is no acknowledgement to hold back. That cannot give the guarantee above, so inbound consumption is JetStream only. Put the subject into a stream (`nats stream add`) and consume it with a durable consumer.

## Installation

Plain engine or any JVM application (brings `io.nats:jnats` and `jackson-databind`):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.nats</groupId>
  <artifactId>nats-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin after the connect plugin, and close it after the engine:

```java
NatsConnectorPlugin nats = new NatsConnectorPlugin();
nats.setServers(Map.of("main", ServerConfig.builder("main").url("nats://localhost:4222").build()));
nats.setSubscriptions(List.of(NatsSubscription.builder("orders")
    .stream("ORDERS").durable("order-intake").filterSubject("orders.received")
    .startProcess("order-intake").businessKey("$.orderNumber")
    .deadLetterSubject("dlq.orders").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), nats));
// ... after the engine is closed: nats.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.nats</groupId>
  <artifactId>nats-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

The starter configures itself when `operaton.extensions.connector.nats.servers` is set, or when the application has an `io.nats.client.Options` bean (exactly one becomes the server `default`; several are named with `servers.<name>.options-bean`). It brings `operaton-engine-plugin-connect`, so `nats-publish` and `nats-request` work in BPMN without further setup, and it starts the consumers when the application context is complete, after the auto-deployment.

Shared engine / `bpm-platform.xml`: put `nats-connector` and its dependencies into the shared `lib/` and add `io.github.kthoms.operaton.connector.nats.NatsConnectorPlugin` as a process engine plugin. The platform's property mechanism only sets plain values, so the plugin offers a **shorthand for one server**: `urls` (comma-separated), `username`, `password`, `token`, `credentialsFile`, plus `deliveryFailureModeName` (`LOG`/`THROW`), `shutdownTimeoutMillis` and `autoStartConsumers`. Several servers, TLS and subscriptions need Java configuration (a subclass or a configurator that calls `setServers` / `setSubscriptions`). The Operaton Connect SPI keeps connectors in a JVM-wide registry: `nats-publish` and `nats-request` use the servers of the last plugin started in the JVM.

## Usage

### Publish: connector `nats-publish`

```xml
<serviceTask id="publish" name="Publish order status">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="subject">orders.status.accepted</operaton:inputParameter>
        <operaton:inputParameter name="jetStream">true</operaton:inputParameter>
        <operaton:inputParameter name="stream">ORDER_STATUS</operaton:inputParameter>
        <operaton:inputParameter name="messageId">${orderNumber}-ACCEPTED</operaton:inputParameter>
        <operaton:inputParameter name="body">${event}</operaton:inputParameter>
        <operaton:inputParameter name="headers">
          <operaton:map><operaton:entry key="Order-Status">ACCEPTED</operaton:entry></operaton:map>
        </operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>nats-publish</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

Parameters (the same for the delegate):

| Parameter | Meaning |
|---|---|
| `server` | server name; optional when there is one server or a default |
| `subject` | required: the subject to publish to; dot-separated tokens, no wildcards. **System subjects are rejected**: everything that starts with `$` (`$JS.API.*`, `$KV.*`, `$SYS.*`, ...) and `_INBOX.*`, so that a subject taken from process data cannot administer JetStream, write a key-value bucket or spoof a reply. There is no opt-in; give the engine's NATS user the permissions it needs and publish to a plain subject |
| `body` | text; bytes; a map, list or bean written as JSON (a Spin value as its JSON/XML text); default empty; at most 64 MiB, and at most the server's `max_payload` (default 1 MiB, checked when publishing) |
| `headers` | map of header name to text, number, boolean or a list of those (several values); names must not use the reserved `Nats-` prefix; at most 64 KiB in total. A value must be **printable ASCII** (the client library refuses everything else, and line breaks): a value that is not fails the task as a parameter error that names the header, never the value; percent-encode such text yourself (see below) |
| `jetStream` | `true` to publish with JetStream and wait for the stream's acknowledgement; default `false` (core NATS) |
| `stream` | JetStream only: the stream that must store the message |
| `messageId` | JetStream only: the `Nats-Msg-Id` the stream deduplicates on; printable ASCII |
| `timeoutMs` | wait for the acknowledgement (JetStream) or for the server to take the message (core); default 5000, 1 to 60000 |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |
| `processHeaders` | add the headers below, default **`false`** (the business key is not sent to every consumer unasked, and the sibling connectors do not send it) |
| `traceparent`, `tracestate` | W3C trace context; default: the process variables of the same names, when `traceparent` is valid |

Headers added with `processHeaders: true`: `Operaton-Process-Instance-Id`, `Operaton-Process-Definition-Id`, `Operaton-Business-Key`, `Operaton-Activity-Id`; `traceparent`/`tracestate` are added whenever a valid `traceparent` is given or set as a process variable (a `tracestate` variable that is not printable ASCII is not propagated, with a WARN). Explicit `headers` win.

**Header encoding.** The client library only accepts printable ASCII in a header value. The values the connector writes itself (the four `Operaton-*` headers and every `Dlt-*` header) are **percent-encoded** (RFC 3986): the UTF-8 bytes of every character outside printable ASCII, of `%`, of `+` and of leading and trailing spaces become `%XX`; a value without such characters is unchanged, so `Müller-1` is sent as `M%C3%BCller-1`. Any standard percent-decoder reads it back, `java.net.URLDecoder` included (`+` is escaped, so it is not turned into a space). Java consumers can use the public `io.github.kthoms.operaton.connector.nats.NatsHeaderCodec.decode(String)`. Inbound subscriptions decode these headers themselves, see the sources table. Encoded values are capped at 4096 characters (`Dlt-Reason` at 1024), cut after a whole character.

Output parameters: `deliveryMode`, `server`, `subject`, `jetStream`, `confirmed` (`true` for `IMMEDIATE`) and, once confirmed, for JetStream `stream`, `sequence`, `duplicate`.

**Failures.** Every failure of a send is a `NatsDeliveryException`: after the commit it goes to the failure handler (`LOG` or `THROW`), with `IMMEDIATE` and in `nats-request` it fails the task. The message in the incident names the kind of failure (for JetStream the error code), never the library's own text; the cause stays chained for the log.

A connector rejects an **unknown parameter** (a typo) with a `ConnectorRequestException`. The delegates read only the parameters they know from the local variables of the activity and **ignore every other variable**: a misspelled input parameter of a delegate task is silently not used, so check it in a test.

### Publish: delegate

`operaton:delegateExpression="${natsPublish}"` (a Spring bean from the starter, an expression bean registered by the plugin on plain engines) with the parameters above as input parameters of the service task. For `IMMEDIATE` the activity gets the local variables `natsConfirmed` and, for JetStream, `natsStream`, `natsSequence`, `natsDuplicate`.

### Request/reply: connector `nats-request`

Sends a core NATS request with a reply inbox created for the call, waits for the reply and returns it. Parameters: `server`, `subject`, `body`, `headers`, `processHeaders`, `traceparent`, `tracestate` as above, plus `timeoutMs` (default 30000, 1 to 300000), `replyFormat` (`TEXT` default: the reply must be valid UTF-8; `BYTES`) and `maxReplyBytes` (default 10485760: a larger reply body fails with a `NatsDeliveryException`).

```xml
<operaton:inputParameter name="subject">credit.check</operaton:inputParameter>
<operaton:inputParameter name="body">${creditRequest}</operaton:inputParameter>
<operaton:inputParameter name="timeoutMs">5000</operaton:inputParameter>
<operaton:outputParameter name="creditDecision">${replyBody}</operaton:outputParameter>
<!-- <operaton:connectorId>nats-request</operaton:connectorId> -->
```

Output parameters: `server`, `subject`, `replyBody`, `replyHeaders` (several values of a header joined with a comma), `replySubject`. The delegate `${natsRequest}` writes the local variables `natsReplyBody`, `natsReplyHeaders` and `natsReplySubject`.

### Consume: subscriptions

A subscription pulls a **durable consumer** of a stream and per message either starts a process (`start-process`) or correlates a message (`correlate-message`). The stream must exist (the connector never creates streams: retention and storage are the platform's decision). The consumer is created in the stream when it does not exist, with explicit acknowledgements, `ack-wait`, `max-deliver`, `filter-subject` and `deliver-from`; an existing consumer is updated in its updatable settings and the start **fails loudly** when the server refuses (for example a consumer of another kind under that name). With `bind: true` the consumer must exist and is used as it is. `concurrency` workers pull from the same consumer, as does every engine node that uses the same durable name, so a message is processed once per durable name. Pulling is one message at a time per worker.

Values come from **source expressions**:

| Source | Value |
|---|---|
| `body` | the whole body as text (valid UTF-8; larger than `max-body-bytes`, default 10 MiB, is poison) |
| `subject`, `stream` | the subject the message was published to, and its stream |
| `streamSequence`, `consumerSequence`, `deliveryCount`, `redelivered`, `timestamp` | sequence in the stream, sequence of this delivery, delivery attempt (1 for the first), flag, time stored in epoch milliseconds |
| `messageId` | the `Nats-Msg-Id` header |
| `header:<name>` | message header as text; the headers the connector writes encoded (names starting with `Operaton-` or `Dlt-`) are **percent-decoded automatically**, so a business key published by this connector with `processHeaders` reads back exactly; a malformed value there makes the message poison. **Interop:** a header with such a name written by another system is decoded too, so a value that happens to contain a valid `%XX` escape (`a%20b`) is silently read as `a b`: use `header-raw:` for headers that other systems write |
| `header-decoded:<name>` | the header percent-decoded, whatever its name (for a header another system encoded the same way) |
| `header-raw:<name>` | the header exactly as sent, also `Operaton-*` and `Dlt-*` |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON body: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional for **variables**; a missing required value makes the message poison. Business key, correlation keys (the target must have equal variables) and variables are mapped this way. A correlation key without a value, **and a configured business key without a value on `correlate-message`** (optional or not), make the message poison: a missing key never widens the correlation. Without `variables`, the whole body is set as `payload`.

**`correlate-message` reaches waiting instances only.** The correlation never starts a process: when no instance waits for the message name (and the business key and correlation keys) the engine call fails and the message is handled like any engine failure (retried in place with back-off, then poison), even if a message start event with the same name is deployed. The engine's own correlation would otherwise fall back to that start event and start a new instance. This uses the engine's `MessageCorrelationBuilderImpl#executionsOnly()` (not public API; present in Operaton 2.0, 2.1 and 2.2, each covered by the build). A consumer whose engine cannot provide it refuses to start (`IllegalStateException`) instead of failing every message. A test deploys a message start event and a catch event with the same message name and asserts that a message without a waiting instance starts nothing and that a message with one continues it.

Failure handling:

- A message that is not valid UTF-8, not valid JSON where a path needs it, too large, or lacks a required value is **poison**.
- An **engine failure** (no process waits for the message, the process throws, optimistic locking) leaves the message unacknowledged and is retried in place with exponential back-off (`initial-backoff` x `backoff-multiplier`, up to `max-backoff`), up to `max-attempts` (default 5); then it is poison. While it waits, the consumer sends *in progress* signals every third of `ack-wait`, so the server does not redeliver the message meanwhile (a test uses an `ack-wait` of one second and a retry that lasts several seconds and asserts zero redeliveries).
- **Poison** with `on-poison: dead-letter` (default): the `deadLetterSubject` must not be a system subject (`$...`, `_INBOX...`). A copy with the headers `Dlt-Reason`, `Dlt-Subscription`, `Dlt-Original-Subject`, `Dlt-Original-Stream` and `Dlt-Original-Sequence` (and the original headers) is published with JetStream to `dead-letter-subject`, then the original is acknowledged. The copy is checked against the connection's `max_payload` before it is published: when it is too large, the copied original headers are dropped, then the `Dlt-*` values are shortened to 128 characters; when even that does not fit (the body alone is too large), the message is **terminated** with an ERROR log (stream and sequence, no payload) instead of being negatively acknowledged forever. The `Nats-Msg-Id` of the copy is `dlt-<subscription name, at most 64 characters>-<stream>-<sequence>` (a cut name gets a hash suffix) and is part of the size check. A copy that the dead-letter stream refuses because of its own `max_msg_size` (decided by the JetStream error code) goes through the same steps, then the message is terminated with an ERROR log. Every shrinking is marked with the header `Dlt-Truncated` (`headers`: the copied original headers were dropped; `values`: a `Dlt-*` value or the `Dlt-Encoded-Headers` list was cut, always at a whole name) and logged at WARN. A copied original header value that the client library would refuse is percent-encoded and its name is listed in `Dlt-Encoded-Headers` (comma-separated; the header is absent when no copy was encoded). The subject is **required** (there is no safe default: a stream must store it); the start fails when no stream stores it (a transient 5xx of the JetStream API at that check is logged at WARN and passes like an unreachable server), and when the consumer's filter matches it (a dead letter would be consumed again). If the dead-letter publish fails, the original is **negatively acknowledged** and redelivered, never dropped, and the worker goes on. The copy carries a `Nats-Msg-Id` derived from subscription, stream and sequence, so a crash between copy and acknowledgement does not duplicate it within the duplicate window. `on-poison: terminate` ends the message for this consumer (the server never redelivers it; it stays in the stream until retention removes it). `on-poison: reject` negatively acknowledges with a delay, so the server redelivers up to the consumer's `max-deliver`; with the default `max-deliver: -1` it redelivers forever.
- **Unexpected errors** (not an engine failure, not a decoding problem) negatively acknowledge the message; once the server's delivery count reaches `max-attempts` it is poison. Lost acknowledgements count as deliveries too. A message without JetStream metadata has an **unknown** delivery count: it is logged at WARN (never the payload) and is not judged poison by its count.
- **`max-deliver` must not be lower than `max-attempts`** (unless it is `-1`, with `on-poison: reject`, or with `bind: true`): the server would stop redelivering before the message is judged poison and the message would be stranded, neither acknowledged nor dead-lettered. The subscription is rejected at the start with a message naming both settings.
- **Shutdown** finishes the message in progress and acknowledges it; a message pulled but not started is negatively acknowledged.
- **Connection loss**: the client reconnects by itself (unlimited attempts); a worker whose consumer was lost or deleted recreates it after `recovery-interval`. Messages not acknowledged are redelivered. Tests force a reconnect and delete the consumer of a running subscription and assert the processing resumes.
- **Server unreachable at start**: does not fail the start (the application starts, workers retry every `recovery-interval`, WARN in the log). Failures that retrying does not fix fail the start loudly: rejected credentials, an unknown stream, a bound consumer that does not exist or whose filter matches the dead-letter subject, a refused consumer configuration; a worker that hits one later stops and is logged at ERROR.

### Incident messages

Exception messages that can reach an incident (stored in the engine database, shown in Cockpit) name the parameter and the limit, never the value of a parameter, the body of a message or a library's parse message; the cause stays chained. The same holds for the cause chain and the printed stack trace: no cause of such an exception carries a parameter value or the library's text (a parse error, a URL with a password). Delivery failures name the subject, which is routing information and often built from process data: do not put secrets into subjects. A test feeds a marker value through every message-building site.

### String variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the transaction when it ends and the redelivery or job retry repeats the call. The connector therefore stores every text longer than `string-variable-limit` (default `2000`, allowed `1` to `4000`; `0`, a negative value or `4001` stops the engine start with an explanation) as an object value in the JSON data format, which reads back as the same `String` in expressions and delegates. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`). On a database other than Oracle you may raise the limit up to 4000. Plugin setter `setStringVariableLimit` (plain value, so it also works as a property in `bpm-platform.xml`), starter property `string-variable-limit`.

- **Inbound subscriptions**: every variable a subscription maps from a message (body, `$.json.path`, `header:<name>`, `subject`, ...) passes through this conversion, so a long message **is never refused for its length**: the process starts or the message correlates with the JSON object value. Without a JSON serializer in the engine the message is poison with the reason `variable '<name>' cannot be stored: ...`, and `on-poison` decides at once (the engine is not called): `dead-letter` publishes it to the dead-letter subject and acknowledges the original; `terminate` ends it for this consumer, it is **lost** to the process (it stays in the stream until retention removes it); `reject` negatively acknowledges it, so the server **redelivers** it up to `max-deliver` (every delivery fails the same way; with `max-deliver: -1` forever). Short messages are unaffected. At start the plugin logs one WARN when subscriptions exist and the engine has no JSON serializer.
- **Correlation keys**: `processInstanceVariableEquals` (the `correlation-keys` of a `correlate-message` subscription) never matches a variable that was stored as a JSON object value, that is a text converted because it was longer than the limit. Keep correlation keys short (an id), below the limit.
- **The delegate `${natsRequest}`** converts `natsReplyBody` (with `replyFormat` `BYTES` the body is a byte array, not a string, and nothing is converted) and `natsReplySubject`. The length of a reply is not known before the request is sent, and a failure to store it afterwards would make every job retry send the request again, so the delegate **refuses before the send**, naming the cause (the responder sees no request), when the engine has no JSON serializer, `replyFormat` is `TEXT` and `maxReplyBytes` (default 10485760) is larger than the limit. Remedies: add Spin JSON, use `replyFormat` `BYTES`, or set `maxReplyBytes` to at most the limit (a larger reply then fails with a `NatsDeliveryException`; the server's own `max_payload` is 1 MB by default). `${natsPublish}` writes `natsStream`, the name of the stream that stored the message (at most 255 characters, `JSMaxNameLen` in [nats-server](https://github.com/nats-io/nats-server/blob/main/server/jetstream_api.go)): with a limit below 255 the name is stored as a JSON object value, and a JetStream publish with `deliveryMode=IMMEDIATE` is refused before the call when the engine has no JSON serializer, because storing the name after the stream accepted the message would otherwise make every retry publish it again.
- **Reading the reply**: an output parameter `${natsReplyBody}` unwraps the value to a plain `String` and so loses the conversion. Either leave the service task without `operaton:inputOutput` (the process variables are then the parameters, and `natsReplyBody` stays a process variable that holds the stored value) or map JSON replies through Spin: `<operaton:outputParameter name="decision">${S(natsReplyBody)}</operaton:outputParameter>`.
- **The connectors `nats-request` and `nats-publish`** cannot do this conversion: an output mapping such as `${replyBody}` unwraps the value to a plain `String` whatever the connector returns. Map JSON replies through Spin, `<operaton:outputParameter name="decision">${S(replyBody)}</operaton:outputParameter>` (a JSON variable without a length limit), use `replyFormat` `BYTES`, or use the delegate for replies that are not JSON.

## Configuration

Properties of the Spring Boot starter, prefix `operaton.extensions.connector.nats`:

| Property | Type | Default | Meaning |
|---|---|---|---|
| `default-server` | string | the only server | server used when a task or subscription names none |
| `string-variable-limit` | int | `2000` | Longest text a connector stores as a string variable (the reply of the request delegate, the variables a subscription maps); longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. See [String variable limit](#string-variable-limit). |
| `servers.<name>.urls` | list | | server URLs (`nats://`, `tls://`); several for a cluster. `opentls://` (TLS that trusts every certificate) is **rejected** unless `allow-insecure-tls` is set |
| `servers.<name>.allow-insecure-tls` | boolean | `false` | accept `opentls://` URLs: no verification of the server certificate or host name, a man-in-the-middle reads and changes everything including credentials; only for a throw-away test server |
| `servers.<name>.username`, `.password` | string | | user and password (never logged) |
| `servers.<name>.token` | string | | authentication token (never logged) |
| `servers.<name>.credentials-file` | path | | `.creds` file (JWT and NKey seed) |
| `servers.<name>.ca-certificate` | path | JVM trust store | PEM file with the CA(s) that sign the server certificate; host name verified |
| `servers.<name>.trust-store`, `.trust-store-password` | path, string | JVM trust store | trust store (not with `ca-certificate`) |
| `servers.<name>.key-store`, `.key-store-password` | path, string | none | client certificate for mutual TLS |
| `servers.<name>.store-type` | string | `PKCS12` | type of the store files |
| `servers.<name>.connection-timeout` | duration | `5s` | connection handshake timeout |
| `servers.<name>.recovery-interval` | duration | `5s` | pause before a consumer reopens a lost consumer |
| `servers.<name>.options-bean` | string | | name of an `io.nats.client.Options` bean used instead of the settings above; **not combined** with urls, credentials or TLS settings of the same server: setting both fails the start (nothing is dropped silently) |
| `publisher.failure-mode` | `LOG`, `THROW` | `LOG` | `LOG` or `THROW`: for an after-commit message that cannot be queued (queue full) `THROW` also throws to the caller of the committed command; a failed publish is logged in both |
| `publisher.threads` | int | `1` | sender threads of `AFTER_COMMIT` messages, 1-256. With 1 the messages leave in commit order, as the synchronous 0.1.x publish did; more than 1 gives up that order |
| `publisher.queue-capacity` | int | `1000` | messages that may wait for a sender thread, 1-1000000 |
| `publisher.shutdown-timeout` | duration | `10s` | wait for queued and running `AFTER_COMMIT` publishes on close, at most 5 minutes |
| `consumer.shutdown-timeout` | duration | `15s` | wait for messages in progress when stopping; must be positive (`0` and negative values fail the start) |
| `subscriptions[n].name` | string | | required: unique name |
| `.server` | string | default server | server to consume from |
| `.stream`, `.durable` | string | | required: stream and durable consumer name (letters, digits, `_`, `-`) |
| `.filter-subject` | string | | required unless `bind`: subject filter, `*` and `>` allowed |
| `.bind` | boolean | `false` | use the existing consumer as it is |
| `.deliver-from` | `ALL`, `NEW`, `LAST` | `ALL` | where a new consumer starts |
| `.ack-wait` | duration | `30s` | server wait for an acknowledgement before redelivery |
| `.max-deliver` | long | `-1` | the consumer's delivery limit (-1 unlimited) |
| `.action` | `START_PROCESS`, `CORRELATE_MESSAGE` | | required |
| `.process-definition-key` / `.message-name` | string | | required for the respective action |
| `.tenant-id` | string | | tenant of the definition or message |
| `.business-key` | source | | business key |
| `.correlation-keys` | map | | variable name to source (correlate only) |
| `.variables` | map | `payload: body` | variable name to source |
| `.value-format` | `JSON`, `TEXT` | `JSON` | `TEXT` allows no JSON paths |
| `.concurrency` | int | `1` | workers pulling the consumer |
| `.on-poison` | `DEAD_LETTER`, `TERMINATE`, `REJECT` | `DEAD_LETTER` | see above |
| `.dead-letter-subject` | string | | required for `DEAD_LETTER` |
| `.max-attempts` | int | `5` | engine attempts before a message is poison |
| `.max-body-bytes` | long | `10485760` | largest body; larger is poison |
| `.initial-backoff`, `.max-backoff` | duration | `1s`, `30s` | retry pause range |
| `.backoff-multiplier` | double | `2.0` | at least 1; NaN and infinity are rejected |

Without the starter, the same settings are the `ServerConfig` and `NatsSubscription` builders and the plugin setters (`setServers`, `setDefaultServer`, `setStringVariableLimit`, `setDeliveryFailureMode`, `setAfterCommitThreads`, `setAfterCommitQueueCapacity`, `setAfterCommitShutdownTimeoutMillis`, `setSubscriptions`, `setShutdownTimeoutMillis`, `setAutoStartConsumers`, `setRegisterDelegateBean`, and the one-server shorthand). Numeric limits reject negatives, zero where meaningless, NaN and infinity. `ServerConfig.Builder.allowInsecureTls(boolean)` is the Java form of `allow-insecure-tls`; `setShutdownTimeoutMillis` rejects `0` and negative values.

**Locking.** The plugin never holds a lock while consumers start or stop. `getServers()` is lock-free once the servers exist, so publishes from a job thread or from an inbound handler keep working while consumers connect (which can take a while against an unreachable server) and while `close()` waits for the messages in progress. `startConsumers` called twice (or while a start is still running) fails with `IllegalStateException`; a `stopConsumers()` or `close()` during a start ends it early and the remaining consumers are not started, but the stop still waits until the connection handshake of the consumer being started finishes or times out (`servers.<name>.connection-timeout`, 5 s): start and stop of one consumer share a monitor. After `close()` the plugin refuses further use (`getServers()` throws "closed").

## Upgrading from 0.1.x

- **`AFTER_COMMIT` publishes are asynchronous.** The `COMMITTED` listener only queues the message; one sender thread publishes it (`publisher.threads`, default 1, keeps the commit order). The engine call no longer waits for the server and no longer holds a database connection while it is down.
- **`failure-mode: THROW` changed meaning.** It throws to the caller only when a message cannot be queued (queue full or sender closed). All messages of one command are queued and every rejection is reported to the failure handler before the first failure is thrown (the others suppressed). A publish that fails later is only logged.
- **`DeliveryFailureHandler.onFailure` runs on a sender thread** (and for messages abandoned at shutdown), not on the committing thread; an exception thrown there is logged and does not reach the engine. `onRejected` (default: `onFailure`) runs on the committing thread. The public constructor `NatsPublisher(server, handler)` was replaced by `NatsPublisher(server, handler, dispatcher)`; `NatsServers(configs, default, handler)` and `NatsServer(config, handler)` still work and bring sender threads of their own (defaults), `NatsServers(..., dispatcher)` takes configured ones and closes them with itself.
- **A closed plugin refuses use.** `getServers()`, `getPublishDelegate()` and `getRequestDelegate()` throw `IllegalStateException` after `close()`, and a server or publisher handle handed out earlier fails a later publish in the command with `IllegalStateException` (\"closed\"), before the transaction commits. Close the plugin after the engine so that queued messages are drained (`publisher.shutdown-timeout`).
- **Spin JSON and the `string-variable-limit`.** Without Spin JSON in the engine a text longer than the limit (default 2000) cannot be stored, which 0.1.x did not check (it stored strings up to the width of the database column, 4000 on every database except Oracle). On a database other than Oracle, set `string-variable-limit` to `4000` to keep the old behaviour without Spin; the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer.

## Compatibility

| Operaton | Verified |
|---|---|
| 2.2 | yes |
| 2.1 | yes |
| 2.0 | yes |

The table is generated from `extension.yml`; each minor is built and tested against a real engine and a real NATS server in CI. NATS server tested: `nats:2.12` with JetStream; client library `jnats` 2.27.0.

## Example

[`example/`](example/): order intake from the JetStream stream `ORDERS`; the process asks a credit service over request/reply and publishes the status to the stream `ORDER_STATUS` after the commit. Run it from `connectors/nats` with `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip` and `./mvnw -pl example spring-boot:run`; test it with `./mvnw verify` (Docker required). See [example/README.md](example/README.md).

## Development

Build and test (Docker is needed for Testcontainers; on Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`):

```bash
cd connectors/nats   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl nats-connector -am verify -Doperaton.version=2.1.6   # one Operaton version
```

Modules: `nats-connector` (the plugin, connectors, delegates, publisher, consumer), `nats-connector-spring-boot-starter` (auto-configuration, no logic), `example`. Tests run an embedded engine (H2) against a real `nats:2.12.15-alpine` started with `-js` (plus servers with user/password and with TLS, mutual TLS), never against mocks of the client.

Design decisions and best guesses:

- Shape mirrors the [JMS connector](../jms/): named servers, `nats-publish` / `nats-request` connectors and `natsPublish` / `natsRequest` delegates, subscriptions with source expressions, dead-lettering, back-off.
- One shared, self-reconnecting `Connection` per named server (a NATS connection is thread-safe and multiplexed), unlike JMS where each consumer has its own.
- Pull consumers via `ConsumerContext.next`, one message per pull, for simple, ordered, bounded processing; throughput per worker is limited by the pull round trip, scale with `concurrency`.
- Publish to a subject no stream stores fails (JetStream) or is dropped (core): the connector does not verify subjects at publish time.
- Success of an acknowledgement is confirmed with `ackSync`; if it is not confirmed the message is redelivered (documented at-least-once).
- Inbound decodes bodies as UTF-8 text only; binary payloads are poison.
- The only ported code is `internal/LongText.java` (CIB seven, Apache-2.0, via the AI LLM connector of this repository, see `NOTICE`): text over the `string-variable-limit` becomes a JSON object value; the rest is ideas only. Dependencies: `io.nats:jnats` (Apache-2.0) with `org.bouncycastle:bcprov-lts8on` (Bouncy Castle licence, MIT style) and `org.jspecify:jspecify` (Apache-2.0).
