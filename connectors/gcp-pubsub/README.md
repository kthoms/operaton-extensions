# Google Cloud Pub/Sub connector

Publish to Google Cloud Pub/Sub topics from BPMN after the engine transaction commits, and start processes or correlate messages from pull subscriptions.

## When to use

- A process must **publish an event to a Pub/Sub topic** (with attributes and an optional ordering key), and the message must only exist if the process state it announces was committed.
- Pub/Sub messages must **start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the message data (JSON), attributes or metadata. The message is acknowledged only after the engine call succeeded; a failed call is negatively acknowledged, so Pub/Sub redelivers it and, with a dead-letter policy on the subscription, moves it to a dead-letter topic.

Not for: exactly-once end to end (delivery is at-least-once, see below; use a transactional outbox when a lost message is not acceptable), push subscriptions, BigQuery or Cloud Storage subscriptions, binary payloads (message data is read and written as UTF-8 text), and Camunda 8 connectors (this is a fresh implementation for Operaton).

### Delivery semantics

| Side | Guarantee |
|---|---|
| Outbound, `AFTER_COMMIT` (default) | The publish is started by a transaction listener on `COMMITTED`: nothing is published when the transaction rolls back. The message is validated (size and attribute limits) and the topic name is resolved while the task runs, so a bad message fails the task and rolls back. The listener runs while the engine still holds its database connection and the job thread, so it never waits for Pub/Sub: the message is handed to the Pub/Sub client, and its outcome is reported on a client thread: up to `publish-timeout` later for a message without an ordering key, and for a message with one after the outcomes of all messages ahead of it on the same key (at most messages ahead + 1 times `publish-timeout` plus 2 seconds, the margin after which a publish that never completed is given up). The commit and the publish are not atomic: if the JVM dies in between, or Pub/Sub is unreachable for longer than `publish-timeout`, the message is lost. The failure is logged at ERROR (topic and status code, never the payload) and passed to the `DeliveryFailureHandler`, which must not block; it cannot reach the caller of the engine command, which has returned. There is no result (the message id is not known yet). |
| Outbound, `IMMEDIATE` | Published synchronously inside the transaction; `messageId` is available; a failure fails the task; a rollback does not recall the message. |
| Ordering keys | Messages with the same `orderingKey` published through the same connection are delivered in the order their publish calls were made, if the subscription has message ordering enabled. The connector hands them to Pub/Sub one at a time per key (the next when the previous completed), so a publish with a key costs a round trip per key at a time. At most `max-queued-messages-per-key` (default 1000) messages wait per key and connection; a message that finds the queue full fails at once (`IMMEDIATE`: the task fails; `AFTER_COMMIT`: the `DeliveryFailureHandler`). The `DeliveryFailureHandler` runs before the next message of the key is published, so a slow handler delays the whole key: hand slow work to another thread. A `sendNow` that times out while it still waits behind others is withdrawn and never published. If a publish with an ordering key fails, the client library would refuse every later message with that key; the connector resumes the key right after the failure, so the next message is published normally, and the failed message is not retried. **That is a gap, not a guarantee:** a failed `IMMEDIATE` publish fails the engine job, and the engine's retry publishes the message again after the messages that went out behind it, so after a failure the order of that key may be broken and a message may arrive twice (also when the call timed out but the message was delivered). When the connection is closed, every message still waiting for its key fails with "connection closed before the message was sent" (logged at ERROR, and passed to the `DeliveryFailureHandler` for `AFTER_COMMIT`). **A publish that never completes.** The client library bounds a publish by `publish-timeout`; if its future stays incomplete beyond `publish-timeout` plus 2 seconds anyway, the connector gives up on it: the message fails with "no answer from Pub/Sub within N ms" (`IMMEDIATE`: the task fails; `AFTER_COMMIT`: the `DeliveryFailureHandler`), the messages waiting behind it on the key fail with "not sent: an earlier message of the ordering key got no answer" (never published out of order), the stuck publisher is shut down (its shutdown thread may stay blocked as long as the library holds the message) and the key is released: the next message with that key is published on a new publisher. The stuck message may still be delivered later (logged at WARN when it completes). A message without an ordering key is only failed. Publish with ordering keys through a regional endpoint (`endpoint: europe-west1-pubsub.googleapis.com:443`) when the guarantee must hold across publishers. |
| Inbound | At-least-once. A message is acknowledged only after the engine call succeeded (or it was dead-lettered or dropped as poison). A crash between the engine call and the acknowledgement, an acknowledgement that Pub/Sub does not apply, or an engine call that outlasts `max-ack-extension` processes the message again: make starts idempotent (business key) and correlation tolerant. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.gcp-pubsub</groupId>
  <artifactId>gcp-pubsub-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

Register the plugin with the connect plugin, then close it after the engine:

```java
GcpConnectionConfig gcp = new GcpConnectionConfig();
gcp.setProjectId("my-project");                       // credentials: Application Default Credentials
GcpPubSubConnectorPlugin plugin = new GcpPubSubConnectorPlugin();
plugin.setConnections(Map.of("gcp", gcp));
plugin.setSubscriptions(List.of(InboundSubscription.builder("orders")
    .subscription("order-placed-engine").startProcess("order-process").businessKey("$.orderId").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin));
// ... after the engine is closed: plugin.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.gcp-pubsub</groupId>
  <artifactId>gcp-pubsub-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

and configure at least one connection under `operaton.extensions.connector.gcp-pubsub.connections` (the application refuses to start without one; `enabled: false` switches the integration off). The starter brings `operaton-engine-plugin-connect`, which the Operaton starter registers, so the connector works in BPMN without further setup.

Shared engine: put `gcp-pubsub-connector` and its dependencies (`google-cloud-pubsub` and its gRPC and Protobuf libraries) into the shared `lib/`. The plugin's connections and subscriptions are objects, and the engine's `bpm-platform.xml` converts plugin properties only to `int`, `long`, `float` and `boolean`, so they cannot be set there: add a small subclass of `GcpPubSubConnectorPlugin` whose constructor calls `setConnections` and `setSubscriptions`, and name that class in `bpm-platform.xml`. The connector finds its connections through the plugin of the engine that runs the task, so several engines in one JVM work.

The Google client brings its own gRPC, Protobuf and Guava versions; in an application server that provides other versions, use the isolation of the server's module system or the shaded `google-cloud-pubsub` setup of your deployment.

### Upgrading from 0.1.x

- **Spin JSON and the `string-variable-limit`.** Without Spin JSON in the engine a text longer than the limit (default 2000) cannot be stored, which 0.1.x did not check: it stored strings up to the width of the database column, 4000 characters on every database except Oracle, where more than 2000 failed the transaction. A message that maps such a text to a variable is poison (dead-lettered or dropped). An `IMMEDIATE` publish with a limit below 64 is refused before the call on an engine without Spin (the message id is stored through the same conversion). On a database other than Oracle, set `string-variable-limit` to `4000` to keep the old behaviour without Spin; the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer. The public `create(...)` of the consumers and the constructors of the handlers keep their signatures (they use the default limit and no engine configuration, so a longer text is poison); the overloads with the limit and the engine configuration are the ones the plugin uses.

## Usage

### Publish: connector `pubsub-publish`

```xml
<serviceTask id="notify" name="Publish order event">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="topic">order-events</operaton:inputParameter>
        <operaton:inputParameter name="message">${event}</operaton:inputParameter>
        <operaton:inputParameter name="orderingKey">${customer}</operaton:inputParameter>
        <operaton:inputParameter name="attributes">
          <operaton:map><operaton:entry key="status">confirmed</operaton:entry></operaton:map>
        </operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>pubsub-publish</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| Parameter | Meaning |
|---|---|
| `connection` | name of the Google Cloud connection; default: the default connection |
| `topic` | required: a topic name (in the connection's project) or `projects/<project>/topics/<topic>` |
| `message` | required: text; a map, list or bean is written as JSON, a Spin value as its JSON/XML text; at most 9,000,000 bytes (larger fails, never truncates) |
| `attributes` | map of name to value, values are sent as text; at most 100 including the process attributes, names up to 256 bytes (not starting with `goog`), values up to 1,024 bytes |
| `orderingKey` | optional, up to 1,024 bytes |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |
| `processAttributes` | add the attributes below, default `true` |

Attributes added by default: `operaton-process-instance-id`, `operaton-process-definition-id`, `operaton-business-key`, `operaton-activity-id`. Explicit `attributes` win. Unknown parameters fail the connector call.

Output parameters of the connector: `deliveryMode`, `topic` (the full name) and, for `IMMEDIATE`, `messageId`.

### Delegate

`operaton:delegateExpression="${pubsubPublish}"` (Spring bean from the starter, expression bean registered by the plugin on plain engines), or `operaton:class` with `PubSubPublishDelegate` (it finds the connections through the engine). The parameters are the same, given as input parameters of the service task; the delegate reads only the parameters it knows and ignores other local variables of the task (the connector, in contrast, rejects unknown parameters). For `IMMEDIATE` it sets the process variable `<prefix>MessageId`; the prefix is the parameter `resultPrefix`, default `pubsub`.

### Consume: subscriptions

A subscription pulls one existing Pub/Sub subscription (it must exist; the start fails otherwise) and per message either starts a process (`start-process`) or correlates a message (`correlate-message`: only to a waiting instance; when none waits the message is nacked and never starts a process through a message start event of the same name; to start a process from a message use `start-process`. This uses the engine's non-public `MessageCorrelationBuilderImpl#executionsOnly()` present in 2.0, 2.1 and 2.2, and the consumer refuses to start on an engine without it). Values come from **source expressions**:

| Source | Value |
|---|---|
| `body` | the message data as UTF-8 text |
| `messageId`, `subscription` | the Pub/Sub message id, the full subscription name |
| `publishTime` | the time Pub/Sub accepted the message, epoch milliseconds |
| `orderingKey` | the ordering key (absent for unordered messages, so use `orderingKey?`) |
| `attribute:<name>` | a message attribute as text |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON body: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional: the value is then absent. A required source without a value makes the message poison. **A configured business key and every correlation key must have a value**: an optional (`?`) source that yields nothing there is poison as well, because starting or correlating without the key would widen the match. Without `variables`, the whole body is set as `payload`.

Failure handling:

- A message whose data is not UTF-8 or JSON where JSON is needed, or that lacks a required value, is **poison**. `on-poison: drop` (default without a dead-letter topic) logs it at ERROR (message id and reason, never the payload) and acknowledges it, so it is lost. `on-poison: dead-letter` (default with `dead-letter-topic`) publishes the original data and attributes plus `x-dlq-reason`, `x-dlq-subscription` and `x-dlq-message-id` to the dead-letter topic and then acknowledges it. The copy obeys the Pub/Sub publish limits (100 attributes, keys up to 256 bytes, values up to 1,024 bytes, 10 MB): room is reserved for the three `x-dlq-*` attributes, so at most 97 original attributes are copied (96 plus the marker below when some do not fit), the reason is cut to 1,024 bytes, and when original attributes are dropped or values shortened the copy carries `x-dlq-truncated` (`dropped=<n>,shortened=<m>`; attributes starting with `goog` are client metadata and are never copied). **A failed dead-letter publish** (topic deleted, permission denied, a schema or any other rejection by the topic, timeout) negatively acknowledges the original: it comes back, and the failure is logged at ERROR with the status code, the exception class and the stack trace. The redelivery is bounded only by the subscription's own retry and dead-letter policy, so fix the topic; the messages are still on the subscription. The one case that is **acknowledged and lost** is a copy that exceeds the 10 MB message limit even after the `x-dlq-*` attributes are added (it can never be published, and a retry would loop); it is logged at ERROR with the full subscription name, the message id and the publish time (never the payload). To be able to recover such messages, and the ones dropped with `on-poison: drop`, enable **`retain-acked-messages`** on the subscription and `seek` it to the logged publish time. A dead-letter topic with a **schema** is refused when the consumer starts (poison messages do not conform to one). `on-poison: nack` negatively acknowledges it. A JSON parse error names only the exception class and the line and column, never the text of the payload, which may hold secrets. The dead-letter topic must exist, and it must not be the topic of the consumed subscription (that would feed the dead letters back into the consumer): both are checked at start.
- An **engine failure** (no process waits for the message, the process throws, optimistic locking) negatively acknowledges the message. Pub/Sub redelivers it according to the **retry policy of the subscription** (minimum and maximum backoff, set on the subscription in Google Cloud; without a retry policy it is redelivered immediately) until it succeeds. To bound the retries, configure a **dead-letter policy on the subscription** (`maxDeliveryAttempts`, 5 to 100): Pub/Sub then moves the message to that dead-letter topic. Without it a message that always fails is redelivered forever. Engine failures are logged at WARN with the message id and the exception class, and the stack trace is attached; its first line carries the exception's own message (for example the message name of a failed correlation), which the engine, not this connector, writes.
- **Acknowledgement deadline.** The client extends the deadline of a message in progress up to `max-ack-extension` (default 10 minutes, 10 seconds to 1 hour). An engine call that takes longer is redelivered and runs twice.
- **Ordering.** On a subscription with message ordering enabled, messages with the same ordering key are handled one after the other in publish order, also with `concurrency > 1`; a nacked message blocks later messages of its key until it is redelivered.
- **Concurrency and flow control.** `concurrency` handler threads (the connector's own executor, never a shared client thread) handle messages; at most `max-outstanding-messages` unacknowledged messages are held, the subscriber pauses pulling beyond that.
- **Shutdown** stops pulling; messages received but not yet handled are negatively acknowledged, the message in progress finishes (up to `shutdown-timeout`).
- A subscriber that stops on an unrecoverable error is logged at ERROR and reported by `PubSubProcessConsumer#failures()`.

### Long texts and the string variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the engine call when the transaction ends, so a long message would fail the process start or the correlation, and the message would be retried without end. Every text that a subscription maps to a variable (the whole `body`, a scalar or an object of a JSON path, a message attribute) and that is longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start; on a database other than Oracle you may raise it to 4000) is stored as an object value in the JSON data format, which reads back as the same `String` in expressions and delegates (`${payload}`, `execution.getVariable("payload")`). The message is never refused for its length. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`; the Spring Boot starter of Operaton registers the plugin when both are on the class path); without it the message is poison, so it is published to the dead-letter topic (`on-poison: dead-letter`) or dropped (`drop`), with the reason (`variable 'x' cannot be stored: Cannot store a text of N characters ...`); retrying cannot help, so it is never retried, and the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer. On a database other than Oracle, set `string-variable-limit` to `4000` to keep storing texts up to 4000 characters without Spin. A text up to the limit stays a plain string variable. A converted text reads back as a `String` for the process either way. **Correlation keys:** `processInstanceVariableEquals` (the `correlation-keys` of a `correlate-message` subscription) never matches a variable that was stored as a JSON object value, that is a text converted because it was longer than the limit. Keep correlation keys short (an id), below the limit. **Outbound:** an `IMMEDIATE` publish returns a message id: the delegate (`pubsubPublish`) passes it through the same conversion, and a publish with a limit below 64 on an engine without a JSON serializer is refused before the call (a published message cannot be recalled, and a failure to store its id would make every job retry publish it again; the bound of 64 is an assumption, the Pub/Sub API reference states no maximum). The connector writes the id as it is. **Connectors** cannot convert: an output mapping such as `${messageId}` unwraps the value to a plain `String`; the ids are short, and a text that would be JSON can be mapped through Spin, `${S(x)}`, a JSON variable without a length limit.

## Configuration

Spring Boot properties `operaton.extensions.connector.gcp-pubsub.*` (the plugin's setters have the same names in camel case, see `GcpPubSubConnectorPlugin`):

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | switches the starter off |
| `default-connection` | | connection used when a call names none; optional with exactly one connection |
| `string-variable-limit` | `2000` | Longest text a message or a delegate result stores as a string variable; longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit` (refused once the registry exists); with a `GcpConnectionRegistry` passed to the plugin, the fourth constructor argument. See [Long texts](#long-texts-and-the-string-variable-limit). |
| `connections.<name>.project-id` | project of the environment | project for short topic and subscription names |
| `connections.<name>.credentials-file` | | path of a service-account JSON key (other credential types, such as `authorized_user` or `external_account` files, are rejected); without it: the Application Default Credentials (`GOOGLE_APPLICATION_CREDENTIALS`, gcloud login, workload identity, metadata server). Never accepted per call, never logged |
| `connections.<name>.emulator-host` | | `host:port` of a Pub/Sub emulator: plain-text channel without credentials (not with `credentials-file` or `endpoint`); only for local development and tests |
| `connections.<name>.allow-insecure-http` | `false` | Allows an `emulator-host` that is not a loopback address; the emulator channel is plain text. Without it, only `localhost`, `127.x.x.x`, `::1` and `0:0:0:0:0:0:0:1` are accepted, so the messages do not travel in clear text; with it a warning is logged at startup. Upgrading from earlier versions: a plain `emulator-host` to a non-loopback host (for example a Docker service name such as `pubsub:8085`) is now refused at startup; set `allow-insecure-http=true` for it, or use `https`. |
| `connections.<name>.endpoint` | `pubsub.googleapis.com:443` | `host:port` of another service endpoint, for example a regional one |
| `connections.<name>.publish-timeout` | `30s` | longest a publish may take, retries included; at least `10s` (a limit of the Pub/Sub client) |
| `connections.<name>.max-queued-messages-per-key` | `1000` | messages of one ordering key that may wait for the one in flight; at least `1`; a further message fails at once |
| `connections.<name>.trust-store`, `trust-store-password`, `trust-store-type` | JVM default, `PKCS12` | CA certificates to trust instead of the JVM's, for a private endpoint, a TLS proxy or a TLS emulator |
| `connections.<name>.key-store`, `key-store-password`, `key-store-type` | none, `PKCS12` | client certificate and key for mutual TLS |
| `consumer.shutdown-timeout` | `30s` | wait for the message in progress on stop |
| `subscriptions[n].name` | required | unique name (threads, logs) |
| `subscriptions[n].connection` | default | Google Cloud connection |
| `subscriptions[n].subscription` | required | subscription name or `projects/<project>/subscriptions/<subscription>` |
| `subscriptions[n].action` | required | `start-process` or `correlate-message` |
| `subscriptions[n].process-definition-key` | | for `start-process` |
| `subscriptions[n].message-name` | | for `correlate-message` |
| `subscriptions[n].tenant-id` | | tenant of the definition or message |
| `subscriptions[n].business-key` | | source of the business key |
| `subscriptions[n].correlation-keys.<variable>` | | sources for message correlation |
| `subscriptions[n].variables.<variable>` | `payload: body` | sources of the variables to set |
| `subscriptions[n].body-format` | `JSON` | `JSON` or `TEXT` (no `$` paths) |
| `subscriptions[n].concurrency` | `1` | messages handled at the same time |
| `subscriptions[n].max-outstanding-messages` | `100` | at least `concurrency` |
| `subscriptions[n].max-ack-extension` | `10m` | 10s to 1h |
| `subscriptions[n].on-poison` | `dead-letter` with a topic, else `drop` | `drop`, `dead-letter` or `nack` |
| `subscriptions[n].dead-letter-topic` | | topic name or full name for poison messages |

Invalid values (negative or zero numbers, malformed `host:port`, unreadable stores, inconsistent combinations) stop the start with a message that names the connection or subscription and the property.

Plain engine plugin properties: `connections`, `defaultConnection`, `deliveryFailureHandler`, `subscriptions` (list of `InboundSubscription`), `shutdownTimeoutMillis`, `autoStartConsumers`, `registerDelegateBeans`.

### Credentials and IAM

The identity needs `roles/pubsub.publisher` on the topics that are published to and `roles/pubsub.subscriber` on the consumed subscriptions; reading the subscription and the dead-letter topic at start needs `pubsub.subscriptions.get` and `pubsub.topics.get` (`roles/pubsub.viewer`). Pub/Sub itself needs `roles/pubsub.publisher` on the dead-letter topic and `roles/pubsub.subscriber` on the subscription for its own dead-letter policy.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.0 | yes |
| 2.1 | yes |
| 2.2 | yes |

The starter is built against the Spring Boot version of the parent POM.

### Libraries and licenses

The connector's runtime dependencies come from `google-cloud-pubsub` (versions pinned by the Google Cloud `libraries-bom`) and are licensed Apache-2.0, except: `re2j` (Go License, BSD-3-style), `threetenbp` and `threeten-extra` (BSD-3-Clause). `javax.annotation:javax.annotation-api` (CDDL + GPLv2 with classpath exception) is excluded: none of the Pub/Sub libraries uses its classes at runtime. No GPL, LGPL or AGPL library is on the runtime classpath (check with `./mvnw -pl gcp-pubsub-connector dependency:tree` in `connectors/gcp-pubsub`).

## Example

[`example/`](example/): an order process on Spring Boot, PostgreSQL and the Pub/Sub emulator. An `order-placed` message starts it, a payment step decides, and an order event is published to a topic after the commit, with the customer as ordering key, and delivered to two ordered subscriptions. A message that is not an order goes to a dead-letter topic.

## Development

```bash
cd connectors/gcp-pubsub   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                   # needs Docker
./mvnw -B -pl gcp-pubsub-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests use the Pub/Sub emulator (`gcr.io/google.com/cloudsdktool/google-cloud-cli:emulators`) through the Testcontainers `gcloud` module and an embedded engine on H2; the TLS test runs a gRPC server of the Publisher service with a self-signed certificate (created with `keytool`) that requires a client certificate.

Design decisions and best guesses:

- Fresh implementation; the only ported code is the long-text conversion (see below). Ideas follow the sibling connectors of this repository (Connect SPI registration, plugin with named connections, source expressions, poison handling), copied and adapted, not shared, as extensions are self-contained. The official `google-cloud-pubsub` Java client (Apache-2.0) is used, with its `Publisher` per topic and the streaming `Subscriber`; dependency versions come from the Google Cloud `libraries-bom`.
- **Long results:** `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven's `AgentResponseImpl`, Apache-2.0, see `NOTICE`) is the only ported code: the one place every text that becomes a String variable passes through.
- One connector, `pubsub-publish`. The connector is a stateless singleton and finds the connections through the plugin of the engine that runs the task.
- After-commit publishes are asynchronous (see the table) because blocking inside the `COMMITTED` listener would hold a database connection and the job thread. The price: a failure cannot be thrown to the caller, so there is no `THROW` mode; use `deliveryFailureHandler` (or an outbox) for failures that must trigger something.
- Retries of failing messages are left to Pub/Sub (retry policy and dead-letter policy of the subscription) instead of a client-side attempt counter: the delivery attempt of a message is only available with a dead-letter policy and not through the streaming client's callback.
- Poison messages default to `drop` without a dead-letter topic, like the sibling connectors; configure a dead-letter topic in production.
- Message data is text only (UTF-8). Binary payloads are rejected as poison on the way in and not offered on the way out.
- The publisher always enables message ordering (the library requires it for messages with ordering keys); unordered messages are unaffected. The publish timeout minimum of 10 seconds comes from the client library.
- A failed `PubSubProcessConsumer#start()` stops its subscriber again, so it can be called again to retry. The plugin never holds a lock while it starts or stops consumers (a stop during a start ends the start early, a second start while one runs is refused, and `getRegistry()` fails once the plugin is closed): `getRegistry()` is lock-free once the registry exists, because a handler thread that publishes needs it while a shutdown waits for that handler.
- Dead-letter publishing and the start check use short-lived admin clients; the emulator and the TLS paths create one channel per client; the Google clients do not close a channel they are given, so the connection closes the channels of its publishers and subscribers on `close()` and the admin channels right after use.
- Known limitations: no outbox, no batch publishing API (a message with an ordering key is sent at once; messages without one may be batched by the client for up to 1 ms), no schema or Avro/Protobuf topic support, no exactly-once subscriptions (acknowledgement failures are not surfaced), no trace context propagation, and custom TLS for the real service (`trust-store`, `key-store`, `endpoint`) is tested against a TLS endpoint through the emulator-host path only; it uses the same TLS context on the Netty channel of the client.
