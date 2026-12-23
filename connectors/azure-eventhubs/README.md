# Azure Event Hubs connector

Send events to Azure Event Hubs from BPMN after the engine transaction commits, and start processes or correlate messages from event hubs with checkpoints taken only after the engine committed.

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
| Inbound | At-least-once. A round of events (`max-batch-size`) is handled one by one; the partition is checkpointed only after the engine call of the last event of the round returned. A crash between the engine call and the checkpoint, a failed checkpoint or a rebalance deliver the events again. **Duplicates** are dropped for `start-process` and `start-by-message`: the started instance carries the process variable `eventHubsEventId` (`<connection>/<subscription>/<hub>/<consumer group>/<partition>/<sequence number>`, `(default)` for the default connection; the connection and subscription names keep two subscriptions on one hub and group with different checkpoint containers, or hubs of the same name in two namespaces, from dropping each other's events). Two subscriptions on one consumer group with different checkpoint containers each read every event, each keeping its own checkpoints, and an event whose id is already in the runtime or the history is not started again (`deduplicate: true`, default). This needs the history to keep variables: with history level `none` or `activity`, or once history cleanup removed the instance, only running instances are found, and a redelivered event of a finished instance starts a second one. It does not cover two consumers handling the same event at the same time (during a rebalance the old owner may still handle a round that the new owner reads again from the last checkpoint): both can find no instance and both start one (mitigation: make the start idempotent, see Known limitations). `correlate-message` cannot be deduplicated: a repeated correlation reaches the instance again when it waits again. Before each retry of a failed event and before the checkpoint, the round reads the ownership of its partition from the checkpoint store (within `checkpoint-timeout`); when another instance owns it, the round stops without a checkpoint and the new owner reads its events again. That read narrows, but does not close, the window in which an older position can overwrite the new owner's checkpoint (see Known limitations). A round that fails (a checkpoint or ownership read that fails or exceeds `checkpoint-timeout`) is not checkpointed, is counted in `errorCount()`/`lastError()` and logged at ERROR; the Event Hubs client then closes the partition, which **pauses until it is read again from its last checkpoint**. The consumer releases the partition's ownership record whenever the client closes the partition while the consumer is not stopping (after a failed round, an error of the receive link, or a link that completed), only when the record is still this instance's, conditionally on its ETag (once more when the record changed but is still this instance's), and for at most 5 seconds (`checkpoint-timeout` when shorter). The client claims a released partition in its next balancing cycle: the partition is read again within one `load-balancing-interval` (SDK default 30 seconds), by this instance or another one. Every close logs one WARN line with the outcome: the record is free (released now, released already, or there is none), "read again ... after the next balancing cycle (load-balancing-interval <value>)"; another processor holds the record, "that processor reads it"; the record is still this instance's (the release failed, timed out or lost twice, with the reason), "read again ... after ownership-expiration (<value>) and the next balancing cycle" (SDK default 2 minutes). The values in the log are ISO-8601 durations (`PT2S`). Event Hubs itself has no broker-side deduplication: give events a business id and make the process idempotent where it matters. |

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

Shared engine: put `azure-eventhubs-connector` and its dependencies (`azure-messaging-eventhubs`, `azure-messaging-eventhubs-checkpointstore-blob`, `azure-identity`, the Azure Storage Blob client, Reactor, Netty, Proton-J) into the shared `lib/`. The plugin's connections and subscriptions are objects, and the engine's `bpm-platform.xml` converts plugin properties only to `int`, `long`, `float` and `boolean`, so they cannot be set there: add a small subclass of `AzureEventHubsConnectorPlugin` whose constructor calls `setConnections` and `setSubscriptions`, and name that class in `bpm-platform.xml`, where the plain settings (`shutdownTimeoutMillis`, `stringVariableLimit`, `autoStartConsumers`, `registerDelegateBeans`, `defaultConnection`) can be set as properties. The connector finds its connections through the plugin of the engine that runs the task, so several engines in one JVM work. `SharedEnginePluginTest` registers such a subclass the way the container does.

```java
public class TelemetryEventHubsPlugin extends AzureEventHubsConnectorPlugin {
    public TelemetryEventHubsPlugin() {
        AzureConnectionConfig azure = new AzureConnectionConfig();
        azure.setConnectionString(System.getenv("EVENTHUBS_CONNECTION_STRING"));
        azure.setCheckpointConnectionString(System.getenv("CHECKPOINT_STORAGE_CONNECTION_STRING"));
        setConnections(Map.of("azure", azure));
        setSubscriptions(List.of(InboundSubscription.builder("readings")
            .eventHub("telemetry").startProcess("cold-chain").businessKey("$.shipmentId").build()));
    }
}
```

```xml
<plugin>
  <class>com.example.TelemetryEventHubsPlugin</class>
  <properties>
    <property name="shutdownTimeoutMillis">30000</property>
  </properties>
</plugin>
```

Register the `ConnectProcessEnginePlugin` in the same engine for the `eventhubs-send` connector. The Azure SDK brings its own Reactor, Netty and Proton-J versions; it uses the Jackson of the engine. In an application server that provides other versions, use the isolation of the server's module system.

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
| `properties` | map of name to value, the application properties; values are sent as text. At most 16 KiB per event, counted as the UTF-8 bytes of names and values plus 10 bytes per property (the application properties added by default included); more fails the task before anything is sent. Event Hubs limits the whole event: 256 KB on the Basic tier, 1 MB on Standard, Premium and Dedicated ([quotas](https://learn.microsoft.com/azure/event-hubs/event-hubs-quotas)). The default `max-body-bytes` (230 000) plus these 16 KiB (246 384) stays under the 262 144 bytes of Basic with room for the system properties, and any `max-body-bytes` up to 1 000 000 stays under the 1 048 576 of the other tiers. On Basic, a `max-body-bytes` above about 240 000 lets an event with many properties pass these checks and fail at the send ("does not fit into an Event Hubs batch") |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |
| `processProperties` | add the application properties below, default `true` |

Application properties added by default: `operaton-process-instance-id`, `operaton-process-definition-id`, `operaton-business-key`, `operaton-activity-id`. Explicit `properties` win. Unknown parameters fail the connector call.

Output parameters: `deliveryMode`, `destination` (for example `event hub 'alerts'`), `messageId` (one event), `messageIds`, `count` and `confirmed` (`true` when Event Hubs accepted the events, `false` while an after-commit send is pending).

### Delegate

```xml
<serviceTask id="publishShipped" name="Publish shipped event" operaton:delegateExpression="${eventHubsSend}">
  <extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="eventHub">shipments</operaton:inputParameter>
      <operaton:inputParameter name="message">${shipmentJson}</operaton:inputParameter>
      <operaton:inputParameter name="partitionKey">${execution.processBusinessKey}</operaton:inputParameter>
      <operaton:inputParameter name="messageId">${execution.processBusinessKey}-shipped</operaton:inputParameter>
      <operaton:inputParameter name="resultPrefix">shipped</operaton:inputParameter>
    </operaton:inputOutput>
  </extensionElements>
</serviceTask>
```

After the task the process has the variable `shippedMessageId` (here `<business key>-shipped`).

`operaton:delegateExpression="${eventHubsSend}"` (Spring bean from the starter, expression bean registered by the plugin on plain engines), or `operaton:class` with `EventHubsSendDelegate`. The parameters are the connector's, read from the task's input parameters; the id of a single event is written to `<resultPrefix>MessageId` (an id the process supplied as it is; a generated id over the `string-variable-limit` as a JSON object value, see Long texts), the count of a batch to `<resultPrefix>Count` (`resultPrefix`, default `eventHubs`). Other local variables are ignored, except that a local variable named like a credential or endpoint (`token`, `password`, `secret`, `url`, `connectionString`, `connection-string`, `checkpointConnectionString`, `fullyQualifiedNamespace`, `sharedAccessKey`, `accountKey`, in any case) fails the task with a message that names the variable, never its value: credentials come from the connection's configuration only. The connector refuses the same names as parameters.

### Receive: subscriptions

A subscription consumes one existing event hub with one consumer group (`$Default` unless set) and per event does one of three things:

```yaml
operaton.extensions.connector.azure-eventhubs:
  subscriptions:
    # one process instance per order event
    - name: orders
      event-hub: orders
      consumer-group: engine
      action: start-process
      process-definition-key: order-process
      business-key: "$.orderId"
      variables:
        amount: "$.amount"
        customer: "$.customer.id"
    # a payment event continues the order that waits for it (receive task or message catch event "payment-received")
    - name: payments
      event-hub: payments
      consumer-group: engine
      action: correlate-message
      message-name: payment-received
      business-key: "$.orderId"
      correlation-keys:
        paymentRef: "$.reference"
      variables:
        paidAmount: "$.amount"
    # a return starts the process whose message start event is named "return-requested"
    - name: returns
      event-hub: returns
      consumer-group: engine
      action: start-by-message
      message-name: return-requested
      business-key: "$.returnId"
      variables:
        reason: "$.reason"
```

On a plain engine the same subscriptions are built in Java and handed to the plugin:

```java
plugin.setSubscriptions(List.of(
    InboundSubscription.builder("orders").eventHub("orders").consumerGroup("engine")
        .startProcess("order-process").businessKey("$.orderId")
        .variable("amount", "$.amount").variable("customer", "$.customer.id").build(),
    InboundSubscription.builder("payments").eventHub("payments").consumerGroup("engine")
        .correlateMessage("payment-received").businessKey("$.orderId")
        .correlationKey("paymentRef", "$.reference").variable("paidAmount", "$.amount").build(),
    InboundSubscription.builder("returns").eventHub("returns").consumerGroup("engine")
        .startByMessage("return-requested").businessKey("$.returnId").variable("reason", "$.reason").build()));
```

| `action` | Effect |
|---|---|
| `start-process` | starts a process instance of `process-definition-key` |
| `correlate-message` | correlates `message-name` with a **waiting** instance (receive task, intermediate message event), selected by business key and correlation keys. It never starts a process: when no instance waits, the engine call fails and the event is retried or skipped (below) |
| `start-by-message` | starts a process through its message start event named `message-name`; never touches a waiting instance |

Values come from **source expressions**:

| Source | Value |
|---|---|
| `body` | the event body as UTF-8 text (a body that is not valid UTF-8 is poison, never altered) |
| `messageId`, `contentType`, `correlationId`, `partitionKey` | the event's own properties as text (absent when the sender set none: use `messageId?`) |
| `eventHub`, `consumerGroup`, `partitionId` | where the event was read |
| `sequenceNumber`, `offset` | the position in its partition (number, text) |
| `enqueuedTime` | the time Event Hubs enqueued the event, epoch milliseconds |
| `property:<name>` | an application property as text: strings, numbers and booleans as their text, a UUID in its canonical form (`123e4567-e89b-12d3-a456-426614174000`), an AMQP timestamp as ISO-8601 in UTC (`2026-12-23T10:15:30Z`, milliseconds when not zero: `2026-12-23T10:15:30.250Z`). A correlation key compares this text with the process variable, so the variable must hold the same text (`uuid.toString()`, `instant.toString()`) |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON body: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional. A required source without a value makes the event **poison**. A configured business key and every correlation key must have a value. **Without `variables`, the whole body is set as the variable `payload`**; a text longer than the `string-variable-limit` (default 2000) is stored as a JSON object value, which needs Spin JSON, otherwise the event is poison.

Failure handling (`on-failure`):

- `BLOCK` (default): the event that fails (poison or engine failure) is **retried in place** after `retry-backoff` (doubling up to `max-retry-backoff`), without limit; the partition waits, no event is lost and nothing is checkpointed behind it. Every failed attempt is logged at ERROR; for a poison event the log line says that trying again cannot help. An operator fixes the cause (deploys the process, corrects the mapping) and the partition goes on; a poison event stalls its partition until the mapping is changed or the subscription is switched to `SKIP`. **Availability trade-off:** anyone with Send rights on the event hub can stall a partition with one event that does not fit the mapping (not JSON, a missing business key, a key over 255 characters). When the senders are not under your control, use `on-failure: SKIP`: a poison event is skipped at once (logged at ERROR, lost for this consumer group), while an engine failure is still retried up to `max-attempts` (raise it, together with `max-retry-backoff`, to ride out engine outages). There is no separate policy that skips only poison events.
- An event whose application properties cannot be converted to text (a value the JSON writer cannot write) is poison like an event that does not fit the mapping, so `BLOCK` and `SKIP` apply to it.
- `SKIP`: after `max-attempts` failed attempts the event is **logged at ERROR and skipped** (it is lost for this consumer group); a poison event is skipped at once. Event Hubs has no dead-letter queue: choose this only when losing an event is acceptable.
- An event body over `max-body-bytes` (default and maximum 1 MiB, the largest event Event Hubs accepts) is poison; it is not decoded.
- **Start position.** A consumer group without checkpoint starts at the end of each partition (`start-position: LATEST`, the SDK default); set `EARLIEST` to read what is already in the hub.
- **Rebalancing and several instances.** Partitions are shared between all consumers of the same consumer group and checkpoint container (the Event Hubs client balances them through ownership blobs); `load-balancing-interval` and `ownership-expiration` tune it. **Recovery after an error:** a partition closed after a failed round, or because the service ended its receive link (for example an `INTERNAL_ERROR` "please retry" of the service), is read again within one `load-balancing-interval` when its ownership record is free: released by the consumer, released already, or missing (several partitions closed together are claimed one per balancing cycle, so the last waits one interval per partition). When another processor holds the record, that processor reads the partition. Only when the record is still this instance's and the release failed, timed out or lost a race twice does the partition wait for `ownership-expiration` (and the next balancing cycle after the expiry, so up to one interval more). The WARN line of the close names the case. With the SDK defaults that is up to 2.5 minutes in the second case: set both for the latency you accept (for example `2s` and `10s`, as the example does; `ownership-expiration` must be at least twice the interval), at the price of one Blob request per interval and partition. Other partitions keep flowing meanwhile, and nothing is checkpointed past an event that was not handled. Use one consumer group per independent consumer.
- **Shutdown** stops receiving; the round in progress finishes (up to `shutdown-timeout`, after which the stop goes on and logs a WARN; when the stop gives up, or the stopping thread is interrupted, the events of the round behind the one in the engine are not handed to the engine and the round is not checkpointed, so they are delivered again by the next owner); an event in its retry backoff is abandoned and its partition is not checkpointed, so it is delivered again by the next owner. The Event Hubs client may report a round it could no longer hand over while it stops (`RejectedExecutionException`, "Scheduler unavailable"): that is logged at WARN, not counted as an error, and those events are delivered again after the restart.

### Long texts and the string-variable-limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on the other databases. The connector writes text into variables in two places, both through `LongText` (see Development): the `variables` of a subscription (the default `payload` included) and the delegate's `<resultPrefix>MessageId`. A text over `string-variable-limit` is stored as a JSON object value (needs Spin JSON: `operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`), which reads back as the same string; a text of exactly the limit stays a string variable. Without Spin an inbound event with such a text is poison (`on-failure` applies, nothing is started). For the delegate only an id the connector generated (a UUID, 36 characters) goes through this: an id the process supplied (at most 128 characters) is stored as it is, and without Spin a send whose generated id would not fit (a limit below 36) is refused before anything is sent. Correlation keys and the event id `eventHubsEventId` are never converted: a correlation value over the limit makes the event poison. Tested by `StringVariableLimitInboundTest` (limits 10, 2000 and 4000 at the limit and one over, with and without Spin) and `StringVariableLimitSendTest` (against the emulator).

## Configuration

Spring Boot properties `operaton.extensions.connector.azure-eventhubs.*`. On a plain engine the connections (`AzureConnectionConfig`, the setters are the camel-case names of the `connections.<name>.*` properties) and the subscriptions (`InboundSubscription.builder`, the camel-case names of the `subscriptions[n].*` properties) are objects handed to the plugin; the plugin's own setters are in the table after this one, and `consumer.shutdown-timeout` is `setShutdownTimeoutMillis` there, in milliseconds. Credentials come from configuration only (environment, secrets) and are never logged, never part of an exception message or `toString`.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | switches the starter off |
| `default-connection` | | connection used when a call names none; optional with exactly one connection |
| `string-variable-limit` | `2000` | longest text stored as a string variable, 1 to 4000; longer text is stored as a JSON object value |
| `connections.<name>.connection-string` | | connection string of the namespace, including the key (for the emulator: `...;UseDevelopmentEmulator=true;` together with `emulator: true`). Exactly one of this and `fully-qualified-namespace` |
| `connections.<name>.fully-qualified-namespace` | | `<name>.servicebus.windows.net`; authenticates with Microsoft Entra ID through the SDK's `DefaultAzureCredential` |
| `connections.<name>.emulator` | `false` | the connection points at the Event Hubs emulator. `UseDevelopmentEmulator=true` switches TLS off and a plain-http checkpoint store sends the storage key unencrypted, so both are refused at startup unless this is `true`. A connection with `emulator: true` logs a WARN once when the connections are built: never set it for a real namespace |
| `connections.<name>.transport` | `AMQP_TCP` | `AMQP_TCP` (port 5671) or `AMQP_WEB_SOCKETS` (port 443) |
| `connections.<name>.send-timeout` | `30s` | longest a send may take, retries included; `1s` to `10m` (the SDK sets no maximum; a synchronous send blocks a job executor thread for that long, so longer is refused as a misconfiguration). Also the longest closing waits for after-commit sends in flight |
| `connections.<name>.max-retries` | `3` | retries of a transient send failure, 0 to 10 |
| `connections.<name>.retry-delay` | `800ms` | delay before the first retry, growing exponentially (capped at `send-timeout`); positive, at most `10m` |
| `connections.<name>.max-body-bytes` | `230000` | largest event body accepted for sending, 1 to 1 000 000. The default fits the Basic tier (256 KB per event, with its properties); the Standard, Premium and Dedicated tiers allow 1 MB, raise it there |
| `connections.<name>.max-event-hubs` | `10` | most distinct event hubs this connection sends to, 1 to 1000 (the default is the event hub limit of a Basic or Standard namespace). Each has its own producer and AMQP connection; a send to one more fails the task instead of opening connections without bound when the event hub comes from process data |
| `connections.<name>.startup-timeout` | `60s` | longest the startup check of an inbound event hub, consumer group and checkpoint container may take, `1s` to `10m` (it holds the application start) |
| `connections.<name>.checkpoint-connection-string` | | connection string of the Blob storage account that holds checkpoints and ownership. Exactly one of this and `checkpoint-blob-endpoint` for inbound use |
| `connections.<name>.checkpoint-blob-endpoint` | | `https://<account>.blob.core.windows.net`; authenticates with Entra ID (`DefaultAzureCredential`); must be https |
| `connections.<name>.checkpoint-container` | `operaton-eventhubs-checkpoints` | default blob container of the connection's subscriptions |
| `connections.<name>.create-checkpoint-container` | `true` | create the container at startup when missing; `false` fails the start instead |
| `consumer.shutdown-timeout` | `30s` | wait for the round in progress on stop, `1ms` to `5m`; a value outside (zero, negative, longer) stops the application at startup |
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
| `subscriptions[n].max-wait-time` | `1s` | longest wait to fill a round; positive, at most `10m` (the SDK sets no maximum) |
| `subscriptions[n].prefetch-count` | `0` | events fetched ahead per owned partition, 0 to 8000 (the SDK's maximum; 0: the SDK default of 500). They are held in memory, up to 1 MiB each: the heap needed is up to owned partitions × prefetch × largest event, with the default 500 × 1 MiB = about 500 MiB per partition (about 16 GiB for one instance owning 32 partitions). Lower it for hubs with large events |
| `subscriptions[n].retry-backoff` / `max-retry-backoff` | `1s` / `30s` | delay before retrying a failed event, doubling up to the maximum; `retry-backoff` positive and at most `1h`, `max-retry-backoff` from `retry-backoff` to `1h` (a failed event is tried again at least once an hour) |
| `subscriptions[n].max-attempts` | `5` | attempts before `SKIP` skips an event, 1 to 1000 |
| `subscriptions[n].on-failure` | `BLOCK` | `BLOCK` or `SKIP` |
| `subscriptions[n].max-body-bytes` | `1048576` | largest event body accepted, 1 to 1048576 bytes (1 MiB, the largest event Event Hubs accepts); a larger event is poison and not decoded |
| `subscriptions[n].deduplicate` | `true` | drop an event whose `eventHubsEventId` already started an instance (`start-process`, `start-by-message`) |
| `subscriptions[n].load-balancing-interval` | SDK default (`30s` in 5.22.1) | how often the consumer balances partitions and renews its ownership, and so how soon a released partition (after a failed round or a receive error) is claimed again; positive, at most `10m` |
| `subscriptions[n].ownership-expiration` | SDK default (`2m` in 5.22.1) | when a silent consumer loses its partitions, and the upper bound of the pause of a partition closed after an error when its ownership could not be released (plus one interval); positive, at most `1h`, and at least twice `load-balancing-interval` (both counted with the SDK default when unset; the SDK defaults are 2 minutes and 30 seconds), because a renewal is a Blob request and one late renewal must not cost an owner its partitions |
| `subscriptions[n].checkpoint-timeout` | `30s` | longest storing the checkpoint of a round, and each read of the partition's ownership before a retry or the checkpoint, may take, `1s` to `10m`; a slower one fails the round, which is not checkpointed and delivered again |

Plain-engine settings of `AzureEventHubsConnectorPlugin` (also `bpm-platform.xml` properties, see Installation):

| Setter | Type | Default | Meaning |
|---|---|---|---|
| `setConnections` | `Map<String, AzureConnectionConfig>` | | the connections by name, as `connections.<name>.*` |
| `setDefaultConnection` | `String` | | as `default-connection` |
| `setSubscriptions` | `List<InboundSubscription>` | none | as `subscriptions[n].*` |
| `setStringVariableLimit` | `int` | `2000` | as `string-variable-limit`, 1 to 4000 |
| `setShutdownTimeoutMillis` | `long` | `30000` | as `consumer.shutdown-timeout`, in milliseconds, 1 to 300000; another value is refused by the setter |
| `setAutoStartConsumers` | `boolean` | `true` | start the consumers when the engine has been built; `false` to start them yourself with `startConsumers(processEngine)`, for example after the deployments (the Spring Boot starter sets `false` and starts them when the context is complete) |
| `setRegisterDelegateBeans` | `boolean` | `true` | expose the delegate as the expression bean `eventHubsSend` through the engine's `beans` map; set `false` where expressions resolve beans from a container (the starter does: the bean comes from the Spring context) |
| `setDeliveryFailureHandler` | `DeliveryFailureHandler` | logs at ERROR | called on a client thread with each after-commit send that failed after the commit; it must not block |

Every duration and count has a lower and an upper bound (the tables above); the Event Hubs SDK requires only positive durations for `max-wait-time`, `load-balancing-interval` and `ownership-expiration` (`EventProcessorClientBuilder` of azure-messaging-eventhubs 5.22.1, [API reference](https://learn.microsoft.com/java/api/com.azure.messaging.eventhubs.eventprocessorclientbuilder)) and none for the send's try timeout, so the upper bounds are operational ceilings of this connector. A value outside its range stops the application at startup with a message that names the property (`max-retry-backoff`, not the builder's `maxRetryBackoff`), the range and the value.

Invalid configuration (no connection, both credentials, a malformed value, a subscription that mixes the settings of two actions, two subscriptions with one name or on the same partitions) stops the application at startup, as does an event hub or checkpoint container that does not exist or cannot be read.

What the startup check of a subscription can and cannot detect:

- **Deterministic** (an answer of the service within `startup-timeout`): an unreachable namespace, a refused credential and a missing event hub (the event hub's properties are read), and a checkpoint container that is missing (with `create-checkpoint-container: false`) or cannot be used.
- **Timed, not deterministic: the consumer group.** The Event Hubs data-plane API has no request that names a consumer group, so the check listens on the first partition from its latest event for 3 seconds (nothing is consumed or checkpointed); the service refuses the receive link of a missing consumer group, which fails the start. When the refusal takes longer than those 3 seconds (a slow link), a missing consumer group passes the check; the running consumer then reports it, logged at ERROR and in `lastError()`, and reads nothing. While it listens the check holds one of the five readers Event Hubs allows per partition and consumer group. When another instance of the application already reads that partition, the service refuses the probe's reader (`LINK_STOLEN`, a reader without owner level next to the processor's), which shows that the consumer group exists: the check passes and logs it at INFO, so a second instance starts while the first one runs (`OwnershipLossTest`).

## Compatibility

Verified in CI against these Operaton versions: the CI matrix is derived from `compatibility` in `extension.yml` (`.github/scripts/compat-matrix.sh`), one job per minor with its pin in `compatibility/operaton-<minor>` (the latest patch of that minor). Pull requests into `main` build the newest minor only; pushes to `main` and `release` and pull requests into `release` build every one:

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against the Azure Event Hubs emulator 2.2.1 with Azurite 3.38.0 (Azure SDK for Java BOM 1.3.10: azure-messaging-eventhubs 5.22.1).

## Example

[`example/`](example/): a cold-chain monitor. Temperature readings from the event hub `telemetry` start one process instance each; a reading above 8 °C sends an alert to the event hub `alerts` after the commit and waits for the inspector's report from the event hub `inspections`, which is correlated by the shipment id.

Run it from `connectors/azure-eventhubs` with `docker compose -f example/compose.yaml up -d --wait`, wait for the emulator's log line `Emulator Service is Successfully Up` (`docker compose -f example/compose.yaml logs -f eventhubs`), then `./mvnw install -Dmaven.test.skip` and `./mvnw -pl example spring-boot:run`; the example's `EventTool` sends the walkthrough's events (`./mvnw -q -pl example compile exec:java -Devent.hub=telemetry -Devent.body='...'`). See its [README](example/README.md).

## Development

Ported code: `internal/LongText.java` is ported from CIB seven (Apache-2.0, `AgentResponseImpl` of `connect/ai-agent`) via the AI LLM connector of this repository; this copy is taken from the Azure Service Bus connector, which took it from the aws-dynamodb connector (the chain is in the file header). See `NOTICE` and `origin.yml`.

```bash
cd connectors/azure-eventhubs   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                  # needs Docker
./mvnw -B -pl azure-eventhubs-connector -am verify -Doperaton.version=2.0.0   # another minor: pins in compatibility/
```

The tests run against the real Azure Event Hubs emulator (`mcr.microsoft.com/azure-messaging/eventhubs-emulator:2.2.1`) with Azurite (`mcr.microsoft.com/azure-storage/azurite:3.38.0`) as its storage and as the checkpoint store, through Testcontainers, with an embedded Operaton engine. The emulator has no management API: the hubs and consumer groups are declared in the test's config JSON (at most 10 event hubs).

**Test credentials.** Every connection string and key written in the tests is fake and reaches no service: `SharedAccessKey=c2VjcmV0`, `SuperSecretKey123`, `TopSecretKey42`, `c2VjcmV0c2VjcmV0c2VjcmV0`, `top-secret-key`, `storage-top-secret` and the like in `AzureConnectionConfigTest`, `AzureConnectionTest`, `AzureConnectionRegistryTest`, `PluginLifecycleTest`, `SharedEnginePluginTest`, `AfterCommitCutOffTest`, `AfterCommitFailureTest` and the starter's `AzureEventHubsConnectorAutoConfigurationTest` (several exist only to prove that a key never shows up in a log or message). The keys `EmulatorSupport` uses come from the Testcontainers modules: the Event Hubs emulator's fixed `SAS_KEY_VALUE` and Azurite's well-known `devstoreaccount1` account key, both public development values published by Microsoft, not secrets.

**Licence terms.** Running the tests (and the example, see its README) starts Microsoft's Event Hubs emulator, whose image is licensed under [Microsoft's emulator licence](https://github.com/Azure/azure-event-hubs-emulator-installer/blob/main/EMULATOR_EULA.md), not under this repository's licence. The tests accept it on your behalf (`acceptLicense()`), and `compose.yaml` sets `ACCEPT_EULA=Y`. Azurite is MIT-licensed. Do not run them if you do not accept these terms.

Why this is not covered by `azure-service-bus` or `kafka`: Event Hubs consumers read partitions with offsets and keep their position in a **checkpoint** they store themselves (here in Blob storage, balanced between instances through ownership blobs), there is no per-event settlement, dead-letter queue or abandon, and the client speaks AMQP to one event hub per connection. The Service Bus connector's settlement model and the Kafka connector's protocol do not apply. (Users of the Kafka endpoint of Event Hubs can use the kafka connector.)

Design notes and best-guess decisions:

- **Source and licence.** Fresh implementation on the Azure SDK for Java (`azure-messaging-eventhubs` 5.22.1, `azure-messaging-eventhubs-checkpointstore-blob` 1.22.1, `azure-identity`, all MIT; versions from the `azure-sdk-bom`). The structure (plugin, connection registry, after-commit sender, source expressions) follows the Service Bus connector; the consumer's loop follows the Kafka connector (consume, hand to the engine, commit the position afterwards).
- **Checkpoint after commit.** The consumer uses `EventProcessorClient` with `BlobCheckpointStore` and `processEventBatch`; it stores the checkpoint only after the engine call of the last event of the round returned, with `updateCheckpointAsync().block(checkpoint-timeout)`: the SDK's `updateCheckpoint()` is the same call blocked without a bound, and a Blob storage that does not answer would hold the partition and the shutdown for ever.
- **Lost partitions.** The client (5.22.1, `PartitionPumpManager`) runs the rounds of a partition on one single-threaded scheduler and reports a lost ownership (`processPartitionClose` with `LOST_PARTITION_OWNERSHIP`) on that same thread, so only after the round in progress returned: a round blocked in a `BLOCK` retry cannot learn of the loss from the client. The round therefore reads the partition's ownership record itself (`CheckpointStore.listOwnership`, filtered on the partition, within `checkpoint-timeout`) before each retry and before the checkpoint, and compares it with `EventProcessorClient.getIdentifier()`; another owner, a released ownership or an own ownership older than `ownership-expiration` stops the round without a checkpoint (`PartitionLostException`, logged at WARN without event data, not counted as an error). Cost: one List Blobs request per round and per retry. `OwnershipLossTest` runs two processors on one consumer group against the emulator, one stuck in a `BLOCK` retry while the other takes its partition over, and checks that the new owner's checkpoint never goes back.
- **Failed rounds.** The client wraps an exception of the batch handler and never passes it to `processError`; it closes the partition and reports `LOST_PARTITION_OWNERSHIP` for it. So the consumer counts and logs a failed round itself (`errorCount()`, `lastError()`, ERROR log) and the close is logged neutrally ("after a failed round or a lost ownership"). The same close follows an error of the receive link (the client's `handleError` calls `processError`, then `close(LOST_PARTITION_OWNERSHIP)`, then drops the partition's pump: `PartitionPumpManager#handleError` and `#cleanup`, 5.22.1). The client's `renewOwnership` renews only partitions that still have a pump, so without help the closed partition waits until its ownership expires (`ownership-expiration`, then the next balancing cycle) before this or another instance claims it: 2 minutes and more with the defaults, which stalled the cold-chain example on a transient emulator error. `onPartitionClose` therefore releases the ownership record, for every close reason while the consumer is not stopping (the client also closes with `EVENT_PROCESSOR_SHUTDOWN` when a receive link completes; while `close()` stops the client the flag is already set and nothing is released, the client releases then; `PartitionPumpManager` 5.22.1 `lambda$startPartitionPump$3`), (`CheckpointStore.claimOwnership` with an empty owner id and the ETag that `listOwnership` returned, the same record the client writes for its partitions when it stops; a record another processor claimed meanwhile is left alone), which the balancer treats as free (`removeInactivePartitionOwnerships` drops records without owner) and claims in its next cycle. `PartitionRecoveryTest` shows it against the emulator (two failed rounds in a row on one partition while the other keeps flowing, the event handled once, the checkpoint not past it, all within a fraction of a 60 second `ownership-expiration`). The `onErrorDropped` lines of Reactor that accompany an emulator error come from the client's own receive link, not from this connector, which subscribes only in the sender and handles its errors there. A release that races with a renewal of the same record by the client's balancer loses on the ETag, the record is read again, and when it is still this instance's the release is tried once more; when that fails too, the log says so and the partition waits for the expiration. Tested by `PartitionRecoveryTest` (a stale ETag leaves a record that another processor claimed alone, a failing or timing-out store is logged and does not throw, a close while stopping does not release, any other close reason does).
- **The event id is a plain string variable.** `eventHubsEventId` does not go through `LongText`: the duplicate check queries it with `variableValueEquals`, which no JSON object value matches. So a deduplicating start route whose longest possible id (connection, subscription, event hub and consumer group names, a partition id of 10 and a sequence number of 20 characters, 5 separators) is longer than the `string-variable-limit` is refused when its consumer is built, naming the subscription; shorten the names or set `deduplicate: false`.
- **A missing sequence number fails loudly.** The service sets it on every event it delivers; an event without one fails the round with `IllegalStateException` (partition and subscription named) instead of being handled under a made-up number that deduplication would treat as an id.
- **Failed events are retried in place** (BLOCK) because Event Hubs cannot hold a single event back; `SKIP` is opt-in and logged. Both are decisions, not SDK behaviour.
- **Duplicates.** Deduplication uses a process variable and a runtime plus history query; it covers a crash between commit and checkpoint and a restart. It does not cover two instances racing on the same event: partition ownership does not prevent that during a rebalance, when the old owner can still be handling a round that the new owner reads again from the last checkpoint. It also needs a history level that keeps variables (see Delivery semantics).
- **Default start position LATEST** (the SDK's), tests and the example use `EARLIEST`.
- **One AMQP connection per event hub**, producers and processors are built per hub.
- **Batches.** The after-commit events of one command with the same hub and partition key go in `EventDataBatch` runs; a run that exceeds the batch size is split and keeps its order.
- **No blocking in the `COMMITTED` listener.** The listener only starts the asynchronous send; `AfterCommitFailureTest` shows the commit returns at once while the namespace does not answer.
- **Failures never carry process data.** Exception messages name destinations, ids, the AMQP error condition or the exception class, never payloads, property values, keys or connection strings.
- **Connector id `eventhubs-send`** is not `<name>-<operation>` (`azure-eventhubs-send`): it matches the sibling `servicebus-send` of the Azure Service Bus connector, which drops the vendor prefix the same way, so the two Azure connectors read alike in a model that uses both; the README, tests and example use this id.
- **Entra ID** (`fully-qualified-namespace`, `checkpoint-blob-endpoint`) uses `DefaultAzureCredential`. Covered offline: `EntraIdClientsTest` builds the producer, the processor and the checkpoint blob client from a namespace configuration with a token credential and no connection string, and checks that no connection string is involved. Not covered: a real token exchange and a connection to a namespace with it (the emulator accepts only a connection string), so whether the credential chain finds an identity in your environment shows only when the application starts.

Known limitations:

- **Bodies are UTF-8 text**; there is no binary or AMQP-typed body, and application properties are sent as text. Mitigation: send binary data as Base64 text (in a JSON field or as the whole body) and decode it in the process. An inbound body that is not valid UTF-8 is never altered: it is poison, logged at ERROR with its partition and byte offset (not its content), and `on-failure` applies (`BodyDecodingTest`).
- **Event hub, consumer group and partition management are not offered**; the hubs and groups must exist. Mitigation: create them with the Azure CLI (`az eventhubs eventhub create`, `az eventhubs eventhub consumer-group create`), Bicep or Terraform, next to the application's deployment. A missing event hub or checkpoint container stops the application at startup with the name; a missing consumer group usually does too (see the startup check above), otherwise the running consumer logs it at ERROR and reports it in `lastError()`.
- **Delivery is at-least-once in both directions, and no ordering is guaranteed between events sent after different commits** (the after-commit sends of two transactions run independently). Within one command, the events for one event hub and partition key keep their order. Mitigation: send the events that must stay in order from one task (one `messages` list), or give each event a version or sequence field (for example a counter in the process) that the consumer uses to put them in order or drop stale ones; use one `partitionKey` per ordering domain, so that they land in one partition.
- **`correlate-message` cannot deduplicate redelivered events** (there is no instance to hold the event id). A redelivered event (after a crash between the engine's commit and the checkpoint, or a rebalance) finds the instance no longer waiting: the engine call fails, logged at ERROR on every attempt, so the duplicate is visible; under `BLOCK` it stalls its partition until an operator acts. Mitigation: correlate with a key that identifies the event (for example a payment reference as a correlation key), so that a duplicate can never match a later wait of the same instance, and use `on-failure: SKIP` with a `max-attempts` that covers the normal wait for correlating subscriptions whose events can arrive twice; the skipped duplicate is logged at ERROR.
- **The checkpoint can still move back in a narrow window.** `BlobCheckpointStore.updateCheckpoint` (checkpointstore-blob 1.22.1) writes the checkpoint blob with `setMetadata` / `uploadWithResponse` and no `BlobRequestConditions`, so the write carries no ETag or ownership condition. The ownership read before the checkpoint narrows the window but cannot close it: if another instance claims the partition, handles a round and checkpoints it, all between this instance's ownership read and its checkpoint write (a few milliseconds), this instance's older position overwrites the newer one. Mitigation: delivery is at-least-once, so those events are delivered again; start routes drop the duplicates through `eventHubsEventId` (`deduplicate: true`), and correlating routes and processes must be idempotent (a business id in the event, checked by the process).
- **Duplicate starts during a rebalance.** The duplicate check of start routes is a query followed by the start, not a database constraint: while the old owner is still inside the engine call for an event (not committed yet), the new owner can read the same event, find no instance and start a second one. No cheap fix exists on the connector's side (the engine has no unique business key). Mitigation: make the start idempotent in the process, for example a first step that looks for another instance with the same `eventHubsEventId` or business key and ends, or a unique key in your own table written by the first service task.
- **A poison event stalls its partition under `BLOCK`** until an operator acts; with untrusted senders use `SKIP` (see Failure handling).
- No HTTP proxy or custom TLS settings per connection: use the JVM's `https.proxyHost`/`javax.net.ssl.*` properties or `transport: AMQP_WEB_SOCKETS`.
- The `DeliveryFailureHandler` of the Spring Boot starter is the logging one; provide your own `AzureConnectionRegistry` bean to change it.
- **Verified with the Azure SDK for Java `azure-messaging-eventhubs` 5.22.1 against the Event Hubs emulator 2.2.1**; behaviour of the cloud service that the emulator does not implement (for example Capture, schema registry, quota throttling) is not tested. Mitigation: run your processes once against your own namespace before production (a smoke test with a real connection and checkpoint store); the startup check runs against the real service on every start. A throttled send is retried by the SDK (`max-retries`, `retry-delay`) and, when it still fails, fails the task (`IMMEDIATE`; in an asynchronous continuation that becomes an incident after the job's retries) or reaches the `DeliveryFailureHandler` (`AFTER_COMMIT`, logged at ERROR by default); an error the client reports while receiving is logged at ERROR and counted in `errorCount()` / `lastError()`.
- **Ownership expiry depends on the clocks.** The round's own ownership check (Lost partitions above) compares the ownership blob's `Last-Modified` time, set by Blob storage, with this host's clock, as the SDK's load balancer does. A host clock ahead of the storage's by close to `ownership-expiration` makes the round stop without a checkpoint although the ownership is still valid (logged at WARN, "this processor's ownership expired"; the events are delivered again and start routes drop the duplicates); a clock behind lets the round go on after a real expiry until the owner id changes, which the check sees regardless of clocks. Mitigation: keep the hosts' clocks synchronised (NTP) and keep `ownership-expiration` far above the possible skew (the default is 2 minutes); repeated WARN lines about expired ownership on a healthy instance point at a skewed clock.

### Internal API

The connector uses these engine-internal types in `src/main`. The approval process of `docs/conventions/internal-api.md` covers plugins only, so this connector needs no approval; the list is here for transparency, so that a failing minor has one place to look (checked with `grep -rnE "import (static )?org\.operaton\.[a-z.]*\.impl\." */src/main --include='*.java'` and a search for the bare `impl.` prefix; the starter uses none). The behaviour that depends on them is tested on every supported minor (2.0, 2.1, 2.2).

| Type | Used for | Public alternative considered | Note |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `AzureEventHubsConnectorPlugin` | none: the plugin mechanism has no public base class | listed for transparency |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | walking the engine's plugins to find this plugin (`AzureConnectionRegistry#current`) | none | listed for transparency |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | plugin hooks; the engine's `beans` map for the delegate bean; whether a JSON serializer exists for long texts (`LongText`, `MessageHandler`, the delegate) | none | listed for transparency |
| `org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin` | finding this plugin inside a composite plugin (`AzureConnectionRegistry#current`) | none: the composite has no public interface | listed for transparency |
| `org.operaton.bpm.engine.impl.context.Context` | the configuration and command context of the running command (`AzureConnectionRegistry#current`, the delegate, `MessageSender`) and the BPMN execution of a connector call (`SendConnector`) | none: a connector and a delegate get no engine handle otherwise | listed for transparency |
| `org.operaton.bpm.engine.impl.context.BpmnExecutionContext` | the execution of a connector call, for the process properties of the event (`SendConnector`) | none: Connect hands a connector no execution | listed for transparency |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext`, `CommandContextListener` | collecting the after-commit events of one command into one ordered batch, and dropping the batch when the command closes or fails (`MessageSender`) | none: the public API has no command lifecycle hook | listed for transparency |
| `org.operaton.bpm.engine.impl.cfg.TransactionState` | sending on `COMMITTED` (`MessageSender`) | none: the transaction listener API is internal | listed for transparency |
| `org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl` | `executionsOnly()` for `correlate-message`, so that a correlation never starts a process; checked at startup (`MessageHandler#verifyEngine`), which fails the start when the engine's builder is another class | none: the public `MessageCorrelationBuilder` has no such switch | listed for transparency |
| `org.operaton.connect.impl.AbstractConnector`, `AbstractRequestInvocation`, `AbstractConnectorRequest`, `AbstractConnectorResponse` | the `eventhubs-send` connector, its request and response (`connector/`) | none: Connect's SPI offers these base classes for connectors, as every connector of this repository uses them | listed for transparency |
