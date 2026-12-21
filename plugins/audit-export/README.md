# Audit Export Plugin

Exports the user operation log, authorization changes included, to a SIEM as syslog RFC 5424, CEF or JSON over HTTP; at least once with a dedupe key, acknowledged end to end only over HTTP.

## When to use

Use it when a security or compliance team needs to know who did what in the engine (claimed or completed a task,
suspended a process definition, changed an authorization, added a user to a group) in the SIEM, and the engine's own
history tables are not a place the SIEM can read. The plugin reads the engine's **user operation log**
(`ACT_HI_OP_LOG`) and sends every row to the SIEM once the transaction that wrote it has committed. The log records
the authorization, user, group, membership and tenant changes the engine logs; which ones it does not log is listed
under "What is not guaranteed".

**It does not send from inside the engine's transaction.** A background thread of the plugin polls the log after a
cursor and sends batches; nothing network-related runs in a commit listener, on a job executor thread or in the
caller's thread (except `exportNow()`, which an operator or a test calls, see "Configuration"), so a slow or down SIEM
never slows or fails a business transaction.

### What is guaranteed

The cursor is a property in the engine's own `ACT_GE_PROPERTY` table (`audit-export.cursor.<name>`), so it survives
restarts and is shared by every node. It moves only **after** the receiver accepted the batch.

| Guarantee | Holds when |
|---|---|
| Every operation log row is sent **at least once**, also when its transaction commits late (see "Late rows" below) up to `2 x overlap` after its timestamp and no removal in the same re-check slice and cycle offsets it (see "What is not guaranteed"); a failure or a crash between send and cursor write sends the batch again. | HTTP: the receiver answered 2xx. Syslog TCP: the batch was written and the connection closed without an error. Syslog UDP: the operating system accepted every datagram. |
| Every row has a **dedupe key**, the `id` field (the row id of `ACT_HI_OP_LOG`; in RFC 5424 the `id` structured-data parameter, in CEF `externalId`). A repeated row carries the same `id`. The receiver must deduplicate on it to get effectively-once. | Always. |
| New rows are sent in (timestamp, id) order. A late row is sent when it is found, after rows with newer timestamps. | Always; a repeated batch is repeated whole. |
| A row found more than `overlap` behind the export position is sent **and reported**: an `ERROR` log line, the statistic `gapRows`, and a gap event to the receiver. | Up to `2 x overlap` behind. |
| A row that commits even later is **not sent, but reported**: an `ERROR` log line, the statistics `gapRows` and `missedRows`, and a gap event naming the time range (one eighth of `audit-horizon` at most) and the number of rows, so the rows can be looked up in `ACT_HI_OP_LOG`. | Its timestamp is at most `2 x overlap + audit-horizon` behind the export position when the next cycle runs, and no removal in the same horizon slice and cycle offsets it (see "What is not guaranteed"). |
| The exporter does not skip a row because the receiver is down: it retries with exponential backoff (up to `max-backoff`) and the cursor stays put. While it fails, the age of the oldest waiting row is measured, and an `ERROR` is logged once it reaches `backlog-alarm`. | Until the history cleanup removes the row (`historyTimeToLive`); a removed row is never exported. |

**Late rows.** The engine stamps an operation log row when the operation is logged, not when its transaction commits
(`DefaultHistoryEventProducer` takes `ClockUtil.getCurrentTime()`), and many commands log first and then do the work:
`CompleteTaskCmd.completeTask` logs `Complete` and then runs `task.complete()`, which carries the process on to the next
wait state in the same transaction (service tasks with HTTP calls, scripts, DMN). An engine call inside the caller's
Spring or JTA transaction commits when that transaction does. A node whose clock is behind writes timestamps from the
past. So rows routinely appear behind rows that were exported already. The exporter therefore keeps an export position
(the watermark) and re-checks the `2 x overlap` before it (default 20 minutes) in every cycle: it records how many rows
each slice of that window held, compares each slice with a `count` query of its own (at most 21 per cycle, each over
one slice of the timestamp range), and reads only a slice whose count changed. Slices are compared one by one, never
by the window's total, so a removal in one slice cannot offset a late row in another. A row found there is exported (statistic `lateRows`); a row more than `overlap` behind
is exported with a gap report. The ids of each slice are kept in memory, so a late row is identified exactly; after a
restart they are not known, and a slice whose count grew is sent again whole (duplicates with the same `id`).

**Rows later than the window.** Before the re-checked window lies the audit horizon (`audit-horizon`, default 24 hours),
cut into 8 slices. The cursor property also holds, per horizon slice, how many rows the exporter has accounted for:
the counts of the re-check slices that left the window, plus the rows of a batch whose re-check slice the export
position jumped over. Every cycle runs one `count` query per horizon slice (at most 9; together they cover the horizon
once) over the timestamp range. A slice whose count **grew** holds rows
that committed after they had left the window: they were not exported, and the exporter reports them once (`ERROR`,
`gapRows`, `missedRows`, gap event) and then counts them as accounted for. A slice whose count **fell** lost rows to a
removal: no alarm, the new count is taken. In Operaton 2.0 to 2.2 exactly two things remove operation log rows:
`HistoryService.deleteUserOperationLogEntry` (any row, of any age) and the history cleanup with the removal-time
strategy (the default), which deletes rows whose removal time has passed. Deleting a historic process instance does
**not** remove its operation log rows. The ids are not stored (the property holds 300 characters), so the missed rows
are named by time range and number, not by id.

Cost: the engine's count query is `count(distinct ID_)` (the public `UserOperationLogQuery.count()`; PostgreSQL
`SELECT COUNT(*) FROM (SELECT DISTINCT ...)`), and `ID_` is not in `ACT_IDX_HI_OP_LOG_TIMESTAMP`, so the database finds
the range in the timestamp index and then reads every table row of it. The horizon counts read every row of the
horizon every `poll-interval`: with 100 operation log rows per second and the default 24 hours that is about 8.6
million row reads plus a de-duplication per cycle. Size `audit-horizon` (and `poll-interval`) to your load. The
`entity-types` and `categories` filters add conditions on columns that are not indexed, which does not change this. A
plain `count(*)` would give the same number only while no authorization check filters the query (`ID_` is the primary
key), and it would need an SQL statement of the plugin's own outside the engine's public API, so the plugin uses the
engine's query.

What is **not** guaranteed:

* **Export of rows that commit more than `2 x overlap` after their timestamp.** They are behind the re-checked window
  and are reported (see "Rows later than the window"), not exported. Set `overlap` above the longest transaction plus
  the clock skew between engine nodes; any gap report (`gapRows > 0`) means the overlap is too small.
* **Detection of a late row that a removal offsets.** Only row counts are compared, slice by slice. A late row is not
  detected exactly when, between two cycles, it commits into a slice and at least as many rows **of the same slice**
  are removed: in the re-checked window a slice of `overlap / 10`, in the horizon a slice of `audit-horizon / 8`. A
  removal in one slice never hides a late row in another. The removals are `deleteUserOperationLogEntry` (any row, so
  also one in the re-checked window) and the removal-time history cleanup (in the window only with a removal time
  younger than `2 x overlap`, such as a `historyTimeToLive` of 0 days). With fewer removals than late rows in that
  slice, the reported number is the difference. Telling them apart would need the row ids, which the 300-character
  cursor property cannot hold, or a table of the plugin's own, which it does not create.
* **Correct timestamps across a change of the JVM's UTC offset.** `ACT_HI_OP_LOG.TIMESTAMP_` has no time zone: the
  JDBC driver writes and reads it as wall-clock time of the JVM's default zone. When the clock goes back at the end of
  daylight saving time, rows written in the repeated hour can read back an hour early (which of the two instants a
  driver picks varies), behind the export position: those within `2 x overlap` of it are exported late (with a gap
  report beyond `overlap`), the older ones, with the default overlap about 40 minutes of rows, are reported as missed
  and not exported. A zone
  difference between nodes, or a zone change between restarts, shifts timestamps the same way. Run every engine node
  in UTC or another fixed-offset zone (`-Duser.timezone=UTC`); the plugin logs a `WARN` at start when the JVM's zone
  still changes its offset.
* **Detection of rows older than the horizon.** A row whose timestamp is more than `2 x overlap + audit-horizon` (plus
  up to one horizon slice) behind the export position when the next cycle runs is outside every count and is neither
  exported nor reported. After a change of `overlap` or `audit-horizon` the horizon is measured again: a row that
  committed into it before that cycle is not reported (`WARN` at the change).
* **Receiver-side acknowledgement over syslog.** TCP syslog (RFC 6587) and UDP syslog (RFC 5426) have no
  application-level acknowledgement. A receiver that crashes after the kernel accepted the bytes, a UDP datagram dropped
  on the network, a TCP connection reset after the last write: the exporter considers the batch delivered and the SIEM
  never sees it. Use HTTP when you need the acknowledgement; use syslog TCP when you must, and treat UDP as best effort.
* **Exactly once.** Duplicates happen after a failure or crash, after a restart when a late row is found (see above),
  after a change of `overlap` (the re-checked window is sent again once), and when the exporter of one cursor name runs
  on several nodes. Run it on one node: with Spring Boot set `enabled=false` on the others; with a plain engine
  register the plugin on one node only. Two exporters of one cursor name are detected when one moves the cursor while
  the other is sending: the second write fails, logs an `ERROR` and that batch is sent again.
* **Operations the engine does not log.** The engine writes the operation log at history level `full` only (the plugin
  refuses to start otherwise; `history: auto` is checked against the level it resolves to) and only with the default
  database history handler. With `restrictUserOperationLogToAuthenticatedUsers=true` (the engine's default) it logs
  only operations of an authenticated user; the plugin logs a `WARN` at start in that case. Authorization changes are
  logged only by `AuthorizationService.saveAuthorization` and `deleteAuthorization` (`SaveAuthorizationCmd`,
  `DeleteAuthorizationCmd` call `logAuthorizationOperation`), so these are **never** in the log: the default
  authorizations the engine creates itself (`AbstractManager.saveDefaultAuthorizations`, the grants the
  `ResourceAuthorizationProvider` makes when a user, group, tenant, membership, task or process instance is created),
  the authorizations deleted together with their resource (`deleteAuthorizationsByResourceId`), and, while the
  restriction above is on, any authorization change made without an authenticated user. Set
  `restrictUserOperationLogToAuthenticatedUsers=false` to cover API calls without an authentication.

A poison row, one the receiver refuses permanently (HTTP 400) or that is too large for a UDP datagram, blocks the
export at that batch: it is retried forever, logged at `ERROR` every attempt with the batch size and its first and last
event `id`, and `getStatistics().getLastError()` and `getConsecutiveFailures()` show it. This is deliberate (an audit
trail with a silent gap is worse than a stuck one). To move on, fix the receiver, or stop the engine, delete the
property `audit-export.cursor.<name>` and start with `initial-position: now`: everything before the restart is then
skipped, by a person's decision.

The exporter writes its cursor without going through `ManagementService.setProperty`, so it adds no row to the
operation log; every property change, also one made under the exporter's user id or to a cursor property, is exported.

## Installation

**Spring Boot** (Operaton Spring Boot starter 2.x):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.audit-export</groupId>
  <artifactId>audit-export-plugin-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

**Plain engine**: add the plugin (the starter is optional) and register it:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.audit-export</groupId>
  <artifactId>audit-export-plugin</artifactId>
  <version>0.2.0</version>
</dependency>
```

```java
AuditExportPlugin plugin = new AuditExportPlugin();
plugin.setHttpUrl("https://siem.example.org/ingest");
plugin.setHttpAuthorization("Bearer " + token);
configuration.getProcessEnginePlugins().add(plugin);
```

or in `operaton.cfg.xml`:

```xml
<property name="processEnginePlugins"><list>
  <bean class="io.github.kthoms.operaton.plugin.auditexport.AuditExportPlugin">
    <property name="httpUrl" value="https://siem.example.org/ingest"/>
  </bean>
</list></property>
```

**Shared engine / distribution**: put `audit-export-plugin-0.2.0.jar` into the container's `lib/` and add the plugin
class and its properties to the `process-engine` element of `bpm-platform.xml`. The plugin has no dependencies besides
the engine and SLF4J.

## Usage

Nothing changes in the models. Configure a receiver and every operation log row is exported. The engine must run with
history level `full` (the Spring Boot default). With authorization enabled the exporter user (`audit-export`, group
`operaton-admin`) needs read access to the history: register Operaton's `AdministratorAuthorizationPlugin` with the
administrator group `operaton-admin` yourself (neither this starter nor Operaton's Spring Boot starter registers it).

An exported row as JSON (absent fields are left out):

```json
{"id":"1043","timestamp":"2026-12-10T08:15:30.123Z","engine":"default","operationId":"1042","userId":"bob",
 "category":"TaskWorker","entityType":"Task","operationType":"Complete","property":"delete",
 "orgValue":"false","newValue":"true","processDefinitionId":"expense-claim:1:7","processDefinitionKey":"expense-claim",
 "processInstanceId":"1001","taskId":"1030"}
```

One engine operation that changes several properties yields one row per property, all with the same `operationId`.
Authorization changes are rows with `entityType` `Authorization` and category `Admin` (`property` is `permissions`,
`resource`, `resourceId`, `userId`, `groupId`, `type`, ...). To export only those, set `entity-types` to
`Authorization,User,Group,GroupMembership,Tenant,TenantMembership` or `categories` to `Admin`. With
`include-values: false` the `orgValue` and `newValue` are left out, which for an authorization row also leaves out
which permission was granted.

A **gap event** is sent by the exporter itself and passes every filter: `entityType` `AuditExport`, `property` `rows`,
`annotation` a description with the time range, CEF severity 8. For rows that were exported late, `operationType`
`LateRowsBeyondOverlap`, `newValue` the ids of the late rows (or their number after a restart), `id`
`gap-<cursor-name>-<slice start millis>-<rows in slice>`. For rows that were **not** exported, `operationType`
`LateRowsNotExported`, `newValue` their number, `id` `gap-<cursor-name>-h<horizon slice start millis>-<rows in slice>`.

### Formats and transports

| `sink` | Transport | Acknowledgement |
|---|---|---|
| `http` | `POST` of a batch per request; success is 2xx; redirects are failures (they would forward the credentials) | yes |
| `syslog-tcp` | a new TCP connection per batch; RFC 6587 octet counting (default) or newline framing | no |
| `syslog-udp` | one datagram per event | no |

| `format` | Content |
|---|---|
| `json` | HTTP: a JSON array (`application/json`) of the batch. Syslog: an RFC 5424 line with empty structured data (`-`) whose message is the JSON object. |
| `cef` | ArcSight CEF, one line per event: `CEF:0\|Operaton\|Operaton BPM\|<version>\|<entityType>.<operationType>\|<entityType> <operationType>\|<severity>\|<extension>`. HTTP: `text/plain`, one line per event. Syslog: an RFC 5424 line with empty structured data whose message is the CEF line. |
| `rfc5424` | An RFC 5424 line `<PRI>1 TIMESTAMP HOSTNAME APP-NAME - MSGID [operatonAudit@32473 id="…" userId="…" …]` without a free-text message. HTTP: `text/plain`, one line per event. |

CEF carries `rt` (epoch millis), `externalId` (the dedupe key), `suser`, `act`, `cat`, `cs1..cs6` (entityType,
property, orgValue, newValue, operationId, processInstanceId, each with its label), `flexString1/2`
(processDefinitionKey, taskId) and `dvchost` (engine name); the other ids (tenant, deployment, job, ...) are in `msg` as
`key=value`. Severity is 5 for `Authorization`, `User`, `Group`, `GroupMembership`, `Tenant` and `TenantMembership`
changes, 8 for the gap event, else 3. Syslog PRI is `facility*8+severity` (default 13 "log audit", 5 "notice");
`operatonAudit@32473` uses the enterprise number IANA reserves for documentation (RFC 5612).

Escaping: CEF header fields escape `|` and `\`, extension values escape `\`, `=` and line breaks (`\n`, `\r`); RFC 5424
parameter values escape `"`, `\` and `]` and write line breaks as `\n`/`\r`. In both, other control characters (C0, DEL,
C1, U+2028, U+2029) are written as the visible text `\\uXXXX`, so a value can neither leave its field, start a new line
nor send terminal escapes to a SIEM console. JSON escapes per RFC 8259.

## Configuration

Spring Boot prefix `operaton.extensions.plugin.audit-export.`; the plugin's setter is the property name in camelCase,
with `Millis` for a duration (`poll-interval` is `setPollIntervalMillis`, `http.timeout` is `setHttpTimeoutMillis`),
`Csv` for a list (`entity-types` is `setEntityTypesCsv`) and `sink` as `setSinkType`. Invalid values stop the engine
start with a message that names the setting and never the value.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Register the plugin (Spring Boot only). |
| `sink` | `http` | `http`, `syslog-tcp` or `syslog-udp`. |
| `format` | `json` | `json`, `cef` or `rfc5424`. |
| `http.url` | none, required for `http` | Receiver URL (`http` or `https`; the JVM trust store applies). Plain `http` to a non-loopback host needs `http.allow-insecure-http`. |
| `http.allow-insecure-http` | `false` | Allows an `http://` `http.url` for a host that is not a loopback address, and logs a warning at startup. Without it, plain http is accepted for `localhost`, `127.x.x.x`, `::1` and `0:0:0:0:0:0:0:1` only, so the audit events and credentials do not travel in clear text. Only `http` and `https` are accepted either way. Upgrading from earlier versions: a plain `http://` URL to a non-loopback host (for example a Docker service name such as `http://minio:9000`) is now refused at startup; set `allow-insecure-http=true` for it, or use `https`. |
| `http.authorization` | none | Complete `Authorization` header value, e.g. `Bearer <token>` or `Splunk <token>`. Never logged. |
| `http.headers.*` | empty | Extra headers. |
| `http.timeout` | `10s` | Connect and request timeout. |
| `syslog.host` | none, required for syslog | Receiver host. |
| `syslog.port` | `514` | Receiver port. |
| `syslog.facility` / `syslog.severity` | `13` / `5` | RFC 5424 PRI parts, 0..23 and 0..7. |
| `syslog.app-name` | `operaton` | RFC 5424 APP-NAME. |
| `syslog.hostname` | local host name | RFC 5424 HOSTNAME; start fails when it cannot be determined. |
| `syslog.tcp-framing` | `octet-counting` | `octet-counting` or `newline` (messages never contain a raw line break). |
| `syslog.timeout` | `10s` | Connect timeout; for TCP also the deadline of one batch. |
| `syslog.max-message-bytes` | `8192` | UDP only: a longer event fails the cycle instead of being cut (checked for the whole batch before the first datagram). |
| `cef-device-version` | engine jar version | CEF "Device Version". |
| `cursor-name` | `default` | Names the cursor (`audit-export.cursor.<name>`, up to 44 characters of `A-Za-z0-9._-`); one exporter per name. |
| `initial-position` | `now` | Where a **new** cursor starts: `now` (rows from now on) or `oldest` (everything still in the history). An existing cursor is never changed. |
| `poll-interval` | `10s` | Pause between export cycles. |
| `commit-lag` | `5s` | Rows younger than this are not read yet; a row that commits within it arrives in order, a later one through the re-check. |
| `overlap` | `10m` | Rows up to this far behind the export position are exported as late rows, up to twice as far with a gap report. Must be larger than `commit-lag`; set it above your longest transaction plus clock skew. |
| `audit-horizon` | `24h` | How far before the re-checked window a row that committed too late to be exported is still detected and reported. Each cycle counts the rows of this range, reading every table row of it (see "Rows later than the window"); a longer horizon costs a longer count. |
| `backlog-alarm` | half the engine's `historyTimeToLive`, at least 1 h; 24 h without one | While the export fails: `ERROR` once the oldest waiting row is this old. Set it below the shortest `historyTimeToLive` of your definitions. |
| `batch-size` | `500` | Events per request or connection. |
| `max-backoff` | `5m` | Longest pause after repeated failures: the n-th failure in a row waits `poll-interval x 2^n` (the first retry after 2 x `poll-interval`), at most this. |
| `entity-types` | empty (all) | Operation log entity types to export. |
| `categories` | empty (all) | `Admin`, `Operator`, `TaskWorker`. |
| `include-values` | `true` | `false` leaves `orgValue` and `newValue` out. |
| `exporter-user-id` | `audit-export` | The user id the exporter reads the history as (group `operaton-admin`). |

**`bpm-platform.xml`**: the engine converts a property only to `int`, `long`, `float` or `boolean` and passes everything
else as text, so all settings use their setter names there (`sinkType`, `format`, `httpUrl`, `pollIntervalMillis`,
`overlapMillis`, `auditHorizonMillis`, `entityTypesCsv`, ...); `httpHeadersLines` is the text form of `httpHeaders`
(one `Name=value` per line; blank lines and `#` lines are ignored). `setSink(AuditSink)` supplies your own sink (a one-method interface,
called from one thread; the plugin closes it) and, like `setHttpHeaders`, is code only.

Observation: `plugin.getStatistics()` and `plugin.exportNow()` (one synchronous cycle on the calling thread, for tests
or an operator; the caller's authentication is restored afterwards). `exportNow()` reads and writes its cursor in
transactions of its own (the engine's requires-new executor): called inside a caller's transaction or engine command it
sees committed rows only, and its cursor write does not roll back with the caller. It still blocks the caller for the
whole send, so do not call it from a delegate or inside a business transaction; on a database whose reads wait for
uncommitted writes (SQL Server without `READ_COMMITTED_SNAPSHOT`) its reads would wait for the caller's own
uncommitted operation log rows until the lock timeout. The statistics: events and batches sent, failed
cycles, consecutive failures, last error and when, last accepted batch, last cycle without an error, `lateRows`,
`gapRows`, `missedRows` (the part of `gapRows` that was not exported) and the last gap, the backlog age and alarm, and
the cursor. Alert on `gapRows > 0`, on `isBacklogAlarm()`, and on `getLastCycleSuccess()` older than a few poll intervals (an idle engine still has successful cycles).

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.2 | yes |
| 2.1 | yes |
| 2.0 | yes |

The plugin uses engine-internal API besides the public services (`ClockUtil`, `PropertyManager` for the cursor, the
custom pre-command interceptor list, a command class matched by name at shutdown); the build checks each of them on
every minor above.

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `AuditExportPlugin` | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | parameter of the `preInit` and `postInit` hooks, where the shutdown interceptor is added; the cycle start also reads the cursor command executor and the history time to live from the running engine | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.history.event.HistoryEventTypes` | names the `USER_OPERATION_LOG` event in the start check that refuses a history level which produces no operation log to export | partly: `ManagementService.getHistoryLevel()` is public but returns only the overall level as an `int` (`NONE`/`ACTIVITY`/`AUDIT`/`FULL`), not whether a specific event type is produced at it; the check here needs `isHistoryEventProduced(USER_OPERATION_LOG, null)` on the impl `HistoryLevel`, which has no public equivalent | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandExecutor` | `AuditExportPlugin` reads `getCommandExecutorTxRequiresNew()` from the engine configuration and passes it to `CursorStore` and `AuditExporter`, which run the cursor read and write in their own transaction | none: the public API has no entry point that runs a command | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandInterceptor` | base class of `CloseOnEngineShutdownInterceptor`, which runs the shutdown hook when the engine's schema-close command passes | none: the command interceptor chain is configured only on the impl configuration | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.Command` | parameter of `CloseOnEngineShutdownInterceptor.execute`, which matches the schema-close command by its class name | none: the interceptor contract is typed with this interface | no (grandfathered) |
| `org.operaton.bpm.engine.impl.SchemaOperationProcessEngineClose` | named as a string, no import (not caught by the `CODE-13` grep, found by eye): `CloseOnEngineShutdownInterceptor` compares `command.getClass().getSimpleName()` against the literal `"SchemaOperationProcessEngineClose"`, to run the shutdown hook when this package-private engine command passes the interceptor chain. Unlike `history-archive-s3`'s equivalent interceptor, there is no test here asserting the type still exists under this name on every supported engine version | none: the engine's own schema-close command has no public type or event to hook | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.ParseUtil` | parses the history time to live into days, for the default backlog alarm | none: no public parser or parsed value for the history time to live | no (grandfathered) |
| `org.operaton.bpm.engine.impl.identity.Authentication` | `AuditExporter` saves the caller's authentication, sets the exporter identity (operaton-admin group) and restores the saved one | partly: `IdentityService.setAuthentication(userId, groups)` sets the exporter identity, but restoring the caller's state uses the object returned by `getCurrentAuthentication()`, typed with this class | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.ClockUtil` | reads the engine clock for the cycle start, the upper bound of each export (now minus the commit lag) and timestamps | none: no clock in the public API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.PropertyEntity` | the cursor row: `CursorStore` reads and writes it as an engine property through `CommandContext.getPropertyManager()` (the `PropertyManager` type is not imported, so the grep does not list it) | none: the engine's property table has no public API | no (grandfathered) |

## Example

[`example/`](example/): an expense claim process whose operation log (the manager's approval, an authorization change)
is exported to an HTTP collector, and which keeps its events through a collector outage. Run it with
`docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip` and
`./mvnw -pl example spring-boot:run` (from `plugins/audit-export`) and
`./mvnw verify` for the Testcontainers IT.

## Development

```bash
cd plugins/audit-export   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl audit-export-plugin -am verify -Doperaton.version=2.0.0   # one minor, see compatibility/
```

The tests use real embedded engines (H2) and in-test receivers (an HTTP server, TCP and UDP syslog sockets); the
example's IT uses PostgreSQL and a WireMock container as the collector. Docker is needed for the example only.

### Design decisions

* **Polling, not a commit listener.** Operaton's committed-transaction history listener runs in the engine's
  command context, where a network send would block (or fail) the business transaction (see issue #127). The plugin
  reads `ACT_HI_OP_LOG` through `HistoryService.createUserOperationLogQuery()` (public API, `afterTimestamp`,
  `beforeTimestamp`, `entityTypeIn`, `categoryIn`, `count`) on its own thread.
* **Watermark plus a re-checked window, not a (timestamp, id) cursor.** Row ids are not ordered by commit (the default
  `DbIdGenerator` hands out blocks per node, `StrongUuidGenerator` makes UUIDs), so no cursor over the log can tell a
  late row from an old one. The persisted state is the watermark and the row count of each slice of the window
  (`2|<watermark>|<slice millis>|<first slice>|<counts in base 36>`, under the 300 characters of `ACT_GE_PROPERTY`), so
  it needs no DDL; the ids live in memory only.
* **Cursor in `ACT_GE_PROPERTY`, written through the engine's `PropertyManager`** in its own command, the same calls as
  `SetPropertyCmd` without its operation log entry (internal API, see Compatibility). The write is a compare-and-set
  against the state the cycle read, and the property's revision makes concurrent writes fail.
* **Ties.** Equal timestamps are not ordered by the database. A full page is cut before its last timestamp and that
  timestamp is read whole in the next batch, so the watermark never lands inside a group of rows that was not read
  whole (a page that holds only one timestamp is doubled until it fits).
* **Initial position `now`.** A new installation does not flood the SIEM with the whole retained history; set
  `initial-position: oldest` to back-fill. The cursor is created at engine start with the rows of the window counted,
  so nothing between the install and the first cycle is missed, and a transaction open at the start is found later.
* **Errors at the cycle boundary.** Every `Throwable` of a cycle, `Error`s included, is logged with its stack trace,
  counted and backed off; it is not rethrown, because the executor would keep it in a future nobody reads.
* **One connection per syslog TCP batch.** Connect errors surface at once, the stream is closed after each batch
  (no stale socket, no half-open detection), and DNS is re-resolved. Syslog TLS is not built in: terminate TLS in a
  relay (stunnel, rsyslog, the SIEM's collector) or use HTTPS.
* **No JSON library.** The event is flat strings; the plugin writes it by hand, so it adds no dependency to the engine's.
* **Standards.** RFC 5424 (syslog protocol), RFC 6587 (TCP framing), RFC 5426 (UDP), ArcSight CEF (implementation
  standard, revision 25). Nothing is ported from another project.

### Known limitations

* One exporter per cursor name; no leader election between nodes (two are detected, see "What is not guaranteed").
* No syslog TLS, no HTTP proxy or client-certificate settings beyond the JVM's defaults.
* The JSON body is a plain array; vendor envelopes (Splunk HEC `{"event":…}`, Elastic bulk) need a custom `AuditSink`.
* Rows removed by the history cleanup before they were exported are gone (the backlog alarm warns before).
* The ids of the re-checked window are held in memory: about the rows of `2 x overlap` (for example 120,000 ids at
  100 operation log rows per second and the default overlap).
* The statistics are a Java object; there is no Micrometer, JMX or Actuator binding yet.
