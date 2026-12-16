# Zendesk connector

Creates, reads, updates and searches Zendesk tickets and adds public or internal comments from BPMN processes.

## When to use

Use it when a process has to work with the tickets of a Zendesk Support account: open a ticket for a customer when a complaint arrives, add a public comment to the customer when the solution is approved, add an internal note for the agents, solve the ticket at the end, or look for an existing ticket before creating a duplicate. It calls the Zendesk Support API (`/api/v2`) directly with the JDK HTTP client (no Zendesk SDK).

Not for everything in Zendesk: no attachments (uploads), no users, organizations, groups or views, no macros or triggers, no ticket merging, no Help Center, no incremental exports and no webhooks (inbound events). Custom ticket fields are supported through the raw `customFields` parameter, by field id. If you only need to notify a team, a chat connector is simpler.

Semantics worth knowing before you use it:

- **At least once.** Creating a ticket and adding a comment are not idempotent. A job that fails after Zendesk accepted the request and is retried by the engine creates a second ticket or comment. Search for a correlating tag or `external_id` before creating (the example does) when that matters. Updating a ticket can be repeated safely. The Zendesk calls are not part of the engine transaction.
- **The result is read after the change.** Once Zendesk has confirmed a change (a 2xx answer), an answer the connector cannot read completely, including an empty or non-JSON body, does not fail the job (a retry would repeat the change): the problem is logged at `WARN` and the result variables that depend on it are **left unset** (not set to `null`). These are `ticketId`, `ticketUrl`, `status` and `createdAt` of `zendesk-create-ticket` (`status` and `createdAt` are also unset when the answer lacks them); `status` and `updatedAt` of `zendesk-update-ticket`; `commentId` and `createdAt` of `zendesk-add-comment`. A process that needs them checks that they are set. Reading operations (`zendesk-get-ticket`, `zendesk-search-tickets`) set a result that Zendesk left empty (an unassigned ticket) to `null`, and fail on an answer they cannot read.
- **Search is bounded.** `zendesk-search-tickets` returns at most `maxResults` tickets (default 25, at most 1000, the limit of the Zendesk search API) and says whether more matched (`truncated`, `total`).
- **Rate limits** are handled: an HTTP 429 answer is retried after Zendesk's `Retry-After` wait, within configured bounds (see [Errors, retries and idempotency](#errors-retries-and-idempotency)).

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here, so add it yourself if your application does not have it. The artifact has no other runtime dependencies.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.zendesk</groupId>
  <artifactId>zendesk-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Configure at least one instance (see Configuration); the application refuses to start without one.

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.zendesk</groupId>
  <artifactId>zendesk-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

```java
ZendeskInstanceConfig acme = new ZendeskInstanceConfig();
acme.setSubdomain("acme");
acme.setEmail("bot@acme.example");
acme.setApiToken(System.getenv("ZENDESK_API_TOKEN"));
ZendeskConnectorPlugin zendesk = new ZendeskConnectorPlugin();
zendesk.setInstances(Map.of("acme", acme));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(zendesk);
// ... after the engine is closed: zendesk.close();
```

**Shared engine / distribution**: put `zendesk-connector-VERSION.jar` into the engine's `lib/`. The plugin's `instances` are objects, which the engine's `bpm-platform.xml` property mapping (text, int, long, float, boolean only) cannot set, so a shared engine needs a small subclass of `ZendeskConnectorPlugin` that builds its instances in the constructor from environment variables, registered in `bpm-platform.xml` by its class name:

```java
public class AcmeZendeskPlugin extends ZendeskConnectorPlugin {
    public AcmeZendeskPlugin() {
        ZendeskInstanceConfig acme = new ZendeskInstanceConfig();
        acme.setSubdomain("acme");
        acme.setEmail(System.getenv("ZENDESK_EMAIL"));
        acme.setApiToken(System.getenv("ZENDESK_API_TOKEN"));
        setInstances(Map.of("acme", acme));
    }
}
```

```xml
<plugin>
  <class>com.acme.AcmeZendeskPlugin</class>
</plugin>
```

**Zendesk side**: enable token access under Admin Center, Apps and integrations, APIs, Zendesk API, and create an API token for a dedicated agent (a service account) that has exactly the permissions the process needs (create and edit tickets, add public and internal comments, search). Or create an OAuth client and obtain an access token with the scope `tickets:write` and `read`. Put the token in the environment, never in the model or the repository.

## Usage

Every operation is a connector (`operaton:connectorId`) and also a delegate. Parameters are the connector's input parameters; the response parameters are read with output parameters:

```xml
<bpmn:serviceTask id="openTicket" name="Open ticket">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="subject">Complaint about order ${orderId}</operaton:inputParameter>
        <operaton:inputParameter name="comment">${complaintText}</operaton:inputParameter>
        <operaton:inputParameter name="requesterEmail">${customerEmail}</operaton:inputParameter>
        <operaton:inputParameter name="priority">high</operaton:inputParameter>
        <operaton:inputParameter name="tags">complaint,order-${orderId}</operaton:inputParameter>
        <operaton:outputParameter name="ticketId">${ticketId}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>zendesk-create-ticket</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

All operations take the optional parameters `instance` (name of a configured instance; the default instance when absent) and `bpmnErrorOn` (see Errors). Parameters marked \* are required. A connector refuses a parameter it does not know, and refuses credentials and endpoints (the names listed under Delegates below) as call input, because those are configuration.

| Connector id | Parameters | Response parameters |
|---|---|---|
| `zendesk-create-ticket` | `subject`\*, `comment`\* (the first comment, the ticket description), `public` (whether that comment is public; default `true`), `requesterEmail`, `requesterName` (needs `requesterEmail`), `priority` (`urgent`, `high`, `normal`, `low`), `type` (`problem`, `incident`, `question`, `task`), `status` (`new`, `open`, `pending`, `hold`, `solved`), `tags` (list or comma-separated text), `customFields`, `assigneeId`, `groupId`, `externalId` | `ticketId`, `ticketUrl`, `status`, `createdAt` |
| `zendesk-get-ticket` | `ticketId`\* | `ticketId`, `ticketUrl`, `subject`, `description` (plain text of the first comment), `status`, `priority`, `type`, `requesterId`, `assigneeId`, `groupId`, `organizationId`, `externalId`, `tags` (list), `tagsJson`, `createdAt`, `updatedAt`, `customFieldsJson` |
| `zendesk-update-ticket` | `ticketId`\*, `subject`, `status`, `priority`, `type`, `assigneeId`, `groupId`, `tags` (replaces all tags), `addTags`, `removeTags`, `customFields` | `ticketId`, `updated` (`true`), `status`, `updatedAt` |
| `zendesk-add-comment` | `ticketId`\*, `comment`\*, `public` (default `true`; `false` adds an internal note), `authorId` | `ticketId`, `commentId`, `public`, `createdAt` |
| `zendesk-search-tickets` | `query` and/or `filter` (a map of search field to value, bound as quoted phrases), `maxResults` (default 25, 1 to 1000), `sortBy` (`created_at`, `updated_at`, `priority`, `status`, `ticket_type`), `sortOrder` (`asc`, `desc`; needs `sortBy`) | `count`, `total`, `truncated`, `ids` (list), `idsJson`, `tickets` (list of maps with `id`, `subject`, `status`, `priority`, `assigneeId`, `requesterId`, `updatedAt`), `ticketsJson` |

Notes on the parameters:

- **Ticket ids** are digits (1 to 18) given as number or text; anything else fails before a request is made, so an id can never change the URL path. `ticketId` and `commentId` are numbers.
- **Text.** `comment`, `subject` and the other texts are sent as plain text (`body`); nothing is interpreted as markup by the connector. A blank `subject`, `comment` or `query` counts as not given and, where it is required, is an error.
- **Status, priority, type.** Case-insensitive; a value outside the lists above is an error that names the allowed ones. `closed` cannot be set through the Zendesk API and is refused.
- **`customFields`.** A map (for example `${customFields}` with a `java.util.Map`) or a JSON object as text, from the numeric id of the ticket field to its value: `{"360001234": "4711"}`. It is sent as the `custom_fields` list of the API. The value is passed as it is, so it has to have the type the field expects.
- **Tags.** `tags` on update replaces all tags of the ticket (an empty text changes nothing); `addTags` and `removeTags` change single tags without touching the others. `tags` cannot be combined with `addTags` or `removeTags`.
- **Search.** The connector sends `type:ticket`, then the fixed `query` text (Zendesk's search syntax, for example `status<solved tags:complaint`), then one term `field:"value"` per entry of `filter`. **Put process values into `filter`, never into `query`:** a filter value is sent as one quoted phrase, and a value that contains a quote, a backslash or a control character, or is blank, is refused before any request, so a customer's text cannot add terms or operators (`x" type:user`). A filter key must be a plain field name (letters, digits, `_`, `.`; not `type`). `query` is fixed model text; a value concatenated into it can change what the search selects. Give `query`, `filter` or both. In BPMN a map is an input parameter with an `operaton:map` (see the example). The result entries must be tickets (`result_type` `ticket`); any other entry fails the call, so a `type:` term in `query` cannot smuggle users or organizations into the result. The query is one URL-encoded parameter. The connector pages with one fixed `per_page` of `min(100, maxResults)` for all pages, because Zendesk computes the offset from `page` and `per_page`, and trims the last page to `maxResults`. `total` is the number of matches that Zendesk reports; `truncated` is `true` when more tickets match than were returned. Zendesk answers at most the first 1000 matches of a query.
- **Long texts and the string variable limit.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the task when the transaction ends, and a job retry repeats the Zendesk call. `subject`, `description`, `ticketsJson` and `customFieldsJson` can easily be longer. **Delegates** store every text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String`; that needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`), and without it the call fails with an explanation instead of the database error. A delegate that changes Zendesk (create, update, add comment) whose result might exceed the limit (a bound of 255 characters per answered text plus the ticket URL and the ticket id, which are echoed; free text such as `comment` or `subject` never comes back from a change and does not count, so only a limit below roughly 300 plus your base URL) is refused before the call when the engine has no JSON serializer, because a failure to store the result after Zendesk applied the change would make every retry repeat it. On a database other than Oracle you may raise the limit up to 4000. **Connectors** cannot do this conversion: an output mapping such as `${ticketsJson}` unwraps the value to a plain `String`. Map JSON results through Spin instead, `<operaton:outputParameter name="tickets">${S(ticketsJson)}</operaton:outputParameter>` (a JSON variable without a length limit; `S(tagsJson)` and `S(customFieldsJson)` likewise), or narrow the result (a smaller `maxResults`) so that it stays below the limit of your database. A long `description` is plain text, not JSON: use the delegate for it.
- **Results that are lists.** `tags`, `ids` and `tickets` are lists in the connector's response; delegates only write text, number and boolean results, so lists are available there as `tagsJson`, `idsJson` and `ticketsJson`. A member that Zendesk did not return (empty such as an unassigned ticket) is `null`, never an invented default.

**Delegates.** `CreateTicketDelegate`, `GetTicketDelegate`, `UpdateTicketDelegate`, `SearchTicketsDelegate` and `AddCommentDelegate` (package `io.github.kthoms.operaton.connector.zendesk.delegate`) take the same parameters from the service task's input parameters and write the responses as process variables `<resultPrefix><Name>` (default prefix `zendesk`: `zendeskTicketId`, `zendeskStatus`, ...; only text, number and boolean results). The extra parameter `resultPrefix` is delegate-only. Use `operaton:class="io.github.kthoms.operaton.connector.zendesk.delegate.CreateTicketDelegate"` or, with the starter, `operaton:delegateExpression="${zendeskCreateTicketDelegate}"` (`zendeskGetTicketDelegate`, `zendeskUpdateTicketDelegate`, `zendeskSearchTicketsDelegate`, `zendeskAddCommentDelegate`). A delegate reads **all variables local to the execution** as parameters and ignores the ones it does not know, so declare the parameters as input parameters (`operaton:inputOutput`); without it every variable of the scope is a candidate parameter (the same convention as the other delegates of this repository). **Warning:** a process variable that happens to carry one of the parameter names above is picked up silently, for example a business variable `tags`, `status`, `instance` or `ticketId` on a task without input parameters changes what the call does. A variable named like a credential or an endpoint fails the task (compared without regard to case: `token`, `apiToken`, `api-token`, `api_token`, `oauthAccessToken`, `oauth-access-token`, `oauth_access_token`, `accessToken`, `access-token`, `access_token`, `subdomain`, `email`, `username`, `password`, `baseUrl`, `base-url`, `base_url`, `url`, `headers`, `secret`, `authorization`). Always declare the input parameters of a delegate task. A delegate stores every text, number and boolean result as a process variable, and with history level full also in the history: `description` and `subject` of `zendesk-get-ticket` and `ticketsJson` of a search include ticket data. Where that matters use the connector, whose output parameters name exactly what is stored. The delegate of an operation reads exactly the names in the table above, plus `instance`, `bpmnErrorOn` and `resultPrefix`.

### Errors, retries and idempotency

- **Incidents by default.** A failed call is an exception that reaches the engine (job retries and incident, or the caller of a synchronous start): `ZendeskApiException` for an answer from Zendesk (with `getHttpStatus()`, `getErrorCode()` and `getRejectedFields()`), `ZendeskRateLimitedException` (a `ZendeskApiException`) for a rate limit that persists, `ZendeskException` for configuration, parameters, an answer that lacks what the operation needs (a ticket answer without a `ticket` object, a search answer without `results`) and transport. Nothing becomes an empty result, except after a confirmed change (see When to use).
- **BPMN errors are opt-in.** `bpmnErrorOn` (a list or a text such as `NOT_FOUND,FORBIDDEN`) selects failures that are thrown as a BPMN error instead; catch them with an error boundary event (`operaton:errorCodeVariable` and `operaton:errorMessageVariable` read the code and the message):

  | `bpmnErrorOn` | HTTP | BPMN error code |
  |---|---|---|
  | `BAD_REQUEST` | 400 | `ZENDESK_BAD_REQUEST` |
  | `FORBIDDEN` | 403 | `ZENDESK_FORBIDDEN` |
  | `NOT_FOUND` | 404 | `ZENDESK_NOT_FOUND` |
  | `CONFLICT` | 409 | `ZENDESK_CONFLICT` |
  | `UNPROCESSABLE` | 422 (validation failure, for example an invalid requester or field value) | `ZENDESK_UNPROCESSABLE` |

  The error message is `Zendesk instance '<name>': <METHOD> <resource> failed with HTTP <status> (error: <code>) (rejected fields: <field names>)`. A status not in the table (401, 429, 5xx) never becomes a BPMN error. An unlisted failure stays an incident, so an unhandled business case is never silently dropped.
- **Error messages carry no data.** Incident messages are stored in the engine database and shown in Cockpit. The messages name the instance, the operation, the ticket id, the HTTP status, Zendesk's short error code (`RecordNotFound`, `RecordInvalid`, when it is a short identifier) and the names of the fields Zendesk rejected (the keys of the `details` object of its answer, when they are short identifiers); never Zendesk's free-text descriptions, which can echo subjects, comments and addresses, and never a token. The engine also stores the stack trace of a failed job, including the causes of an exception, for example the JDK's own exception for a network failure; their messages are not controlled by the connector.
- **Job lock time.** An operation runs inside the job's lock (default 5 minutes). Every operation has one deadline, `max-call-duration` (default 2 minutes), that all its HTTP calls, retries and waits share: a search over many pages stops with a `ZendeskException` naming the `max-call-duration` when it expires, and a `Retry-After` that does not fit into what is left fails at once. `max-call-duration` is at least `request-timeout` and at most 1 hour, and the other durations (`connect-timeout`, `request-timeout`, `max-retry-wait`, `retry-delay`) at most 4 minutes; keep `max-call-duration` below the lock time of your jobs so that a job that waits for Zendesk finishes before its lock expires. An operation that has already changed something when the deadline hits is not rolled back in Zendesk.
- **Rate limits.** HTTP 429 is retried for every operation (Zendesk documents it as a request that was not processed): the wait is Zendesk's `Retry-After` (seconds or HTTP date), else `retry-delay`; a wait above `max-retry-wait`, or `max-retries` exhausted, ends the retries with a `ZendeskRateLimitedException`, so the engine's job retry takes over instead of the job thread sleeping. Other failures, including 5xx and I/O errors, are **not** retried inside the call: the engine's job retries do that, and a repeated create or comment would otherwise duplicate the ticket or comment.
- **At least once.** See When to use: create and comment are not idempotent; update can be repeated safely.
- **No redirects.** A redirect answer is a failure (HTTP 3xx) and is never followed, so the credentials cannot be sent to another host.
- **Answers are size-bounded.** An answer of more than 8 MiB fails the call (`ZendeskException`) instead of being read whole; a JSON answer nested deeper than 64 levels fails with a `ZendeskException`.
- **Never logged.** API tokens and OAuth access tokens are not part of any log line, exception message or `toString()`.
- **What a process author can reach.** Calls go only to the host of the configured instance: `<subdomain>.zendesk.com`, or the `base-url` of the instance. The call input (`ticketId`, texts, `query`) never selects a host; the subdomain is validated as a single host label, a ticket id as digits, and every other value is sent as a JSON body value or a URL-encoded query parameter. `base-url` must be https; http is accepted for loopback hosts (`localhost`, `127.0.0.1`, `[::1]`: local stubs and tests), and for other hosts only with `allow-insecure-http`, which logs a warning at startup.

## Configuration

Instances are configured by name; a call selects one with `instance`. Properties of the starter are under `operaton.extensions.connector.zendesk.` and map one to one onto `ZendeskConnectorPlugin` / `ZendeskInstanceConfig` setters. Configuration is validated at startup (application and engine refuse to start); no network access happens before the first call.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Starter only: `false` switches the auto-configuration off. |
| `default-instance` | | The instance used when a call names none; optional when exactly one instance is configured. |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit`; with a `ZendeskInstanceRegistry` passed to the plugin, the third constructor argument. See [Usage](#usage). |
| `instances.<name>.subdomain` | | The Zendesk subdomain: `acme` for `https://acme.zendesk.com`. Exactly one of `subdomain` and `base-url` is required. |
| `instances.<name>.base-url` | | The account URL for a host that is not `<subdomain>.zendesk.com` (a host-mapped account, a proxy, a stub), for example `https://support.acme.example`. https only (http for loopback hosts, or any host with `allow-insecure-http`). |
| `instances.<name>.email` | | The email of the agent whose API token is used (required with `api-token`). |
| `instances.<name>.api-token` | | The API token (secret). Sent as basic authentication `<email>/token:<token>`. Not allowed together with `oauth-access-token`. |
| `instances.<name>.oauth-access-token` | | An OAuth access token (secret), sent as bearer token. Alternative to `email` and `api-token`; exactly one of the two methods is required. |
| `instances.<name>.allow-insecure-http` | `false` | Accept `http` for a host that is not a loopback address. The credentials and ticket data then travel unencrypted; a warning is logged at startup. Leave it off unless a trusted network or proxy terminates TLS for you. |
| `instances.<name>.connect-timeout` | `PT10S` | Time allowed to connect. |
| `instances.<name>.request-timeout` | `PT30S` | One deadline per HTTP request: connecting, the answer headers and the whole body (or what is left of `max-call-duration`, when that is less). A server that stalls the body is cut off here too. |
| `instances.<name>.max-call-duration` | `PT2M` | One deadline for everything an operation does: a search makes one call per page, each with its retries and waits. The operation fails when it expires. At least `request-timeout`, at most `PT1H`; the engine refuses to start otherwise. |
| `instances.<name>.max-retries` | `3` | Retries of an HTTP 429 answer, 0 to 10. |
| `instances.<name>.max-retry-wait` | `PT30S` | The longest `Retry-After` that is waited for; a longer request fails the call at once. |
| `instances.<name>.retry-delay` | `PT1S` | The wait after an HTTP 429 without `Retry-After`. |

```yaml
operaton:
  extensions:
    connector:
      zendesk:
        default-instance: acme
        instances:
          acme:
            subdomain: acme
            email: ${ZENDESK_EMAIL}
            api-token: ${ZENDESK_API_TOKEN}
          partner:
            subdomain: partner-support
            oauth-access-token: ${ZENDESK_PARTNER_TOKEN}
```

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against an embedded engine (H2) of each version, with WireMock standing in for Zendesk. They do not run against a real Zendesk account; the request and answer shapes follow the Zendesk Support API documentation.

## Example

[`example/`](example/): a complaint process that looks for an existing ticket of the complaint, comments on it when there is one, and otherwise opens a ticket for the customer, waits for the solution to be approved, adds a public comment with the solution to the customer and solves the ticket. From `connectors/zendesk`: `docker compose -f example/compose.yaml up -d --wait` (PostgreSQL and a fake Zendesk), `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify`.

## Development

```bash
cd connectors/zendesk   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                              # everything, default Operaton version
./mvnw -B -pl zendesk-connector -am verify -Doperaton.version=2.1.6   # one Operaton version
```

Tests use WireMock in the JVM (no real Zendesk calls, no real tokens): `ZendeskActionTest` checks the exact requests of every operation, `ZendeskFailureTest` the error model, `ZendeskEngineTest` the connectors and delegates in an embedded engine, `ZendeskOperationsCoverageTest` that every operation is registered, has a delegate and is documented.

Design notes and best-guess decisions:

- **WireMock instead of a container.** Zendesk is a hosted vendor API without an emulator image, so the documented WireMock exception of the test guidelines applies (as for the Jira and ServiceNow connectors). The fixtures follow the Zendesk Support API reference (Tickets, Ticket Comments, Search) at https://developer.zendesk.com/api-reference/ticketing/introduction/ and were not recorded from a real account.
- **Long results:** the delegates' text values pass through `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven, Apache-2.0, see `NOTICE`); it is the only ported code.
- **Plain JDK HTTP and a small JSON reader/writer** (the same as the Jira connector) instead of a Zendesk SDK or Jackson: no runtime dependencies, no version conflicts with the host's JSON library.
- **One connector per operation** (five ids) and a delegate per operation, as the Jira and Microsoft Graph connectors do, so a model shows what a task does. Status, assignee and tags are changed by `zendesk-update-ticket`; comments are a separate operation so that a public or internal comment can be added without touching other fields.
- **A first comment is required on create** (`comment`): the Zendesk API takes the ticket description as the first comment, and a ticket without it is rejected.
- **Search is always restricted to tickets** by the prefix `type:ticket`, since the connector returns tickets; other search objects are out of scope.
- **Ticket ids are numbers in the results** (`ticketId`, `commentId`), as Zendesk returns them; input accepts a number or digits as text.
- **Creating and commenting is retried only on HTTP 429.** No retries of 5xx or I/O errors inside the call, to keep create and comment from duplicating; the engine's job retry is the mechanism.
- **Authentication.** API token (basic, `<email>/token:<token>`) and OAuth access token (bearer) are the two methods of the issue; a refresh of an OAuth token is not done by the connector: the token comes from configuration.
- **A `base-url` next to `subdomain`.** Needed for host-mapped accounts, proxies and the local stub of the example and the tests; exactly one of the two is allowed.
- **Not verified:** behaviour against a live Zendesk account; custom field value types; the `safe_update` conflict check of the Zendesk API (not used).
