# History Archive S3 Plugin

Archives the history of finished process instances as JSON documents on S3-compatible storage, so the engine database
can be cleaned while the history stays retrievable.

## When to use

The engine's history cleanup keeps the database small by deleting the history of instances whose time to live has
ended. If you must still be able to answer "what happened in this claim, two years ago?" (audit, support, legal
retention), you need the history somewhere cheaper than the engine database. This plugin writes **one JSON document per
finished process instance** (the instance, its activities, tasks, variables with typed values, incidents, decisions,
user operations, job and external task logs, comments) to an S3 bucket (AWS S3, MinIO, Ceph, LocalStack), driven by the
job executor and independent of the cleanup, and reads it back by process instance id without touching the engine
database.

* **Archive before cleanup.** Archiving must run before the history of an instance is removed. The scheduled sweep
  (`sweep-interval`) puts an instance into a batch within one interval plus `sweep-min-age` after it finished; when it
  falls behind, it takes the instances whose removal time comes first ahead of the backlog. What is guaranteed, and how
  a loss is reported:
  * **Explicit ids** (`archiveNow`, `ArchiveRequest.processInstanceIds`) and instances already in a batch: an instance
    whose history is gone when its job runs **fails the job** (an incident) naming the instance.
  * **The sweep** cannot see history that cleanup removed before the sweep reached it. It works from the removal time the
    engine stores on every history row and raises an incident of type `history-archive-s3-cleanup` whenever cleanup
    may have removed an instance before the sweep took it; the sweep itself goes on. Nothing is skipped silently; see
    [Sweep and history cleanup](#usage).
* **Idempotent.** The key of a document is `<prefix><processInstanceId>.json.gz` (or `.json`). Archiving an instance
  that is archived already changes nothing (unless `overwrite` is on), so retries, overlapping batches and a repeated
  sweep are harmless.
* **Integrity.** The SHA-256 of the stored bytes is kept in the object's metadata and verified on every read. A missing
  bucket is an error on every path, never "not archived".

Not for: searching or aggregating history (use the [History OpenSearch Plugin](../history-opensearch/)), streaming
history events (use the [History Kafka Plugin](../history-kafka/)), or archiving **running** instances (only finished
ones are archived). Embedded sub-processes belong to their instance and are in its document; the instance a call
activity starts is a process instance of its own and gets **its own document** (its `superProcessInstanceId` and
`rootProcessInstanceId`, and the parent's `calledProcessInstanceId` on the call activity, link them). Not archived: task
attachments (`TaskService.createAttachment`: neither their content nor their metadata; file-typed *variables* are
archived, content included, as Base64), historic variable *details* (the history of every value change; the last value
is archived) and form properties. Retention of the archive itself is the bucket's: use an S3 lifecycle rule.

## Installation

**Spring Boot** (Operaton Spring Boot starter 2.x):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.history-archive-s3</groupId>
  <artifactId>history-archive-s3-plugin-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

The starter registers the plugin and exposes the `HistoryArchive` bean.

**Plain engine**: add `history-archive-s3-plugin` (the starter is optional) and register the plugin:

```java
HistoryArchiveS3Plugin plugin = new HistoryArchiveS3Plugin();
plugin.setBucket("operaton-history");
plugin.setRegion("eu-central-1");
plugin.setSweepInterval("PT15M");
configuration.getProcessEnginePlugins().add(plugin);
// after the engine is built: HistoryArchive archive = plugin.getArchive();
```

or in `operaton.cfg.xml`:

```xml
<property name="processEnginePlugins"><list>
  <bean class="io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveS3Plugin">
    <property name="bucket" value="operaton-history"/>
    <property name="sweepInterval" value="PT15M"/>
  </bean>
</list></property>
```

**Shared engine / distribution**: put the jar into the container's `lib/` and add the plugin to the `process-engine`
element of `bpm-platform.xml`. Every property in the table below can be set there: the plugin's setters take strings,
numbers and booleans only (lists comma-separated), which is all `bpm-platform.xml` can pass. The AWS SDK v2 (`s3`,
`apache-client`) is a dependency of the plugin; Operaton and Jackson are `provided`.

```xml
<plugin>
  <class>io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveS3Plugin</class>
  <properties>
    <property name="bucket">operaton-history</property>
    <property name="region">eu-central-1</property>
    <property name="sweepInterval">PT15M</property>
    <property name="parts">ACTIVITIES,TASKS,VARIABLES,INCIDENTS</property>
    <property name="sweepProcessDefinitionKeys">claim-settlement,invoice</property>
  </properties>
</plugin>
```

Requirements: the bucket exists (the plugin never creates it; engine start fails when it is missing or not accessible,
unless `verify-bucket-on-start` is off); the job executor is active on at least one node; the history level is not
`none` (`full` archives everything, a lower level archives what it records). Credentials come from `access-key` and
`secret-key`, else from the AWS default provider chain. The identity needs `s3:PutObject`, `s3:GetObject` and
`s3:ListBucket` (the latter so that a missing object is a 404, not a 403) on the bucket and prefix.

## Usage

**Scheduled** (the usual way): set `sweep-interval`. The plugin keeps one self-rescheduling timer job per engine (per
database, whatever the number of nodes); each run creates an engine batch (type `history-archive-s3`) for the instances
that finished since the previous run and moves a cursor (engine property `history-archive-s3.sweep.cursor`). The batch
is a normal engine batch: its jobs run on the job executor, a failed job is retried and ends as an incident, and it
shows up in Cockpit.

**All nodes of a cluster need the same sweep configuration** (interval, min age, filters, start): whichever node's job
executor picks up the timer sweeps with its own settings. The timer carries its interval, so a node without
`sweep-interval` keeps the chain going with that interval (and logs a warning) instead of ending it. To end the
scheduled sweep, remove `sweep-interval` from every node and delete the timer job (`history-archive-s3-sweep`, e.g.
`ManagementService.deleteJob`); a node that still has an interval schedules a new timer when it starts.

**On demand**, from Java:

```java
HistoryArchive archive = plugin.getArchive();           // or the Spring bean

archive.sweep();                                         // one sweep now: Optional<Batch>
archive.archive(ArchiveRequest.builder()                 // a batch for a selection
        .processDefinitionKeys(List.of("claim-settlement"))
        .finishedBefore(Instant.parse("2026-01-01T00:00:00Z"))
        .limit(5000)
        .build());
archive.archive(ArchiveRequest.builder().processInstanceIds(ids).build());
archive.archiveNow(processInstanceId);                   // one instance, in this thread: ArchiveResult
archive.sweepCursor();                                   // Optional<Instant>: up to where the sweep has batched
archive.resetSweepCursor(instant);                       // move the cursor (operaton-admin)
archive.acceptCleanupGap();                              // resolve the plugin's cleanup incidents (operaton-admin)
```

A request without ids and without criteria selects **every** finished instance of the engine; set a `limit` or criteria
to archive less (`limit` together with ids is rejected).

**Authorization.** With authorization on and a user authenticated, `archive`, `sweep` and `archiveNow` require the
permission to create a batch (`CREATE` on `BATCH`, like any batch) or `operaton-admin`; `resetSweepCursor` and
`acceptCleanupGap` change engine state and require `operaton-admin`. What is selected and written never depends on
the caller's other authorizations or tenants: the plugin reads the history with the engine's authorization and tenant
checks off, so a sweep by any user takes every finished instance and a document is always complete. The read methods
below touch only S3 and check nothing; authorize their callers in your application.

**Reading back**, with no engine database involved:

```java
boolean there = archive.isArchived(id);
JsonNode doc  = archive.read(id);        // ArchiveNotFoundException when there is none
byte[] json   = archive.readJson(id);    // the JSON bytes, e.g. to stream them to a client
String key    = archive.key(id);         // the object key under the configured compression; archive.bucket()
```

`ArchiveNotFoundException` (a `HistoryArchiveException`) means the bucket exists and holds no archive of the instance;
any other `HistoryArchiveException` is a failure (a missing or inaccessible bucket, a corrupt object, an S3 error),
never "not archived". `archiveNow` returns an `ArchiveResult` (bucket, key, size, whether it wrote).

Every document starts with `schemaVersion` (1), `engine`, `archivedAt` and `parts`, followed by `processInstance`
and one array per archived part: `activityInstances`, `taskInstances`, `variableInstances`, `incidents`,
`decisionInstances`, `userOperationLog`, `jobLog`, `externalTaskLog`, `comments`. Dates are ISO-8601 instants in UTC.
A variable is `{"id", "name", ..., "typedValue": {"type": "long", "value": 250}}`; objects, JSON and XML keep their
serialized text (`valueSerialized`, `objectTypeName`, `serializationDataFormat`) and are never deserialized; bytes and
files are Base64 (`valueBase64`). A value the archive cannot represent fails the instance's archive job: nothing is
dropped or stringified.

**Sweep semantics.** A sweep takes the instances that finished at or after the cursor and at or before
`now - sweep-min-age`, oldest first, at most `sweep-max-instances` per batch, and creates the batch and moves the cursor
in one transaction. The batch is durable, so it is never created twice; failures are handled by retrying and fixing its
jobs. `sweep-min-age` keeps the cursor behind engine transactions that are still running and commit their history late:
set it above your longest transaction, plus the clock difference between your nodes. When a window is full, the next
one starts at the last end time, so a few instances at the edge are taken twice (an existing archive is skipped). The
one exception to the maximum: when more than `sweep-max-instances` instances share one end time (one millisecond; one
second on a database that stores seconds, such as MySQL's `datetime`), the batch takes all of them, so a batch holds at
most the larger of `sweep-max-instances` and the number of instances that finished at the same instant. To archive
older instances (after changing the filters, or from before `sweep-start-from`), use `archive(ArchiveRequest)` with a
time range; moving the cursor back with `resetSweepCursor` works too.

**Sweep and history cleanup.** The engine's (default, removal-time based) history cleanup deletes the history of an
instance once the removal time on its row has passed (`REMOVAL_TIME_ <= now`). Every instance of a process instance tree
carries the removal time of its root: the root's end (or start, with the removal-time strategy `start`) plus the root
definition's time to live. The sweep works from these removal times, not from the time to live of the swept definitions,
so it is right for call-activity children, tenants, shared definitions, `P0D`, the strategy `start` and custom removal
time providers alike:

* **Behind.** When the main window is full, the sweep also takes, beyond the window, the instances whose removal time
  comes before `now + 2 × sweep-interval + sweep-min-age`, most urgent first (at most `sweep-max-instances` more; with
  more due, those with the earliest removal times). A backlog with a long time to live therefore never starves instances
  that are cleaned soon. They are taken again, and skipped, when the main window reaches them (with `overwrite` on,
  rewritten); after a capped urgent lane a few instances can be taken twice in this way too: extra work, never a loss.
* **Reports.** The sweep records when it ran and the earliest removal time of what it left behind. The plugin raises an
  incident of type `history-archive-s3-cleanup`:
  * when an instance the previous sweep left behind has passed its removal time before this sweep (configuration
    `sweep-gap`);
  * when a sweep comes later than the lookahead after the previous one (a stopped job executor, a paused timer) and
    instances that finished in between may already have reached their removal time (judged with the smallest history
    time to live of all deployed definitions, roots of any tree; configuration `sweep-gap`);
  * when the sweep takes instances that were due for cleanup already (a time to live shorter than the cadence, `P0D`,
    the strategy `start`): they are archived, but others like them may be gone (configuration
    `removal-due:<processDefinitionId>`, one per definition).

  A report never stops the sweep. Each condition raises one incident and logs at ERROR; while it is open, a repeat only
  logs. Check, then resolve them with `archive.acceptCleanupGap()`; a condition that persists is reported again.

  **Where to find them:** the incidents reference no process instance, job or process definition (a definition
  reference would block deleting its deployment), so Cockpit's process views do not list them. Query them by type: in
  Java `runtimeService.createIncidentQuery().incidentType("history-archive-s3-cleanup")`, over REST
  `GET /engine-rest/incident?incidentType=history-archive-s3-cleanup` (and `/engine-rest/history/incident` for resolved
  ones); alert on that query or on the ERROR log line `History Archive S3: …`. The definition concerned is named in the
  configuration (`removal-due:<processDefinitionId>`) and the message. Neither the open incidents nor their history
  rows have a removal time, so history cleanup never removes them: they stay until acknowledged, and the historic rows
  (one per acknowledged report) remain.
* **The first sweep** starts at `sweep-start-from` (default: the epoch) and takes what is there. History that cleanup
  removed before the plugin ever swept was never the sweep's to archive; instances it finds due already are logged at
  WARN, not reported. It marks the engine as swept (property `history-archive-s3.sweep.initialized`): a cursor that is
  deleted afterwards makes the sweep fail ("… is missing") instead of starting over; set it again with
  `resetSweepCursor`. The sweep's state lives in `history-archive-s3.sweep.cursor` and `history-archive-s3.sweep.state`.
* **Cleanup strategy `endTimeBased`** (the engine computes the deletion point from end time and the time to live of the
  instance's own definition, and the rows carry no removal time) is not supported by the sweep: an engine with
  `sweep-interval` does not start, and `sweep()` fails with the reason. `archive(ArchiveRequest)` and `archiveNow` work.
* **Short time to live.** Every deployed process definition whose history time to live (`P0D` included) is shorter than
  twice `sweep-interval + sweep-min-age` is logged at WARN, once per definition and node: at engine start (with
  `sweep-interval`) and by the first sweep after a deployment (the sweep lists the definitions only when the number of
  deployments or the latest one changed). Such instances can be cleaned before any sweep sees them, usually without a
  trace; archive them explicitly or raise the time to live. A time to live changed later with
  `updateProcessDefinitionHistoryTimeToLive` is checked again with the next deployment or engine start.
* At engine start, the plugin logs at ERROR when the last sweep left instances whose removal time has passed.

Not covered: an instance that finishes and is removed between two on-time sweeps (a time to live shorter than the
cadence) is only reported if the sweep finds others of its kind still there; deleting history by hand
(`HistoryService.deleteHistoricProcessInstance`, a removal-time batch) is not cleanup and is not reported.

## Configuration

Spring Boot prefix `operaton.extensions.plugin.history-archive-s3.`; the plugin's setters (Java, Spring XML,
`bpm-platform.xml`) have the same names in camelCase (`sweepInterval`). On the plugin every value is a string, number or
boolean: durations are ISO 8601 (`PT15M`), lists comma-separated (`TASKS,VARIABLES`); Spring Boot takes any Spring
`Duration` format (`15m`) and YAML lists. Invalid values stop the engine start.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Register the plugin (Spring Boot only). |
| `bucket` | none, required | The bucket the archives are written to. |
| `prefix` | `history/` | Key prefix; a trailing `/` is added. Keys are `<prefix><processInstanceId>.json.gz`. |
| `endpoint` | none | Endpoint override for S3-compatible services; unset for AWS S3. |
| `allow-insecure-http` | `false` | Allows an `http://` `endpoint` for a host that is not a loopback address, and logs a warning at startup. Without it, plain http is accepted for `localhost`, `127.x.x.x`, `::1` and `0:0:0:0:0:0:0:1` only, so credentials and signed requests do not travel in clear text. Only `http` and `https` are accepted either way. Upgrading from earlier versions: a plain `http://` URL to a non-loopback host (for example a Docker service name such as `http://minio:9000`) is now refused at startup; set `allow-insecure-http=true` for it, or use `https`. |
| `region` | `us-east-1` with an endpoint, else the AWS chain | AWS region. |
| `access-key`, `secret-key`, `session-token` | none | Static credentials (together); unset: the AWS default provider chain. Never logged. |
| `path-style-access` | `true` with an endpoint, else `false` | Path-style addressing. |
| `connect-timeout`, `socket-timeout` | `10s`, `60s` | HTTP timeouts. |
| `compression` | `GZIP` | `GZIP` or `NONE`. Reading accepts both, whatever is configured. |
| `parts` | all | Which parts besides the process instance a document contains (`ACTIVITIES`, `TASKS`, `VARIABLES`, `INCIDENTS`, `USER_OPERATIONS`, `DECISIONS`, `JOB_LOGS`, `EXTERNAL_TASK_LOGS`, `COMMENTS`), comma-separated on the plugin. At least one; an empty value fails the start. |
| `overwrite` | `false` | Replace an existing document instead of keeping it. |
| `verify-bucket-on-start` | `true` | Check at engine start that the bucket is reachable. |
| `instances-per-job` | `25` | Process instances one batch execution job archives (the engine's `invocationsPerBatchJobByBatchType` does not apply). Keep `instances-per-job` × `socket-timeout` below the job executor's lock time (default 5 minutes). |
| `jobs-per-seed` | `0` | Batch execution jobs one seed job creates; `0`: the engine's `batchJobsPerSeed`. |
| `sweep-interval` | none | Interval of the scheduled sweep; unset: no schedule. Needs the default `removalTimeBased` cleanup strategy. The same on all nodes. |
| `sweep-min-age` | `PT5M` | A sweep only takes instances that finished at least this long ago. |
| `sweep-start-from` | `1970-01-01T00:00:00Z` | The first sweep takes instances that finished at or after this ISO 8601 instant (UTC, e.g. `2026-01-01T00:00:00Z`). |
| `sweep-max-instances` | `10000` | The most instances one sweep puts into one batch; exceeded only by instances that share one end time (see Sweep semantics). |
| `sweep-process-definition-keys`, `sweep-tenant-ids` | all | A sweep only takes these process definitions or tenants (comma-separated on the plugin). |
| `batch-history-time-to-live` | engine default | Time to live of the history of finished archive batches, in the engine's format: `P<n>D` (e.g. `P30D`) or a number of days (`30`); anything else (`PT12H`) fails the start. |
| `max-archive-size` | `67108864` (64 MiB) | Largest archive in bytes, from 1 to 2147483638 (`Integer.MAX_VALUE - 9`); Spring Boot also takes `64MB`. It bounds the archive document (before compression on write, after decompression on read) and the stored object. An archive over the limit is not written: the job of the archive batch (or `archiveNow`) fails with a `HistoryArchiveException` naming the process instance, the size and the limit, the batch job ends as a failed job with an incident once its retries are used. The instance is not archived and its history stays in the database until the engine's history cleanup removes it at its removal time; the sweep's cursor has moved past it, so neither the sweep nor a `history-archive-s3-cleanup` report brings it back, and the failed job is the only signal. Before the removal time, raise `max-archive-size` (a startup property: restart the engine nodes) and retry the failed job or incident (`setJobRetries`), or restrict the archived `parts`. Reading an object over the limit, or a gzip object that decompresses to more than the limit, fails with a `HistoryArchiveException`. The plugin never writes an archive it could not read back; raise the limit before reading archives that were written with a higher one. A value outside the bounds fails the start. |
| `incident-message-limit` | `2000` | Longest message of a `history-archive-s3-cleanup` incident, 1 to 4000; a longer message is cut and ends in `...` (the ERROR log line keeps it whole). The engine stores it in `ACT_RU_INCIDENT.INCIDENT_MSG_`, `NVARCHAR2(2000)` on Oracle and 4000 characters on PostgreSQL, MySQL, MariaDB, SQL Server, DB2 and H2 (the engine's create scripts `org/operaton/bpm/engine/db/create/activiti.<database>.create.engine.sql` in `operaton-engine`), and does not shorten it itself. 2000 is safe on every database; elsewhere you may raise it to 4000. A value outside 1 to 4000 fails the start. Upgrading from 0.1.x: the message was cut at a fixed 3900 characters; set 4000 on a database other than Oracle for nearly the old behaviour (a cut at 4000 instead of 3900). |

Secrets never appear in logs, exception messages or `toString()`. Log and exception messages name the process instance,
bucket and key, never variable values; the exception message of a failed job is stored in the engine database and
shown in Cockpit, so it carries identifiers and S3 error codes only.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.2 | yes |
| 2.1 | yes |
| 2.0 | yes |

S3: LocalStack 3.8 in the tests and the example (AWS SDK for Java v2).

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `HistoryArchiveS3Plugin` | CODE-6 requires every plugin class to extend it; there is no public base class to extend instead | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | `preInit` parameter, which registers the batch, job, incident and interceptor handlers; also read elsewhere in the plugin (command executor, batch and incident handler lookups) | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.batch.BatchJobHandler` | the engine's batch type SPI, implemented by `ArchiveBatchJobHandler` (type `history-archive-s3`): creates the batch's jobs, executes each job, and codes the job configuration | none found: a custom batch type can be registered only through the impl configuration (`setCustomBatchJobHandlers`); the public `Batch` interface is read-only and the public services create only built-in batch types | no (grandfathered) |
| `org.operaton.bpm.engine.impl.batch.BatchJobConfiguration` | the configuration the engine stores with each batch job: `newConfiguration` builds it, `execute` reads its byte array id, `onDelete` deletes that array | none found: part of the `BatchJobHandler` SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.batch.BatchJobContext` | the context of one batch job creation (batch and stored configuration), passed to `createJobInstance` | none found: part of the `BatchJobHandler` SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.batch.BatchJobDeclaration` | the declaration of the batch job type (`new BatchJobDeclaration(TYPE)`), used to create the batch's jobs | none found: part of the `BatchJobHandler` SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.batch.BatchEntity` | the engine's batch row: `ArchiveBatches` creates it (type, start time, configuration, job definitions); the job handler reads its configuration and sets its execution start time | none found: the public `Batch` interface is read-only, so the row can be written only through this entity | no (grandfathered) |
| `org.operaton.bpm.engine.impl.jobexecutor.JobDeclaration` | the generic declaration type of `getJobDeclaration()` (`JobDeclaration<BatchJobContext, MessageEntity>`), which creates the batch jobs | none found: part of the `BatchJobHandler` SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.jobexecutor.JobHandler` | the engine's job handler SPI, implemented by `SweepJobHandler` (type `history-archive-s3-sweep`), which runs the sweep and schedules its next timer | none found: custom job handler types are registered only through the impl configuration (`setCustomJobHandlers`) | no (grandfathered) |
| `org.operaton.bpm.engine.impl.jobexecutor.JobHandlerConfiguration` | the configuration interface of the sweep timer (`SweepJobHandler.Configuration`), which carries the schedule interval in the timer's canonical string | none found: part of the `JobHandler` SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.JobEntity` | the batch jobs the handler creates (`createJobs`) and deletes (`deleteJobs`) | none found: the public `ManagementService` can query and delete jobs but cannot create one for a custom type | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.JobManager` | `CommandContext.getJobManager()`: inserts the batch jobs, schedules the sweep timer, and finds jobs by job definition and by handler type (the sweep's existence check) | none found: the public `JobQuery` has no handler type filter, and no public API inserts or schedules jobs of a custom type | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.TimerEntity` | the timer the sweep schedules for its next run (due date, handler type and configuration) | none found: no public API creates a timer for a custom job handler | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.MessageEntity` | the message job type in the batch job declaration's generic signature (`JobDeclaration<BatchJobContext, MessageEntity>`) | none found: part of the `JobHandler` SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity` | the execution argument of the `execute` hook of both job handlers; the plugin does not read it | none found: fixed by the `JobHandler` and `BatchJobHandler` signatures | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ByteArrayEntity` | stores each batch job's slice of process instance ids, so the job carries only the byte array id; read back in `execute`, deleted in `onDelete` | none found: the byte array manager and table are impl API, and no public API stores job payloads | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.PropertyEntity` | rows of the engine property table: the sweep bootstrap lock (`history-archive-s3.sweep.bootstrap`) and the archive cursor | partly: `ManagementService.getProperties()`, `setProperty()` and `deleteProperty()` are public, but each runs in its own command, and `setProperty`/`deleteProperty` check `OPERATON_ADMIN` membership or an equivalent granted permission that the plugin's own writes do not go through; the bootstrap lock also relies on the optimistic lock of the row within the caller's transaction, which a public write would not hold | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext` | the command the sweep, archive and batch code runs in: its managers (job, batch, byte array, property, incident) and the engine configuration; the plugin's writes join the command's transaction | none found: `ManagementService` and `RuntimeService` methods run their own commands, and no public command entry point exists (no `executeCommand` on the public services) | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandExecutor` | `getCommandExecutorTxRequired()` of the engine configuration: runs the sweep bootstrap and the cleanup-horizon check as commands | none found: no public command entry point exists (no `executeCommand` on the public services) | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.Command` | the lambda type passed to `CommandExecutor.execute`, and the parameter the close interceptor inspects, matched by its fully qualified name (not the simple name the other plugins' equivalent interceptors use) | none found: as for `CommandExecutor` | no (grandfathered) |
| `org.operaton.bpm.engine.impl.SchemaOperationProcessEngineClose` | named as a string, no import (not caught by the `CODE-13` grep, found by eye): `CloseOnEngineShutdownInterceptor.ENGINE_CLOSE_COMMAND` holds the literal `"org.operaton.bpm.engine.impl.SchemaOperationProcessEngineClose"`, compared against `command.getClass().getName()`, to run the shutdown hook when this package-private engine command passes the interceptor chain. A test (`theEngineStillHasTheShutdownCommandThePluginWaitsFor`) checks on every supported engine version that `Class.forName` still finds it and that it is assignable to `Command` | none found: the engine's own schema-close command has no public type or event to hook | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandInterceptor` | base class of `CloseOnEngineShutdownInterceptor`: runs the archive's stop action when the engine's own shutdown command passes the interceptor chain | none found: the public plugin interface has no shutdown callback; the interceptor chain is impl API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.ClockUtil` | the engine clock (`now()`, `getCurrentTime()`): archive timestamps, the batch start time, sweep due dates and cursor stamps follow the engine's timers and clock | none found: `Instant.now()` or `new Date()` would not follow the engine clock, and the public `ProcessEngineConfiguration` has no clock accessor | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.ParseUtil` | parses the engine's history time-to-live value (`P<n>D` or a plain number of days), to validate the plugin's batch history time-to-live with the engine's own rule | none found: the public API has no parser for this value; reusing the engine's rule keeps the two from drifting | no (grandfathered) |
| `org.operaton.bpm.engine.impl.incident.DefaultIncidentHandler` | the engine's default incident handler for the plugin's incident type, registered by `CleanupReports.handler()`: raises and resolves the cleanup incidents by configuration | partly: `RuntimeService.createIncident` is public but needs an existing execution id, and these incidents must reference none (see `CleanupReports`); `resolveIncident(incidentId)` is public, but this plugin resolves by configuration | no (grandfathered) |
| `org.operaton.bpm.engine.impl.incident.IncidentContext` | the context (configuration and tenant id) passed to the handler's `handleIncident` and `resolveIncident` | none found: part of the `IncidentHandler` SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.incident.IncidentHandler` | the handler type the plugin appends to `customIncidentHandlers` and looks up by incident type | none found: custom incident handlers are registered only through the impl configuration | no (grandfathered) |
| `org.operaton.bpm.engine.impl.context.Context` | `Context.getCommandContext()` in the batch job handler's create and delete hooks, which receive no command context parameter | none found: the callbacks pass no command context, and the public API has no accessor for it | no (grandfathered) |
| `org.operaton.bpm.engine.impl.db.DbEntity` | return type of `getEntityType()`: the optimistic locking listener names `BatchEntity` | none found: part of the `OptimisticLockingListener` SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.db.entitymanager.OptimisticLockingListener` | implemented by `ArchiveBatchJobHandler` to ignore a lost race on the batch's execution start time, which the first job sets | none found: the optimistic locking hook is impl API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.db.entitymanager.OptimisticLockingResult` | the `IGNORE` and `THROW` results returned by `failedOperation` | none found: part of the `OptimisticLockingListener` SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.db.entitymanager.operation.DbEntityOperation` | `instanceof` test in `failedOperation`: only a conflict on an entity write is ignored | none found: part of the `OptimisticLockingListener` SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.db.entitymanager.operation.DbOperation` | parameter type of `failedOperation` | none found: part of the `OptimisticLockingListener` SPI | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.BatchManager` | reached via `commandContext.getBatchManager()` (no import, caught by eye, not the `CODE-13` grep): inserts a batch and finds one by id | none found: the public `Batch` interface is read-only, so the row can be written only through this manager | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ByteArrayManager` | reached via `commandContext.getByteArrayManager()` / `Context.getCommandContext().getByteArrayManager()` (no import, caught by eye): inserts and deletes a job's stored byte array | none found: no public API stores job payloads | no (grandfathered) |
| `org.operaton.bpm.engine.impl.db.entitymanager.DbEntityManager` | reached via `commandContext.getDbEntityManager()` (no import, caught by eye): reads back a stored `ByteArrayEntity` by id, registers the optimistic-locking listener, and inserts/reads the `PropertyEntity` rows of the sweep lock and cursor | none found: no public byte-array, property-row or optimistic-locking API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.PropertyManager` | reached via `commandContext.getPropertyManager()` (no import, caught by eye): finds the sweep bootstrap lock and the archive cursor by property name | partly: `ManagementService.getProperties()` is public, but each read there runs in its own command, unlike the manager read inside the caller's own transaction | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.AuthorizationManager` | reached via `commandContext.getAuthorizationManager()` (no import, caught by eye): `checkOperatonAdmin()` before the cleanup-report step | none found: no public equivalent of this specific authorization check | no (grandfathered) |
| `org.operaton.bpm.engine.impl.incident.IncidentManager` | reached via `commandContext.getIncidentManager()` (no import, caught by eye): finds an existing cleanup incident by configuration before raising a new one | none found: part of the `IncidentHandler` SPI; the public `RuntimeService` has no equivalent find-by-configuration query | no (grandfathered) |

## Example

[`example/`](example/): an insurer's claim settlement whose history is archived to S3 by the scheduled sweep, removed
from the engine database by the history cleanup, and still served to the service desk from the archive. From
the extension's root (it has its own Maven Wrapper): `cd plugins/history-archive-s3`, `docker compose -f example/compose.yaml up -d --wait`, then
`./mvnw install -Dmaven.test.skip` and `./mvnw -pl example spring-boot:run`; `./mvnw verify` runs the Testcontainers IT.

## Development

```bash
cd plugins/history-archive-s3   # the extension's root, with its own Maven Wrapper
./mvnw -B verify    # needs Docker (Colima: export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock)
./mvnw -B -pl history-archive-s3-plugin -am verify -Doperaton.version=2.1.6
```

Tests: configuration and request validation (unit, including every property set the way `bpm-platform.xml` does);
engine tests on an embedded H2 engine for what needs no S3 (sweep windows, cursor, filters, ties and their bound, the
self-rescheduling timer chain, a node without interval keeping it, two nodes starting at once, a failing run rolling
back its next timer, sweeps by a user with only `CREATE` on `BATCH` and no tenants, history cleanup getting ahead of the
sweep and the incidents it raises without stopping, a backlog with a long time to live next to instances cleaned
soon, `P0D`, a call-activity child removed on its root's time to live, a shared definition under a tenant filter, a
deleted cursor, the `endTimeBased` strategy); a real S3
implementation (LocalStack) with the engine for the document (every part and variable type, complete when a non-admin
user archives), idempotence, read-back after the instance was deleted, integrity, and the failure paths (running
instance, no history, missing bucket on write and on read, tampered object); and job-executor-driven ITs (sweep, batch,
retry, incident, operator retry).

Sources and licenses: a fresh implementation, nothing is copied or ported (no `NOTICE` entry). The engine
batch handler contract is implemented as the repository's [Custom Batch Plugin](../custom-batch/) does, whose design
comes from [camunda-platform-7-custom-batch](https://github.com/camunda-community-hub/camunda-platform-7-custom-batch)
(Apache-2.0); the archive handler was written for its own purpose and shares no code. Dependencies: AWS SDK for Java v2
(Apache-2.0).

Design notes and best-guess decisions:

* **A custom engine batch, not a timer per instance.** The archive is an engine batch (type `history-archive-s3`):
  durable work with seed, execution and monitor jobs, retries, incidents, Cockpit visibility and batch history for free.
  This uses the engine's internal `BatchJobHandler` and `JobHandler` SPI, which is not public API; the same registration
  works unchanged on 2.0, 2.1 and 2.2 (all three are verified), but a later engine may change it. A plain (non-Spring)
  engine closes the S3 client after the engine's internal shutdown command `SchemaOperationProcessEngineClose`, matched
  by class name; a test fails on each supported version if that class disappears. Unlike the engine's own batches, no
  user operation log entry is written when an archive batch is created.
* **One document per instance under a key derived from the id alone.** Reading needs nothing from the engine, and the
  idempotence check is one `HEAD` request. The document layout is explicit (written field by field with Jackson's
  streaming API from the public history services), not a dump of engine classes, so an engine upgrade cannot change the
  archive silently; `schemaVersion` is raised when a field is removed or changes meaning. The document is built in
  memory (compressed while it is written) and uploaded in one request: a single instance's archive is bounded by
  the instance's history, not by the history of the engine. A job holds the rows it read (in the engine's entity cache)
  and one compressed document at a time for its `instances-per-job` instances: lower it for variable-heavy processes.
* **The cursor lives in the engine's property table** and moves in the transaction that creates the batch. A sweep that
  fails creates no batch and moves no cursor; a batch that is created is retried until done. The first timer is created at
  engine start by the node that wins an optimistic lock on a property row; the others find the timer and do nothing. Each
  run schedules its successor before it sweeps, in its own transaction.
* **Failures are loud.** A job archives all its instances, then throws one exception that names up to five failed ids
  and their causes, so the engine retries and finally raises an incident; the retry is cheap because archived instances
  are skipped. Instances without history, instances that have not finished and unrepresentable variable values fail
  their job. A database or engine error ends the job at once instead. Archive jobs read the history inside the job
  transaction and write to S3 before it ends, so S3 latency lengthens that transaction (size `instances-per-job`
  accordingly). With `overwrite` off, an object that exists under the key counts as archived without being read; its
  checksum is verified when it is read.
* **Cleanup is detected, not prevented, and never stops archiving.** The engine's cleanup is not aware of the archive,
  and a mechanical coupling (a cleanup veto per instance) would need a patch of the engine. The sweep reads the removal
  time on the rows instead, takes urgent instances first when it is behind, and reports possible losses as incidents
  without pausing: stopping the sweep for a report would only let cleanup remove more (see [Usage](#usage)); an
  instance that is cleaned after it was put into a batch fails its archive job.
* **Engine facts the sweep relies on**, read in the engine sources (2.2.2) and verified by the engine tests on 2.0.0,
  2.1.6 and 2.2.2: the removal-time based cleanup deletes `ACT_HI_PROCINST` rows `where REMOVAL_TIME_ <= now`
  (`HistoricProcessInstance.xml`, `deleteHistoricProcessInstancesByRemovalTime`), without ordering; the removal time of
  every instance of a tree is set from the root (`DefaultHistoryEventProducer`, `DefaultHistoryRemovalTimeProvider`);
  `HistoricProcessInstanceQuery` cannot filter on the removal time, so the sweep uses native queries
  (`HistoryService.createNativeHistoricProcessInstanceQuery`, table from `ManagementService.getTableName`) with plain
  comparisons and no `ORDER BY` (paged native queries wrap the statement on SQL Server and DB2), bounding the urgent lane
  by counts; reports are incidents of a type registered with the engine's `DefaultIncidentHandler`.
* **The plugin reads history unrestricted.** Selection and documents must not depend on who triggered them, or a sweep by
  a tenant user would move the cursor past other tenants' instances. All reads run with the engine's authorization and
  tenant checks off; the entry points are gated by the batch permission instead.
* **Not done:** multipart upload of very large documents (a document is one `PutObject`), server-side encryption
  settings (use bucket default encryption), object lock or versioning settings (bucket policy), a bulk restore into an
  engine, archiving of CMMN and standalone-task history, task attachments. Compatibility with Operaton 1.x was
  not tried.
