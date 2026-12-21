# Idempotent Start

Rejects a second start of a process with the same business key, or returns the instance that already runs, atomically under concurrent starts.

## When to use

A process is started from the outside with a business key that identifies the business case: an order number, a claim id, a request id. The caller retries a start that timed out on its side, a broker redelivers the message that triggers it, or two nodes receive the same request. Without a guard, every retry creates another process instance, and "query for a running instance, then start" does not help: two callers can both find nothing and both start.

The plugin makes the start itself idempotent, per process definition key pattern:

- `reject`: a start with the business key of an instance that still runs fails with `DuplicateProcessInstanceException`, the type a REST layer maps to `409 Conflict`. Nothing of the second instance is stored.
- `return-existing`: the same start through `RuntimeService` (by key or id, also `createProcessInstanceBy...().startBeforeActivity(...)`) or `FormService.submitStartForm` returns the existing instance as an `ExistingProcessInstance` instead of creating one.
- Optionally an instance that **ended** within a window (for example 24 hours) still holds its business key.

Uniqueness is per process definition key, business key and tenant. It is enforced by the primary key of a table that the plugin writes in the transaction of the start: of two transactions that start the same key at the same moment, the second waits for the first and fails when it commits. This is a database guarantee, not a check before the start; the concurrency tests prove it on H2 and PostgreSQL with sixteen threads spread over two engines on one database, in every round.

Do not use it when

- you need uniqueness on something other than the business key (a variable, a combination of variables): set that value as business key, or guard it in your own code with a unique constraint;
- the process is started by a timer or signal and has no business key: instances without business key (`null` or empty) are never guarded;
- you only need to avoid a duplicate message correlation, not a duplicate start: use the message id of an inbox (for example the correlation inbox plugin of this repository).

Semantics and limits, stated plainly:

- **Transactions.** The guard row is written in the transaction of the start and deleted in the transaction that ends the instance (normal end and cancellation, also with `skipCustomListeners`). A start that fails later in the same transaction leaves no row behind; a standalone engine commits and rolls back the plugin's plain JDBC writes with the command (see Development).
- **What counts as a start.** Every start of a guarded definition: `RuntimeService` by key or id, the instantiation builder (also `startBeforeActivity`), `FormService.submitStartForm`, message start events, call activities and starts from delegates. The guard is a built-in listener, so `skipCustomListeners` does not skip it, and it runs before the start listeners of the model, so a refused start ran none of them.
- **`return-existing` needs an outer call.** It applies when the start is the command the caller called from outside the engine. A duplicate start inside another command (a call activity, a delegate that starts a process, a message correlation) is rejected even in `return-existing` mode, because the surrounding transaction failed with it; the calling command fails with `DuplicateProcessInstanceException`. A caller that may not read the existing instance or its variables (authorizations, tenant check, `enforceSpecificVariablePermission`) receives `DuplicateProcessInstanceException` instead of the instance.
- **What a refused caller learns.** `getExistingProcessInstanceId()` and the message name the existing instance only when the caller may read it: for an authenticated user who may not (authorizations or tenant check), the id is left out (`null`) and the message says that an instance the caller may not read holds the key.
- **Surrounding transactions.** A refused start inside a surrounding Spring transaction (the engine's command joins it) marks that transaction rollback-only, in both modes: catching `DuplicateProcessInstanceException` does not save it, and its commit fails with `UnexpectedRollbackException` (the example's `OrderIntakeIT` shows it). Start guarded processes outside a surrounding transaction, or in their own (`REQUIRES_NEW`), when the caller wants to continue after a duplicate.
- **Business key changes and migration.** The row follows its instance. A business key changed later (`DelegateExecution.setProcessBusinessKey`, the engine's only way to change it) moves the row to the new key, and a migration (`RuntimeService.newMigration`) to a definition with another key moves it to that key, or releases it when the new definition is not guarded; an empty new business key releases it. When the new key is held by another instance, the change or the migration fails with `DuplicateProcessInstanceException` and rolls back. The plugin learns of these changes from the engine's process instance update and migrate history events, which exist from the history level `activity` on; with history `none` (or an explicitly set `historyEventHandler`, which replaces the handlers the plugin adds to) the engine refuses to start, unless `allowUntrackedKeyChanges` is set. With that opt-out a changed or migrated key is not guarded; the old key is still freed, because a row whose instance no longer has its definition key, business key and tenant does not count as a holder at the next start.
- **Finished window.** Ended instances are read from the engine's history table `ACT_HI_PROCINST`: it needs a history level that records the end of process instances (`activity`, `audit` or `full`) and the default database history handler; otherwise the engine refuses to start (with `history=auto`, the first guarded start fails instead). The window cannot be longer than the history of the definition is kept: an instance removed by history cleanup (`historyTimeToLive`) no longer counts.
- **Several nodes.** Register the plugin on every engine that starts or ends guarded instances. A node without it does not delete the row when an instance ends there; the plugin recognises such a stale row (its instance no longer exists) at the next start with that key, removes it with a warning and lets the start through. With the engine's default id generator, concurrent starts on two nodes can also fail with the engine's own `OptimisticLockingException` on its id block row; a cluster uses `StrongUuidGenerator`, as the two-engine tests do.
- **Databases.** H2 and PostgreSQL, the two the build verifies. Any other database is refused at startup.
- **Lock timeouts.** On H2, a start that waits on the guard row longer than the database's lock timeout (behind a long start transaction of the same key) fails with the engine's `OptimisticLockingException` ("try again"), not with `DuplicateProcessInstanceException`; a REST layer that maps only the duplicate answers it with 500. PostgreSQL waits without a timeout unless `lock_timeout` is set, and a deadlock or serialization failure there is mapped the same way. Map `OptimisticLockingException` to 409 or 503 too if your starts can wait that long.
- **Duplicates detected by the database.** When a concurrent start won while this one waited, the exception has no existing instance id (`getExistingProcessInstanceId()` is `null`): the other transaction committed, but its row was not readable in this one. In `return-existing` mode the plugin reads it in a new transaction.

## Installation

Maven, plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.idempotent-start</groupId>
  <artifactId>idempotent-start-plugin</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin in the engine configuration:

```java
IdempotentStartPlugin plugin = new IdempotentStartPlugin();
plugin.addRule("order-intake", DuplicateStartMode.REJECT, Duration.ofHours(24));
plugin.addRule("invoice-*", DuplicateStartMode.RETURN_EXISTING);
configuration.getProcessEnginePlugins().add(plugin);
```

Spring Boot: the starter registers the plugin from properties.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.idempotent-start</groupId>
  <artifactId>idempotent-start-plugin-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

```yaml
operaton:
  extensions:
    plugin:
      idempotent-start:
        rules:
          - pattern: order-intake
            mode: reject
            finished-window: PT24H
          - pattern: invoice-*
            mode: return-existing
```

Shared engine or distribution: put the jar into the shared `lib/` folder and register the plugin in `bpm-platform.xml`. The engine converts a plugin property only to `int`, `long`, `float` or `boolean` and passes everything else as text, so the rules are one text property (`rulesText`, format under Configuration):

```xml
<plugin>
  <class>io.github.kthoms.operaton.plugin.idempotentstart.IdempotentStartPlugin</class>
  <properties>
    <property name="rulesText">order-intake=reject@PT24H, invoice-*=return-existing</property>
  </properties>
</plugin>
```

The table: the plugin creates `OPR_IDEMPOTENT_START` (with the engine's `databaseTablePrefix` in front) in its `postInit`, before the engine starts, if the engine itself creates its schema (`databaseSchemaUpdate` is not `false`) or `createTable` is `true`. A missing table with creation off, a table without the expected columns, or one without the primary key refuses to start the engine with the table name in the message. The DDL, for creating the table by hand (DBA-managed schemas):

```sql
CREATE TABLE OPR_IDEMPOTENT_START (
  PROC_DEF_KEY_ VARCHAR(255) NOT NULL,
  BUSINESS_KEY_ VARCHAR(255) NOT NULL,
  TENANT_ID_ VARCHAR(64) NOT NULL,          -- '' for an instance without tenant
  PROC_INST_ID_ VARCHAR(64) NOT NULL,
  CREATED_AT_ BIGINT NOT NULL,              -- epoch milliseconds
  PRIMARY KEY (PROC_DEF_KEY_, BUSINESS_KEY_, TENANT_ID_));
CREATE INDEX OPR_IDEMPOTENT_START_IDX_PI ON OPR_IDEMPOTENT_START (PROC_INST_ID_);
```

The table holds one row per running guarded instance; rows are deleted when the instance ends. The plugin never drops the table.

## Usage

### Reject a duplicate start

```java
try {
    runtimeService.startProcessInstanceByKey("order-intake", order.number(), variables);
} catch (DuplicateProcessInstanceException e) {
    e.getProcessDefinitionKey();       // "order-intake"
    e.getBusinessKey();                // the order number
    e.getTenantId();                   // null without tenant
    e.getExistingProcessInstanceId();  // the instance that holds the key (null: a concurrent start won)
    e.isExistingEnded();               // true when it ended within the finished window
}
```

A call from outside the engine always receives `DuplicateProcessInstanceException` itself, whatever the engine wrapped around it. It extends `ProcessEngineException`, so code that catches that keeps working.

### Map it to 409 in a REST layer

```java
@ExceptionHandler(DuplicateProcessInstanceException.class)
public ResponseEntity<Map<String, Object>> duplicate(DuplicateProcessInstanceException e) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("existingProcessInstanceId", e.getExistingProcessInstanceId());
    body.put("existingEnded", e.isExistingEnded());
    body.put("message", e.getMessage());
    return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
}
```

This is `OrderController.duplicate` of the example, a Spring MVC controller.

### Return the existing instance

```java
ProcessInstance instance = runtimeService.startProcessInstanceByKey("invoice-2026", invoiceNumber, variables);
if (instance instanceof ExistingProcessInstance existing) {
    // nothing was started: existing.getId() is the instance that holds the business key,
    // existing.isEnded() is true when it ended within the finished window
}
```

`ExistingProcessInstance` implements `ProcessInstanceWithVariables`: `getVariables()` are the variables of the existing instance's own scope (its current ones, or for an ended instance the ones in the history; serialized object values are not deserialized, as for a normal start), not the variables of the refused start, which are not applied anywhere. When the existing instance ends between the refused start and the lookup, the start is run again (at most three times).

### BPMN

Nothing in the model: a rule matches process definition keys. Starting the guarded process with a business key is enough, for example from a call activity:

```xml
<bpmn:callActivity id="startOrder" calledElement="order-intake">
  <bpmn:extensionElements>
    <operaton:in businessKey="${execution.processBusinessKey}" />
  </bpmn:extensionElements>
</bpmn:callActivity>
```

A duplicate there fails the calling command with `DuplicateProcessInstanceException` (in a job: the job executor retries it and raises an incident when the retries are used up).

## Configuration

Plugin (`IdempotentStartPlugin`):

| Property | Type | Default | Meaning |
|---|---|---|---|
| `rules` (`setRules`, `addRule`) | `List<StartRule>` | none | The rules in matching order; the first rule whose pattern matches a definition key applies. No rules: nothing is guarded (logged at `WARN`). |
| `rulesText` (for `bpm-platform.xml`) | text | none | The rules as text: `pattern=mode` or `pattern=mode@window`, separated by `,` or `;`, for example `order-intake=reject@PT24H, invoice-*=return-existing`. Replaces `rules`. |
| `createTable` (`createTableEnabled` in `bpm-platform.xml`) | `Boolean` | follow the engine | Create the table if missing; the default creates it unless `databaseSchemaUpdate` is `false`. |
| `allowUntrackedKeyChanges` | boolean | `false` | Let the engine start although business key changes and migrations cannot be followed (history `none`, or an explicitly set `historyEventHandler`). Risk: a changed business key or a migration to another guarded definition is then not guarded. |

A rule (`StartRule`):

| Part | Type | Required | Meaning |
|---|---|---|---|
| `pattern` | text | yes | A process definition key, or a pattern in which `*` stands for any characters (`order-*`). Case-sensitive, matches the whole key; no blanks and none of `= , ; @`. |
| `mode` | `reject` \| `return-existing` | yes | What a duplicate start does (`DuplicateStartMode.REJECT`, `RETURN_EXISTING`). |
| `finishedWindow` | `Duration` (ISO-8601, `PT24H`, `P7D`) | no | Also count instances that ended at most this long before the start (inclusive). Positive, at most 36500 days. Unset: running instances only. |

Invalid rules (empty or malformed pattern, missing mode, a window that is zero, negative or longer than 36500 days, a pattern configured twice) and a window on an engine without suitable history refuse to start the engine, with the rule in the message.

Spring Boot starter:

| Property | Type | Default | Meaning |
|---|---|---|---|
| `operaton.extensions.plugin.idempotent-start.enabled` | boolean | `true` | Register the plugin |
| `operaton.extensions.plugin.idempotent-start.rules[n].pattern` | text | required | see `pattern` |
| `operaton.extensions.plugin.idempotent-start.rules[n].mode` | `reject` \| `return-existing` | required | see `mode` |
| `operaton.extensions.plugin.idempotent-start.rules[n].finished-window` | `Duration` | none | see `finishedWindow` |
| `operaton.extensions.plugin.idempotent-start.create-table` | boolean | follow the engine | see `createTable` |
| `operaton.extensions.plugin.idempotent-start.allow-untracked-key-changes` | boolean | `false` | see `allowUntrackedKeyChanges` |

An invalid rule fails the application context with its index (`...rules[1] is invalid: ...`).

Logging is plain SLF4J: `INFO` once at startup with the table and the rules, `WARN` for a removed stale row and for a plugin without rules, `DEBUG` for every guarded start, refused start and end.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

Databases: H2 (engine tests) and PostgreSQL 17 (the concurrency integration test and the example's integration test).

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of the plugin | pre-approved: no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | the plugin interface registered through `processEnginePlugins` (the Spring Boot starter declares the bean as this type) | pre-approved: no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | parameter of the plugin lifecycle hooks, where the plugin installs its parse listener, interceptor, history handler and session factory | pre-approved: no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.interceptor.CommandInterceptor` | base of `DuplicateStartInterceptor`, which sits in the command chain before the transaction interceptors | none: the public `ProcessEngineConfiguration` has no interceptor setter | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.Command` | the command type the interceptor inspects and that `ReadableCmd` and `LookupExistingCmd` implement | none: the command chain is typed on it | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext` | per-command context (configuration, DB session, transaction, execution manager) used by the lookup, readable and guard commands | none found: the public API has no command context; `ProcessEngineContext` only manages the context lifecycle | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cmd.StartProcessInstanceCmd`, `org.operaton.bpm.engine.impl.cmd.StartProcessInstanceAtActivitiesCmd`, `org.operaton.bpm.engine.impl.cmd.SubmitStartFormCmd` | `instanceof` checks that decide which start commands are guarded | none: a start is recognised by the command class in the chain | no (grandfathered) |
| `org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener` | `StartGuardParseListener` marks the start events of each deployed process definition at parse time | none found: the public API exposes no parse listener; the public `ExecutionListener` runs only once an instance exists | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity` | parameter of the parse callback; the definition the guard is attached to | none: the callback receives the entity before the deployment is visible through the public `RepositoryService` | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.xml.Element` | the BPMN XML element of the process and its start events, read for the guard configuration | none found: the public model API would require re-parsing the resource (not checked against its element types) | no (grandfathered) |
| `org.operaton.bpm.engine.impl.history.handler.HistoryEventHandler` | `KeyTracker` is registered as a history handler to follow business key changes and migrations | none: `customHistoryEventHandlers` accepts only this type | no (grandfathered) |
| `org.operaton.bpm.engine.impl.history.event.HistoryEvent`, `org.operaton.bpm.engine.impl.history.event.HistoricProcessInstanceEventEntity`, `org.operaton.bpm.engine.impl.history.event.HistoryEventTypes` | the update and migrate events `KeyTracker` reads to detect key changes | none: the public `HistoryService` reads committed rows, while the guard needs the event inside the transaction | no (grandfathered) |
| `org.operaton.bpm.engine.impl.history.HistoryLevel` | `HistoryRequirement` checks that the configured history level produces the events the guard needs | partial: the public `ProcessEngineConfiguration.getHistory()` returns the level name only, the event check is on this enum | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cfg.TransactionContext`, `org.operaton.bpm.engine.impl.cfg.TransactionState`, `org.operaton.bpm.engine.impl.cfg.standalone.StandaloneTransactionContext` | `GuardTxSession` commits or rolls back the guard's own connection with the standalone engine transaction | none found: the public API has no transaction listener | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.Session`, `org.operaton.bpm.engine.impl.interceptor.SessionFactory` | `GuardTxSession` and its factory register the connection handling for each command | none: session factories are registered on the impl configuration only | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity` | `EngineAccess` reads the running instance and its process definition key inside the command | none found: a public query runs as a nested command, the plugin reads the entity in the running command's transaction | no (grandfathered) |
| `org.operaton.bpm.engine.impl.context.Context` | `EngineAccess` reads the current command invocation and command context | none found: `ProcessEngineContext` manages the context lifecycle only | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.ClockUtil` | `EngineAccess` reads the engine clock for the guard time window | none: the public `ProcessEngineConfiguration` exposes no clock | no (grandfathered) |

## Example

[`example/`](example/): an order intake service that a shop posts orders to; a retried or concurrent post of the same order number is answered with 409 and the existing order process, also within 24 hours after the order was accepted. From the extension's root: `cd plugins/idempotent-start`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify` (Testcontainers with PostgreSQL).

## Development

```bash
cd plugins/idempotent-start   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                                       # whole extension incl. example (Docker needed)
./mvnw -B -pl idempotent-start-plugin -am verify -Doperaton.version=2.0.0   # one Operaton version
```

Tests: engine tests on embedded H2 cover reject mode (a duplicate with the exact message and fields, other business keys and definitions, unguarded definitions, instances without or with an empty business key, the key freed by the end, by cancellation and by cancellation without custom listeners, an instance that ends in its start transaction, a start that fails after the guard leaves no row, the instantiation builder with skipped listeners, message start events, start forms, call activities, a start from a delegate inside another command, a stale row of a vanished instance, the guard before the model's start listeners, definitions loaded after an engine restart, tenants), return-existing mode (the running instance with its variables, instantiation builder and start form, a suspended instance, starts that cannot return an instance, a caller without read permission on the instance or only on its variables, the retry when the holder ends before the lookup for all three start commands and its limit of three attempts), the row following its instance (migration to another guarded key, onto a taken key, to and from an unguarded definition, a changed, a taken and a removed business key, a modification that cancels every activity, a cascading deployment deletion, a stale row after an untracked migration), the existing id withheld from a caller who may not read it, the finished window with a frozen clock at its boundaries (just after the end, exactly at the window, one millisecond outside, a running instance of any age, the ended instance returned with its historic variables), configuration (pattern matching, rule order, the text form and its errors, invalid rules and windows at their bounds, a window without history, with `history=auto`, without the default history handler, history `none` with and without `allowUntrackedKeyChanges`, an explicit `historyEventHandler`, double registration, table creation off, an existing table, a table without its primary key or of another shape, a schema-qualified table prefix), database failures of the guard (a dropped table: `IdempotentStartException` with the key; an H2 lock timeout: `OptimisticLockingException`) and `bpm-platform.xml` parsed by the engine's own parser. `ConcurrentStartTest` starts one business key from sixteen threads spread over two engines on one database at once, for ten rounds per mode, half of the rounds with the winner's transaction held open so that the others must wait on the primary key, and asserts one instance per round, only duplicates (or the one instance) for the others, and that the database detected some of them (in return-existing mode: that the lookup answered such duplicates with the holder); a control without the plugin creates sixteen instances. `PostgresConcurrentStartIT` runs the same rounds, both modes, against PostgreSQL 17 (Testcontainers) with every round racing the two engines. The starter has an `ApplicationContextRunner` test with an engine built from the bound plugin. The example's `OrderIntakeIT` runs the HTTP scenario against PostgreSQL and shows that a refused start rolls a surrounding Spring transaction back.

### Design notes and best-guess decisions

- **Where the guard hooks in.** A BPMN parse listener (`customPostBPMNParseListeners`, `ProcessEngineConfigurationImpl.java:3460` in 2.2.2, `:3447` in 2.0.0) adds a built-in start and end listener to every process definition whose key matches a rule (`CoreModelElement.addBuiltInListener`, `CoreModelElement.java:133` in 2.2.2, `:143` in 2.0.0; a built-in listener is also in the normal listener list and is the kind `skipCustomListeners` keeps). The start listener is inserted at index 0, so it runs before the model's own start listeners. It fires for every way an instance starts, because they all go through `PvmExecutionImpl.start`/`startWithoutExecuting` and `FIRE_PROCESS_START` (`PvmExecutionImpl.java:293` in 2.2.2, `:291` in 2.0.0). This was preferred over intercepting the start commands, which would miss message starts, call activities and starts from delegates.
- **Why a table with a primary key.** A query for a running instance followed by the start is a check-then-act race, and the engine's own tables have no unique constraint on the business key. The plugin's table has the primary key `(PROC_DEF_KEY_, BUSINESS_KEY_, TENANT_ID_)`; the start listener inserts the row on the command's connection (`DbSqlSession.getSqlSession().getConnection()`), so it commits or rolls back with the start. Before the insert it reads the row: a row whose instance still runs (`ExecutionManager.findExecutionById`, which also sees an instance started earlier in the same command) is a duplicate without touching the primary key; a row whose instance no longer exists is stale and deleted. The insert decides: H2 and PostgreSQL let the second inserter of a key wait for the first transaction and fail with SQL state `23505` when it commits (or succeed when it rolls back). A lock conflict that is not a duplicate (H2 lock timeout, PostgreSQL deadlock or serialization failure) is thrown as `OptimisticLockingException`, the engine's "try again" type. With a finished window, history is read after the insert, so an instance that ended in a transaction this one waited for is seen.
- **Transactions in a standalone engine.** A plain JDBC write does not mark MyBatis' session as dirty, so a failing command would not roll it back and closing the connection would commit it. A per-command session (`customSessionFactories`) registers, once per command, transaction listeners that commit and roll back the MyBatis session with the command; under Spring or JTA the transaction manager owns the connection. The same construction as the correlation inbox plugin of this repository (copied, not shared: extensions do not depend on each other).
- **Return-existing.** A command interceptor before the engine's transaction interceptors (`customPreCommandInterceptorsTxRequired`, added before the defaults in `ProcessEngineConfigurationImpl.initCommandInterceptorsTxRequired`, `ProcessEngineConfigurationImpl.java:1500` in 2.2.2, `:1489` in 2.0.0) sees the command after its transaction was rolled back. It acts only for a call from outside any command (`Context.getCommandInvocationContext()` is `null`; `Context.getCommandContext()` returns `null` in 2.0 and 2.1 but throws in 2.2, so it is not used for this) and only when the refused instance is the command's own start: the listener records the running command (`CommandInvocationContext.getCommand()`, `CommandInvocationContext.java:71` in all three) for a start without super execution, and the interceptor compares it with its own command. It then reads the holder in a new command through the engine's query API, so the caller's authorizations apply. The start commands it answers are `StartProcessInstanceCmd`, `StartProcessInstanceAtActivitiesCmd` (both return `ProcessInstanceWithVariables`) and `SubmitStartFormCmd`; message correlation returns a correlation result and is rejected instead.
- **Following the instance.** The engine has no listener for a business key change or a migration, but it produces a history event for both: `PvmExecutionImpl.setProcessBusinessKey` a process instance update event (`PvmExecutionImpl.java:1163` in 2.2.2, `:1188` in 2.0.0), a migration a process instance migrate event after the new definition is set (`MigratingActivityInstance.migrateState` sets it, then `migrateHistory`, `MigratingActivityInstance.java:477` and `:377` in 2.2.2; `:372` in 2.0.0). Both are produced from the history level `activity` on (`HistoryLevelActivity.java:43-44`). The plugin adds a handler to `customHistoryEventHandlers` (`ProcessEngineConfigurationImpl.java:3875` in 2.2.2, `:3864` in 2.0.0), which the engine's composite handler calls inside the command that made the change (`initHistoryEventHandler`); it compares the instance's row with its current definition key, business key and tenant and moves or releases it, claiming the new key like a start. A holder only counts when it still has the key, so a row the plugin did not see moving is freed at the next start. Alternatives checked: intercepting the commands would miss `setProcessBusinessKey` from delegates; a periodic reconciliation would leave a window in which the new key is unguarded.
- **Non-public engine API.** `DbSqlSession`, `ExecutionManager`, `Context`, `CommandInvocationContext`, the parse listener, interceptor and session factory SPIs, `ClockUtil` and the start command classes are in `org.operaton.bpm.engine.impl`. Every use outside the documented extension points is in `EngineAccess`; the tests run on every declared minor.
- **Best guesses.** Uniqueness includes the tenant; instances without business key (also an empty one) are not guarded; the first matching rule applies and a pattern configured twice is an error; `*` is the only wildcard; the window is inclusive at its boundary and read from the engine's history rather than kept in the plugin's table (so the table needs no cleanup, and history cleanup bounds the window); a stale row is replaced with a `WARN` rather than refusing the start; `return-existing` runs the start again at most three times when the holder ends in between; the exception type extends `ProcessEngineException`; the table name `OPR_IDEMPOTENT_START`; only H2 and PostgreSQL are claimed.
- **Not in this extension.** Uniqueness on variables, `return-existing` for message correlation, following key changes without history events (history `none`: refused unless `allowUntrackedKeyChanges`), other databases than H2 and PostgreSQL. Written from scratch; no code was copied or ported from another project.
