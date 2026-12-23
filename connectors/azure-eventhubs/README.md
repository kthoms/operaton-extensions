# Azure Event Hubs connector

Send events to Azure Event Hubs from BPMN after the engine transaction commits, and start processes or correlate messages from event hubs, with the consumer's checkpoint taken only after the engine call committed.

## When to use

- A process must **publish an event to an event hub** (telemetry, audit, integration events), with a partition key and application properties, and the event must only exist if the process state it announces was committed. One call sends one event or a batch.
- Events from an event hub must **start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the event body (JSON), properties or metadata. The consumer checkpoints a partition only after the engine call returned (at-least-once, see below).

Not for: exactly-once end to end (use a transactional outbox when a lost or duplicated event is not acceptable), queue semantics (an event hub has no dead-letter queue, no per-event settlement, no abandon: failed events are retried in place or skipped, see below), binary payloads (bodies are UTF-8 text) and event hub management (the hubs and consumer groups must exist).

Not covered by the neighbours: the [Azure Service Bus connector](../azure-service-bus/README.md) speaks to queues and topics with per-message settlement and dead-lettering; the [Kafka connector](../kafka/README.md) speaks the Kafka protocol. Event Hubs has its own model (partitions, consumer groups, checkpoints stored in Blob storage by the client, AMQP) that neither of them offers. If your event hub is used through its Kafka endpoint, use the Kafka connector.

### Delivery semantics

| Side | Guarantee |
|---|---|
| Outbound, `AFTER_COMMIT` (default) | The send is started by a transaction listener on `COMMITTED`: nothing is sent when the transaction rolls back, so a retried job sends once (the failed attempts sent nothing). A send that is repeated by a retried job after its commit (for example a task that fails later) gets a new `messageId` unless the model sets `messageId` explicitly: use a stable expression such as `${execution.processBusinessKey}-shipped` or `${execution.processInstanceId}-${execution.currentActivityId}` so consumers can deduplicate. The events of one engine command on one connection are sent one after another in the order the process sent them; consecutive events for the same event hub and partition key travel in one Event Hubs batch. A send that fails after the commit cannot fail the process any more: it is logged at ERROR and handed to the `DeliveryFailureHandler`. |
| Outbound, `IMMEDIATE` | Sent synchronously inside the transaction; a failure fails the task; a rollback does not recall the event, and a retried job may send it again. |
| Inbound | At-least-once. A round of events (`max-batch-size`) is handled one by one; the partition is checkpointed only after the engine call of the last event of the round returned. A crash between the engine call and the checkpoint, a failed checkpoint or a rebalance deliver the events again. **Duplicates** are dropped for `start-process` and `start-by-message`: the started instance carries the process variable `eventHubsEventId` (`<connection>/<subscription>/<hub>/<consumer group>/<partition>/<sequence number>`, `(default)` for the default connection; the connection and subscription names keep two subscriptions on one hub and group with different checkpoint containers, or hubs of the same name in two namespaces, from dropping each other's events). Two subscriptions on one consumer group with different checkpoint containers each read every event, each keeping its own checkpoints, and an event whose id is already in the runtime or the history is not started again (`deduplicate: true`, default). This needs the history to keep variables: with history level `none` or `activity`, or once history cleanup removed the instance, only running instances are found, and a redelivered event of a finished instance starts a second one. It does not cover two consumers handling the same event at the same time (during a rebalance the old owner may still handle a round that the new owner reads again from the last checkpoint): both can find no instance and both start one. `correlate-message` cannot be deduplicated: a repeated correlation reaches the instance again when it waits again. Event Hubs itself has no broker-side deduplication: give events a business id and make the process idempotent where it matters. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.azure-eventhubs</groupId>
  <artifactId>azure-eventhubs-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the plugin with the connect plugin, then close it after the engine:

```java
AzureConnectionConfig azure = new AzureConnectionConfig();
azure.setConnectionString(System.getenv("EVENTHUBS_CONNECTION_STRING"));   // or setFullyQualifiedNamespace(...)
azure.setCheckpointConnectionString(System.getenv("CHECKPOINT_STORAGE_CONNECTION_STRING"));
AzureEventHubsConnectorPlugin plugin = new AzureEventHubsConnectorPlugin();
plugin.setConnections(Map.of("azure", azure));
plugin.setSubscriptions(List.of(InboundSubscription.builder("readings")
    .eventHub("telemetry").startProcess("cold-chain").businessKey("$.shipmentId").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin));
// ... after the engine is closed: plugin.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.azure-eventhubs</groupId>
  <artifactId>azure-eventhubs-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

and configure at least one connection under `operaton.extensions.connector.azure-eventhubs.connections` (the application refuses to start without one; `enabled: false` switches the integration off). **Inbound consumers are off unless `subscriptions` are configured.** The starter brings `operaton-engine-plugin-connect` (a compile dependency of the starter, while the connector itself only tests with it); a plain engine adds it itself.

Start ordering with Spring Boot: the auto-configuration runs after the Operaton starter's (`OperatonBpmAutoConfiguration`), and the lifecycle that starts the subscriptions exists only when the context has a `ProcessEngine` bean (without one the connections and the delegate still work, but no subscription starts). The lifecycle starts the subscriptions once the context is complete (`SmartLifecycle` phase `Integer.MAX_VALUE - 1000`), that is after the embedded web server has started listening. The subscriptions start one after another, and each startup check (below) can take up to `startup-timeout` plus 3 seconds; a check that fails (Event Hubs or Blob storage unreachable at boot, a missing event hub) stops the application, after its HTTP port was already open for that time. Health checks that probe the port see the application up during that window.

Shared engine: put `azure-eventhubs-connector` and its dependencies (`azure-messaging-eventhubs`, `azure-messaging-eventhubs-checkpointstore-blob`, `azure-identity`, the Azure Storage Blob client, Reactor, Netty, Proton-J) into the shared `lib/`. The plugin's connections and subscriptions are objects, so the engine's `bpm-platform.xml` cannot configure them: register the plugin in code. The Azure SDK brings its own Reactor, Netty and Proton-J versions; it uses the Jackson of the engine.

## Usage

### Send: connector `eventhubs-send`

```xml
<serviceTask id="alert" name="Send alert">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="eventHub">alerts</operaton:inputParameter>
        <operaton:inputParameter name="message">${alertJson}</operaton:inputParameter>
        <operaton:inputParameter name="partitionKey">${shipmentId}</operaton:inputParameter>
        <operaton:inputParameter name="properties">
          <operaton:map><operaton:entry key="severity">warning</operaton:entry></operaton:map>
        </operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>eventhubs-send</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| Parameter | Meaning |
|---|---|
| `connection` | name of the Azure Event Hubs connection; default: the default connection |
| `eventHub` | required: the event hub, following the Event Hubs naming rule (1 to 256 letters, digits, `.`, `-`, `_`, starting and ending with a letter or digit; another name fails the task without being quoted). One AMQP connection is kept per event hub, at most `max-event-hubs` of them per connection: a send to one more event hub fails the task. A send that fails because the event hub does not exist or is disabled, access was revoked or the service closed the connection closes that producer again |
| `message` / `messages` | exactly one is required. `message`: one event; `messages`: a list, one event each (at most 10 000). Text; a map, list or bean is written as JSON, a Spin value as its JSON/XML text; at most `max-body-bytes` of the connection per event (larger fails, never truncates) |
| `messageId` | optional, one event only, up to 128 characters; default a random UUID per call, so a retried job sends under a new id unless you set one. The id the event carries as its message id, for deduplication by consumers: set a stable one, for example `${execution.processBusinessKey}-shipped` or `${execution.processInstanceId}-${execution.currentActivityId}` |
| `partitionKey` | optional, up to 128 characters. Events with one key land in one partition and keep their order; without it Event Hubs balances them |
| `contentType`, `correlationId` | optional event properties, up to 128 characters each |
| `properties` | map of name to value, the application properties; values are sent as text |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |
| `processProperties` | add the application properties below, default `true` |

Application properties added by default: `operaton-process-instance-id`, `operaton-process-definition-id`, `operaton-business-key`, `operaton-activity-id`. Explicit `properties` win. Unknown parameters fail the connector call.

Output parameters: `deliveryMode`, `destination` (for example `event hub 'alerts'`), `messageId` (one event), `messageIds`, `count` and `confirmed` (`true` when Event Hubs accepted the events, `false` while an after-commit send is pending).

### Delegate

`operaton:delegateExpression="${eventHubsSend}"` (Spring bean from the starter, expression bean registered by the plugin on plain engines), or `operaton:class` with `EventHubsSendDelegate`. The parameters are the connector's, read from the task's input parameters; the id of a single event is written to `<resultPrefix>MessageId`, the count of a batch to `<resultPrefix>Count` (`resultPrefix`, default `eventHubs`).

### Receive: subscriptions

A subscription consumes one existing event hub with one consumer group (`$Default` unless set) and per event does one of three things:

| `action` | Effect |
|---|---|
| `start-process` | starts a process instance of `process-definition-key` |
| `correlate-message` | correlates `message-name` with a **waiting** instance (receive task, intermediate message event), selected by business key and correlation keys. It never starts a process: when no instance waits, the engine call fails and the event is retried or skipped (below) |
| `start-by-message` | starts a process through its message start event named `message-name`; never touches a waiting instance |

Values come from **source expressions**:

| Source | Value |
|---|---|
| `body` | the event body as UTF-8 text |
| `messageId`, `contentType`, `correlationId`, `partitionKey` | the event's own properties as text (absent when the sender set none: use `messageId?`) |
| `eventHub`, `consumerGroup`, `partitionId` | where the event was read |
| `sequenceNumber`, `offset` | the position in its partition (number, text) |
| `enqueuedTime` | the time Event Hubs enqueued the event, epoch milliseconds |
| `property:<name>` | an application property as text |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON body: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional. A required source without a value makes the event **poison**. A configured business key and every correlation key must have a value. **Without `variables`, the whole body is set as the variable `payload`**; a text longer than the `string-variable-limit` (default 2000) is stored as a JSON object value, which needs Spin JSON, otherwise the event is poison.

Failure handling (`on-failure`):

- `BLOCK` (default): the event that fails (poison or engine failure) is **retried in place** after `retry-backoff` (doubling up to `max-retry-backoff`), without limit; the partition waits, no event is lost and nothing is checkpointed behind it. Every failed attempt is logged at ERROR; for a poison event the log line says that trying again cannot help. An operator fixes the cause (deploys the process, corrects the mapping) and the partition goes on; a poison event stalls its partition until the mapping is changed or the subscription is switched to `SKIP`.
- An event whose application properties cannot be converted to text (a value the JSON writer cannot write) is poison like an event that does not fit the mapping, so `BLOCK` and `SKIP` apply to it.
- `SKIP`: after `max-attempts` failed attempts the event is **logged at ERROR and skipped** (it is lost for this consumer group); a poison event is skipped at once. Event Hubs has no dead-letter queue: choose this only when losing an event is acceptable.
- An event body over `max-body-bytes` (default and maximum 1 MiB, the largest event Event Hubs accepts) is poison; it is not decoded.
- **Start position.** A consumer group without checkpoint starts at the end of each partition (`start-position: latest`, the SDK default); set `earliest` to read what is already in the hub.
- **Rebalancing and several instances.** Partitions are shared between all consumers of the same consumer group and checkpoint container (the Event Hubs client balances them through ownership blobs); `load-balancing-interval` and `ownership-expiration` tune it. Use one consumer group per independent consumer.
- **Shutdown** stops receiving; the round in progress finishes (up to `shutdown-timeout`, after which the stop goes on and logs a WARN); an event in its retry backoff is abandoned and its partition is not checkpointed, so it is delivered again by the next owner. The Event Hubs client may report a round it could no longer hand over while it stops (`RejectedExecutionException`, "Scheduler unavailable"): that is logged at WARN, not counted as an error, and those events are delivered again after the restart.

### Long texts and the string-variable-limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on the other databases. The connector writes text into variables in two places, both through `LongText` (see Development): the `variables` of a subscription (the default `payload` included) and the delegate's `<resultPrefix>MessageId`. A text over `string-variable-limit` is stored as a JSON object value (needs Spin JSON); without Spin an inbound event is poison.

## Configuration

Spring Boot properties `operaton.extensions.connector.azure-eventhubs.*` (the plugin's setters have the same names in camel case, see `AzureEventHubsConnectorPlugin`). Credentials come from configuration only (environment, secrets) and are never logged, never part of an exception message or `toString`.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | switches the starter off |
| `default-connection` | | connection used when a call names none; optional with exactly one connection |
| `string-variable-limit` | `2000` | longest text stored as a string variable, 1 to 4000; longer text is stored as a JSON object value |
| `connections.<name>.connection-string` | | connection string of the namespace, including the key (for the emulator: `...;UseDevelopmentEmulator=true;` together with `emulator: true`). Exactly one of this and `fully-qualified-namespace` |
| `connections.<name>.fully-qualified-namespace` | | `<name>.servicebus.windows.net`; authenticates with Microsoft Entra ID through the SDK's `DefaultAzureCredential` |
| `connections.<name>.emulator` | `false` | the connection points at the Event Hubs emulator. `UseDevelopmentEmulator=true` switches TLS off and a plain-http checkpoint store sends the storage key unencrypted, so both are refused at startup unless this is `true` |
| `connections.<name>.transport` | `AMQP_TCP` | `AMQP_TCP` (port 5671) or `AMQP_WEB_SOCKETS` (port 443) |
| `connections.<name>.send-timeout` | `30s` | longest a send may take, retries included; at least `1s`. Also the longest closing waits for after-commit sends in flight |
| `connections.<name>.max-retries` | `3` | retries of a transient send failure, 0 to 10 |
| `connections.<name>.retry-delay` | `800ms` | delay before the first retry, growing exponentially |
| `connections.<name>.max-body-bytes` | `230000` | largest event body accepted for sending, 1 to 1 000 000. The default fits the Basic tier (256 KB per event, with its properties); the Standard, Premium and Dedicated tiers allow 1 MB, raise it there |
| `connections.<name>.max-event-hubs` | `10` | most distinct event hubs this connection sends to, 1 to 1000 (the default is the event hub limit of a Basic or Standard namespace). Each has its own producer and AMQP connection; a send to one more fails the task instead of opening connections without bound when the event hub comes from process data |
| `connections.<name>.startup-timeout` | `60s` | longest the startup check of an inbound event hub, consumer group and checkpoint container may take |
| `connections.<name>.checkpoint-connection-string` | | connection string of the Blob storage account that holds checkpoints and ownership. Exactly one of this and `checkpoint-blob-endpoint` for inbound use |
| `connections.<name>.checkpoint-blob-endpoint` | | `https://<account>.blob.core.windows.net`; authenticates with Entra ID (`DefaultAzureCredential`); must be https |
| `connections.<name>.checkpoint-container` | `operaton-eventhubs-checkpoints` | default blob container of the connection's subscriptions |
| `connections.<name>.create-checkpoint-container` | `true` | create the container at startup when missing; `false` fails the start instead |
| `consumer.shutdown-timeout` | `30s` | wait for the round in progress on stop |
| `subscriptions[n].name` | required | unique name (threads, logs); two subscriptions with one name stop the start |
| `subscriptions[n].connection` | default | connection |
| `subscriptions[n].event-hub` | required | the event hub to consume |
| `subscriptions[n].consumer-group` | `$Default` | the consumer group; it must exist. Two subscriptions on the same connection, event hub, consumer group and checkpoint container stop the start (naming both): the client would split the partitions between them, so each would get only part of the events. Give each its own consumer group |
| `subscriptions[n].checkpoint-container` | the connection's | blob container for this route's checkpoints |
| `subscriptions[n].action` | required | `start-process`, `correlate-message` or `start-by-message` |
| `subscriptions[n].process-definition-key` | | for `start-process` |
| `subscriptions[n].message-name` | | for `correlate-message` and `start-by-message` |
| `subscriptions[n].tenant-id` | | tenant of the process definition or the correlation target |
| `subscriptions[n].business-key` | | source expression of the business key |
| `subscriptions[n].correlation-keys.<variable>` | | source expressions; the target must have the variable equal to the value (`correlate-message`) |
| `subscriptions[n].variables.<name>` | `payload` = `body` | source expressions of the process variables (`eventHubsEventId` is reserved) |
| `subscriptions[n].body-format` | `JSON` | `JSON` or `TEXT` (then only non-JSON sources are allowed) |
| `subscriptions[n].start-position` | `LATEST` | `LATEST` or `EARLIEST` for a partition without checkpoint |
| `subscriptions[n].max-batch-size` | `10` | events per round, checkpointed together (1 to 1000) |
| `subscriptions[n].max-wait-time` | `1s` | longest wait to fill a round |
| `subscriptions[n].prefetch-count` | `0` | events fetched ahead, 0 to 8000 (the SDK's maximum; 0: the SDK default of 500). They are held in memory, up to 1 MiB each |
| `subscriptions[n].retry-backoff` / `max-retry-backoff` | `1s` / `30s` | delay before retrying a failed event, doubling up to the maximum |
| `subscriptions[n].max-attempts` | `5` | attempts before `SKIP` skips an event |
| `subscriptions[n].on-failure` | `BLOCK` | `BLOCK` or `SKIP` |
| `subscriptions[n].max-body-bytes` | `1048576` | largest event body accepted, 1 to 1048576 bytes (1 MiB, the largest event Event Hubs accepts); a larger event is poison and not decoded |
| `subscriptions[n].deduplicate` | `true` | drop an event whose `eventHubsEventId` already started an instance (`start-process`, `start-by-message`) |
| `subscriptions[n].load-balancing-interval` | SDK default | how often the consumer balances partitions |
| `subscriptions[n].ownership-expiration` | SDK default | when a silent consumer loses its partitions |

Invalid configuration (no connection, both credentials, a malformed value, a subscription that mixes the settings of two actions, two subscriptions with one name or on the same partitions) stops the application at startup, as does an event hub or checkpoint container that does not exist or cannot be read.

What the startup check of a subscription can and cannot detect:

- **Deterministic** (an answer of the service within `startup-timeout`): an unreachable namespace, a refused credential and a missing event hub (the event hub's properties are read), and a checkpoint container that is missing (with `create-checkpoint-container: false`) or cannot be used.
- **Timed, not deterministic: the consumer group.** The Event Hubs data-plane API has no request that names a consumer group, so the check listens on the first partition from its latest event for 3 seconds (nothing is consumed or checkpointed); the service refuses the receive link of a missing consumer group, which fails the start. When the refusal takes longer than those 3 seconds (a slow link), a missing consumer group passes the check; the running consumer then reports it, logged at ERROR and in `lastError()`, and reads nothing. While it listens the check holds one of the five readers Event Hubs allows per partition and consumer group.

## Compatibility

Verified in CI against these Operaton versions: the CI matrix is derived from `compatibility` in `extension.yml` (`.github/scripts/compat-matrix.sh`), one job per minor with its pin in `compatibility/operaton-<minor>` (the latest patch of that minor). Pull requests into `main` build the newest minor only; pushes to `main` and `release` and pull requests into `release` build every one:

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a cold-chain monitor. Temperature readings from the event hub `telemetry` start one process instance each; a reading above 8 °C sends an alert to the event hub `alerts` after the commit and waits for the inspector's report from the event hub `inspections`, which is correlated by the shipment id.

## Development

Ported code: `internal/LongText.java` is ported from CIB seven (Apache-2.0, `AgentResponseImpl` of `connect/ai-agent`) via the AI LLM connector of this repository; this copy is taken from the Azure Service Bus connector, which took it from the aws-dynamodb connector (the chain is in the file header). See `NOTICE` and `origin.yml`.

```bash
cd connectors/azure-eventhubs   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                  # needs Docker
./mvnw -B -pl azure-eventhubs-connector -am verify -Doperaton.version=2.0.0   # another minor: pins in compatibility/
```

The tests run against the real Azure Event Hubs emulator (`mcr.microsoft.com/azure-messaging/eventhubs-emulator:2.2.1`) with Azurite (`mcr.microsoft.com/azure-storage/azurite:3.38.0`) as its storage and as the checkpoint store, through Testcontainers, with an embedded Operaton engine. The emulator has no management API: the hubs and consumer groups are declared in the test's config JSON (at most 10 event hubs).

**Licence terms.** Running the tests (and the example, see its README) starts Microsoft's Event Hubs emulator, whose image is licensed under [Microsoft's emulator licence](https://github.com/Azure/azure-event-hubs-emulator-installer/blob/main/EMULATOR_EULA.md), not under this repository's licence. The tests accept it on your behalf (`acceptLicense()`), and `compose.yaml` sets `ACCEPT_EULA=Y`. Azurite is MIT-licensed. Do not run them if you do not accept these terms.

Why this is not covered by `azure-service-bus` or `kafka`: Event Hubs consumers read partitions with offsets and keep their position in a **checkpoint** they store themselves (here in Blob storage, balanced between instances through ownership blobs), there is no per-event settlement, dead-letter queue or abandon, and the client speaks AMQP to one event hub per connection. The Service Bus connector's settlement model and the Kafka connector's protocol do not apply. (Users of the Kafka endpoint of Event Hubs can use the kafka connector.)

Design notes and best-guess decisions:

- **Source and licence.** Fresh implementation on the Azure SDK for Java (`azure-messaging-eventhubs` 5.22.1, `azure-messaging-eventhubs-checkpointstore-blob` 1.22.1, `azure-identity`, all MIT; versions from the `azure-sdk-bom`). The structure (plugin, connection registry, after-commit sender, source expressions) follows the Service Bus connector; the consumer's loop follows the Kafka connector (consume, hand to the engine, commit the position afterwards).
- **Checkpoint after commit.** The consumer uses `EventProcessorClient` with `BlobCheckpointStore` and `processEventBatch`; it calls `updateCheckpoint()` only after the engine call of the last event of the round returned.
- **Failed events are retried in place** (BLOCK) because Event Hubs cannot hold a single event back; `SKIP` is opt-in and logged. Both are decisions, not SDK behaviour.
- **Duplicates.** Deduplication uses a process variable and a runtime plus history query; it covers a crash between commit and checkpoint and a restart. It does not cover two instances racing on the same event: partition ownership does not prevent that during a rebalance, when the old owner can still be handling a round that the new owner reads again from the last checkpoint. It also needs a history level that keeps variables (see Delivery semantics).
- **Default start position LATEST** (the SDK's), tests and the example use `earliest`.
- **One AMQP connection per event hub**, producers and processors are built per hub.
- **Batches.** The after-commit events of one command with the same hub and partition key go in `EventDataBatch` runs; a run that exceeds the batch size is split and keeps its order.
- **No blocking in the `COMMITTED` listener.** The listener only starts the asynchronous send; `AfterCommitFailureTest` shows the commit returns at once while the namespace does not answer.
- **Failures never carry process data.** Exception messages name destinations, ids, the AMQP error condition or the exception class, never payloads, property values, keys or connection strings.
- **Entra ID** (`fully-qualified-namespace`, `checkpoint-blob-endpoint`) uses `DefaultAzureCredential`. Covered offline: `EntraIdClientsTest` builds the producer, the processor and the checkpoint blob client from a namespace configuration with a token credential and no connection string, and checks that no connection string is involved. Not covered: a real token exchange and a connection to a namespace with it (the emulator accepts only a connection string), so whether the credential chain finds an identity in your environment shows only when the application starts.

Known limitations:

- Bodies are UTF-8 text; there is no binary or AMQP-typed body. Application properties are sent as text.
- Event hub, consumer group and partition management are not offered; the hubs and groups must exist (the consumer checks them when it starts).
- Delivery is at-least-once in both directions. No ordering is guaranteed between events sent after different commits.
- `correlate-message` cannot deduplicate redelivered events.
- No HTTP proxy or custom TLS settings per connection: use the JVM's `https.proxyHost`/`javax.net.ssl.*` properties or `transport: amqp-web-sockets`.
- The `DeliveryFailureHandler` of the Spring Boot starter is the logging one; provide your own `AzureConnectionRegistry` bean to change it.
- Verified with the Azure SDK for Java `azure-messaging-eventhubs` 5.22.1 against the Event Hubs emulator 2.2.1; behaviour of the cloud service that the emulator does not implement (for example Capture, schema registry, quota throttling) is not tested.

### Internal API

The connector uses no non-public engine API except one: the `correlate-message` action restricts the engine's `MessageCorrelationBuilder` to waiting executions with `MessageCorrelationBuilderImpl#executionsOnly()` (a non-public engine class with the same signature in 2.0, 2.1 and 2.2), so that a correlation never starts a process. At startup a correlating subscription checks that the engine's builder is a `MessageCorrelationBuilderImpl` and fails the start otherwise (`MessageHandler#verifyEngine`), instead of failing every event.
