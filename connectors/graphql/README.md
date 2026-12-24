# GraphQL connector

Sends GraphQL queries and mutations with variables to a GraphQL endpoint (GraphQL over HTTP) from BPMN service tasks, maps the `data` to process variables with JSON pointers and turns GraphQL errors, partial data included, into BPMN errors.

## When to use

Use it when a process has to read from or change a system that offers a GraphQL API (a headless CMS, a commerce or ticketing back end, a GitHub-style API, an internal graph gateway): look up a record, decide on it in a gateway, change it with a mutation, and handle "the server refused" as a BPMN error instead of an incident.

- Endpoints, their authentication and timeouts are **configuration** (named endpoints); the model only names the endpoint, so a process model cannot send a request, or a credential, to an address of its own choosing.
- Variables travel as GraphQL **variables**, never spliced into the query text, so a process variable cannot change the query.
- `data` and `errors` of the GraphQL answer are kept apart, so a partial answer (data and errors together) is visible to the process.
- A mutation's effect on the remote system is not part of the engine transaction: a job that is retried or rolled back after the call can send it again (at-least-once); see [Retries and mutations](#retries-and-mutations).

Not for: subscriptions (WebSocket), file uploads (multipart), persisted queries, GET requests, OAuth 2.0 token flows or endpoints that need a client certificate (use an HTTP connector, or put a gateway that adds the token in front), and servers that do not speak GraphQL over HTTP.

## Installation

Maven (embedded engine):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.graphql</groupId>
  <artifactId>graphql-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

**Plain engine**: register the plugin in code (or as a bean in `operaton.cfg.xml`):

```java
processEngineConfiguration.getProcessEnginePlugins().add(new GraphqlPlugin());
```

**Spring Boot**: the starter registers the `GraphqlPlugin` from the properties under
[Configuration](#configuration); set `operaton.extensions.connector.graphql.enabled=false` to switch it off.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.graphql</groupId>
  <artifactId>graphql-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

Add `operaton-engine-plugin-connect` (the Connect plugin of Operaton) to the engine. For results longer than the string-variable limit as JSON values (see [Long results](#long-results)) the engine needs `operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`.

**Shared engine / distribution**: put `graphql-connector-VERSION.jar` into the engine's `lib/` folder (with the Connect plugin, and Spin JSON for long results, as above) and register the plugin in `bpm-platform.xml`. Plugin `<properties>` there are plain text, number and boolean values and cannot describe the endpoint map, so register a small subclass of `GraphqlPlugin` whose constructor builds the endpoints, reading the URL and the token from the environment:

```java
public class EnvGraphqlPlugin extends GraphqlPlugin {
    public EnvGraphqlPlugin() {
        GraphqlEndpointConfig shop = new GraphqlEndpointConfig();
        shop.setUrl(System.getenv("SHOP_GRAPHQL_URL"));
        shop.setAuthentication("bearer");
        shop.setToken(System.getenv("SHOP_GRAPHQL_TOKEN"));
        setEndpoints(Map.of("shop", shop));
        setDefaultEndpoint("shop");
    }
}
```

```xml
<plugin>
  <class>com.example.EnvGraphqlPlugin</class>
</plugin>
```

The class is part of your distribution, not of this jar. `SharedEnginePluginTest` registers such a subclass by its class name, with no properties, on an engine and runs a call through it.

## Usage

### As a connector

```xml
<bpmn:serviceTask id="look-up-customer" name="Look up customer">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="endpoint">backend</operaton:inputParameter>
        <operaton:inputParameter name="query">query FindCustomer($email: String!) { customerByEmail(email: $email) { id name } }</operaton:inputParameter>
        <operaton:inputParameter name="operationName">FindCustomer</operaton:inputParameter>
        <operaton:inputParameter name="variables">
          <operaton:map><operaton:entry key="email">${email}</operaton:entry></operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="resultPointer">/customerByEmail</operaton:inputParameter>
        <operaton:outputParameter name="customerId">${result != null ? result.id : null}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>graphql</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Write the query as constant text and pass values through `variables`. **Do not build the query with `${}` expressions** from process variables: that is string concatenation into the query, which the variables mechanism exists to avoid.

Input parameters:

| Parameter | Required | Meaning |
|---|---|---|
| `query` | yes | The GraphQL document (query or mutation). |
| `endpoint` | no | Name of the configured endpoint; the default endpoint when omitted. |
| `variables` | no | Map of GraphQL variables (JSON values: text, numbers, booleans, maps, lists). |
| `operationName` | no | Which operation of the document to run; a GraphQL name. |
| `resultPointer` | no | [JSON Pointer](https://www.rfc-editor.org/rfc/rfc6901) evaluated against `data`; its value is `result`. |
| `mappings` | no | Map of name to JSON Pointer (against `data`); the values are `mapped`. |
| `bpmnErrorOn` | no | List (or comma separated text) of conditions that become BPMN errors, see [Errors](#errors). Default `ERRORS`. |

Any other parameter is refused, and so is every credential-like name (`token`, `password`, `authorization`, `headers`, `url`, ...): credentials and addresses are configuration.

Output (connector response):

| Name | Meaning |
|---|---|
| `status` | The HTTP status. |
| `hasErrors` | `true` when the answer has a non-empty `errors` list. |
| `data`, `dataJson` | The `data` member (maps, lists, scalars) and its JSON text; `null` when absent. |
| `errors`, `errorsJson` | The `errors` list and its JSON text; an empty list and `[]` when the answer has no `errors`. |
| `result`, `resultJson` | The value at `resultPointer` (all of `data` without a pointer). |
| `mapped`, `mappedJson` | Map of the `mappings` values by name. |

A pointer that does not resolve in a non-null `data` fails loudly (it is a mistake in the model); when `data` is `null` (an error answer) the pointer values are `null`. **Exception: a confirmed mutation.** When the query text contains the word `mutation` and the endpoint answered 2xx, the change was probably applied, and failing the task would make a job retry repeat it. Then a failure to read the answer does not fail the task: a `result`/`resultJson` pointer or a mapping that does not resolve, a `data` or `errors` member of the wrong shape, a body that is not a GraphQL response, or JSON that cannot be written is logged as a WARN (endpoint, HTTP status and the member or mapping name, never a value) and the affected output is **left out**, so the variable stays unset. Names that can be missing after a confirmed mutation: in the connector response `data`, `dataJson`, `hasErrors`, `errors`, `errorsJson`, `result`, `resultJson` and any `mapped` / `mappedJson` entry (only `status` is always present); in the delegate the variables of the same names with the result prefix (`graphqlResult`, `graphqlResultJson`, `graphqlDataJson`, `graphqlErrorsJson`, `graphqlHasErrors`, `graphql<MappingName>`; only `graphqlStatus` is always written), and a variable the engine cannot store is left unset the same way. Test for them in a gateway (`execution.hasVariable('graphqlResult')`) before relying on them. Everything before the 2xx answer (invalid parameters, a pointer with a syntax error, a non-2xx status, a transport failure) and every query fails loudly.

### As a Java delegate

`io.github.kthoms.operaton.connector.graphql.delegate.GraphqlDelegate` (a bean `graphqlDelegate` with the Spring Boot starter) takes the same parameters as input mappings / local variables and writes variables with the prefix `resultPrefix` (default `graphql`): `graphqlStatus`, `graphqlHasErrors`, `graphqlDataJson`, `graphqlErrorsJson`, `graphqlResultJson` and one `graphql<MappingName>` per mapping. `graphqlResult` is written only when the result is a scalar (text, number, boolean, null); an object or list result is available as `graphqlResultJson` only, and objects in mappings are stored as JSON text. A local variable named like a credential or an endpoint (`token`, `password`, `url`, `headers`, ...) fails the task, as in the n8n and Notion connectors; other local variables the connector does not know are ignored. A call whose query contains the word `mutation` needs a JSON serializer for results over the string limit, and fails **before** the call without one: failing before the call avoids sending a mutation that a job retry would then repeat (see [Retries and mutations](#retries-and-mutations); a failure after the call is still retried, at-least-once). A syntax error in `resultPointer` or a mapping pointer also fails before the call.

```xml
<bpmn:serviceTask id="create-account" operaton:delegateExpression="${graphqlDelegate}"/>
```

### Errors

| Situation | Result |
|---|---|
| HTTP 2xx, 400 or 422 with `errors` | Answer with `hasErrors=true`. With `ERRORS` in `bpmnErrorOn` (the default) a BPMN error `GRAPHQL_ERRORS` is thrown; its message is a summary, "N GraphQL error(s); first: <first message>", cut to the string-variable limit, never the error list (servers echo variable values in errors, and the message is stored in runtime and history). The BPMN error carries no result: to read the full `errors` (and partial `data`), set `bpmnErrorOn` to an empty list (without `ERRORS`) and decide in a gateway on `hasErrors`. |
| HTTP 400, 403, 404, 422 | `BAD_REQUEST` and `UNPROCESSABLE` apply only to answers without a GraphQL `errors` list (with one, the row above decides). With `BAD_REQUEST`, `FORBIDDEN`, `NOT_FOUND`, `UNPROCESSABLE` in `bpmnErrorOn`: BPMN error `GRAPHQL_<KIND>`; otherwise an exception. |
| HTTP 401, 5xx, other 4xx, redirects, a body that is not JSON, a body over 16 MiB | Exception (job retries, incident). Never a BPMN error, even if the body contains `errors`: they are not the answer to the operation. |
| Timeout, connection failure | Exception. |
| HTTP 2xx to a call whose query contains `mutation`, but the answer cannot be read or mapped (pointer or mapping that does not resolve, wrong `data` / `errors` shape, not a GraphQL response, a variable that cannot be stored) | The task **completes**; a WARN names endpoint, status and member; the affected result variables are unset (see [As a connector](#as-a-connector)). A BPMN error from `errors` and every failure before the 2xx answer are unchanged. |

Set `bpmnErrorOn` to an empty list to receive `hasErrors` and `errors` in the process and decide in a gateway.

Catch the error in the model with an error boundary event with `errorCode` `GRAPHQL_ERRORS`; the code and message are available as `errorCodeVariable` / `errorMessageVariable`.

### Retries and mutations

Only HTTP 429 is retried inside a call (the `Retry-After` header as seconds or a date, otherwise exponential back-off from `retry-delay`, at most `max-retries` times, never longer than `max-retry-wait` for one wait and `max-call-duration` for the call). HTTP 5xx and timeouts are **not** retried: a mutation is not idempotent and the connector cannot know whether the server applied it. When the job executor retries a failed service task, a mutation may run again (at-least-once): use `asyncBefore` on the service task and an idempotency key in the mutation where the API offers one.

### Long results

A String process variable is limited by `string-variable-limit` (default 2000, the Oracle limit; at most 4000). Longer text in the delegate output is stored as a JSON-typed value (needs Spin). In the connector, read the maps (`data`, `result`) or use `resultPointer` and `mappings` to narrow the answer; read a JSON text with `${S(dataJson)}`.

## Configuration

Endpoints are named; `default-endpoint` is used when a call names none (with exactly one endpoint, that one is the default; with several, set it). Properties of the Spring Boot starter (the plugin has the same settings as setters):

| Property | Default | Meaning |
|---|---|---|
| `operaton.extensions.connector.graphql.enabled` | `true` | Whether the Spring Boot auto-configuration is active. |
| `operaton.extensions.connector.graphql.default-endpoint` | the only endpoint, if there is just one | Endpoint used when a call has none. |
| `...endpoints.<name>.url` | required | The GraphQL endpoint URL: `https`, or `http` for loopback only; no user info, query or fragment. |
| `...endpoints.<name>.authentication` | required | `none`, `basic` or `bearer`. |
| `...endpoints.<name>.username` / `password` | | For `basic`. |
| `...endpoints.<name>.token` | | For `bearer`. |
| `...endpoints.<name>.headers.<Header>` | | Additional fixed headers (for example `X-Tenant`); reserved names (`Host`, `Content-Length`, `Content-Type`, `Authorization` set by `authentication`, ...) are refused. |
| `...endpoints.<name>.connect-timeout` | `10s` | |
| `...endpoints.<name>.request-timeout` | `30s` | One attempt, including reading the body. |
| `...endpoints.<name>.max-call-duration` | `3m` | All attempts and waits of one call; at least `request-timeout`, at most 4 minutes. |
| `...endpoints.<name>.max-retries` | `3` | HTTP 429 retries, 0 to 10. |
| `...endpoints.<name>.retry-delay` | `1s` | First back-off, doubled per retry. |
| `...endpoints.<name>.max-retry-wait` | `30s` | Longest single wait; a longer `Retry-After` fails the call. |
| `...endpoints.<name>.string-variable-limit` | `2000` | 1 to 4000; set it to the `VARCHAR` limit of your database. |

```yaml
operaton:
  extensions:
    connector:
      graphql:
        default-endpoint: shop
        endpoints:
          shop:
            url: https://shop.example.com/graphql
            authentication: bearer
            token: ${SHOP_TOKEN:}
            headers:
              X-Tenant: acme
```

Tokens and passwords come from the environment or a secret store; they are never logged, never in `toString()` and never accepted as call input.

**Security.** The URL is fixed by configuration (a process model cannot choose a host, which rules out SSRF from the model); redirects are not followed (a redirect would carry the credentials elsewhere); the response is read up to 16 MiB and parsed with a nesting limit of 64 levels; error texts do not echo response bodies.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a customer onboarding process that looks a customer up by e-mail (the e-mail is a GraphQL variable), creates an account with a mutation and ends in a rejection when the server answers with GraphQL errors (a BPMN error with the error list). WireMock plays the GraphQL back end.

## Development

```bash
cd connectors/graphql   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl graphql-connector,graphql-connector-spring-boot-starter -am verify -Doperaton.version=2.1.6   # another Operaton minor, pins in compatibility/
```

**Tested against.** GraphQL has no single emulator image to run in a container; graphql-java plays the real server, and the WireMock fixtures follow the GraphQL over HTTP specification. No real GraphQL vendor was used. The tests run against (a) WireMock for the transport (status handling, retries, timeouts, limits, headers, authentication) and (b) a real GraphQL server in the test: graphql-java (MIT, test scope only) behind the JDK `HttpServer`, which executes the documents, validates variables and produces real error shapes, plus engine tests on an embedded engine (H2, Connect and Spin plugins) that run BPMN with the connector and the delegate, and the example on PostgreSQL (Testcontainers). Server-specific behaviour (error `extensions` codes, status codes for validation errors, rate limit headers) of GitHub, Shopify, Hasura and others was not replayed; the status policy below follows the GraphQL over HTTP specification.

**Sources and attribution.** Written from scratch against the GraphQL over HTTP draft specification and RFC 6901. `delegate/LongText.java` is ported from CIB seven (Apache-2.0, via connectors/ai-llm); see `NOTICE` and `origin.yml`.

### Design notes and best-guess decisions

Best guesses made while building; change them in a PR if they do not fit:

- One connector id `graphql`; POST with `Accept: application/graphql-response+json, application/json;q=0.9` and a JSON body of `query`, `variables`, `operationName`.
- Status policy: 2xx, 400 and 422 are GraphQL answers (the specification lets servers answer errors with 4xx); every other status is an exception even when the body has `errors`, so that an authentication failure never looks like a business error in the model.
- BPMN errors are opt-in per condition with `bpmnErrorOn`; the default is `ERRORS`, because the issue asks for the error list as BPMN error. 401, 429 and 5xx are never BPMN errors.
- Only 429 is retried; see [Retries and mutations](#retries-and-mutations).
- Credentials and URLs are configuration only; named endpoints; no redirects; `https` required except loopback.
- ERR-9 (a confirmed effect is not failed afterwards): applied to mutations only, detected by the word `mutation` in the query text. After a 2xx answer to such a call, a failure to read or map the answer is a WARN and the result is left out (see [As a connector](#as-a-connector)), because a job retry would repeat the change. Queries keep failing loudly: a retry of a query is harmless, and a mapping that does not resolve is a mistake in the model that should surface at once.
- Mutations are detected, by the connector (ERR-9) and by the delegate (the serializer check before the call), with the word `mutation` in the query text (`GraphqlClient.mayMutate`; a conservative test: a false positive only demands a serializer earlier and tolerates an unreadable answer).

**Known limitations.** POST only; no GET queries, subscriptions, multipart file uploads, persisted queries, OAuth 2.0 or client certificates. Mitigations: `errors` and `extensions` are not reachable by a `resultPointer` (it addresses `data` only): set `bpmnErrorOn` without `ERRORS` and read `errors` / `errorsJson` from the response (`extensions` is not exposed); to reach other members of `data`, use `mappings` (one pointer per name) or `dataJson`. Batching several operations in one request is not supported: make one call per operation. The JSON parser refuses numbers longer than 1000 characters, or whose exponent expands to more than 1000 digits: select such numbers as strings in the query.
