# Confluence connector

Creates, reads, updates and searches Confluence pages, adds comments and attachments from BPMN processes (Confluence Cloud and Data Center).

## When to use

Use it when a process has to write to or read from a Confluence space: publish release notes as a page, attach the build report, comment the approval, look for an existing page before creating a duplicate, keep a status page up to date. It calls the Confluence REST APIs directly with the JDK HTTP client (no Atlassian SDK) and supports both flavours:

| | Confluence Cloud | Confluence Data Center / Server |
|---|---|---|
| REST API | v2 (`/wiki/api/v2`) for pages and comments; v1 (`/wiki/rest/api`) for search and attachments, which v2 does not offer | REST API (`/rest/api`; there is no v2) |
| Authentication | account email and API token (basic) | personal access token (bearer) |
| Space of a new page | space id, or space key (looked up) | space key |

Not for everything in Confluence: no deletion of pages, comments or attachments, no replies to comments (only comments on the page), no inline comments, no labels, restrictions or permissions, no space administration, no blog posts, no webhooks (inbound events), no page tree moves, no conversion of other formats (wiki markup, Markdown) to the storage format. If you only need to notify a team, a chat connector is simpler.

**Transaction and retries.** A change in Confluence is not part of the engine transaction. When a job is retried after Confluence confirmed a create, a comment or an upload, the operation is repeated (at-least-once: a second page, comment or attachment, or a refusal for a name already used); an update with `version` is safe to repeat (the second attempt fails with a conflict instead of writing twice). Text results are limited by the `string-variable-limit`. See [Errors, retries and idempotency](#errors-retries-and-idempotency).

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here, so add it yourself if your application does not have it. The artifact has no other runtime dependencies.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.confluence</groupId>
  <artifactId>confluence-connector-spring-boot-starter</artifactId>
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
  <groupId>io.github.kthoms.operaton.connector.confluence</groupId>
  <artifactId>confluence-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

```java
ConfluenceInstanceConfig acme = new ConfluenceInstanceConfig();
acme.setDeployment("cloud");
acme.setBaseUrl("https://acme.atlassian.net");
acme.setEmail("bot@acme.example");
acme.setApiToken(System.getenv("CONFLUENCE_API_TOKEN"));
ConfluenceConnectorPlugin confluence = new ConfluenceConnectorPlugin();
confluence.setInstances(Map.of("acme", acme));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(confluence);
// ... after the engine is closed: confluence.close();
```

**Shared engine / distribution**: put `confluence-connector-VERSION.jar` into the engine's `lib/`. The plugin's `instances` are objects, which the engine's `bpm-platform.xml` property mapping (text, int, long, float, boolean only) cannot set, so a shared engine needs a small subclass of `ConfluenceConnectorPlugin` that builds its instances in the constructor from environment variables, registered in `bpm-platform.xml` by its class name:

```java
public class EnvConfluenceConnectorPlugin extends ConfluenceConnectorPlugin {
    public EnvConfluenceConnectorPlugin() {
        this(System::getenv);
    }

    EnvConfluenceConnectorPlugin(UnaryOperator<String> env) {
        ConfluenceInstanceConfig config = new ConfluenceInstanceConfig();
        config.setDeployment("cloud");
        config.setBaseUrl(env.apply("CONFLUENCE_URL"));
        config.setEmail(env.apply("CONFLUENCE_EMAIL"));
        config.setApiToken(env.apply("CONFLUENCE_API_TOKEN"));
        setInstances(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvConfluenceConnectorPlugin</class>
</plugin>
```

Registered like this, with no `<properties>`, the plugin serves the connectors of every deployment of the engine (the test `SharedEnginePluginTest` registers exactly this class).

**Confluence side**: for Cloud create an API token at <https://id.atlassian.com/manage-profile/security/api-tokens> for a dedicated service account that has exactly the space permissions the process needs (View, Add pages, Add comments, Add attachments, and for updates Edit). For Data Center create a personal access token in the profile of such a user. Put the token in the environment, never in the model or the repository.

## Usage

Every operation is a connector (`operaton:connectorId`) and also a delegate. Parameters are the connector's input parameters; the response parameters are read with output parameters:

```xml
<bpmn:serviceTask id="publish" name="Publish release notes">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="space">DOC</operaton:inputParameter>
        <operaton:inputParameter name="title">Release ${version}</operaton:inputParameter>
        <operaton:inputParameter name="body">${releaseNotes}</operaton:inputParameter>
        <operaton:inputParameter name="bodyFormat">text</operaton:inputParameter>
        <operaton:outputParameter name="notesPageId">${pageId}</operaton:outputParameter>
        <operaton:outputParameter name="notesUrl">${pageUrl}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>confluence-create-page</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

All operations take the optional parameters `instance` (name of a configured instance; the default instance when absent) and `bpmnErrorOn` (see Errors). Parameters marked \* are required. A connector refuses a parameter it does not know, and refuses credentials and endpoints (the names listed under Delegates below) as call input, because those are configuration.

| Connector id | Parameters | Response parameters |
|---|---|---|
| `confluence-create-page` | `space`\* (Cloud: space id or key; Data Center: key), `title`\*, `body` (default empty), `bodyFormat` (`text` or `storage`, default `text`), `parentId` (numeric page id; default: the top of the space) | `pageId`, `title`, `version`, `pageUrl` |
| `confluence-get-page` | `pageId`\* (numeric) | `pageId`, `title`, `status`, `version` (number), `spaceId` (Cloud) or `spaceKey` (Data Center), `parentId`, `body` (storage format), `pageUrl` |
| `confluence-update-page` | `pageId`\*, `title`, `body`, `bodyFormat`, `version` (the version number you read; see below), `versionMessage` (the change note shown in the page history); at least one of `title` and `body` | `pageId`, `title`, `version` (the new one), `pageUrl`, `updated` (`true`) |
| `confluence-search` | `cql`\*, `cqlParameters` (map; values for the `{{name}}` placeholders of `cql`), `maxResults` (default 50, 1 to 1000) | `count`, `truncated` (more content may match than was returned), `ids` (list), `idsJson`, `results` (list of maps with `id`, `type`, `title`, `status`, `spaceKey`, `version`, `url`), `resultsJson` |
| `confluence-add-comment` | `pageId`\*, `comment`\*, `bodyFormat` (`text` or `storage`, default `text`) | `pageId`, `commentId` |
| `confluence-add-attachment` | `pageId`\*, `fileName`\*, `content`\* (a bytes or file variable), `contentType` (default `application/octet-stream`), `comment` (the attachment's comment), `minorEdit` (`true` or `false`; absent: Confluence's default) | `pageId`, `attachmentId`, `fileName`, `size` (bytes sent) |

Notes on the parameters:

- **Body format.** Confluence stores pages and comments in the XHTML-based *storage format* (`<p>`, `<ac:structured-macro>`, ...). With `bodyFormat` `text` (the default) the text is plain: it is escaped, a blank line starts a new paragraph (`<p>`), a line break inside a paragraph becomes `<br/>`, and nothing is interpreted as markup; control characters other than line breaks and tabs, U+FFFE, U+FFFF and unpaired surrogates are refused, because the XML-based storage format cannot hold them. With `bodyFormat` `storage` (explicit) the text is sent as it is, so macros and rich content work, but process data in it is interpreted as XHTML: a value with `<ac:structured-macro>` or other markup (an HTML macro where the site allows it) becomes page content, so escape every value yourself. Use `storage` only for text you control. Other source formats (wiki markup, Markdown) are not converted.
- **Update and version conflicts.** Confluence needs the page's new version number with every update (`current + 1`) and answers HTTP 409 when someone else changed the page in the meantime. Give the `version` you read (`confluence-get-page` returns it) to make the update **conditional**: the update only succeeds when the page is still at that version, else it fails with a conflict that says so (a `ConfluenceApiException` with HTTP status 409, the BPMN error `CONFLUENCE_CONFLICT` when `bpmnErrorOn` selects it) and nothing is written. Without `version` the connector reads the current version itself and writes `current + 1`: the last writer wins, and a concurrent change between the connector's two calls is still caught by Confluence (409). When `title` or `body` is not given, it is taken over from the current page, so give both and `version` to save the read. A title that is already in use in the space is rejected by Confluence as well (an HTTP 4xx failure, not a version conflict).
- **Space.** On Cloud the REST API v2 wants a numeric space id. A numeric `space` is used as it is, anything else is taken for a space key and looked up (one more call; no space of that key is an error). On Data Center `space` is the key.
- **Search.** `cql` is the Confluence Query Language; the connector uses `GET /content/search`, which returns content (pages, blog posts, comments, attachments; restrict with `type = page`). Never concatenate process data into `cql`: a value that contains a quote or a backslash changes what the query selects. Write `{{name}}` placeholders in `cql`, unquoted (a placeholder inside `"..."` or `'...'` is refused, because its value could end the string), and pass the values in `cqlParameters`; each text value becomes one CQL string literal (`\` and `"` escaped, line breaks as `\n`), numbers and booleans are inserted as they are, a value is never scanned for placeholders again, and a placeholder without a value (or a value without a placeholder) fails the call. A text search (`~`) additionally interprets the characters of the search syntax inside the literal, which the binding does not neutralize. The binding keeps a value inside the one text predicate (it cannot add, remove or change other clauses), but within a `~` search the value still steers what matches. Bound every text search with clauses the model controls, for example `space = {{space}} AND type = page AND text ~ {{q}}`, and use `~` only with trusted values (the connector does not escape the search syntax characters, so that wildcards and phrases keep working). The connector pages in steps of 50 until `maxResults` or the end of the results. On Cloud it follows the cursor: each further page is the `_links.next` link of the answer before (a path below `/wiki/rest/api/content/search` of the configured base URL; any other link fails the search and is not followed), so pages have no duplicates or gaps while content changes, and no `_links.next` ends the results. On Data Center it pages with `start`/`limit`: Confluence ends the results by answering without `_links.next` (and, where it sends `totalSize`, with `totalSize` not above what was read); without either signal a page shorter than asked is the last one and a full page is followed up. `truncated` is `true` only when Confluence has more results than `maxResults`; on Data Center, when it does not say, one more entry is requested to find out. A result without `type`, `title` or `_links.webui` (content other than pages) is returned with that member `null`, it does not fail the search.
- **Attachments.** `content` is a bytes variable (`byte[]`) or a file variable (a `FileValue`, which reads as a stream); a text is refused, and so is a path: the connector never reads a file of the host on the word of process data. The content is held in memory and limited to 25 MiB; empty content is refused. `fileName` has no path (no `/` or `\`) and at most 255 characters. Confluence refuses an attachment whose name is already used on the page; to replace one, delete the old one in Confluence first (updating attachments is not supported). The upload is a `multipart/form-data` POST with the header `X-Atlassian-Token: no-check`, which Confluence requires.
- **Long texts and the string variable limit.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the task when the transaction ends, and a job retry repeats the Confluence call. The `body` of `confluence-get-page`, `resultsJson` and `idsJson` can easily be longer. **Delegates** store every text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String`; that needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`), and without it the call fails with an explanation instead of the database error. A delegate that changes Confluence (create, update, comment, attachment) whose result might exceed the limit is refused before the call when the engine has no JSON serializer, because a failure to store the result after Confluence applied the change would make every retry repeat it. The bound is computed from what the result can hold, never from free text such as `body` or `comment`, which does not come back: for create and update it is 255 (the answered texts) + the length of the base URL + 255 (a space key) + 20 + three characters per UTF-8 byte of the title (the title you send, or the fetched title for an update without `title`; the page URL percent-encodes it) + the page id, so about 530 plus the base URL plus 3 times the UTF-8 bytes of the title (an ASCII title of 20 characters adds 60, a 255-character title of 3-byte characters adds 2295, which exceeds the default 2000); for add-comment and add-attachment, whose results hold only ids and the file name, it is 255 (or the length of the page id or file name when longer). On a database other than Oracle you may raise the limit up to 4000. A **connector** that changes Confluence is refused before the call by the same bound when it exceeds `string-variable-limit` (it cannot convert, so Spin does not help; use the delegate or raise the limit). **Connectors** cannot do this conversion: an output mapping such as `${resultsJson}` unwraps the value to a plain `String`. Map JSON results through Spin instead, `<operaton:outputParameter name="results">${S(resultsJson)}</operaton:outputParameter>` (a JSON variable without a length limit), or narrow the result (a smaller `maxResults`) so that it stays below the limit of your database. A long page `body` is storage format text, not JSON: use the delegate for it.
- **Unreadable confirmations.** Once Confluence answers a create, update, comment or upload with a 2xx status, the change is applied and a job retry would repeat it. If the answer then cannot be read (no JSON, or members missing), the operation does not fail: it logs a WARN naming the operation and the status, and the affected result variables stay unset (`pageId`, `title`, `version`, `pageUrl` of create; `title`, `version`, `pageUrl` of update; `commentId`; `attachmentId`, `fileName`). A process that needs them should check for their absence.
- **Results that are lists.** `ids` and `results` are lists in the connector's response; delegates only write text, number and boolean results, so lists are available there as `idsJson` and `resultsJson`. A member that Confluence did not return is `null`, never an invented default.
- **Page URLs** are built from the configured `base-url` and the web path Confluence answers; the host of an answer is never used. The path must start with a single `/` (and hold no control character, space or backslash); anything else (`@evil.example/x`, `.evil.example/x`, `//evil.example/x`) fails a read (`confluence-get-page`, `confluence-search`) and leaves `pageUrl` unset with a WARN after a confirmed change.

**Delegates.** `CreatePageDelegate`, `GetPageDelegate`, `UpdatePageDelegate`, `SearchDelegate`, `AddCommentDelegate` and `AddAttachmentDelegate` (package `io.github.kthoms.operaton.connector.confluence.delegate`) take the same parameters from the service task's input parameters and write the responses as process variables `<resultPrefix><Name>` (default prefix `confluence`: `confluencePageId`, `confluenceVersion`, ...; only text, number and boolean results). The extra parameter `resultPrefix` is delegate-only. Use `operaton:class="io.github.kthoms.operaton.connector.confluence.delegate.CreatePageDelegate"` or, with the starter, `operaton:delegateExpression="${confluenceCreatePageDelegate}"` (`confluenceGetPageDelegate`, `confluenceUpdatePageDelegate`, `confluenceSearchDelegate`, `confluenceAddCommentDelegate`, `confluenceAddAttachmentDelegate`). A delegate reads **all variables local to the execution** as parameters and ignores the ones it does not know, so declare the parameters as input parameters (`operaton:inputOutput`); without it every variable of the scope is a candidate parameter (the same convention as the other delegates of this repository). **Warning:** a process variable that happens to carry one of the parameter names above is picked up silently, for example a business variable `title`, `space`, `body` or `instance` on a task without input parameters changes what the call does. A variable named like a credential or an endpoint fails the task (compared without regard to case: `token`, `apiToken`, `api-token`, `api_token`, `personalAccessToken`, `personal-access-token`, `personal_access_token`, `email`, `username`, `password`, `baseUrl`, `base-url`, `base_url`, `url`, `headers`, `secret`, `authorization`). Always declare the input parameters of a delegate task. A delegate stores every text, number and boolean result as a process variable, and with history level full also in the history: the `title` and `body` of `confluence-get-page` include page data. Where that matters use the connector, whose output parameters name exactly what is stored. The delegate of an operation reads exactly the names in the table above, plus `instance`, `bpmnErrorOn` and `resultPrefix`.

### Errors, retries and idempotency

- **Incidents by default.** A failed call is an exception that reaches the engine (job retries and incident, or the caller of a synchronous start): `ConfluenceApiException` for an answer from Confluence (with `getHttpStatus()` and `getErrorCodes()`), `ConfluenceRateLimitedException` (a `ConfluenceApiException`) for a rate limit that persists, `ConfluenceException` for configuration, parameters, an answer that lacks what the operation needs, and transport. Nothing becomes an empty result: a search answer without `results` or a read answer without `id`, `title`, `status`, `version`, the storage `body` (`body.storage.value`) or, on Data Center, the space key (`space.key`) is a `ConfluenceException` naming the operation. After a change that Confluence confirmed (HTTP 2xx) nothing fails the job, because a retry would repeat the change: an answer without an `id`, an upload answer without exactly one result or a web link that is not a path below the web root are logged as a WARN and the result variables concerned stay unset.
- **BPMN errors are opt-in.** `bpmnErrorOn` (a list or a text such as `NOT_FOUND,CONFLICT`) selects failures that are thrown as a BPMN error instead; catch them with an error boundary event (`operaton:errorCodeVariable` and `operaton:errorMessageVariable` read the code and the message):

  | `bpmnErrorOn` | HTTP | BPMN error code |
  |---|---|---|
  | `BAD_REQUEST` | 400 | `CONFLUENCE_BAD_REQUEST` |
  | `FORBIDDEN` | 403 | `CONFLUENCE_FORBIDDEN` |
  | `NOT_FOUND` | 404 | `CONFLUENCE_NOT_FOUND` |
  | `CONFLICT` | 409 | `CONFLUENCE_CONFLICT` |

  The error message is `Confluence instance '<name>': <METHOD> <resource> failed with HTTP <status> (error codes: <codes>)`, the codes being those Confluence Cloud answers (`INVALID_REQUEST_PARAMETER`, ...; Data Center answers none). Note that Confluence answers 404 for a page the account may not see as well as for one that does not exist. A status not in the table (401, 429, 5xx) never becomes a BPMN error. An unlisted failure stays an incident, so an unhandled business case is never silently dropped.
- **Error messages carry no data.** Incident messages are stored in the engine database and shown in Cockpit. The messages name the instance, the operation, the page id, the HTTP status and the codes Confluence answered (when they are short identifiers); never Confluence's free-text titles and details, which can echo page titles and names, and never a token. The engine also stores the stack trace of a failed job, including the causes of an exception, for example the JDK's own exception for a network failure; their messages are not controlled by the connector.
- **Job lock time.** An operation runs inside the job's lock (default 5 minutes). Every operation has one deadline, `max-call-duration` (default 3 minutes), that all its HTTP calls, retries and waits share: an update (two calls) and a search over many pages stop with a `ConfluenceException` naming the `max-call-duration` when it expires, and a `Retry-After` that does not fit into what is left fails at once. Every configured duration (`connect-timeout`, `request-timeout`, `max-call-duration`, `max-retry-wait`, `retry-delay`) must be at most 4 minutes, so a job that waits for Confluence finishes before its lock expires. An operation that has already created or changed something when the deadline hits is not rolled back in Confluence.
- **Rate limits.** HTTP 429 is retried for every operation: the wait is Confluence's `Retry-After` (seconds or HTTP date), else `retry-delay`; a wait above `max-retry-wait`, or `max-retries` exhausted, ends the retries with a `ConfluenceRateLimitedException`. Other failures, including 5xx and I/O errors, are **not** retried inside the call: the engine's job retries do that, and a repeated create, comment or upload would otherwise duplicate the page, comment or attachment.
- **At least once.** Create, comment and attachment are not idempotent: a job that fails after Confluence accepted the request and is retried by the engine fails because the page title exists already in the space, creates a second comment, or fails on the attachment name that exists already. Search for the page before creating when that matters (as the example does). Update with `version` can be repeated safely: a repeat fails with a conflict when the first one went through.
- **No redirects.** A redirect answer is a failure (HTTP 3xx) and is never followed, so the credentials cannot be sent to another host.
- **Never logged.** API tokens and personal access tokens are not part of any log line, exception message or `toString()`. `base-url` must be https; http is accepted for `localhost`, `127.0.0.1` and `[::1]` only (local stubs and tests).

## Configuration

Instances are configured by name; a call selects one with `instance`. Properties of the starter are under `operaton.extensions.connector.confluence.` and map one to one onto `ConfluenceConnectorPlugin` / `ConfluenceInstanceConfig` setters. Configuration is validated at startup (application and engine refuse to start); no network access happens before the first call.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Starter only: `false` switches the auto-configuration off. |
| `default-instance` | | The instance used when a call names none; optional when exactly one instance is configured. |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit`; with a `ConfluenceInstanceRegistry` passed to the plugin, the third constructor argument. See [Usage](#usage). |
| `instances.<name>.deployment` | | Required: `cloud` or `data-center`. |
| `instances.<name>.base-url` | | Required: the site, for example `https://acme.atlassian.net` (without `/wiki`), or a Data Center with a context path, `https://confluence.acme.example/confluence`. https only (http for loopback hosts). |
| `instances.<name>.email` | | `cloud`: the account email of the API token (required; not allowed for `data-center`). |
| `instances.<name>.api-token` | | `cloud`: the API token (required; secret; not allowed for `data-center`). |
| `instances.<name>.personal-access-token` | | `data-center`: the personal access token (required; secret; not allowed for `cloud`). |
| `instances.<name>.connect-timeout` | `PT10S` | Time allowed to connect. |
| `instances.<name>.request-timeout` | `PT30S` | One deadline per HTTP request: connecting, the answer headers and the whole body (or what is left of `max-call-duration`, when that is less). A server that stalls the body is cut off here too. |
| `instances.<name>.max-call-duration` | `PT3M` | One deadline for everything an operation does: an update makes two calls, a search one per page, each with its retries and waits. The operation fails when it expires. |
| `instances.<name>.max-retries` | `3` | Retries of an HTTP 429 answer, 0 to 10. |
| `instances.<name>.max-retry-wait` | `PT30S` | The longest `Retry-After` that is waited for; a longer request fails the call at once. |
| `instances.<name>.retry-delay` | `PT1S` | The wait after an HTTP 429 without `Retry-After`. |

```yaml
operaton:
  extensions:
    connector:
      confluence:
        default-instance: acme
        instances:
          acme:
            deployment: cloud
            base-url: https://acme.atlassian.net
            email: ${CONFLUENCE_EMAIL:}
            api-token: ${CONFLUENCE_API_TOKEN:}
          onprem:
            deployment: data-center
            base-url: https://confluence.acme.example/confluence
            personal-access-token: ${CONFLUENCE_PAT:}
```

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against an embedded engine (H2) of each version, with WireMock standing in for Confluence. They do not run against a real Confluence; the request and answer shapes follow the Confluence Cloud REST API v2 and v1 and the Data Center REST API documentation.

## Example

[`example/`](example/): a release process that looks for the release notes page of the version, updates it when it exists (with the version it read, so a concurrent edit is a conflict), otherwise creates it, attaches the build report and comments the approval. From `connectors/confluence`: `docker compose -f example/compose.yaml up -d --wait` (PostgreSQL and a fake Confluence), `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify`.

## Development

```bash
cd connectors/confluence   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                              # everything, default Operaton version
./mvnw -B -pl confluence-connector -am verify -Doperaton.version=<version>   # one Operaton version
```

Tested against: WireMock stand-ins that return Confluence-shaped answers (Cloud v2 and v1, Data Center), not a real Confluence: a Confluence site needs an Atlassian account and cannot run in a container here; the request shapes follow the documentation. Tests use WireMock in the JVM (no real Confluence calls, no real tokens): `ConfluenceActionTest` checks the exact requests of every operation for Cloud and Data Center, `ConfluenceFailureTest` the error model, `ConfluenceEngineTest` the connectors and delegates in an embedded engine, `ConfluenceOperationsCoverageTest` that every operation is registered, has a delegate and is documented.

Design notes and best guesses:

- **Long results:** the delegates' text values pass through `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven, Apache-2.0, see `NOTICE`); it is the only ported code. The structure (instance registry, transport with the 429 retry and the operation deadline, error model, delegates) follows the Jira connector of this repository.
- **Plain JDK HTTP and a small JSON reader/writer** instead of the Atlassian SDK or Jackson: no runtime dependencies, no version conflicts with the host's JSON library.
- **Two API roots on Cloud.** Pages and comments use REST API v2; search (`/content/search`, CQL) and the attachment upload exist only in v1, so they use `/wiki/rest/api`. Data Center has one API.
- **Search is `content/search`**, not the general `search` resource: it returns content only (no spaces or users), so every result has an id and a URL.
- **`text` by default, `storage` on request.** Process data is escaped unless `bodyFormat: storage` is given, which sends XHTML (macros included) as it is. A converter for wiki markup or Markdown is out of scope.
- **Update is last-writer-wins unless `version` is given**, the conditional form. Reading the version first is what Confluence's own clients do; making the condition opt-in keeps simple "set this page body" tasks simple while a process that read the page can protect against lost updates. A version conflict (the page is not at the given `version`, or Confluence answers HTTP 409) fails with a message that names the operation, the instance and the page (`confluence-update-page on Confluence instance 'cloud' (page 4711): version conflict ...`); for Confluence's own 409 the original answer is the `cause`.
- **No deletion, no attachment replacement** in this first version: they are destructive or need more API surface (attachment update is a separate resource); the sibling connectors of this repository also start with create, read, update and add operations.
- **Attachment content is in memory, 25 MiB at most** (a constant, `ConfluenceAction.MAX_ATTACHMENT_BYTES`); Confluence's own upload limit (a site setting) applies on top of it. Larger files are better handled by a storage connector.
- **No retries of 5xx or I/O errors inside the call**, to keep create, comment and upload from duplicating; the engine's retry is the mechanism.
- **Bounds on what is parsed.** Answers are limited to 8 MiB, JSON nesting to 64 levels, search results to `maxResults` (at most 1000), attachments to 25 MiB (constants, not configurable in this first version).
- **Not verified**, with what limits the damage:
  - Behaviour against a live Confluence (Cloud or Data Center). Mitigation: the test fixtures follow the vendor documentation, and an answer of another shape fails loudly with a `ConfluenceException` naming the operation and the instance instead of producing an empty result.
  - Data Center versions below 7.9 (personal access tokens). Mitigation: they are unsupported; such a site has no tokens to configure, and a call without valid credentials fails with an HTTP 401 `ConfluenceApiException` (an incident).
  - The attachment size and name limits of a real site. Mitigation: Confluence enforces them and a refusal is an HTTP 4xx `ConfluenceApiException` (an incident, or a BPMN error where `bpmnErrorOn` selects it); the connector's own 25 MiB bound applies first.
