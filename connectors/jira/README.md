# Jira connector

Creates, reads, updates, searches, transitions, comments on and assigns Jira issues (Jira Cloud and Data Center) from BPMN processes.

## When to use

Use it when a process has to work with the tickets of a Jira project: open a ticket when something goes wrong and keep it in step with the process, look for an open ticket before creating a duplicate, move a ticket through its workflow when a task is done, comment or assign from a service task. It calls the Jira REST API directly with the JDK HTTP client (no Atlassian SDK) and supports both flavours:

| | Jira Cloud | Jira Data Center / Server |
|---|---|---|
| REST API | v3 (`/rest/api/3`) | v2 (`/rest/api/2`) |
| Authentication | account email and API token (basic) | personal access token (bearer) |
| Descriptions and comments | plain text, converted to Atlassian Document Format | text as it is (wiki markup works) |
| People | `accountId` | username |

Not for everything in Jira: no attachments, no worklogs, no issue links, no sprint or board operations, no webhooks (inbound events), no creation of projects or workflows. Custom fields are supported through the raw `customFields` parameter, not by name. If you only need to notify a team, a chat connector is simpler.

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here, so add it yourself if your application does not have it. The artifact has no other runtime dependencies.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.jira</groupId>
  <artifactId>jira-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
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
  <groupId>io.github.kthoms.operaton.connector.jira</groupId>
  <artifactId>jira-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

```java
JiraInstanceConfig acme = new JiraInstanceConfig();
acme.setDeployment("cloud");
acme.setBaseUrl("https://acme.atlassian.net");
acme.setEmail("bot@acme.example");
acme.setApiToken(System.getenv("JIRA_API_TOKEN"));
JiraConnectorPlugin jira = new JiraConnectorPlugin();
jira.setInstances(Map.of("acme", acme));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(jira);
// ... after the engine is closed: jira.close();
```

**Shared engine / distribution**: put `jira-connector-0.2.0.jar` into the engine's `lib/`. The plugin's `instances` are objects, which the engine's `bpm-platform.xml` property mapping (text, int, long, float, boolean only) cannot set, so a shared engine needs a small subclass of `JiraConnectorPlugin` that builds its instances in the constructor from environment variables, registered in `bpm-platform.xml` by its class name:

```java
public class EnvJiraConnectorPlugin extends JiraConnectorPlugin {
    public EnvJiraConnectorPlugin() {
        this(System::getenv);
    }

    EnvJiraConnectorPlugin(UnaryOperator<String> env) {
        JiraInstanceConfig config = new JiraInstanceConfig();
        config.setDeployment("cloud");
        config.setBaseUrl(env.apply("JIRA_URL"));
        config.setEmail(env.apply("JIRA_EMAIL"));
        config.setApiToken(env.apply("JIRA_API_TOKEN"));
        setInstances(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvJiraConnectorPlugin</class>
</plugin>
```

Registered like this, with no `<properties>`, the plugin serves the connectors of every deployment of the engine (the test `SharedEnginePluginTest` registers exactly this class).

**Jira side**: for Cloud create an API token at <https://id.atlassian.com/manage-profile/security/api-tokens> for a dedicated service account that has exactly the project permissions the process needs (Browse, Create, Edit, Transition, Assign, Add comments). For Data Center create a personal access token in the profile of such a user. Put the token in the environment, never in the model or the repository.

## Usage

Every operation is a connector (`operaton:connectorId`) and also a delegate. Parameters are the connector's input parameters; the response parameters are read with output parameters:

```xml
<bpmn:serviceTask id="createTicket" name="Create ticket">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="project">OPS</operaton:inputParameter>
        <operaton:inputParameter name="issueType">Bug</operaton:inputParameter>
        <operaton:inputParameter name="summary">[${severity}] ${title}</operaton:inputParameter>
        <operaton:inputParameter name="description">${description}</operaton:inputParameter>
        <operaton:inputParameter name="labels">incident-${incidentId}</operaton:inputParameter>
        <operaton:outputParameter name="ticketKey">${issueKey}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>jira-create-issue</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

All operations take the optional parameters `instance` (name of a configured instance; the default instance when absent) and `bpmnErrorOn` (see Errors). Parameters marked \* are required. A connector refuses a parameter it does not know, and refuses credentials and endpoints (the names listed under Delegates below) as call input, because those are configuration.

| Connector id | Parameters | Response parameters |
|---|---|---|
| `jira-create-issue` | `project`\*, `issueType`\* (name, for example `Bug`), `summary`\*, `description`, `priority` (name), `labels` (list or comma-separated text), `components` (names), `assignee` (Cloud: accountId, Data Center: username), `parentKey`, `customFields` | `issueKey`, `issueId`, `issueUrl` |
| `jira-get-issue` | `issueKey`\* (`PROJ-123` or the numeric id), `fields` (list; default: the fields below) | `issueKey`, `issueId`, `issueUrl`, `summary`, `status`, `statusCategory`, `issueType`, `priority`, `assigneeId`, `assigneeName`, `reporterId`, `reporterName`, `project`, `labels` (list), `labelsJson`, `description` (plain text), `resolution`, `created`, `updated`, `fieldsJson` (the requested fields as returned by Jira, for custom fields) |
| `jira-update-issue` | `issueKey`\*, `summary`, `description`, `priority`, `labels` (replaces the labels; an empty list clears them, blank text or null changes nothing), `components`, `customFields`, `notifyUsers` (default `true`; `false` needs the permission to administer the project) | `issueKey`, `updated` (`true`) |
| `jira-search-issues` | `jql`\*, `jqlParameters` (map; values for the `{{name}}` placeholders of `jql`), `maxResults` (default 50, 1 to 1000), `fields` (list; default `summary,status,issuetype,priority,assignee,updated`) | `count`, `total` (Data Center only; Cloud reports none), `truncated` (more issues may match than were returned; on Cloud it is `true` when `maxResults` was reached and Jira offered a next page), `keys` (list), `keysJson`, `issues` (list of maps with `key`, `id`, `summary`, `status`, `issueType`, `priority`, `assigneeId`, `assigneeName`, `updated`), `issuesJson` |
| `jira-transition-issue` | `issueKey`\*, `transition`\* (the name of the workflow transition, case-insensitive), `comment`, `resolution` (name), `customFields` | `issueKey`, `transition`, `transitionId`, `status` (the status the transition leads to) |
| `jira-add-comment` | `issueKey`\*, `comment`\*, `visibilityType` (`role` or `group`), `visibilityValue` (the role or group name; both or none) | `issueKey`, `commentId`, `created` |
| `jira-assign-issue` | `issueKey`\*, `assignee` (Cloud: accountId, Data Center: username) or `unassign` (`true`), exactly one of the two | `issueKey`, `assigned` (boolean), `assignee` |

Notes on the parameters:

- **Text.** `description` and `comment` are plain text. For Cloud it becomes an Atlassian Document Format document: a blank line starts a new paragraph, a line break inside a paragraph becomes a hard break, and nothing is interpreted as markup. For Data Center the text is sent as it is, so wiki markup (`h2. Title`, `*bold*`) works there. A description or comment that is blank is "not given", for a comment that is an error. Reading a Cloud description back (`description` of `jira-get-issue`) keeps text, lists, mentions and code blocks; nodes without a text form (images, media, table structure) are dropped from it, and `fieldsJson` keeps the raw document.
- **Transitions by name.** The connector reads the transitions that are available for the issue right now, picks the one with the given name and posts its id. A name that does not exist for the issue (wrong name, or the issue is in a status the transition does not start from) is an error that lists the available names; two transitions with the same name are an error too. The read and the post are two calls, so a concurrent change of the issue can still fail the post.
- **`customFields`.** A map (for example `${customFields}` with a `java.util.Map`) or a JSON object as text, merged into the `fields` of the request as is: `{"customfield_10010": "REL-1"}`. A field that a named parameter sets already is an error. Cloud's user and rich-text custom fields need the Cloud formats (`{"accountId": ...}`, ADF); that is the caller's job here.
- **Search.** Never concatenate process data into `jql`: a value that contains a quote or a backslash changes what the query selects. Write `{{name}}` placeholders in `jql`, unquoted (a placeholder inside `"..."` or `'...'` is refused, because its value could end the string), and pass the values in `jqlParameters`; each text value becomes one JQL string literal (`\` and `"` escaped, line breaks as `\n`), numbers and booleans are inserted as they are, a value is never scanned for placeholders again, and a placeholder without a value (or a value without a placeholder) fails the call. A text search (`~`) additionally interprets the characters of Lucene query syntax inside the literal, which the binding does not neutralize. The JQL itself is passed to Jira as written. Cloud uses `POST /search/jql` with page tokens; Data Center `POST /search` with `startAt`. The connector pages in steps of 100 until `maxResults` or the end of the results.
- **Long texts and the string variable limit.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the task when the transaction ends, and a job retry repeats the Jira call. `description`, `fieldsJson`, `issuesJson` and `labelsJson` can easily be longer. **Delegates** store every text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String`; that needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`), and without it the call fails with an explanation instead of the database error. A delegate that changes Jira (create, update, transition, comment, assign) whose result might exceed the limit (a bound of 255 characters per answered text plus the browse URL, the issue key and the assignee, which are echoed; free text such as `comment` or `description` never comes back and does not count, so only a limit below roughly 300 plus your base URL) is refused before the call when the engine has no JSON serializer, because a failure to store the result after Jira applied the change would make every retry repeat it. On a database other than Oracle you may raise the limit up to 4000. **Connectors** cannot do this conversion: an output mapping such as `${issuesJson}` unwraps the value to a plain `String`. Map JSON results through Spin instead, `<operaton:outputParameter name="issues">${S(issuesJson)}</operaton:outputParameter>` (a JSON variable without a length limit; `S(fieldsJson)` and `S(labelsJson)` likewise), or narrow the result (`fields`, a smaller `maxResults`) so that it stays below the limit of your database. A long `description` is plain text, not JSON: use the delegate for it.
- **Results that are lists.** `keys`, `issues` and `labels` are lists in the connector's response; delegates only write text, number and boolean results, so lists are available there as `keysJson`, `issuesJson` and `labelsJson`. A field that Jira did not return (not requested, or empty such as an unassigned issue) is `null`, never an invented default.

**Delegates.** `CreateIssueDelegate`, `GetIssueDelegate`, `UpdateIssueDelegate`, `SearchIssuesDelegate`, `TransitionIssueDelegate`, `AddCommentDelegate` and `AssignIssueDelegate` (package `io.github.kthoms.operaton.connector.jira.delegate`) take the same parameters from the service task's input parameters and write the responses as process variables `<resultPrefix><Name>` (default prefix `jira`: `jiraIssueKey`, `jiraStatus`, ...; only text, number and boolean results). The extra parameter `resultPrefix` is delegate-only. Use `operaton:class="io.github.kthoms.operaton.connector.jira.delegate.CreateIssueDelegate"` or, with the starter, `operaton:delegateExpression="${jiraCreateIssueDelegate}"` (`jiraGetIssueDelegate`, `jiraUpdateIssueDelegate`, `jiraSearchIssuesDelegate`, `jiraTransitionIssueDelegate`, `jiraAddCommentDelegate`, `jiraAssignIssueDelegate`). A delegate reads **all variables local to the execution** as parameters and ignores the ones it does not know, so declare the parameters as input parameters (`operaton:inputOutput`); without it every variable of the scope is a candidate parameter (the same convention as the other delegates of this repository). **Warning:** a process variable that happens to carry one of the parameter names above is picked up silently, for example a business variable `project`, `labels`, `instance` or `issueKey` on a task without input parameters changes what the call does. A variable named like a credential or an endpoint fails the task (compared without regard to case: `token`, `apiToken`, `api-token`, `api_token`, `personalAccessToken`, `personal-access-token`, `personal_access_token`, `email`, `username`, `password`, `baseUrl`, `base-url`, `base_url`, `url`, `headers`, `secret`, `authorization`). Always declare the input parameters of a delegate task. A delegate stores every text, number and boolean result as a process variable, and with history level full also in the history: `description`, `summary` and `fieldsJson` of `jira-get-issue` and `issuesJson` of a search include issue data. Where that matters use the connector, whose output parameters name exactly what is stored. The delegate of an operation reads exactly the names in the table above, plus `instance`, `bpmnErrorOn` and `resultPrefix`.

### Errors, retries and idempotency

- **Incidents by default.** A failed call is an exception that reaches the engine (job retries and incident, or the caller of a synchronous start): `JiraApiException` for an answer from Jira (with `getHttpStatus()` and `getRejectedFields()`), `JiraRateLimitedException` (a `JiraApiException`) for a rate limit that persists, `JiraException` for configuration, parameters, an answer that lacks what the operation needs, and transport. Nothing becomes an empty result: a create answer without a `key`, a comment answer without an `id` and a search answer without `issues` are a `JiraException` naming the operation.
- **BPMN errors are opt-in.** `bpmnErrorOn` (a list or a text such as `NOT_FOUND,FORBIDDEN`) selects failures that are thrown as a BPMN error instead; catch them with an error boundary event (`operaton:errorCodeVariable` and `operaton:errorMessageVariable` read the code and the message):

  | `bpmnErrorOn` | HTTP | BPMN error code |
  |---|---|---|
  | `BAD_REQUEST` | 400 | `JIRA_BAD_REQUEST` |
  | `FORBIDDEN` | 403 | `JIRA_FORBIDDEN` |
  | `NOT_FOUND` | 404 | `JIRA_NOT_FOUND` |
  | `CONFLICT` | 409 | `JIRA_CONFLICT` |

  The error message is `Jira instance '<name>': <METHOD> <resource> failed with HTTP <status> (rejected fields: <field ids>)`. Note that Jira answers 404 for an issue the account may not see as well as for one that does not exist. A status not in the table (401, 429, 5xx) never becomes a BPMN error. An unlisted failure stays an incident, so an unhandled business case is never silently dropped.
- **Error messages carry no data.** Incident messages are stored in the engine database and shown in Cockpit. The messages name the instance, the operation, the issue key, the HTTP status and the ids of the fields Jira rejected (the keys of its `errors` object, when they are short identifiers); never Jira's free-text messages, which can echo summaries, comments and names, and never a token. When a transition is not found the message lists the available transition names (workflow configuration read from Jira) but not the requested name. The engine also stores the stack trace of a failed job, including the causes of an exception, for example the JDK's own exception for a network failure; their messages are not controlled by the connector.
- **Job lock time.** An operation runs inside the job's lock (default 5 minutes). Every operation has one deadline, `max-call-duration` (default 3 minutes), that all its HTTP calls, retries and waits share: a transition (two calls) and a search over many pages stop with a `JiraException` naming the `max-call-duration` when it expires, and a `Retry-After` that does not fit into what is left fails at once. Every configured duration (`connect-timeout`, `request-timeout`, `max-call-duration`, `max-retry-wait`, `retry-delay`) must be at most 4 minutes, so a job that waits for Jira finishes before its lock expires. An operation that has already created or changed something when the deadline hits is not rolled back in Jira.
- **Rate limits.** HTTP 429 is retried for every operation (Jira documents it as a request that was not processed): the wait is Jira's `Retry-After` (seconds or HTTP date), else `retry-delay`; a wait above `max-retry-wait`, or `max-retries` exhausted, ends the retries with a `JiraRateLimitedException`. Other failures, including 5xx and I/O errors, are **not** retried inside the call: the engine's job retries do that, and a repeated create or comment would otherwise duplicate the ticket or comment.
- **At least once.** Create and comment are not idempotent: a job that fails after Jira accepted the request and is retried by the engine creates a second issue or comment. Search for a correlating label before creating (as the example does) when that matters. Update, assign and transition can be repeated safely, except that a repeated transition fails when the first one already moved the issue.
- **No redirects.** A redirect answer is a failure (HTTP 3xx) and is never followed, so the credentials cannot be sent to another host.
- **Never logged.** API tokens and personal access tokens are not part of any log line, exception message or `toString()`. `base-url` must be https; http is accepted for `localhost`, `127.0.0.1` and `[::1]` only (local stubs and tests).

## Configuration

Instances are configured by name; a call selects one with `instance`. Properties of the starter are under `operaton.extensions.connector.jira.` and map one to one onto `JiraConnectorPlugin` / `JiraInstanceConfig` setters. Configuration is validated at startup (application and engine refuse to start); no network access happens before the first call.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Starter only: `false` switches the auto-configuration off. |
| `default-instance` | | The instance used when a call names none; optional when exactly one instance is configured. |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit`; with a `JiraInstanceRegistry` passed to the plugin, the third constructor argument. See [Usage](#usage). |
| `instances.<name>.deployment` | | Required: `cloud` or `data-center`. |
| `instances.<name>.base-url` | | Required: the site, for example `https://acme.atlassian.net`, or a Data Center with a context path, `https://jira.acme.example/jira`. https only (http for loopback hosts). |
| `instances.<name>.email` | | `cloud`: the account email of the API token (required; not allowed for `data-center`). |
| `instances.<name>.api-token` | | `cloud`: the API token (required; secret; not allowed for `data-center`). |
| `instances.<name>.personal-access-token` | | `data-center`: the personal access token (required; secret; not allowed for `cloud`). |
| `instances.<name>.connect-timeout` | `PT10S` | Time allowed to connect. |
| `instances.<name>.request-timeout` | `PT30S` | One deadline per HTTP request: connecting, the answer headers and the whole body (or what is left of `max-call-duration`, when that is less). A server that stalls the body is cut off here too. |
| `instances.<name>.max-call-duration` | `PT3M` | One deadline for everything an operation does: a transition makes two calls, a search one per page, each with its retries and waits. The operation fails when it expires. |
| `instances.<name>.max-retries` | `3` | Retries of an HTTP 429 answer, 0 to 10. |
| `instances.<name>.max-retry-wait` | `PT30S` | The longest `Retry-After` that is waited for; a longer request fails the call at once. |
| `instances.<name>.retry-delay` | `PT1S` | The wait after an HTTP 429 without `Retry-After`. |

`operation-timeout` is the former name of `max-call-duration`: it is still honoured and logs a deprecation warning naming the instance; setting both fails the start.

```yaml
operaton:
  extensions:
    connector:
      jira:
        default-instance: acme
        instances:
          acme:
            deployment: cloud
            base-url: https://acme.atlassian.net
            email: ${JIRA_EMAIL:}
            api-token: ${JIRA_API_TOKEN:}
          onprem:
            deployment: data-center
            base-url: https://jira.acme.example/jira
            personal-access-token: ${JIRA_PAT:}
```

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against an embedded engine (H2) of each version, with WireMock standing in for Jira. They do not run against a real Jira; the request and answer shapes follow the Jira Cloud REST API v3 and the Data Center REST API v2 documentation.

## Example

[`example/`](example/): an incident process that looks for an open ticket of the incident, comments on it when there is one, and otherwise creates a ticket, assigns it to the engineer on call, waits for the resolution and closes the ticket with it. From `connectors/jira`: `docker compose -f example/compose.yaml up -d --wait` (PostgreSQL and a fake Jira), `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify`.

## Development

```bash
cd connectors/jira   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                              # everything, default Operaton version
./mvnw -B -pl jira-connector -am verify -Doperaton.version=2.1.6   # one Operaton version
```

Tests use WireMock in the JVM (no real Jira calls, no real tokens): `JiraActionTest` checks the exact requests of every operation for Cloud and Data Center, `JiraFailureTest` the error model, `JiraEngineTest` the connectors and delegates in an embedded engine, `JiraOperationsCoverageTest` that every operation is registered, has a delegate and is documented.

Design notes and best guesses:

- **Long results:** the delegates' text values pass through `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven, Apache-2.0, see `NOTICE`); it is the only ported code.
- **Plain JDK HTTP and a small JSON reader/writer** (the same as the chat connector) instead of the Atlassian SDK or Jackson: no runtime dependencies, no version conflicts with the host's JSON library.
- **API version follows the deployment.** Cloud uses v3 (ADF bodies, `POST /search/jql` because the classic search was removed), Data Center v2.
- **One connector per operation** (seven ids) and a delegate per operation, as the Microsoft Graph connector does, so a model shows what a task does.
- **Assignee ids are passed as they are** (`accountId` on Cloud, username on Data Center): looking users up by email or display name would need a search call whose result can be ambiguous.
- **Transitions are selected by name**, not by id, because ids differ between projects and workflows; names are what a modeler sees in Jira.
- **No retries of 5xx or I/O errors inside the call**, to keep create and comment from duplicating; the engine's retry is the mechanism.
- **Not verified:** behaviour against a live Jira (Cloud or Data Center); custom fields of user or rich-text type; Jira Server versions below 8.14 (personal access tokens).
