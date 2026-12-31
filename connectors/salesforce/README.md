# Salesforce connector

Creates, updates, upserts, reads, queries and deletes Salesforce records from BPMN service tasks, authenticating with OAuth 2.0 client credentials or the JWT bearer flow. It works through the Connect SPI connector `salesforce` or a `JavaDelegate`, talks to the Salesforce REST API with the JDK HTTP client and has no third-party runtime dependency.

## When to use

Use it when a process reads or writes CRM data in Salesforce: record a lead from a web form, look up the account of a customer, create an opportunity after a qualification step, close a case when the process ends.

Operations (the `operation` parameter):

| Operation | What it does | REST resource |
|---|---|---|
| `create` | Creates a record | `POST /sobjects/{sObject}/` |
| `update` | Updates fields of a record by id | `PATCH /sobjects/{sObject}/{id}` |
| `upsert` | Creates or updates a record by an external id field (the idempotent write) | `PATCH /sobjects/{sObject}/{field}/{value}` |
| `get` | Reads a record by id or external id, optionally only some fields | `GET /sobjects/{sObject}/{id}?fields=…` |
| `query` | Runs a SOQL query with bound values and follows `nextRecordsUrl` | `GET /query?q=…` |
| `delete` | Deletes a record by id | `DELETE /sobjects/{sObject}/{id}` |

Not for: bulk loads (thousands of records per task: use Bulk API 2.0 outside the process), SOSL search, Apex REST endpoints, metadata changes, lead conversion (`convertLead` is a SOAP call), files and attachments, platform events or Change Data Capture (Salesforce cannot start or correlate a process through this connector), and the username-password or web-server OAuth flows (only the two server-to-server flows).

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.salesforce</groupId>
  <artifactId>salesforce-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the Connect plugin and the Salesforce plugin (`operaton-engine-plugin-connect` must be on the classpath):

```xml
<property name="processEnginePlugins">
  <list>
    <bean class="org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin"/>
    <bean class="io.github.kthoms.operaton.connector.salesforce.SalesforcePlugin">
      <property name="orgs">
        <map>
          <entry key="crm"><bean class="io.github.kthoms.operaton.connector.salesforce.SalesforceOrgConfig">
            <property name="authFlow" value="client-credentials"/>
            <property name="loginUrl" value="https://acme.my.salesforce.com"/>
            <property name="clientId" value="REPLACE-WITH-CLIENT-ID"/>
            <property name="clientSecret" value="REPLACE-WITH-CLIENT-SECRET"/>
          </bean></entry>
        </map>
      </property>
    </bean>
  </list>
</property>
```

`operaton.cfg.xml` is read by a plain Spring bean factory that never resolves `${...}` placeholders (`BeansConfigurationHelper` uses a bare `DefaultListableBeanFactory`): the `REPLACE-WITH-...` values above are literal placeholders to replace with the connected app's consumer key and secret, not environment lookups. To keep the secret out of the file, use the Spring Boot starter with the `${...:}` properties under [Configuration](#configuration), or set it from code.
Spring Boot: add the starter instead; it registers the plugin and the delegate bean `salesforceDelegate` from the properties under [Configuration](#configuration). The application also needs `operaton-engine-plugin-connect`.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.salesforce</groupId>
  <artifactId>salesforce-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Shared engine / distribution: put the jar into the engine's `lib/`. The plugin's `orgs` is a map of beans, which the `processEnginePlugins` property mechanism of `bpm-platform.xml` cannot set (it converts only primitive properties); register the plugin in a Spring-based engine configuration or from a small subclass that builds its orgs in code.

### Salesforce side

1. Create an external client app (or connected app) with OAuth enabled and the scope `api`.
2. Client credentials flow: enable the client credentials flow and set the run-as user (the user whose permissions the calls get); use the org's My Domain URL as `login-url` (the flow does not work with `login.salesforce.com`). See [OAuth 2.0 Client Credentials Flow for Server-to-Server Integration](https://help.salesforce.com/s/articleView?id=sf.remoteaccess_oauth_client_credentials_flow.htm).
3. JWT bearer flow: upload the certificate of your RSA key pair to the app, pre-authorize the integration user (admin-approved users, permission set or profile), and give the private key as an unencrypted PKCS#8 PEM (`openssl pkcs8 -topk8 -nocrypt -in key.pem -out key-pkcs8.pem`). `login-url` is `https://login.salesforce.com`, `https://test.salesforce.com` (sandbox) or the My Domain URL. The JWT's `aud` is the authorization server, not the My Domain URL: `https://login.salesforce.com`, or `https://test.salesforce.com` when `login-url` is a sandbox host (`test.salesforce.com`, `*.sandbox.my.salesforce.com`); set `audience` for anything else (an Experience Cloud site URL). See [OAuth 2.0 JWT Bearer Flow for Server-to-Server Integration](https://help.salesforce.com/s/articleView?id=sf.remoteaccess_oauth_jwt_flow.htm).
4. For `upsert`, the field named in `externalIdField` must be an External ID field (or `Id`, or an `idLookup` field) of the object.

## Usage

Connector (one connector id, the operation is a parameter):

```xml
<bpmn:serviceTask id="upsertLead" name="Record lead in Salesforce">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">upsert</operaton:inputParameter>
        <operaton:inputParameter name="sObject">Lead</operaton:inputParameter>
        <operaton:inputParameter name="externalIdField">Web_Form_Id__c</operaton:inputParameter>
        <operaton:inputParameter name="externalId">${formId}</operaton:inputParameter>
        <operaton:inputParameter name="record">
          <operaton:map>
            <operaton:entry key="LastName">${lastName}</operaton:entry>
            <operaton:entry key="Company">${company}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="bpmnErrorCodes">DUPLICATES_DETECTED</operaton:inputParameter>
        <operaton:outputParameter name="leadId">${id}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>salesforce</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

A query binds process values into placeholders; it never pastes them into the SOQL text:

```xml
<operaton:inputParameter name="operation">query</operaton:inputParameter>
<operaton:inputParameter name="soql">SELECT Id, Name FROM Account WHERE Customer_Number__c = :customerNumber AND Type IN :types</operaton:inputParameter>
<operaton:inputParameter name="parameters">
  <operaton:map>
    <operaton:entry key="customerNumber">${customerNumber}</operaton:entry>
    <operaton:entry key="types">
      <operaton:list><operaton:value>Customer - Direct</operaton:value><operaton:value>Customer - Channel</operaton:value></operaton:list>
    </operaton:entry>
  </operaton:map>
</operaton:inputParameter>
<operaton:outputParameter name="accountsJson">${S(recordsJson)}</operaton:outputParameter>
```

`${S(recordsJson)}` stores the result as a Spin JSON variable (Spin: `operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`), which has no length limit. A plain `${recordsJson}` becomes a string variable, and the engine stores strings in a column of 4000 characters (2000 on Oracle): a longer result (with the default `maxRecords` of 2000 that is routine) fails the task at the end of the transaction. See [Results](#results).

Delegate (same parameters from the task's input parameters or local variables; results become variables `<resultPrefix><Name>`, default prefix `salesforce`):

```xml
<bpmn:serviceTask id="readAccount" operaton:delegateExpression="${salesforceDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="operation">get</operaton:inputParameter>
      <operaton:inputParameter name="sObject">Account</operaton:inputParameter>
      <operaton:inputParameter name="recordId">${accountId}</operaton:inputParameter>
      <operaton:inputParameter name="fields">Id,Name,Rating</operaton:inputParameter>
      <operaton:inputParameter name="resultPrefix">account</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The plain class name works too (`operaton:class="io.github.kthoms.operaton.connector.salesforce.delegate.SalesforceDelegate"`): the delegate then finds the orgs through the engine that runs it. The connector is strict, a parameter the operation does not know fails the task; the delegate reads all local variables and ignores those that are not parameters. Credentials, endpoints and the API version are never call parameters (`access_token`, `client_secret`, `instance_url` and similar names fail the call).

### Parameters

Common: `operation` (required), `org` (name of the configured org; default org when absent), `bpmnErrorCodes` (Salesforce error codes that become BPMN errors, see [Errors](#errors)).

`sObject`, `externalIdField`, the keys of `record` and the entries of `fields` are API names (letters, digits and `_`, starting with a letter: `Account`, `Web_Form_Id__c`, `ns__Thing__c`). `recordId` is a 15 or 18 character Salesforce id.

| Operation | Parameters |
|---|---|
| `create` | `sObject`, `record` |
| `update` | `sObject`, `recordId`, `record` |
| `upsert` | `sObject`, `externalIdField`, `externalId` (any text; percent-encoded into the URL), `record` |
| `get` | `sObject`, and `recordId` or `externalIdField` with `externalId`; `fields` (list, JSON array text or comma-separated; default all fields) |
| `query` | `soql` (the SOQL template, from the model), `parameters` (map or JSON object text of placeholder values), `maxRecords` (1 to `max-query-records`, default 2000) |
| `delete` | `sObject`, `recordId` |

`record` is a map or a JSON object text of field API names to values: text, numbers, booleans, `null` (clears the field), dates (`java.util.Date`, `Instant`, `OffsetDateTime`, `ZonedDateTime` are sent as UTC date-time, `LocalDate` as a date; ISO text works as well) or a nested map for a relationship by external id (`"Account": {"Erp_Id__c": "E-42"}`).

**SOQL and placeholders.** Each `:name` outside a string literal of the template is replaced by the literal of `parameters.name`: text is quoted and escaped (backslash, both quotes, `\n`, `\r`, `\t`, `\b`, `\f`; other control characters fail the call) per [Quoted String Escape Sequences](https://developer.salesforce.com/docs/atlas.en-us.soql_sosl.meta/soql_sosl/sforce_api_calls_soql_select_quotedstringescapes.htm), so a value can never end its literal and change the query. Numbers are plain digits, booleans `true`/`false`, `null` is `null`, `LocalDate` a date literal, `Date`/`Instant`/`OffsetDateTime`/`ZonedDateTime` a UTC date-time literal (seconds), a list or array an `IN` list `('a', 'b')` (an empty list fails: SOQL has no empty `IN`). Every placeholder needs a value and every value must be used. Date literals such as `LAST_N_DAYS:30` and colons inside quoted text are left alone. In a `LIKE`, `%` and `_` inside a bound value keep their wildcard meaning (they cannot leave the literal). Keep `soql` a literal in the model: an expression that builds the SOQL text from process data bypasses all of this.

### Results

All operations return `ok` (`true`), `operation` and `status` (the HTTP status of the last call).

| Operation | Result keys |
|---|---|
| `create` | `id` |
| `update` | `id` |
| `upsert` | `id`, `created` (`true` when the record was inserted, `false` when it was updated) |
| `get` | `id`, `record` (map of the fields, `attributes` removed), `recordJson` |
| `query` | `records` (list of maps, `attributes` removed also in related records and sub-queries), `recordsJson`, `recordCount`, `totalSize` (Salesforce's count of all matches), `truncated` (`true` when more records existed than `maxRecords`) |
| `delete` | `id` |

The connector does not store lists and maps as process variables: an untyped `Map` or `List` would be stored Java-serialized, a binary value that REST clients, Cockpit and variable queries cannot read and that ties the variable to the classes on the engine's classpath (the engine's own refusal of Java serialization, `VariableUtil.isJavaSerializationProhibited`, applies only to serialized values set from outside, not to these). Map `recordJson` / `recordsJson` (text) instead, or pick single values in the output mapping.

**Numbers in `record` and `records`.** To keep every digit (Salesforce currency and decimal fields have up to 18 digits, a `double` rounds them), numbers inside the result maps are `Long` for integers, `BigInteger` for integers beyond the long range and `BigDecimal` for everything with a fraction or an exponent. Operaton has no variable type for `BigDecimal` or `BigInteger`: `${record.Amount}` in an output mapping is stored as an object variable, Java-serialized, which variable queries by value, REST and external task clients cannot read as a number. Map `${record.Amount.doubleValue()}` for a `Double` variable (rounds beyond about 15 significant digits), `${record.Amount.toPlainString()}` for the exact text, or use the JSON of the result with `${S(recordJson)}`. A number whose exponent would expand to more than 1000 digits (`1e999999999`) is refused with an error, in results and in parameters.

**Results longer than the string variable limit.** The engine stores a string variable in a column of limited width: `VARCHAR(4000)` on most databases, but `NVARCHAR2(2000)` on Oracle (checked in Operaton 2.2.2, `activiti.oracle.create.engine.sql`); a longer string fails the task when the transaction ends. A `query` result easily exceeds that (2000 records by default), a `get` of a record with long text fields can too. The org property `string-variable-limit` (default 2000, the safe value for every database; 1 to 4000, anything else stops the start) tells the delegate where its conversion to a JSON object value begins. Users of a database other than Oracle may raise it to 4000. For the connector the limit is the width of your database: `${recordsJson}` stays a string and fails above it, so map `${S(recordsJson)}` as below. Set up Spin JSON in the engine (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`; the Spring Boot starter registers the plugin when both are on the classpath) and:

- connector: map JSON results through Spin, `${S(recordsJson)}` / `${S(recordJson)}`: a JSON variable without a length limit (read it with `.elements()`, `.prop("Name")`, or `toString()` for the text); or narrow the result (fewer `fields`, a smaller `maxRecords`) so that `${recordsJson}` stays below the limit of your database (2000 on Oracle, 4000 otherwise);
- delegate: nothing to map; every result text longer than the org's `string-variable-limit` is stored as a JSON object value (a byte array instead of the string column) that reads back as the same `String`. Without a JSON serializer in the engine such a result fails the task with an explanation instead. A write (`create`, `update`, `upsert`, `delete`) echoes a record id of up to 18 characters: with a `string-variable-limit` below 18, a write is refused before the call unless the engine has Spin JSON; raise the limit to 18 or add Spin (a failure after Salesforce applied the change would make every retry write again). Reads are unaffected.

### Errors

Every failure reaches the engine as an exception, so the task fails, retries with the engine's retry settings and then shows an incident. Salesforce answers errors with an array of `{"message", "errorCode", "fields"}` ([Status Codes and Error Responses](https://developer.salesforce.com/docs/atlas.en-us.api_rest.meta/api_rest/errorcodes.htm)); the exception message names the call, the HTTP status, the error codes and the field names, for example `Salesforce create Lead (org 'crm') failed with HTTP 400 (INVALID_EMAIL_ADDRESS on [Email])`. Salesforce's message text is never part of an exception message (it quotes record values, and incident messages are stored in the engine database); `SalesforceApiException.getErrors()` carries it for code that catches the exception. Parameter values, tokens and secrets never appear in messages or logs; record ids and the method do. An upsert or external-id lookup that matches several records (HTTP 300) fails with the code `MULTIPLE_CHOICES`.

`bpmnErrorCodes` (list, JSON array or comma-separated) turns the listed Salesforce codes into BPMN errors with the same error code, for a boundary error event to catch, for example `NOT_FOUND`, `DUPLICATES_DETECTED`, `DUPLICATE_VALUE`, `FIELD_CUSTOM_VALIDATION_EXCEPTION`, `ENTITY_IS_DELETED` or `MULTIPLE_CHOICES`. It is opt-in per task because a BPMN error without a catching boundary event ends the execution silently. Technical codes (`INVALID_SESSION_ID`, `REQUEST_LIMIT_EXCEEDED`, `API_DISABLED_FOR_ORG`, `API_CURRENTLY_DISABLED`) are refused in the list: they stay incidents.

### Retries and idempotency

HTTP 429 is retried for every operation; HTTP 502, 503 and 504 are retried for `update`, `upsert`, `get`, `query` and `delete`, and for `create` only with `retry-unsafe-operations` (Salesforce may have created the record before the answer failed). The wait is `retry-delay` doubled per retry plus up to 25 % jitter, never more than `max-retry-wait`; a `Retry-After` header (seconds or an HTTP date) is honoured, and one longer than `max-retry-wait` fails at once. A failing token endpoint is retried the same way, with a newly signed JWT assertion per attempt. `REQUEST_LIMIT_EXCEEDED` (HTTP 403, the org's API request limit) is not retried.

**Time budget.** The calls run inside the engine transaction of the service task, on a job executor thread when the task is asynchronous. A job that is still running when its lock expires (Operaton's default `lockTimeInMillis` is 300000, five minutes) is acquired and executed a second time, which can repeat a `create`. `max-call-duration` (default 240 s) bounds one operation: at startup the worst case of one request must be below it, and a `query` that follows `nextRecordsUrl` over several pages fails once it would run past it. The worst case is two token requests (one at the start, one after an HTTP 401), each `(1 + max-retries) × request-timeout + max-retries × max-retry-wait`, plus the request itself, `(2 + max-retries) × request-timeout + max-retries × max-retry-wait`; with the defaults 2 × 70 s + 90 s = 230 s. `max-call-duration` may not exceed `job-lock-time` (default 5 minutes, the default of the engine's job executor): the start fails otherwise. Set `job-lock-time` to the `lockTimeInMillis` of your engine's job executor when you changed it, and only then raise `max-call-duration`. When you raise the timeouts or retries, the startup check names the numbers that do not fit. A call that runs out of `max-call-duration` in the middle of a request fails with a message that names `max-call-duration`.

**Token endpoint failures.** The access token of an org is requested by one thread at a time. While the token endpoint fails and is retried, every other call of that org that needs a token waits on that lock, and then fails or continues within the time that is left of its own `max-call-duration`: a failing token endpoint stalls all concurrent calls of the org for up to `max-call-duration`.

The engine retries a failed task as a whole. `upsert` by an external id is the write that is safe to repeat: prefer it over `create` for anything a retry must not duplicate (the example keys the lead by the web form id). A repeated `delete` of a deleted record fails with `ENTITY_IS_DELETED` or `NOT_FOUND`; list them in `bpmnErrorCodes` if that is an expected outcome.

## Configuration

Spring Boot properties under `operaton.extensions.connector.salesforce.` (the setters of `SalesforceOrgConfig` and `SalesforcePlugin` for a plain engine; Java names are camel case). `client-secret` and the private key are secrets: read from configuration only, never from process variables, never logged, not part of `toString()`.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switches the starter off |
| `default-org` | | Org used when a call names none; optional with exactly one org |
| `orgs.<name>.auth-flow` | | `client-credentials` or `jwt-bearer`; required |
| `orgs.<name>.login-url` | | Authorization server: the My Domain URL (`https://acme.my.salesforce.com`), for `jwt-bearer` also `https://login.salesforce.com` or `https://test.salesforce.com`; the token endpoint is `<login-url>/services/oauth2/token`. Must be `https` (`http` only for `localhost`, `127.0.0.1`, `[::1]`) |
| `orgs.<name>.client-id` | | Consumer key of the app; required |
| `orgs.<name>.client-secret` | | Consumer secret (`client-credentials` only; secret) |
| `orgs.<name>.username` | | Salesforce username the JWT is issued for (`jwt-bearer` only) |
| `orgs.<name>.private-key-path` | | Path of the unencrypted PKCS#8 PEM private key (`jwt-bearer`); exactly one of path and key |
| `orgs.<name>.private-key` | | The PEM private key itself (`jwt-bearer`; secret) |
| `orgs.<name>.audience` | `https://login.salesforce.com`, or `https://test.salesforce.com` for a sandbox `login-url` | JWT `aud` claim (`jwt-bearer`); set it for an Experience Cloud site |
| `orgs.<name>.instance-url` | token answer's `instance_url` | Overrides the instance the REST calls go to; same URL rules as `login-url` |
| `orgs.<name>.api-version` | `62.0` | Pinned REST API version (`v` prefix accepted); at least `46.0` |
| `orgs.<name>.token-max-age` | `1h` | How long an access token is used before a new one is requested |
| `orgs.<name>.connect-timeout` | `10s` | Connect timeout |
| `orgs.<name>.request-timeout` | `20s` | Timeout per request, covering the whole exchange (headers and body) |
| `orgs.<name>.max-retries` | `2` | Retries of a retryable answer, 0 to 10 |
| `orgs.<name>.retry-delay` | `500ms` | First backoff, doubles per retry |
| `orgs.<name>.max-retry-wait` | `5s` | Longest single wait |
| `orgs.<name>.max-call-duration` | `240s` | Longest one operation may take; must exceed the worst case of one request and not exceed `job-lock-time` (see [Retries and idempotency](#retries-and-idempotency)) |
| `orgs.<name>.job-lock-time` | `5m` | The `lockTimeInMillis` of the engine's job executor (Operaton default 300000 ms); the upper bound of `max-call-duration`, at most 7 days |
| `orgs.<name>.retry-unsafe-operations` | `false` | Also retry `create` after 502, 503, 504 |
| `orgs.<name>.max-query-records` | `10000` | Upper bound of a query's `maxRecords` |
| `orgs.<name>.string-variable-limit` | `2000` | Longest text the delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it. A value below 18 makes writes need Spin JSON. See [Results](#results) |

Everything is validated at startup, including reading the private key and the time budget: an invalid configuration stops the engine. No network call is made before the first operation. The token answer of Salesforce carries no lifetime (it depends on the org's session settings), so the access token is cached per org for `token-max-age` and requested anew once when a call answers HTTP 401 (`INVALID_SESSION_ID`); a second 401 fails the call. Concurrent calls of one org share one token request; a call that waits for the token request of another call waits no longer than the rest of its own `max-call-duration` and then fails, so the job goes to the engine's retry cycle instead of running past its deadline. The JWT assertion is valid for two minutes and signed anew for every token request. Redirects are not followed, and a `nextRecordsUrl` is followed only when it is a path below `/services/data/v<version>/query/` of the same instance.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

Salesforce: REST API version 46.0 or later (default `62.0`).

## Example

[`example/`](example/): a lead qualification process records a web form submission as a Salesforce lead (upsert by the form id), lets a sales representative qualify it, and creates an opportunity unless one is already open for the form, tested end to end against WireMock standing in for Salesforce.

## Development

```bash
cd connectors/salesforce   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B verify -Doperaton.version=2.0.0   # another pinned minor, see compatibility/
```

Tests: unit tests of the SOQL binding (a table of hostile values that must stay inside their literal, read back with the documented escape sequences), the JSON reader (numbers without loss, escapes, depth limit, malformed input), the call parameters, the JWT assertion (verified with the public key) and its audience, the startup validation including the time budget, and every operation, the token cache and 401 renewal (also under concurrent calls), the retry policy (`Retry-After` in both forms, 429, the backoff clamp, the token endpoint with a fresh assertion per attempt, `max-call-duration` over query pages), the stalled-body deadline, the 32 MiB answer cap and the error mapping against WireMock (and a raw socket server where WireMock cannot misbehave enough) with answers in the shapes of the Salesforce documentation; engine tests with an embedded engine (H2, Spin JSON) that run the connector and the delegate from BPMN, an engine test without Spin JSON (a write whose result may not fit the limit is refused before any request), including BPMN errors from `bpmnErrorCodes` and query results over the string-variable-limit (2000 by default, a raised limit of 4000) stored and read back; the starter's auto-configuration test; and the example's end-to-end IT with PostgreSQL via Testcontainers. There is no Salesforce emulator, so no test talks to a real org.

### Design decisions and guesses

- **One connector id, `operation` parameter, named orgs**, as in the other SaaS connectors of this repository. The selector is `org` (not `account`, which is a Salesforce object).
- **Plain REST with the JDK HTTP client and a small JSON reader/writer** (copied from the Google Workspace connector of this repository; numbers are read as `Long`/`BigInteger` and `BigDecimal`, so 18-digit Currency and Number values keep every digit), no Salesforce SDK: six resources with simple JSON, no runtime dependency inside someone else's engine.
- **Long results:** the delegate's values pass through `delegate/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven, see `NOTICE`): text over the org's `string-variable-limit` (default 2000, because Oracle stores NVARCHAR2(2000); 4000 on the other databases) becomes a JSON object value. The connector cannot do this for its output mapping: an expression such as `${recordsJson}` yields the plain `String` whatever the connector returns, so the README recommends `${S(recordsJson)}`.
- **Time budget:** defaults (20 s request timeout, 2 retries, 5 s longest wait) chosen so the worst case of one request (230 s) stays below `max-call-duration` 240 s and that below Operaton's default job lock time of 300 s.
- **Pinned API version** `62.0` by default, configurable, at least `46.0`, because from 46.0 on an upsert answers with `created` and the record id instead of an empty 204.
- **Token caching:** Salesforce's token answer has no `expires_in`, so the token is kept for `token-max-age` (guess: 1 h, below the default session timeout of 2 h) and renewed once on HTTP 401. JWT assertions live 2 minutes (Salesforce accepts only short-lived assertions) and are signed per token request. The default `aud` is `https://login.salesforce.com` (`https://test.salesforce.com` for a sandbox `login-url`): Salesforce's JWT bearer flow documentation names the authorization server, `login`/`test` or an Experience Cloud site, as the audience, and the Salesforce CLI uses `login.salesforce.com` also for My Domain login URLs; not verified against a real org.
- **Errors:** exception messages carry codes and field names only; BPMN errors only for codes the model lists, with the Salesforce code as BPMN error code; HTTP 300 is the pseudo code `MULTIPLE_CHOICES`.
- **SOQL injection:** values only through placeholders with typed literals; the template is the model's. `LIKE` wildcards in values are not escaped (`\%` and `\_` are valid only inside `LIKE`, and the binder does not know where a placeholder stands).
- **External ids** are percent-encoded as one path segment (`/` becomes `%2F`); whether every org accepts an encoded slash in an external id was not verified against a real org.
- **Retries:** 429 always, 502/503/504 for all operations but `create`, `REQUEST_LIMIT_EXCEEDED` never; `Retry-After` only as digits or an HTTP date (RFC 9110), anything else falls back to the backoff.
- **Queries** stop at `maxRecords` (default 2000, one Salesforce page) and report `truncated`; `queryAll` (deleted records) is not offered.

### Sources

Endpoints, flows and the error format follow the Salesforce documentation: [REST API Developer Guide](https://developer.salesforce.com/docs/atlas.en-us.api_rest.meta/api_rest/) ([create](https://developer.salesforce.com/docs/atlas.en-us.api_rest.meta/api_rest/dome_sobject_create.htm), [update](https://developer.salesforce.com/docs/atlas.en-us.api_rest.meta/api_rest/dome_update_fields.htm), [upsert by external id](https://developer.salesforce.com/docs/atlas.en-us.api_rest.meta/api_rest/dome_upsert.htm), [retrieve](https://developer.salesforce.com/docs/atlas.en-us.api_rest.meta/api_rest/dome_get_field_values.htm), [query](https://developer.salesforce.com/docs/atlas.en-us.api_rest.meta/api_rest/dome_query.htm), [delete](https://developer.salesforce.com/docs/atlas.en-us.api_rest.meta/api_rest/dome_delete_record.htm), [status codes and error responses](https://developer.salesforce.com/docs/atlas.en-us.api_rest.meta/api_rest/errorcodes.htm)), the [client credentials flow](https://help.salesforce.com/s/articleView?id=sf.remoteaccess_oauth_client_credentials_flow.htm), the [JWT bearer flow](https://help.salesforce.com/s/articleView?id=sf.remoteaccess_oauth_jwt_flow.htm) and the [SOQL quoted string escape sequences](https://developer.salesforce.com/docs/atlas.en-us.soql_sosl.meta/soql_sosl/sforce_api_calls_soql_select_quotedstringescapes.htm). `delegate/LongText.java` is ported code (CIB seven, Apache-2.0, via the AI LLM connector of this repository; see `NOTICE`); nothing else is. The n8n Salesforce node was an idea source for the operation set only.
