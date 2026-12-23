# BigQuery connector

Runs parameterised Google BigQuery queries, streams rows into tables and starts load jobs from Cloud Storage from BPMN processes. Every call is capped (rows, result bytes, bytes billed, time) and every write is idempotent, so an engine job retry does not repeat it. For process authors who report from, or write back to, a data warehouse.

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

**Shared engine / distribution**: not supported. The connections are configured in the plugin bean and the connector needs the plugin of the engine it runs in; put the jars into the application, not into a shared `lib/` folder.

## Usage

All three are connectors: `<operaton:connectorId>` and input and output parameters, as in [`example/`](example/src/main/resources/bpmn/month-end-report.bpmn). A parameter marked * is required. A parameter the operation does not know fails the call (a typo is not ignored).

| Connector id | Parameters | Response parameters |
|---|---|---|
| `bigquery-query` | `queryName` or `query` (exactly one), `parameters` (map), `maxRows`, `truncate`, `timeout`, `maximumBytesBilled`, `connection`, `idempotencyKey` | `rowsJson`, `rows`, `rowCount`, `truncated`, `totalRows`, `jobId`, `jobReused`, `location`, `statementType`, `bytesProcessed`, `bytesBilled`, `cacheHit`, `numDmlAffectedRows` |
| `bigquery-insert` | `dataset`*, `table`*, `rows`* (list of maps, a map, or JSON text), `connection`, `idempotencyKey` | `insertedRows`, `insertIdPrefix`, `dataset`, `table` |
| `bigquery-load` | `dataset`*, `table`*, `sourceUris`* (`gs://bucket/path`, one or a list; one `*` wildcard per URI), `format` (`NEWLINE_DELIMITED_JSON` default, `CSV`, `AVRO`, `PARQUET`, `ORC`), `writeDisposition` (`WRITE_APPEND` default, `WRITE_TRUNCATE`, `WRITE_EMPTY`), `createDisposition` (`CREATE_NEVER` default, `CREATE_IF_NEEDED`), `autodetect`, `skipLeadingRows` (CSV), `maxBadRecords`, `timeout`, `connection`, `idempotencyKey` | `jobId`, `jobReused`, `location`, `dataset`, `table`, `outputRows`, `outputBytes`, `inputBytes`, `badRecords` |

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

The delegates (`bigqueryQueryDelegate`, `bigqueryInsertDelegate`, `bigqueryLoadDelegate`, Spring Boot starter) read the same parameters from the local variables of the scope and write the response as variables named `<resultPrefix><Name>`, for example `bigqueryRowsJson` (`resultPrefix` defaults to `bigquery`):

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

`rowsJson` is the JSON text of the rows (a list of objects in column order) and the variable to store: whole numbers are JSON numbers, floating point numbers too, `NUMERIC`/`BIGNUMERIC` are text (exact), timestamps ISO-8601 text in UTC, `BYTES` Base64, records objects, repeated fields arrays. `rows` is the same as a Java list; it is a `Serializable` list of maps, so map it to a variable only if you want that. More rows than `maxRows` (default `default-row-limit`, at most `max-row-limit`) **fail the call** unless `truncate=true`, which keeps the first `maxRows` and sets `truncated=true`; JSON longer than `max-result-bytes` fails it too. Nothing is cut silently.

`bytesProcessed`, `bytesBilled`, `cacheHit`, `statementType`, `numDmlAffectedRows` (and `outputRows`, ... of a load) are read from the job's statistics **after** the effect is confirmed. If they cannot be read the step still succeeds, a warning is logged and those variables stay **unset**: test with `execution.hasVariable('bytesBilled')`, do not assume them.

### Cost, time and size caps

- `maximumBytesBilled`: BigQuery refuses a query that would bill more (without running it). The connection's `maximum-bytes-billed` (default 1 GiB) is a ceiling; a call may only lower it.
- `timeout`: how long the job may run (ISO-8601, default `job-timeout`, at most `max-call-duration`). It is sent as the job's own timeout, and the connector cancels a job that is still running when it passes.
- `max-call-duration`: the upper bound of the whole call, with every retry and every wait in between.
- `max-insert-rows` and `max-insert-bytes` cap one insert.

### Idempotency and job retries

An engine job that fails after BigQuery did the work is retried, so every write has a **key**. The key is `idempotencyKey` if you give one, otherwise it is derived from the process instance, the job and the activity (the same on every retry of the same job). A write that runs outside a job and has no `idempotencyKey` **fails before anything is sent**: put `operaton:asyncBefore="true"` on the service task, or set the key.

- **Load and query jobs** get the id `operaton-<l|q>-<hash of the key>-<n>`. A retry sends the same id; BigQuery answers 409, the connector fetches that job and **reuses it** (`jobReused=true`) instead of starting a second one. If the earlier job ended with an error, the next id of the key is used (`-1`, `-2`, up to 10).
- **Streaming inserts** carry the insert ids `<hash of the key>-<row index>`. BigQuery drops duplicates of an insert id on a best-effort basis (about one minute), so a retry within that window is not written twice; a retry after it can be. If duplicates are unacceptable, load with `bigquery-load` or deduplicate in SQL.
- A **query that is a DML statement** (`INSERT`, `UPDATE`, `MERGE`, `DELETE`) is idempotent only through its job id, the same way, and only when the call has a key. A SELECT without a key gets a random job id.

### Errors

Every failure throws an exception with the operation, the job id and BigQuery's `reason` and `location` (a `BigqueryJobException` for a job BigQuery ran and rejected, a `BigqueryConnectorException` for the rest); the engine job fails and, when retries run out, raises an incident. Rows that BigQuery rejects in an insert fail the whole call, naming each row (`skipInvalidRows` is off). Credentials, key material and tokens are never part of a message.

### Credentials and connections

Credentials come from a service account file (`credentials-file`), its content (`credentials-json`, for a secret), or, when neither is set, from Application Default Credentials (workload identity, `GOOGLE_APPLICATION_CREDENTIALS`). The endpoint is fixed in the configuration; **no host or URL comes from a process variable**, so a process cannot redirect a call (SSRF). Name a connection with the `connection` parameter, or leave it out for the default.

## Configuration

Properties of the Spring Boot starter under `operaton.extensions.connector.bigquery`; `BigqueryPlugin` and `BigqueryConnectionConfig` take the same names as bean properties. The configuration is validated at startup and an invalid one stops the application, naming the connection and the property.

| Property | Default | Meaning |
|---|---|---|
| `enabled` (starter) | `true` | Switches the auto-configuration off |
| `default-connection` | the only connection | Connection used when a call names none |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable, 1 to 4000 (2000 is the Oracle column width). Longer text is stored as a JSON object value, which needs Spin JSON; without it the call fails (operations that change data are refused **before** the call) |
| `connections.<name>.project-id` | required | Google Cloud project that runs and bills the jobs |
| `connections.<name>.location` | BigQuery's choice | Location of jobs (`EU`, `europe-west3`); set it when your datasets are not in the US |
| `connections.<name>.endpoint` | `https://bigquery.googleapis.com` | Service endpoint; set for an emulator. `http://` is accepted only for a loopback host unless `allow-insecure-http` |
| `connections.<name>.credentials-file` | none | Path of a service account key file |
| `connections.<name>.credentials-json` | none | Content of a service account key (a secret) |
| `connections.<name>.anonymous` | `false` | No credentials; only with an `endpoint` (an emulator) |
| `connections.<name>.default-dataset` | none | Dataset for unqualified table names in queries |
| `connections.<name>.queries.<id>` | none | Named SQL queries a process may run with `queryName` |
| `connections.<name>.allow-inline-queries` | `false` | Whether a call may give SQL text with `query` |
| `connections.<name>.allowed-datasets` | all | If set, inserts and loads may only target these datasets |
| `connections.<name>.maximum-bytes-billed` | `1073741824` | Cost ceiling of a query in bytes billed; a call may lower it |
| `connections.<name>.default-row-limit` | `1000` | Rows a query returns without `maxRows` (1 to 1000000) |
| `connections.<name>.max-row-limit` | `100000` | Highest `maxRows` (at least `default-row-limit`, at most 1000000) |
| `connections.<name>.max-result-bytes` | `1048576` | Cap of the JSON text of a result (1 to 67108864) |
| `connections.<name>.max-insert-rows` | `1000` | Rows of one insert (1 to 10000) |
| `connections.<name>.max-insert-bytes` | `1048576` | Cap of the JSON of the rows of one insert (1 to 67108864) |
| `connections.<name>.job-timeout` | `60s` | Default time a job may run |
| `connections.<name>.max-call-duration` | `120s` | Upper bound of one whole call (at least `job-timeout`) |
| `connections.<name>.connect-timeout` | `10s` | HTTP connect timeout |
| `connections.<name>.read-timeout` | `60s` | HTTP read timeout of one request |
| `connections.<name>.max-retries` | `3` | Repetitions of a request that failed with a connection error, 408, 429 or 5xx (0 to 10) |
| `connections.<name>.retry-delay` | `500ms` | Base of the exponential backoff between repetitions |
| `connections.<name>.allow-insecure-http` | `false` | Allows `http://` to a host that is not loopback (credentials travel in clear text; a warning is logged) |

`credentials-file`, `credentials-json` and `anonymous` are mutually exclusive. Retried requests are safe to repeat (jobs have a fixed id, streamed rows have insert ids). The Google client does not read `Retry-After`; the backoff above applies.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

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

- This is a connector, not an engine plugin: it uses only public Operaton API (`ConnectorProvider`, `JavaDelegate`, the plugin hook for configuration). The delegates and connectors find their connections through the plugin registered in the running engine.
- Queries are named in the configuration and inline SQL is off by default. The brief said "parameterised query, named parameters only"; whether SQL may come from a variable was undecided, so the safe default is "no".
- The connector retries requests itself instead of using the client library's retry (which did not retry job creation in our fixtures), under one deadline (`max-call-duration`); it polls job state on its own and cancels on timeout.
- Result rows are read with `jobs.getQueryResults` page by page (at most 10000 rows per request, a 16 MiB cap per response) instead of the client's `TableResult`, which needs the job's destination table.
- `rows` of a query result is also returned as a list; storing `rowsJson` is the recommended way.
- Decimals are checked against BigQuery's range (76 integer, 38 fractional digits) before they are expanded or converted, so a value such as `1e500000000` is refused instead of computed.
- `CallContext` (idempotency key derivation) is copied from the [Stripe connector](../stripe/) and `LongText` from the [GCS connector](../gcs/), both in this repository (see `NOTICE`).
- No data is changed by the connector outside the calls: it never creates datasets or tables, and `insert` with `skipInvalidRows` and `ignoreUnknownValues` off fails on any row BigQuery rejects.

Known limits: streaming inserts into a table that BigQuery created moments ago can fail with `notFound` for a short time (retry the job); rows streamed into a table are not available for `UPDATE` or `DELETE` for about 30 minutes (a BigQuery restriction); `STRUCT` query parameters and `RANGE`/`INTERVAL` types are not supported as parameters.
