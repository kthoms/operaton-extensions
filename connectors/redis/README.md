# Redis connector

Use Redis from Operaton processes: key/value, hash, list, pub/sub, stream and distributed lock operations in service tasks, and start processes or correlate messages from Redis Streams.

## When to use

- A process needs a **cache or a counter** next to the engine: cache an enrichment (customer tier, exchange rate) with a TTL, count requests per customer in a time window (rate limiting), keep a little shared state.
- A section of a process must **not run twice at once** for the same resource (credit reservation, stock update): acquire a lock with a lease before the section and release it after.
- A process must **publish an event** (to a stream or a pub/sub channel) that only exists if the process state it announces was committed.
- **Stream entries must start process instances or correlate messages** to waiting instances, with business key, correlation keys and variables taken from the entry, consumer-group delivery, acknowledgement after the engine committed, retries, and a dead-letter stream for poison entries.

Not for: a transactional outbox (a published event can be lost between the commit and the publish, see below), Redis Cluster or Sentinel topologies (one standalone server per connection), blocking list pops, pub/sub *subscriptions* (use streams to receive), binary values (keys and values are UTF-8 text), and the Camunda 8 Redis connectors (this is a fresh implementation for Operaton).

### Delivery and lock semantics

| Side | Guarantee |
|---|---|
| `GET`, `SET`, `INCREMENT`, hash, list, `LOCK` | Run immediately inside the service task, with the server's reply as output. Redis is not part of the engine transaction: a rollback of the task does not undo them, and a retried job runs them again (`INCREMENT` counts again, `LPUSH` pushes again). Put `operaton:asyncAfter` on a task whose effect must not be repeated by a later failure in the same transaction. |
| `PUBLISH`, `XADD`, `AFTER_COMMIT` (default) | Queued by a transaction listener on `COMMITTED` and run by the connector's own sender threads: nothing is sent when the transaction rolls back, and the committing thread (a job executor thread, a REST request) returns at once. It never waits for Redis and never holds the engine's database connection while Redis is down (the engine fires `COMMITTED` before it closes the connection, so a command inside the listener would, up to the connect and command timeouts). The commit and the send are not atomic: if the JVM dies in between, or Redis is unreachable, the event is lost. The sender queue is bounded (`publisher.after-commit.threads`, `publisher.after-commit.queue-capacity`): a command that does not fit is reported at once. A failure is logged at ERROR and passed to the `DeliveryFailureHandler`. With `publisher.failure-mode: THROW`, a command that cannot be queued (queue full or sender closed) is also thrown to the caller of the engine command, although the process state is already committed; the other deliveries of the transaction are made first and the first failure is thrown afterwards (further ones attached as suppressed exceptions). A command that fails on a sender thread is only logged in both modes, because the command has completed by then. All deliveries of a transaction share one `COMMITTED` listener and are made in order, and the default is **one sender thread**, so they reach Redis in commit order, as they did when they ran inside the listener. With `publisher.after-commit.threads` above 1 the sends run in parallel and their order, within a transaction too, is not defined (streams and lists keep the order of what reaches them). On shutdown the sender threads finish queued commands for `publisher.after-commit.shutdown-timeout` (10 s); commands still unsent after that are logged at ERROR with their operation and key or channel (never the payload) and each is passed to the failure handler (`onFailure`, "not sent: the engine shut down"), so a handler that writes an outbox can replay them. **On a plain engine, call `plugin.close()` after closing the engine**: the sender threads are daemons, so a JVM that exits without it loses the queued commands without any log line. With Spring the starter closes the plugin after the engine. |
| `UNLOCK`, `AFTER_COMMIT` (default) | Runs **inside the `COMMITTED` listener, on the committing thread**, not on the sender threads: a release handed to another thread could run after the next step of the same process instance took the lock again (the token is the instance id, so `LOCK` is re-entrant) and would delete that new lease. The cost: the committing thread holds the engine's database connection for the one command, up to the connection's `connectTimeout` and `commandTimeout` (10 s each by default) while Redis is unreachable. It runs in order with the other deliveries of the transaction, which share one `COMMITTED` listener. A failure is logged at ERROR and passed to the failure handler's `onRejected` (the committing thread; by default it calls `onFailure`); with `publisher.failure-mode: THROW` it is thrown to the caller of the engine command, after the other deliveries of the transaction were made. Keep both timeouts low on connections that carry locks. |
| `PUBLISH`, `XADD`, `UNLOCK`, `IMMEDIATE` | Run synchronously inside the task; `receivers`, the entry `id` or `released` is available as output; a rollback does not recall it. |
| Lock | Acquired by a script: `SET key token PX lease` when the key is free, or a renewed lease when the key already holds the same token (re-entrant); another token fails. The default token is the process instance id (a random one outside a process), so the retry of a job whose transaction rolled back after `LOCK` gets the lock it already holds instead of failing on its own orphan. `UNLOCK` defaults to `AFTER_COMMIT`: the lock is released only after the state it protected is committed, so a rollback keeps the lock for the retry; a failed release (lease expired, another owner) is logged at ERROR and passed to the `DeliveryFailureHandler`, the lease frees the lock at the latest. `UNLOCK` with `deliveryMode: IMMEDIATE` deletes the key at once and returns `released`. Releasing deletes the key only when it still holds the owner's token. A lock whose holder dies is freed by the lease. If the protected section runs longer than the lease, another owner can take the lock: `UNLOCK` then fails loudly (`LockNotHeldException`) instead of pretending. A lock on a single Redis server is not safe across a failover of that server. |
| Inbound | At-least-once. A `correlate-message` subscription reaches **waiting process instances only**: when none waits for the message, the entry fails (retry, then poison) and is never turned into a new process instance by a message start event that uses the same message name. An entry is acknowledged (`XACK`) only after the engine call succeeded (or the entry was dead-lettered or skipped). A crash between the engine call and the acknowledgement processes the entry again: make starts idempotent (business key) and correlation tolerant. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.redis</groupId>
  <artifactId>redis-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin after the connect plugin, then close it after the engine:

```java
RedisConnectorPlugin redis = new RedisConnectorPlugin();
redis.setConnections(Map.of("main", RedisConnectionConfig.builder("main").host("localhost").build()));
redis.setSubscriptions(List.of(StreamSubscription.builder("orders")
    .stream("orders").startProcess("order-process").businessKey("$.orderId").build()));
configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), redis));
// ... after the engine is closed: redis.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.redis</groupId>
  <artifactId>redis-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

and configure at least one connection under `operaton.extensions.connector.redis.connections.<name>`. The starter brings `operaton-engine-plugin-connect`, which the Operaton starter registers, so the `redis` connector works in BPMN without further setup.

Shared engine: put `redis-connector` and its dependencies (`lettuce-core` with Netty and Reactor, `jackson-databind`) into the shared `lib/` and add `io.github.kthoms.operaton.connector.redis.RedisConnectorPlugin` as a process engine plugin in `bpm-platform.xml`. The Operaton Connect SPI keeps connectors in a JVM-wide registry: the `redis` connector uses the connections of the last plugin started in the JVM.

### Upgrading from 0.1.x

- **After-commit sends are asynchronous.** The `COMMITTED` listener only queues the command; the committing thread returns before it is sent. Code or tests that read the result of an `AFTER_COMMIT` send right after the command must wait for it. Use `deliveryMode: IMMEDIATE` where the send must happen inside the task.
- **Sender threads.** New settings `publisher.after-commit.threads` (default **1**, so the commands keep commit order as in 0.1.x), `.queue-capacity` (1000) and `.shutdown-timeout` (10 s). More than one thread gives up the send order, also within a transaction.
- **`THROW` means something else.** It no longer throws a failed send: a send that fails on a sender thread is only logged. It throws to the caller of the committed command what cannot be queued (queue full or closed) and a failed `UNLOCK`, after all other deliveries of the transaction were made.
- **Custom `DeliveryFailureHandler`.** `onFailure` now runs on a sender thread: an exception it throws is logged and no longer fails the command, so a handler that relied on throwing from `onFailure` must throw from the new `onRejected` (default: calls `onFailure`; runs on the committing thread) instead. Keep `onFailure` short; it must not block.
- **A closed plugin refuses use.** After `close()`, the accessors of the plugin throw instead of creating new clients, and `close()` first sends the queued commands (bounded by the shutdown timeout) and reports the rest to `onFailure`. On a plain engine, call `close()` after closing the engine.
- **Correlation never starts a process.** A `correlate-message` subscription reaches waiting instances only. In 0.1.x a message start event of the same message name could start a new instance when no instance waited; now the entry fails (retry, then poison). To start processes use a `start-process` subscription.
- **Spin JSON and the `string-variable-limit`.** Without Spin JSON in the engine a text longer than the limit (default 2000) cannot be stored, which 0.1.x did not check: it stored strings up to the width of the database column, 4000 characters on every database except Oracle, where more than 2000 failed the transaction. An entry that maps such a text to a variable is poison (dead-lettered or skipped), and the `redis` delegate fails the task when a result text is longer than the limit. On a database other than Oracle, set `string-variable-limit` to `4000` to keep the old behaviour without Spin; the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer. The public `create(...)` of the consumers and the constructors of the handlers keep their signatures (they use the default limit and no engine configuration, so a longer text is poison); the overloads with the limit and the engine configuration are the ones the plugin uses.
- **`LPOP` and `RPOP` of the delegate need Spin JSON.** The delegate refuses them before the call on an engine without a JSON serializer, because the popped element has left Redis by the time it is stored, and a failed job would lose it. Add Spin JSON, or use the connector; raising the limit to 4000 only covers elements up to 4000 characters, so the delegate still refuses. A read (`GET`, `HGET`, `HGETALL`) is never refused.

## Usage

### Operations: connector `redis`

```xml
<serviceTask id="cache" name="Cache the customer tier">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">SET</operaton:inputParameter>
        <operaton:inputParameter name="key">customer:${customer}</operaton:inputParameter>
        <operaton:inputParameter name="value">${customerTier}</operaton:inputParameter>
        <operaton:inputParameter name="ttlSeconds">300</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>redis</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| `operation` | Parameters | Outputs |
|---|---|---|
| `GET` | `key` | `value` (null when absent), `found` |
| `SET` | `key`, `value`, `ttlSeconds`, `onlyIfAbsent`, `onlyIfPresent` | `applied` (false when the condition was not met) |
| `DELETE` | `key` | `deleted` (0 or 1) |
| `INCREMENT` | `key`, `by` (default 1, may be negative), `ttlSeconds` (not negative) | `value`. With `ttlSeconds` the expiry is set atomically when the key has none, so a counter becomes a fixed time window (rate limiting); later increments do not extend it. |
| `HGET` | `key`, `field` | `value`, `found` |
| `HGETALL` | `key` | `value` (a map), `found` |
| `HSET` | `key`, `fields` (map) or `field` + `value`, `ttlSeconds` | `created` (new fields). With `ttlSeconds` the fields and the expiry are written by one script, so a failure never leaves a hash without expiry. |
| `LPUSH`, `RPUSH` | `key`, `value` or `values` (list) | `length` |
| `LPOP`, `RPOP` | `key` | `value`, `found` |
| `PUBLISH` | `channel`, `value`, `deliveryMode` | `receivers` (`IMMEDIATE` only) |
| `XADD` | `key` (the stream), `fields` (map) or `value` (stored in the field `payload`), `maxLength` (trim to about this many entries), `processFields`, `deliveryMode` | `id` (`IMMEDIATE` only) |
| `LOCK` | `key`, `leaseSeconds` (required), `waitSeconds` (default 0, at most 60), `token` (default the process instance id), `failIfNotAcquired` (default true) | `acquired`, `token` |
| `UNLOCK` | `key`, `token`, `failIfNotHeld` (default true), `deliveryMode` (default `AFTER_COMMIT`) | `deliveryMode`; `released` (`IMMEDIATE` only; with `AFTER_COMMIT` a failure goes to the failure handler instead of failing the task) |

Numbers must be whole (`1.9` is rejected, not truncated); `ttlSeconds` and `maxLength` must not be negative; a value that overflows is rejected. All of these fail the task with a message that names the parameter. Common parameters: `operation` (required, any case), `connection` (name; optional when there is a default). Values are UTF-8 text: a map, list or bean is written as JSON. Every response also has `operation` and `connection`. `processFields: true` adds the fields `operaton-process-instance-id`, `operaton-process-definition-id`, `operaton-business-key` and `operaton-activity-id` to an `XADD` entry. Unknown parameters fail the task.

Failure behaviour: a missing or malformed parameter, an unknown connection, a Redis error (unreachable, timeout, `WRONGTYPE`, ...) and a lock that cannot be acquired all fail the task with a message that names the parameter or the connection (never credentials), so a boundary error event or a retry can handle them.

### The lock around a section

```
[LOCK key=lock:customer:${customer} leaseSeconds=30 waitSeconds=10  -> lockToken=${token}]
   -> [the section]
   -> [UNLOCK key=lock:customer:${customer} token=${lockToken}]
```

`waitSeconds` blocks the job thread, inside the engine transaction, while it retries every 50 ms: it is capped at 60 seconds and should stay below the job lock time. Choose `leaseSeconds` longer than the section can take (a lease that is too short is logged by the failing `UNLOCK`). Exact semantics: the token is the process instance id, so every `LOCK` of one instance on one key is re-entrant (two parallel branches of the same instance share the lock; pass an explicit `token` to separate them), and the lock is renewed to the new lease each time. When the transaction of the `LOCK` task rolls back, the key stays under that token until the lease ends and the job retry takes it again. The `UNLOCK` runs after the commit of the transaction it is in; when the section fails and rolls back, the lock stays for the retry. To release it earlier after a handled failure, add a boundary error event on the section that leads to an `UNLOCK` task with `failIfNotHeld` false. Put `operaton:asyncAfter` on the `LOCK` task when the section that follows can fail, so the retry restarts after the lock.

### Operations: delegate

`operaton:delegateExpression="${redis}"` (a Spring bean from the starter, an expression bean registered by the plugin on plain engines) with the parameters above as input parameters of the service task. The outputs become local variables named `redis` plus the capitalized output name: `redisValue`, `redisFound`, `redisToken`, ... for output parameters to map out.

### Consume: subscriptions

A subscription reads a stream through a consumer group and per entry either starts a process (`start-process`) or correlates a message (`correlate-message`). The group (and the stream) is created when the subscription starts, from the beginning of the stream by default. Values come from **source expressions** over the entry:

| Source | Value |
|---|---|
| `id`, `stream`, `timestamp` | entry id, stream name, creation time in epoch milliseconds |
| `field:<name>` or `$.<name>` | the field with that name, as text |
| `field:<name>#$.a.b[0]` or `$.<name>.a.b[0]` | a path in the JSON text of that field: text, number or boolean for scalars, compact JSON text for objects and arrays |
| `fields` | all fields as one JSON object of text values |
| `const:<text>` | a constant |

A trailing `?` makes a source optional; a missing required value makes the entry poison. Business key, correlation keys (message correlation: the target must have equal variables) and variables are mapped this way. Without `variables`, all fields are set as `payload` (JSON text).

Failure handling:

- An entry whose mapping fails (required value missing, a field that is not JSON where a path needs it) is **poison**: it is appended to the dead-letter stream with its fields plus `dlt-reason`, `dlt-subscription`, `dlt-original-stream`, `dlt-original-id`, `dlt-group`, then acknowledged (`on-poison: dead-letter`, default), or logged and acknowledged (`skip`). If the append to the dead-letter stream fails, the entry stays pending and is tried again after `claim-idle`.
- An **engine failure** (no process waits for the message, the process throws, optimistic locking; a message start event of the same name is deliberately not used) is retried in place with exponential back-off (`initial-backoff`, `backoff-multiplier`, `max-backoff`) while the entry stays pending; after `max-attempts` (default 5) it is poison.
- A consumer that dies leaves its entries pending; every consumer claims entries that are idle for `claim-idle` (default 60 s, `XAUTOCLAIM`) and handles them. Before each attempt on an entry the consumer atomically checks that the entry is still pending for it and resets its idle clock, so entries that wait in a batch are not claimed by another consumer while they wait, and an entry another consumer claimed meanwhile is skipped. The subscription refuses a `claim-idle` that is not longer than the worst-case retry time of one entry (the sum of its back-offs); one engine call must also finish within `claim-idle`, or the entry is claimed and handled twice. `claim-idle` must be positive: entries that stay pending (a failed dead-letter append, a stop in the middle of a batch) are only read again by a claim.
- An entry that was delivered more than `max-attempts` times without being acknowledged (its handling keeps killing the consumer) is dead-lettered (or skipped) at the next claim without calling the engine; its reason names the delivery count.
- **Shutdown** finishes the entry in progress, acknowledges it, and removes the consumer from the group when nothing is pending for it. Entries that were read but not started stay pending for another consumer.
- A lost connection is re-established by the client; the consumers retry with back-off meanwhile.

### Long texts and the string variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the engine call when the transaction ends, so a long entry would fail the process start or the correlation, and the entry would be retried without end. Every text that a subscription maps to a variable (a stream field, a scalar or an object of a JSON path) and that is longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start; on a database other than Oracle you may raise it to 4000) is stored as an object value in the JSON data format, which reads back as the same `String` in expressions and delegates (`${payload}`, `execution.getVariable("payload")`). The entry is never refused for its length. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`; the Spring Boot starter of Operaton registers the plugin when both are on the class path); without it the entry is poison, so it is added to the dead-letter stream (`on-poison: dead-letter`, default) or skipped (`skip`), with the reason (`variable 'x' cannot be stored: Cannot store a text of N characters ...`); retrying cannot help, so it is never retried, and the plugin logs one WARN at start when subscriptions exist and the engine has no JSON serializer. On a database other than Oracle, set `string-variable-limit` to `4000` to keep storing texts up to 4000 characters without Spin. A text up to the limit stays a plain string variable. A converted text reads back as a `String` for the process either way. **Correlation keys:** `processInstanceVariableEquals` (the `correlation-keys` of a `correlate-message` subscription) never matches a variable that was stored as a JSON object value, that is a text converted because it was longer than the limit. Keep correlation keys short (an id), below the limit. **Delegate:** the `redis` delegate stores every result text longer than the limit the same way, so a `GET`, `HGET`, `LPOP` or `RPOP` of a long value reads back as the same `String`. An operation that changes Redis is refused before the call when its result might exceed the limit and the engine has no JSON serializer, because a failure to store the result after Redis applied the change would make every job retry repeat it (an increment or a lock twice): the bound counts only what the call echoes (the connection name, the operation name, a stream entry id of up to 41 characters (only an `IMMEDIATE` `XADD` returns one), the `token` of `LOCK`, so a token longer than the limit is refused and the limit can be raised to its length, at most 4000). `LPOP` and `RPOP` return an element that Redis has removed by then and whose length the call cannot bound, so they are refused before the call on an engine without a JSON serializer (add Spin JSON, or use the connector; with a limit below 4000 the message also offers raising it to 4000, which covers elements up to 4000 characters only). A read (`GET`, `HGET`, `HGETALL`) is never refused: it changes nothing, and a result that cannot be stored fails the task after the read. `HGETALL` returns a map, not text, and is not converted. **Connector:** it cannot convert: an output mapping such as `${redisValue}` unwraps the value to a plain `String`, so a longer value fails the task when the transaction ends. If the value is JSON, map it through Spin, `<operaton:outputParameter name="cached">${S(redisValue)}</operaton:outputParameter>` (a JSON variable without a length limit); plain text longer than the limit needs the delegate.

## Configuration

Spring Boot properties `operaton.extensions.connector.redis.*` (the plugin's setters have the same names in camel case, see `RedisConnectorPlugin`):

| Property | Default | Meaning |
|---|---|---|
| `connections.<name>.uri` | | `redis[s]://user:password@host:port/database`; `rediss` switches TLS on. Not combinable with the properties below |
| `connections.<name>.host`, `.port` | `localhost`, `6379` | |
| `connections.<name>.database` | `0` | |
| `connections.<name>.username`, `.password` | none | ACL user (needs a password) and password; never logged |
| `connections.<name>.connect-timeout` | `10s` | |
| `connections.<name>.command-timeout` | `10s` | must exceed the `poll-timeout` of every subscription on the connection by at least a second |
| `connections.<name>.tls.enabled` | `false` | TLS; the server certificate is always verified |
| `connections.<name>.tls.verify-hostname` | `true` | check the certificate against the host name |
| `connections.<name>.tls.ca-certificate` | JVM trust store | PEM file with the CA certificate(s) |
| `connections.<name>.tls.trust-store`, `.trust-store-password` | JVM trust store | alternative to `ca-certificate` |
| `connections.<name>.tls.key-store`, `.key-store-password`, `.store-type` | none, `PKCS12` | client certificate for mutual TLS |
| `default-connection` | the only connection | used when a task or subscription names none |
| `string-variable-limit` | `2000` | Longest text a stream field or a delegate result stores as a string variable; longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit` (before the engine starts). See [Long texts](#long-texts-and-the-string-variable-limit). |
| `publisher.failure-mode` | `LOG` | `LOG` or `THROW`: for an after-commit `PUBLISH`/`XADD` that cannot be queued (queue full) `THROW` also throws to the caller of the committed command; a failed command is logged in both. A failed `UNLOCK` runs on the committing thread, so `THROW` throws it there, after the other deliveries of the transaction |
| `publisher.after-commit.threads` | `1` | sender threads of after-commit `PUBLISH`/`XADD`, 1 to 256; the default keeps commit order, above 1 the send order is not defined |
| `publisher.after-commit.queue-capacity` | `1000` | commands that may wait for a free sender thread, 1 to 1,000,000 |
| `publisher.after-commit.shutdown-timeout` | `10s` | wait for queued and running commands on close, at most 5 minutes; the rest is reported to the failure handler |
| `consumer.shutdown-timeout` | `15s` | wait for the entry in progress on stop |
| `subscriptions[n].name` | required | unique name (threads, default group and dead-letter stream) |
| `subscriptions[n].connection` | default connection | |
| `subscriptions[n].stream` | required | the stream |
| `subscriptions[n].group` | `operaton-<name>` | consumer group |
| `subscriptions[n].create-group` | `true` | create the group and the stream at start; when `false` a missing group fails the start |
| `subscriptions[n].group-start-id` | `0` | where a new group starts: `0` (whole stream), `$` (only new entries), or an entry id |
| `subscriptions[n].action` | required | `start-process` or `correlate-message` |
| `subscriptions[n].process-definition-key` | | for `start-process` |
| `subscriptions[n].message-name` | | for `correlate-message` |
| `subscriptions[n].tenant-id` | | tenant of the definition or message |
| `subscriptions[n].business-key` | | source of the business key |
| `subscriptions[n].correlation-keys.<variable>` | | sources for message correlation |
| `subscriptions[n].variables.<variable>` | `payload: fields` | sources of the variables to set |
| `subscriptions[n].concurrency` | `1` | consumers (threads, each its own connection) |
| `subscriptions[n].batch-size` | `10` | entries per read |
| `subscriptions[n].poll-timeout` | `1s` | how long a read blocks; the reaction time of a stop |
| `subscriptions[n].claim-idle` | `60s` | claim pending entries idle this long; must be positive and longer than the sum of one entry's retry back-offs |
| `subscriptions[n].on-poison` | `dead-letter` | `dead-letter` or `skip` |
| `subscriptions[n].dead-letter-stream` | `<stream>.dlq` | |
| `subscriptions[n].max-attempts` | `5` | engine attempts before an entry is poison; also the number of deliveries after which an entry that never settles is poison |
| `subscriptions[n].initial-backoff`, `.backoff-multiplier`, `.max-backoff` | `1s`, `2.0`, `30s` | retry pauses |

Plain engine plugin properties: `connections`, `defaultConnection`, `deliveryFailureMode`, `deliveryFailureHandler`, `afterCommitThreads`, `afterCommitQueueCapacity`, `afterCommitShutdownTimeoutMillis`, `subscriptions` (list of `StreamSubscription`), `shutdownTimeoutMillis`, `autoStartConsumers`, `registerDelegateBean`.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The starter is built against the Spring Boot version of the parent POM. The tests run against `redis:7`; the connector uses only commands of Redis 6.2 and later (`XAUTOCLAIM`).

## Example

[`example/`](example/): an order intake on Spring Boot, PostgreSQL and Redis. An entry in the `orders` stream starts the process, which rate-limits the customer with a counter window, caches the customer lookup, takes a per-customer lock around the credit reservation and appends the result to the `order-events` stream.

## Development

```bash
cd connectors/redis   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                   # needs Docker
./mvnw -B -pl redis-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests use real Redis servers (`redis:7`) through Testcontainers, among them one with a password, one with an ACL user and one with TLS (the self-signed test certificate is in `src/test/resources/tls`), and an embedded engine on H2.

Design decisions and best guesses:

- Fresh implementation; the only ported code is the long-text conversion (see below). The structure (plugin, named connections, connector + delegate, inbound consumer, starter) follows the AMQP and Kafka connectors.
- **Long results:** `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven's `AgentResponseImpl`, Apache-2.0, see `NOTICE`) is the only ported code: the one place every text that becomes a String variable passes through.
- **Client: Lettuce.** It is thread-safe (one shared connection serves every job-executor thread without a pool), has a first-class Streams API (`XREADGROUP`, `XAUTOCLAIM`, `XACK`), supports TLS with PEM or store trust material, reconnects by itself, and is the Redis client managed by Spring Boot, so the starter and the example use the version Spring Boot manages (the artifact is built with 7.8.0). Jedis would need a connection pool and has the weaker Streams API.
- One connector id `redis` with an `operation` parameter instead of one connector per operation: one registration, one parameter table, the same delegate shape. A typo in `operation` or in a parameter name fails the task.
- Reads return `value` and `found` instead of failing on a missing key: a cache miss is an expected result a gateway branches on.
- `PUBLISH` and `XADD` default to `AFTER_COMMIT` like the Kafka and AMQP connectors; everything else is immediate because it returns data or changes shared state the process depends on.
- The connections fail commands at once while the server is unreachable (no queueing in the client), so a job fails and is retried by the engine instead of hanging until the command timeout.
- Consumer names are random per start; a consumer leaves the group when it has nothing pending, and what a dead consumer left pending is taken over by `XAUTOCLAIM`. Stable names (`<subscription>-<index>`, each worker first reading its own pending list) were not chosen: nodes that share a group would share a consumer identity, and a restarted node would re-read entries a live node is handling; the plugin has no node identity to make the names unique, so `claim-idle` is required instead. The Redis delivery count bounds an entry that kills consumers: after `max-attempts` deliveries it is dead-lettered without an engine call. The bound counts every delivery, so deliveries caused by shutdowns count too; a `max-attempts` of 5 tolerates four such interruptions per entry.
- The lock is the single-instance `SET NX` lease pattern, not Redlock.
- Source expressions (`$.field`, `field:x#$.path`, `const:`, `?`) are a small own subset, not full JSONPath.
- Known limitations: no outbox, no Cluster/Sentinel, no blocking pops, no pub/sub subscriptions, text values only, and one Redis configuration per JVM for the connector.
