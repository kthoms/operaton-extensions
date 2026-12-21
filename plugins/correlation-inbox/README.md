# Correlation Inbox

Persistent correlation inbox for Operaton: messages that arrive before the process waits for them are stored in the engine database and delivered by the job executor with retry, backoff, expiry and idempotency.

## When to use

A message from the outside (a payment confirmation, a webhook, a broker message) has to reach a process instance that waits for it. `RuntimeService.createMessageCorrelation(...).correlate()` only works if the instance is already at the catch event: a message that arrives a moment too early fails with `MismatchingMessageCorrelationException` and is lost, unless every sender implements its own retry. The inbox takes that job over:

- `CorrelationInbox.submit(...)` stores the message in the engine database, in the caller's transaction, and returns.
- A job of the engine's job executor tries to correlate it, again and again with exponential backoff, until it succeeds, its time to live is over or the attempts are used up.
- The message id makes the submit idempotent: a broker that redelivers a message, or a webhook the sender repeats, is stored and delivered once.
- More than one match is never guessed: the entry goes to the dead state, where an operator can look at it, retry it or delete it.

Choose it when senders cannot retry reliably, when messages and process instances race, or when a message must not be lost between receiving and correlating it. Because the entry is stored in the transaction of the caller, a consumer that submits inside its own transaction (a database or broker transaction that is also the engine's) has an inbox pattern without a second system.

Do not use it when

- the sender can simply retry until the process is ready and nothing is lost meanwhile: plain `correlate()` is enough;
- you need ordering between messages of one process instance: entries are delivered independently, in no guaranteed order;
- you need a message broker, fan-out to several instances or streaming throughput: this is a reliability layer in front of correlation, not a queue. The unit of work is one job per entry.

Limitations, stated plainly:

- Correlation keys and variables are limited to `String`, `Integer`, `Long`, `Double`, `Boolean`, `Date` and `null` (stored as typed JSON). Pass structured data as a JSON string.
- Supported databases are H2 and PostgreSQL (the two the build verifies, see Compatibility). Any other database is refused at startup.
- Delivery correlates to exactly one execution or message start event. `correlateAll` semantics (a broadcast) are not offered. A message with correlation keys only ever correlates to a waiting process instance (see "What happens to an entry"); it never starts an instance through a message start event.
- The message id is unique per engine database, not per tenant: prefix it with the tenant if tenants may reuse ids.
- Security: the inbox is an administrative API. It checks the engine's tenant check (`TenantManager`) when the caller is an authenticated user (`IdentityService.setAuthentication`) for whom the check is on (not an Operaton admin): `submit` refuses a request without a tenant (use `withoutTenantId()`) or for a tenant the user does not have, `find`/`findByMessageId`/`retry`/`delete` refuse an entry of another tenant, and `list`/`count`/`deleteDeliveredBefore` only see the user's tenants and tenant-less entries. It does not check the engine's authorizations (permissions such as "create instance" or "update instance" on a process definition): a user who may call the API may deliver to every process of their tenants. Without an authenticated user (a delegate, a Spring service, the job executor) nothing is checked and every tenant is reachable. Delivery itself runs in the job executor without a user. Correlation keys and variables are stored in clear text in the table: protect the table like the engine's own tables.
- Durations (`ttl`, `defaultTtl`, `initialDelay`, `maxDelay`) are limited to 36500 days; a longer one is refused when the request is built or the engine starts.
- Transactions: in a standalone engine the inbox commits its plain JDBC writes in the COMMITTING phase of the command's transaction, once per command; a COMMITTING listener that another extension registers later and that throws fails a command whose inbox writes are already committed. Under Spring or JTA the transaction manager commits.

## Installation

Maven (embedded engine or any other embedding):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.correlation-inbox</groupId>
  <artifactId>correlation-inbox-plugin</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin in the engine configuration of every node that runs a job executor:

```java
CorrelationInboxPlugin plugin = new CorrelationInboxPlugin();
plugin.setMaxAttempts(20);
configuration.getProcessEnginePlugins().add(plugin);
```

The engine must provide `jackson-databind` (payloads are stored as JSON). Operaton brings it through its FEEL engine; with an exotic setup that excludes it, add it yourself.

Spring Boot: the starter registers the plugin from properties and exposes a `CorrelationInbox` bean.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.correlation-inbox</groupId>
  <artifactId>correlation-inbox-plugin-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Shared engine or distribution: put the jar into the shared `lib/` folder and register the plugin in `bpm-platform.xml`. The engine converts a plugin property only to `int`, `long`, `float` or `boolean` and otherwise passes the text on, and the `Duration`, `double` and `Boolean` setters cannot be reached that way, so each has a counterpart with its own name. The engine reads each `<property>` text as written, so it is not trimmed (`<property name="maxAttempts"> 5 </property>` fails with a number format error; the text setters below strip their own elements), and it resolves `${name}` against the JVM's system properties (an undefined name becomes the empty string); this was checked in the engine sources of 2.0, 2.1 and 2.2.


```xml
<plugin>
  <class>io.github.kthoms.operaton.plugin.correlationinbox.CorrelationInboxPlugin</class>
  <properties>
    <property name="maxAttempts">20</property>
    <property name="initialDelayMillis">5000</property>
    <property name="backoffMultiplierText">1.5</property>
    <property name="maxDelayMillis">1800000</property>
    <property name="defaultTtlMillis">172800000</property>
  </properties>
</plugin>
```

The table: the plugin creates `OPR_CORRELATION_INBOX` (with the engine's `databaseTablePrefix` in front) in its `postInit`, i.e. before the engine and its job executor start, if the engine itself creates its schema (`databaseSchemaUpdate` is not `false`) or `createTable` is `true`. If the table is missing and creation is off, an existing table lacks a column, or (with creation off) the unique index on `MESSAGE_ID_` is missing, the engine refuses to start with the table name in the message. With creation on, the index statements (`IF NOT EXISTS`) run at every start, so a table left behind by an interrupted first start or created without the index is completed. The engine's schema scripts cannot be extended by a plugin; the plugin therefore runs its own DDL (`CREATE TABLE IF NOT EXISTS`) through the engine's data source. The DDL, for creating the table by hand (DBA-managed schemas):

```sql
CREATE TABLE OPR_CORRELATION_INBOX (
  ID_ VARCHAR(64) NOT NULL, REV_ INTEGER NOT NULL,
  MESSAGE_ID_ VARCHAR(255) NOT NULL, MESSAGE_NAME_ VARCHAR(255) NOT NULL,
  BUSINESS_KEY_ VARCHAR(255), TENANT_ID_ VARCHAR(64), WITHOUT_TENANT_ BOOLEAN NOT NULL,
  PAYLOAD_ TEXT NOT NULL, STATE_ VARCHAR(16) NOT NULL, DEAD_REASON_ VARCHAR(32),
  ATTEMPTS_ INTEGER NOT NULL, CREATED_AT_ BIGINT NOT NULL, TTL_MILLIS_ BIGINT,
  EXPIRES_AT_ BIGINT, NEXT_ATTEMPT_AT_ BIGINT, DELIVERED_AT_ BIGINT,
  PROCESS_INSTANCE_ID_ VARCHAR(64), JOB_ID_ VARCHAR(64), LAST_ERROR_ TEXT,
  PRIMARY KEY (ID_));
CREATE UNIQUE INDEX OPR_CORRELATION_INBOX_UQ_MSG ON OPR_CORRELATION_INBOX (MESSAGE_ID_);
CREATE INDEX OPR_CORRELATION_INBOX_IDX_STATE ON OPR_CORRELATION_INBOX (STATE_, CREATED_AT_);
```

Timestamps are epoch milliseconds (`BIGINT`), so no time zone setting of the database matters. The plugin never drops the table (also not with `create-drop`).

## Usage

### 1. Submit a message

```java
CorrelationInbox inbox = new CorrelationInbox(processEngine);

SubmitResult result = inbox.submit(CorrelationRequest.message("payment-received")
        .messageId(payment.getId())            // idempotency id: the sender's message id
        .correlationKey("orderId", orderId)    // process instance variable that must match
        .variable("paid", true)                // handed to the process instance
        .ttl(Duration.ofDays(2))               // give up after two days (optional)
        .build());

result.duplicate();   // true if this message id was already submitted: nothing new was stored
```

Besides correlation keys the request can carry a business key (`businessKey`) and a tenant (`tenantId`, or `withoutTenantId()` for processes without a tenant). Without a tenant any tenant may match, with the engine's usual consequence: the same message waiting in two tenants is ambiguous.

`submit` joins the running transaction: inside a delegate, a listener, a Spring `@Transactional` method with the engine's Spring integration, the stored message commits or rolls back together with the rest. Outside any transaction it runs in one of its own. Two transactions that submit the same new message id at the same moment: one commits, the other fails with a `CorrelationInboxException` (unique index); submitting again returns the stored entry.

### 2. Model the wait state as usual

```xml
<bpmn:intermediateCatchEvent id="wait" name="Payment received">
  <bpmn:messageEventDefinition messageRef="Message_payment" />
</bpmn:intermediateCatchEvent>
<bpmn:message id="Message_payment" name="payment-received" />
```

The process needs nothing from the plugin. A message start event works the same for a message **without correlation keys**: the delivery starts the instance (a business key becomes the new instance's business key). A message **with correlation keys** is never delivered to a start event, even when one has the same message name: the engine's start-event fallback ignores the keys, so the message would start a new instance instead of waiting for the one the keys name. It waits (backoff, expiry) until a matching instance waits for it.

### 3. What happens to an entry

| State | Meaning |
|---|---|
| `PENDING` | A job is scheduled (`nextAttemptAt`). Each attempt without a match increments `attempts` and schedules the next job after the backoff delay (`initialDelay * multiplier^(attempts-1)`, at most `maxDelay`). |
| `DELIVERED` | Correlated to exactly one waiting execution (or, for a message without correlation keys, message start event) in the transaction of the job; `processInstanceId` and `deliveredAt` are set. Final. |
| `DEAD` | Given up. `deadReason` says why: `EXPIRED` (the time to live ended before a process waited; checked before every attempt, so an expired message is never delivered late), `AMBIGUOUS` (more than one execution or start event matched: logged at ERROR, never delivered to a guess), `MAX_ATTEMPTS` or `JOB_DELETED` (an operator deleted the delivery job of the pending entry, for example in Cockpit: no job would deliver it any more, so it is dead, and `retry` gives it a new job). `lastError` has the text. |

A failure inside the receiving process (a service task after the catch event throws) is not "no match": the delivery transaction rolls back, the engine retries the job (`jobRetries`, default 3) and raises an incident when the retries are used up. The entry stays `PENDING`, the message is not consumed, and retrying the job in Cockpit retries the delivery.

Delivery is exactly-once as far as the engine's transactions go: the correlation and the state change of the entry commit together or not at all. Jobs are locked by one job executor, and every delivery attempt starts by claiming the entry (its revision is raised, which locks the row until the transaction ends); two threads or nodes that race for the same entry end with one delivery, and the other fails at the claim with an `OptimisticLockingException` before it touches any process instance (rolled back, retried by the job executor without using up a retry).

### 4. Look at entries and deal with dead ones

```java
inbox.list(InboxQuery.create().dead());                     // pending(), delivered(), dead(), deadBecause(DeadReason.AMBIGUOUS)
inbox.list(InboxQuery.create().messageName("payment-received").tenantId("acme").newestFirst().limit(20));
inbox.count(InboxQuery.create().pending());
inbox.find(entryId);  inbox.findByMessageId(messageId);

inbox.retry(entryId);                      // dead -> pending, zero attempts, new job, expiry measured from now
inbox.delete(entryId);                     // any state; a pending entry's job is deleted with it (a job that is already gone is logged at WARN)
inbox.deleteDeliveredBefore(Instant.now().minus(Duration.ofDays(30)));   // housekeeping
```

Delivered entries are kept: they are what recognises a repeated message id. Purge them with `deleteDeliveredBefore` (for example from a timer process) once repeats are no longer possible; a message id purged this way is accepted as new again.

### Restarts and several nodes

All state is in the database: entries and their jobs. Stop the engine at any point: pending entries continue on the next start. A node without the plugin cannot run the delivery jobs (they fail with the engine's "no job handler" error and are retried until a node with the plugin picks them up), so register the plugin on every node of a cluster.

## Configuration

Plugin (`CorrelationInboxPlugin` setters):

| Property | Type | Default | Meaning |
|---|---|---|---|
| `initialDelay` (`initialDelayMillis` in `bpm-platform.xml`) | `Duration` | `PT10S` | Delay after the first attempt without a match |
| `backoffMultiplier` (`backoffMultiplierText`) | double | `2.0` | Factor between two delays, at least 1 |
| `maxDelay` (`maxDelayMillis`) | `Duration` | `PT1H` | Upper bound of the delay |
| `maxAttempts` | int | `10` | Attempts without a match until an entry is `DEAD` (`MAX_ATTEMPTS`) |
| `defaultTtl` (`defaultTtlMillis`) | `Duration` | none | Time to live of requests without their own; none means tried until `maxAttempts` |
| `jobRetries` | int | `3` | Retries of a delivery job for failures other than "no match" |
| `createTable` (`createTableEnabled`) | `Boolean` | follow the engine | Create the table if missing; default creates unless `databaseSchemaUpdate` is `false` |

Invalid values (non-positive durations, `maxAttempts < 1`, `maxDelay < initialDelay`, multiplier below 1) refuse to start the engine.

Spring Boot starter:

| Property | Type | Default | Meaning |
|---|---|---|---|
| `operaton.extensions.plugin.correlation-inbox.enabled` | boolean | `true` | Register the plugin and the `CorrelationInbox` bean |
| `operaton.extensions.plugin.correlation-inbox.initial-delay` | `Duration` | `PT10S` | see `initialDelay` |
| `operaton.extensions.plugin.correlation-inbox.backoff-multiplier` | double | `2.0` | see `backoffMultiplier` |
| `operaton.extensions.plugin.correlation-inbox.max-delay` | `Duration` | `PT1H` | see `maxDelay` |
| `operaton.extensions.plugin.correlation-inbox.max-attempts` | int | `10` | see `maxAttempts` |
| `operaton.extensions.plugin.correlation-inbox.default-ttl` | `Duration` | none | see `defaultTtl` |
| `operaton.extensions.plugin.correlation-inbox.job-retries` | int | `3` | see `jobRetries` |
| `operaton.extensions.plugin.correlation-inbox.create-table` | boolean | follow the engine | see `createTable` |

Logging is plain SLF4J, no metrics: `DEBUG` for each attempt and delivery, `WARN` for an expired entry, `ERROR` for an ambiguous entry and for entries that used up their attempts. Query the table or `InboxQuery.create().dead()` for monitoring.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

Databases: H2 (engine tests) and PostgreSQL (example integration test).

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `CorrelationInboxPlugin` | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | parameter of the `preInit` and `postInit` hooks, where the job handler and session factory are registered; `CorrelationInbox` and the job handler also read the running engine's configuration (job handlers, command executor, correlation handler) | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | the Spring Boot starter registers the plugin as a `ProcessEnginePlugin` bean | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext` | the transaction context of the inbox steps: tenant manager, job manager, database session, runtime service; the parameter of the job handler and of `onDelete` | none: public services each open their own command, while the inbox steps share the caller's transaction and session | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandExecutor` | `CorrelationInbox` runs its public operations through `getCommandExecutorTxRequired()` | none: the public API has no command executor | no (grandfathered) |
| `org.operaton.bpm.engine.impl.jobexecutor.JobHandler` | `CorrelationInboxJobHandler` is registered as the custom job type of the scheduled deliveries | none: custom job types are registered only on the impl configuration | no (grandfathered) |
| `org.operaton.bpm.engine.impl.jobexecutor.JobHandlerConfiguration` | `InboxJobConfiguration` implements it: the payload (the entry id) of each delivery job | none: the job handler contract is typed with this interface | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.TenantManager` | checks the tenants the caller may see (`isAuthenticatedTenant`) and may submit for | none found: the tenant check is on the impl manager | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.ClockUtil` | the inbox's current time for due times, expiry and retries | none: no clock in the public API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl` | `executionsOnly()` restricts a delivery to waiting executions, and the builder is wrapped into a `CorrelationSet` | none: the public `MessageCorrelationBuilder` has no executions-only switch (the code's own comment says so) | no (grandfathered) |
| `org.operaton.bpm.engine.impl.context.Context` | `Context.getCommandContext()` in `onDelete`, to reach the current command | none: no public equivalent of the current command context | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity` | parameter of the job handler's `execute`, mandated by the job handler contract | none: the job handler contract is typed with this entity | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.JobEntity` | parameter of `onDelete`; the job found by `getJobManager().findJobById` on cancel | none: the public `Job` is a read model; the job handler contract is typed with this entity | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.MessageEntity` | the delivery job, created in `schedule` with the handler type and configuration and sent to the job manager | none: creating a job of a custom type is impl only | no (grandfathered) |
| `org.operaton.bpm.engine.impl.runtime.CorrelationHandlerResult` | the result of the engine's correlation handler, read for the match | none found: `MessageCorrelationBuilder.correlateWithResult()` opens its own command, while the inbox matches inside the job's command and without the user's authorization | no (grandfathered) |
| `org.operaton.bpm.engine.impl.runtime.CorrelationSet` | the match conditions, built from the impl builder and passed to the correlation handler | none: built from the impl builder (see `MessageCorrelationBuilderImpl`) | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cfg.TransactionContext` | `InboxTxSession` attaches its commit and rollback listeners to the transaction context | none: transaction listeners are impl only | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cfg.TransactionState` | the `COMMITTING` and `ROLLINGBACK` states of those listeners | none: transaction listeners are impl only | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cfg.standalone.StandaloneTransactionContext` | the listeners are attached only when the engine runs standalone (`instanceof` check) | none: transaction listeners are impl only | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.Session` | `InboxTxSession` implements it: it commits or rolls back the database connection with the command | none: no public session SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.SessionFactory` | `InboxTxSession.Factory`, registered through `customSessionFactories` | none: no public session SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.db.sql.DbSqlSession` | reached via `commandContext.getDbSqlSession()` (no import, caught by eye, not the `CODE-13` grep): its underlying MyBatis `SqlSession` and JDBC `Connection`, which the inbox writes to directly and registers with `InboxTxSession` | none: raw JDBC on the command's own connection has no public equivalent | no (grandfathered) |

## Example

[`example/`](example/): an order process waits for the payment message; the payment provider's webhook may arrive before the order is confirmed. The webhook stores the message in the inbox, the job executor delivers it once the order waits, and a repeated webhook is recognised by its payment id. From the extension's root: `cd plugins/correlation-inbox`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify` (Testcontainers with PostgreSQL).

## Development

```bash
cd plugins/correlation-inbox   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                                     # whole extension incl. example (Docker needed)
./mvnw -B -pl correlation-inbox-plugin -am verify -Doperaton.version=2.0.0   # one Operaton version
```

Tests: engine tests on embedded H2 run the delivery jobs by hand with a frozen clock and cover immediate delivery, a message that arrives before the wait state, exact backoff delays and their cap, giving up after the attempts, time to live (also clamping the next attempt to the expiry, and an expired entry that is not delivered even if a process waits), ambiguity within and across tenants, retry and delete of dead entries, duplicate message ids (also after delivery and with a different payload), rollback and commit with the caller's transaction (also for the JDBC-only calls `delete` of a dead entry and `deleteDeliveredBefore`, and one hook registration per command), a deleted delivery job (the pending entry dies as `JOB_DELETED`, `retry` recovers it, `delete` with the job already gone), a failing receiving process (incident, entry untouched), message start events, business keys, every value type, tenants and `withoutTenantId`, tenant checks and authorization (an authenticated user with and without the tenant, a synchronous job run by a user without permissions), queries (also `deadBecause` with another state), purging, and a stale job. A concurrency test runs the same job on two threads for 20 rounds and checks one delivery per round, and another runs two engines with running job executors on one database and 60 messages (half submitted before their process exists). The example's integration test runs the webhook over HTTP against PostgreSQL with the real job executor and also checks that a submit inside a Spring transaction commits and rolls back with it. Further tests cover startup (table creation, reuse, missing table, incompatible table, table prefix without and with a schema, a missing unique index (creating on and off), a database error while checking the table, invalid settings, double registration) and the starter.

### Design notes and decisions

- Idea from [holunda-io/camunda-bpm-correlate](https://github.com/holunda-io/camunda-bpm-correlate) (Apache-2.0): persistent inbox, batch correlation with retries and error handling. This plugin is a new, much smaller design: one table, one job per entry, optimistic locking; no ingress adapters, no cockpit plugin, no polling scheduler. No code was copied or ported; see `NOTICE`.
- Own table, JDBC DDL: the engine's schema scripts are a fixed list and cannot be extended by a plugin, so the plugin creates the table itself with `CREATE TABLE IF NOT EXISTS` through the engine's data source, with only constructs H2 and PostgreSQL share (`TEXT`, `BIGINT` epoch milliseconds, `BOOLEAN`). DML runs on the connection of the engine's own command (`DbSqlSession.getSqlSession().getConnection()`), which is what makes the inbox atomic with the caller's transaction and with the job's. In a standalone engine, where MyBatis owns the transaction, the plugin registers, once per command through a per-command `Session` that it adds to the engine's session factories, transaction listeners that commit or roll back the MyBatis session with the command (plain JDBC writes do not mark the session as changed, so a command without an engine write would otherwise commit them even when it fails); under Spring or JTA the transaction manager owns the connection and nothing is registered. `DbSqlSession`, the job handler SPI (`JobHandler`, `MessageEntity`) and `CorrelationHandler`/`CorrelationSet` are `impl` packages of the engine, not public API; the build runs against every declared minor to catch a change.
- One job per entry (a `MessageEntity` with a due date and the handler type `correlation-inbox`), not a polling job: nothing runs when the inbox is empty, and the job executor's locking, priorities, tenant-awareness and incident handling apply. The job is not exclusive (exclusive jobs without a process instance would only queue behind each other); the entry's revision guards the delivery instead.
- Ambiguity detection asks the engine's `CorrelationHandler.correlateMessage` first (it returns `null` for "no match" and throws `MismatchingMessageCorrelationException` only for more than one match), then correlates through the public `MessageCorrelationBuilder`. No parsing of exception messages.
- Best guesses: the defaults (10 s, factor 2, cap 1 h, 10 attempts, 3 job retries), `Duration` setters, the table name, message id unique per database, no default time to live, `deadReason` and `lastError` stored in the row, delivered entries retained until purged.
- Not in this extension: broadcast correlation, ordering guarantees, structured (object) variables, other databases than H2 and PostgreSQL, a Cockpit plugin or REST API (the table and `CorrelationInbox` are the interface), metrics.
