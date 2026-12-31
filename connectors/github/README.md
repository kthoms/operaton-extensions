# GitHub connector

Creates and updates GitHub issues, comments, labels and pull requests, reads pull request and commit status, dispatches workflows and creates releases from BPMN processes.

## When to use

Use it when a process has to act on a GitHub repository: open an issue when a step fails, comment on it when the situation changes, add a label, open a pull request, ask whether a pull request is mergeable or a commit's checks are green before releasing, start a `workflow_dispatch` workflow such as a deploy, publish a release. It calls the GitHub REST API directly with the JDK HTTP client (no GitHub SDK) and authenticates with a token or as a GitHub App installation. For GitHub Enterprise Server set `base-url` to `https://<host>/api/v3`.

Not for the other direction: events that GitHub pushes to you (a push, a merged pull request, a new issue) start or correlate processes through the [webhook connector](../webhook/), which verifies GitHub's `X-Hub-Signature-256` and is the counterpart of this one. Not for everything in the API: there are no reads of issue lists or file contents, no reviews, merges, branches or GraphQL; call those with the Operaton HTTP connector if you need them. The operations are single REST calls, not a Git client.

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here, so add it yourself if your application does not have it. The artifact has no other runtime dependencies.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.github</groupId>
  <artifactId>github-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Configure at least one account (see Configuration); the application refuses to start without one, so a project that has the starter on its classpath but no GitHub account must set `operaton.extensions.connector.github.enabled=false`. The starter also registers one delegate bean per operation (`issueCreateDelegate`, `issueUpdateDelegate`, `issueCloseDelegate`, `issueCommentDelegate`, `issueLabelsAddDelegate`, `prCreateDelegate`, `prGetDelegate`, `commitStatusDelegate`, `workflowDispatchDelegate`, `releaseCreateDelegate`).

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.github</groupId>
  <artifactId>github-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

```java
GithubAccountConfig acme = new GithubAccountConfig();
acme.setToken(System.getenv("GITHUB_TOKEN"));
acme.setDefaultOwner("acme");
acme.setDefaultRepo("platform");
GithubConnectorPlugin github = new GithubConnectorPlugin();
github.setAccounts(Map.of("acme", acme));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(github);
```

**Shared engine / distribution**: put `github-connector-0.2.0.jar` into the engine's `lib/`. The plugin's `accounts` are objects, which the engine's `bpm-platform.xml` property mapping (text, int, long, float, boolean only) cannot set, so a shared engine needs a small subclass of `GithubConnectorPlugin` that builds its accounts in the constructor from environment variables, registered in `bpm-platform.xml` by its class name:

```java
public class EnvGithubConnectorPlugin extends GithubConnectorPlugin {
    public EnvGithubConnectorPlugin() {
        this(System::getenv);
    }

    EnvGithubConnectorPlugin(UnaryOperator<String> env) {
        GithubAccountConfig config = new GithubAccountConfig();
        String url = env.apply("GITHUB_API_URL");
        if (url != null) {
            config.setBaseUrl(url);
        }
        config.setToken(env.apply("GITHUB_TOKEN"));
        config.setDefaultOwner(env.apply("GITHUB_OWNER"));
        config.setDefaultRepo(env.apply("GITHUB_REPO"));
        setAccounts(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvGithubConnectorPlugin</class>
</plugin>
```

Registered like this, with no `<properties>`, the plugin serves the connectors of every deployment of the engine (the test `SharedEnginePluginTest` registers exactly this class).

**GitHub side**: either create a fine-grained personal access token (or a classic one), or register a GitHub App, install it on the repositories and note its app id, the installation id (the number in `…/settings/installations/<id>`) and generate a private key. Prefer the App for production: its installation tokens expire after one hour and are renewed by the connector, so no long-lived secret has to be rotated by hand. Permissions needed per operation (repository permissions):

| Operation | Permission |
|---|---|
| issue create, update, close, comment, labels add | Issues: write (comments and labels on a pull request: Pull requests: write) |
| `github-pr-create`, `github-pr-get` | Pull requests: write, read |
| `github-commit-status` | Commit statuses: read and Checks: read |
| `github-workflow-dispatch` | Actions: write |
| `github-release-create` | Contents: write |

## Usage

All operations take the optional parameters `account` (name of a configured account; the default account when absent; every process model can name every configured account, so give the engine only accounts that all deployed models may use), `owner` and `repo` (the repository; the account's `default-owner` and `default-repo` when absent) and `bpmnErrorOn` (see Errors). Parameters marked \* are required. Lists (`labels`, `assignees`) are a list or a text separated by `,` or `;`. A parameter name that the operation does not know (a typo such as `lables`) fails the call with the list of known names instead of being ignored; this applies to the connectors. A delegate reads all local variables of its task, which include what the engine adds (in a multi-instance activity `loopCounter`, `nrOfInstances`, ... and the loop's element variable), so it ignores names it does not know. For both, a name that looks like a credential or an endpoint (`token`, `url`, `baseUrl`, `apiKey`, `password`, `authorization`, `privateKey`, ...) fails the call: tokens, keys and endpoints are account configuration, never call input.

| Connector id | Parameters | Response parameters |
|---|---|---|
| `github-issue-create` | `title`\*, `body`, `labels`, `assignees`, `milestone` (number) | `number`, `issueId`, `htmlUrl`, `state` |
| `github-issue-update` | `issueNumber`\*, and at least one of `title`, `body` (an empty text clears it), `state` (`open`, `closed`), `stateReason` (`completed`, `not_planned`, `duplicate`, `reopened`), `labels` and `assignees` (replace all; an empty list removes all), `milestone` | `number`, `issueId`, `htmlUrl`, `state` |
| `github-issue-close` | `issueNumber`\*, `stateReason` (`completed` default, `not_planned`, `duplicate`) | `number`, `issueId`, `htmlUrl`, `state` |
| `github-issue-comment` | `issueNumber`\* (an issue or a pull request), `body`\* | `commentId`, `htmlUrl` |
| `github-issue-labels-add` | `issueNumber`\*, `labels`\* | `labels` (all labels of the issue, list), `labelsJson`, `labelCount` |
| `github-pr-create` | `title`\*, `head`\* (branch, or `owner:branch` from a fork), `base`\*, `body`, `draft` (default `false`), `maintainerCanModify` | `number`, `pullId`, `htmlUrl`, `state`, `draft`, `headSha` |
| `github-pr-get` | `pullNumber`\* | `number`, `pullId`, `htmlUrl`, `state`, `draft`, `merged`, `mergeable`, `mergeableState`, `title`, `headRef`, `baseRef`, `headSha` |
| `github-commit-status` | `ref`\* (SHA, branch or tag) | `overallState`, `statusState`, `statusCount`, `checksState`, `checkRunsTotal`, `checkRunsFailing`, `checkRunsPending`, `sha` |
| `github-workflow-dispatch` | `workflowId`\* (file name such as `deploy.yml`, or the numeric id), `ref`\* (branch or tag), `inputs` (map or JSON object; values are sent as text) | `dispatched`, `status` |
| `github-release-create` | `tagName`\*, `targetCommitish`, `name`, `body`, `draft`, `prerelease`, `generateReleaseNotes` (all default `false`) | `releaseId`, `tagName`, `name`, `htmlUrl`, `draft`, `prerelease` |

The requests follow the GitHub REST reference (API version 2022-11-28): [create an issue](https://docs.github.com/en/rest/issues/issues#create-an-issue), [update an issue](https://docs.github.com/en/rest/issues/issues#update-an-issue), [create a comment](https://docs.github.com/en/rest/issues/comments#create-an-issue-comment), [add labels](https://docs.github.com/en/rest/issues/labels#add-labels-to-an-issue), [create a pull request](https://docs.github.com/en/rest/pulls/pulls#create-a-pull-request), [get a pull request](https://docs.github.com/en/rest/pulls/pulls#get-a-pull-request), [combined status](https://docs.github.com/en/rest/commits/statuses#get-the-combined-status-for-a-specific-reference), [check runs](https://docs.github.com/en/rest/checks/runs#list-check-runs-for-a-git-reference), [workflow dispatch](https://docs.github.com/en/rest/actions/workflows#create-a-workflow-dispatch-event), [create a release](https://docs.github.com/en/rest/releases/releases#create-a-release).

**`github-pr-get`** answers `mergeable` as `true`, `false` or `null`: GitHub computes mergeability in the background, so `null` means "not known yet, ask again" and never "not mergeable". `merged` is always present.

**`github-commit-status`** combines the legacy commit statuses and the check runs of the Checks API into one answer, because teams use either. `statusState` is GitHub's combined state (`success`, `pending`, `failure`, `error`) or `none` when the commit has no statuses; `checksState` is `failure` when a check run ended `failure`, `timed_out`, `cancelled`, `action_required`, `startup_failure` or `stale`, else `pending` while one has not completed, else `success` (a run that ended `success`, `neutral` or `skipped` counts as success), or `none` without check runs. `overallState` is `failure` when either failed, `pending` when either is pending, `none` when there is nothing, else `success`. Check runs are read page by page up to 1000; a commit with more fails loudly instead of answering from a part.

**`github-workflow-dispatch`** needs a workflow with an `on: workflow_dispatch` trigger. GitHub answers 204 without naming the run it started, so the connector reports `dispatched` and the HTTP `status`; to learn when the run finishes, let the workflow call back or watch it through the [webhook connector](../webhook/) (`workflow_run` events).

```xml
<bpmn:serviceTask id="checkStatus" name="Check commit status">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="ref">${commitSha}</operaton:inputParameter>
        <operaton:outputParameter name="ciState">${overallState}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>github-commit-status</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

**Long texts and the string variable limit.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the task when the transaction ends, and a job retry calls GitHub again. Most results are short (URLs, numbers, states); the ones that can be long are `labelsJson` of `github-issue-labels-add` (an issue can have 100 labels), `title`, `headRef`, `baseRef` of `github-pr-get` and a very long label list. **Delegates** store every text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String`; that needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`), and without it the call fails with an explanation instead of the database error. A delegate that creates something (`github-issue-create`, `github-issue-comment`, `github-pr-create`, `github-release-create`, `github-workflow-dispatch`) is refused before the call when its result might exceed the limit (a limit below 512, the bound for a URL or a SHA, plus the length of the `name` or `tagName` of a release, which `github-release-create` returns as given) and the engine has no JSON serializer, because a failure to store the result after GitHub created the object would make every retry create it again (see [Repeated service tasks and duplicate side effects](#repeated-service-tasks-and-duplicate-side-effects)). `github-issue-labels-add` is repeatable, so it is not refused up front: with a `labelsJson` over the limit and no Spin it fails after the labels were added, and a retry adds the same labels again without changing anything. On a database other than Oracle you may raise the limit up to 4000. **Connectors** cannot do this conversion: an output mapping such as `${labelsJson}` unwraps the value to a plain `String`. Map it through Spin, `<operaton:outputParameter name="labels">${S(labelsJson)}</operaton:outputParameter>` (a JSON variable without a length limit), or use the delegate. `title`, `headRef` and `baseRef` are plain text, not JSON: use the delegate when they can be longer than your database's limit (a pull request title has at most 256 characters, a branch name 255 bytes, so this only matters with a very low limit).

**Delegates.** Every operation also exists as a `JavaDelegate` (`io.github.kthoms.operaton.connector.github.delegate.*Delegate`), for models that prefer `operaton:delegateExpression="${issueCommentDelegate}"` or `operaton:class`. A delegate takes the same parameters, read from the task's input parameters, and writes the response parameters as process variables named `<resultPrefix><Name>` (default prefix `github`: `githubNumber`, `githubHtmlUrl`, ...; set the input parameter `resultPrefix` to change it). Only text, number and boolean results become variables (`name` of `github-release-create` is `null` for a release without a title, the only result that can be `null`; `mergeable` of `github-pr-get` is `null` while GitHub computes it; a field that GitHub's answer must carry but lacks fails the call); lists are available as their `...Json` text.

### Errors

Every failure is an exception whose message names the HTTP status, GitHub's `x-github-request-id` (quote it to GitHub support) and the account; it never contains a token, a JWT, a private key, the URL path or free text from GitHub's answer that could echo repository, branch or user names (the incident message is stored in the engine database and shown in Cockpit). GitHub's `message` is quoted only when it is a short plain sentence ("Not Found", "Validation Failed"), and validation errors as `field: code`. A failed service task fails its job, and the job retry cycle decides what happens next.

A failure can be handled in the model instead: set `bpmnErrorOn` to a list of `BAD_REQUEST` (400), `FORBIDDEN` (403 that is not a rate limit), `NOT_FOUND` (404), `CONFLICT` (409) and `UNPROCESSABLE` (422). A selected failure is thrown as the BPMN error `GITHUB_<KIND>` (`GITHUB_NOT_FOUND`, ...), caught by an error boundary event with that `errorCode`; use `operaton:errorMessageVariable` to keep the message. A creation that GitHub rejects with 422 because the tag, branch or pull request already exists is the typical case. Authentication failures (401), rate limits and server errors are never BPMN errors.

### Repeated service tasks and duplicate side effects

A failed service task fails its job, and the engine's job retry cycle runs the task again. The engine rolls its own transaction back, but GitHub cannot be rolled back: when the first call reached GitHub and only its answer was lost (a timeout, a connection reset, a 5xx), the repeated task acts a second time. The connector never repeats such a call itself.

| Operation | After an unknown outcome a repeat... |
|---|---|
| `github-issue-create` | creates a second issue (no idempotency key) |
| `github-issue-comment` | adds a second comment |
| `github-workflow-dispatch` | starts a second workflow run |
| `github-release-create` | fails with 422 when the tag now exists (`bpmnErrorOn: UNPROCESSABLE` routes it); with an untagged draft it creates a second release |
| `github-pr-create` | fails with 422 when the pull request exists |
| `github-issue-update`, `github-issue-close`, `github-issue-labels-add`, `github-pr-get`, `github-commit-status` | has the same effect as the first call |

For the first three set `operaton:failedJobRetryTimeCycle` of the task to a single retry (`R1/PT1M`) so that a human looks at the incident, or look up first and create only when missing (`github-pr-get`, your own record of the issue number in a process variable).

### Rate limits and retries

GitHub rejects calls over its primary limit (HTTP 403 or 429 with `x-ratelimit-remaining: 0` and `x-ratelimit-reset`) and over its secondary limits (403 or 429 with `retry-after`, or a "rate limit" message). The connector waits for `retry-after`, else until `x-ratelimit-reset`, else the minute GitHub documents, and retries, up to `max-retries` times, but only when the wait is at most `max-retry-wait` (default 30 seconds). A longer wait fails the call at once with a `GithubRateLimitedException` that names the reset time (`...the limit resets at 2026-12-06T11:00:00Z, in PT1H`) and the job fails. The connector does not schedule the job for the reset time: the plain engine default is three immediate job retries, which end in an incident inside the same rate-limit window, so give such tasks a `failedJobRetryTimeCycle` whose waits cover the reset (for example `R5/PT15M`), or handle the incident. Rate-limited calls are retried for every method because GitHub did not execute them. Server errors (502, 503, 504) and I/O failures are retried only for reads: a `POST` may have been executed, and a repeat would create a second issue or release. Redirects are never followed (the token must not leave the configured host): a renamed repository fails with HTTP 301.

`request-timeout` is a deadline for the whole answer, headers and body: a server that sends its headers and then stalls is cut off after `request-timeout` like one that never answers. One HTTP exchange takes at most `E = (max-retries + 1) x request-timeout + max-retries x max-retry-wait`. A call with a token account is one exchange; a call with a GitHub App account can be four (the installation token, the call, and after a 401 a new token and the repeated call), so up to `4 x E`. `max-call-duration` bounds the whole connector call, all of these requests together: the worst case of a call is `min(max-call-duration, E)` for a token account and `min(max-call-duration, 4 x E)` for a GitHub App account. When that exceeds the job executor's lock time the plugin logs a warning at startup, because another node could then run the same job again and duplicate the issue or release.

## Configuration

Properties of the Spring Boot starter under `operaton.extensions.connector.github.`; the plugin's `GithubAccountConfig` has the same names as setters. Durations are ISO-8601 (`PT30S`).

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Turns the auto-configuration off. |
| `default-account` | | The account used when a call names none; optional when exactly one account exists. |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit`; with a `GithubAccountRegistry` passed to the plugin, the third constructor argument. See [Usage](#usage). |
| `accounts.<name>.base-url` | `https://api.github.com` | The API root; `https://<host>/api/v3` for GitHub Enterprise Server. https only (http for localhost). |
| `accounts.<name>.api-version` | `2022-11-28` | Sent as `X-GitHub-Api-Version`. |
| `accounts.<name>.token` | | A personal access, fine-grained or installation token. Exclusive with the App settings. |
| `accounts.<name>.app-id` | | The GitHub App's id or client id (the JWT's `iss`). |
| `accounts.<name>.installation-id` | | The numeric installation id whose token is requested. |
| `accounts.<name>.private-key` | | The App's private key as PEM text (`BEGIN RSA PRIVATE KEY` or `BEGIN PRIVATE KEY`, unencrypted). |
| `accounts.<name>.private-key-file` | | Path of a PEM file; exactly one of `private-key` and `private-key-file`. |
| `accounts.<name>.default-owner` | | The repository owner used when a call names none. |
| `accounts.<name>.default-repo` | | The repository used when a call names none. |
| `accounts.<name>.connect-timeout` | `PT10S` | At most `PT10M`. |
| `accounts.<name>.request-timeout` | `PT30S` | Per attempt, for the whole answer including its body; at most `PT10M`. |
| `accounts.<name>.max-retries` | `3` | 0 to 20; 0 turns retries off. |
| `accounts.<name>.retry-delay` | `PT1S` | First wait before a retry of a server error, doubled each time; at most `PT1H`. |
| `accounts.<name>.max-retry-wait` | `PT30S` | The longest wait a call sits out; longer rate-limit waits fail the call; at most `PT1H`. |
| `accounts.<name>.max-call-duration` | `PT15M` | The longest one connector call may take in all: the installation token request (GitHub App), the API request and its repeat after a rejected token, with the waits between all attempts. No retry or request starts when it could not finish inside it (the wait plus one `request-timeout` must still fit). At least `request-timeout`, otherwise the engine refuses to start; at most `PT1H`. The default is above the worst case of the default retry settings (`4 x E` = 14 minutes for a GitHub App account), so it does not shorten a call that ran before this setting existed. |

The account settings are copied when the engine starts; changing the configuration objects afterwards (or a property rebind) has no effect until the engine restarts. Spring Boot's `/actuator/configprops` masks `token` and `private-key` with its default sanitizing keys; a host with a custom sanitizer must mask them too. Configuration is validated when the engine starts: a missing or contradictory credential, a non-https URL or an unreadable key stops the application, not the first process instance. Do not put the token into the model or into process variables; keep it in the environment (`token: ${GITHUB_TOKEN:}`).

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a release gate. A release is requested for a commit; the process checks its statuses and check runs, opens a blocker issue when a check has failed, otherwise lets a release manager approve, creates the release, dispatches the deploy workflow and comments on the tracking issue. Checks that are still running are asked about again after a pause (a bounded number of times), and a commit without any CI result, or whose checks never finish, goes to a release manager as a task. A tag that already exists is routed to a human through a BPMN error. Run it from `connectors/github` with `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip` and `./mvnw -pl example spring-boot:run` (a WireMock stub stands in for GitHub), or `./mvnw verify` for the integration tests.

## Development

```bash
cd connectors/github   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl github-connector -am verify -Doperaton.version=2.0.0   # another Operaton version
```

The unit and engine tests use WireMock as the GitHub API (no real GitHub calls) and an embedded engine with H2; the example's integration test needs Docker for PostgreSQL. Tokens and private keys in tests are generated throw-away values.

### Design decisions

These were made without asking and are open to change:

- **One connector per operation**, ids `github-<resource>-<verb>`, as in the Microsoft Graph connector, plus one delegate per operation. All of them run the same `GithubAction`, so the parameters and results cannot drift between the two ways of calling.
- **No JSON library and no GitHub SDK.** Requests use `java.net.http.HttpClient` and the small internal JSON reader and writer that the chat and Microsoft Graph connectors also copy; the artifact therefore has no runtime dependency besides the provided Operaton and SLF4J, and no engine-version dependent Jackson.
- **GitHub App tokens.** The JWT (RS256, issued 60 seconds in the past, valid 9 minutes) is signed with the JDK. PKCS#1 keys, as GitHub hands them out, are wrapped into PKCS#8 for the JDK. The installation token is cached and renewed five minutes before `expires_at`; a 401 renews it once and repeats the call. Concurrent calls share one token request; a call that waits for the token request of another call waits no longer than the rest of its own `max-call-duration` and then fails, so the job goes to the engine's retry cycle instead of running past its deadline.
- **Rate limits fail loudly with the reset time** instead of sleeping for minutes inside a job; short waits are served in place.
- **`github-commit-status` merges statuses and check runs** into `overallState` with `none` for "nothing configured" (a branch without CI is not "success").
- **Long results:** the delegates' text values pass through `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven, Apache-2.0, see `NOTICE`); it is the only ported code.
- **Result variables**: lists of objects are not returned; labels come as names, `labelsJson` and `labelCount`.
- **Known limitations**: no TLS trust store setting (use the JVM's `javax.net.ssl.trustStore` for a private CA of a GitHub Enterprise Server), no proxy setting beyond the JVM's, no pagination of list operations (there are none besides check runs), no upload of release assets, no GraphQL.
