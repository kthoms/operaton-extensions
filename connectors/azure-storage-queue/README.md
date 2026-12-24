# Azure Queue Storage connector

Sends messages to Azure Queue Storage after the engine transaction commits and starts processes or correlates messages from queue messages.

## When to use

- A process must **send a message to an Azure Queue Storage queue** (the work queue of an Azure Function, a job for a worker), and the message must only exist if the process state it announces was committed.
- Queue messages must **start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the message body (JSON). A message is deleted only after the engine call succeeded; after a failed call it becomes visible again after `retry-backoff` and, after `max-dequeue-count` receives, it moves to a poison queue.
- A process step must **receive, peek or delete** messages of a queue itself (a manual work-item pull).

Not for: exactly-once end to end (delivery is at-least-once, see below; Queue Storage assigns the message id itself, so there is no duplicate detection; use a transactional outbox when a lost message is not acceptable), ordered processing (Queue Storage gives no FIFO guarantee), messages above 64 KiB (the service limit; put the data in Blob Storage and send its address), topics, sessions and dead-letter queues of Azure Service Bus (use the Azure Service Bus connector of this repository), and Camunda 8 connectors (this is a fresh implementation for Operaton).

### Delivery semantics

| Side | Guarantee |
|---|---|
| Outbound, `AFTER_COMMIT` (default) | The send is started by a transaction listener on `COMMITTED`: nothing is sent when the transaction rolls back. The message is validated (queue name, size, encoding) while the task runs, so a bad message fails the task and rolls back. The listener runs while the engine still holds its database connection and the job thread, so it never waits for the service: the call is made asynchronously and its outcome is reported on a client thread, at most `call-timeout` plus the retries later. The commit and the send are not atomic: if the JVM dies in between, the account is unreachable for longer than `call-timeout`, or the plugin is closed and the service does not confirm a send still in flight, the message is lost. The failure is logged at ERROR (queue, HTTP status and error code, never the payload) and passed to the `DeliveryFailureHandler`, which must not block; it cannot reach the caller of the engine command, which has returned. The client retries transient errors (`max-tries`) and **Queue Storage has no duplicate detection**, so a message may arrive twice although the call reported a timeout: make consumers idempotent. |
| Outbound, `IMMEDIATE` | Sent synchronously inside the transaction; a failure fails the task; a rollback does not recall the message. The id the service assigned is stored as `<resultPrefix>MessageId`; a failure to store it never fails the step (the message is already sent and a retry would send it again): it is logged at **WARN** (queue, process instance and activity, never the id or the payload) and the variable stays unset, so read it with a null check. |
| Order | The after-commit messages of one engine command on one connection are sent one after another, in the order the process sent them. The queue itself does not guarantee order: a message that became visible again, or one a consumer receives in parallel, can overtake others. |
| Inbound | At-least-once. A message is deleted only after the engine call succeeded (or after it was moved to the poison queue or dropped as poison). A crash between the engine call and the delete, a delete the service does not apply, or an engine call that outlasts the `visibility-timeout` processes the message again. The connector does **not** extend the visibility timeout while a message is handled: size `visibility-timeout` for the slowest engine call. The engine does not reject a second instance with the same business key, so a redelivered `start-process` message starts a second instance unless the process checks for an earlier instance of its business key. A repeated correlation fails when nothing waits any more and the message ends in the poison queue. |

### Message size

The service accepts at most **64 KiB** per message (`max-body-bytes` defaults to 65 536 and cannot be raised above it). The limit applies to the text as stored: with `message-encoding: BASE64` the encoded form, which is a third larger. A larger message fails before it is sent, never truncated. Whether the service counts the XML-escaped form of text with `<`, `&` or `>` against the limit is not verified (the SDK sends the text as an XML element): keep texts with many such characters clearly below the limit or use `BASE64`.

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.azure-storage-queue</groupId>
  <artifactId>azure-storage-queue-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the plugin with the connect plugin, then close it after the engine:

```java
QueueConnectionConfig account = new QueueConnectionConfig();
account.setConnectionString(System.getenv("STORAGE_QUEUE_CONNECTION_STRING"));   // or endpoint + managed identity ...
AzureStorageQueueConnectorPlugin plugin = new AzureStorageQueueConnectorPlugin();
plugin.setConnections(Map.of("azure", account));
plugin.setSubscriptions(List.of(InboundSubscription.builder("claims")
    .queue("claim-filed").startProcess("claim-process").businessKey("$.claimId").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin));
// ... after the engine is closed: plugin.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.azure-storage-queue</groupId>
  <artifactId>azure-storage-queue-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

and configure at least one connection under `operaton.extensions.connector.azure-storage-queue.connections` (the application refuses to start without one; `enabled: false` switches the integration off). The starter brings `operaton-engine-plugin-connect`, which the Operaton starter registers, so the connector works in BPMN without further setup. Read the connection string or key from the environment (`account-key: ${STORAGE_QUEUE_KEY}`), never write it into a file that is committed.

Shared engine: put `azure-storage-queue-connector` and its dependencies (`azure-storage-queue`, `azure-storage-common`, `azure-identity`, `azure-core`, `azure-core-http-jdk-httpclient`, Reactor) into the shared `lib/`. The plugin's connections and subscriptions are objects, and the engine's `bpm-platform.xml` converts plugin properties only to `String`, `int`, `long`, `float` and `boolean`, so they cannot be set there: add a small subclass whose constructor calls `setConnections` (reading the key from the environment, so no secret sits in `bpm-platform.xml`) and `setSubscriptions`, put it in `lib/` too and name that class in `bpm-platform.xml`:

```java
public class PartnerQueuePlugin extends AzureStorageQueueConnectorPlugin {
    public PartnerQueuePlugin() {
        QueueConnectionConfig account = new QueueConnectionConfig();
        account.setConnectionString(System.getenv("STORAGE_QUEUE_CONNECTION_STRING"));
        setConnections(Map.of("partner", account));
    }
}
```

```xml
<plugin>
  <class>com.example.PartnerQueuePlugin</class>
  <properties>
    <property name="defaultConnection">partner</property>
  </properties>
</plugin>
```

The subclass is registered by its class name without properties for the connections (`SharedEnginePluginTest`). The connector finds its connections through the plugin of the engine that runs the task, so several engines in one JVM work. The plugin must be closed after the engine (a plain engine has no hook for it; call `close()` from the application's shutdown).

The Azure SDK brings its own Reactor and Azure Core versions; it uses the Jackson of the engine and the JDK HTTP client (no Netty). In an application server that provides other versions, use the isolation of the server's module system.

## Usage

### Send: connector `azure-storage-queue-send`

```xml
<serviceTask id="request" name="Request assessment">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="queue">assessment-requests</operaton:inputParameter>
        <operaton:inputParameter name="message">${claimService.assessmentRequest(execution)}</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>azure-storage-queue-send</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| Parameter | Meaning |
|---|---|
| `connection` | name of the connection; default: the default connection |
| `queue` | required: the queue, 3 to 63 characters of lower-case letters, digits and single hyphens |
| `message` | required: text; a map, list or bean is written as JSON, a Spin value as its JSON/XML text; at most `max-body-bytes` of the connection (larger fails, never truncates) |
| `visibilityTimeout` | optional ISO-8601 duration up to 7 days: the message is invisible for that long (a delay); default: visible at once |
| `timeToLive` | optional ISO-8601 duration such as `PT1H`, or `never`; default the service's 7 days |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |

Unknown parameters fail the connector call. The connection creates a client per queue name it sees and keeps it until it closes, so `queue` should name a fixed set of queues, not values derived from process data: a connection serves at most 256 distinct queue names and refuses more.

Output parameters of the connector: `deliveryMode`, `queue`, `confirmed` (`true` when the service accepted the message, `false` while an after-commit send is pending) and, only when `confirmed`, `messageId`.

### Receive, peek, delete: connectors `azure-storage-queue-receive`, `-peek`, `-delete`

| Connector | Parameters | Effect |
|---|---|---|
| `azure-storage-queue-receive` | `connection`, `queue`, `maxMessages` (1 to `max-receive-messages`, default 1), `visibilityTimeout` (1 second to 7 days, default 30 seconds) | takes up to `maxMessages` messages and hides them for `visibilityTimeout`; an empty queue is not an error |
| `azure-storage-queue-peek` | `connection`, `queue`, `maxMessages` | reads without hiding or counting; no pop receipt |
| `azure-storage-queue-delete` | `connection`, `queue`, `messageId`, `popReceipt` | deletes a received message; fails when the service no longer knows the message or the pop receipt (the visibility timeout ended and it was received again) |

Receive and peek return `queue`, `count`, `messages` (a JSON array of `messageId`, `popReceipt`, `body`, `dequeueCount`, `insertionTime`, `expirationTime`, `timeNextVisible`) and the fields `messageId`, `popReceipt`, `body`, `dequeueCount` of the first message (`null` when none). Delete returns `deleted`. A message the connection cannot decode or that is larger than `max-body-bytes` fails the call.

### Delegates

`operaton:delegateExpression="${azureStorageQueueSend}"`, `${azureStorageQueueReceive}`, `${azureStorageQueuePeek}` and `${azureStorageQueueDelete}` (Spring beans from the starter, expression beans registered by the plugin on plain engines), or `operaton:class` with `QueueSendDelegate`, `QueueReceiveDelegate` (a receive; peek is available as the expression bean or the connector) and `QueueDeleteDelegate` (they find the connections through the engine). The parameters are the same, given as local input parameters of the service task. The delegates reject **every local variable of the task** whose name looks like a credential or an endpoint (`token`, `password`, `secret`, `url`, `endpoint`, `connectionString`, `accountKey`, ...), not only the ones they read: a local variable named `url` that you set on the same task for another purpose fails the step, so rename it or set it outside the task. The point is that a secret or endpoint is configuration of the connection, never process data. The connectors have no such check: they reject every parameter they do not know. Results are process variables named `<prefix>Count`, `<prefix>Messages`, `<prefix>MessageId`, `<prefix>PopReceipt`, `<prefix>Body`, `<prefix>DequeueCount` for receive and peek, and `<prefix>MessageId` for an `IMMEDIATE` send; the prefix is the parameter `resultPrefix`, default `queue`. When a receive cannot store its results (see Long texts, or setting a variable fails), the messages it took are made visible again at once and the step fails. Receive is not idempotent: the SDK retries a call whose answer was lost (`max-tries`), which can hide the first batch until its visibility timeout and counts one more delivery.

### Receive into processes: subscriptions

A subscription polls one existing queue and per message does one of three things:

| `action` | Effect |
|---|---|
| `start-process` | starts a process instance of `process-definition-key` |
| `correlate-message` | correlates `message-name` with a **waiting** instance (receive task, intermediate message event), selected by business key and correlation keys. It never starts a process: when no instance waits, the engine call fails and the message is received again later, even if a message start event of the same name exists |
| `start-by-message` | starts a process through its message start event named `message-name`; never touches a waiting instance |

Values come from **source expressions**:

| Source | Value |
|---|---|
| `body` | the message body as text (decoded when the connection uses Base64) |
| `messageId`, `queue` | the id the service assigned, the queue |
| `insertionTime`, `expirationTime` | epoch milliseconds |
| `dequeueCount` | how often the message was received, this time included (1 on the first delivery) |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON body: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional: the value is then absent. **A configured business key and every correlation key must have a value**: an optional source that yields nothing there is poison as well, because starting or correlating without the key would widen the match. `correlate-message` needs a `business-key` or at least one correlation key. **Without `variables`, the whole body is set as the variable `payload`**; map the fields you need with `variables`. Redelivery can start a second instance: map `messageId` into a variable (`messageId: messageId`) and let the process check for an earlier instance with it where a duplicate start matters.

Failure handling:

- A message whose body is not valid Base64/UTF-8 or JSON where JSON is needed, that lacks a required value, whose JSON nests deeper than `max-json-depth` (default 64), that is larger than the connection's `max-body-bytes`, or whose variable cannot be stored is **poison**. `on-poison: poison-queue` (default) copies the text to the poison queue (`poison-queue`, default `<queue>-poison`, which must exist when the consumer starts, or be created with `create-queues`) and deletes the original; if the copy fails the original stays and is handled again. `on-poison: drop` logs it at ERROR (message id and reason, never the body) and deletes it, so it is lost. Queue Storage has no dead-letter queue, so poison handling is this copy.
- A message received more than `max-dequeue-count` times (default 5) is poison as well. This is the bound on retries of a message the engine keeps failing on.
- An **engine failure** (no process waits for the message, the process throws, optimistic locking) makes the message visible again after `retry-backoff` (default 10 s; it is set with the pop receipt, nothing waits in a thread). A message that arrives before the instance waits for it is thus retried about every `retry-backoff`: the longest wait it bridges is about `max-dequeue-count` x `retry-backoff`. Engine failures are logged at WARN with the message id and the exception class, never the text of the exception.
- An **unexpected exception** in the poller (not an engine failure) is logged at ERROR with its stack trace, which names the place and carries no message text; an engine `LinkageError` (a `NoSuchMethodError` of a delegate or an engine mismatch) or a `StackOverflowError` of a delegate is logged at ERROR with its stack and the message is retried like an engine failure. The message comes back after its visibility timeout or `retry-backoff`; the poller never loops silently. An `OutOfMemoryError` or another `VirtualMachineError` is logged at ERROR and ends the polling thread, as the JVM is dying.
- **Release gap.** The `receive` connector deletes nothing and cannot release messages when the output mapping or the surrounding transaction fails afterwards, and a delegate that sends or receives cannot undo it when a later step rolls back. Such messages reappear after the `visibility-timeout` with a higher dequeue count: nothing is handled twice by the poller, they are only delayed (and count towards `max-dequeue-count`).
- A **delete that fails** after the engine call (the visibility timeout ended, the service was unreachable) is logged at WARN; the message is delivered again.
- **Concurrency.** `concurrency` polling threads each receive up to `batch-size` messages (at most `max-receive-messages` of the connection) and handle them one after another. A message whose turn comes when less than the smaller of a tenth of its visibility timeout and 2 seconds is left is not handled: it is made visible again at once and logged at WARN, so that it is not handled twice. That receive still counted as a delivery (the dequeue count), so a batch that is too slow for its visibility timeout moves messages towards `max-dequeue-count` (a message poisoned that way names this in its reason, and every such release is logged at WARN): set `visibility-timeout` above `batch-size` x the time one engine call takes.
- **Shutdown** stops the pollers; the message in progress finishes (up to `shutdown-timeout`) and the rest of a received batch is made visible again at once. A handler still in the engine after `shutdown-timeout` is interrupted; its message comes back when its visibility timeout ends and the engine call runs again.
- A poller whose receive fails (account unreachable, key revoked) logs at WARN and retries with a growing pause up to 30 s; it does not stop.

### Long texts and the string-variable-limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on the other databases. The connector writes text into variables in two places, and both go through `LongText`, a per-connector copy of the helper that CIB seven uses for its AI agent connector: text up to `string-variable-limit` (default 2000, 1 to 4000; any other value stops the application at startup) is stored as a string, longer text as an object value in the JSON data format that reads back as the same string. That needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine.

- **Inbound.** The `variables` of a subscription (the default `payload` included). Without Spin JSON a message with a text over the limit is poison (reason `variable '<name>' cannot be stored`), nothing is started or correlated, and its payload is not logged. A correlation value over the limit is poison with Spin JSON as well: the stored variable would be a JSON object value, which no string equals.
- **Receive and peek delegates.** `<prefix>Messages` is a JSON array of all messages and is stored as a long text when it exceeds the limit, which a handful of messages do at once with the default 2000: **add Spin JSON, or receive one message at a time, or raise the limit up to 4000**. Without Spin the step fails, naming the limit but never the text, after it made the messages visible again.
- **Outbound.** The IMMEDIATE send's `<prefix>MessageId` (a 36 character GUID) goes through `LongText`: with a limit below 36 and no Spin JSON the id is not stored (logged at WARN, the message was sent and the step does not fail).

## Configuration

Spring Boot properties `operaton.extensions.connector.azure-storage-queue.*` (the plugin's setters have the same names in camel case, see `AzureStorageQueueConnectorPlugin`):

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | switches the starter off |
| `default-connection` | string | | connection used when a call names none; optional with exactly one connection |
| `string-variable-limit` | integer | `2000` | longest text the connector stores as a string variable, 1 to 4000; longer text is stored as a JSON object value (see Long texts). 2000 is the text column on Oracle; on the other databases you may raise it to 4000. Any other value stops the application at startup |
| `connections.<name>.connection-string` | string | | connection string of the account including the key or SAS token (for Azurite: the well-known development string). Never logged, never shown in an error; a setting that occurs twice is refused (the transport check and the SDK could read different occurrences). Cannot be combined with the settings below. The log names the kind of credential a connection uses (INFO, no values), which for a connection without any credential is the `DefaultAzureCredential` chain of the host |
| `connections.<name>.account-name`, `account-key` | string | | the account and its shared key |
| `connections.<name>.endpoint` | URL | derived from the account | `https://<account>.queue.core.windows.net`; Azurite: `http://127.0.0.1:10001/<account>` |
| `connections.<name>.sas-token` | string | | a shared access signature token for the account (queue service) |
| `connections.<name>.tenant-id`, `client-id`, `client-secret`, `authority-host` | string | | Microsoft Entra ID service principal (needs `endpoint` or `account-name`); `authority-host` for sovereign clouds |
| `connections.<name>.managed-identity` | boolean | `false` | managed identity (`client-id` selects a user-assigned one); with only `endpoint` or `account-name` set, the SDK's `DefaultAzureCredential` is used |
| `connections.<name>.message-encoding` | `TEXT` or `BASE64` | `TEXT` | `TEXT` (message text as is) or `BASE64` (the connector Base64-encodes what it sends and decodes what it reads, for other clients, such as Azure Functions with the default queue trigger, that expect Base64) |
| `connections.<name>.call-timeout` | duration | `30s` | longest a call may take, retries included; `1s` to `10m` |
| `connections.<name>.connect-timeout` | duration | `10s` | longest to connect; positive, at most `call-timeout` |
| `connections.<name>.max-tries` | integer | `3` | tries of a call, 1 to 10. A send retried after a lost answer can duplicate the message |
| `connections.<name>.retry-delay` | duration | `1s` | delay before the first retry, growing exponentially; positive and less than `call-timeout` |
| `connections.<name>.max-body-bytes` | integer | `65536` | largest message text sent or accepted, 1 to 65 536 |
| `connections.<name>.max-receive-messages` | integer | `32` | largest `maxMessages` or `batch-size`, 1 to 32 (the limit of the service) |
| `connections.<name>.startup-timeout` | duration | `60s` | longest the check of an inbound queue at startup may take; `1s` to `10m` |
| `connections.<name>.create-queues` | boolean | `false` | create a queue the connection uses when it does not exist (queues, poison queues). Needs permission to create queues; off, a missing queue fails the call or stops the application at startup |
| `connections.<name>.allow-insecure-http` | boolean | `false` | allow plain `http` to a host that is not a loopback address; credentials then travel in clear text |
| `consumer.shutdown-timeout` | duration | `30s` | wait for the message in progress on stop; `1ms` to `10m`; an out-of-range value stops the application at startup |
| `subscriptions[n].name` | string | required | unique name (threads, logs) |
| `subscriptions[n].connection` | string | default | connection |
| `subscriptions[n].queue` | string | required | the queue to receive from |
| `subscriptions[n].action` | enum | required | `start-process`, `correlate-message` or `start-by-message` |
| `subscriptions[n].process-definition-key` | string | | for `start-process` |
| `subscriptions[n].message-name` | string | | for `correlate-message` and `start-by-message` |
| `subscriptions[n].tenant-id` | string | | tenant of the process definition or the correlation target |
| `subscriptions[n].business-key` | source expression | | source expression of the business key |
| `subscriptions[n].correlation-keys.<variable>` | map of source expressions | | source expressions; the target must have the variable equal to the value (`correlate-message`) |
| `subscriptions[n].variables.<name>` | map of source expressions | `payload` = `body` | source expressions of the process variables |
| `subscriptions[n].body-format` | `JSON` or `TEXT` | `JSON` | `JSON` or `TEXT` (then only non-JSON sources are allowed) |
| `subscriptions[n].concurrency` | integer | `1` | polling threads, 1 to 64 |
| `subscriptions[n].batch-size` | integer | `10` | messages per receive, 1 to 32 and at most the connection's `max-receive-messages` |
| `subscriptions[n].visibility-timeout` | duration | `60s` | how long a received message stays hidden, 1 second to 7 days |
| `subscriptions[n].poll-interval` | duration | `2s` | pause after an empty receive, 10 ms to 5 min |
| `subscriptions[n].retry-backoff` | duration | `10s` | how long the message of a failed engine call stays hidden, `0` to 7 days |
| `subscriptions[n].max-dequeue-count` | integer | `5` | receives after which a message is poison, 1 to 1000 |
| `subscriptions[n].on-poison` | enum | `poison-queue` | `poison-queue` or `drop` |
| `subscriptions[n].poison-queue` | string | `<queue>-poison` | the poison queue; must differ from `queue` |
| `subscriptions[n].max-json-depth` | integer | `64` | deepest JSON nesting read from a body, 1 to 1000; deeper is poison |

Properties of the plugin that have no Spring Boot property (set them on `AzureStorageQueueConnectorPlugin`, for example in a plain engine configuration):

| Plugin property | Type | Default | Meaning |
|---|---|---|---|
| `deliveryFailureHandler` | `DeliveryFailureHandler` | logging handler | what happens when an after-commit send fails (the starter uses the logging one; provide your own `QueueConnectionRegistry` bean to change it) |
| `shutdownTimeoutMillis` | long | `30000` | the same as `consumer.shutdown-timeout`, in milliseconds (`shutdownTimeout` takes a `Duration`) |
| `autoStartConsumers` | boolean | `true` | start the subscriptions when the engine has been built; the starter sets `false` and starts them when the Spring context is ready |
| `registerDelegateBeans` | boolean | `true` | register `azureStorageQueueSend`, `azureStorageQueueReceive`, `azureStorageQueuePeek` and `azureStorageQueueDelete` in the engine's bean map, so that `${azureStorageQueueSend}` resolves in a plain engine |

**Reach of a process.** Endpoints and credentials come only from configuration (the endpoint and `authority-host` must be `http` or `https` URLs without user information, query or fragment). A process chooses only a connection name and a queue name that is checked against the naming rules of the service, at most 256 distinct names per connection; a local variable of a task named like a credential or an endpoint is refused.

Invalid configuration (no connection, two ways to authenticate, a malformed value, a subscription that mixes the settings of two actions) stops the application at startup, as does an inbound queue or poison queue that does not exist or cannot be read.

Queue operations never throw a BPMN error. Failures of a call become: a failed connector call or delegate step throws, so the engine creates an incident when the retries of the job or external task run out; the message carries the connection name, the operation, the HTTP status and the service's error code (for example `receive failed: HTTP 404 QueueNotFound`) and never the payload, keys or the service's response. There is no business outcome of Queue Storage to model; if you need one, wrap the call in a delegate of your own with an error boundary. A deleted queue is a failure (`HTTP 404 QueueNotFound`), not a "message gone": only `MessageNotFound` and `PopReceiptMismatch` count as gone.

The Azure SDK also logs failed calls itself, at ERROR, with the service's error body (no message text or key, but a request id). Set `logging.level.com.azure=OFF` to keep only this connector's shorter lines.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against Azurite 3.38.0 (queue service) with the Azure SDK for Java `azure-storage-queue` 12.32.2.

## Example

[`example/`](example/): an insurer's claim process. A `claim-filed` queue message starts it, a request goes to an assessment worker on the `assessment-requests` queue after the commit, the worker's answer on `assessment-results` is correlated with the waiting claim, and an approval or rejection notice is sent to `claim-notifications`. Run it from `connectors/azure-storage-queue` with `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip` and `./mvnw -pl example spring-boot:run`; see its README.

## Development

Ported code: `internal/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository (this copy is taken from the azure-service-bus connector), see `NOTICE` and `origin.yml`.

```bash
cd connectors/azure-storage-queue   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                     # needs Docker
./mvnw -B -pl azure-storage-queue-connector,azure-storage-queue-connector-spring-boot-starter -am verify -Doperaton.version=2.0.0   # another minor: pins in compatibility/
```

**Tested against** Azurite 3.38.0 (`mcr.microsoft.com/azure-storage/azurite`, the queue service only), Microsoft's Azure Storage stand-in, through Testcontainers, with an embedded Operaton engine (H2) for the connector and a PostgreSQL container for the example. Tests that cover a hanging account use a local socket server that accepts connections and never answers. Azurite speaks the real Queue Storage REST protocol, with its well-known development account and key (public, throwaway): the tests never call Azure. On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.

Design notes and best-guess decisions:

- **Source and licence.** Fresh implementation on the Azure SDK for Java (`azure-storage-queue`, `azure-identity`, both MIT; versions from the `azure-sdk-bom`), with the JDK HTTP client instead of Netty. The structure (plugin, connection registry, after-commit sender, inbound consumer, starter) follows this repository's `azure-service-bus` and `aws-sqs-sns` connectors; only `LongText` was copied.
- **Failures never carry process data or remote payloads.** Exception messages name the connection, the operation, the HTTP status and the service's error code (only a pattern of letters), or the exception class, never message text, keys, SAS tokens, queue names from process data or the service's response; the SDK's exceptions are not chained, because they quote the request URL (with a SAS token) and the response body. `QueueConnectionTest` and `SendEngineTest` check the messages with marker values.
- **No BPMN error.** A failed call is an exception, so an incident or a job retry; see Configuration.
- **Visibility instead of settle calls.** A failed engine call sets the message's visibility to `retry-backoff` with its pop receipt; the pollers never block waiting. The pop receipt changes with every receive, so a handler that outlived the visibility timeout cannot delete or reschedule the message: the delete returns "gone" and is logged at WARN.
- **Poison queue as the dead-letter queue.** Queue Storage has none. The poison text is copied before the original is deleted, so a crash leaves a duplicate rather than a loss.
- **Message encoding.** The SDK's own Base64 option is not used: the connector encodes and decodes itself (`message-encoding`), so a message that is not valid Base64 is poison with a clear reason instead of an SDK exception.
- **Startup check.** A consumer peeks its queue and poison queue when the engine starts and fails the start for a missing queue (unless `create-queues`), a revoked key or an unreachable account.
- **Correlation never starts a process.** `correlate-message` restricts the engine's `MessageCorrelationBuilder` to waiting executions with `MessageCorrelationBuilderImpl#executionsOnly()`; any other builder class fails the start. Tested with a real engine on all three minors.
- **No blocking in the `COMMITTED` listener.** The listener only calls the asynchronous client; nothing of the send runs on the job thread.
- **Entra ID** (`tenant-id`, `client-id`, `client-secret`, `managed-identity`, `DefaultAzureCredential`) is not covered by an automated test against Azure (Azurite accepts only a shared key or SAS); the tests cover the validation and that the credentials build without network, and the code only builds the credential and hands it to the SDK. Mitigation: validate the configuration in a staging account before production.

### Internal API

The connector uses these internal types of the engine, as the `azure-service-bus` and `aws-sqs-sns` connectors do; there is no public alternative:

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.interceptor.CommandContext`, `CommandContextListener`, `org.operaton.bpm.engine.impl.cfg.TransactionState` | run the send after the transaction committed | none: the public API has no transaction listener | n/a (the whitelist rule covers plugins) |
| `org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl` | `executionsOnly()`: correlate only to waiting executions | `MessageCorrelationBuilder` has no such restriction | n/a (the whitelist rule covers plugins) |
| `org.operaton.connect.impl.AbstractConnector`, `AbstractConnectorRequest`, `AbstractConnectorResponse`, `AbstractRequestInvocation` | the `azure-storage-queue-send`, `-receive`, `-peek` and `-delete` connectors | `org.operaton.connect.spi.Connector` and `ConnectorRequest` are public, but the base classes carry the request/response plumbing and the interceptor chain; the other connectors of this repository extend them as well | n/a (the whitelist rule covers plugins) |
| `org.operaton.bpm.engine.impl.context.Context`, `cfg.ProcessEngineConfigurationImpl`, `cfg.AbstractProcessEnginePlugin`, `cfg.ProcessEnginePlugin`, `cfg.CompositeProcessEnginePlugin` | the plugin mechanism, the current engine, finding the plugin | none | yes |

Known limitations:

- Bodies are text (UTF-8, or Base64 of it); there is no binary type. Messages have no headers or properties, so the connector adds no process properties.
- No ordering, no duplicate detection, no dead-letter queue, no visibility extension while a message is handled (size `visibility-timeout` for the slowest engine call).
- Queue management, queue metadata and access policies are not offered; with `create-queues` a queue is only created when missing.
- No HTTP proxy or custom TLS settings per connection: use the JVM's `https.proxyHost`/`javax.net.ssl.*` properties.
- The `DeliveryFailureHandler` of the Spring Boot starter is the logging one; provide your own `QueueConnectionRegistry` bean to change it.
- Verified with the Azure SDK for Java `azure-storage-queue` 12.32.2 against Azurite 3.38.0; behaviour of the cloud service that Azurite does not implement (for example the 64 KiB count of XML-escaped text, throttling limits) is not exercised by tests.
