# InfluxDB connector

Write points, run Flux queries and delete data in InfluxDB 2.x from BPMN processes.

## When to use

- A process records a measurement or an event as a time-series point (a machine check, a SLA breach, a deployment marker) with `influxdb-write`.
- A process decides on recent data: `influxdb-query` runs a Flux query and returns the rows as a list of maps, with a row limit.
- A process removes data of a series and a time range (a correction, a data-protection request) with `influxdb-delete`.

Not for: bulk ingestion of millions of points (use Telegraf or the InfluxDB client directly; one call here is bounded by `max-points` and `max-write-bytes`), InfluxDB 1.x or 3 (the connector speaks the v2 API: `/api/v2/write`, `/api/v2/query`, `/api/v2/delete`), and dashboards or alerting (use InfluxDB tasks and checks).

**Behaviour in the engine.** A write or delete is not part of the engine transaction: if a later step rolls back, InfluxDB keeps what it accepted, and the job retry repeats the call (at-least-once). A write is idempotent only when every point carries a timestamp (the same series and timestamp is overwritten; a point without one gets the server's time and is duplicated), and a delete repeats harmlessly. A query is bounded by `max-rows` and `max-response-bytes`.

Connector ids: `influxdb-write`, `influxdb-query`, `influxdb-delete`. Delegates with the same operations (without the Connect plugin): `InfluxdbWriteDelegate`, `InfluxdbQueryDelegate`, `InfluxdbDeleteDelegate`.

## Installation

Maven (embedded engine):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.influxdb</groupId>
  <artifactId>influxdb-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

The connector ids need the Operaton Connect plugin in the engine (`operaton-engine-plugin-connect`); the delegates work without it. Both need the `InfluxdbPlugin` with at least one connection. Texts longer than the string-variable-limit (see [Configuration](#configuration)) are stored as JSON values and need Operaton Spin with `operaton-spin-dataformat-json-jackson`; without it a step that would store such a text fails loudly instead of cutting it.

**Plain engine**: register the plugin in code (or as a bean in a Spring XML engine configuration, `operaton.cfg.xml`):

```java
InfluxdbInstance plant = new InfluxdbInstance();
plant.setUrl("https://influx.example.org:8086");
plant.setToken(System.getenv("INFLUXDB_TOKEN"));
plant.setOrg("plant");
plant.setBucket("sensors");
InfluxdbPlugin plugin = new InfluxdbPlugin();
plugin.setConnections(Map.of("default", plant));
processEngineConfiguration.getProcessEnginePlugins().add(plugin);
```

Call `plugin.close()` after closing the engine: it closes the HTTP clients and is idempotent. The engine never closes its plugins (`ProcessEnginePlugin` has only the `preInit`, `postInit` and `postProcessEngineBuild` hooks), so in a plain engine this call is yours to make.

**Spring Boot**: the starter registers the plugin from the properties under [Configuration](#configuration). A missing or invalid connection stops the application at startup, naming the property. The plugin is a Spring bean, so Spring closes it, and with it the HTTP clients, when the application context closes.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.influxdb</groupId>
  <artifactId>influxdb-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      influxdb:
        connections:
          default:
            url: https://influx.example.org:8086
            org: plant
            bucket: sensors
            token: ${INFLUXDB_TOKEN}
```

**Shared engine / distribution**: put `influxdb-connector-VERSION.jar` into the engine's `lib/` folder and register the plugin in `bpm-platform.xml`. Plugin `<properties>` there are plain values and cannot describe the connections map, so register a small subclass whose constructor builds the connections, reading the token from the environment:

```java
public class EnvInfluxdbPlugin extends InfluxdbPlugin {
    public EnvInfluxdbPlugin() {
        InfluxdbInstance plant = new InfluxdbInstance();
        plant.setUrl(System.getenv("INFLUXDB_URL"));
        plant.setToken(System.getenv("INFLUXDB_TOKEN"));
        plant.setOrg(System.getenv("INFLUXDB_ORG"));
        plant.setBucket(System.getenv("INFLUXDB_BUCKET"));
        setConnections(Map.of("default", plant));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvInfluxdbPlugin</class>
</plugin>
```

This is covered by `InfluxdbSharedEnginePluginTest`. A shared engine has no hook that closes the plugin when the engine stops: the HTTP clients stay open until the JVM exits (the JDK client holds no non-daemon thread), unless your own code calls `close()` on the plugin, which is the same instance the engine holds.

## Usage

URL, token and organisation are configuration and can never be given as call input (a parameter named `token`, `url`, `org`, `headers`, ... fails the call). A call picks a connection with `connection` (default `default`).

### Write points

```xml
<serviceTask id="writeMarker" name="Write maintenance marker">
  <extensionElements>
    <operaton:connector>
      <operaton:connectorId>influxdb-write</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="points">
          <operaton:list>
            <operaton:map>
              <operaton:entry key="measurement">maintenance_marker</operaton:entry>
              <operaton:entry key="tags"><operaton:map><operaton:entry key="machine">${machine}</operaton:entry></operaton:map></operaton:entry>
              <operaton:entry key="fields"><operaton:map><operaton:entry key="mean_celsius">${mean}</operaton:entry></operaton:map></operaton:entry>
              <operaton:entry key="timestamp">${checkedAt}</operaton:entry>
            </operaton:map>
          </operaton:list>
        </operaton:inputParameter>
        <operaton:outputParameter name="written">${pointCount}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| Parameter | Required | Meaning |
|---|---|---|
| `points` | yes | A list of maps (or a JSON text of one). Per point: `measurement` (text), `fields` (map, at least one), `tags` (map of text, optional), `timestamp` (optional). |
| `bucket` | no | The bucket; default is the connection's `bucket`. |
| `precision` | no | `ns`, `us`, `ms` (default) or `s`: the unit of integer timestamps. |
| `connection` | no | The connection name, default `default`. |

Fields: text, `Boolean`, integers (written as InfluxDB integers `...i`) and decimals (floats). NaN and infinity are refused. A `BigInteger` must fit a `long`. Timestamps are integers in the unit of `precision`, or an `Instant`, `Date`, `OffsetDateTime`, `ZonedDateTime` or ISO-8601 text with an offset. A timestamp finer than `precision` is refused (never truncated); text without an offset and numeric text are refused. Line protocol is escaped correctly (spaces, commas, `=`, quotes in field text; a line feed in field text is written as it is, which the InfluxDB 2.7 integration test reads back unchanged). Tags are written sorted.

Result: `pointCount`, `serverVersion` (see [ERR-9](#when-the-answer-cannot-be-read)).

**Always set a timestamp.** A point without one gets the server's time, so a retried job writes it again as a new point; a point with series and timestamp is overwritten by the retry and stays one point.

### Query with Flux

```xml
<operaton:connector>
  <operaton:connectorId>influxdb-query</operaton:connectorId>
  <operaton:inputOutput>
    <operaton:inputParameter name="query">from(bucket: params.bucket) |> range(start: -1h) |> filter(fn: (r) => r._measurement == "temperature" and r.machine == params.machine) |> mean()</operaton:inputParameter>
    <operaton:inputParameter name="params">
      <operaton:map>
        <operaton:entry key="bucket">sensors</operaton:entry>
        <operaton:entry key="machine">${machine}</operaton:entry>
      </operaton:map>
    </operaton:inputParameter>
    <operaton:outputParameter name="rows">${rows}</operaton:outputParameter>
    <operaton:outputParameter name="rowCount">${rowCount}</operaton:outputParameter>
  </operaton:inputOutput>
</operaton:connector>
```

| Parameter | Required | Meaning |
|---|---|---|
| `query` | yes | The Flux text. **A literal in the model.** Values go through `params`, never into this text. |
| `params` | no | Map of values the query reads as `params.<name>`: text, numbers, booleans, `Instant`/`Date` and lists of those. |
| `maxRows` | no | Row limit for this call (1 to the connection's `max-rows`). |
| `truncate` | no | `true`: stop at the limit and set `truncated`; default `false`: more rows than the limit fail the call. |
| `connection` | no | The connection name. |

Result: `rows` (list of maps, column name to value; `_time` columns are `Instant`, numbers are `Long`/`Double`, empty cells `null`), `rowCount`, `truncated`.

**Flux injection.** InfluxDB 2.7 OSS has no `params` field on `/api/v2/query` (it answers `undefined identifier params`). The connector therefore sends the values in the request's `extern` part as a Flux AST (a typed literal per value), so the query text refers to `params.machine` and a hostile value can never become Flux code. The query text itself must not be built from process data: keep it a literal in the model, and pass everything variable through `params`. The connector cannot check that mechanically; a model that concatenates `${...}` into `query` is open to Flux injection.

**What an injected query can reach.** A query runs on the InfluxDB server with the connection's token, and Flux can do more than read buckets: its standard library has functions that call out over the network or read secrets, for example `http.post`, `sql.from` and `secrets.get` (see the [Flux standard library](https://docs.influxdata.com/flux/v0/stdlib/)). A query built from process data can therefore become a request from the InfluxDB host to another system (SSRF) or read what that token may read, not only other buckets. Keep queries fixed, pass values through `params`, and give the connection a least-privilege read token (read access to the needed buckets only; the write and delete operations need a token of their own on a separate connection).

### Delete

```xml
<operaton:connector>
  <operaton:connectorId>influxdb-delete</operaton:connectorId>
  <operaton:inputOutput>
    <operaton:inputParameter name="start">2026-03-04T00:00:00Z</operaton:inputParameter>
    <operaton:inputParameter name="stop">2026-03-05T00:00:00Z</operaton:inputParameter>
    <operaton:inputParameter name="measurement">temperature</operaton:inputParameter>
    <operaton:inputParameter name="tags"><operaton:map><operaton:entry key="machine">${machine}</operaton:entry></operaton:map></operaton:inputParameter>
  </operaton:inputOutput>
</operaton:connector>
```

| Parameter | Required | Meaning |
|---|---|---|
| `start`, `stop` | yes | ISO-8601 instants with an offset; `start` must be before `stop`. |
| `measurement` and `tags` | one form | Structured predicate: the measurement and tag equals, combined with AND. Values containing `"`, `\` or control characters are refused. |
| `predicate` | one form | A raw InfluxDB delete predicate. Trusted text: keep it a literal in the model. Never combined with `measurement`/`tags`. |
| `deleteAll` | no | `true` deletes everything in the time range; refused together with a predicate. With no predicate and no `deleteAll` the call fails. |
| `bucket`, `connection` | no | As above. |

Result: `serverVersion`.

### Delegates

`InfluxdbWriteDelegate`, `InfluxdbQueryDelegate` and `InfluxdbDeleteDelegate` take the same parameters, read only from the task's declared input parameters (`operaton:inputOutput`; a process variable of the same name is not read, so map it with `${...}`) and write their results as process variables with a prefix: default `influxdb`, set with `resultPrefix`.

| Delegate | Variables |
|---|---|
| write | `influxdbPointCount`, `influxdbServerVersion` |
| query | `influxdbRowsJson` (the rows as a JSON text), `influxdbRowCount`, `influxdbTruncated` |
| delete | `influxdbServerVersion` |

An input parameter of the task named like a credential (`token`, `url`, `org`, `headers`, `password`, ...) fails the task and names the parameter, never its value; other variables, also a process variable named `url` or `org`, are ignored. A blank parameter (`bucket`, `connection`, `precision`, `resultPrefix`, `maxRows`, `params`, `tags`, `points`, ...) fails the task naming the parameter instead of falling back to the default; a parameter that is not set at all uses the default. A `RowsJson` longer than the string-variable-limit is stored as a JSON value (Spin needed).

```xml
<serviceTask id="query" operaton:class="io.github.kthoms.operaton.connector.influxdb.delegate.InfluxdbQueryDelegate">
  <extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="query">from(bucket: params.bucket) |> range(start: -1h) |> filter(fn: (r) => r._measurement == params.m)</operaton:inputParameter>
      <operaton:inputParameter name="params"><operaton:map><operaton:entry key="bucket">sensors</operaton:entry><operaton:entry key="m">${measurement}</operaton:entry></operaton:map></operaton:inputParameter>
    </operaton:inputOutput>
  </extensionElements>
</serviceTask>
```

### Errors and retries

Every failure is an exception and the engine's job retry handles it; there are no internal retries and no BPMN errors. A failed call names the operation, the connection and the HTTP status with InfluxDB's documented error code (for example `401 (unauthorized)`), never the response body, a token or any process value. Status 429 and 5xx are marked retryable. Redirects are never followed.

### When the answer cannot be read

After InfluxDB confirmed a write or delete (status 2xx), nothing fails the job: an unreadable answer (broken body, or a body that does not finish within `request-timeout`) is logged at WARN, the step completes and `serverVersion` is `null` (`null` is also the value when the `X-Influxdb-Version` header is missing or not a plain version text). `serverVersion` is always present in the result of a write or delete, so `${serverVersion}` maps without failing. Run the step again and InfluxDB overwrites the same series and timestamp; a delete repeats harmlessly.

## Configuration

Connections are named; `default` is used when a call names none. Properties under `operaton.extensions.connector.influxdb`:

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Whether the Spring Boot auto-configuration is active. |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a plain string variable, 1 to 4000. Keep it at or below the length of your database's string variable column (Oracle: 2000); never above 4000. |
| `connections.<name>.url` | | Required. `https://` or loopback `http://`. |
| `connections.<name>.token` | | Required. The API token (secret): only from configuration or the environment, never from process data. |
| `connections.<name>.org` | | Required. Organisation name or id. |
| `connections.<name>.bucket` | | Default bucket of writes and deletes; a call can name another with `bucket`. Not used by queries: pass the bucket via `params`. |
| `connections.<name>.connect-timeout` | `10s` | TCP connect timeout; a positive duration (`10s`, `PT10S`). |
| `connections.<name>.request-timeout` | `30s` | One deadline for the whole call, including reading the body; a positive duration. Keep `connect-timeout` plus `request-timeout` below the engine's job lock time (5 minutes by default; not checked by the connector). On Java 21 and newer, closing the plugin waits for running requests, which end within this deadline. The connection is timed apart: the worst case of a call is `connect-timeout` plus `request-timeout`. |
| `connections.<name>.max-response-bytes` | `16777216` | Largest answer read (1024 to 256 MiB); a bigger query answer fails. |
| `connections.<name>.max-rows` | `10000` | Row limit of a query, 1 to 1,000,000. |
| `connections.<name>.max-points` | `10000` | Points per write, 1 to 1,000,000. |
| `connections.<name>.max-write-bytes` | `5242880` | Size of the line protocol per write, 1024 to 25 MiB. |
| `connections.<name>.allow-insecure-http` | `false` | Allows plain `http://` to a non-loopback host. The token travels in clear text: only for a trusted network. |
| `connections.<name>.ca-certificate-file` | | PEM file with the CA certificate(s) to trust instead of the JVM's default (hostname verification stays on). |

A wrong value fails the engine start (or the Spring context) naming the property.

What a process author can reach: any bucket the token allows, and with a raw `predicate` any series in the delete range. Use one token per connection with the least rights needed (write only to one bucket, for example) and keep `query` and `predicate` literals in the model.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against InfluxDB 2.7 (the `influxdb:2.7.12` image, started by Testcontainers).

## Example

[`example/`](example/): a machine check that queries the last hour of temperature readings of a machine and, above a threshold, writes a maintenance marker point; with the Spring Boot starter, PostgreSQL and InfluxDB, so it runs locally with `docker compose`.

```bash
cd connectors/influxdb                                # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL and InfluxDB
./mvnw install -Dmaven.test.skip                      # the artifacts the example uses
./mvnw -pl example spring-boot:run                    # Cockpit and Tasklist: http://localhost:8080 (demo / demo)
./mvnw -pl example verify                             # the example's tests (Docker needed)
```

The walkthrough is in [`example/README.md`](example/README.md).

## Development

```bash
cd connectors/influxdb   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl influxdb-connector -am verify -Doperaton.version=2.1.6   # another Operaton version
```

Docker is needed for the integration tests and the example (InfluxDB and PostgreSQL via Testcontainers).

**Tested against:** a real InfluxDB 2.7 started by Testcontainers (`InfluxdbOperationsIT`, `InfluxdbEngineIT`, the starter's `StarterEngineIT` and the example's `ExampleApplicationIT`): write, query, delete, hostile values and the embedded engine. Stub tests (a JDK `HttpServer`) are additional: they cover misbehaving answers InfluxDB does not produce on demand (broken or stalled bodies, wrong status, redirects, answer size at the limit, TLS with a generated certificate).

### Design notes and best-guess decisions

- **Flux only, no SQL:** the InfluxDB v2 HTTP API (`/api/v2/query`) runs Flux and has no SQL; SQL queries exist in InfluxDB 3 and Cloud Serverless over Arrow Flight, which this v2 connector does not speak. A query is therefore always a Flux script.
- **Plain JDK `HttpClient`, not `influxdb-client-java`:** the connector needs three endpoints. The official client is MIT licensed but pulls OkHttp, Okio, RxJava and Gson; the plain client keeps the dependency set to the engine's own, and gives exact control over body limits, one overall deadline, redirects and which text ends up in an error message.
- **`params` via `extern`:** see "Flux injection" above; verified against a real 2.7 with a hostile value.
- **`string-variable-limit` is engine-wide:** it describes one database column width (the engine's string variable column), which belongs to the engine and not to a connection, so it is one setting of the plugin for all connections.
- **Plugin lifecycle:** the plugin owns its registry (created in `preInit`) and closes its HTTP clients in `close()`; Spring closes the plugin bean with the context, a plain or shared engine does not close it (see Installation). The delegates are instantiated by class name (`operaton:class`) and find the registry through the engine that runs the task, so no bean wiring is needed.
- **Named connections** (`connections.<name>.*`, default `default`) as the other multi-system connectors of this repository.
- **No internal retries:** the engine's job retry is the retry; 429 and 5xx are marked retryable on the exception. A write is idempotent per series and timestamp, so a retry is safe when the points carry timestamps.
- **Error messages carry only the status and a whitelisted InfluxDB error code** (`unauthorized`, `not found`, `request too large`, ...), never body text, token, URL or process values. Documented parameter names are part of the messages.
- **Bounded reads:** answers are read with a size limit (`max-response-bytes`; error bodies at most 64 KiB) inside the request deadline.
- **Default precision `ms`:** a finer timestamp is refused instead of truncated. (The example truncates its timestamp for that reason.)
- **Line protocol limits:** backslashes in measurement, tag and field names and tag values are refused (they cannot round-trip, and a trailing one could escape the delimiter); line breaks and control characters in names and tags, a measurement starting with `#`, an empty tag value and unpaired surrogates are refused. Field text escapes `\` and `"`.
- **Carriage returns:** InfluxDB's CSV answer writes a line feed inside a text as CRLF and drops a lone CR, so the reader normalises CRLF to LF and a CR in a text field is not returned faithfully. Normalise line breaks to `\n` before writing.
- **Query result typing:** `unsignedLong` becomes `Long` when it fits, otherwise `BigInteger`; empty cells are `null`; a query error reported inside the answer stream fails the call.
- **No internal engine API beyond the plugin hooks:** the registry finds the plugin through `Context`, `ProcessEngineConfigurationImpl` and `CompositeProcessEnginePlugin`, as the PagerDuty connector does.

Sources and attribution: written from scratch against the public InfluxDB v2 API reference (https://docs.influxdata.com/influxdb/v2/api/). `delegate/LongText.java` is ported from CIB seven (Apache-2.0) via the PagerDuty connector of this repository, see `NOTICE` and `origin.yml`. `Params` and `Json` are copied from the PagerDuty connector of this repository (their headers say so).
