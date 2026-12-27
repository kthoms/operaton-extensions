# Azure Service Bus connector

Send to Azure Service Bus queues and topics from BPMN after the engine transaction commits, and start processes or correlate messages from queues and topic subscriptions.

## When to use

- A process must **send a message to a Service Bus queue or topic**, and the message must only exist if the process state it announces was committed.
- Service Bus messages must **start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the message body (JSON), properties or metadata. The message is settled only after the engine call succeeded; after a failed call it is held for `retry-backoff` and then abandoned, so Service Bus delivers it again and, after the entity's `MaxDeliveryCount`, moves it to the dead-letter queue.

Not for: exactly-once end to end (delivery is at-least-once, see below; use a transactional outbox when a lost message is not acceptable), binary payloads (message bodies are read and written as UTF-8 text), scheduled messages, batches, deferred messages and transactions that span Service Bus entities, and Camunda 8 connectors (this is a fresh implementation for Operaton). For queues and topics of other brokers see the SQS/SNS, Pub/Sub, Kafka, AMQP and JMS connectors of this repository.

### Delivery semantics

| Side | Guarantee |
|---|---|
| Outbound, `AFTER_COMMIT` (default) | The send is started by a transaction listener on `COMMITTED`: nothing is sent when the transaction rolls back. The message is validated (ids, size) and the sender is created while the task runs, so a bad message or a malformed connection fails the task and rolls back. The listener runs while the engine still holds its database connection and the job thread, so it never waits for Service Bus: the send is handed to its own thread, and its outcome is reported on a client thread, at most `send-timeout` later. The commit and the send are not atomic: if the JVM dies in between, Service Bus is unreachable for longer than `send-timeout`, or the plugin is closed and Service Bus does not confirm a send still in flight within `send-timeout` (closing waits that long for them), the message is lost. The failure is logged at ERROR (destination and the Service Bus error reason, never the payload) and passed to the `DeliveryFailureHandler`, which must not block; it cannot reach the caller of the engine command, which has returned. The client retries transient errors, so a message may also arrive although the call reported a timeout: set a `messageId` that identifies the business event and enable duplicate detection on the entity to drop such copies. |
| Outbound, `IMMEDIATE` | Sent synchronously inside the transaction; a failure fails the task; a rollback does not recall the message. |
| Order | The after-commit messages of one engine command on one connection are sent one after another, in the order the process sent them: each goes out when Service Bus confirmed the previous one (or it failed). With the same `sessionId` a session therefore receives them in that order. The order is guaranteed only while every send of the chain succeeds: after a failure the next messages are still sent, and a message reported as failed by a timeout may still arrive, possibly after later messages of the same chain (the timeout ends the wait, it cannot take back a transfer already on the link). The unit is the engine command, not the transaction: with Spring, one `@Transactional` method can span several engine API calls, each its own command, and the sends of all of them start when the outer transaction commits, independently of each other, as do the messages of different commits. A message registered after the engine closed the command (from a transaction listener on `COMMITTING`) is still sent after the commit, as a chain of its own, and logged at WARN. Calling the send from the `onCommandContextClose` of another command context listener is not supported. When the plugin closes with sends in flight, the failure report says either "sent, outcome unknown ... may still arrive" or "never sent ... will not arrive", which tells an operator whether to resend. On the receiving side, the messages of one session are handled one at a time, in the order Service Bus delivers them (see Concurrency). |
| Inbound | At-least-once, in peek-lock mode. A message is completed only after the engine call succeeded (or it was dead-lettered or dropped as poison). A crash between the engine call and the completion, a completion that Service Bus does not apply, or an engine call that outlasts the message lock (`max-lock-renewal`) processes the message again. The engine does not reject a second instance with the same business key, so a redelivered `start-process` message starts a second instance unless something prevents it: enable duplicate detection on the entity with a business `messageId` on the sending side (it drops copies the sender produced, not redeliveries), and let the process check for an earlier instance of its business key where a duplicate start matters. A repeated correlation fails when nothing waits any more and ends in the dead-letter queue. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.azure-service-bus</groupId>
  <artifactId>azure-service-bus-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin with the connect plugin, then close it after the engine:

```java
AzureConnectionConfig azure = new AzureConnectionConfig();
azure.setConnectionString(System.getenv("SERVICEBUS_CONNECTION_STRING"));   // or setFullyQualifiedNamespace(...)
AzureServiceBusConnectorPlugin plugin = new AzureServiceBusConnectorPlugin();
plugin.setConnections(Map.of("azure", azure));
plugin.setSubscriptions(List.of(InboundSubscription.builder("orders")
    .queue("order-placed").startProcess("order-process").businessKey("$.orderId").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin));
// ... after the engine is closed: plugin.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.azure-service-bus</groupId>
  <artifactId>azure-service-bus-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

and configure at least one connection under `operaton.extensions.connector.azure-service-bus.connections` (the application refuses to start without one; `enabled: false` switches the integration off). The starter brings `operaton-engine-plugin-connect`, which the Operaton starter registers, so the connector works in BPMN without further setup.

Shared engine: put `azure-service-bus-connector` and its dependencies (`azure-messaging-servicebus`, `azure-identity`, Reactor, Netty, Proton-J) into the shared `lib/`. The plugin's connections and subscriptions are objects, and the engine's `bpm-platform.xml` converts plugin properties only to `int`, `long`, `float` and `boolean`, so they cannot be set there: add a small subclass of `AzureServiceBusConnectorPlugin` whose constructor calls `setConnections` and `setSubscriptions`, and name that class in `bpm-platform.xml`. The connector finds its connections through the plugin of the engine that runs the task, so several engines in one JVM work.

The Azure SDK brings its own Reactor, Netty and Proton-J versions (and `jackson-datatype-jsr310`); it uses the Jackson of the engine. In an application server that provides other versions, use the isolation of the server's module system.

## Usage

### Send: connector `servicebus-send`

```xml
<serviceTask id="notify" name="Send order event">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="topic">order-events</operaton:inputParameter>
        <operaton:inputParameter name="message">${event}</operaton:inputParameter>
        <operaton:inputParameter name="subject">order-confirmed</operaton:inputParameter>
        <operaton:inputParameter name="properties">
          <operaton:map><operaton:entry key="status">confirmed</operaton:entry></operaton:map>
        </operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>servicebus-send</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| Parameter | Meaning |
|---|---|
| `connection` | name of the Azure Service Bus connection; default: the default connection |
| `queue` / `topic` | exactly one is required: the queue, or the topic whose subscriptions receive the message |
| `message` | required: text; a map, list or bean is written as JSON, a Spin value as its JSON/XML text; at most `max-body-bytes` of the connection (larger fails, never truncates) |
| `messageId` | optional, up to 128 characters; default a random UUID. Use a business id together with duplicate detection on the entity |
| `subject`, `contentType`, `correlationId` | optional message properties, up to 128 characters each |
| `sessionId` | optional, up to 128 characters; required when the entity has sessions enabled |
| `timeToLive` | optional ISO-8601 duration such as `PT1H`; default the entity's |
| `properties` | map of name to value, the application properties; values are sent as text |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |
| `processProperties` | add the application properties below, default `true` |

Application properties added by default: `operaton-process-instance-id`, `operaton-process-definition-id`, `operaton-business-key`, `operaton-activity-id`. Explicit `properties` win. Unknown parameters fail the connector call. The connection keeps one sender (one AMQP link) per destination until it closes, so `queue` and `topic` should name a fixed set of entities, not values derived from process data.

Output parameters of the connector: `deliveryMode`, `destination` (for example `queue 'orders'`), `messageId` (the id the message carries) and `confirmed` (`true` when Service Bus accepted the message, `false` while an after-commit send is pending).

### Delegate

`operaton:delegateExpression="${serviceBusSend}"` (Spring bean from the starter, expression bean registered by the plugin on plain engines), or `operaton:class` with `ServiceBusSendDelegate` (it finds the connections through the engine). The parameters are the same, given as input parameters of the service task; the delegate reads only the parameters it knows and ignores other local variables of the task (the connector, in contrast, rejects unknown parameters). It sets only the process variable `<prefix>MessageId`; the prefix is the parameter `resultPrefix`, default `serviceBus`. The connector's other outputs (`deliveryMode`, `destination`, `confirmed`) have no counterpart in the delegate.

### Receive: subscriptions

A subscription receives from one existing queue (`queue`) or topic subscription (`topic` and `subscription`) and per message does one of three things:

| `action` | Effect |
|---|---|
| `start-process` | starts a process instance of `process-definition-key` |
| `correlate-message` | correlates `message-name` with a **waiting** instance (receive task, intermediate message event), selected by business key and correlation keys. It never starts a process: when no instance waits, the engine call fails and the message is abandoned, even if a message start event of the same name exists |
| `start-by-message` | starts a process through its message start event named `message-name`; never touches a waiting instance |

Values come from **source expressions**:

| Source | Value |
|---|---|
| `body` | the message body as UTF-8 text |
| `messageId`, `subject`, `contentType`, `correlationId`, `sessionId` | the message's own properties as text (absent when the sender set none: use `subject?`) |
| `entity` | `<queue>` or `<topic>/<subscription>` |
| `enqueuedTime` | the time Service Bus enqueued the message, epoch milliseconds |
| `deliveryCount` | the delivery count the Azure SDK reports: the number of earlier deliveries, 0 on the first |
| `property:<name>` | an application property as text |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON body: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional: the value is then absent. A required source without a value makes the message poison. **A configured business key and every correlation key must have a value**: an optional (`?`) source that yields nothing there is poison as well, because starting or correlating without the key would widen the match. `correlate-message` needs a `business-key` or at least one correlation key (the configuration is refused otherwise): without one, any instance waiting for the message name would match. A mapped string longer than the `string-variable-limit` (default 2000, at most 4000) is stored as a JSON object value (see [Long texts](#long-texts-and-the-string-variable-limit)) and the message is never refused for its length. Poison are: a text over the limit on an engine without Spin JSON (the engine could not store it and the redelivery would repeat the failure), a business key longer than 255 characters (the engine's business key column) and a correlation value longer than the `string-variable-limit` (the stored variable would be a JSON object value, which no string equals).

**Without `variables`, the whole body is set as the variable `payload`**: a body longer than the `string-variable-limit` (default 2000) is stored as a JSON object value, which needs Spin JSON; without it every such message is poison and goes to the dead-letter queue. Map the fields you need with `variables`, add Spin JSON, or raise `string-variable-limit` (up to 4000) when you keep the whole body.

Failure handling:

- A message whose body is not UTF-8 or JSON where JSON is needed, that lacks a required value or whose variable is too long is **poison**. `on-poison: dead-letter` (default) moves it to the dead-letter queue of the entity with the reason `operaton-mapping-failure` and a description (exception class, message coordinates and what was wrong, never the payload; the body stays in the dead-lettered message). `on-poison: drop` logs it at ERROR (message id and reason) and completes it, so it is lost. `on-poison: abandon` logs it and abandons it: it is delivered again until `MaxDeliveryCount` dead-letters it. A JSON parse error names only the exception class and the line and column, never the text of the payload, which may hold secrets.
- An **engine failure** (no process waits for the message, the process throws, optimistic locking) keeps the message for `retry-backoff` (default 5 s; the client renews its lock meanwhile, so nobody else receives it) and then abandons it. Service Bus delivers it again right away and, after `MaxDeliveryCount` deliveries (an entity setting, 10 by default in Azure), moves it to the dead-letter queue with the reason `MaxDeliveryCountExceeded`. A message that arrives before the instance waits for it is thus retried about every `retry-backoff` (plus the engine call): the longest wait it bridges is about `MaxDeliveryCount` x `retry-backoff`, so size both for it. The handler thread waits during the backoff: with `concurrency: 1` (or in a session) nothing else of the entity (the session) is handled meanwhile. `retry-backoff` may not exceed `max-lock-renewal` (the lock must stay renewed while the message is held); `0` abandons at once. A stop ends the backoff at once and abandons the message. Engine failures are logged at WARN with the message id and the exception class, and the stack trace is attached; its first line carries the exception's own message (for example the message name of a failed correlation), which the engine, not this connector, writes. An `Error` from the engine call (a `LinkageError` or `NoClassDefFoundError` of a delegate) is logged at ERROR and handled the same way; it is not passed on to the client, because Reactor treats a `LinkageError` as fatal and would stop the consumer. Only a `VirtualMachineError` (out of memory) abandons the message at once and is rethrown.
- A **settlement that fails** (the lock expired, the link broke) is logged at WARN; the message is delivered again.
- **Lock.** The client renews the lock of a message in progress up to `max-lock-renewal` (default 5 minutes). An engine call (plus a retry backoff) that takes longer is delivered again and runs twice.
- **Concurrency.** `concurrency` handler threads handle messages at the same time; `prefetch-count` messages are fetched ahead. Prefetched messages are locked while they wait in the client's buffer and their locks are not renewed there: with a large prefetch and slow engine calls they can expire before a handler takes them, and are then delivered again (counting a delivery). For an entity with sessions (`sessions: true`) each of up to `max-concurrent-sessions` sessions has one handler, so the messages of one session are handled one at a time, in order, also when one of them fails and is delivered again; `concurrency` must stay `1` there (the configuration is refused otherwise, because the client's concurrency is per session).
- **Shutdown** stops receiving; the message in progress finishes (up to `shutdown-timeout`), a message in its retry backoff is abandoned at once (an interrupt of the handler thread ends the backoff the same way). The client keeps receiving while the stop waits for the messages in progress, so where the abandoned message goes depends on the configuration:
  - `concurrency: 1` and `prefetch-count: 0`, or every handler busy: nothing receives it again before the client closed, so it is available again at once, with the delivery of the failed attempt counted.
  - an idle handler (`concurrency` > 1) or `prefetch-count` > 0: the idle handler or the client's prefetch buffer may receive it again at once. **A message a handler receives while stopping is neither handled nor settled**: the handler holds it until the client has closed, its lock is then dropped, and Service Bus delivers it again when the lock expires (`LockDuration` of the entity, counted from the client's last renewal), with one more delivery counted. It is never abandoned while stopping, because the next idle handler would receive it again and every pass would count a delivery: with `concurrency` at or above `MaxDeliveryCount` one stop would dead-letter a healthy message. So **a stop adds at most one delivery to any message**, whatever `concurrency` and `prefetch-count` (`SettlementTest` checks this with `concurrency` 3 and 5 on a queue with `MaxDeliveryCount` 3).
  - `sessions: true`: the abandoned message stays in its session, which this consumer keeps locked until the client closed (no other handler can receive it meanwhile); when the client closed, the session is free and the message is available again at once, with the delivery of the failed attempt counted.

  The handlers return to the client only after it stopped receiving: the client asks for one more message for every handler that returns while it closes and never hands it to a handler, so that message (often the one just abandoned) would only come back when its lock expires. The client's own wait for the handlers is therefore set to 1 ms, and on a stop with messages in progress it logs at WARN, which is expected: `Drain timeout expired with active handlers still running.` (`com.azure.messaging.servicebus.MessagePump`) or, with `sessions: true`, `Session drain timeout expired with active handlers still running.` (`com.azure.messaging.servicebus.SessionsMessagePump$RollingSessionReceiver`). A handler still in the engine after `shutdown-timeout` loses its link: the stop returns within about `shutdown-timeout` + 11 s, the handler's late completion fails (logged at WARN), and its message comes back when its lock expires, so the engine call runs again. Messages fetched ahead (`prefetch-count`) but not handed to a handler are not settled by the connector: Service Bus delivers them again when their lock expires. Each abandoned or expired message counts a delivery: with a small `MaxDeliveryCount` and frequent restarts a healthy message can reach the dead-letter queue. `ServiceBusProcessConsumer#close()` must not be called on one of the consumer's own handler threads (it fails with an `IllegalStateException` instead of waiting for itself); an interrupt of the closing thread does not shorten its waits and is kept for the caller. The subscriptions stop in parallel. Then each connection waits up to its `send-timeout` for its after-commit sends in flight before it closes its senders (each close bounded to 10 s); a send not confirmed by then is logged at ERROR and reported as failed to the `DeliveryFailureHandler` (it may still arrive).
- A processor that reports an error it does not recover from (a deleted entity, a revoked credential) is logged at ERROR and reported by `ServiceBusProcessConsumer#failures()`.

### Long texts and the string-variable-limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on the other databases. The connector writes text into variables in two places, and both go through `LongText`, a per-connector copy of the helper that CIB seven uses for its AI agent connector: text up to `string-variable-limit` (default 2000, 1 to 4000; any other value stops the application at startup) is stored as a string, longer text as an object value in the JSON data format that reads back as the same string. That needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine.

- **Inbound.** The `variables` of a subscription (the default `payload` included). Without Spin JSON a message with a text over the limit is poison (dead-lettered, dropped or abandoned as `on-poison` says, with the reason `variable '<name>' cannot be stored`), nothing is started or correlated, and its payload is not logged. A correlation value over the limit is poison with Spin JSON as well: the stored variable would be a JSON object value, which no string equals.
- **Outbound.** The delegate stores `<resultPrefix>MessageId`. An id you passed in the `messageId` parameter is your own input handed back (at most 128 characters) and is stored as it is, never converted. An id the connector generated (a random UUID of 36 characters, when you passed none) goes through `LongText`. A send must not fail while storing its result, because the job would run again and send the message a second time. So a send with a generated id longer than `string-variable-limit` (possible only with a limit below 36) is refused before the message is sent when the engine has no Spin JSON; an id that fits is never refused. The connector (Connect API) returns its `messageId` to the output mapping of the modeller, which stores it.

### Upgrading from 0.1.x

`subscriptions[n].max-variable-length` is removed. Setting it **stops the application at startup** (the starter refuses it, so that it is not ignored silently): remove it from every subscription. Its role is taken over by the connector-wide `string-variable-limit` (default 2000 as the old setting was, 1 to 4000 as before; to keep a higher per-subscription value such as 4000, set `string-variable-limit` to it, which on a database other than Oracle is allowed). The behaviour changed with it: a mapped text over the limit was poison in 0.1.x; it is now stored as a JSON object value, which needs Spin JSON in the engine and is poison only without it. A new bound comes with it: an inbound body above `subscriptions[n].max-body-bytes` (default 10 MiB) is now poison. Why: a long text used to be refused as poison by the 2000 character limit, and is now stored, so the body needs its own bound before it is decoded and mapped, as the JMS, MQTT and NATS subscriptions have. Raise `max-body-bytes` per subscription if larger bodies are legitimate. Plugin users: the public API `InboundSubscription.Builder#maxVariableLength`, `InboundSubscription#maxVariableLength()`, `InboundSubscription.DEFAULT_MAX_VARIABLE_LENGTH` and `InboundSubscription.MAX_MAX_VARIABLE_LENGTH` is gone as well (all four existed in 0.1.0).

## Configuration

Spring Boot properties `operaton.extensions.connector.azure-service-bus.*` (the plugin's setters have the same names in camel case, see `AzureServiceBusConnectorPlugin`):

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | switches the starter off |
| `default-connection` | | connection used when a call names none; optional with exactly one connection |
| `string-variable-limit` | `2000` | longest text the connector stores as a string variable (mapped inbound values, the delegate's generated message id), 1 to 4000; longer text is stored as a JSON object value (see [Long texts](#long-texts-and-the-string-variable-limit)). 2000 is the text column on Oracle; on the other databases you may raise it to 4000. Any other value stops the application at startup. Plugin setter `setStringVariableLimit`. Replaces the per-subscription `max-variable-length` of 0.1.0, which is refused when set (see [Upgrading from 0.1.x](#upgrading-from-01x)). |
| `connections.<name>.connection-string` | | connection string of the namespace, including the key (for the emulator: `...;UseDevelopmentEmulator=true;` together with `emulator: true`). Exactly one of this and `fully-qualified-namespace`. Never logged, never shown in an error |
| `connections.<name>.emulator` | `false` | the connection points at the Service Bus emulator. `UseDevelopmentEmulator=true` switches TLS off, so a connection string that carries it is refused at startup unless this is `true` |
| `connections.<name>.fully-qualified-namespace` | | `<name>.servicebus.windows.net`; authenticates with Microsoft Entra ID through the SDK's `DefaultAzureCredential` (managed identity, workload identity, environment variables, developer sign-in). For a user-assigned managed identity set the environment variable `AZURE_CLIENT_ID` to its client id |
| `connections.<name>.transport` | `AMQP_TCP` | `AMQP_TCP` (port 5671) or `AMQP_WEB_SOCKETS` (port 443) |
| `connections.<name>.send-timeout` | `30s` | longest a send may take, retries included; `1s` to `10m`. Also the longest closing waits for after-commit sends in flight |
| `connections.<name>.max-retries` | `3` | retries of a transient send failure, 0 to 10. Each try may itself take up to `send-timeout`, so a try that hangs uses the whole budget: the retries help against failures that come back quickly |
| `connections.<name>.retry-delay` | `800ms` | delay before the first retry, growing exponentially; positive and less than `send-timeout` (a startup error otherwise: the client clamps every delay to `send-timeout` and the whole send is cut off after it, so a delay of that size would mean no retry) |
| `connections.<name>.max-body-bytes` | `230000` | largest message body accepted for sending, 1 to 100 000 000. The default fits the 256 KB of the Standard tier; raise it for Premium. Only the body is counted: the application properties and message fields count against the service's limit too (headers at most 64 KB), so keep `properties` small or lower this value; a message the service rejects fails after the commit |
| `connections.<name>.startup-timeout` | `60s` | longest the check of an inbound queue or subscription at startup may take; `1s` to `10m` |
| `consumer.shutdown-timeout` | `30s` | wait for the message in progress on stop; `1ms` to `10m`; an empty or out-of-range value stops the application at startup. Plugin setters `setShutdownTimeout(Duration)` and `setShutdownTimeoutMillis`; `ServiceBusProcessConsumer.create` checks it too |
| `subscriptions[n].name` | required | unique name (threads, logs) |
| `subscriptions[n].connection` | default | connection |
| `subscriptions[n].queue` | | the queue to receive from; or `topic` and `subscription` |
| `subscriptions[n].topic`, `subscriptions[n].subscription` | | the topic subscription to receive from |
| `subscriptions[n].action` | required | `start-process`, `correlate-message` or `start-by-message` |
| `subscriptions[n].process-definition-key` | | for `start-process` |
| `subscriptions[n].message-name` | | for `correlate-message` and `start-by-message` |
| `subscriptions[n].tenant-id` | | tenant of the process definition or the correlation target |
| `subscriptions[n].business-key` | | source expression of the business key |
| `subscriptions[n].correlation-keys.<variable>` | | source expressions; the target must have the variable equal to the value (`correlate-message`) |
| `subscriptions[n].variables.<name>` | `payload` = `body` | source expressions of the process variables |
| `subscriptions[n].body-format` | `JSON` | `JSON` or `TEXT` (then only non-JSON sources are allowed) |
| `subscriptions[n].concurrency` | `1` | messages handled at the same time, 1 to 1000; must be `1` with `sessions` (use `max-concurrent-sessions`) |
| `subscriptions[n].prefetch-count` | `0` | messages fetched ahead, 0 to 8000 (their locks are not renewed while they wait) |
| `subscriptions[n].max-lock-renewal` | `5m` | longest renewal of the message lock, `0` to `24h` |
| `subscriptions[n].retry-backoff` | `5s` | how long the message of a failed engine call is held before it is abandoned, `0` to `max-lock-renewal` |
| `subscriptions[n].sessions` | `false` | the entity requires sessions |
| `subscriptions[n].max-concurrent-sessions` | `1` | sessions served at the same time, 1 to 1000 (needs `sessions`) |
| `subscriptions[n].on-poison` | `dead-letter` | `dead-letter`, `drop` or `abandon` |
| `subscriptions[n].max-body-bytes` | `10485760` | largest message body accepted, in bytes, 1 to 100 000 000 (the largest message the service accepts, Premium tier; a Standard namespace caps messages at 256 KB, so a larger value has no effect there); a larger message is poison (reason names the cap and the size, never the body) and is not decoded or mapped |

Invalid configuration (no connection, both credentials, a malformed value, a subscription that mixes the settings of two actions) stops the application at startup, as does a queue or subscription that does not exist or cannot be read.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a shop's order process. An `order-placed` queue message starts the process, a payment step approves or rejects the order, an `order-confirmed` or `order-rejected` event is sent to the `order-events` topic after the commit, and a `shipments` queue message is correlated with the waiting confirmed order. Run it from `connectors/azure-service-bus` with `docker compose -f example/compose.yaml up -d --wait` (then wait for the emulator's log line `Emulator Service is Successfully Up`), `./mvnw install -Dmaven.test.skip` and `./mvnw -pl example spring-boot:run`; see its README.

## Development

Ported code: `internal/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository (this copy is taken from the aws-dynamodb connector), see `NOTICE` and `origin.yml`.

```bash
cd connectors/azure-service-bus   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                     # needs Docker
./mvnw -B -pl azure-service-bus-connector -am verify -Doperaton.version=2.0.0   # another minor: pins in compatibility/
```

The tests run against the real Azure Service Bus emulator (`mcr.microsoft.com/azure-messaging/servicebus-emulator`) through Testcontainers, with an embedded Operaton engine.

**Licence terms.** Running the tests (and the example, see its README) starts Microsoft's Service Bus emulator and SQL Server (Azure SQL Edge on arm64), whose images are licensed under Microsoft's terms, not under this repository's licence. The tests accept those terms on your behalf (`acceptLicense()` in `EmulatorSupport` and in the example's `OrderProcessIT`), so running them means you accept: the [Service Bus emulator licence](https://github.com/Azure/azure-service-bus-emulator-installer/blob/main/EMULATOR_EULA.txt), the [SQL Server licence terms](https://go.microsoft.com/fwlink/?linkid=857698) and, on arm64, the [Azure SQL Edge licence terms](https://go.microsoft.com/fwlink/?linkid=2139274). Do not run them if you do not accept these terms. The emulator stores its state in SQL Server; on arm64 hosts (Apple Silicon), where SQL Server does not run, the tests use Azure SQL Edge instead (chosen by `os.arch`). On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The emulator has no management API: every entity a test uses is declared in `EmulatorSupport`.

Design notes and best-guess decisions:

- **Source and licence.** Fresh implementation on the Azure SDK for Java (`azure-messaging-servicebus`, `azure-identity`, both MIT; versions from the `azure-sdk-bom`, so both share one `azure-core`). The structure (plugin, connection registry, after-commit sender, inbound consumer, starter) follows this repository's `gcp-pubsub` and `aws-sqs-sns` connectors; no third-party code was copied.
- **Settlement.** Peek-lock with auto-complete disabled; `complete` only after the engine call returned, `abandon` after `retry-backoff` on an engine failure (the message is held with its lock renewed, the way the client supports without moving the message; a deferral or a scheduled copy would change its identity) and at once when a stop ends the backoff, no settlement for a message received while stopping (its lock is dropped when the client closed, so a stop adds at most one delivery), `deadLetter` (with reason `operaton-mapping-failure`) for poison. Service Bus's own dead-letter queue replaces the separate dead-letter topic of the Pub/Sub connector, and its `MaxDeliveryCount` replaces a client-side retry policy.
- **Correlation never starts a process.** `correlate-message` restricts the engine's `MessageCorrelationBuilder` to waiting executions with `MessageCorrelationBuilderImpl#executionsOnly()` (a non-public engine class with the same signature in 2.0, 2.1 and 2.2; any other builder class fails loudly), so a message start event with the same name cannot start a process by accident. Starting through a message start event is a separate, explicit action (`start-by-message`). Tested with a real engine on all three minors.
- **No blocking in the `COMMITTED` listener.** The listener only calls `sendMessage(...).subscribeOn(boundedElastic).subscribe(...)`; nothing of the send, not even its setup, runs on the job thread. `AfterCommitTest` shows the commit returns at once while the namespace never answers.
- **No plugin lock around consumers.** The registry is read lock-free once created; a small lifecycle lock guards only the consumer list and its flags and is never held while a consumer starts or stops; a closed plugin refuses new sends. Closing waits for the handlers to settle (bounded by `shutdown-timeout`; they then park so that the closing client takes no further message), stops the processor (on its own thread, bounded), then lets the handlers return; the interrupt flag of a handler thread is cleared before every settlement and before the handler returns, because the client's AMQP I/O on an interrupted thread closes its NIO pipe and tears down the connection (`SettlementTest`). The registry is released only afterwards, so a handler that sends can finish. `PluginShutdownTest`, `PluginSlowStartTest` and `PluginStopWhileStartingTest` cover this.
- **Variable length.** Text the connector stores in a variable goes through `LongText` with the `string-variable-limit` (default 2000, never above 4000); longer text is a JSON object value instead of failing at flush time (see [Long texts](#long-texts-and-the-string-variable-limit)). The `messageId` outputs are at most 128 characters.
- **Failures never carry process data.** Exception messages name destinations, ids, the Service Bus error reason or the exception class, never payloads, property values, keys or the connection string; the Azure client's own messages (which quote namespace and entity paths) are not copied into incident messages. `NoProcessDataInMessagesTest` checks every message-building site with a marker value.
- **Sessions** are supported on the receiving side with `sessions: true` (the session processor, one message at a time per session); the sending side sets `sessionId` and keeps the order of one command's after-commit messages. Whether an entity requires sessions is not detected: set `sessions` to match the entity. The start-up check of a session entity peeks with a receiver without a session, which the emulator accepts; that the cloud service accepts it too is not covered by a test.
- **Correlation check at start.** A `correlate-message` subscription checks, when it starts, that the engine's correlation builder is `MessageCorrelationBuilderImpl`; on another engine it fails the start instead of every message.
- **Entra ID** (`fully-qualified-namespace`) uses `DefaultAzureCredential` and is not covered by an automated test (the emulator accepts only a connection string); the code path only builds the credential and hands it to the SDK.

Known limitations:

- Bodies are UTF-8 text; there is no binary or AMQP-typed body. Application properties are sent as text.
- Scheduled messages, deferral, batch send, topic filter rules and entity management are not offered; the entities, subscriptions and their rules must exist (the consumer checks the entity when it starts).
- Delivery is at-least-once in both directions; see the table above. No ordering is guaranteed between messages sent after different commits, or by different engine commands of one outer (Spring or JTA) transaction.
- No HTTP proxy or custom TLS settings per connection: use the JVM's `https.proxyHost`/`javax.net.ssl.*` properties or `transport: amqp-web-sockets`.
- The `DeliveryFailureHandler` of the Spring Boot starter is the logging one; provide your own `AzureConnectionRegistry` bean to change it.
- Verified with the Azure SDK for Java `azure-messaging-servicebus` 7.19.1 against the Service Bus emulator 1.1.2; behaviour of the cloud service that the emulator does not implement (for example Premium-only features, duplicate detection windows beyond what the emulator supports) is not exercised by tests.
