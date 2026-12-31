# Airtable connector

Creates, reads, updates, upserts, deletes and lists Airtable records from BPMN service tasks, with a personal access token and rate-limit aware retries.

## When to use

It works through the Connect SPI connector `airtable` or a `JavaDelegate`, covers any table of a base, talks to the Airtable Web API with the JDK HTTP client and has no third-party runtime dependency. Use it when a process keeps or reads business data in an Airtable base: record a registration, look up a row by a key, mark a request as approved, remove a cancelled entry.

Operations (the `operation` parameter):

| Operation | What it does | Airtable resource |
|---|---|---|
| `create` | Creates 1 to 10 records in one request | `POST /v0/{baseId}/{table}` |
| `update` | Updates fields of 1 to 10 records by id; `replace=true` clears the fields that are not given | `PATCH` (or `PUT`) `/v0/{baseId}/{table}` |
| `upsert` | Creates or updates 1 to 10 records matched by 1 to 3 merge fields (the idempotent write) | `PATCH /v0/{baseId}/{table}` with `performUpsert.fieldsToMergeOn` |
| `delete` | Deletes 1 to 10 records by id | `DELETE /v0/{baseId}/{table}?records[]=…` |
| `get` | Reads one record by id | `GET /v0/{baseId}/{table}/{recordId}` |
| `list` | Lists records of a table or view with a formula filter, a field selection and a sort, and follows the paging offset up to `maxRecords` | `GET /v0/{baseId}/{table}?…` |

`table` is a table name (`Attendees`) or a table id (`tblXXXXXXXXXXXXXX`); the base is part of the account configuration, so one account is one base with its token.

**Not transactional, at least once.** An Airtable write is an HTTP call, not part of the engine transaction: when the transaction of the task rolls back afterwards (a later failure in the same transaction, an optimistic-locking conflict, a crash before commit), the records stay created, changed or deleted in Airtable. The engine then retries the job, so every write runs at least once, not exactly once. A repeated `upsert` or `update` converges on the same records; a repeated `create` makes a second record, and a repeated `delete` of records that are already gone fails (Airtable answers a record id it does not know with an error, `NOT_FOUND` in the documented examples). Use `upsert` by merge fields for anything a retry must not duplicate, keep a write task in its own job (`operaton:asyncBefore`), and list the error type in `bpmnErrorCodes` where a delete may run twice. See [Rate limits, retries and idempotency](#rate-limits-retries-and-idempotency).

Not for: bulk loads (more than ten records per request is Airtable's limit; split them, for example with a multi-instance task, or load them outside the process), schema changes (tables, fields, views: the metadata API), attachment uploads, comments, webhooks (Airtable cannot start or correlate a process through this connector), OAuth integrations (only the personal access token) and the legacy API key (retired by Airtable).

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.airtable</groupId>
  <artifactId>airtable-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the Connect plugin and the Airtable plugin (`operaton-engine-plugin-connect` must be on the classpath):

```xml
<property name="processEnginePlugins">
  <list>
    <bean class="org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin"/>
    <bean class="io.github.kthoms.operaton.connector.airtable.AirtablePlugin">
      <property name="accounts">
        <map>
          <entry key="events"><bean class="io.github.kthoms.operaton.connector.airtable.AirtableAccountConfig">
            <property name="accessToken" value="REPLACE-WITH-PERSONAL-ACCESS-TOKEN"/>
            <property name="baseId" value="REPLACE-WITH-BASE-ID"/>
          </bean></entry>
        </map>
      </property>
    </bean>
  </list>
</property>
```

`operaton.cfg.xml` is read by a plain Spring bean factory that never resolves `${...}` placeholders (`BeansConfigurationHelper` uses a bare `DefaultListableBeanFactory`): the `REPLACE-WITH-…` values above are literal placeholders to replace, not environment lookups. To keep the token out of the file, use the Spring Boot starter with the `${...:}` properties under [Configuration](#configuration), or set it from code.

Spring Boot: add the starter instead; it registers the plugin and the delegate bean `airtableDelegate` from the properties under [Configuration](#configuration). The application also needs `operaton-engine-plugin-connect`.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.airtable</groupId>
  <artifactId>airtable-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      airtable:
        accounts:
          events:
            access-token: ${AIRTABLE_ACCESS_TOKEN:}
            base-id: ${AIRTABLE_BASE_ID:}
```

Shared engine / distribution: put the jar into the engine's `lib/`. The plugin's `accounts` is a map of beans, which the `processEnginePlugins` property mechanism of `bpm-platform.xml` cannot set (it converts only primitive properties); register the plugin in a Spring-based engine configuration or from a small subclass that builds its accounts in code.

### Airtable side

1. Create a [personal access token](https://airtable.com/developers/web/guides/personal-access-tokens) with the scopes the process needs (`data.records:read`, `data.records:write`) and give it access to the base. A missing scope or base is answered with HTTP 403 `INVALID_PERMISSIONS_OR_MODEL_NOT_FOUND` (or 404 `NOT_FOUND`).
2. Copy the token into the `access-token` of an account; keep it in a secret store or the environment, never in the model.
3. Copy the base id (`app` followed by 14 letters or digits, the first path segment of the base's URL in the browser) into `base-id`.
4. For `upsert`, the merge fields must identify a record: Airtable fails the request when a value matches more than one record (HTTP 422).

## Usage

A process author reaches only the bases configured as named accounts, with that account's token and its scopes: the model chooses an account by name and a table of its base, never the host, the base or the credentials.

Connector (one connector id, the operation is a parameter):

```xml
<bpmn:serviceTask id="upsertAttendee" name="Upsert attendee by email">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">upsert</operaton:inputParameter>
        <operaton:inputParameter name="table">Attendees</operaton:inputParameter>
        <operaton:inputParameter name="fieldsToMergeOn">Email</operaton:inputParameter>
        <operaton:inputParameter name="fields">
          <operaton:map>
            <operaton:entry key="Email">${email}</operaton:entry>
            <operaton:entry key="Name">${name}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="bpmnErrorCodes">INVALID_VALUE_FOR_COLUMN</operaton:inputParameter>
        <operaton:outputParameter name="attendeeId">${recordId}</operaton:outputParameter>
        <operaton:outputParameter name="attendeeCreated">${created}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>airtable</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

A `list` filters with an [Airtable formula](https://support.airtable.com/docs/formula-field-reference) (`filterByFormula`) and/or with `match`, a map of field names to values that the connector turns into equality conditions with quoted literals. Text is written in double quotes with a `"` escaped as `\"`, the escape the [formula field reference](https://support.airtable.com/docs/formula-field-reference) documents; it documents none for a backslash or a line break, so `match` text containing a backslash or a control character fails the call, and so does empty or blank text (it would match every record whose field is empty: write `{Field}=BLANK()` in `filterByFormula` if that is meant). Numbers are written as plain decimals (`10000000000`, never `1.0E10`). Use `match` for values that come from process data: an expression inside a formula (`{Email}="${email}"`) is pasted in unescaped, so a value containing `"` breaks the formula or changes the filter.

```xml
<operaton:inputParameter name="operation">list</operaton:inputParameter>
<operaton:inputParameter name="table">Sessions</operaton:inputParameter>
<operaton:inputParameter name="match">
  <operaton:map>
    <operaton:entry key="Name">${session}</operaton:entry>
  </operaton:map>
</operaton:inputParameter>
<operaton:inputParameter name="fields">Name,Capacity</operaton:inputParameter>
<operaton:inputParameter name="maxRecords">1</operaton:inputParameter>
<operaton:outputParameter name="sessionId">${recordCount &gt; 0 ? records[0].id : null}</operaton:outputParameter>
```

Delegate (same parameters from the task's input parameters or local variables; results become variables `<resultPrefix><Name>`, default prefix `airtable`):

```xml
<bpmn:serviceTask id="readSession" operaton:delegateExpression="${airtableDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="operation">get</operaton:inputParameter>
      <operaton:inputParameter name="table">Sessions</operaton:inputParameter>
      <operaton:inputParameter name="recordId">${sessionId}</operaton:inputParameter>
      <operaton:inputParameter name="resultPrefix">session</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The plain class name works too (`operaton:class="io.github.kthoms.operaton.connector.airtable.delegate.AirtableDelegate"`): the delegate then finds the accounts through the engine that runs it. The connector is strict, a parameter the operation does not know fails the task; the delegate reads all local variables and ignores those that are not parameters, except names that look like credentials or endpoints (`url`, `password`, `token`, `secret`, `headers`, `authorization`, …): a local variable with such a name fails the call, even when it is not meant as a parameter. Give the delegate its parameters as input parameters: without any, the task's local variables are the process variables of its scope, and all of them are read. Credentials and endpoints are never call parameters: on both paths, `accessToken`, `token`, `baseUrl`, `baseId`, `personal_access_token` and similar names fail the call.

### Parameters

Common: `operation` (required), `account` (name of the configured account; default account when absent), `bpmnErrorCodes` (Airtable error types that become BPMN errors, see [Errors](#errors)). Delegate only: `resultPrefix` (text, default `airtable`; the prefix of the result variables). The connector rejects `resultPrefix` as an unknown parameter.

Table, view and field names are 1 to 255 characters without control characters; record ids are `rec` followed by 14 letters or digits. Field values: texts, numbers, booleans, `null` (clears the field), lists (linked records as a list of record ids, multiple selects) and maps (for example a collaborator); a `Date`, `Instant`, `OffsetDateTime` or `ZonedDateTime` is written as an ISO-8601 UTC date-time, a `LocalDate` as an ISO-8601 date; any other value type fails the call.

| Operation | Parameters |
|---|---|
| `create` | `table`; `fields` (one record: map or JSON object text of field names to values) or `records` (list of such maps, or JSON array text; at most 10); `typecast` (`true` lets Airtable convert text values to the field's type, for example create a select option; default `false`) |
| `update` | `table`; `recordId` with `fields`, or `records` (list of `{id, fields}`, at most 10); `typecast`; `replace` (`true` sends `PUT`: fields that are not given are cleared; default `false`, `PATCH`) |
| `upsert` | `table`; `fieldsToMergeOn` (1 to 3 field names: list, JSON array text or comma-separated; a name that contains a comma must be given as a list or JSON array, plain text is split at commas); `fields` or `records` (list of field maps, at most 10; each needs a value for every merge field); `typecast` |
| `delete` | `table`; `recordId` or `recordIds` (list, JSON array text or comma-separated; at most 10, no duplicates) |
| `get` | `table`, `recordId` |
| `list` | `table`; `view` (name or id: only its records, in its order); `filterByFormula`; `match` (map of field name to text, number or boolean; ANDed with each other and with `filterByFormula`; text must not be empty or blank or contain a backslash or a control character); `fields` (the fields to return; default all; list, JSON array text or comma-separated: a name with a comma needs a list or JSON array); `sortField` with `sortDirection` (`asc` default, `desc`); `maxRecords` (1 to `max-list-records`, default 100) |
| `resultPrefix` (delegate only) | text, default `airtable`: results become variables `<resultPrefix><Name>` (`airtableRecordId`, `airtableRecordsJson`); not accepted by the connector, which fails the call on it as an unknown parameter |

### Results

All operations return `ok` (`true`), `operation` and `status` (the HTTP status of the last call).

| Operation | Result keys |
|---|---|
| `create`, `update`, `delete` | `recordId` (only when exactly one record was written, else `null`), `recordIds` (list), `recordIdsJson`, `recordCount` |
| `upsert` | as above, plus `created` (`true`/`false` when exactly one record was written, else `null`), `createdRecordIds`, `createdRecordIdsJson`, `updatedRecordIds`, `updatedRecordIdsJson` (Airtable's `createdRecords`/`updatedRecords` of the last attempt) |
| `get` | `recordId`, `createdTime`, `fields` (map), `fieldsJson` |
| `list` | `records` (list of maps `{id, createdTime, fields}`), `recordsJson`, `recordCount`, `truncated` (`true` when more records existed than `maxRecords`) |

The connector does not store lists and maps as process variables: an untyped `Map` or `List` would be stored Java-serialized, a binary value that REST clients, Cockpit and variable queries cannot read. Map `fieldsJson` / `recordsJson` / `recordIdsJson` (text) instead, or pick single values in the output mapping (`${fields.Capacity}`, `${records[0].id}`). The delegate stores only the scalar and `…Json` results; the connector returns the lists and maps as result parameters too, which an output mapping may pick from but must not store whole.

**A write whose answer cannot be read.** When Airtable confirmed a write with a 2xx but the answer is not in the documented shape, the change has happened and a retry would repeat it. The call then succeeds: it logs a warning and the result keys (`recordId`, `recordIds`, `recordCount`, …) are `null`. Model a following step that needs the id defensively, or read the record back with `list` and `match`.

**Results longer than the string variable limit.** The engine stores a string variable in a column of limited width: `VARCHAR(4000)` on most databases, but `NVARCHAR2(2000)` on Oracle; a longer string fails the task when the transaction ends. A `list` result easily exceeds that. The account property `string-variable-limit` (default 2000, the safe value for every database; 1 to 4000, anything else stops the start) tells the delegate where its conversion to a JSON object value begins. Users of a database other than Oracle may raise it to 4000. Set up Spin JSON in the engine (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`) and:

- connector: map JSON results through Spin, `${S(recordsJson)}` / `${S(fieldsJson)}`: a JSON variable without a length limit; or narrow the result (fewer `fields`, a smaller `maxRecords`) so that `${recordsJson}` stays below the limit of your database;
- delegate: nothing to map; every result text longer than the account's `string-variable-limit` is stored as a JSON object value (a byte array instead of the string column) that reads back as the same `String`. Without a JSON serializer in the engine such a result fails the task with an explanation instead. A write (`create`, `update`, `upsert`, `delete`) echoes up to ten record ids, 201 characters of JSON: with a `string-variable-limit` below 201, a write is refused before the call unless the engine has Spin JSON (a failure after Airtable applied the change would make every retry write again). Reads are unaffected.

### Errors

Every failure reaches the engine as an exception, so the task fails, retries with the engine's retry settings and then shows an incident. Airtable answers errors with `{"error": {"type": …, "message": …}}` or `{"error": "NOT_FOUND"}` ([errors](https://airtable.com/developers/web/api/errors)); the exception message names the call, the HTTP status and the error type, for example `Airtable create in the given table (account 'events') failed with HTTP 422 (INVALID_VALUE_FOR_COLUMN)`. Airtable's message text is never part of an exception message (it quotes field values, and incident messages are stored in the engine database); `AirtableApiException.getDetail()` carries it for code that catches the exception. Parameter values, table names and the access token never appear in messages or logs (a table id `tbl…` does).

`bpmnErrorCodes` (list, JSON array or comma-separated) turns the listed Airtable error types into BPMN errors with the same error code, for a boundary error event to catch: for example `INVALID_VALUE_FOR_COLUMN`, `UNKNOWN_FIELD_NAME`, `INVALID_MULTIPLE_CHOICE_OPTIONS` (HTTP 422) or `NOT_FOUND` (404). An answer without an error type is addressed as `HTTP_<status>` (for example `HTTP_413`). It is opt-in per task because a BPMN error without a catching boundary event ends the execution silently. Failures about the credentials, the permissions, the rate limit or Airtable itself (HTTP 401, 403, 429 and 5xx, and the types `AUTHENTICATION_REQUIRED`, `INVALID_API_KEY`, `INVALID_PERMISSIONS`, `INVALID_PERMISSIONS_OR_MODEL_NOT_FOUND`, `NOT_AUTHORIZED`, `RATE_LIMIT_REACHED`, `RETRIABLE_ERROR`, `SERVER_ERROR`) never become BPMN errors: they are refused in the list and stay incidents.

### Rate limits, retries and idempotency

Airtable allows five requests per second per base and 50 per second per token; an exceeded limit is answered with HTTP 429, and Airtable then rejects further requests for 30 seconds ([rate limits](https://airtable.com/developers/web/api/rate-limits)). HTTP 429 is retried for every operation (Airtable rejected the request, nothing was changed): the wait is the `Retry-After` header when present, else `rate-limit-penalty` (default 30 s). A wait longer than `max-retry-wait` (default 30 s) fails the call at once, and so does a 429 that persists after `max-retries` retries: the task then fails with `Airtable … failed with HTTP 429 (RATE_LIMIT_REACHED)`, the engine retries the job later according to the task's retry settings (`operaton:failedJobRetryTimeCycle`), and an incident shows when they are used up. Lower `max-retry-wait` below `rate-limit-penalty` to never hold a job executor thread for the penalty and leave the wait to the engine's job retry. HTTP 500, 502, 503 and 504 are retried with `retry-delay` doubled per retry plus up to 25 % jitter for `get`, `list`, `update` and `upsert`, and for `create` and `delete` only with `retry-unsafe-operations` (Airtable may have applied the change before the answer failed). Other answers (401, 403, 404, 422, …) are never retried.

**Time budget.** The calls run inside the engine transaction of the service task, on a job executor thread when the task is asynchronous. A job that is still running when its lock expires (Operaton's default `lockTimeInMillis` is 300000, five minutes) is acquired and executed a second time, which can repeat a `create`. `max-call-duration` (default 240 s) bounds one operation: at startup the worst case of one request, `(1 + max-retries) × request-timeout + max-retries × max-retry-wait` (with the defaults 3 × 20 s + 2 × 30 s = 120 s), must be below it, and a `list` over several pages fails once it would run past it. `max-call-duration` may not exceed `job-lock-time` (default 5 minutes, the default of the engine's job executor): the start fails otherwise. Set `job-lock-time` to the `lockTimeInMillis` of your engine's job executor when you changed it, and only then raise `max-call-duration`. The budget is per operation, not per job: several Airtable tasks in one transaction add up and can still outlast the lock. Separate such tasks with `operaton:asyncBefore`/`asyncAfter` so each runs in its own job.

The engine retries a failed task as a whole. `upsert` by merge fields is the write that is safe to repeat: prefer it over `create` for anything a retry must not duplicate (the example keys the attendee by the email address). A list's paging offset expires after a while (HTTP 422 `LIST_RECORDS_ITERATOR_NOT_AVAILABLE`, which fails the call).

## Configuration

Spring Boot properties under `operaton.extensions.connector.airtable.` (the setters of `AirtableAccountConfig` and `AirtablePlugin` for a plain engine; Java names are camel case). `access-token` is a secret: read from configuration only, never from process variables, never logged, not part of `toString()`.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switches the starter off |
| `default-account` | | Account used when a call names none; optional with exactly one account |
| `accounts.<name>.access-token` | | The personal access token; required; secret |
| `accounts.<name>.base-id` | | The base the account works on, `app` followed by 14 letters or digits; required |
| `accounts.<name>.base-url` | `https://api.airtable.com` | API host. Must be `https` (`http` only for `localhost`, `127.0.0.1`, `[::1]`), without query or user info |
| `accounts.<name>.connect-timeout` | `10s` | Connect timeout |
| `accounts.<name>.request-timeout` | `20s` | Timeout per request, covering the whole exchange (headers and body) |
| `accounts.<name>.max-retries` | `2` | Retries of a retryable answer, 0 to 10 |
| `accounts.<name>.retry-delay` | `500ms` | First backoff after a server error, doubles per retry |
| `accounts.<name>.rate-limit-penalty` | `30s` | Wait after an HTTP 429 without `Retry-After` (Airtable's documented 30 seconds) |
| `accounts.<name>.max-retry-wait` | `30s` | Longest single wait; a longer one fails the call at once and leaves the retry to the engine |
| `accounts.<name>.max-call-duration` | `240s` | Longest one operation may take; must exceed the worst case of one request and not exceed `job-lock-time` (see [Rate limits, retries and idempotency](#rate-limits-retries-and-idempotency)) |
| `accounts.<name>.job-lock-time` | `5m` | The `lockTimeInMillis` of the engine's job executor (Operaton default 300000 ms); the upper bound of `max-call-duration`, at most 7 days |
| `accounts.<name>.retry-unsafe-operations` | `false` | Also retry `create` and `delete` after a server error |
| `accounts.<name>.max-list-records` | `1000` | Upper bound of a list's `maxRecords`; 1 to 100000 |
| `accounts.<name>.max-result-bytes` | `8388608` (8 MiB) | Most bytes of Airtable answers one operation reads, in bytes: each answer, and all pages of a `list` together; more fails the call (narrow the list or raise it). 65536 to 268435456; one answer is never read beyond 32 MiB |
| `accounts.<name>.string-variable-limit` | `2000` | Longest text the delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it. A value below 201 makes writes need Spin JSON. See [Results](#results) |

Everything is validated at startup, including the time budget: an invalid configuration stops the engine. No network call is made before the first operation. A personal access token is valid until it is revoked, so there is no token cache and no renewal; a rotated token is configuration and needs a restart. Redirects are not followed.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

Airtable: Web API `v0`, the version the connector's paths name.

## Example

[`example/`](example/): an event registration process finds the session in an Airtable base, upserts the attendee by the email address and confirms the registration, tested end to end against a WireMock container standing in for Airtable.

## Development

```bash
cd connectors/airtable   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B verify -Doperaton.version=2.0.0   # another pinned minor, see compatibility/
./mvnw -B -pl airtable-connector -am verify -Doperaton.version=2.0.0   # one pinned minor
```

Tests: unit tests of the JSON reader (numbers without loss, escapes, depth limit, malformed input), the call parameters and the refused credential-like names, the startup validation including the base id and the time budget, and every operation against WireMock on a dynamic port with answers in the shapes of the Airtable documentation (request method, path, query, headers and body; batches of ten and the refused eleventh record; `performUpsert` with created and updated records; offset paging, `maxRecords` and `truncated`; the escaped `match` formula and the refused empty, backslash and control-character values; the URL length limit; `max-result-bytes` per answer and over all pages, at the exact boundary; 422 validation errors, the `{"error":"NOT_FOUND"}` form, 401, 403, 413, answers that are not JSON), the retry policy (429 waiting exactly the 30 second penalty, `Retry-After`, a penalty one second over `max-retry-wait`, persistent 429, which operations retry after 5xx, the backoff, `max-call-duration` across retries, an interrupt during the wait), a confirmed write whose answer cannot be read, the error mapping and `bpmnErrorCodes`; engine tests with an embedded engine (H2, Spin JSON) that run the connector and the delegate from BPMN, including a BPMN error caught by a boundary event, a rate limit retried inside the task and one above `max-retry-wait` failing the task, a second account's token, and list results over the string-variable-limit (2000 by default, a raised limit of 4000) stored and read back; the starter's auto-configuration test; and the example's end-to-end IT with PostgreSQL and a WireMock container via Testcontainers. There is no Airtable emulator, so no test talks to a real base.

### Design decisions and guesses

- **One connector id, `operation` parameter, named accounts**, as in the other SaaS connectors of this repository. One account is one base and its token (`accounts.<name>.base-id`), so the base never comes from process data; the table comes from the call.
- **Plain REST with the JDK HTTP client and a small JSON reader/writer** (copied from the HubSpot connector of this repository, which copied it from the Salesforce connector), not Jackson and not an Airtable SDK: six resources with simple JSON, no runtime dependency that could clash with the Jackson version of the engine's host application.
- **One request per call, at most ten records** (Airtable's batch limit; a batch is applied as a whole). More records are refused instead of being split into several requests, because a split batch could fail half-way and a retry of the task would repeat the written half. Split larger sets with a multi-instance task.
- **Upsert** uses `PATCH` with `performUpsert.fieldsToMergeOn`, Airtable's documented upsert, and is retried after 5xx because repeating it cannot duplicate a record. `created` comes from Airtable's `createdRecords` (guess: present in every upsert answer, as in the API reference; not verified against a real base). An answer without it leaves the results `null` (see "A write whose answer cannot be read").
- **Rate limits:** HTTP 429 waits `Retry-After` when Airtable sends one, else the documented 30 second penalty (`rate-limit-penalty`); the default `max-retry-wait` of 30 s waits for it inside the task, which keeps the worst case of one request at 120 s, half of `max-call-duration`. Guess: Airtable's documentation mentions `Retry-After` only for 503, not for 429, so the penalty usually decides.
- **`match`** builds equality conditions from process values: text in double quotes with `\"` for a quote (the only escape the formula field reference documents), booleans as `TRUE()`/`FALSE()`, numbers as plain decimals. Text with a backslash or a control character is refused instead of escaped in an undocumented way, and empty or blank text is refused because `{Field}=""` matches every record with an empty field (both decided in the security review of the first version, which escaped `\\`, `\n`, `\r` and `\t` and accepted empty text). Field names containing `}` are refused (the formula syntax cannot quote them). `filterByFormula` is passed as given: it belongs to the model, not to process data.
- **`list`** asks for pages of up to 100 records (Airtable's maximum) and never more than what is left of `maxRecords`; Airtable's own `maxRecords` query parameter is not used, so `truncated` can tell whether more records existed. A request URL of 16000 characters or more (Airtable's limit) is refused before the call. An empty page with an offset fails instead of looping. All pages are kept until the end and stored as one result, so their answers together may not exceed `max-result-bytes` (default 8 MiB; added after the security review, before which only each page was capped, at 32 MiB).
- **Delete** sends the ids as `records[]` query parameters, as documented, and is not retried after 5xx by default (Airtable may have deleted the records before the answer failed).
- **Errors:** exception messages carry the error type only; BPMN errors only for types the model lists, with the type as BPMN error code (`HTTP_<status>` when there is none); credentials, permission, rate-limit and server failures are never BPMN errors.
- **Time budget:** defaults (20 s request timeout, 2 retries, 30 s longest wait) chosen so the worst case of one request (120 s) stays below `max-call-duration` 240 s and that below Operaton's default job lock time of 300 s.
- **JSON writing** refuses values nested deeper than 64 levels, like the reader, so a map or list that contains itself fails with a message instead of a `StackOverflowError`.
- **Long results:** the delegate's values pass through `delegate/LongText.java` (ported from CIB seven's `AgentResponseImpl`; copied from the AI LLM connector of this repository via the HubSpot connector, see `NOTICE`).
- **Title:** "Airtable connector", following the other connectors' titles ("HubSpot connector").

### Sources

Endpoints, limits and the error format follow the Airtable Web API documentation: [introduction](https://airtable.com/developers/web/api/introduction), [create records](https://airtable.com/developers/web/api/create-records), [update multiple records](https://airtable.com/developers/web/api/update-multiple-records) (including `performUpsert`), [delete multiple records](https://airtable.com/developers/web/api/delete-multiple-records), [get record](https://airtable.com/developers/web/api/get-record), [list records](https://airtable.com/developers/web/api/list-records) (paging, `filterByFormula`, the URL length limit), [rate limits](https://airtable.com/developers/web/api/rate-limits), [errors](https://airtable.com/developers/web/api/errors) and [personal access tokens](https://airtable.com/developers/web/guides/personal-access-tokens). `delegate/LongText.java` is ported code (CIB seven, Apache-2.0, via the connectors of this repository; see `NOTICE`); nothing else is. The n8n Airtable node was an idea source for the operation set only; no code was taken from it.
