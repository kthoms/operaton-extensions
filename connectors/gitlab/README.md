# GitLab connector

Creates and updates GitLab issues, adds comments, creates merge requests and runs pipelines, optionally waiting for the result, from BPMN processes.

## When to use

Use it when a process has to act on a GitLab project: open an issue for a blocking defect, comment on an issue or merge request when the situation changes, create a merge request, run the release pipeline of a ref with variables after an approval and learn whether it passed. It calls the GitLab REST API v4 directly with the JDK HTTP client (no GitLab SDK) and authenticates with a personal, project or group access token. It works with gitlab.com and with a self-managed instance (set `base-url`; a private CA is trusted through `trust-store`).

Not for the other direction: events that GitLab pushes to you (a push, a merged merge request, a pipeline status change) start or correlate processes through the [webhook connector](../webhook/). Not for everything in the API: there are no reads of issue lists or repository files, no merges, approvals, branches, releases or GraphQL; call those with the Operaton HTTP connector if you need them. The operations are single REST calls (the pipeline wait is a bounded series of reads), not a Git client.

Semantics that matter for a process: GitLab cannot take part in the engine's transaction, so a service task that is repeated after a lost answer acts twice (a second issue, comment, merge request or pipeline), see [Repeated service tasks and duplicate side effects](#repeated-service-tasks-and-duplicate-side-effects). A wait for a pipeline blocks a job thread; keep it short and poll longer pipelines with a timer, see [Pipelines](#pipelines).

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here, so add it yourself if your application does not have it. The artifact has no other runtime dependencies.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.gitlab</groupId>
  <artifactId>gitlab-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Configure at least one account (see Configuration); the application refuses to start without one, so a project that has the starter on its classpath but no GitLab account must set `operaton.extensions.connector.gitlab.enabled=false`. The starter also registers one delegate bean per operation (`issueCreateDelegate`, `issueUpdateDelegate`, `commentCreateDelegate`, `mrCreateDelegate`, `pipelineRunDelegate`, `pipelineGetDelegate`).

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.gitlab</groupId>
  <artifactId>gitlab-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

```java
GitlabAccountConfig acme = new GitlabAccountConfig();
acme.setToken(System.getenv("GITLAB_TOKEN"));
acme.setDefaultProject("acme/platform");
GitlabConnectorPlugin gitlab = new GitlabConnectorPlugin();
gitlab.setAccounts(Map.of("acme", acme));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(gitlab);
```

**Shared engine / distribution**: put `gitlab-connector-VERSION.jar` into the engine's `lib/`. The plugin's `accounts` are objects, which the engine's `bpm-platform.xml` property mapping (text, int, long, float, boolean only) cannot set, so a shared engine needs a small subclass of `GitlabConnectorPlugin` that builds its account in the constructor from environment variables:

```java
public class EnvGitlabConnectorPlugin extends GitlabConnectorPlugin {
    public EnvGitlabConnectorPlugin() {
        this(System::getenv);
    }

    EnvGitlabConnectorPlugin(UnaryOperator<String> env) {
        GitlabAccountConfig config = new GitlabAccountConfig();
        String url = env.apply("GITLAB_URL");
        if (url != null) {
            config.setBaseUrl(url);
        }
        config.setToken(env.apply("GITLAB_TOKEN"));
        config.setDefaultProject(env.apply("GITLAB_PROJECT"));
        setAccounts(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvGitlabConnectorPlugin</class>
</plugin>
```

Registered like this, with no `<properties>`, the plugin serves the connectors of every deployment of the engine (the test `SharedEnginePluginTest` registers exactly this class). A plain-engine application calls `close()` on the plugin after closing the engine; it stops the one daemon thread that the plugin's registry owns.

**GitLab side**: create an access token for the project (Settings, Access tokens: role Developer or higher, scope `api`), a group token or a personal access token with the scope `api`. The `api` scope is needed for every write operation; a token with only `read_api` can run `gitlab-pipeline-get`. Running a pipeline requires the right to run pipelines for the ref (a protected branch may restrict it to Maintainers), and the pipeline needs a `.gitlab-ci.yml` whose rules let it run for a pipeline created through the API (`CI_PIPELINE_SOURCE == "api"`).

## Usage

All operations take the optional parameters `account` (name of a configured account; the default account when absent; every process model can name every configured account, so give the engine only accounts that all deployed models may use), `project` (the numeric project id or the full path such as `group/subgroup/project`; the account's `default-project` when absent) and `bpmnErrorOn` (see Errors). Parameters marked \* are required. Build structured values (the `variables` of `gitlab-pipeline-run`) as a map, for example from a bean method (`${releaseService.pipelineVariables(version)}`), never by pasting process data into JSON text: a value that contains a quote would break the text or inject further variables. Lists (`labels`, `assigneeIds`) are a list or a text separated by `,` or `;`; `assigneeIds` are numeric user ids. A parameter name that the operation does not know (a typo such as `lables`) fails the call with the list of known names instead of being ignored; this applies to the connectors. A delegate reads all local variables of its task, which include what the engine adds (in a multi-instance activity `loopCounter`, `nrOfInstances`, ... and the loop's element variable), so it ignores names it does not know. For both, a name that looks like a credential or an endpoint (`token`, `url`, `baseUrl`, `apiKey`, `password`, `authorization`, `privateToken`, ...) fails the call: tokens and endpoints are account configuration, never call input.

| Connector id | Parameters | Response parameters |
|---|---|---|
| `gitlab-issue-create` | `title`\*, `description`, `labels`, `assigneeIds`, `confidential` (default `false`), `milestoneId` | `iid`, `issueId`, `webUrl`, `state` |
| `gitlab-issue-update` | `issueIid`\*, and at least one of `title`, `description` (an empty text clears it), `labels` and `assigneeIds` (replace all; an empty list removes all), `stateEvent` (`close`, `reopen`), `confidential`, `milestoneId` | `iid`, `issueId`, `webUrl`, `state` |
| `gitlab-comment-create` | `targetType`\* (`issue` or `merge_request`), `targetIid`\*, `body`\* | `noteId`, `targetType`, `targetIid` |
| `gitlab-mr-create` | `sourceBranch`\*, `targetBranch`\*, `title`\*, `description`, `labels`, `assigneeIds`, `draft` (default `false`; prefixes the title with `Draft: `), `removeSourceBranch`, `squash` | `iid`, `mergeRequestId`, `webUrl`, `state`, `draft` |
| `gitlab-pipeline-run` | `ref`\* (branch or tag), `variables` (map or JSON object; values are sent as text, as `env_var` variables), `waitTimeout` (ISO-8601, default `PT0S`: do not wait), `pollInterval` (ISO-8601, `PT1S` to `PT5M`, default the account's `poll-interval`) | `pipelineId`, `webUrl`, `status`, `ref`, `sha`, `finished`, `successful`, and for a failed or canceled pipeline `failedJobs` (list), `failedJobsJson`, `failedJobCount` |
| `gitlab-pipeline-get` | `pipelineId`\*, `failOnFailure` (default `false`) | as `gitlab-pipeline-run` |

`iid` is the number a user sees (`#42`, `!7`) and the one the update and comment operations take; the `...Id` results are GitLab's global ids. The requests follow the GitLab REST reference: [new issue](https://docs.gitlab.com/ee/api/issues.html#new-issue), [edit an issue](https://docs.gitlab.com/ee/api/issues.html#edit-an-issue), [issue notes](https://docs.gitlab.com/ee/api/notes.html#create-new-issue-note), [merge request notes](https://docs.gitlab.com/ee/api/notes.html#create-new-merge-request-note), [create an MR](https://docs.gitlab.com/ee/api/merge_requests.html#create-mr), [create a pipeline](https://docs.gitlab.com/ee/api/pipelines.html#create-a-new-pipeline), [get a pipeline](https://docs.gitlab.com/ee/api/pipelines.html#get-a-single-pipeline), [pipeline jobs](https://docs.gitlab.com/ee/api/jobs.html#list-pipeline-jobs).

```xml
<bpmn:serviceTask id="createIssue" name="Open defect issue">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="title">${defectTitle}</operaton:inputParameter>
        <operaton:inputParameter name="labels">release-blocker</operaton:inputParameter>
        <operaton:outputParameter name="issueIid">${iid}</operaton:outputParameter>
        <operaton:outputParameter name="issueUrl">${webUrl}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>gitlab-issue-create</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The same through a delegate (parameters from the task's input parameters, results as `<resultPrefix><Name>` variables, default prefix `gitlab`: `gitlabIid`, `gitlabWebUrl`, ...; set the input parameter `resultPrefix` to change it):

```xml
<bpmn:serviceTask id="comment" name="Comment on the issue" operaton:delegateExpression="${commentCreateDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="targetType">issue</operaton:inputParameter>
      <operaton:inputParameter name="targetIid">${issueIid}</operaton:inputParameter>
      <operaton:inputParameter name="body">Release ${version} is out.</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Every operation also exists as a `JavaDelegate` (`io.github.kthoms.operaton.connector.gitlab.delegate.*Delegate`) for `operaton:class`. Only text, number and boolean results become variables; lists are available as their `...Json` text. A result that GitLab's answer must carry but lacks fails the call, except after a confirmed creation (see below).

### Pipelines

`gitlab-pipeline-run` starts a pipeline for `ref` with the given `variables` and returns its status. With a `waitTimeout` it then reads the pipeline every `pollInterval` until it is finished (`success`, `failed`, `canceled` or `skipped`) or the timeout has passed, never longer than the account's `max-pipeline-wait`; a `waitTimeout` above it fails the call before anything is created. `finished` says whether the pipeline reached one of those states, `successful` whether it passed. A pipeline in `manual` or `scheduled` status is not finished: it waits for a person or the clock.

Once GitLab has created the pipeline the call never fails, because a job retry would start a second pipeline: a pipeline that is still running when the wait ends, and a read that fails while waiting (logged at WARN with the context), return the last known status with `finished` `false`. Check `finished` in a gateway.

To end in an incident that names the failing job, read the pipeline with `gitlab-pipeline-get` and `failOnFailure` `true`. It is a read, so retrying it is harmless. A pipeline that ended `failed` or `canceled` then fails the task with a `GitlabPipelineFailedException` (never a BPMN error) whose message names the pipeline, its status and up to 10 failed jobs, for example `gitlab-pipeline-get: pipeline 10 ended with status failed; failed jobs: integration-tests`. Without `failOnFailure` the same facts come back as results (`failedJobs`). Job names are shown with every character other than letters, digits, space and `_ . : / ( ) [ ] -` replaced by `?`.

A wait inside a call holds a job executor thread and the job's lock. Keep `max-pipeline-wait` below the job lock time (the plugin warns at startup when `max-pipeline-wait` plus three request timeouts exceeds it). For a pipeline that takes minutes, run it without a wait, then loop on a timer: wait (`PT30S`), `gitlab-pipeline-get`, gateway on `finished`, as the [example](example/) does, and end with `gitlab-pipeline-get` and `failOnFailure`.

### Errors

Every failure is an exception whose message names the HTTP status, whether it is retryable, GitLab's `x-request-id` (quote it to GitLab support) and the account; it never contains a token, the URL path, or free text from GitLab's answer that could echo project, branch or user names (the incident message is stored in the engine database and shown in Cockpit). GitLab's `message` is quoted only when it is a short plain sentence ("404 Project Not Found"), and validation errors as `field reason` (`title is too long (maximum is 255 characters)`).

*Retryable* (`GitlabApiException.retryable()` is `true`, the message says "retryable"): 408, 429 and every 5xx. *Not retryable*: every other status (400, 401, 403, 404, 409, 422, ...), a failure of the request or the configuration that a retry repeats unchanged. The connector itself retries within one call only what is safe, see Rate limits and retries; the engine's job retry cycle then applies to every failed job, and `failedJobRetryTimeCycle` is how a model stops retrying.

A failure can be handled in the model instead: set `bpmnErrorOn` to a list of `BAD_REQUEST` (400), `FORBIDDEN` (403), `NOT_FOUND` (404), `CONFLICT` (409) and `UNPROCESSABLE` (422). A selected failure is thrown as the BPMN error `GITLAB_<KIND>` (`GITLAB_NOT_FOUND`, ...), caught by an error boundary event with that `errorCode`; use `operaton:errorMessageVariable` to keep the message. Authentication failures (401), rate limits and server errors are never BPMN errors.

**After a confirmed creation.** `gitlab-issue-create`, `gitlab-comment-create`, `gitlab-mr-create` and `gitlab-pipeline-run` act once GitLab has answered 2xx. When that answer cannot be read (an empty body, not JSON, a field of the wrong type), the call does not fail, because a retry would create the object again: it logs a WARN with the operation and the field, and the result parameter that it would have filled is `null` (present with the value `null`, so that a connector's output mapping such as `${iid}` still resolves and the step completes). So `iid`, `issueId`, `webUrl`, `state` (issue), `noteId` (comment), `iid`, `mergeRequestId`, `webUrl`, `state`, `draft` (merge request) and `pipelineId`, `webUrl`, `status`, `ref`, `sha`, `finished`, `successful` (pipeline) can be `null` after a successful call; a model that needs one must handle `null` (a gateway on `${iid == null}`). The update and read operations fail on an unreadable answer, because repeating them is harmless.

### Repeated service tasks and duplicate side effects

A failed service task fails its job, and the engine's job retry cycle runs the task again. The engine rolls its own transaction back, but GitLab cannot be rolled back: when the first call reached GitLab and only its answer was lost (a timeout, a connection reset, a 5xx), the repeated task acts a second time. The connector never repeats such a call itself.

| Operation | After an unknown outcome a repeat... |
|---|---|
| `gitlab-issue-create` | creates a second issue (no idempotency key) |
| `gitlab-comment-create` | adds a second comment |
| `gitlab-mr-create` | fails with 409 when a merge request for the branches exists (`bpmnErrorOn: CONFLICT` routes it) |
| `gitlab-pipeline-run` | starts a second pipeline |
| `gitlab-issue-update`, `gitlab-pipeline-get` | has the same effect as the first call |

For the creating operations set `operaton:failedJobRetryTimeCycle` of the task to a single retry (`R1/PT1M`) so that a human looks at the incident, or look up first and create only when missing (keep the issue `iid` in a process variable).

### Rate limits and retries

GitLab answers HTTP 429 over its rate limits, with `Retry-After` (seconds) and `RateLimit-Reset` (epoch seconds). The connector waits for `Retry-After`, else until `RateLimit-Reset`, else a minute, and retries, up to `max-retries` times, but only when the wait is at most `max-retry-wait` (default 30 seconds). A longer wait fails the call at once with a `GitlabRateLimitedException` that names the reset time (`...the limit resets at 2026-12-06T11:00:00Z, in PT1H`) and the job fails. The connector does not schedule the job for the reset time: the plain engine default is three immediate job retries, which end in an incident inside the same rate-limit window, so give such tasks a `failedJobRetryTimeCycle` whose waits cover the reset (for example `R5/PT15M`), or handle the incident. Rate-limited calls are retried for every method because GitLab did not execute them. Server errors (500, 502, 503, 504, with `Retry-After` honoured when GitLab sends one) and I/O failures are retried only for reads: a `POST` may have been executed, and a repeat would create a second issue or pipeline. Redirects are never followed (the token must not leave the configured host): a renamed project fails with HTTP 301.

`request-timeout` is a deadline for the whole answer, headers and body: a server that sends its headers and then stalls is cut off after `request-timeout` like one that never answers. One connector call takes at most `E = min(max-call-duration, (max-retries + 1) x request-timeout + max-retries x max-retry-wait)`. When that exceeds the job executor's lock time the plugin logs a warning at startup, because another node could then run the same job again and duplicate the issue or pipeline. Answers are read up to 8 MiB; a larger answer fails the call.

**Long texts and the string variable limit.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases. A longer string fails the task when the transaction ends, and a job retry calls GitLab again. Most results are short (URLs, numbers, states, a ref); a very long `ref` or `failedJobsJson` can exceed a low limit. **Delegates** store every text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String`; that needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`), and without it the call fails with an explanation instead of the database error. A delegate that creates something (`gitlab-issue-create`, `gitlab-comment-create`, `gitlab-mr-create`, `gitlab-pipeline-run`) is refused before the call when its result might exceed the limit (a limit below 1100, the bound for `failedJobsJson` of at most 10 job names, a URL, a ref or a SHA; a longer URL is not detected up front) and the engine has no JSON serializer, because a failure to store the result after GitLab created the object would make every retry create it again. **Connectors** cannot do this conversion: an output mapping such as `${failedJobsJson}` unwraps the value to a plain `String`. Map it through Spin, `<operaton:outputParameter name="jobs">${S(failedJobsJson)}</operaton:outputParameter>`, or use the delegate.

## Configuration

Properties of the Spring Boot starter under `operaton.extensions.connector.gitlab.`; the plugin's `GitlabAccountConfig` has the same names as setters. Durations are ISO-8601 (`PT30S`).

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Turns the auto-configuration off. |
| `default-account` | | The account used when a call names none; optional when exactly one account exists. |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit`; with a `GitlabAccountRegistry` passed to the plugin, the third constructor argument. See [Usage](#usage). |
| `accounts.<name>.base-url` | `https://gitlab.com` | The instance root (without `/api/v4`, which is appended); a path prefix of a self-managed instance is kept. https only; http for localhost, or for any host with `allow-insecure-http`. |
| `accounts.<name>.allow-insecure-http` | `false` | Accepts a plain `http` base-url for a host that is not loopback, for a self-managed GitLab on an internal network. **Risk:** every call sends the access token unencrypted, readable by anyone on the network path; a WARN is logged at startup. Prefer https with `trust-store`. |
| `accounts.<name>.token` | | Required. A personal, project or group access token, sent in the `PRIVATE-TOKEN` header; printable ASCII without spaces. Never logged. |
| `accounts.<name>.default-project` | | The project used when a call names none: numeric id or full path. |
| `accounts.<name>.trust-store` | | Path of a trust store with the certificates (or the CA) of a self-managed GitLab; when set, exactly these are trusted instead of the JVM's. Hostname verification stays on. |
| `accounts.<name>.trust-store-password` | | Password of the trust store; only with `trust-store`. Never logged. |
| `accounts.<name>.trust-store-type` | `PKCS12` | Type of the trust store (`PKCS12`, `JKS`). |
| `accounts.<name>.connect-timeout` | `PT10S` | At most `PT10M`. |
| `accounts.<name>.request-timeout` | `PT30S` | Per attempt, for the whole answer including its body; at most `PT10M`. |
| `accounts.<name>.max-retries` | `3` | 0 to 20; 0 turns retries off. |
| `accounts.<name>.max-call-duration` | `PT2M` | The longest one connector call may take across all attempts, including the waits between them: no retry starts when it could not finish inside it (the wait plus one `request-timeout` must still fit). At least `request-timeout`, otherwise the engine refuses to start; at most `PT1H`. |
| `accounts.<name>.retry-delay` | `PT1S` | First wait before a retry of a server error, doubled each time; at most `PT1H`. |
| `accounts.<name>.max-retry-wait` | `PT30S` | The longest wait a call sits out (a wait of exactly this long is served, one second more fails the call at once); at most `PT1H`. |
| `accounts.<name>.poll-interval` | `PT5S` | Default time between two reads of a pipeline that `gitlab-pipeline-run` waits for; `PT1S` to `PT5M`. |
| `accounts.<name>.max-pipeline-wait` | `PT2M` | The longest a call may wait for a pipeline; a larger `waitTimeout` fails the call. `PT0S` forbids waiting; at most `PT1H`. |

The account settings are copied when the engine starts; changing the configuration objects afterwards (or a property rebind) has no effect until the engine restarts. Spring Boot's `/actuator/configprops` masks `token` and `trust-store-password` with its default sanitizing keys; a host with a custom sanitizer must mask them too. Configuration is validated when the engine starts: a missing token, a non-https URL, an invalid project or an unreadable trust store stops the application, not the first process instance. Do not put the token into the model or into process variables; keep it in the environment (`token: ${GITLAB_TOKEN}`).

**What a process author can reach.** Every call goes to the `base-url` of a configured account; a model can choose among the configured accounts and, within one, any project and ref the token may access, but never another host, a URL, a header or a token. The `project` parameter is checked against a numeric id or a path of letters, digits, `-`, `_` and `.` (no `.`/`..` segments) and percent-encoded as one path segment, so it cannot address another API path.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against a protocol-level stub of the GitLab REST API v4 (see Development), not against a particular GitLab version; the endpoints used (issues, notes, merge requests, pipelines, pipeline jobs) are stable v4 endpoints of GitLab 14 and later (the merge request field `draft` needs 14.0 or later).

## Example

[`example/`](example/): a release pipeline. A blocking defect opens a GitLab issue, a release manager approves the release, the process runs the pipeline of a branch with the release version as a variable, waits for it inside the call and then, if it is still running, with a timer loop (a bounded number of times); a failed pipeline ends in an incident that names the failing job, a passed one is announced as a comment on the issue, a declined release is noted on the issue, and an unfinished pipeline or a refused issue goes to a release manager as a task. Run it from `connectors/gitlab` with `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip` and `./mvnw -pl example spring-boot:run` (a WireMock stub stands in for GitLab), or `./mvnw verify` for the integration tests.

## Development

```bash
cd connectors/gitlab   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl gitlab-connector,gitlab-connector-spring-boot-starter -am verify -Doperaton.version=2.0.0   # another Operaton version
```

The unit and engine tests use WireMock as the GitLab API (no real GitLab calls) and an embedded engine with H2; the TLS test makes a throw-away certificate with `keytool`; the example's integration test needs Docker for PostgreSQL. Tokens and passwords in tests are throw-away values.

### Design notes and best-guess decisions

These were made without asking and are open to change:

- **WireMock instead of a GitLab container** (TEST-6 exception for hosted vendor APIs): the GitLab image needs several gigabytes of memory and minutes to start, and the pipeline and error behaviour that matters here (status sequences, 429 headers, validation errors) cannot be provoked on demand in a real instance. The stub bodies are the examples of the GitLab REST reference cited in the code; the headers `Retry-After`, `RateLimit-Reset` and `x-request-id` are those the GitLab documentation names.
- **Shape of the GitHub connector** of this repository: accounts, one connector and one delegate per operation (`gitlab-<resource>-<verb>`) over the same `GitlabAction`, the internal JSON reader, bounded reads, `bpmnErrorOn`. Only a token is supported (no OAuth); `PRIVATE-TOKEN` works for personal, project and group access tokens.
- **`project` instead of owner and repository**, because GitLab addresses a project by id or full path; the path is sent as one percent-encoded segment as GitLab requires.
- **Comments as one operation** `gitlab-comment-create` with `targetType` (`issue` or `merge_request`), because the issue asks for one operation for both and the two REST resources differ only in the path.
- **Pipeline wait never fails after the pipeline exists** (ERR-9), and failing on a failed pipeline is a separate read (`gitlab-pipeline-get` with `failOnFailure`). Reason: the issue wants an incident that names the failing job, and an incident-raising wait inside `gitlab-pipeline-run` would make the job retry start a second pipeline. `max-pipeline-wait` (default `PT2M`) bounds the wait so that it stays under the default job lock time of 5 minutes.
- **Retryability** is information (`GitlabApiException.retryable()`, the message), not behaviour of the engine: a failed job is retried by the engine's cycle whatever the status; models that must not retry 4xx failures use `bpmnErrorOn` or `failedJobRetryTimeCycle`.
- **500 is retried for reads** (the issue asks for 5xx); for writes no status is retried except 429.
- **`draft`** prefixes the merge request title with `Draft: ` (the documented way to create a draft MR through the API) unless the title already starts with a draft marker.
- **Pipeline variables** are always `env_var`; file variables and `inputs` are not offered.
- **Per-call budget and resources:** `max-call-duration` (default `PT2M`) bounds a call across its retries; the thread that cuts off stalled answers is owned by the registry (not static) and stopped by `close()` (the starter's registry bean does it on context close).
- **`allow-insecure-http`** (same name and behaviour as the a2a, mcp and azure-blob connectors) because a self-managed GitLab on an internal network is often plain http; it defaults to `false` and logs a WARN at startup.
- **Unreadable confirmations return `null` results**, not missing ones, so that connector output mappings complete after a confirmed creation (ERR-9).
- **Lists given as text** (`a,b`) must not contain blank entries (`a,,b` fails), like lists given as collections.
- **Long results:** the delegates' text values pass through `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven, Apache-2.0, see `NOTICE` and `origin.yml`); it is the only ported code.
- **Known limitations**: no proxy setting beyond the JVM's, no pagination of list operations (there are none except the failed-jobs list, capped at 10 names), no OAuth, no merge request merge or approval, no GraphQL; each is a feature that was not asked for in the issue.
