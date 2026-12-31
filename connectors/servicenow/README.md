# ServiceNow connector

Creates, reads, updates, deletes and queries ServiceNow records (incidents, requests, change requests) through the Table API from BPMN processes, with basic authentication or OAuth 2.0.

## When to use

Use it when a process has to work with ITSM records in ServiceNow: open an incident when an alert arrives, find the open change request of a deployment, add a work note, resolve a request when the process finishes. It calls the [Table API](https://developer.servicenow.com/dev.do#!/reference/api/latest/rest/c_TableAPI) (`/api/now/table/<table>`), so it reaches every table the integration user may access (`incident`, `sc_request`, `sc_req_item`, `change_request`, `problem`, `sys_user`, custom tables).

Not for: Flow Designer or Integration Hub flows, Scripted REST APIs of your own, the Import Set, Attachment or Service Catalog order APIs (use an HTTP connector for those), and listening for ServiceNow events (the connector only calls out; let a ServiceNow business rule or outbound REST message start a process through Operaton's REST API or a message).

## Installation

Maven (embedded engine or Spring Boot). The connector needs the Operaton Connect plugin in the engine (`operaton-engine-plugin-connect`) for the `servicenow` connector id; the delegate works without it.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.servicenow</groupId>
  <artifactId>servicenow-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

**Plain engine**: register the plugin and describe the instances in code or in `bpm-platform.xml` / the engine configuration:

```java
ServiceNowInstanceConfig itsm = new ServiceNowInstanceConfig();
itsm.setAuth("oauth-client-credentials");
itsm.setInstanceUrl("https://acme.service-now.com");
itsm.setClientId(System.getenv("SERVICENOW_CLIENT_ID"));
itsm.setClientSecret(System.getenv("SERVICENOW_CLIENT_SECRET"));

ServiceNowPlugin plugin = new ServiceNowPlugin();
plugin.setInstances(Map.of("itsm", itsm));
configuration.getProcessEnginePlugins().add(plugin);
```

**Spring Boot**: the starter registers the plugin, the registry and the delegate bean `servicenowDelegate` from the properties below. A missing or invalid instance stops the application at startup.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.servicenow</groupId>
  <artifactId>servicenow-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      servicenow:
        default-instance: itsm
        instances:
          itsm:
            auth: oauth-client-credentials
            instance-url: https://acme.service-now.com
            client-id: ${SERVICENOW_CLIENT_ID:}
            client-secret: ${SERVICENOW_CLIENT_SECRET:}
            allowed-tables: incident, sc_request, change_request
```

**Shared engine / distribution**: put `servicenow-connector-0.1.0.jar` into the engine's `lib/` folder and add `ServiceNowPlugin` with its `instances` to the process engine plugins of `bpm-platform.xml`.

### Setting up ServiceNow

- **Basic**: an integration user (`Web service access only`) with the roles for the tables, for example `itil`. Simple; the password is sent with every call.
- **OAuth 2.0**: System OAuth > Application Registry > "Create an OAuth API endpoint for external clients" gives the Client ID and Secret. `oauth-password` uses the resource owner password grant (the integration user's name and password plus the client). `oauth-client-credentials` needs the grant type enabled (system property `glide.oauth.inbound.client.credential.grant_type.enabled`, ServiceNow Washington DC and later) and an OAuth application user on the registry record; the calls then run as that user.

## Usage

One connector id, `servicenow`, and five operations selected by the parameter `operation`. The delegate `ServiceNowDelegate` takes the same parameters as input parameters of the service task and writes the results as process variables.

| Operation | Parameters | Result |
|---|---|---|
| `create` | `table`, `record` (map of field to value), `fields`, `displayValue` | `sysId`, `number`, `record`, `recordJson`, `status` |
| `get` | `table`, `sysId`, `fields`, `displayValue` | `sysId`, `number`, `record`, `recordJson`, `status` |
| `update` | `table`, `sysId`, `record`, `fields`, `displayValue` | `sysId`, `number`, `record`, `recordJson`, `status` |
| `delete` | `table`, `sysId` | `sysId`, `status`, `alreadyDeleted` |
| `query` | `table`, `query`, `filter`, `orderBy`, `fields`, `displayValue`, `maxRecords` | `records`, `recordsJson`, `recordCount`, `truncated`, `totalCount`, `status` |

Every operation also takes `instance` (name of the configured instance; the default instance when absent) and `bpmnErrorCodes`, and every result has `ok` (`true`) and `operation`. `number` is present when the record has a `number` field.

| Parameter | Meaning |
|---|---|
| `table` | Table name: lower-case letters, digits and `_` (for example `incident`). Checked against `allowed-tables` when that is set. |
| `sysId` | The 32-hexadecimal-digit `sys_id` of the record. |
| `record` | A map (`operaton:map`) or JSON object text of field names to values: text, numbers, booleans or `null`. A reference field takes the `sys_id` of the referenced record. |
| `fields` | List or comma-separated text of field names to return (`sysparm_fields`); dots follow references (`assigned_to.name`), unless `allowed-tables` is set (see below). `create`, `get` and `update` always add `sys_id` to the list, because the result reports it. |
| `displayValue` | `true`, `false` or `all` (`sysparm_display_value`). With `all` each field is `{"value":..,"display_value":..}`. Reference links are always left out (`sysparm_exclude_reference_link=true`): a reference field is its `sys_id`. |
| `query` | An [encoded query](https://www.servicenow.com/docs/) in ServiceNow's syntax, passed on as it is, for example `active=true^priority<=2^ORpriority=5`. **Fixed text only**: it is not checked, so a `${variable}` in it is a query injection (ServiceNow even evaluates `javascript:` in it). Process data goes into `filter`. |
| `filter` | A map of field to value, each condition "field equals value"; joined with `^` to `query`. A value with `^`, a control character or a script (`javascript:` at its start, or after an `@`) is refused. |
| `orderBy` | A list of fields; a leading `-` sorts descending. Without it the result is ordered by `sys_id`, so the pages of a long result do not overlap. |
| `maxRecords` | At most this many records are read (default 100, at most `max-query-records`); `truncated` says that more match. All answers of one query together may not exceed 32 MiB, else the call fails (see "Memory of a query"). |
| `bpmnErrorCodes` | List of failure kinds that become a BPMN error with that code: `BAD_REQUEST` (HTTP 400), `FORBIDDEN` (403), `NOT_FOUND` (404), `CONFLICT` (409). Anything else (401, 429, 5xx, network) is an exception: the job retries and creates an incident. |

Business rules that abort an operation answer 403 in ServiceNow, a missing record or one the user cannot read answers 404 (both with the same text, by design of ServiceNow).

### Create an incident, from a service task

```xml
<bpmn:serviceTask id="createIncident" name="Create incident">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">create</operaton:inputParameter>
        <operaton:inputParameter name="table">incident</operaton:inputParameter>
        <operaton:inputParameter name="record">
          <operaton:map>
            <operaton:entry key="short_description">${title}</operaton:entry>
            <operaton:entry key="urgency">2</operaton:entry>
            <operaton:entry key="correlation_id">${orderId}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="bpmnErrorCodes">BAD_REQUEST,FORBIDDEN</operaton:inputParameter>
        <operaton:outputParameter name="incidentSysId">${sysId}</operaton:outputParameter>
        <operaton:outputParameter name="incidentNumber">${number}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>servicenow</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

### Query records and use the result

```xml
<operaton:inputParameter name="operation">query</operaton:inputParameter>
<operaton:inputParameter name="table">change_request</operaton:inputParameter>
<operaton:inputParameter name="query">state=-1^start_dateONToday@javascript:gs.beginningOfToday()@javascript:gs.endOfToday()</operaton:inputParameter>
<operaton:inputParameter name="filter"><operaton:map><operaton:entry key="assignment_group">${groupSysId}</operaton:entry></operaton:map></operaton:inputParameter>
<operaton:inputParameter name="fields">number,short_description,state</operaton:inputParameter>
<operaton:outputParameter name="changes">${S(recordsJson)}</operaton:outputParameter>
<operaton:outputParameter name="changeCount">${recordCount}</operaton:outputParameter>
```

`recordsJson` is the records as JSON text. Map it with `${S(recordsJson)}` (Spin JSON), not as plain text, when it can be longer than the string variable limit (see below). `records` is a list of maps, usable in expressions (`${records[0].number}`).

Values that come from process data belong in `filter`: its values cannot change the query (a value with `^`, a control character or starting with `javascript:` is refused, because ServiceNow evaluates such a value as a script on the instance; everything else is percent-encoded when sent). Put only fixed text in `query`, never a value that a user or a payload supplies.

A query that is cut at `maxRecords` has `truncated` = `true`. When ServiceNow sends `X-Total-Count` the connector pages until that many records were read, also when the instance answers fewer records per page than asked for (a lower limit than `sysparm_limit`), and fails instead of returning a partial result when a page comes back empty although more match. Without `X-Total-Count` (the Table API sends it on every table query) a page shorter than asked for is taken as the end of the data.

**Writing dates.** A `java.util.Date`, `Instant`, `OffsetDateTime` or `ZonedDateTime` in `record` is written in UTC as `yyyy-MM-dd HH:mm:ss` (the Table API format), a `LocalDate` as `yyyy-MM-dd`. A text is passed on as it is: use that format for date-time fields (ISO text with `T` and `Z` is not what the Table API takes).

### Repeats and retries

`get`, `query` and `delete` are repeated after a 502, 503 or 504 (up to `max-retries`). `create` and `update` are not: a `create` would make a second record, and an `update` of a journal field (`work_notes`, `comments`) would append the entry again; `retry-unsafe-operations` opts in to both. HTTP 429 is repeated for every operation, nothing was done then. A `delete` that finds the record gone (HTTP 404) after a repeated 5xx is reported as done: `alreadyDeleted` is `true` and `status` is `404`; any other 404 is `NOT_FOUND`. `alreadyDeleted` is `false` when the delete itself answered.

### Memory of a query

A query holds every record read as a map and once more as the JSON text `recordsJson`, and the delegate stores `recordsJson` as a variable. The answers of one query may together be at most 32 MiB; beyond that the call fails and says to narrow the query, name `fields` or lower `maxRecords`. Plan about four times the answer size in heap during the call (the parsed maps, the page bytes, the JSON text). `max-query-records` is at most 100000. Large extracts belong in an external task or an export, not in process variables.

### As a delegate

```xml
<bpmn:serviceTask id="resolve" operaton:delegateExpression="${servicenowDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="operation">update</operaton:inputParameter>
      <operaton:inputParameter name="table">incident</operaton:inputParameter>
      <operaton:inputParameter name="sysId">${incidentSysId}</operaton:inputParameter>
      <operaton:inputParameter name="record"><operaton:map><operaton:entry key="state">6</operaton:entry></operaton:map></operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The results become variables `<prefix><Name>` (default prefix `servicenow`: `servicenowOk`, `servicenowSysId`, `servicenowNumber`, `servicenowRecordJson`, `servicenowRecordsJson`, `servicenowRecordCount`, ...), the prefix set by the input parameter `resultPrefix`. Maps and lists (`record`, `records`) are not stored; use the `...Json` texts. Without Spring Boot instantiate the delegate by class name (`operaton:class`) or pass a `ServiceNowRegistry`.

### String variable limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on other databases. The delegate stores a result text longer than `string-variable-limit` (default 2000, 1 to 4000) as an object value in the JSON data format, which reads back as the same string; that needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine and fails with an explanation without it. `create` and `update` write to ServiceNow and return the whole record as `recordJson`; its length is unknown before the call, and a failure to store it after ServiceNow changed the record would make every job retry repeat the change. The delegate therefore needs the JSON serializer for these two operations in every case, also for a short record, and refuses the task before the call (no request is sent, not even the token request) on an engine without Spin JSON: add `operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`. `delete` returns only the 32-character `sysId`, so it needs the serializer only when `string-variable-limit` is below 32; `get` and `query` change nothing and are not refused. The operation is read like the call reads it (surrounding whitespace is ignored). Set the limit to 4000 on databases other than Oracle.

## Configuration

Properties of `operaton.extensions.connector.servicenow.*` (Spring Boot starter); the plugin's `defaultInstance` and `instances` (with the same property names as setters) take the same values.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switches the auto-configuration off (starter). |
| `default-instance` | none | Instance used when a call names none; optional when exactly one instance is configured. |
| `instances.<name>.auth` | required | `basic`, `oauth-password` or `oauth-client-credentials`. |
| `instances.<name>.instance-url` | required | `https://<name>.service-now.com`; https only, http for localhost (tests, fakes). |
| `instances.<name>.username` / `password` | | Integration user (`basic`, `oauth-password`); the password is a secret. |
| `instances.<name>.client-id` / `client-secret` | | Application Registry record (OAuth modes); the secret is a secret. |
| `instances.<name>.allowed-tables` | all | List of table names a call may address; others fail before any request. Dotted field names (`caller_id.email`) in `fields`, `filter`, `orderBy` and `record` are refused while it is set, because they read or filter on a referenced table. It is not a data boundary against the raw `query` parameter, which can dot-walk too: restrict the integration user's ACLs and roles in ServiceNow. |
| `instances.<name>.token-max-age` | `25m` | Longest use of an access token; the answered `expires_in` (90 %) applies when shorter. A 401 requests one new token. |
| `instances.<name>.connect-timeout` | `10s` | Connect timeout. |
| `instances.<name>.request-timeout` | `20s` | Per request, the complete answer included. |
| `instances.<name>.max-retries` | `2` | Retries of HTTP 429 and (for `get`, `query`, `delete`) 502, 503, 504; 0 to 10. |
| `instances.<name>.retry-delay` / `max-retry-wait` | `500ms` / `5s` | First backoff (doubling, with jitter) and the longest wait; a longer `Retry-After` fails the call at once. |
| `instances.<name>.retry-unsafe-operations` | `false` | Also retry `create` and `update` after 502, 503, 504 (a `create` can make a duplicate, an `update` of `work_notes` or `comments` appends the entry twice). |
| `instances.<name>.max-call-duration` | `240s` | The longest one operation may take, retries and pages included; must stay below `job-lock-time`. Validated at startup against the worst case of one request. |
| `instances.<name>.job-lock-time` | `5m` | The engine's job lock time (`lockTimeInMillis`); set it when you changed it. |
| `instances.<name>.page-size` | `100` | Records per request (`sysparm_limit`) of a query, 1 to 1000. |
| `instances.<name>.max-query-records` | `10000` | Largest `maxRecords` a query may ask for, 1 to 100000 (all records are held in memory, see "Memory of a query"). |
| `instances.<name>.string-variable-limit` | `2000` | Longest text the delegate stores as a string variable, 1 to 4000. |

Durations accept `PT20S` and `20s`. Credentials are configuration only. The connector is strict: a call parameter named `password`, `username`, `clientId`, `clientSecret`, `token`, `url`, `headers` ... or any parameter the operation does not know fails the task. The delegate reads all local variables of the task and ignores those that are not parameters (also these names): it never uses them, credentials come from the configuration alone.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.0 | yes |
| 2.1 | yes |
| 2.2 | yes |

## Example

[`example/`](example/): an incident reported by a monitoring system becomes a ServiceNow incident (found by `correlation_id` first, so a repeated alert only adds a work note), is assigned to the engineer on call, resolved by a user task and closed in ServiceNow with the resolution. WireMock plays the instance.

## Development

```bash
cd connectors/servicenow   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl servicenow-connector -am verify -Doperaton.version=2.1.6   # another Operaton version
```

Docker is needed for the example (PostgreSQL via Testcontainers). The tests of the artifact use a real embedded engine (H2) and WireMock with the documented answer shapes of the Table API (the `result` envelope, `201`/`200`/`204`, the `error` object with `message` and `detail`, `X-Total-Count`, the token answer of `/oauth_token.do`).

Design decisions (best guess, no maintainer asked):

- **One connector id with an operation parameter**, like the Salesforce connector of this repository, and one delegate. Five operations: create, get, update, delete, query; work notes, comments and state changes are an `update` of `work_notes`, `comments` or `state`.
- **Only the Table API.** Reference links are always excluded (`sysparm_exclude_reference_link=true`), so a reference field is a `sys_id` string; `displayValue` returns display values on request. Values are never coerced: ServiceNow answers strings for most fields, so `state` is `"6"`, not `6`.
- **Query safety.** `table`, `sysId`, field names and `orderBy` are validated by pattern before they reach a URL; every query value is percent-encoded (RFC 3986 unreserved characters only); `filter` values holding `^` or starting with `javascript:` are refused instead of escaped (the escape rules of the encoded query language are not worth guessing); the whole encoded query is limited to 4000 characters. `query` is passed on as the user's own ServiceNow syntax and is for fixed text only.
- **Paging with `sysparm_limit` / `sysparm_offset`**, ordered by `sys_id` unless `orderBy` is given. One record more than `maxRecords` is asked for, so `truncated` is exact; with `X-Total-Count` the paging follows the total, not the page length. `totalCount` is the `X-Total-Count` header of the first page when ServiceNow sends it.
- **Authentication**: basic, OAuth password grant and OAuth client credentials grant at `/oauth_token.do`; the refresh token of the answer is not used (a new token is requested instead). The token answer's `expires_in` is honoured. A 401 requests one new token and repeats the call once. Concurrent calls of one instance share one token request; a call that waits for the token request of another call waits no longer than the rest of its own `max-call-duration` and then fails, so the job goes to the engine's retry cycle instead of running past its deadline. Redirects are never followed.
- **Errors**: ServiceNow's `error.message` and `error.detail` can quote record data and incident messages are stored in the engine database, so exception messages carry the call, the table, the `sys_id` and the status only; the texts are on `ServiceNowApiException.getError()`. HTTP 400, 403, 404 and 409 can become BPMN errors; other statuses never.
- **Retries** follow the Salesforce connector: HTTP 429 (honouring `Retry-After` up to `max-retry-wait`) and 502, 503, 504 for idempotent calls; `create` and `update` are not repeated after a 5xx unless `retry-unsafe-operations` is set (journal fields append). See "Repeats and retries". The whole operation is bounded by `max-call-duration`, validated against the job lock time.
- No JSON library: the small `Json` reader and writer is copied from the Salesforce connector (self-contained extensions share no code).

Known limitations: no attachments, no Aggregate or Import Set APIs, no batch API; no `sysparm_query` escaping of `^` inside values; offset paging can skip or repeat records when the table changes during a query; the refresh token and the JWT bearer grant (Yokohama and later) are not supported; a table-level ACL that hides records looks like "not found". The connector was developed against the documented API shapes only; no ServiceNow instance (the free Personal Developer Instance included) was available to the build, so every release should be tried against a PDI.

Sources and attribution: written from scratch against the public ServiceNow REST API documentation. `delegate/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository, see `NOTICE` and `origin.yml`. The structure follows the Salesforce and Jira connectors of this repository.
