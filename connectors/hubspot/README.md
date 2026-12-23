# HubSpot connector

Creates, updates, upserts, reads and searches HubSpot CRM objects (contacts, companies, deals) and associates them from BPMN service tasks, with a private-app access token and rate-limit aware retries.

## When to use

It works through the Connect SPI connector `hubspot` or a `JavaDelegate`, covers any CRM object type, talks to the HubSpot CRM API with the JDK HTTP client and has no third-party runtime dependency. Use it when a process reads or writes CRM data in HubSpot: record a sign-up as a contact, look up the company of a customer, create a deal after an approval step, link the records.

Operations (the `operation` parameter):

| Operation | What it does | HubSpot resource |
|---|---|---|
| `create` | Creates a record | `POST /crm/v3/objects/{objectType}` |
| `update` | Updates properties of a record by id, or by a unique property such as `email` | `PATCH /crm/v3/objects/{objectType}/{id}[?idProperty=…]` |
| `upsert` | Creates or updates a record by a unique property (the idempotent write) | `POST /crm/v3/objects/{objectType}/batch/upsert` (one input) |
| `get` | Reads a record by id or unique property, optionally only some properties | `GET /crm/v3/objects/{objectType}/{id}?properties=…` |
| `search` | Searches with filters, a text query and a sort, and follows the paging cursor | `POST /crm/v3/objects/{objectType}/search` |
| `associate` | Associates two records, with the default association or a given association type | `PUT /crm/v4/objects/{from}/{id}/associations/default/{to}/{id}` (or `/associations/{to}/{id}` with a type) |

`objectType` is an object type name (`contacts`, `companies`, `deals`, `tickets`, a custom object `p_<name>`) or an object type id (`0-1`, `2-1234`), so one connector covers every CRM object.

Not for: bulk loads (thousands of records per task: use the batch APIs outside the process), deleting or archiving records, engagements (notes, calls, emails), marketing email or forms, workflows, webhooks (HubSpot cannot start or correlate a process through this connector), OAuth apps (only the private-app access token) and the legacy API key (retired by HubSpot).

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.hubspot</groupId>
  <artifactId>hubspot-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the Connect plugin and the HubSpot plugin (`operaton-engine-plugin-connect` must be on the classpath):

```xml
<property name="processEnginePlugins">
  <list>
    <bean class="org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin"/>
    <bean class="io.github.kthoms.operaton.connector.hubspot.HubSpotPlugin">
      <property name="accounts">
        <map>
          <entry key="crm"><bean class="io.github.kthoms.operaton.connector.hubspot.HubSpotAccountConfig">
            <property name="accessToken" value="REPLACE-WITH-ACCESS-TOKEN"/>
          </bean></entry>
        </map>
      </property>
    </bean>
  </list>
</property>
```

`operaton.cfg.xml` is read by a plain Spring bean factory that never resolves `${...}` placeholders (`BeansConfigurationHelper` uses a bare `DefaultListableBeanFactory`): the `REPLACE-WITH-ACCESS-TOKEN` value above is a literal placeholder to replace with the private app's token, not environment lookups. To keep the token out of the file, use the Spring Boot starter with the `${...:}` properties under [Configuration](#configuration), or set it from code.
Spring Boot: add the starter instead; it registers the plugin and the delegate bean `hubspotDelegate` from the properties under [Configuration](#configuration). The application also needs `operaton-engine-plugin-connect`.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.hubspot</groupId>
  <artifactId>hubspot-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      hubspot:
        accounts:
          crm:
            access-token: ${HUBSPOT_ACCESS_TOKEN:}
```

Shared engine / distribution: put the jar into the engine's `lib/`. The plugin's `accounts` is a map of beans, which the `processEnginePlugins` property mechanism of `bpm-platform.xml` cannot set (it converts only primitive properties); register the plugin in a Spring-based engine configuration or from a small subclass that builds its accounts in code.

### HubSpot side

1. In the HubSpot account create a [private app](https://developers.hubspot.com/docs/apps/legacy-apps/private-apps/overview) and grant the scopes the process needs: `crm.objects.contacts.read` / `.write`, `crm.objects.companies.read` / `.write`, `crm.objects.deals.read` / `.write` (and the scopes of any other object type). A missing scope is answered with HTTP 403 `MISSING_SCOPES`.
2. Copy the app's access token into the `access-token` of an account; keep it in a secret store or the environment, never in the model.
3. For `upsert` and for `update`/`get` by unique property, the property must be a unique identifier of the object: `email` for contacts, `domain` for companies, or a custom property with "unique value" set.
4. The calls go to `https://api.hubapi.com`; set `base-url` for another API host (for example `https://api-eu1.hubapi.com` for a portal in the EU data center, if HubSpot tells you to).

## Usage

Connector (one connector id, the operation is a parameter):

```xml
<bpmn:serviceTask id="upsertContact" name="Upsert contact in HubSpot">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">upsert</operaton:inputParameter>
        <operaton:inputParameter name="objectType">contacts</operaton:inputParameter>
        <operaton:inputParameter name="idProperty">email</operaton:inputParameter>
        <operaton:inputParameter name="idValue">${email}</operaton:inputParameter>
        <operaton:inputParameter name="properties">
          <operaton:map>
            <operaton:entry key="firstname">${firstName}</operaton:entry>
            <operaton:entry key="lastname">${lastName}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="bpmnErrorCodes">VALIDATION_ERROR</operaton:inputParameter>
        <operaton:outputParameter name="contactId">${id}</operaton:outputParameter>
        <operaton:outputParameter name="contactCreated">${created}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>hubspot</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

A search takes its filters as a list of maps or as JSON array text; all filters of one search are combined with AND. Build filters that carry process data as a list of maps: an expression inside JSON text (`"value":"${domain}"`) is pasted in unescaped, so a value containing `"` breaks the JSON or changes the filter.

```xml
<operaton:inputParameter name="operation">search</operaton:inputParameter>
<operaton:inputParameter name="objectType">companies</operaton:inputParameter>
<operaton:inputParameter name="filters">
  <operaton:list>
    <operaton:map>
      <operaton:entry key="property">domain</operaton:entry>
      <operaton:entry key="operator">EQ</operaton:entry>
      <operaton:entry key="value">${domain}</operaton:entry>
    </operaton:map>
  </operaton:list>
</operaton:inputParameter>
<operaton:inputParameter name="properties">name,domain</operaton:inputParameter>
<operaton:inputParameter name="maxRecords">1</operaton:inputParameter>
<operaton:outputParameter name="companyCount">${recordCount}</operaton:outputParameter>
<operaton:outputParameter name="companyId">${recordCount &gt; 0 ? records[0].id : null}</operaton:outputParameter>
```

Delegate (same parameters from the task's input parameters or local variables; results become variables `<resultPrefix><Name>`, default prefix `hubspot`):

```xml
<bpmn:serviceTask id="readContact" operaton:delegateExpression="${hubspotDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="operation">get</operaton:inputParameter>
      <operaton:inputParameter name="objectType">contacts</operaton:inputParameter>
      <operaton:inputParameter name="recordId">${contactId}</operaton:inputParameter>
      <operaton:inputParameter name="properties">email,firstname,lifecyclestage</operaton:inputParameter>
      <operaton:inputParameter name="resultPrefix">contact</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The plain class name works too (`operaton:class="io.github.kthoms.operaton.connector.hubspot.delegate.HubSpotDelegate"`): the delegate then finds the accounts through the engine that runs it. The connector is strict, a parameter the operation does not know fails the task; the delegate reads all local variables and ignores those that are not parameters. Give the delegate its parameters as input parameters: without any, the task's local variables are the process variables of its scope, and all of them are read. Credentials and endpoints are never call parameters: on both paths, `accessToken`, `token`, `baseUrl`, `hapikey` and similar names fail the call.

### Parameters

Common: `operation` (required), `account` (name of the configured account; default account when absent), `bpmnErrorCodes` (HubSpot error categories that become BPMN errors, see [Errors](#errors)).

Property names (keys of `properties`, entries of the `properties` list, `idProperty`, filter properties, `sortProperty`) are HubSpot internal names (letters, digits and `_`, starting with a letter: `email`, `hs_lead_status`). Record ids are digits.

| Operation | Parameters |
|---|---|
| `create` | `objectType`, `properties` (map or JSON object text of internal names to values) |
| `update` | `objectType`, `recordId`, `properties`; `idProperty` when `recordId` is the value of a unique property (any text; percent-encoded into the URL) |
| `upsert` | `objectType`, `idProperty` (unique property), `idValue` (its value, any text), `properties` |
| `get` | `objectType`, `recordId`, `idProperty` (as for `update`), `properties` (list, JSON array text or comma-separated; default HubSpot's default set) |
| `search` | `objectType`; `filters` (list of maps or JSON array text of `{property, operator, value \| values \| highValue}`, at most 6, ANDed); `query` (text search); `properties`; `sortProperty` and `sortDirection` (`ASCENDING` default, `DESCENDING`); `maxRecords` (1 to `max-search-records`, default 100) |
| `associate` | `fromObjectType`, `fromObjectId`, `toObjectType`, `toObjectId`; `associationTypeId` (number) with optional `associationCategory` (`HUBSPOT_DEFINED` default, `USER_DEFINED`, `INTEGRATOR_DEFINED`); without a type the default (unlabeled) association is used |

Filter operators: `EQ`, `NEQ`, `LT`, `LTE`, `GT`, `GTE`, `BETWEEN` (`value` and `highValue`), `IN`, `NOT_IN` (`values` list), `HAS_PROPERTY`, `NOT_HAS_PROPERTY` (no value), `CONTAINS_TOKEN`, `NOT_CONTAINS_TOKEN`. Filter values are sent as text, as the API expects: texts, numbers and booleans as they are, a `Date`, `Instant`, `OffsetDateTime` or `ZonedDateTime` as epoch milliseconds (the form of HubSpot's search documentation), a `LocalDate` as the epoch milliseconds of its midnight UTC (how HubSpot stores date properties); any other value type fails the call.

`properties` values: text, numbers, booleans. HubSpot stores every property as text; date and datetime properties take ISO-8601 text or epoch milliseconds.

### Results

All operations return `ok` (`true`), `operation` and `status` (the HTTP status of the last call).

| Operation | Result keys |
|---|---|
| `create` | `id` |
| `update` | `id` |
| `upsert` | `id`, `created` (`true` when the record was inserted, `false` when it was updated; HubSpot's `new` flag of the last attempt: after a retried 502/503/504 whose first attempt already inserted the record, it is `false`, so do not base exactly-once side effects on it) |
| `get` | `id`, `properties` (map of the returned properties), `propertiesJson`, `createdAt`, `updatedAt`, `archived` |
| `search` | `records` (list of maps `{id, properties, createdAt, updatedAt, archived}`), `recordsJson`, `recordCount`, `total` (HubSpot's count of all matches), `truncated` (`true` when more records existed than `maxRecords`) |
| `associate` | `fromId`, `toId` |

The connector does not store lists and maps as process variables: an untyped `Map` or `List` would be stored Java-serialized, a binary value that REST clients, Cockpit and variable queries cannot read. Map `propertiesJson` / `recordsJson` (text) instead, or pick single values in the output mapping (`${properties.email}`, `${records[0].id}`).

**Results longer than the string variable limit.** The engine stores a string variable in a column of limited width: `VARCHAR(4000)` on most databases, but `NVARCHAR2(2000)` on Oracle; a longer string fails the task when the transaction ends. A `search` result easily exceeds that. The account property `string-variable-limit` (default 2000, the safe value for every database; 1 to 4000, anything else stops the start) tells the delegate where its conversion to a JSON object value begins. Users of a database other than Oracle may raise it to 4000. Set up Spin JSON in the engine (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`) and:

- connector: map JSON results through Spin, `${S(recordsJson)}` / `${S(propertiesJson)}`: a JSON variable without a length limit; or narrow the result (fewer `properties`, a smaller `maxRecords`) so that `${recordsJson}` stays below the limit of your database;
- delegate: nothing to map; every result text longer than the account's `string-variable-limit` is stored as a JSON object value (a byte array instead of the string column) that reads back as the same `String`. Without a JSON serializer in the engine such a result fails the task with an explanation instead. A write (`create`, `update`, `upsert`, `associate`) echoes a record id of up to 20 digits: with a `string-variable-limit` below 20, a write is refused before the call unless the engine has Spin JSON (a failure after HubSpot applied the change would make every retry write again). Reads are unaffected.

### Errors

Every failure reaches the engine as an exception, so the task fails, retries with the engine's retry settings and then shows an incident. HubSpot answers errors with a body of `status`, `message`, `correlationId`, `category` and a list of `errors` with a `code` each ([error handling](https://developers.hubspot.com/docs/api-reference/error-handling)); the exception message names the call, the HTTP status, the category, the detail codes and the correlation id, for example `HubSpot create contacts (account 'crm') failed with HTTP 400 (VALIDATION_ERROR: PROPERTY_DOESNT_EXIST; correlationId 8a3f6c3a-…)`. HubSpot's message text is never part of an exception message (it quotes record values such as the email address or the id of the existing record, and incident messages are stored in the engine database); `HubSpotApiException.getDetail()` carries it for code that catches the exception. Parameter values and the access token never appear in messages or logs. A batch answer that reports an error inside an HTTP 207 (as `upsert` can) fails the same way, with status 207.

`bpmnErrorCodes` (list, JSON array or comma-separated) turns the listed HubSpot categories into BPMN errors with the same error code, for a boundary error event to catch: `CONFLICT` (HTTP 409, for example a `create` of an email address that exists), `VALIDATION_ERROR` (400), `OBJECT_NOT_FOUND` (404). An answer without a `category` is addressed as `HTTP_<status>` (for example `HTTP_404`). It is opt-in per task because a BPMN error without a catching boundary event ends the execution silently. Failures about the credentials, the permissions, the rate limit or HubSpot itself (HTTP 401, 403, 429 and 5xx, and the categories `INVALID_AUTHENTICATION`, `MISSING_SCOPES`, `RATE_LIMITS`, `INTERNAL_ERROR`) never become BPMN errors: they are refused in the list and stay incidents.

### Rate limits, retries and idempotency

HubSpot limits the calls per ten seconds, per day and, for `search`, to five requests per second per account ([usage details](https://developers.hubspot.com/docs/developer-tooling/platform/usage-guidelines)); an exceeded limit is answered with HTTP 429. HTTP 429 is retried for every operation (HubSpot rejected the request, nothing was changed); the wait is the `Retry-After` header (seconds or an HTTP date) when present, else `retry-delay` doubled per retry plus up to 25 % jitter, never more than `max-retry-wait`. A `Retry-After` longer than `max-retry-wait` (a daily limit: hours) fails the call at once, and so does a 429 that persists after `max-retries` retries: the task then fails with `HubSpot … failed with HTTP 429 (RATE_LIMITS …)`, the engine retries the job later according to the task's retry settings (`operaton:failedJobRetryTimeCycle`), and an incident shows when they are used up. HTTP 502, 503 and 504 are retried for `update`, `upsert`, `get`, `search` and `associate`, and for `create` only with `retry-unsafe-operations` (HubSpot may have created the record before the answer failed). HTTP 401 and 403 are never retried.

**Time budget.** The calls run inside the engine transaction of the service task, on a job executor thread when the task is asynchronous. A job that is still running when its lock expires (Operaton's default `lockTimeInMillis` is 300000, five minutes) is acquired and executed a second time, which can repeat a `create`. `max-call-duration` (default 240 s) bounds one operation: at startup the worst case of one request, `(1 + max-retries) × request-timeout + max-retries × max-retry-wait` (with the defaults 3 × 20 s + 2 × 5 s = 70 s), must be below it, and a `search` over several pages fails once it would run past it. `max-call-duration` may not exceed `job-lock-time` (default 5 minutes, the default of the engine's job executor): the start fails otherwise. Set `job-lock-time` to the `lockTimeInMillis` of your engine's job executor when you changed it, and only then raise `max-call-duration`. The budget is per operation, not per job: several HubSpot tasks (or other slow work) in one transaction add up and can still outlast the lock. Separate such tasks with `operaton:asyncBefore`/`asyncAfter` so each runs in its own job.

The engine retries a failed task as a whole. `upsert` by a unique property is the write that is safe to repeat: prefer it over `create` for anything a retry must not duplicate (the example keys the contact by the email address). A repeated `create` of a contact whose email exists answers `CONFLICT`; list it in `bpmnErrorCodes` if that is an expected outcome. `search` finds new and changed records only after HubSpot indexed them (a moment): do not `search` for a record in the task after the one that created it.

## Configuration

Spring Boot properties under `operaton.extensions.connector.hubspot.` (the setters of `HubSpotAccountConfig` and `HubSpotPlugin` for a plain engine; Java names are camel case). `access-token` is a secret: read from configuration only, never from process variables, never logged, not part of `toString()`.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switches the starter off |
| `default-account` | | Account used when a call names none; optional with exactly one account |
| `accounts.<name>.access-token` | | The private app's access token; required; secret |
| `accounts.<name>.base-url` | `https://api.hubapi.com` | API host. Must be `https` (`http` only for `localhost`, `127.0.0.1`, `[::1]`), without query or user info |
| `accounts.<name>.connect-timeout` | `10s` | Connect timeout |
| `accounts.<name>.request-timeout` | `20s` | Timeout per request, covering the whole exchange (headers and body) |
| `accounts.<name>.max-retries` | `2` | Retries of a retryable answer, 0 to 10 |
| `accounts.<name>.retry-delay` | `500ms` | First backoff, doubles per retry |
| `accounts.<name>.max-retry-wait` | `5s` | Longest single wait; a longer `Retry-After` fails the call at once |
| `accounts.<name>.max-call-duration` | `240s` | Longest one operation may take; must exceed the worst case of one request and not exceed `job-lock-time` (see [Rate limits, retries and idempotency](#rate-limits-retries-and-idempotency)) |
| `accounts.<name>.job-lock-time` | `5m` | The `lockTimeInMillis` of the engine's job executor (Operaton default 300000 ms); the upper bound of `max-call-duration`, at most 7 days |
| `accounts.<name>.retry-unsafe-operations` | `false` | Also retry `create` after 502, 503, 504 |
| `accounts.<name>.max-search-records` | `10000` | Upper bound of a search's `maxRecords`; 1 to 10000 (HubSpot returns at most 10000 results of one search) |
| `accounts.<name>.string-variable-limit` | `2000` | Longest text the delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it. A value below 20 makes writes need Spin JSON. See [Results](#results) |

Everything is validated at startup, including the time budget: an invalid configuration stops the engine. No network call is made before the first operation. The access token does not expire (a private-app token is valid until it is rotated), so there is no token cache and no renewal; a rotated token is configuration and needs a restart. Redirects are not followed.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.0 | yes |
| 2.1 | yes |
| 2.2 | yes |

HubSpot: CRM objects API `v3` and associations API `v4`, the versions the connector's paths name.

## Example

[`example/`](example/): a customer onboarding process records a sign-up as a HubSpot contact (upsert by the email address), finds or creates the company by its domain, creates a deal and associates the records, tested end to end against a WireMock container standing in for HubSpot.

## Development

```bash
cd connectors/hubspot   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B verify -Doperaton.version=2.0.0   # another pinned minor, see compatibility/
```

Tests: unit tests of the JSON reader (numbers without loss, escapes, depth limit, malformed input), the call parameters and the refused credential-like names, the startup validation including the time budget, and every operation against WireMock with answers in the shapes of the HubSpot documentation (request method, path, query, headers and body; result maps; the 409 conflict, 429 with `Retry-After` in both forms and without, 401, 403, the 207 batch error, answers that are not JSON), the retry policy (which operations retry after 5xx, the backoff, a `Retry-After` beyond `max-retry-wait`, `max-call-duration` across retries), the error mapping and `bpmnErrorCodes`; engine tests with an embedded engine (H2, Spin JSON) that run the connector and the delegate from BPMN, including a BPMN error caught by a boundary event, a rate limit retried inside the task and a persistent one failing the task, and search results over the string-variable-limit (2000 by default, a raised limit of 4000) stored and read back; the starter's auto-configuration test; and the example's end-to-end IT with PostgreSQL and a WireMock container via Testcontainers. There is no HubSpot emulator, so no test talks to a real portal.

### Design decisions and guesses

- **One connector id, `operation` parameter, named accounts**, as in the other SaaS connectors of this repository (the selector is `account`, `accounts.<name>` holds one private app's token and base URL, so a process can address several portals).
- **Generic CRM object operations**: `objectType` is a parameter instead of one operation set per object type, so contacts, companies, deals, tickets and custom objects need no code. Property names are validated as internal names; whether a property exists or is writable is HubSpot's answer (`VALIDATION_ERROR`).
- **Plain REST with the JDK HTTP client and a small JSON reader/writer** (copied from the Salesforce connector of this repository), no HubSpot SDK: six resources with simple JSON, no runtime dependency inside someone else's engine.
- **Upsert** uses the documented batch upsert (`/batch/upsert`) with a single input, because that is HubSpot's upsert by unique property; the answer's `new` flag is the `created` result and its absence fails loudly (guess: the `new` flag is part of every upsert result, as in HubSpot's API reference; not verified against a real portal). It is retried after 5xx because repeating it cannot duplicate a record.
- **Errors:** exception messages carry the category, detail codes and correlation id only; BPMN errors only for categories the model lists, with the category as BPMN error code (`HTTP_<status>` when there is none); credentials, permission, rate-limit and server failures are never BPMN errors (decided by status: 401, 403, 429, 5xx).
- **Rate limits:** HTTP 429 is retried with `Retry-After` (or the backoff) within `max-retry-wait`, otherwise it fails so the engine's job retry and incident handling take over; HubSpot's usage guidelines list `X-HubSpot-RateLimit-*` headers but do not document a `Retry-After` on a 429 (and search answers carry none of these headers), so the backoff usually decides: with the defaults (0.5 s, 1 s plus jitter) a call survives a short spike or the search limit of five requests per second, while a 429 of the ten-second burst limit may outlast the in-task retries (guess: not measured against a real portal) and then becomes the engine's job retry, not a thread held inside a transaction. Raise `retry-delay`/`max-retries` within the time budget for bursty processes.
- **Search** takes filters as one AND group (up to 6, HubSpot's per-group limit); OR groups, associations filters and several sorts are not offered. Pages are 200 records, the maximum; `maxRecords` defaults to 100, capped by `max-search-records` (at most 10000, HubSpot's limit).
- **Associations** use the v4 API: the default association needs only the two types and ids; a labeled association takes `associationTypeId` (and category). The answer body is not parsed: a 2xx is the success.
- **Unique-property addressing** (`update`/`get` with `idProperty`) percent-encodes the value as one path segment (`/` becomes `%2F`).
- **Time budget:** defaults (20 s request timeout, 2 retries, 5 s longest wait) chosen so the worst case of one request (70 s) stays far below `max-call-duration` 240 s and that below Operaton's default job lock time of 300 s.
- **Long results:** the delegate's values pass through `delegate/LongText.java` (copied from the Salesforce connector of this repository, which copied it from the AI LLM connector, which ported it from CIB seven, see `NOTICE`).

### Sources

Endpoints, search syntax and the error format follow the HubSpot documentation: [understanding the CRM](https://developers.hubspot.com/docs/api/crm/understanding-the-crm), [using object APIs](https://developers.hubspot.com/docs/api-reference/latest/crm/using-object-apis) (create, update, get, batch upsert, `idProperty`, 207 multi-status), [search the CRM](https://developers.hubspot.com/docs/api-reference/latest/crm/search-the-crm) (filter groups, operators, paging, 200 per page, 10000 results, five requests per second), [associations](https://developers.hubspot.com/docs/api-reference/latest/crm/associations/associate-records/guide), [error handling](https://developers.hubspot.com/docs/api-reference/error-handling) and [private apps](https://developers.hubspot.com/docs/apps/legacy-apps/private-apps/overview). `delegate/LongText.java` is ported code (CIB seven, Apache-2.0, via the AI LLM connector of this repository; see `NOTICE`); nothing else is. The n8n HubSpot node was an idea source for the operation set only.
