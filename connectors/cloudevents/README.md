# CloudEvents connector

Emits CloudEvents 1.0 over HTTP (binary or structured mode) from BPMN after the engine transaction commits, and starts processes or correlates messages from CloudEvents received over HTTP, matched by event type and subject, with idempotency on the event id.

## When to use

[CloudEvents](https://cloudevents.io) is the vendor-neutral envelope that Knative, Azure Event Grid, Google Eventarc, EventBridge Pipes, Dapr and many in-house platforms use for events. This connector lets a process take part in such an event landscape without hand-written HTTP code:

- **Announce what happened.** A service task sends a CloudEvent (`com.acme.order.shipped`, subject, JSON data) to an HTTP endpoint (a broker's ingress, a webhook, another service), and only if the process state it announces was committed.
- **React to events.** An HTTP endpoint accepts CloudEvents and, by type and subject, starts a process (`com.acme.order.placed` starts `order-fulfillment`) or correlates a message to a waiting instance (`com.acme.payment.received` with subject `ord-1001` releases the order with that business key).
- **Be safe to retry.** Brokers redeliver. The receiver remembers `source` + `id` (per route) and answers a redelivery without starting anything twice.

Not for: other CloudEvents protocol bindings (Kafka, AMQP, MQTT, NATS: use the [Kafka](../kafka/) or [AMQP](../amqp/) connector, which move any payload including a CloudEvents-shaped one), batches of events (`application/cloudevents-batch+json` is refused with 415), CloudEvents 0.3 (only specversion 1.0), a transactional outbox (an event can be lost between the commit and the send, see below), verifying event signatures (CloudEvents defines none; the endpoint checks a shared bearer token and expects TLS from a reverse proxy), or calling arbitrary REST APIs (use the Operaton HTTP connector).

What it provides:

1. A framework-neutral core: `CloudEventTarget`, `CloudEventSender`, the `cloudevents` connector and delegate (outbound), `CloudEventRoute`, `CloudEventsHandler.handle(DeliveryRequest) -> DeliveryResponse`, idempotency stores (inbound).
2. A Spring Boot starter with the targets, the delegate bean and a servlet endpoint, configured by `operaton.extensions.connector.cloudevents.*`.
3. A small JDK `com.sun.net.httpserver` server for plain engines, off by default.

The event model and the HTTP protocol binding (binary and structured JSON) come from the [CloudEvents Java SDK](https://github.com/cloudevents/sdk-java) (Apache-2.0).

### Delivery semantics

| Side | Guarantee |
|---|---|
| Send, `AFTER_COMMIT` (default) | Queued by a transaction listener on `COMMITTED` and sent by the connector's own sender threads: nothing is sent when the transaction rolls back, and the committing thread (a job executor thread, a REST request) returns at once. It never waits for the receiver and never holds the engine's database connection while the receiver is down (the engine fires `COMMITTED` before it closes the connection, so a send inside the listener would). The commit and the send are not atomic: if the JVM dies in between, or the receiver stays unreachable through all attempts, the event is lost. The sender queue is bounded (`delivery.threads`, `delivery.queue-capacity`): an event that does not fit is reported at once. A failure is logged at ERROR and passed to the `DeliveryFailureHandler`. With `delivery.failure-mode: THROW`, an event that cannot be queued (queue full or sender closed) is also thrown to the caller of the engine command, although the process state is already committed. All events of one transaction are buffered and handed over by a single `COMMITTED` listener: each is queued or reported to the handler, and only then the first rejection is thrown (the others suppressed), so a rejected event never hides the later events of the same transaction. If the commit has started and another after-commit listener fails before ours runs, the events are never queued although the commit may stand: each is logged at ERROR and passed to the handler (`onRejected`). A send that fails on a sender thread is only logged in both modes, because the command has completed by then. On shutdown the sender threads finish queued sends for `delivery.shutdown-timeout` (10 s); events still unsent after that are logged at ERROR with their type, id and target (never the data) and each is passed to the failure handler (`onFailure`, "not sent: the engine shut down"), so a handler that writes an outbox can replay them. **On a plain engine, call `plugin.close()` after closing the engine** (a shutdown hook is enough): the sender threads are daemons, so a JVM that exits without it loses the queued events without any log line. With Spring the starter closes the plugin after the engine. |
| Send, `IMMEDIATE` | Sent synchronously inside the task, with the receiver's HTTP status as output `status`; a failure fails the task (retry, incident, boundary error); a rollback does not recall the event, and a retried job sends it again. |
| Retries | A request that fails with an I/O error (including a timeout) or the status 408, 425, 429, 500, 502, 503 or 504 is repeated with exponential back-off, up to `max-attempts` (default 3), with the same event id: delivery is at-least-once and receivers deduplicate on `source` + `id`. Any other non-2xx status (400, 401, 403, 404, 410, ...) fails at once. A timeout also counts as an I/O error, and it covers the answer's body as well: a receiver that accepted the event (2xx headers) but then stalls the body is retried like one that never answered, so the event can be delivered more than once. Every attempt carries the same `id` and `source` (the event is built once), so receivers that de-duplicate on `source` + `id` drop the repeat. The sending thread sleeps between attempts; with the defaults one send occupies a sender thread for up to about 3 x 10 s plus 1.5 s. Timeouts and back-offs are capped at one minute each and `max-attempts` at 10, so a send is bounded by 10 x (1 min + 1 min). |
| Receive | At-least-once. An event whose process start or message correlation fails releases its idempotency claim, so the sender's retry is processed. A redelivery that arrives while the first delivery is still being processed is not acknowledged as a duplicate (the first one may yet fail): it is answered 503 with `Retry-After` and the sender retries; only a delivery whose first attempt has finished is a duplicate (200 or 409, with the instance id). A crash between the engine call and the idempotency record can process the event again after `processing-timeout`: make starts idempotent (business key) and correlation tolerant. |

## Installation

Spring Boot (servlet web application with the Operaton starter):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.cloudevents</groupId>
  <artifactId>cloudevents-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

The starter brings `operaton-engine-plugin-connect`, which the Operaton starter registers, so the `cloudevents` connector works in BPMN without further setup. Configure at least one target (to send) and/or enable the inbound endpoint (to receive).

Plain engine (core only; the CloudEvents SDK with its Jackson format is the only third-party dependency, Jackson is provided by the engine):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.cloudevents</groupId>
  <artifactId>cloudevents-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

Register the plugin after the connect plugin and close it after the engine (`close()` stops the server, drains the sender threads of `AFTER_COMMIT` events, bounded by `afterCommitShutdownTimeoutMillis`, and releases the HTTP clients' threads; skip it and queued events are lost at JVM exit; with Spring the starter closes it on shutdown):

```java
CloudEventsConnectorPlugin cloudEvents = new CloudEventsConnectorPlugin();
cloudEvents.setTargets(List.of(CloudEventTarget.builder("crm")
    .url("https://crm.example.com/events").bearerToken(System.getenv("CRM_TOKEN"))
    .defaultSource("/operaton/orders").build()));
cloudEvents.setRoutes(List.of(CloudEventRoute.builder("orders")
    .type("com.acme.order.placed").processDefinitionKey("order-fulfillment").businessKey("$.orderId").build()));
cloudEvents.setToken(System.getenv("CLOUDEVENTS_TOKEN"));
cloudEvents.setServerEnabled(true);                     // JDK server on 127.0.0.1:8088/operaton-cloudevents
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), cloudEvents));
// ... after the engine is closed: cloudEvents.close();
```

The delegate is the expression bean `cloudevents` (registered by the plugin on engines that resolve beans from `getBeans()`). In a servlet container without Spring, call `plugin.getHandler()` from your own servlet: read the body with `handler.readBody(in)` and pass a `DeliveryRequest`. The Operaton Connect SPI keeps connectors in a JVM-wide registry: the `cloudevents` connector uses the targets of the last plugin started in the JVM.

Shared engine: put `cloudevents-connector` and its dependencies (`cloudevents-api`, `cloudevents-core`, `cloudevents-http-basic`, `cloudevents-json-jackson`, all 5.1.0; `jackson-core` and `jackson-databind` are expected from the engine's own class path, like `slf4j-api`) into the shared `lib/` and add `io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin` as a process engine plugin in `bpm-platform.xml`. `bpm-platform.xml` converts plugin properties only to text, `int`, `long`, `float` and `boolean`, so `targets` and `routes` (lists of objects), `allowedOrigins` (a list), `deliveryFailureMode` and `onDuplicate` (enums) and the handler and store objects cannot be set there: add a small subclass of `CloudEventsConnectorPlugin` whose constructor calls `setTargets` (and `setRoutes`, `setAllowedOrigins`, `setDeliveryFailureMode`, ..., with secrets from environment variables for example), and name that subclass in `bpm-platform.xml`; the scalar settings (`defaultTarget`, `token`, `afterCommitThreads`, `stringVariableLimit`, ...) can stay plugin properties there.

## Usage

### Sending: connector `cloudevents`

```xml
<serviceTask id="announce" name="Announce shipment">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="type">com.acme.order.shipped</operaton:inputParameter>
        <operaton:inputParameter name="subject">${orderId}</operaton:inputParameter>
        <operaton:inputParameter name="data">
          <operaton:map>
            <operaton:entry key="orderId">${orderId}</operaton:entry>
            <operaton:entry key="carrier">${carrier}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:outputParameter name="eventId">${id}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>cloudevents</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| Parameter | Meaning |
|---|---|
| `type` | required: the event type |
| `target` | name of a configured target; optional when there is a default (a single target is the default) |
| `source` | URI reference; defaults to the target's `default-source`; one of the two is required |
| `id` | defaults to a random UUID. Set a deterministic one (for example the order id plus the event kind) when a retried job must produce an event that receivers recognise as the same |
| `subject` | optional |
| `time` | ISO-8601 text with offset, `Date`, `Instant`, `OffsetDateTime` or `ZonedDateTime`; defaults to now |
| `data` | text (sent as is, validated as JSON when the content type is JSON), `byte[]` (as is), or a map, list, number, boolean or Jackson node (serialized to JSON) |
| `dataContentType` | default `application/json`; serialized data needs a JSON type (`application/json` or `+json`) |
| `dataSchema` | optional URI |
| `extensions` | map of extension attributes: names of 1-20 lower-case letters and digits (not a context attribute name), values text, boolean, 32-bit integer, URI, timestamp or bytes |
| `processContext` | `true` adds the extension attributes `processinstanceid`, `processdefinitionkey`, `businesskey` and `activityid` |
| `mode` | `BINARY` (attributes in `ce-*` headers, data as the body) or `STRUCTURED` (one `application/cloudevents+json` document); defaults to the target's `mode` |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |

Outputs (response parameters of the connector): `id`, `type`, `source`, `target`, `mode`, `deliveryMode`, and `status` (the receiver's HTTP status, `IMMEDIATE` only). Unknown parameters, a missing `type`, an invalid extension, data that does not fit its content type and an unknown target fail the task with a message that names the parameter.

### Sending: delegate

`operaton:delegateExpression="${cloudevents}"` (the Spring bean from the starter, the expression bean of the plugin on plain engines) with the parameters above as input parameters of the service task. The outputs become local variables named `cloudevents` plus the capitalized output name: `cloudeventsId`, `cloudeventsStatus`, ... for output parameters to map out.

```xml
<serviceTask id="announce" operaton:delegateExpression="${cloudevents}">
  <extensionElements><operaton:inputOutput>
    <operaton:inputParameter name="type">com.acme.order.shipped</operaton:inputParameter>
    <operaton:inputParameter name="data">{"orderId":"${orderId}"}</operaton:inputParameter>
  </operaton:inputOutput></extensionElements>
</serviceTask>
```

Input parameters of a delegate task are stored as local variables of the activity, so use text for `data` (as above) or make sure your engine can serialize a map as a variable; the connector does not store its parameters and takes maps directly.

### Receiving: routes

The endpoint accepts `POST` of one CloudEvent per request, binary (`ce-*` headers) or structured (`application/cloudevents+json`), and picks the first route (in the order of declaration) whose `type` matches and, when the route has a `subject`, whose subject matches. A pattern is an exact text or a glob where `*` stands for any characters (`com.acme.order.*`, `order/*`).

| Route target | What it does | Answer |
|---|---|---|
| `process-definition-key` | starts an instance of that definition | 202 with the instance id |
| `message-name` with `business-key` and/or `correlation-keys` | correlates the message to the waiting instance that has them; a required value missing from the event is 422, never a wider correlation | 200 with the instance id |
| `message-name` alone | starts a process through its message start event | 202 |

Exactly one of `process-definition-key` and `message-name`. Business key, correlation keys and variables are source expressions over the event:

| Source | Value |
|---|---|
| `id`, `type`, `source`, `subject`, `time`, `datacontenttype`, `dataschema`, `specversion` | the context attribute as text (`time` in ISO-8601) |
| `ext:<name>` | an extension attribute (text, boolean, or a number for integers) |
| `data` | the data as UTF-8 text |
| `$`, `$.a.b[0]`, `$['a.b']` | a path in the JSON data (an event without `datacontenttype` counts as JSON): text, number or boolean for scalars, compact JSON text for objects and arrays |
| `const:<text>` | a constant |

A trailing `?` makes a source optional; a missing required value is a 422 and nothing starts. Without `variables`, the process variables `cloudEventId`, `cloudEventType`, `cloudEventSource`, `cloudEventSubject`, `cloudEventTime` and `cloudEventData` (the data as text) are set.

```yaml
operaton:
  extensions:
    connector:
      cloudevents:
        inbound:
          enabled: true
          token: ${CLOUDEVENTS_TOKEN:}          # required, or allow-unauthenticated: true
          routes:
            order-placed:
              type: com.acme.order.placed
              process-definition-key: order-fulfillment
              business-key: $.orderId
              variables: { customer: $.customer, quantity: $.quantity }
            payment-received:
              type: com.acme.payment.received
              message-name: payment_received
              business-key: subject
```

What the sender sees:

| Status | Meaning |
|---|---|
| 202, 200 | started, correlated |
| 200 (or 409) | duplicate: an event with this `source` and `id` was received before and its first delivery has finished (`on-duplicate`); the body carries the instance id of the first delivery, when it has one |
| 400 | not a valid CloudEvent 1.0 (a required attribute is missing, an attribute is malformed, specversion is not 1.0) |
| 401, 403 | no bearer token, wrong bearer token |
| 404 | no route matches the type and subject (`no_route`), or no instance waits for the event's business key and correlation keys (`no_correlation_target`: the sender should retry later) |
| 405, 413, 415, 422 | method not POST/OPTIONS, body above `max-body-size`, batch or not a CloudEvent, the event does not fit the route's mapping (also: a correlation key longer than `string-variable-limit`, a business key longer than 255 characters) |
| 409 | more than one instance waits for the event's business key and correlation keys (`ambiguous_correlation_target`) |
| 500 | the route's target cannot be reached (`target_not_found`): no active process definition for the key or the start message, or several (one per tenant: set the route's `tenant-id`; the log under the `errorId` says which). The body carries only the generic code and an `errorId`; the process definition key, message name and tenant layout are never in a response, only in the ERROR log under that `errorId`. Or the engine failed the event (`engine_failure`; the `errorId` in the body is in the log). Or a mapped text longer than `string-variable-limit` could not be stored because the engine has no Spin JSON (`internal_error`, with an `errorId`; the explanation is only in the log under it): the sender retries and the event is processed once Spin is added |
| 503 | with `Retry-After`: a retry may succeed (`engine_unavailable`: optimistic locking, transient database failure; `idempotency_store_unavailable`; `delivery_in_progress`: the first delivery of this event is still being processed) |

**No response body carries a message name, business key, correlation key, process definition key or tenant hint**: the 404 `no_correlation_target`, 409 `ambiguous_correlation_target` and 500 `target_not_found` bodies hold a generic text and an `errorId`, and the details are in the log under that `errorId` (WARN for 404/409, ERROR for 500). The status is decided by what the engine's state says (how many instances wait for the message, which definitions start on it, whether the definition exists), never by the wording of an engine message, so it is the same on every supported Operaton minor. A route that correlates (business key and/or correlation keys) never starts an instance, even when the same message also has a message start event: with no waiting instance it answers 404. Engine error messages are never returned to the sender; tokens and event data are never logged, and a JSON parse error names only the exception class, line and column, never a fragment of the input (the same goes for the exception of a failed `data` parameter on the sending side).

**Large data.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`, which is `NVARCHAR2(2000)` on Oracle and 4000 characters wide on PostgreSQL, MySQL, MariaDB, SQL Server, DB2 and H2; a longer value fails the command inside the engine and the sender would retry it forever. A mapped text longer than `string-variable-limit` (default 2000; see [Long texts](#long-texts-and-the-string-variable-limit)) is therefore stored as a JSON object value that reads back as the same string, which needs Spin JSON in the engine; without it the receiver answers `500 internal_error` with an `errorId` (the sender retries; the explanation, with the variable and the lengths but never the value, is in the log under the `errorId`) before anything is claimed or started. This includes the default `cloudEventData` variable (the data as text): for events with bigger data declare the `variables` of the route and map only the parts the process needs (`$.orderId`, ...) instead of relying on the default set. The business key is limited to 255 characters, the engine's column.

**Webhook validation.** An `OPTIONS` request with the header `WebHook-Request-Origin` (the abuse protection handshake of the CloudEvents HTTP webhook specification, used by Azure Event Grid and others) is answered with `WebHook-Allowed-Origin` and `WebHook-Allowed-Rate: *` when the origin is allowed (`allowed-origins`, empty: any origin, and an empty list logs a WARN at startup: configure the origins of your senders in production). The asynchronous variant (`WebHook-Request-Callback`) is not supported.

### Long texts and the string-variable-limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on the other databases. The connector writes text into variables in two places, and both go through `LongText`, a per-connector copy of the helper that CIB seven uses for its AI agent connector: text up to `string-variable-limit` (default 2000, 1 to 4000; any other value stops the application at startup) is stored as a string, longer text as an object value in the JSON data format that reads back as the same string. That needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine.

- **Inbound.** The `variables` of a route (the default `cloudEventData` included). Without Spin JSON an event with a text over the limit is answered `500 internal_error` with an `errorId` (a missing engine capability, not bad input: the sender retries and the event is processed once Spin is added); the explanation, naming the variable and the lengths but never the value, is only in the log under the `errorId`, and nothing is claimed, started or correlated. A **correlation key** over the limit is a 422 (`unmappable_event`) with or without Spin, naming the key and the lengths: a text that long is stored as a JSON object value, which no string equals, so the correlation could never match. A business key over 255 characters stays a 422. An engine whose configuration is not a `ProcessEngineConfigurationImpl` (it cannot say whether it can store a JSON object value) stops the startup of the endpoint.
- **Outbound.** The delegate stores its outputs `cloudeventsId`, `cloudeventsType`, `cloudeventsSource`, `cloudeventsTarget`, `cloudeventsMode` and `cloudeventsDeliveryMode` (`cloudeventsStatus` is a number). The `type`, `source`, `target` and `id` you passed are your own input handed back and the modes are enum names, so they are stored as they are, never converted. What the connector builds itself goes through `LongText`: an id it generated (a random UUID of 36 characters, when you passed none), a `source` taken from the target's `default-source` (you passed none) and a `target` that is the default target (you passed none). Those are known before the event is sent, so one longer than `string-variable-limit` (an id only with a limit below 36; a source or target name longer than the limit you configured) is refused before the request when the engine has no Spin JSON (a failure to store the result after an `IMMEDIATE` send would make every job retry send the event again); a value that fits is never refused, so the defaults need no Spin unless you configure a `default-source` or a target name longer than `string-variable-limit`. The connector (Connect API) returns its outputs to the output mapping of the modeller, which stores them.

### Upgrading from 0.1.x and 0.2.x

`inbound.max-variable-length` (Spring Boot) and the plugin setter `setMaxVariableLength` no longer set anything. Setting the property **stops the application at startup** and the setter throws an `IllegalArgumentException` that says it was replaced (they are refused so that they are not ignored silently; a `bpm-platform.xml` that still sets `maxVariableLength` fails with that message): remove it. It is replaced by the connector-wide `string-variable-limit` (1 to 4000, default 2000). In 0.1.x the default of `inbound.max-variable-length` was 4000 (values above 4000, accepted up to 4,000,000, now stop the start); in 0.2.x it was 2000 (range 1 to 4000, the same as the new default): on a database other than Oracle, set `string-variable-limit` to 4000 to keep the 0.1.x behaviour, and the receiver keeps storing every text up to 4000 characters as a plain string. The behaviour above the limit changed as well: a mapped text over the limit was a 422 in 0.1.x and 0.2.x; it is now stored as a JSON object value (reads back as the same string), which needs Spin JSON in the engine; on an engine without Spin the event is a 500 `internal_error` that the sender retries, not a 422. Removed public API: `CloudEventsHandler.DEFAULT_MAX_VARIABLE_LENGTH` (0.1.x and 0.2.x), `CloudEventsHandler.MAX_VARIABLE_LENGTH_LIMIT` (0.2.x), `CloudEventsHandler.Builder#maxVariableLength` (0.1.x and 0.2.x) and `CloudEventsConnectorProperties.Inbound#getMaxVariableLength` (0.1.x and 0.2.x); use `stringVariableLimit` of the builder and the plugin.

## Configuration

Spring Boot properties `operaton.extensions.connector.cloudevents.*` (the plugin's setters have the same names in camel case, see `CloudEventsConnectorPlugin`):

| Property | Default | Meaning |
|---|---|---|
| `targets.<name>.url` | required | absolute `http` or `https` URL events are POSTed to; no user info |
| `targets.<name>.bearer-token` | none | sent as `Authorization: Bearer`; a secret, never logged. Refused over plain `http` to a host that is not a loopback address unless `allow-insecure-http` |
| `targets.<name>.headers.<header>` | none | extra request headers (secrets possible); `ce-*`, `Content-Type` and `Content-Length` are reserved |
| `targets.<name>.default-source` | none | `source` of events that name none |
| `targets.<name>.mode` | `BINARY` | `BINARY` or `STRUCTURED` for events that name none |
| `targets.<name>.connect-timeout` | `5s` | at most `1m` |
| `targets.<name>.request-timeout` | `10s` | per request, covering the whole exchange: the response headers and the complete body; at most `1m` |
| `targets.<name>.max-attempts` | `3` | requests per event, 1-10 |
| `targets.<name>.initial-backoff`, `.backoff-multiplier`, `.max-backoff` | `500ms`, `2.0`, `10s` | retry pauses, each pause at most `1m` |
| `targets.<name>.allow-insecure-http` | `false` | allow credentials over plain `http` to a non-loopback host |
| `default-target` | the only target | used when a task names none |
| `delivery.failure-mode` | `LOG` | `LOG` or `THROW`: for an after-commit event that cannot be queued (queue full) `THROW` also throws to the caller of the committed command; a failed send is logged in both Upgrading from 0.1.x: with `THROW`, when several events of one transaction were rejected, only the first was thrown and the later ones were neither queued nor reported to the handler; now every event is queued or reported and the first rejection is thrown with the others as suppressed exceptions (catch `CloudEventDeliveryException` and read `getSuppressed()`). |
| `delivery.threads` | `4` | sender threads of `AFTER_COMMIT` events, 1-256 |
| `delivery.queue-capacity` | `1000` | events waiting for a free sender thread, 1-1000000; a full queue is a failure (see `failure-mode`) |
| `delivery.shutdown-timeout` | `10s` | how long shutdown waits for queued and running sends (at most `5m`); the rest is logged at ERROR and dropped |
| `inbound.enabled` | `false` | expose the endpoint (a public endpoint: off unless asked) |
| `inbound.path` | `/operaton-cloudevents` | starts with `/`, no trailing `/` |
| `inbound.token` | none | the bearer token senders must present; never logged. The endpoint does not start without it unless `allow-unauthenticated` |
| `inbound.previous-token` | none | still accepted while senders switch to a new token |
| `inbound.allow-unauthenticated` | `false` | explicitly allow events without a token |
| `inbound.max-body-size` | `1MB` | larger bodies are 413 |
| `string-variable-limit` | `2000` | longest text the connector stores as a string variable (mapped inbound values; the delegate's generated event id, defaulted source and default target name), 1 to 4000; longer text is stored as a JSON object value (see [Long texts](#long-texts-and-the-string-variable-limit)). 2000 is the text column on Oracle; on the other databases you may raise it to 4000. Any other value stops the application at startup. Replaces `inbound.max-variable-length` of 0.1.x and 0.2.x, which is refused when set (see [Upgrading from 0.1.x and 0.2.x](#upgrading-from-01x-and-02x)). |
| `inbound.on-duplicate` | `OK` | `OK` (200) or `CONFLICT` (409) for a duplicate event |
| `inbound.allowed-origins` | empty | origins that may pass the validation handshake; empty: any, with a WARN at startup |
| `inbound.idempotency.store` | `memory` | `memory` (one JVM, lost on restart, capped at 100000 keys) or `jdbc` (the engine's data source) |
| `inbound.idempotency.ttl` | `24h` | how long an event id is remembered after a successful delivery |
| `inbound.idempotency.processing-timeout` | `5m` | how long a claimed, unfinished delivery blocks its duplicates |
| `inbound.idempotency.table-name` | `OPERATON_CLOUDEVENTS_IDEMPOTENCY` | JDBC store table |
| `inbound.idempotency.initialize-schema` | `false` | JDBC store: create the table when missing (otherwise run `cloudevents-idempotency.sql`, Oracle: `cloudevents-idempotency-oracle.sql`, from the jar) |
| `inbound.routes.<id>.type` | required | event type: exact or glob |
| `inbound.routes.<id>.subject` | any | subject pattern |
| `inbound.routes.<id>.process-definition-key` / `.message-name` | | the target, exactly one |
| `inbound.routes.<id>.tenant-id` | none | tenant of the definition or message |
| `inbound.routes.<id>.business-key` | none | source of the business key |
| `inbound.routes.<id>.correlation-keys.<variable>` | none | sources the target's variables must equal |
| `inbound.routes.<id>.variables.<variable>` | the `cloudEvent*` set | sources of the variables to set |

Plain engine plugin properties: `targets`, `defaultTarget`, `deliveryFailureMode`, `deliveryFailureHandler`, `afterCommitThreads`, `afterCommitQueueCapacity`, `afterCommitShutdownTimeoutMillis`, `registerDelegateBean`, `routes`, `token`, `previousToken`, `allowUnauthenticated`, `idempotencyStore`, `idempotencyTtlMillis`, `processingTimeoutMillis`, `onDuplicate`, `maxBodySize`, `stringVariableLimit`, `allowedOrigins`, `serverEnabled`, `serverHost` (`127.0.0.1`), `serverPort` (`8088`), `serverPath`, `serverThreads`, `serverRequestTimeoutMillis` (`10000`). The JDK server disconnects a client that takes longer than the request timeout to send the request body, so a stalled client cannot hold a worker thread; the time it spends on the request line and headers is not bounded by the connector (bound it in the reverse proxy, for example nginx `client_header_timeout`, or with the JDK system property `sun.net.httpserver.maxReqTime`).

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The starter is built against the Spring Boot version of the parent POM. The CloudEvents SDK is 5.1.0 (Java 17).

## Example

[`example/`](example/): an order fulfilment service on Spring Boot and PostgreSQL. A CloudEvent `com.example.shop.order.placed` starts the process, which reserves stock and waits for a `com.example.shop.payment.received` event (correlated by the subject); it then announces `order.shipped` (or `order.rejected` through a boundary error when the stock is short) as a CloudEvent to a notifications service.

## Development

Ported code: `internal/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository (this copy is taken from the aws-dynamodb connector), see `NOTICE` and `origin.yml`.

```bash
cd connectors/cloudevents   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                                  # example IT needs Docker
./mvnw -B -pl cloudevents-connector -am verify -Doperaton.version=2.1.6   # another Operaton version
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The engine tests use an embedded engine on H2 and WireMock as the receiving HTTP endpoint (a CloudEvents receiver is an arbitrary REST endpoint); the round-trip test sends events from a process to the plugin's own JDK server over real HTTP; the example IT runs against PostgreSQL in Testcontainers. Tests build hand-written binary and structured requests next to SDK-written ones, so the wire format is not asserted only against the SDK that wrote it.

Design decisions and best guesses:

- **SDK:** `cloudevents-core`, `cloudevents-http-basic` and `cloudevents-json-jackson` 5.1.0 (Apache-2.0) own the event model and the binary/structured encoding. They are transport-neutral (`HttpMessageFactory` reads and writes header maps and byte arrays), so sending uses the JDK `java.net.http.HttpClient` and receiving uses the same servlet/JDK-server shape as the [webhook connector](../webhook/); no HTTP client library is added. The SDK's Jackson modules follow the engine's Jackson (`provided`).
- **Structure:** the inbound side mirrors the webhook connector (handler, request/response types, idempotency stores, JDK server, controller), the outbound side mirrors the Redis connector (connector id plus delegate bean, `AFTER_COMMIT` by a transaction listener, a failure handler). Each extension is self-contained, so the idempotency store classes are copies of the webhook connector's with another table name (`OPERATON_CLOUDEVENTS_IDEMPOTENCY`); nothing is shared across extensions and nothing is ported from another project.
- **One endpoint, routes by event attributes:** CloudEvents receivers take every event at one URL, so routes match on `type` and `subject` (first match wins), not on a URL segment as the webhook connector does.
- **Idempotency key** is the SHA-256 of `source` + `id`, as the specification defines the identity of an event, stored under the route id: the same event matching a different route (after a route was renamed, reordered or added ahead) is not recognised as a duplicate. A completed duplicate answers 200 by default because event brokers retry on any non-2xx; `CONFLICT` is available. A duplicate of a delivery that is still in flight is never acknowledged: it is a 503 with `Retry-After`. A claim is owned by the delivery that made it (a token), and a late failure of a slow delivery frees only its own claim, never another delivery's or a completed one. `complete` is not guarded by the claim token: a late success of a delivery whose claim expired marks the key done even if another delivery has claimed it since. That is by design (the same event was processed, so its retry is a duplicate); set `processing-timeout` above the longest expected engine call. If the JDBC store's connection fails to close after a claim was inserted, the claim is released at once (a failing release is logged at ERROR) and the delivery is answered 503 with `Retry-After`.
- **A message route never correlates more widely than configured:** a business key or correlation key that the event lacks is a 422 instead of falling back to "any instance waiting for the message".
- **Targets are named and configured, not given per event:** a process cannot choose a URL or send credentials, so the process model cannot be turned into an SSRF or token-exfiltration tool by a variable. Redirects are not followed. A bearer token is never sent in clear text to a non-loopback host unless the operator says so.
- **After commit by default, `IMMEDIATE` on request**, like the Kafka and Redis connectors, but the send runs on bounded sender threads, not in the transaction listener (which holds the engine's connection and thread). The failure goes to a handler (log by default) because the transaction can no longer be undone.
- **Event ids are random by default** and stable across the retries of one send (the retry loop reuses the event); a retried job builds a new event, so set `id` where receivers must collapse job retries.
- **Auth is a shared bearer token** (rotatable with `previous-token`, compared in constant time over digests). CloudEvents has no signature scheme, so HMAC verification as in the webhook connector is not offered.
- Process context extensions are off by default because they expose internal ids to the receiver.

Limitations: no batches, no other protocol bindings, no TLS in the JDK server (use a reverse proxy), no WebFlux endpoint (servlet only), no asynchronous webhook validation callback, no outbox, extension attribute values of type Long above 32 bits must be passed as text, and one set of targets per JVM for the connector (the Connect SPI registry is JVM-wide).
