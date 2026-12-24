# Apache Cassandra connector

Run parameterised CQL statements, lightweight transactions (LWT), logged batches and selects with paging against
Apache Cassandra from BPMN processes.

## When to use

Use it when a process needs to read or write rows in a Cassandra keyspace: store a reading, look up a device, claim an
event exactly once with `IF NOT EXISTS`, write the same fact to two query tables in one batch, or page through a
partition. Values are bound as **typed parameters** of a prepared statement (`:name` or `?` markers), never
concatenated into the CQL text.

Connector ids: `cassandra-execute`, `cassandra-select`, `cassandra-lwt`, `cassandra-batch`. A `JavaDelegate` exists for
each (`CassandraExecuteDelegate`, `CassandraSelectDelegate`, `CassandraLwtDelegate`, `CassandraBatchDelegate`).

Do not use it for bulk data movement or large exports (results become process variables; the default limit is 1000
rows), for change data capture or any inbound trigger (the connector only runs statements a process step asks for), for
transactions across statements (a logged batch is atomic, not isolated, and a call is not part of the engine
transaction, see "Write semantics"), or for the engine's own database (use the engine APIs).

### Write semantics

Cassandra writes are **not part of the engine transaction**. Each call writes and is acknowledged at once.

- If a later step fails, the engine rolls back, but what Cassandra already stored stays.
- A job retry, or a retry after an incident, runs the step again with the same inputs. A plain `INSERT` or `UPDATE` is
  an upsert in Cassandra, so repeating it is harmless. A counter update (`SET n = n + 1`) and a list append
  (`SET l = l + [x]`) are **not** idempotent and apply twice.
- The connector therefore gives at-least-once behaviour. Make steps idempotent: write by a deterministic primary key,
  set values instead of incrementing, and guard a one-time effect with a lightweight transaction on an "events seen"
  table (`INSERT ... IF NOT EXISTS`, then branch on `applied`). The [example](example/) does this.
- A failed call is never reported as an empty success: it throws `CassandraConnectorException` (an incident, unless a
  retry handles it). A timed out write may or may not have been applied; an LWT that times out has an unknown outcome,
  so read the row before assuming either result.
- **Never mix LWT and non-LWT writes on one row.** A lightweight transaction writes with the timestamp of its Paxos
  round (the server's clock), a plain `INSERT`/`UPDATE` with the client's timestamp. When the clocks differ, a plain
  write that follows an LWT can lose to it and silently not apply (the row keeps the LWT's value). Once a row is guarded
  by an LWT (`IF NOT EXISTS`), change it with LWTs only (`UPDATE ... IF status = 'RECEIVED'`), as the example does.
- A `null` parameter writes a CQL null, which stores a tombstone. Leave a column out of the statement to leave it
  untouched.

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.cassandra</groupId>
  <artifactId>cassandra-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

You also need the Operaton Connect plugin (`operaton-engine-plugin-connect`). Register the plugins in the engine
configuration:

```java
CassandraConnectionProperties sensors = new CassandraConnectionProperties();
sensors.setContactPoints(List.of("cassandra1.example.org:9042", "cassandra2.example.org:9042"));
sensors.setLocalDatacenter("dc1");
sensors.setKeyspace("sensors");
sensors.setUsername("app");
sensors.setPassword(password);
sensors.setTls(true);

CassandraConnectorPlugin cassandra = new CassandraConnectorPlugin();
cassandra.setConnections(Map.of("default", sensors));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(cassandra);
// after engine.close(): cassandra.close()
```

Java properties of the plugin: `connections` (map of name to `CassandraConnectionProperties`) and `sessions` (map of
name to a ready `CqlSession`, never closed by the plugin). For calls made outside an engine, build a
`CassandraSessionRegistry` and pass it to `CassandraConnectors.setShared(registry)`.

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.cassandra</groupId>
  <artifactId>cassandra-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

Add `operaton-engine-plugin-connect` as well (the example does) and set the connection properties below. The starter
registers the plugin as a `ProcessEnginePlugin` bean, so the Operaton starter applies it, and closes the sessions it
built on shutdown.

Shared engine / distribution: put `cassandra-connector` and its dependencies (`java-driver-core` and its transitive
libraries) into the engine's `lib/`. The plugin's `connections` are objects (and the password should come from the
environment), and `bpm-platform.xml` converts plugin properties only to text, `int`, `long`, `float` and `boolean`, so
they cannot be set there: add a small subclass of `CassandraConnectorPlugin` whose constructor calls `setConnections`,
and name that class in `bpm-platform.xml` (it needs no properties):

```java
public class SensorsCassandraPlugin extends CassandraConnectorPlugin {
  public SensorsCassandraPlugin() {
    CassandraConnectionProperties sensors = new CassandraConnectionProperties();
    sensors.setContactPoints(List.of("cassandra1.example.org:9042"));
    sensors.setLocalDatacenter("dc1");
    sensors.setKeyspace("sensors");
    sensors.setUsername("app");
    sensors.setPassword(System.getenv("CASSANDRA_PASSWORD"));
    sensors.setTls(true);
    setConnections(Map.of("default", sensors));
  }
}
```

```xml
<process-engine name="default">
  <plugins>
    <plugin><class>org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin</class></plugin>
    <plugin><class>com.example.SensorsCassandraPlugin</class></plugin>
  </plugins>
</process-engine>
```

The Connect SPI keeps one connector instance per JVM, so the plugin registers its connections per engine name; one
plugin per engine, a second one for the same engine name fails. `CassandraSharedEnginePluginIT` registers such a
subclass by its class name, with no properties, in an embedded engine against a real Cassandra.

**Jackson.** The driver depends on Jackson 2 and Operaton's FEEL engine needs a recent Jackson 2 (2.22 for Operaton
2.2). The connector does not pin Jackson in its published dependencies (only the tests of this module pin one, through the properties `jackson.version` and `jackson-annotations.version`
of the extension's POM, which names `jackson-annotations` separately because it is released as x.y only); use the
version the engine needs and let the driver use it too.

**Start-up.** The session is built when the engine starts (the driver connects eagerly), so an unreachable cluster, a
wrong data center name or a missing keyspace stops the engine start with a message that names the connection. To start
the engine without the cluster, share a `CqlSession` bean (`bean-name`) that the application builds with its own
policy.

## Usage

### Select

```xml
<serviceTask id="lookUpDevice" name="Look up device">
  <extensionElements>
    <operaton:connector>
      <operaton:connectorId>cassandra-select</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="statement">SELECT device_id, name FROM devices WHERE device_id = :deviceId</operaton:inputParameter>
        <operaton:inputParameter name="deviceId">${deviceId}</operaton:inputParameter>
        <operaton:inputParameter name="resultFormat">SINGLE_ROW</operaton:inputParameter>
        <operaton:inputParameter name="emptyResultErrorCode">UNKNOWN_DEVICE</operaton:inputParameter>
        <operaton:outputParameter name="device">${result}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

### Execute and lightweight transactions

`cassandra-execute` runs any statement: `INSERT`, `UPDATE`, `DELETE`, DDL. It returns `applied`. `cassandra-lwt` runs a
conditional statement (`IF NOT EXISTS`, `IF col = ?`) and returns `applied` plus the `existing` row (the values that
caused the condition to fail, `null` when applied):

```xml
<operaton:connectorId>cassandra-lwt</operaton:connectorId>
<operaton:inputOutput>
  <operaton:inputParameter name="statement">INSERT INTO events_seen (event_id, device_id) VALUES (:eventId, :deviceId) IF NOT EXISTS</operaton:inputParameter>
  <operaton:inputParameter name="eventId">${eventId}</operaton:inputParameter>
  <operaton:inputParameter name="deviceId">${deviceId}</operaton:inputParameter>
  <operaton:inputParameter name="serialConsistencyLevel">LOCAL_SERIAL</operaton:inputParameter>
  <operaton:outputParameter name="firstDelivery">${applied}</operaton:outputParameter>
</operaton:inputOutput>
```

A statement that is not a conditional `INSERT`, `UPDATE`, `DELETE` or `BEGIN BATCH` is a model error for
`cassandra-lwt` and is refused **before anything is sent**: the first keyword (after whitespace and comments) must be
one of those four and the text must contain the word `IF` (outside string literals, quoted names, comments and marker
names; the driver offers no test for a lightweight transaction before it runs). An unconditional statement, and DDL such
as `CREATE TABLE IF NOT EXISTS`, fail with "needs a conditional statement ... was not executed". Use
`cassandra-execute` for those. When the condition failed and the current row cannot be converted (or holds more than
`max-response-bytes`), the call fails: "cassandra-lwt on connection '<name>': the condition failed and the current row
could not be read (<kind>)". Nothing was written in that case, so a retry repeats no write. `cassandra-execute` also
reports `applied` for a conditional statement. LWTs run Paxos and cost several round trips; use them for the guard, not
for every write.

### Batch

```xml
<operaton:connectorId>cassandra-batch</operaton:connectorId>
<operaton:inputOutput>
  <operaton:inputParameter name="statements">
    <operaton:list>
      <operaton:map>
        <operaton:entry key="statement">INSERT INTO readings (device_id, ts, reading) VALUES (:deviceId, :ts, :reading)</operaton:entry>
        <operaton:entry key="parameters"><operaton:map>
          <operaton:entry key="deviceId">${deviceId}</operaton:entry>
          <operaton:entry key="ts">${ts}</operaton:entry>
          <operaton:entry key="reading">${reading}</operaton:entry>
        </operaton:map></operaton:entry>
      </operaton:map>
      <operaton:map>
        <operaton:entry key="statement">INSERT INTO latest_readings (device_id, ts, reading) VALUES (?, ?, ?)</operaton:entry>
        <operaton:entry key="values"><operaton:list>
          <operaton:value>${deviceId}</operaton:value>
          <operaton:value>${ts}</operaton:value>
          <operaton:value>${reading}</operaton:value>
        </operaton:list></operaton:entry>
      </operaton:map>
    </operaton:list>
  </operaton:inputParameter>
</operaton:inputOutput>
```

`statements` is a non-empty list of maps with `statement` and either `parameters` (a map, for `:name` markers) or
`values` (a list, for `?` markers). The connector trusts its model: the statement texts are as safe as the process model
that holds them (see "Delegates" for the variant that refuses statement text from process data). `batchType` is `LOGGED` (default: all statements are applied or none, eventually),
`UNLOGGED` or `COUNTER`. A logged batch is for keeping several tables of one partition-key family consistent, not for
bulk loading: a large batch across partitions loads the coordinator, and Cassandra rejects batches above its size
limit. Outputs are `applied` and `statementCount`. Conditional statements in a batch must all be in one partition.

### Delegates

```xml
<serviceTask id="claim" operaton:class="io.github.kthoms.operaton.connector.cassandra.delegate.CassandraLwtDelegate">
  <extensionElements>
    <operaton:field name="statement"><operaton:string>INSERT INTO events_seen (event_id, device_id) VALUES (:eventId, :deviceId) IF NOT EXISTS</operaton:string></operaton:field>
    <operaton:field name="parameters"><operaton:expression>${claimParameters}</operaton:expression></operaton:field>
    <operaton:field name="appliedVariable"><operaton:string>firstDelivery</operaton:string></operaton:field>
  </extensionElements>
</serviceTask>
```

Fields are the connector inputs (see below) plus one `<output>Variable` field per output (`appliedVariable`,
`existingVariable`, `resultVariable`, `countVariable`, `hasMoreVariable`, `pagingStateVariable`,
`statementCountVariable`). `cassandra-select` needs `resultVariable`. A field the operation does not read (also when
its expression evaluates to `null`), and an output variable field for an output the operation does not have, fail the
delegate. A `:name` marker that is not in the `parameters` field is read from the process variable of the same name
(`:"Name"` reads the variable `Name`, without the quotes); if there is none the delegate fails.

The names of the output variables are resolved before anything is sent: an `<output>Variable` field that evaluates to
`null` or blank fails the delegate ("Field '<output>Variable' evaluated to no variable name; give it a name") before the
statement runs, so a bad name never fails a job after the write and a retry does not repeat it.

**Credential-like markers are never read from a process variable.** A marker whose name contains `token`, `password`,
`secret`, `url`, `username` or `contactpoints` (case-insensitive, ignoring `_`, `-` and `.`; for example `:apiToken`,
`:db_password`, `:callbackUrl`, `:userName`, `:contact_points`) must be given in the `parameters` field; when it is
not, the delegate fails with "Marker '<name>' is not read from a process variable". So a value of that kind is always named explicitly in the model, never picked up from
whatever variable happens to carry the name.

**The `statement` field must be literal text.** A delegate refuses a statement that comes from an expression (such as
`'${userInput}'`), because process data in CQL text is injection; pass values as parameters.

**The batch delegate** (`CassandraBatchDelegate`) follows the same rule: its `statements` field is literal text with
the statements of the batch separated by `;` (a `;` inside a string literal, a quoted name or a comment does not
separate), and an expression there is refused:

```xml
<serviceTask id="store" operaton:class="io.github.kthoms.operaton.connector.cassandra.delegate.CassandraBatchDelegate">
  <extensionElements>
    <operaton:field name="statements"><operaton:string>
      INSERT INTO readings (device_id, ts, reading) VALUES (:deviceId, :ts, :reading);
      INSERT INTO latest_readings (device_id, ts, reading) VALUES (:deviceId, :ts, :reading)
    </operaton:string></operaton:field>
    <operaton:field name="parameters"><operaton:expression>${readingParameters}</operaton:expression></operaton:field>
  </extensionElements>
</serviceTask>
```

The values reach the statements through `:name` markers only, taken from the `parameters` map first and else from the
process variable of the same name, shared by all statements of the batch; a marker without a value, and a parameter no
statement uses, fail the delegate. Positional `?` markers are not available in the delegate. To assemble statements from
data, use the connector (and accept that its model is trusted).

### Parameters

- **Markers.** A statement uses `?` (positional, bound from `values`) or `:name` / `:"Name"` (named, bound from the
  inputs), not both. Markers inside string literals, quoted identifiers and comments are not markers, and neither is
  a colon before a CQL constant (`{'on':true}`, `:false`, `:null`, `:NaN`, `:Infinity`). An input or `parameters` key
  for a quoted marker carries the quotes (`"Name"`); the delegates' process variable fallback reads `Name`.
- **Connector inputs as parameters.** Every input that is not a known input name (tables below) is a parameter;
  alternatively pass them in a `parameters` map (`<operaton:map>`). A name in both is an error. A marker without a value
  fails before the call; a parameter that no marker uses fails too.
- **Reserved names:** the input names of all operations cannot be used as parameter names: `connection`, `statement`,
  `parameters`, `values`, `consistencyLevel`, `serialConsistencyLevel`, `timeout`, `maxRows`, `paged`, `pagingState`,
  `resultFormat`, `allowEmpty`, `emptyResultErrorCode`, `statements`, `batchType`. Name the parameter `deviceId`, not
  `statement`; put a value for a reserved name in the `parameters` map.
- **Types.** A value is converted to the CQL type the prepared statement declares for its marker, exactly: a number
  that does not fit the column type, a text that is no UUID or a value of the wrong kind fails and names the parameter.
  Nothing is rounded, truncated or guessed: a `float` or `double` is accepted only when the number written in the
  shortest decimal form of the stored value equals the number given (`0.1` is accepted, `16777217` for a `float` is
  refused, so is a `BigDecimal` of `1e400` for a `double`, which would become infinity); use `decimal` for exact values.
  A `Float` or `Double` that is itself NaN or infinite is passed on as it is; the text `NaN` or `Infinity` is no number.

  | CQL type | Accepted values |
  |---|---|
  | `text`, `ascii`, `varchar` | text |
  | `boolean` | `Boolean`, `"true"`/`"false"` |
  | `tinyint`, `smallint`, `int`, `bigint`, `counter`, `varint` | integral number within range (`varint`: at most 1000 digits); integral `BigDecimal`/`Double`; integer text |
  | `float`, `double` | any number or numeric text, if the type holds it without changing it (see below) |
  | `decimal` | any number or numeric text (`BigDecimal` keeps its scale) |
  | `uuid`, `timeuuid` | `UUID` or its text |
  | `timestamp` | `Instant`, `Date`, `OffsetDateTime`, `ZonedDateTime`, or ISO-8601 instant text (`2026-12-24T10:15:30Z`) |
  | `date`, `time` | `LocalDate`/`LocalTime` or ISO text |
  | `blob` | `byte[]` or `ByteBuffer` |
  | `inet` | `InetAddress` or address text |
  | `duration` | CQL duration text (`1h30m`) |
  | `list`, `set`, `map`, tuples, user defined types | `Collection`, `Map` (a UDT takes a map of field to value), converted element by element |

  A `null` binds CQL null.
- **Statement kinds.** A statement with markers is prepared (and cached by the driver: the statement is prepared once per session, whatever the time limit of a call). A statement without markers runs
  as it is, which is also how DDL runs. The statement is an input of the process model: it is trusted like the model.

### Result shapes

| Format | Value |
|---|---|
| `LIST` (default) | list of rows, each a map of column name to value; an empty result is an empty list |
| `SINGLE_ROW` | the row (a map); zero rows fail unless `allowEmpty` (then `null`), several rows always fail |

More rows than the limit (`maxRows`, default 1000, at least 1, at most the connection's `max-rows-limit`, default 10000: a
larger `maxRows` fails the call) fail unless `paged` is `true`: then the first `maxRows`
rows are returned with `hasMore=true` and a `pagingState` (a `byte[]`, so it does not count against the string variable
limit) that you pass as the `pagingState` input of the next call with the same statement and parameters. A paging state
from another statement, or one that is not a paging state, is refused. A page holds the rows the server sent, which can
be fewer than `maxRows`; the last page can even be empty after the page before it said `hasMore=true` (the server does
not always know that nothing follows). `emptyResultErrorCode` raises a BPMN error with that code on an empty result
(catch it with an error boundary event), but only for a call without a `pagingState` input: an empty later page is the
end of the result, not "nothing found". It takes precedence over `allowEmpty`. The values of all rows a call reads are
bounded by the connection's `max-response-bytes` (default 16 MiB); a larger result fails the call. Selecting
without a partition key reads the whole table; give a partition key, and `ALLOW FILTERING` only on purpose.

### Result types

`text` is a `String`, `int` an `Integer`, `bigint` and `counter` a `Long`, `varint` a `BigInteger`, `decimal` a
`BigDecimal` (never a double), `timestamp` an `Instant`, `date` a `LocalDate`, `time` a `LocalTime`, `blob` a `byte[]`,
`uuid` and `timeuuid` a `UUID`, `inet` its address text, `duration` its CQL text, a list an `ArrayList`, a set a
`LinkedHashSet`, a map and a user defined type a `LinkedHashMap`, a tuple an `ArrayList`. A CQL null is `null`. These
are all serializable, so the variables serialize with the default Java serialization. A type with no mapping fails
loudly.

### Consistency

`consistencyLevel` per call overrides the connection's `default-consistency-level`, which overrides the driver default
(`LOCAL_ONE`). Values: `ANY`, `ONE`, `TWO`, `THREE`, `QUORUM`, `ALL`, `LOCAL_ONE`, `LOCAL_QUORUM`, `EACH_QUORUM`,
`SERIAL`, `LOCAL_SERIAL`. `serialConsistencyLevel`
(`SERIAL` or `LOCAL_SERIAL`) sets the Paxos phase of a conditional statement. A level the cluster cannot satisfy fails
with the server's message ("Not enough replicas available").

### Inputs

Inputs of every operation:

| Input | Default | Meaning |
|---|---|---|
| `connection` | `default` | Name of the connection. |
| `consistencyLevel` | connection's `default-consistency-level` | See "Consistency". |
| `timeout` | connection `default-timeout` | Seconds (at least 1, at most 3600), client-side limit of the whole call: preparing each statement, executing it and fetching each further page share it. |

Per operation:

| Operation | Input | Default | Meaning |
|---|---|---|---|
| execute, select, lwt | `statement` | required | CQL text. |
| execute, select, lwt | `parameters` | | Map of named parameter values. |
| execute, select, lwt | `values` | | List of positional values. |
| execute, lwt, batch | `serialConsistencyLevel` | | `SERIAL` or `LOCAL_SERIAL`. |
| select | `maxRows` | connection `default-max-rows` | Row limit (at least 1, at most `max-rows-limit`). |
| select | `paged` | `false` | See "Result shapes". |
| select | `pagingState` | | `byte[]` from the previous page's output. |
| select | `resultFormat` | `LIST` | `LIST` or `SINGLE_ROW` (`maxRows`, `paged` and `pagingState` do not apply). |
| select | `allowEmpty` | `false` | `SINGLE_ROW`: zero rows give `null`. |
| select | `emptyResultErrorCode` | | An empty result throws a BPMN error with this code. |
| batch | `statements` | required | Connector: list of `{statement, parameters \| values}`. Delegate: literal CQL text, statements separated by `;`. |
| batch | `batchType` | `LOGGED` | `LOGGED`, `UNLOGGED` or `COUNTER`. |

An input that the operation does not read fails the call. `connection`, `consistencyLevel` and
`serialConsistencyLevel` take their default only when the input is absent: given but `null` or blank (an expression
that evaluated to nothing) fails the call with "Input '<name>' is empty; leave it out ...".

### Outputs

| Operation | Outputs |
|---|---|
| execute | `applied` (`true` unless a conditional statement was not applied) |
| select | `result`, `count` (rows in `result`; can be 0 on the last page of a paged read), `hasMore`, `pagingState` (`null` on the last page) |
| lwt | `applied`, `existing` (the current row when not applied); both unset when the result has no `[applied]` column, see "Errors" |
| batch | `applied`, `statementCount` |

### Errors

Every failure is thrown as `CassandraConnectorException` (a `RuntimeException`) and reaches the engine as an incident
(or a failed job to retry). Invalid input fails the same way and names the input, never its value: no message and no
chained exception quotes a value from the process (a test feeds hostile values to every input and every CQL type and
checks the whole cause chain, and `RedactedCauseTest` checks the stack trace text of the two redacted causes below). A
Cassandra error
names the operation, the connection and the kind of the driver exception (`cassandra-execute on connection 'default'
failed (InvalidQueryException)`), plus the numbers of the server's verdict for availability and timeouts (consistency,
required, alive, received). **The driver's own message is not part of the exception**: it can quote statement values and
rows, and exception messages land in the process history. The driver exception is not chained; it and its message are
in the DEBUG log of `io.github.kthoms.operaton.connector.cassandra.CassandraOperations`. Any other failure (a codec, an
unreadable variable, a request interceptor) is "<connectorId> on connection '<name>' failed (<Kind>)" (a connector
interceptor's checked exception: "Connector <connectorId> failed (<Kind>)") with a redacted cause: the cause chain keeps
only the class names as messages, plus the stack frames, so the root cause is visible in the incident without a value;
the original exception is in the DEBUG log. A BPMN error is thrown only when `emptyResultErrorCode` is set and the
result is empty.

Once Cassandra confirmed a write, no later step of the call fails the job, because a retry would repeat the write. The
one exception to the rule is safe: when the condition of an LWT failed, nothing was written, so a current row that
cannot be read (or is larger than `max-response-bytes`) fails the call ("the condition failed and the current row
could not be read (<kind>)", the cause in the DEBUG log). A statement sent to `cassandra-lwt` that is not a conditional
INSERT, UPDATE, DELETE or batch is refused before the write. Should the server still answer a statement with an `IF`
clause without an `[applied]` column, the statement has run: `applied` and `existing` are both left unset (`null`) and
a WARN names the connection, because failing would make a retry run it again.

A call that runs out of its time limit fails with the driver's `DriverTimeoutException` ("failed
(DriverTimeoutException)"), or, when nothing is left of it before the next round trip starts, with "ran out of its time
limit of <n> s before <step>". A startup failure of a connection names the connection and the kind of the driver error;
the driver's own text (node addresses, server answers) is in the log.

## Configuration

Spring Boot properties, prefix `operaton.extensions.connector.cassandra` (`CassandraConnectionProperties` in plain
Java).

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Enable the auto-configuration. |
| `connections.<name>.contact-points` | list | | `host` or `host:port` (default port 9042; IPv6 as `[::1]:9042`); the connector builds a session. |
| `connections.<name>.local-datacenter` | string | | Name of the local data center; required with `contact-points`. |
| `connections.<name>.keyspace` | string | | Keyspace of the session; without it, qualify table names in the CQL. |
| `connections.<name>.username` / `.password` | string | | Credentials (password authenticator); give both or neither. |
| `connections.<name>.tls` | boolean | `false` | Encrypt the connection, with host name verification. |
| `connections.<name>.tls-ca-file` | path | JVM trust store | PEM file with the CA certificate(s); replaces the trust store. |
| `connections.<name>.tls-allow-invalid-hostnames` | boolean | `false` | Skip the host name check; weakens TLS, leave off in production. |
| `connections.<name>.allow-insecure-transport` | boolean | `false` | Accept clear text to a non-loopback host (without `tls`). Without it and without `tls`, the contact points must be loopback and a node the driver discovers that is not on loopback is ignored (never connected to; one WARN per node). |
| `connections.<name>.connect-timeout` | duration | driver default | Timeout to open a connection (positive, at most 1 h). |
| `connections.<name>.default-consistency-level` | string | driver default | Consistency level of calls that set none. |
| `connections.<name>.default-max-rows` | int | `1000` | Row limit of a select when a call sets none (at least 1, at most `max-rows-limit`). |
| `connections.<name>.max-rows-limit` | int | `10000` | Ceiling for the `maxRows` input of a call: a larger value fails the call. Bounds what one select loads into a process variable. |
| `connections.<name>.default-timeout` | duration | `30s` | Client-side time limit of a whole call when it sets none (positive, at most 1 h). |
| `connections.<name>.max-batch-statements` | int | `100` | Most statements one `cassandra-batch` call may carry (at least 1, at most 65535, the protocol's limit); a longer list fails before anything is sent. |
| `connections.<name>.max-response-bytes` | int | `16777216` (16 MiB) | Most bytes of values one call reads (the serialized size of every value of every row of a select, and of the current row of a failed LWT); a larger result fails the call. A session the connector builds also refuses a response frame above this plus 1 MiB. At least 65536, at most 268435456 (256 MiB). |
| `connections.<name>.bean-name` | string | | Use an existing Spring `CqlSession` bean instead (explicit; no bean is reachable unless named here). Resolved by the Spring Boot starter only: in plain Java, pass the session in `sessions` (a registry with a `bean-name` and no session fails). |

Either `contact-points` or `bean-name` per connection; invalid settings stop the startup. With `bean-name`, only the
`default-*` limits, `max-rows-limit`, `max-batch-statements` and `max-response-bytes` (counted by the connector; the
session's frame limit stays its owner's) apply: any property that would configure the session (`local-datacenter`, `keyspace`, `username`,
`password`, `tls`, `tls-ca-file`, `tls-allow-invalid-hostnames`, `allow-insecure-transport`, `connect-timeout`) fails
the startup instead of being ignored. A shared session keeps the keyspace it was built with. The connection used by a
call is its `connection` input, default `default`.

**Secrets.** Keep credentials in the engine or environment configuration (environment variables, a secret store), not
in the model. The connector never logs the password and its `toString` hides it; the only log lines name the
connection. Clear text to a host other than loopback is refused unless `allow-insecure-transport` is set, and then
logs a warning; without it, a session on loopback without TLS ignores every node the driver discovers that is not on
loopback, so clear text never leaves the host. Every network call has an explicit time limit: one per call, the
call's `timeout` (default `default-timeout`), started when the call starts and shared by every round trip of the call
(preparing each statement, executing it, fetching each further page), and `connect-timeout` for opening a connection.
A preparation that outlives the call's limit ends the call; the driver finishes it in the background within the
session's own request timeout (`default-timeout` for a session the connector builds). Client certificates (mutual
TLS) are not supported by the session the connector builds; for a cluster that requires them, pass a `CqlSession` the
application builds (`bean-name`).

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against Apache Cassandra 5 (Testcontainers, image `cassandra:5`) with the 4.19 Java driver. Other
Cassandra versions, and Cassandra-compatible servers such as ScyllaDB, are not tested. Password authentication is tested
against a Cassandra 5 with the `PasswordAuthenticator` (correct, wrong and missing credentials), and request time limits
against a server that stops answering mid-call. TLS is covered by unit tests of the configuration only, not against a
server with TLS switched on.

**Third-party licenses.** The driver brings `jnr-posix` (and `jnr-ffi`, `jnr-constants`), which is available under
EPL-2.0, GPL-2.0 or LGPL-2.1; this extension uses it under the **EPL-2.0** option, which the repository's licensing
conventions allow as a binary dependency. Nothing is ported or copied: there is no NOTICE for this extension.

## Example

[`example/`](example/): a sensor-reading intake process looks up the device in Cassandra, claims the event with a
lightweight transaction so a redelivered event is ignored, stores the reading in two tables with a logged batch and
raises an alert above the device's limit, with PostgreSQL holding the engine database.

```bash
cd connectors/cassandra                               # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait
docker compose -f example/compose.yaml wait cassandra-init   # until the schema is applied
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run                    # Cockpit http://localhost:8080 (demo / demo)
./mvnw verify                                         # extension tests and Testcontainers end-to-end tests of the example
```

## Development

```bash
cd connectors/cassandra   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                 # needs Docker for the Cassandra tests
./mvnw -B -pl cassandra-connector -am verify -Doperaton.version=2.1.6
```

Tested against: a real Apache Cassandra 5 server (Testcontainers) for every operation, the engine integration, password authentication, a server that stops answering mid-call and the example; no stub or fake stands in for the server (the one exception: a test of `close()` failing uses a proxy session, because a real session cannot be made to fail to close). TLS is not tested against a server with TLS on (see Compatibility).

Tests: marker scanner, value converter, registry and plugin unit tests; every operation against a real Cassandra 5
(Testcontainers; one container per test JVM, one keyspace per test class, started with a 512 MB heap); engine tests with
`ProcessEngineExtension` (connectors, delegates, LWT guard, batch, paging as process variables, empty-result error
event, failed job with incident, one incident per documented error condition with its message, injection refusal by the delegates including the batch delegate, credential-like markers refused as process variables, a rolled back engine transaction that leaves the write in place); a test that no error message or chained exception quotes a hostile input; a test against a server with password authentication on and one against a server that stops answering (one time limit for a whole call, including a batch whose statements are prepared first); `max-response-bytes` at its exact boundary on a borrowed session; a shared-engine test (a plugin subclass registered by class name, no properties); a Spring Boot starter test and the example's end-to-end test.

Design notes and best-guess decisions:

- ScyllaDB (named in issue #420 as a candidate target) is **not verified**: only Apache Cassandra 5 is tested. The
  connector uses the Apache Cassandra (DataStax-origin) Java driver 4.19, which ScyllaDB supports through the CQL
  native protocol, so it may work, but nothing in this build checks it (Scylla-specific behaviour such as its LWT
  implementation and paging is untested). Verify it against your cluster before relying on it.
- Fresh implementation on the DataStax-origin `java-driver-core` 4.19 (Apache-2.0, the version Spring Boot manages); nothing
  ported.
- The Connect SPI creates connectors with `ServiceLoader`, so they cannot receive configuration. `CassandraConnectors`
  is the one static, thread-safe holder, keyed by engine name, filled by `CassandraConnectorPlugin`.
- Sessions are created by the plugin and live until `plugin.close()` (Spring: bean destroy). The engine has no hook for
  closing plugins. A session passed in (`bean-name`, `sessions`) is never closed by the plugin.
- The session is built eagerly at engine start (the driver connects in `build()`; `reconnect-on-init` would block the
  start instead). Mitigation: share a `CqlSession` bean the application controls.
- No per-call keyspace: a keyspace per connection, or tables qualified in the CQL. A second keyspace is a second
  connection.
- Statements with markers are prepared and bound with the declared CQL types; a statement without markers runs as a
  simple statement (so DDL works).
- `maxRows` is always at least 1 and exceeding it fails loudly; paging (`paged`) is an explicit opt-in. The paging state
  is a `byte[]`, so no text variable (and no string variable limit) is involved.
- No Spin or JSON result format: rows are maps, convertible with the engine's own variable tooling.
- Everything read from outside is bounded: rows by `maxRows` (connection default 1000, ceiling `max-rows-limit` 10000),
  the bytes of their values by `max-response-bytes` (16 MiB), batch entries by `max-batch-statements` (default 100,
  ceiling 65535), calls by one time limit each (at most 1 h); nothing is parsed from text except typed values the
  statement declares, and a `varint` takes at most 1000 digits (a number such as `1E+999999999` is refused before it
  is expanded).
- Delegates require literal statement text (`statement`, and `statements` of the batch delegate: an expression is refused),
  connectors cannot tell and trust the model (as the JDBC connector does).
- `allow-insecure-transport` and `tls-allow-invalid-hostnames` are explicit opt-ins; clear text to loopback is allowed.
- Writes are outside the engine transaction (see "Write semantics"); the LWT guard is the idempotency tool.
- Known limits, with mitigations:
  - no automatic retry or speculative execution: use the job's retry configuration;
  - a failure of a timed out write leaves the outcome unknown: write idempotently, check with a select;
  - TLS is not exercised against a server with TLS on in the tests (password authentication is): verify it against your
    cluster before relying on it; no client certificate (mutual TLS) support, use a `CqlSession` bean for that;
  - no change data capture or inbound triggers: start processes from a message of the system that writes to Cassandra.
