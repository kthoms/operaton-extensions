# History Kafka Plugin

Publishes Operaton history events to Apache Kafka after the engine transaction commits.

## When to use

Use it to stream what happens in your processes (process and activity instances, tasks,
variables, incidents, jobs, user operations, ...) to analytics, audit or integration consumers
without polling the history tables. Events are published only for **committed** transactions;
a rolled-back command publishes nothing.

Not for: driving process logic from Kafka (use a Kafka connector), or exactly-once pipelines.
The Kafka send happens *after* the database commit and cannot be part of it:

The engine fires the `COMMITTED` listeners *before* it closes the command's database connection, so
the plugin never talks to Kafka inside the listener: it queues the events of the committed transaction
for its own sender thread and returns. A broker outage therefore cannot hold pooled connections or job
threads. This is the design of the [cloudevents connector](../../connectors/cloudevents/README.md).

| Setup | Guarantee |
|---|---|
| any | at-most-once: a crash, a broker outage that outlasts the producer's retries, or a closed plugin between commit and send loses the events of that transaction. Delivery errors on the sender thread are logged at `ERROR` and counted (`getFailedCount()`); they cannot reach the caller, whose command has completed. |
| `send-mode: async` (default) | the sender thread hands the records to the producer's buffer and goes on. |
| `send-mode: sync` | the sender thread waits up to `send-timeout` for the broker's acknowledgement of the whole transaction before it takes the next one (back pressure on the queue). **It does not block the engine thread** (earlier versions did, and threw the failure to the caller): a failure on the sender thread cannot be thrown to the caller. |
| `failure-policy: fail` (default) | additionally throws a `HistoryKafkaException` to the caller when the events of a transaction **cannot be queued** (queue full, `after-commit-queue-capacity`, or plugin closed). The business transaction **is already committed** and is not rolled back, and the engine skips the remaining `COMMITTED` listeners of that command (other plugins' after-commit work for it is lost). The engine also fires its `ROLLED_BACK` listeners after a `COMMITTED` listener threw (Operaton 2.1.6 `CommandContext`: command failed, then the transaction context's rollback); the plugin recognises its already handed-over batch and neither discards nor recounts it, so `getDiscardedCount()` stays for genuinely rolled-back transactions. The caller's command also counts as failed (an exception reaches it, and a surrounding transaction managed by Spring or JTA may roll back **its own** work even though the engine's database transaction is committed). Use `log-and-count` when that is worse than losing the history events. |
| `failure-policy: log-and-count` | the same failures are logged at `ERROR` and counted; nothing is thrown, the remaining listeners run. |

The queue holds committed transactions, one sender thread keeps them in commit order (records of one process
instance keep their order). On shutdown (`close()`, called when the engine closes) the sender thread sends what
is queued for `send-timeout`; events still unsent after that are logged at `ERROR` with type, topic, key and
process instance (never the payload) and counted as failed. **On a plain engine without a shutdown hook the
sender thread is a daemon:** a JVM that exits without closing the engine loses the queued events.

History events are **deltas of the history rows**: an `end` event carries the end time but not the
start time. Consumers join `start` and `end` events (the example does).

Variable values are not published by default (they may contain personal data); stack traces
(`exceptionStacktrace`, `errorDetails`) are never published. Nested data (decision inputs/outputs)
is not included.

## Installation

**Spring Boot** (Operaton Spring Boot starter 2.x):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.history-kafka</groupId>
  <artifactId>history-kafka-plugin-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

**Plain engine**: add `history-kafka-plugin` (the starter is optional) and register the plugin:

```java
HistoryKafkaPlugin plugin = new HistoryKafkaPlugin();
plugin.setBootstrapServers("broker:9092");
configuration.getProcessEnginePlugins().add(plugin);
```

or in `operaton.cfg.xml`:

```xml
<property name="processEnginePlugins"><list>
  <bean class="io.github.kthoms.operaton.plugin.historykafka.HistoryKafkaPlugin">
    <property name="bootstrapServers" value="broker:9092"/>
  </bean>
</list></property>
```

**Shared engine / distribution**: put the jar plus `kafka-clients` and its dependencies into the
container's `lib/` and add the plugin class and properties to the `process-engine` element of
`bpm-platform.xml`. Jackson comes from the engine (the dependency is `provided`).

## Usage

Nothing changes in the models. Enable the plugin and every history event of the configured history
level (`full` by default) that passes the filter is published after commit. Message:

```json
{"id":"7f1c...","type":"process-instance.start","category":"process-instance","event":"start",
 "time":"2026-11-27T06:57:44.88Z","source":"urn:operaton:engine:default",
 "data":{"processInstanceId":"...","processDefinitionKey":"loan-application","startTime":"..."}}
```

* **Key**: process instance id (root process instance id, then event id, when there is none), so
  all events of an instance are ordered on one partition.
* **Topic**: `topic-mapping` (`category.event`, then `category`), else the single `topic`, else
  `topic-prefix` + category (`operaton.history.process-instance`).
* **Categories**: `process-instance`, `activity-instance`, `task-instance`, `variable-instance`,
  `form-property`, `incident`, `job-log`, `external-task-log`, `identity-link-log`,
  `user-operation-log`, `decision-instance`, `batch` (plus the legacy `case-instance`,
  `case-activity-instance`). Event names are Operaton's (`start`, `update`, `end`, `create`, `complete`, ...).
* **Headers**: `content-type`, `operaton-event-type`.
* **CloudEvents** (`format: cloudevents`): structured JSON, `specversion` 1.0, `type`
  `org.operaton.history.<category>.<event>`, `subject` = key, content type `application/cloudevents+json`.
* With `keep-database-handler: true` (default) the history tables are written as before.
* Do not combine with an explicit `historyEventHandler` in the engine configuration: the plugin
  refuses to start then.
* Topics must exist or be auto-created by the broker; the plugin does not create them.

## Configuration

Spring Boot prefix `operaton.extensions.plugin.history-kafka.`; the plugin's setters have the
same names in camelCase (`producer` is `producerProperties`, `send-timeout` is `sendTimeoutMillis`).
Invalid values (unknown category, bad topic name, ...) stop startup.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Register the plugin (Spring Boot only). |
| `bootstrap-servers` | none, required | Kafka `bootstrap.servers` (or set it in `producer`). |
| `topic` | none | One topic for all events. |
| `topic-prefix` | `operaton.history.` | Prefix of per-category topics. |
| `topic-mapping` | empty | Map `category` or `category.event` to a topic. |
| `event-types` | empty (all) | Categories or `category.event` to publish, e.g. `process-instance`, `task-instance.complete`. |
| `format` | `json` | `json` or `cloudevents`. |
| `cloud-events-source` | `urn:operaton:engine:<engine name>` | `source` attribute. |
| `failure-policy` | `fail` | `fail` or `log-and-count`. |
| `send-mode` | `async` | `async` or `sync`. |
| `send-timeout` | `10s` | Sync wait per transaction on the sender thread; default of the producer's `max.block.ms`; how long closing waits for queued events. |
| `after-commit-queue-capacity` | `1000` | Committed transactions that may wait for the sender thread, 1 to 1,000,000; when full, the next transaction's events are rejected (see `failure-policy`). |
| `keep-database-handler` | `true` | `false` replaces the database history handler (history tables stay empty). |
| `include-variable-values` | `false` | Include variable values in `variable-instance` events. |
| `producer.*` | | Kafka producer properties, passed through. Defaults: `acks=all`, `enable.idempotence=true`, String serializers (not overridable). |

**`bpm-platform.xml`**: the engine converts a plugin property only to `int`, `long`, `float` or `boolean` and
otherwise passes the XML text to a single setter, so the list, map and enum settings have text setters with their
own names. Everything else (`bootstrapServers`, `topic`, `topicPrefix`, `cloudEventsSource`, `sendTimeoutMillis`, `afterCommitQueueCapacity`,
`keepDatabaseHandler`, `includeVariableValues`) is set by its plain name.

| `bpm-platform.xml` property | Same as | Text form |
|---|---|---|
| `producerPropertiesLines` | `producerProperties` | one `key=value` per line (values may contain `,` and `;`); blank lines and `#` lines are ignored |
| `topicMappingLines` | `topicMapping` | one `key=value` per line |
| `eventTypesCsv` | `eventTypes` | comma-separated |
| `formatName` | `format` | `json` or `cloudevents` |
| `failurePolicyName` | `failurePolicy` | `fail` or `log-and-count` |
| `sendModeName` | `sendMode` | `async` or `sync` |

A malformed text stops startup with a message that names the property and the line, never the value. The engine reads each `<property>` text as written, so it is not trimmed (`<property name="maxAttempts"> 5 </property>` fails with a number format error; the text setters below strip their own elements), and it resolves `${name}` against the JVM's system properties (an undefined name becomes the empty string); this was checked in the engine sources of 2.0, 2.1 and 2.2.
The supplied producer (`setProducer`) is an object and can only be set from code.

Plugin API extras: `setProducer(Producer<String,String>)` supplies your own producer (never closed by the
plugin), `getHandler()` exposes `getPublishedCount()`, `getFailedCount()`, `getDiscardedCount()` (events of rolled-back transactions), `flush(Duration)` (waits until the queued transactions are sent and the broker acknowledged every record).

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.2 | yes |
| 2.1 | yes |
| 2.0 | yes |

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `HistoryKafkaPlugin` | CODE-6 requires every plugin class to extend it; there is no public base class to extend instead | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | `preInit` parameter: reads the history handler and interceptor lists and sets them with the Kafka handler and the close interceptor added | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.history.handler.HistoryEventHandler` | the interface `KafkaHistoryEventHandler` implements; the plugin adds it to `customHistoryEventHandlers`, so the engine pushes each history event to it | none found: the public `HistoryService` offers queries over stored history, not a push of events; the handler hook is impl API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.history.event.HistoryEvent` | the event the engine hands to the handler; the serializer and the mapper read its class name and getters to build each Kafka record | none found: the event stream carries only this type; the public history entities are query results | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cfg.TransactionState` | `COMMITTED` and `ROLLED_BACK` keys of `addTransactionListener`: buffered events go to Kafka after the commit and are dropped on rollback | none found: the transaction listener hook is impl API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.context.Context` | `Context.getCommandContext()`: the command the events are raised in, which keys the per-transaction buffer | none found: the handler receives no command context parameter, and the public API has no accessor for it | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext` | key of the per-transaction buffer and source of its transaction context (`getTransactionContext()`) | none found: as for `Context`; the command context is impl API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandInterceptor` | base class of `CloseOnEngineShutdownInterceptor`: runs the plugin's close action when the engine's own shutdown command passes the interceptor chain | none found: the public plugin interface has no shutdown callback; the interceptor chain is impl API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.Command` | the command the interceptor inspects, matched by simple class name against the engine's shutdown command | none found: as for `CommandInterceptor` | no (grandfathered) |
| `org.operaton.bpm.engine.impl.SchemaOperationProcessEngineClose` | named as a string, no import (not caught by the `CODE-13` grep, found by eye): `CloseOnEngineShutdownInterceptor` compares `command.getClass().getSimpleName()` against the literal `"SchemaOperationProcessEngineClose"`, to run the shutdown hook when this package-private engine command passes the interceptor chain. No test here asserts the type still exists under this name on every supported engine version | none found: the engine's own schema-close command has no public type or event to hook | no (grandfathered) |

## Example

[`example/`](example/): a Spring Boot loan-application process whose history is streamed to Kafka
and aggregated by a small consumer into an analytics view. Run it from the extension's root (it has its own Maven Wrapper) with `cd plugins/history-kafka`, `docker compose -f example/compose.yaml up -d --wait`,
`./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, and
`./mvnw verify` for the Testcontainers IT.

## Development

```bash
cd plugins/history-kafka   # the extension's root, with its own Maven Wrapper
./mvnw -B verify            # needs Docker (Colima: export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock)
./mvnw -B -pl history-kafka-plugin -am verify -Doperaton.version=2.1.6
```

Design notes and best-guess decisions:

* Events are serialized and buffered per command context while the transaction runs (so a
  serialization problem fails the business transaction before commit); a `COMMITTED` transaction
  listener queues the buffer for the sender thread (bounded queue, drained on close, unsent events reported), a `ROLLED_BACK` one drops it.
* Event payload: simple-typed bean properties of the history event, discovered by reflection per
  class (dates as ISO-8601). Unknown event classes get a derived category and are published too.
* The producer is closed when the engine closes (a pre-command interceptor recognises the engine's
  package-private shutdown command by class name) or via `close()`.
* kafka-clients 4.2.x is a regular dependency; Jackson 2 is `provided` (the engine ships it, and a
  second pinned version breaks its Jackson modules). Broker image in tests: `apache/kafka:3.8.0`.
* The published message `id` is a random UUID; there is no deterministic idempotency key.
* Not done: Kafka transactions, topic creation, decision input/output lists, header propagation of
  variables. Compatibility: 1.0/1.1 not tried (javax namespace).
* Inspiration: the idea of an engine-to-Kafka history bridge from viadee/camunda-kafka-polling-client
  (BSD-3, archived); nothing was copied, so there is no NOTICE entry.
