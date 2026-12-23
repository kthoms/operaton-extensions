# BigQuery Connector

Runs parameterised BigQuery queries, streams rows into tables and starts load jobs from Cloud Storage from BPMN processes, with row, byte and cost caps. Every call is capped (rows, result bytes, bytes billed, time) and every write is idempotent, so an engine job retry does not repeat it. For process authors who report from, or write back to, a data warehouse.

Three connectors (`bigquery-query`, `bigquery-insert`, `bigquery-load`), the same three as delegate beans for Spring, and a Java API. Built on `google-cloud-bigquery` (Apache-2.0).

## When to use

- A process needs numbers from the warehouse (month-end totals, a customer's history, a quota check) and decides on them.
- A process records an outcome (an audit row, an event, a KPI) in a BigQuery table.
- A process triggers the import of files that already sit in Cloud Storage and waits for the load to finish.

**Not for**: bulk transfers of big result sets (a result is capped at 1 MiB of JSON by default; export with a BigQuery `EXPORT DATA` statement and process the files), exactly-once delivery of events (streamed rows are deduplicated by BigQuery only on a best-effort basis for about a minute, see [Idempotency](#idempotency-and-job-retries)), arbitrary SQL from untrusted input (queries come from the configuration; see [Queries](#queries)), and schema changes (the connector never creates datasets or tables). For Cloud Storage objects themselves use the [GCS connector](../gcs/).

## Installation

Maven (embedded engine):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.bigquery</groupId>
  <artifactId>bigquery-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

**Plain engine**: register the plugin with at least one connection (in code, or as a bean in `operaton.cfg.xml`). The engine also needs `operaton-engine-plugin-connect` (the `Connector` support); add `operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson` to store result text longer than the string variable limit.

```java
BigqueryConnectionConfig reporting = new BigqueryConnectionConfig();
reporting.setProjectId("my-project");
reporting.setQueries(Map.of("monthly-totals", "SELECT ... FROM sales.orders WHERE ... = @month"));

BigqueryPlugin plugin = new BigqueryPlugin();
plugin.setConnections(Map.of("reporting", reporting));
processEngineConfiguration.getProcessEnginePlugins().add(plugin);
```

**Spring Boot**: the starter registers the `BigqueryPlugin` from the properties under
[Configuration](#configuration) (at least one connection is required; without one the application does not start); set `operaton.extensions.connector.bigquery.enabled=false` to switch it off.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.bigquery</groupId>
  <artifactId>bigquery-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

**Shared engine / distribution**: put `bigquery-connector-VERSION.jar` and its dependencies into the engine's `lib/`. The plugin's `connections` are objects, which the `bpm-platform.xml` property mapping (text, int, long, float, boolean only) cannot set, so a shared engine needs a small subclass of `BigqueryPlugin` that builds its connections in the constructor from environment variables, registered in `bpm-platform.xml` by its class name. The connector needs the plugin of the engine it runs in; the subclass is that plugin.

```java
public class EnvBigqueryPlugin extends BigqueryPlugin {
    public EnvBigqueryPlugin() {
        this(System::getenv);
    }

    EnvBigqueryPlugin(UnaryOperator<String> env) {
        BigqueryConnectionConfig config = new BigqueryConnectionConfig();
        config.setProjectId(env.apply("BIGQUERY_PROJECT_ID"));
        config.setCredentialsFile(env.apply("BIGQUERY_CREDENTIALS_FILE"));
        setConnections(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvBigqueryPlugin</class>
</plugin>
```

`SharedEnginePluginTest` registers this subclass with no property and checks that the engine starts, and that it refuses to start without its environment. Add `config.setQueries(...)` for the named queries a process needs.

## Usage

All three are connectors: `<operaton:connectorId>` and input and output parameters, as in [`example/`](example/src/main/resources/bpmn/month-end-report.bpmn). A parameter marked * is required. A parameter the operation does not know fails the call (a typo is not ignored).

| Connector id | Parameters | Response parameters |
|---|---|---|
| `bigquery-query` | `queryName` or `query` (exactly one), `parameters` (map), `maxRows` (integer, default `default-row-limit`), `truncate` (boolean, default `false`), `timeout` (ISO-8601 duration), `maximumBytesBilled` (integer bytes, at most the connection's ceiling), `connection`, `idempotencyKey` | `rowsJson`, `rows`, `rowCount`, `truncated`, `totalRows`, `jobId`, `jobReused`, `location`, `statementType`, `bytesProcessed`, `bytesBilled`, `cacheHit`, `numDmlAffectedRows` |
| `bigquery-insert` | `dataset`*, `table`*, `rows`* (list of maps, a map, or JSON text), `connection`, `idempotencyKey` | `insertedRows`, `insertIdPrefix`, `dataset`, `table` |
| `bigquery-load` | `dataset`*, `table`*, `sourceUris`* (`gs://bucket/path`, one or a list; one `*` wildcard per URI), `format` (`NEWLINE_DELIMITED_JSON` default, `CSV`, `AVRO`, `PARQUET`, `ORC`), `writeDisposition` (`WRITE_APPEND` default, `WRITE_EMPTY`, and `WRITE_TRUNCATE` only on a connection with `allow-write-truncate: true`), `createDisposition` (`CREATE_NEVER` default, `CREATE_IF_NEEDED`), `autodetect` (boolean, default `false`; BigQuery infers the schema), `skipLeadingRows` (integer ≥ 0, CSV only, default: BigQuery's 0), `maxBadRecords` (integer 0 to 10000, rows BigQuery may skip as invalid before the load fails, default: BigQuery's 0), `timeout`, `connection`, `idempotencyKey` | `jobId`, `jobReused`, `location`, `dataset`, `table`, `outputRows`, `outputBytes`, `inputBytes`, `badRecords` |

Query, in a service task (the SQL is the configured query `monthly-totals`; only the parameters come from the process):

```xml
<bpmn:serviceTask id="total" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="queryName">monthly-totals</operaton:inputParameter>
        <operaton:inputParameter name="parameters">${reportData.parameters(month)}</operaton:inputParameter>
        <operaton:outputParameter name="totalsJson">${rowsJson}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>bigquery-query</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The delegates (`bigqueryQueryDelegate`, `bigqueryInsertDelegate`, `bigqueryLoadDelegate`, Spring Boot starter) read the same parameters from the local variables of the scope and write the response as variables named `<resultPrefix><Name>`, for example `bigqueryRowsJson` (`resultPrefix` defaults to `bigquery`). A local variable named like a credential or an endpoint (`token`, `secret`, `password`, `url`, `endpoint`, `credentials`, `projectId`, ... compared case-insensitively) fails the call, naming the variable and never its value: those are configuration:

```xml
<bpmn:serviceTask id="load" operaton:delegateExpression="${bigqueryLoadDelegate}" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="dataset">sales</operaton:inputParameter>
      <operaton:inputParameter name="table">orders</operaton:inputParameter>
      <operaton:inputParameter name="sourceUris">gs://my-bucket/orders-*.json</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

### Queries

Production SQL is fixed in the configuration (`queries.<name>`), and the process names it with `queryName` and supplies **parameters only**. A call that gives SQL text (`query`) is refused unless the connection sets `allow-inline-queries=true` (default `false`), because SQL built from process data is injection. Even then parameters are always **named query parameters** (`@name`) sent as parameters, never concatenated into the text.

Parameter values are typed from their Java type (text, whole numbers `INT64`, floating point `FLOAT64`, `BigDecimal` `NUMERIC`, `Boolean`, `byte[]`, `Instant` and `OffsetDateTime` `TIMESTAMP`, `LocalDate`, `LocalDateTime`, `LocalTime`); a list becomes an `ARRAY` of one element type. Declare the type yourself with a map `{type: "DATE", value: "2026-01-31"}` (also `NUMERIC`, `BIGNUMERIC`, `BYTES`, an empty array `{type: "STRING", value: []}`, or a typed null `{type: "STRING", value: null}`). A bare `null` is refused: BigQuery needs a type.

### Result rows

`rowsJson` is the JSON text of the rows (a list of objects in column order) and the variable to store: whole numbers are JSON numbers, floating point numbers too, `NUMERIC`/`BIGNUMERIC` are text (exact), timestamps ISO-8601 text in UTC, `BYTES` Base64, records objects, repeated fields arrays. `rows` is the same as a Java list; it is a `Serializable` list of maps, so map it to a variable only if you want that. More rows than `maxRows` (default `default-row-limit`, at most `max-row-limit`) **fail the call** unless `truncate=true`, which keeps the first `maxRows` and sets `truncated=true`; JSON longer than `max-result-bytes` fails it too; the size is checked row by row while the pages are read, so reading stops at the cap (and the answer text of all pages together is capped at four times `max-result-bytes`, at least 16 MiB). Nothing is cut silently.

`bytesProcessed`, `bytesBilled`, `cacheHit`, `statementType`, `numDmlAffectedRows` (and `outputRows`, ... of a load) are read from the job's statistics **after** the effect is confirmed. If they cannot be read the step still succeeds, a warning is logged and those variables stay **unset**: test with `execution.hasVariable('bytesBilled')`, do not assume them.

### Cost, time and size caps

- `maximumBytesBilled`: BigQuery refuses a query that would bill more (without running it). The connection's `maximum-bytes-billed` (default 1 GiB) is a ceiling; a call may only lower it.
- `timeout`: how long the job may run (ISO-8601, default `job-timeout`, at most `max-call-duration`). It is sent as the job's own timeout, and the connector cancels a job that is still running when it passes.
- `max-call-duration`: the upper bound of the whole call, with every retry and every wait in between.
- `max-insert-rows` and `max-insert-bytes` cap one insert.

### Idempotency and job retries

An engine job that fails after BigQuery did the work is retried, so every write has a **key**. The key is `idempotencyKey` if you give one, otherwise it is derived from the engine job the call runs in (the same on every retry of the same job, see below). A write that runs outside a job and has no `idempotencyKey` **fails before anything is sent**: put `operaton:asyncBefore="true"` on the service task, or set the key.

- **Load and query jobs** get the id `operaton-<l|q>-<hash of the key>-<hash of the request>-<n>`. The request is what decides the job's effect: for a query the SQL text as sent (a named query resolved from the configuration), the parameters with their types and the default dataset; for a load the destination, the source URIs, the format and its options and the dispositions. Caps and timeouts are not part of it. A retry of the same call sends the same id; BigQuery answers 409, the connector fetches that job and **reuses it** (`jobReused=true`) instead of starting a second one. The same key with **another request** (other parameters, another table, a named query an operator changed in between) gets another id and runs its own job: it never receives the first call's result. If the earlier job ended with an error, the next id is used (`-1`, `-2`, up to 10). **A failed multi-statement script therefore runs again from its first statement on a retry**: statements that already committed run twice. Write scripts so that a rerun is harmless (idempotent statements such as `MERGE` or `CREATE OR REPLACE`), or wrap them in `BEGIN TRANSACTION; ...; COMMIT TRANSACTION;` so a failure rolls everything back. A call without a key uses a random id for the whole call; if a create whose answer was lost is repeated, the 409 is treated the same way and that job is reused.
- **Streaming inserts** carry the insert ids `<hash of the key>-<hash of the row's content>-<row index>` (`insertIdPrefix` is the first part). BigQuery drops duplicates of an insert id on a best-effort basis (about one minute), so a retry within that window is not written twice; a retry after it can be. Rows with other content under the same key get other ids and are never dropped as duplicates; the same row twice in one call keeps its index apart. If duplicates are unacceptable, load with `bigquery-load` or deduplicate in SQL.
- A **query that may change data** is a write: anything but a single `SELECT` or `WITH` statement (DML such as `INSERT`, `UPDATE`, `MERGE`, `DELETE`, DDL, `EXPORT DATA`, a script with `;`) needs a key, and outside a job without `idempotencyKey` it fails before anything is sent. It is then idempotent through its job id, the same way. A `SELECT` without a key gets a random job id.
- **Reusing a job needs its location.** BigQuery finds a job only in its location, except in `US` and `EU`. Set `location` for datasets in a region (`europe-west3`); without it the connector takes the location from BigQuery's conflict answer, and when that does not name one the call fails with a message that names the `location` setting.
- An explicit key should name one logical call: the results of a query job are kept by BigQuery for about 24 hours, so a key reused days later for the same request finds a job whose results are gone, and the call fails.

**The derived key.** Inside an engine job the key is built only from what is the same on every run of that job: the job id; the root process instance (or, for an instance the job itself created, such as one started by a timer, message or signal start event, its process definition key); the path from the root process down to the activity (process definition keys, the `loopCounter` of each multi-instance level, the call activities in between); and a counter of the calls on that path within the run (a loop back, two calls of one activity). So the instances of a multi-instance activity, the children of a multi-instance call activity and the instances a signal throw continues each get their own key, and a retry sends the same keys. For a call in the job's own process instance, outside any multi-instance and call activity, the key keeps the form of earlier versions (`operaton-<process instance>-<job>-<activity>-<n>`), so a job that failed before an upgrade is retried with its old key. What the derived key cannot cover (set `idempotencyKey` yourself where it matters):

- a multi-instance collection that evaluates differently on the retry (the key names position *i*, not the element), or a model changed between the runs (a redeployment picked up by `binding="latest"`, a migration);
- several tokens of one process instance on the identical path continued by one throw: they are told apart only by the order in which the engine delivers the event, which changes when the set of waiting receivers changes;
- delegate code whose number of calls depends on time, randomness or external reads;
- a retry under a new job id (a restart, a process instance modification, the next timer cycle) is new work;
- engines with the numeric id generator (the plain-engine default) in separate databases, or a database restored from a backup, produce equal job and instance ids: when several such engines write to one BigQuery project, use the UUID id generator (`StrongUuidGenerator`, the Spring Boot default) or explicit keys.

### Errors

Every failure throws an exception with the operation, the job id and BigQuery's `reason` and `location` (a `BigqueryJobException` for a job BigQuery ran and rejected, a `BigqueryConnectorException` for the rest); the engine job fails and, when retries run out, raises an incident. Rows that BigQuery rejects in an insert fail the whole call, naming each row (`skipInvalidRows` is off). Credentials, key material and tokens are never part of a message, and neither are control characters: every message, its causes and every log line built from process-variable or BigQuery text has CR, LF and other control characters replaced by `_` and is cut at 2000 characters (no forged log lines). Result values are never quoted in a message; a conversion failure names the row index and the column only. An unparseable `endpoint` is reported without its value.

### Credentials and connections

Credentials come from a service account key file (`credentials-file`), its content (`credentials-json`, for a secret), or, when neither is set, from Application Default Credentials (workload identity, `GOOGLE_APPLICATION_CREDENTIALS`). `credentials-file` and `credentials-json` accept only a key of type `service_account`: other types (`external_account`, `authorized_user`, `impersonated_service_account`) are refused at startup, because an `external_account` configuration makes the client read files and fetch URLs named in the JSON; use Application Default Credentials for them. The endpoint is fixed in the configuration; **no host or URL comes from a process variable**, so a process cannot redirect a call (SSRF). At startup, without contacting Google, the engine checks that a `credentials-file` exists and is readable and that the key (file or `credentials-json`) is JSON; a missing or unreadable file, text that is not JSON and any other type stop the engine, naming the connection and the setting, never the content. Application Default Credentials are resolved on first use. Name a connection with the `connection` parameter, or leave it out for the default.

**What a process can reach.** The connection's service account bounds every call. By default a process model can stream rows into and load into any table of the project the service account may write, and load from any Cloud Storage bucket the service account may read (an empty `allowed-source-buckets` means any bucket). `writeDisposition=WRITE_TRUNCATE` (replacing the contents of a table) is refused unless the connection sets `allow-write-truncate: true`. Give each connection a least-privilege service account (BigQuery Data Editor on the datasets it writes, Job User on the project, Storage Object Viewer on the buckets it loads from), set `allowed-datasets` to restrict inserts and loads to named datasets and `allowed-source-buckets` to restrict loads to named buckets. Queries are not restricted by `allowed-datasets`: a named query, or an inline query when `allow-inline-queries` is on, can run DML on any dataset the service account may write, so review the SQL in `queries.*`.

## Configuration

Properties of the Spring Boot starter under `operaton.extensions.connector.bigquery`; `BigqueryPlugin` and `BigqueryConnectionConfig` take the same names as bean properties. The configuration is validated at startup and an invalid one stops the application, naming the connection and the property.

| Property | Default | Meaning |
|---|---|---|
| `enabled` (starter) | `true` | Switches the auto-configuration off |
| `default-connection` | the only connection | Connection used when a call names none |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable, 1 to 4000 (2000 is the Oracle column width). Longer text is stored as a JSON object value, which needs Spin JSON; without it the call fails (operations that change data are refused **before** the call) |
| `connections.<name>.project-id` | required | Google Cloud project that runs and bills the jobs |
| `connections.<name>.location` | BigQuery's choice | Location of jobs (`EU`, `europe-west3`); set it when your datasets are not in the US, and always for datasets in a region (finding an earlier job on a retry needs it) |
| `connections.<name>.endpoint` | `https://bigquery.googleapis.com` | Service endpoint; set for an emulator. `http://` is accepted only for a loopback host unless `allow-insecure-http` |
| `connections.<name>.credentials-file` | none | Path of a service account key file |
| `connections.<name>.credentials-json` | none | Content of a service account key (a secret) |
| `connections.<name>.anonymous` | `false` | No credentials; only with an `endpoint` (an emulator) |
| `connections.<name>.default-dataset` | none | Dataset for unqualified table names in queries |
| `connections.<name>.queries.<id>` | none | Named SQL queries a process may run with `queryName` |
| `connections.<name>.allow-inline-queries` | `false` | Whether a call may give SQL text with `query` |
| `connections.<name>.allowed-datasets` | all | If set, inserts and loads may only target these datasets (queries are not restricted) |
| `connections.<name>.allowed-source-buckets` | any bucket | If set, a load may only read from these Cloud Storage buckets (bucket names, compared whole); a `gs://` URI outside them is refused before the call |
| `connections.<name>.allow-write-truncate` | `false` | Whether a load may use `writeDisposition=WRITE_TRUNCATE`; otherwise it is refused before the call |
| `connections.<name>.maximum-bytes-billed` | `1073741824` | Cost ceiling of a query in bytes billed; a call may lower it |
| `connections.<name>.default-row-limit` | `1000` | Rows a query returns without `maxRows` (1 to 1000000) |
| `connections.<name>.max-row-limit` | `100000` | Highest `maxRows` (at least `default-row-limit`, at most 1000000) |
| `connections.<name>.max-result-bytes` | `1048576` | Cap of the JSON text of a result (1 to 67108864) |
| `connections.<name>.max-insert-rows` | `1000` | Rows of one insert (1 to 10000) |
| `connections.<name>.max-insert-bytes` | `1048576` | Cap of the JSON of the rows of one insert (1 to 10485760, the 10 MB request limit of `insertAll`: [BigQuery quotas](https://cloud.google.com/bigquery/quotas#streaming_inserts)) |
| `connections.<name>.job-timeout` | `60s` | Default time a job may run (positive, at most 24 hours) |
| `connections.<name>.max-call-duration` | `120s` | Upper bound of one whole call (at least `job-timeout`, at most 24 hours) |
| `connections.<name>.connect-timeout` | `10s` | HTTP connect timeout (at most 2147483647 ms) |
| `connections.<name>.read-timeout` | `60s` | HTTP read timeout of one request (positive, at most `max-call-duration`, so one request cannot outlast the call; checked at startup) |
| `connections.<name>.max-retries` | `3` | Repetitions of a request that failed with a connection error, 408, 429, 5xx or the reason `rateLimitExceeded` (sent with 403) (0 to 10) |
| `connections.<name>.retry-delay` | `500ms` | Base of the exponential backoff between repetitions (positive, at most 5 minutes) |
| `connections.<name>.max-retry-wait` | `10s` | Longest `Retry-After` that is waited for (positive, at most 5 minutes); a longer one fails the call at once and the engine's job retry takes over |
| `connections.<name>.allow-insecure-http` | `false` | Allows `http://` to a host that is not loopback (credentials travel in clear text; a warning is logged) |

`credentials-file`, `credentials-json` and `anonymous` are mutually exclusive. Retried requests are safe to repeat (jobs have a fixed id, streamed rows have insert ids). The wait before a repetition is `retry-delay` doubled per attempt, or BigQuery's `Retry-After` (seconds or an HTTP date) when that is longer. A `Retry-After` longer than `max-retry-wait`, or one that does not fit in what is left of `max-call-duration`, fails the call at once with a `BigqueryConnectorException` (never a BPMN error) instead of sleeping, so the job's own retry takes over. `max-call-duration` also covers reading the answer body: a server that trickles the body ends the call at the deadline. At startup a warning is logged for every connection whose `max-call-duration` is longer than the job executor's lock time (another node could run the job again while the first still waits for BigQuery).

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against the BigQuery emulator `ghcr.io/goccy/bigquery-emulator:0.6.6` and, for what the emulator cannot do, WireMock 3.13.2 (`org.wiremock:wiremock-standalone`).

## Example

[`example/`](example/): a month-end report. A process totals a month's orders with a named, parameterised query and records the result in an audit table, each step in its own job, against the BigQuery emulator and PostgreSQL.

## Development

```bash
cd connectors/bigquery   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl bigquery-connector,bigquery-connector-spring-boot-starter -am verify -Doperaton.version=2.2.2   # one Operaton minor
```

Docker is required: the tests start the BigQuery emulator `ghcr.io/goccy/bigquery-emulator:0.6.6` (Apache-2.0, pinned) with Testcontainers on a random port.

**Tests, and what is stubbed.** `EmulatorConnectionTest` and `EmulatorEngineTest` run the connectors against the emulator in an embedded engine (queries, typed parameters, nested and repeated results, row and byte caps at their boundaries, streaming inserts, SQL and row errors, jobs). `RestContractTest` and `RestEngineRetryTest` use **WireMock** (TEST-6 exception) for what the emulator cannot do, with fixtures written from the BigQuery REST reference ([jobs](https://cloud.google.com/bigquery/docs/reference/rest/v2/jobs), [tabledata.insertAll](https://cloud.google.com/bigquery/docs/reference/rest/v2/tabledata/insertAll)): load jobs from `gs://` URIs (the emulator has no Cloud Storage), the request bodies, HTTP 409 job conflicts and reuse, 429 and 5xx with bounded retries, read timeouts, a job that runs past its timeout and is cancelled, and an engine job retry that reuses the first run's load job. The pure logic (configuration boundaries, parameter typing, JSON caps, the string variable limit, lifecycle) is unit-tested, and the starter has binding tests for every property.

**Emulator limitations found**, worked around in the tests: it ignores the job's `defaultDataset` (the tests qualify table names; the default dataset is asserted on the request body with WireMock), does not store query results in a destination table (the connector therefore reads rows page by page with `jobs.getQueryResults`, which also works for statements without a destination table), cannot bind array parameters to `UNNEST` (asserted on the request body) and pairs several named parameters of different types by position (one parameter type per emulator query).

**Design notes and best-guess decisions.**

- This is a connector, not an engine plugin: it uses the public Operaton API (`ConnectorProvider`, `JavaDelegate`) and a few engine internals, among them the whitelisted plugin interface `ProcessEnginePlugin` as the hook for configuration, all listed under [Internal API](#internal-api). The delegates and connectors find their connections through the plugin registered in the running engine.
- Queries are named in the configuration and inline SQL is off by default. The brief said "parameterised query, named parameters only"; whether SQL may come from a variable was undecided, so the safe default is "no".
- The connector retries requests itself instead of using the client library's retry (which did not retry job creation in our fixtures), under one deadline (`max-call-duration`); it polls job state on its own and cancels on timeout.
- Result rows are read with `jobs.getQueryResults` page by page (at most 10000 rows per request, a cap of the answer text of all pages together, see [Result rows](#result-rows)) instead of the client's `TableResult`, which needs the job's destination table.
- `rows` of a query result is also returned as a list; storing `rowsJson` is the recommended way.
- Decimals are checked against BigQuery's range (76 integer, 38 fractional digits) before they are expanded or converted, so a value such as `1e500000000` is refused instead of computed.
- Cost and row caps: a query may bill at most 1 GiB (`maximum-bytes-billed`; a call may only lower it), returns 1000 rows by default and at most 100000 (`default-row-limit`, `max-row-limit`). The limits are best guesses that protect the bill and the engine's memory; raise them per connection.
- Insert ids are derived from the job key (the engine job and the position of the call in it) and the content of the rows, so a retried job streams the same ids and BigQuery deduplicates them on a best-effort basis.
- Upper bounds of the durations: `retry-delay` at most 5 minutes, `job-timeout` and `max-call-duration` at most 24 hours (best guesses: larger values only overflow the backoff and deadline arithmetic or outlive any job lock; the configuration is refused at startup).
- Security review (best guesses): `allowed-source-buckets` is empty by default (any bucket; compatible with existing configurations) and `allow-write-truncate` is `false` (a load that replaces a table must be enabled per connection; the example does not use `WRITE_TRUNCATE`, so its configuration is unchanged). `maxBadRecords` is bounded at 10000, a fixed bound rather than a setting. `read-timeout` must not exceed `max-call-duration`, checked at startup. Control characters are replaced in `BigqueryConnectorException` itself, the one chokepoint of all messages, with `BigqueryConnection.redact` covering log arguments.
- The example binds to loopback (`SERVER_ADDRESS`, default `127.0.0.1`) because it ships throwaway emulator credentials and a Postgres password.
- `CallContext` (idempotency key derivation) is copied from the [Stripe connector](../stripe/) of this repository. `LongText` is ported from CIB seven `connect/ai-agent` (`AgentResponseImpl`) via `connectors/ai-llm` and copied from [`connectors/gcs`](../gcs/) of this repository (see `NOTICE`).
- No data is changed by the connector outside the calls: it never creates datasets or tables, and `insert` with `skipInvalidRows` and `ignoreUnknownValues` off fails on any row BigQuery rejects.

Known limits, each with its way around:

- Streaming inserts into a table that BigQuery created moments ago can fail with `notFound` for a short time. The engine's job retry covers it; create tables ahead of the process that streams into them.
- Rows streamed into a table are not available for `UPDATE` or `DELETE` for about 30 minutes (a BigQuery restriction). Use `bigquery-load` for rows that are changed soon after, or delay the DML step (a timer event before the task).
- `STRUCT` query parameters and the `RANGE` and `INTERVAL` types are not supported as parameters. Pass the value as JSON text (a string parameter) and read it in the SQL with `JSON_VALUE` or `JSON_QUERY`, or pass its parts as typed scalars and build the value in SQL (`STRUCT(@a AS x, @b AS y)`, `RANGE(@from, @to)`).

### Internal API

The connector uses the public Operaton API (`ConnectorProvider`, `JavaDelegate`) and the engine internals below, among them the whitelisted plugin interface `ProcessEnginePlugin`: the plugin base class and the engine configuration (configuration and lookup of the registry), the job executor (lock time warning), and the derivation of the idempotency key of a call inside an engine job (`internal/CallContext`). `CallContextKeyEngineTest` drives the key derivation, and the engine tests (`EmulatorEngineTest`, `CredentialsStartupTest`, `SharedEnginePluginTest`) the others in an embedded engine; the build runs them against every declared Operaton minor:

| Type (`org.operaton.bpm.engine.impl…`) | Used for |
|---|---|
| `cfg.AbstractProcessEnginePlugin`, `cfg.ProcessEngineConfigurationImpl` | `BigqueryPlugin` (base class, `preInit`, `postInit`); the configuration is also read by `LongText` (the JSON serializer check) and `AbstractBigqueryDelegate` (finding the plugin) |
| `cfg.ProcessEnginePlugin`, `cfg.CompositeProcessEnginePlugin` | `BigqueryConnectionRegistry.current()` looks for the `BigqueryPlugin` among the engine's plugins, also inside a composite plugin |
| `jobexecutor.JobExecutor` (`getLockTimeInMillis`) | `BigqueryPlugin` warns at startup when `max-call-duration` is longer than the job lock time |
| `context.Context`, `context.BpmnExecutionContext` | the command and the execution a connector call runs in (`CallContext`); the engine configuration of the current command (`BigqueryConnectionRegistry`, `AbstractBigqueryDelegate`) |
| `interceptor.CommandContext` (`getCurrentJob`, `getDbEntityManager`) | the job the call runs in; the key of the per-run call counter (held in a weak map owned by the connection registry) |
| `persistence.entity.JobEntity` | the job id |
| `persistence.entity.ExecutionEntity` (`getParent`, `getSuperExecution`, `getProcessDefinition`, `getVariableLocal("loopCounter")`) | the structural path of the call |
| `db.entitymanager.DbEntityManager`, `db.entitymanager.cache.DbEntityCache` (`isTransient`) | whether the root process instance was created inside this job |
