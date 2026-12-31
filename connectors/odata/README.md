# OData connector

Reads, creates, updates and deletes entities and calls actions and functions of OData v4 services (SAP S/4HANA, Dynamics 365, SharePoint lists) from BPMN service tasks, with filter values bound as literals and server-driven paging.

## When to use

Use it when a process has to work with the data of a system that speaks OData v4: look up a customer before creating an order, create and change business objects, release or cancel an order with a bound action, collect all open items of a supplier. It calls the OData REST API directly with the JDK HTTP client (no OData SDK) and works with a service that follows the OData v4 JSON format. What that means for the systems named in the description, and what was and was not tested, is under [Tested against](#tested-against).

What sets it apart from a generic REST call:

- **Values are bound, not concatenated.** A `$filter` is a template with placeholders (`Name eq @name`); each value becomes a typed OData literal and the whole option is percent-encoded, so a customer name such as `x' or Name ne 'y` stays one string literal. Entity keys, function parameters and names get the same treatment. See [Binding values](#binding-values-into-filter-and-keys).
- **Server-driven paging** is followed (`@odata.nextLink`) up to a configurable number of entities, and only on the origin of the service root, so credentials never reach another host.
- **Failures reach the engine** as exceptions (job retries and incidents); the failures you model are opt-in BPMN errors.

Not for everything in OData: OData v2 (`/sap/opu/odata/...` services with `d.results` payloads) and the XML (Atom) format are not supported, no `$batch`, no delta links, no media entities or streams, no `$search`, `$apply` or nested `$expand` options, no `$metadata` handling (the connector does not need the model), no change notifications. For a plain REST API without OData conventions use the Connect HTTP connector.

## Installation

The connector is registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here, so add it yourself if your application does not have it. Spin JSON (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`) is only needed for results longer than the `string-variable-limit` (see Usage). The artifact has no other runtime dependencies.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.odata</groupId>
  <artifactId>odata-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Configure at least one service (see Configuration); the application refuses to start without one.

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.odata</groupId>
  <artifactId>odata-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

```java
ODataServiceConfig erp = new ODataServiceConfig();
erp.setServiceRoot("https://erp.acme.example/odata/v4/sales");
erp.setAuthentication("oauth2-client-credentials");
erp.setTokenUrl("https://login.acme.example/oauth/token");
erp.setClientId("operaton");
erp.setClientSecret(System.getenv("ERP_CLIENT_SECRET"));
ODataPlugin odata = new ODataPlugin();
odata.setServices(Map.of("erp", erp));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(odata);
// ... after the engine is closed: odata.close();
```

**Shared engine / distribution**: put `odata-connector-0.2.0.jar` into the engine's `lib/`. The plugin's `services` are objects, which the engine's `bpm-platform.xml` property mapping (text, int, long, float, boolean only) cannot set, so a shared engine needs a small subclass of `ODataPlugin` that builds its services in the constructor from environment variables, registered in `bpm-platform.xml` by its class name.

**Service side**: create a technical user or an application registration for the process engine with exactly the permissions the process needs (read or write on the entity sets, execute on the actions). Put the password, token or client secret in the environment, never in the model or the repository.

## Usage

The connector has the id `odata`; the parameter `operation` selects what it does. The parameters are the connector's input parameters, the response parameters are read with output parameters:

```xml
<bpmn:serviceTask id="findCustomer" name="Find customer">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">query</operaton:inputParameter>
        <operaton:inputParameter name="entitySet">Customers</operaton:inputParameter>
        <operaton:inputParameter name="filter">Name eq @name and Credit gt @minCredit</operaton:inputParameter>
        <operaton:inputParameter name="filterParameters">
          <operaton:map>
            <operaton:entry key="name">${customerName}</operaton:entry>
            <operaton:entry key="minCredit">${minCredit}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="select">Id,Name</operaton:inputParameter>
        <operaton:outputParameter name="customerCount">${count}</operaton:outputParameter>
        <operaton:outputParameter name="customerId">${count > 0 ? entities[0].Id : null}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>odata</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

All operations take the optional parameters `service` (name of a configured service; the default service when absent) and `bpmnErrorOn` (see Errors). Parameters marked \* are required. The connector refuses a parameter it does not know, and refuses credentials and endpoints (`token`, `password`, `serviceRoot`, `headers`, `authorization`, ...) as call input, because those are configuration.

| `operation` | Parameters | Response parameters |
|---|---|---|
| `read` | `entitySet`\*, `key`\*, `keyType`, `navigation`, `select`, `expand` | `status`, `entity` (map), `entityJson`, `etag` |
| `query` | `entitySet`\*, `key` + `navigation` (the related entities of one entity), `keyType`, `filter`, `filterParameters`, `select`, `expand`, `orderBy`, `top`, `skip`, `count`, `pageSize`, `maxResults` | `status`, `entities` (list of maps), `entitiesJson`, `count` (number of entities returned), `totalCount` (`@odata.count`, only with `count=true`, else `null`), `truncated`, `pages` |
| `create` | `entitySet`\*, `entity`\* (map or JSON object text) | `status`, `id` (the entity id URL), `entityKey`, `etag`, `entity` and `entityJson` (the created entity when the service returns it, else `null`) |
| `update` | `entitySet`\*, `key`\*, `keyType`, `entity`\*, `mode` (`PATCH`, default, or `PUT`), `ifMatch` | `status`, `etag`, `entity` and `entityJson` (when the service returns the entity, else `null`) |
| `delete` | `entitySet`\*, `key`\*, `keyType`, `ifMatch` | `status`, `alreadyDeleted` (`true` only when HTTP 404 answers a repeat after a 502, 503 or 504 of a delete without `ifMatch`, see Retries) |
| `action` | `action`\* (`Release` or `Sales.Release`), `entitySet` and `key` (bound to an entity, or to the collection without `key`), `keyType`, `parameters` | `status`, `result` (map), `resultJson`, `value`, `valueJson` (`null` when the service answers HTTP 204) |
| `function` | `function`\*, `entitySet` and `key` (bound), `keyType`, `parameters`, `parameterTypes` | like `action` |

Every response also has `operation`. Notes on the parameters:

- **Names.** `entitySet`, `navigation`, `action`, `function` and the names in `select`, `expand`, `orderBy`, `entity`, `parameters` and a composite `key` are OData identifiers (ASCII letters, digits and `_`; paths separated by `/`; `Namespace.Name` for actions and functions; `Customer@odata.bind` style annotations in an `entity`). Anything else is refused: names are never data, so a value from a process variable cannot add URL syntax. `select`, `expand` and `orderBy` are lists (a list, a JSON array text, or comma-separated text); `orderBy` entries are `Name`, `Name desc`. `expand` takes navigation property names only (no nested options such as `Items($select=Qty)`; select what you need from the related entities with a second call).
- **`key`.** A number (`42`), text (`'ALFKI'` on the wire), a UUID, or a map for a composite key (`{OrderID: 1, LineNo: 2}`). Text is a quoted string unless `keyType` says otherwise: `keyType` is one of `string`, `int`, `decimal`, `boolean`, `date`, `datetime`, `guid` and converts text strictly (use it for a key that is text in the process, such as the `entityKey` of a created entity, with `keyType=int` or `guid`).
- **`entity` and `parameters`** are a map (`<operaton:map>`, or `${customerData}` with a `java.util.Map`) or a JSON object text. Values keep their JSON type: numbers, booleans, text, `null`, nested maps and lists; dates and date-times are written as ISO 8601 text. Text with an unpaired surrogate is refused (it cannot be encoded as UTF-8). To link entities use the OData v4 bind annotation: `{"Customer@odata.bind": "Customers('ALFKI')"}` (build the reference from a trusted key; a value from a user belongs into a typed property, not into a concatenated reference).
- **`update`** sends `PATCH` (change the given properties) by default and `PUT` (replace the entity) on request. `ifMatch` is the ETag as the service returned it (`etag` of `read`, `create` or a former `update`) or `*`; it makes the change fail with HTTP 412 when the entity was changed meanwhile. Without it no `If-Match` header is sent: Dynamics 365 then treats a `PATCH` of a missing entity as an upsert, and many SAP services require the header and refuse the change. A repeat of an update or a delete after HTTP 502, 503 or 504 is described under [Retries](#errors-retries-and-idempotency) (an update or a delete with `ifMatch` is not repeated; a delete without it that finds the entity gone after such an answer returns `alreadyDeleted=true`).
- **`create` and `action`** are not idempotent: a job that fails after the service accepted the request and is retried by the engine creates a second entity or runs the action again. Look for an existing entity first (a `query` on a business key, as the example does) when that matters. `create` asks for the created representation (`Prefer: return=representation`); a service that answers HTTP 204 gives `id` from the `OData-EntityId` (or `Location`) header; a service that gives neither leaves `id`, `entityKey` and `entity` `null`. `entityKey` is the text inside the last parentheses of `id`, percent-decoded, a quoted string unquoted (`'C-9'` gives `C-9`; a composite key stays `OrderID=1,LineNo=2`). Parentheses, `=` and commas inside a quoted string belong to the string (`Customers('A(B)')` gives `A(B)`).
- **Functions** put their `parameters` into the URL as literals (`Sales.TopOrders(count=5,region='EU')`), rendered by the Java type of the value; `parameterTypes` is a map of parameter name to type (the types of `keyType`) for text that must be a date or a GUID. A function without parameters is called with empty parentheses.
- **`top`** is sent as `$top`; **`maxResults`** (default and upper limit: the service's `max-results`, default 1000) is the most entities one call collects over all pages. **`pageSize`** asks the server for a page size with `Prefer: odata.maxpagesize` (the service's `max-page-size` when absent). **`count=true`** sends `$count=true` and fails when the service does not answer `@odata.count`.
- **Results that are lists or maps.** `entity`, `entities` and `result` are available in the connector's response; delegates only write text, number and boolean results, so the delegate variables for them are `entityJson`, `entitiesJson` and `resultJson`. The OData annotation `@odata.context` is removed from `entity` and `result`; `@odata.etag` and `@odata.id` stay. A value the service did not return is `null`, never an invented default.

### Binding values into `$filter` and keys

**Do not build the `$filter` template with `${...}` expressions** (`Name eq '${customerName}'`): the engine evaluates the expression before the connector sees the text, so the value is pasted into the filter and the binding (and its protection against injection) is bypassed. Keep the template constant and pass the value in `filterParameters`, referenced as `@name`.

A `$filter` is a template from the process model, with placeholders `@name` outside string literals, and the values in the map `filterParameters`. The connector renders every value as an OData v4 literal by its Java type:

| Value | Literal |
|---|---|
| text | `'text'`, every `'` doubled (`O'Brien` becomes `'O''Brien'`) |
| whole numbers, decimals | `42`, `-7`, `12.50` (NaN and infinity are refused) |
| boolean, `null` | `true`, `false`, `null` |
| `java.util.UUID` | `7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11` |
| `LocalDate` | `2026-01-15` |
| `java.util.Date`, `Instant`, `OffsetDateTime`, `ZonedDateTime` | `2026-01-15T10:00:00Z` (UTC) |
| `Duration` | `duration'PT1H'` |
| list | `(v1,v2)`, for `in` |

Text from a process variable that is not a text property of the service gets an explicit type in the placeholder, `@id:guid`, `@n:int`, `@price:decimal`, `@flag:boolean`, `@since:date`, `@at:datetime`, `@s:string`; it is converted strictly: a value that does not parse as that type (`7b5f... or true` as a `guid`) fails the call, it is never quoted or passed through. A colon that is not followed by a type name stays in the filter. Every placeholder needs a value and every value must be used by a placeholder, otherwise the call fails (the message names the placeholder, never the value). After the values are bound, the whole filter is percent-encoded as one query option value, so nothing in a value can start another option (`&`, `#`, `?`, space, `/`). Keys and function parameters are rendered the same way, and percent-encoded per path segment (`/`, `?`, `#`, parentheses and commas of a key value are encoded).

```xml
<operaton:inputParameter name="filter">Status eq 'Open' and Supplier eq @supplier and Due lt @before:date</operaton:inputParameter>
```

The tests parse the connector's requests with the URI parser of Apache Olingo, the reference OData v4 server library, and check that a value is exactly one literal of the resulting expression tree for quotes, `or`/`and` operators, `&$top=1`, unicode and control characters.

### Delegate

`ODataDelegate` (package `io.github.kthoms.operaton.connector.odata.delegate`) takes the same parameters from the service task's input parameters and writes the results as process variables `<resultPrefix><Name>` (default prefix `odata`: `odataStatus`, `odataEntityJson`, `odataCount`, `odataTruncated`, ...). `resultPrefix` is delegate-only. Use `operaton:class="io.github.kthoms.operaton.connector.odata.delegate.ODataDelegate"` or, with the starter, `operaton:delegateExpression="${odataDelegate}"`. A delegate reads **all variables local to the execution** as parameters and ignores the ones it does not know, so declare the parameters as input parameters (`operaton:inputOutput`); without it every variable of the scope is a candidate parameter (the same convention as the other delegates of this repository). **Warning:** a process variable that happens to carry one of the parameter names above (`entitySet`, `key`, `filter`, `service`, ...) is picked up silently. Always declare the input parameters of a delegate task.

### Long results

A string variable is stored in a `VARCHAR(4000)` column, `NVARCHAR2(2000)` on Oracle; the `string-variable-limit` of the service (default 2000, 1 to 4000) says which. The delegate stores a result text longer than the limit as a JSON object value (a byte array row), which reads back as the same `String` in expressions; that needs Spin JSON in the engine and fails with an explanation otherwise. For `create`, `update` and `action`, whose result text can be long, the delegate checks for the JSON serializer *before* it calls the service and fails without calling when the engine has none (a failure after the service applied the change would make every job retry repeat it); an engine without Spin therefore cannot use the delegate for these three operations. The connector's output parameters are yours: `${entitiesJson}` is a string variable and fails at the column when the result is long, so map it with Spin, `${S(entitiesJson)}`, or take what you need (`${entities[0].Id}`, `${count}`), or narrow the result with `select` and `maxResults`.

### Errors, retries and idempotency

- **Incidents by default.** A failed call is an exception that reaches the engine (job retries and incident, or the caller of a synchronous start): `ODataApiException` for an answer of the service (with `getHttpStatus()`, `getErrorCode()` and `getErrorCodes()`), `ODataException` for configuration, parameters, an answer that lacks what the operation needs, and transport. Nothing becomes an empty result: a query answer without `value`, a requested `count` without `@odata.count` and a body that is no JSON object are an `ODataException` naming the operation.
- **BPMN errors are opt-in.** `bpmnErrorOn` (a list or a text such as `NOT_FOUND,CONFLICT`) selects failures that are thrown as a BPMN error instead; catch them with an error boundary event (`operaton:errorCodeVariable` and `operaton:errorMessageVariable` read the code and the message):

  | `bpmnErrorOn` | HTTP | BPMN error code |
  |---|---|---|
  | `BAD_REQUEST` | 400 | `ODATA_BAD_REQUEST` |
  | `FORBIDDEN` | 403 | `ODATA_FORBIDDEN` |
  | `NOT_FOUND` | 404 | `ODATA_NOT_FOUND` |
  | `CONFLICT` | 409 | `ODATA_CONFLICT` |
  | `PRECONDITION_FAILED` | 412 | `ODATA_PRECONDITION_FAILED` |
  | `UNPROCESSABLE` | 422 | `ODATA_UNPROCESSABLE` |

  A status not in the table (401, 429, 5xx) never becomes a BPMN error: an unlisted failure stays an incident, so an unhandled business case is never silently dropped.
- **Error messages carry no data.** Incident messages are stored in the engine database and shown in Cockpit. The messages name the service, the operation, the entity set, the HTTP status and the OData error codes (`error.code` and `error.details[].code`, only when they are short machine tokens); never the service's free-text messages, which can echo entity values, never a key or a filter, and never a credential. The engine also stores the stack trace of a failed job, including the causes of an exception, for example the JDK's own exception for a network failure; their messages are not controlled by the connector.
- **Job lock time.** An operation runs inside the job's lock (default 5 minutes). Every operation has one deadline, `max-call-duration` (default 3 minutes), that all its HTTP calls (one per page, a CSRF or token request), retries and waits share; every configured duration must be at most 4 minutes, so a job that waits for the service finishes before its lock expires. An operation that has already created or changed something when the deadline hits is not rolled back.
- **Retries.** HTTP 429 is retried for every operation (the request was not processed): the wait is `Retry-After` (seconds or HTTP date), else `retry-delay` doubling per retry up to `max-retry-wait`; a longer wait, a wait that does not fit into the operation's deadline, or `max-retries` exhausted ends the retries with the `ODataApiException`. HTTP 502, 503 and 504 are retried the same way for `GET` (`read`, `query`, `function`), for `update` without `ifMatch` (the same `PATCH` or `PUT` body gives the same entity) and for `delete` without `ifMatch`; not for `create` and `action` (`POST`) and not for `update` or `delete` with `ifMatch`: a gateway may answer 502, 503 or 504 after the service applied the change, so a repeat with the old ETag answers 412 (for a delete, possibly before it looks for the entity), which cannot be told from a change by somebody else, and the failure of the first attempt is reported instead. A `delete` (without `ifMatch`) whose repeat after a 502, 503 or 504 answers 404 is taken as done: the result has `status` 404 and `alreadyDeleted` `true` (never `NOT_FOUND`, never a BPMN error); a 404 on the first attempt, or after an HTTP 429 (not processed), is a real 404. Other failures, 500 and I/O errors included, are not retried inside the call: the engine's job retries do that.
- **No redirects.** A redirect answer is a failure (HTTP 3xx) and is never followed. A `@odata.nextLink` on another origin than the service root (scheme, host, port) or with user info is refused, so the credentials cannot be sent to another host. A service that repeats a next link is stopped.
- **Never logged.** Passwords, tokens and client secrets are not part of any log line, exception message or `toString()`. `service-root` and `token-url` must be https; http is accepted for `localhost`, `127.0.0.1` and `[::1]` only (local stubs and tests).

## Configuration

Services are configured by name; a call selects one with `service`. Properties of the starter are under `operaton.extensions.connector.odata.` and map one to one onto `ODataPlugin` / `ODataServiceConfig` setters. Configuration is validated at startup (application and engine refuse to start); no network access happens before the first call.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Starter only: `false` switches the auto-configuration off. |
| `default-service` | | The service used when a call names none; optional when exactly one service is configured. |
| `services.<name>.service-root` | | Required: the service root URL, for example `https://acme.crm.dynamics.com/api/data/v9.2`. https only (http for loopback hosts). |
| `services.<name>.authentication` | | Required: `none`, `basic`, `bearer` or `oauth2-client-credentials`. |
| `services.<name>.username`, `password` | | `basic`: required (secret). |
| `services.<name>.token` | | `bearer`: the fixed token (required; secret). |
| `services.<name>.token-url` | | `oauth2-client-credentials`: the token endpoint (required; https). |
| `services.<name>.client-id`, `client-secret` | | `oauth2-client-credentials`: required (secret). |
| `services.<name>.scope` | | `oauth2-client-credentials`: the `scope` of the token request, space separated (Dynamics 365: `https://<org>.crm.dynamics.com/.default`). |
| `services.<name>.token-client-authentication` | `client-secret-post` | How the client authenticates at the token endpoint: `client-secret-post` (id and secret in the form body) or `client-secret-basic` (HTTP basic, SAP XSUAA). The token is cached until 60 s before `expires_in` (an `expires_in` above one day counts as one day) and requested anew once after an HTTP 401. Concurrent calls of one service share one token request (and one CSRF token request); a call that waits for the request of another call waits no longer than the rest of its own `max-call-duration` and then fails, so the job goes to the engine's retry cycle instead of running past its deadline. An answer without `expires_in` (RFC 6749 section 5.1 only recommends it) is cached for 5 minutes; a non-numeric `expires_in` fails the call. |
| `services.<name>.csrf-protection` | `false` | SAP Gateway: fetch an `X-CSRF-Token` with a `GET` of the service root before the first change, send it with every `POST`, `PATCH`, `PUT` and `DELETE`, fetch it anew once after HTTP 403 with `x-csrf-token: Required`; session cookies are kept. |
| `services.<name>.headers.<Name>` | | Fixed headers for every request, for example `sap-client: 100`. Not accepted: the headers the connector manages (`Authorization`, `Cookie`, `Accept`, `Content-Type`, `If-Match`, `Prefer`, `OData-Version`, `X-CSRF-Token`, ...). |
| `services.<name>.max-page-size` | | `Prefer: odata.maxpagesize` of every query, 1 to 100000; absent: the server decides. |
| `services.<name>.max-results` | `1000` | The most entities a query collects over all pages, and the largest `maxResults` a call may ask for; 1 to 100000. |
| `services.<name>.connect-timeout` | `PT10S` | Time allowed to connect. |
| `services.<name>.request-timeout` | `PT30S` | One deadline per HTTP request: connecting, the answer headers and the whole body (or what is left of `max-call-duration`, when that is less). A server that stalls the body is cut off here too. |
| `services.<name>.max-call-duration` | `PT3M` | One deadline for everything an operation does: a query makes one request per page, a change may fetch a CSRF token first, each with its retries and waits. The operation fails when it expires. |
| `services.<name>.max-retries` | `3` | Retries of an HTTP 429 (and of 502, 503, 504 for reads, functions, updates without `ifMatch` and deletes, both without `ifMatch`), 0 to 10. |
| `services.<name>.retry-delay` | `PT1S` | The first wait of a retry without `Retry-After`; doubles per retry. |
| `services.<name>.max-retry-wait` | `PT30S` | The longest wait; a longer `Retry-After` fails the call at once. |
| `services.<name>.string-variable-limit` | `2000` | The longest text the delegate stores as a string variable (2000 is the column width on Oracle, 4000 on the other databases); a longer result text is stored as a JSON object value. 1 to 4000, refused otherwise at startup. |

`operation-timeout` is the former name of `max-call-duration`: it is still honoured and logs a deprecation warning naming the service; setting both fails the start.

Durations are ISO-8601 (`PT30S`) or Spring Boot's short form (`30s`), at most 4 minutes each.

```yaml
operaton:
  extensions:
    connector:
      odata:
        default-service: erp
        services:
          erp:
            service-root: https://erp.acme.example/odata/v4/sales
            authentication: oauth2-client-credentials
            token-url: https://login.acme.example/oauth/token
            client-id: operaton
            client-secret: ${ERP_CLIENT_SECRET:}
            scope: sales
          s4:
            service-root: https://my300000.s4hana.cloud.sap/sap/opu/odata4/sap/api_salesorder/srvd_a2x/sap/salesorder/0001
            authentication: basic
            username: ${S4_USER:}
            password: ${S4_PASSWORD:}
            csrf-protection: true
            headers:
              sap-client: "100"
```

## Tested against

No real SAP, Dynamics 365 or SharePoint system was used: the tests run against WireMock and an embedded engine, and the PostgreSQL of the example. What the tests establish, and what the guidance for each system rests on:

- **OData v4 JSON shapes.** The stub answers have the shapes of the OData v4 specification (`@odata.context`, `@odata.etag`, `value`, `@odata.nextLink`, `@odata.count`, `{"error": {"code", "message", "details"}}`), and Apache Olingo's URI parser reads the requests the connector sends. A vendor's documented response shape was not replayed from a real system.
- **SAP (S/4HANA, SAP Gateway).** Only OData V4 services (`/sap/opu/odata4/...`) fit; OData V2 services (`/sap/opu/odata/...`) are not supported. The CSRF token flow (`csrf-protection: true`: a `GET` of the service root with `X-CSRF-Token: Fetch`, the token on every change, one new fetch after HTTP 403 with `x-csrf-token: Required`, session cookies kept) and a fixed `sap-client` header are tested on WireMock against the behaviour that SAP documents, not against a SAP system. Whether a given S/4HANA API is offered as OData V4 is a property of that API; look it up in the SAP Business Accelerator Hub.
- **Dynamics 365 / Dataverse Web API.** The OAuth 2.0 client credentials flow with a `scope` and the OData v4 requests (`$filter`, `$select`, `$expand`, `If-Match`) are tested on WireMock. Dataverse specifics (alternate keys, `Prefer: odata.include-annotations`, upsert semantics of an update without `If-Match`) are not exercised; the connector does not add them.
- **SharePoint.** Not tested, and no SharePoint endpoint is named in this README or the example. The classic SharePoint REST API (`/_api/web/lists`) is its own dialect and is not covered by the tests; a SharePoint list is reachable only through a service that answers the OData v4 JSON format described above, authenticated with the supported authentications (OAuth 2.0 client credentials, basic, bearer).

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): an order process that finds a customer by name (the name is bound into the `$filter` as a literal), creates the customer when it is new, creates a sales order and releases it with a bound action; a refused release (HTTP 409) is caught by an error boundary event and cancels the order with its ETag. A fake ERP (WireMock) plays the OData service and its OAuth token endpoint.

## Development

```bash
cd connectors/odata   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl odata-connector -am verify -Doperaton.version=2.1.6   # another Operaton minor, pins in compatibility/
```

Tests: unit tests of the literal binding, key predicates and configuration; the operations, authentication, CSRF, paging and retries against WireMock, which answers in the shapes of the OData v4 JSON format; engine tests on an embedded engine (H2, Connect and Spin plugins) that run BPMN with the connector and the delegate; a conformance test in which the URI parser of Apache Olingo reads the requests the connector sends; the example's integration test (PostgreSQL via Testcontainers).

**Sources and attribution.** Written from scratch against the OData v4 specification (OData Version 4.0 Part 1: Protocol, Part 2: URL Conventions, the JSON Format and the ABNF construction rules, OASIS). Apache Olingo (<https://github.com/apache/olingo-odata4>, Apache-2.0) is a test dependency only: its server library's URI parser is the reference for the conformance test; no Olingo code is copied. The structure of the extension (registry, plugin, transport, parameters) follows the other connectors of this repository. One file is ported: `delegate/LongText.java` stores texts over the `string-variable-limit` as JSON object values; it was ported from CIB seven's `AgentResponseImpl` (Apache-2.0, <https://github.com/cibseven/cibseven/tree/main/connect/ai-agent>) and copied from `connectors/ai-llm`; see [NOTICE](NOTICE) and [origin.yml](origin.yml).

**Design decisions** (best guesses made while building; change them in a PR if they do not fit):

- One connector id `odata` with an `operation` parameter (as the Salesforce connector), not one id per operation: the parameter sets are small and the delegate shares them.
- Filter values are bound by placeholders `@name` that the connector replaces itself, not by OData parameter aliases (`?@p1='x'`): aliases are optional in services, and SAP and Dynamics handle them differently. The literal is built from the Java type of the value, strings are always strings; an explicit type (`@id:guid`) is how text becomes another type. Names (entity sets, properties, navigation properties, actions, functions) are identifiers that are checked, not quoted, so they never carry syntax; `$expand` takes names only, `$filter` is the only option with a value language.
- Services are configured under `services.<name>` and a call selects one with `service`; OAuth 2.0 client credentials, basic and bearer are the supported authentications because they cover Dynamics 365 / SharePoint (Entra ID), SAP BTP and SAP Gateway; the CSRF token is opt-in per service because only SAP needs it.
- A `@odata.nextLink` is followed only when it stays on the origin of the service root; a service that sends a link elsewhere fails the query instead of leaking the credentials. `maxResults` is a safety cap, `truncated` is `true` exactly when the service had at least one more entity than the cap allowed: when the cap is reached and a `@odata.nextLink` follows, the connector reads the next page to see whether it holds an entity (one more request in that case).
- `update` sends no `If-Match` unless asked: the connector does not guess whether the service wants an upsert or optimistic concurrency.
- Retries inside a call are limited to what is safe to repeat; everything else is left to the job executor's retries and incidents.
- The tests use WireMock for the service (its answers copied from the shapes in the specification) and Apache Olingo's parser as an independent reader of the connector's requests; an in-process Olingo service was not used because it needs a servlet container and tests the library more than the connector. The example uses WireMock too: a real service needs a licensed ERP system.

**Known limitations.** OData v4 JSON only; no `$batch`, `$search`, `$apply`, delta links, streams, nested `$expand` options, `$metadata` or complex type literals in a `$filter`; enum literals (`Namespace.Enum'Value'`) and binary literals have no Java type mapping (write them into the filter template as text, they are not values); `IEEE754Compatible` string numbers are returned as text as the service sends them; a `key` that contains a `/` is percent-encoded (`%2F`), which some servers and proxies refuse; no client certificate (mTLS) authentication; no proxy configuration beyond the JVM's defaults.
