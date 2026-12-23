# Agent2Agent (A2A)

Lets Operaton processes talk to AI agents over the [Agent2Agent (A2A) protocol](https://a2a-protocol.org),
in both directions, implementing **A2A 1.0** (JSON-RPC binding):

- **Outbound:** the Connect connector `a2a` (and the JavaDelegate `A2aDelegate`) discovers a remote agent
  from its Agent Card, sends it a message, polls the returned task until it ends and maps the artifacts into
  process variables.
- **Inbound:** the Spring Boot starter serves an Agent Card and a JSON-RPC endpoint that expose selected
  process definitions as A2A skills. A started task *is* the process instance, and its state follows the instance.

## When to use

- A process step should delegate work to an agent that runs elsewhere (research, summarisation, a
  specialist's tool) and needs the answer as process data, with failures routed in BPMN.
- Other agents (or an agent platform) should be able to start and follow your business processes, for
  example an approval, without a bespoke API.

When not to use it:

- Streaming (`SendStreamingMessage`, `SubscribeToTask`), push notifications, the gRPC and HTTP+JSON
  bindings, `ListTasks` and extended Agent Cards are not implemented (the inbound Agent Card says so; the
  outbound side polls). A2A 0.3 agents are not supported: their Agent Card has no `supportedInterfaces`.
- Calling a language model directly: use the AI LLM connector.
- A poll loop holds a job-executor thread for up to `waitTimeout`. Make the task asynchronous
  (`operaton:asyncBefore="true"`) and keep the timeout short, or use `getTask` from a timer loop for long jobs.

## Installation

Spring Boot (registers the plugin and the endpoint):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.a2a</groupId>
  <artifactId>a2a-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
<!-- Connect runs the connector (not needed for the delegate) -->
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Embedded or shared engine: depend on `a2a-connector`, register
`io.github.kthoms.operaton.connector.a2a.A2aPlugin` as a process engine plugin (with its `connections`) and,
for the connector, the Connect plugin. The inbound side outside Spring Boot: construct `A2aServer` with the
engine and an `A2aServerConfig` and call `handle(body, headers)` / `agentCard(url)` from your own servlet.

## Usage

### Calling an agent

```xml
<serviceTask id="Task_Research" name="Delegate research to remote agent" operaton:asyncBefore="true">
  <extensionElements>
    <operaton:connector>
      <operaton:connectorId>a2a</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="connection">research</operaton:inputParameter>
        <operaton:inputParameter name="message">Summarize the market for ${topic}</operaton:inputParameter>
        <operaton:inputParameter name="waitTimeout">PT2M</operaton:inputParameter>
        <operaton:outputParameter name="research">${text}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

`connection` names a configured connection (URL and credentials); `url` instead calls an agent without
credentials, and only if the URL is covered by the plugin's `allowed-urls` (see Configuration; with the default,
an empty list, every `url` call is refused, so a process variable cannot send the engine to an arbitrary host).
The agent's Agent Card is read from `<url>/.well-known/agent-card.json` (a URL ending in `.json`
is the card itself); the first `JSONRPC` interface with protocol version `1.0` is used.

| Operation (`operation`) | What it does |
|---|---|
| `send` (default) | `SendMessage` with `returnImmediately=true`, then `GetTask` every `pollInterval` until the task is final or needs input, at most `waitTimeout`. |
| `getTask` | One `GetTask` for `taskId`; no waiting, no error mapping (read the `state` output). For timer-driven polling. |
| `cancelTask` | `CancelTask` for `taskId`. |

Inputs (literals or expressions): `connection` or `url` (exactly one); `message` (text part); `data` (a map or
JSON string, sent as a data part); `parts` (list of maps with exactly one of `text`, `url`, `raw` (base64),
`data`, plus `mediaType`, `filename`, `metadata`); `contextId` and `taskId` (continue a conversation or answer an
input-required task); `referenceTaskIds`; `messageId` (default: a UUID derived from the job id and the activity id when the task runs in a job, so
a retried job re-sends the same id and an agent that deduplicates by `messageId` does not start a second task; outside
a job it is derived from the activity instance, so every execution sends a new id; a loop without `asyncBefore` on the
task repeats the id inside one job, so set `asyncBefore` on a task in a loop or pass an explicit `messageId`); `metadata` (map or JSON string; an A2A agent offering several skills
usually reads `skillId` from it); `acceptedOutputModes`; `historyLength`; `headers` (extra non-secret headers);
`waitTimeout` and `pollInterval` (ISO-8601 durations); `onAgentFailure`; `errorVariablePrefix` (default `a2a`).

Outputs: `responseType` (`task` or `message`), `taskId`, `contextId`, `state` (`COMPLETED`, `WORKING`, ...; null
for a direct message), `text` (the artifacts' text, else the status message's), `statusMessage`, `artifactText`,
`artifacts` (JSON array as a string), `task` (the whole task as a JSON string). Absent values are null. An output
longer than `max-result-chars` fails the call.

#### Long texts and the string variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the task when the transaction ends, and a job retry calls the agent again. An agent's answer (`text`, `artifacts`, `task`) is easily longer, and `max-result-chars` (default 1,000,000) only bounds it far above that.

- **The delegate** stores every text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the engine) as an object value in the JSON data format, which reads back as the same `String`. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`); without it the call fails with an explanation instead of the database error. `send` and `cancelTask` change the agent's task, so with `max-result-chars` above the limit they are refused **before** the call when the engine has no JSON serializer (a failure to store the answer afterwards would make every retry repeat the call); the message names what to do: add Spin, raise `string-variable-limit` to at least `max-result-chars` (at most 4000), or lower `max-result-chars` to at most the limit. `getTask` is a read and is never refused. On a database other than Oracle you may raise the limit up to 4000.
- **The error variables** (`a2aStatusMessage` and the ids, see below) use the same conversion. When one cannot be stored (no JSON serializer), the agent's outcome is still raised, as an incident that names the BPMN error it could not raise and why, instead of being hidden.
- **The connector** cannot do this conversion: an output mapping such as `${text}` unwraps the value to a plain `String`, and there is no `resultVariable` parameter. Map long results through Spin instead, `<operaton:outputParameter name="papers">${S(artifacts)}</operaton:outputParameter>` (a JSON variable without a length limit; `S(task)` likewise, `artifacts` and `task` are JSON), use the delegate for a long free-text `text`, or ask the agent for less (`acceptedOutputModes`, `historyLength`).
- **The inbound server** stores the process variables it creates from a message (`a2aText`, `a2aData`, `a2aMessage`, `a2aContextId`, ...) the same way, with `server.string-variable-limit` (default: the value of `string-variable-limit`, 2000 unless set; the Spring Boot starter applies that default, the plain `A2aServerConfig` defaults to 2000): a message is never refused for its length. Without Spin JSON a message that needs it is answered with `InternalError` (-32603), logged at ERROR with the reason, and starts or correlates nothing. `a2aMessage` holds the whole message as JSON, so it is longer than the text it carries.
- **Your own input parameters** are variables as well: a string of more than 4000 characters in an `<operaton:inputParameter>` fails the same way. Pass it typed, for example `${execution.getVariableTyped('longText')}`.

#### Outcomes: BPMN error or incident

| Situation | Result |
|---|---|
| Task `COMPLETED` | outputs as above |
| Task `FAILED`, `REJECTED`, `CANCELED`, `INPUT_REQUIRED`, `AUTH_REQUIRED` | by `onAgentFailure`: **`bpmnError`** (default) throws a BPMN error with code `A2A_FAILED`, `A2A_REJECTED`, `A2A_CANCELED`, `A2A_INPUT_REQUIRED` or `A2A_AUTH_REQUIRED` and the status message as error message; **`incident`** fails the task (incident, retries); **`result`** returns normally and the process routes on `state`. |
| Timeout (`waitTimeout`) | incident (`A2aTimeoutException`, with the task id; the task keeps running at the agent) |
| JSON-RPC error, HTTP error, unreachable agent, invalid card, bad input | incident (`A2aProtocolException` / `A2aException`) |

Every incident is retried by the engine with the same `messageId` (task in a job), so a retry does not start a second
remote task at an agent that deduplicates by `messageId`; an agent that does not deduplicate starts one task per retry
(default 3 retries), so set the task's retries (`operaton:failedJobRetryTimeCycle`) accordingly. Error texts show at
most 200 characters of an agent's answer, with the connection's credentials replaced by `[redacted]`. A successful (2xx) answer that is not JSON is reported as the exception class plus line and column only.

Before a BPMN error is thrown, the variables `a2aTaskId`, `a2aContextId`, `a2aState`, `a2aStatusMessage`
(prefix: `errorVariablePrefix`) are set, so an error path can ask the user and send `taskId` and `contextId`
back to continue an input-required task. Use `operaton:errorCodeVariable` / `errorMessageVariable` on the
boundary event for the code and the message. The delegate sets the outputs to `<resultVariable>`,
`<resultVariable>State`, `...TaskId`, `...ContextId`, `...StatusMessage`, `...Artifacts`, `...Task`.

### Exposing processes as an agent

```yaml
operaton.extensions.connector.a2a:
  server:
    enabled: true
    name: Operaton demo agent
    description: Researches markets and approves expenses.
    bearer-tokens: ${AGENT_TOKEN:}
    skills:
      approve-expense:
        process-definition-key: expense-approval
        description: Asks a manager to approve an expense request given as plain text.
        output-variables: approved, comment
```

The Agent Card is served at `/.well-known/agent-card.json`, JSON-RPC at `/a2a`. `SendMessage` starts the
latest version of the skill's process definition (business key = `messageId`, so a repeated `messageId` returns
the same task) with the variables `a2aText` (text parts), `a2aData` (first data part as JSON), `a2aMessage`
(whole message as JSON), `a2aContextId`, `a2aMessageId`, `a2aSkillId`. With several skills the message names one in
`message.metadata.skillId`. The task id is the process instance id, and the task state follows the instance:

| Process instance | A2A task state |
|---|---|
| running (also at a user task, timer, external task) | `TASK_STATE_WORKING` |
| waiting for the skill's `input-message-name` message | `TASK_STATE_INPUT_REQUIRED`; the question is the variable `a2aPrompt` |
| ended normally | `TASK_STATE_COMPLETED`; each `output-variables` entry becomes an artifact (string: text part, else data part). A variable that is not set makes the task `FAILED`. |
| deleted by `CancelTask` | `TASK_STATE_CANCELED`, status message `Canceled` |
| deleted by an operator or terminated by the process (terminate end event, internal deletion) | `TASK_STATE_FAILED`, status message `The process was terminated` (the delete reason stays in the engine, not in the answer) |
| running with an open incident | `TASK_STATE_WORKING` with the status message `The process is blocked by an incident and waits for an operator` (the incident text is not sent) |

Each bearer token is a client: the task records its client in the variable `a2aClient` and only that client can
`GetTask`, `CancelTask` or continue it; for any other client it is `TaskNotFound`. A `messageId` is unique per client.
With `allow-anonymous` every caller is the same client (`anonymous`). `messageId` has at most 255 characters (it is
the business key).

**How the client id is derived.** A bare token in `bearer-tokens` is the client `client-<first 12 hex digits of the
token's SHA-256>`: the same for the same token wherever it stands in the list and whatever other tokens exist, and not
reversible to the token. A client in `clients.<name>.token` is identified by its `name` (1 to 64 letters, digits, `_`,
`.`, `-`; `anonymous` and names starting with `client-` are reserved), which is more readable in Cockpit and in the
`a2aClient` variable:

```yaml
    bearer-tokens: ${PARTNER_TOKEN:}          # client-<12 hex digits of its SHA-256>
    clients:
      billing-agent:
        token: ${BILLING_TOKEN:}              # client billing-agent
```

A token that appears twice (in the list, in two clients, or in both), a token with leading or trailing whitespace, or two tokens whose derived ids coincide (the first 48 bits of their hashes) fails the startup. To **revoke** a token, remove
it and restart: the token is refused (`401`) and the other clients are unaffected. To **rotate** a token of a named client, replace its `token` and restart: the id (the name) stays, so its tasks stay
visible. Rotating a bare token changes its client id, because the id is derived from the token, so that client no longer
sees tasks started with the old token; use a named client for tokens that are rotated.

> **Upgrade note.** Earlier versions identified a bare token as `client-<index>` (its position in `bearer-tokens`).
> Tasks created before this change carry that old id in `a2aClient` and are no longer visible to their client after the
> upgrade (`TaskNotFound`). Operators can finish them in Cockpit or the engine API, or cancel them (delete the process
> instance). To hand a running task to a client, set its `a2aClient` variable to the client's new id
> (`client-<12 hex digits>` or the client name) with the engine API. Compute the new id of a bare token with
> `printf %s "$TOKEN" | shasum -a 256 | cut -c1-12` (prefix the result with `client-`).

A follow-up `SendMessage` with `taskId` (and optionally `contextId`) is correlated to the skill's
`input-message-name`, and only ever to the waiting task: if the task stopped waiting between the check and the correlation, the follow-up is refused with `UNSUPPORTED_OPERATION` ("not waiting for input any more") and never starts a process through a message start event of the same name. This uses the engine's non-public `MessageCorrelationBuilderImpl#executionsOnly()` (present in 2.0, 2.1 and 2.2); the server refuses to be built on an engine without it when a skill has an `input-message-name`. Without `returnImmediately` the call waits for the task to end or need input, at most
`blocking-timeout` (default 30 s), then returns the working task. `GetTask`, `CancelTask` and `SendMessage` are
implemented; `ListTasks`, streaming, push notifications and the extended card answer `UnsupportedOperationError`
(-32004; push: -32003). The `A2A-Version` header is required (`1.0`); an empty value means 0.3 per spec and gets
`VersionNotSupportedError` (-32009). Only process instances started through A2A are visible as tasks. The server
reads results from the history: history level `audit` or `full` is required (checked at startup).

Limits of the synchronous start: `SendMessage` starts the process in the request, so the process runs to its first wait
state before the answer; `returnImmediately` and `blocking-timeout` bound only the waiting afterwards, not that first
stretch. A skill whose first activities are slow or can throw should have `operaton:asyncBefore="true"` on its first
activity (then the start returns at once and a failure becomes an incident, visible as above); a skill that throws in
its synchronous start answers `InternalError` (-32603) and creates no task. Two requests with the same `messageId` and
client are serialized within one JVM, so one task results; behind several engine nodes two such requests in flight at
the same moment can start two tasks (the check is a history query, there is no unique key to lean on), so a client
should repeat a `messageId` only after the first request has returned or failed.

## Configuration

All under `operaton.extensions.connector.a2a.` (Spring Boot). The plugin has the same settings as setters.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Register the `A2aPlugin` (outbound). |
| `default-wait-timeout` | `PT2M` | Default `waitTimeout` of `send`. |
| `default-poll-interval` | `PT1S` | Default `pollInterval`. |
| `card-cache-ttl` | `PT5M` | How long an Agent Card is reused (`PT0S`: never). |
| `max-result-chars` | `1000000` | Largest text of one output. |
| `string-variable-limit` | `2000` | Longest text the delegate and the error variables store as a string variable; longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. See [Long texts](#long-texts-and-the-string-variable-limit). |
| `allowed-urls` | empty | URL prefixes (origin, optionally a path: `https://agents.example.com`, `https://hub.example.com/agents`) that the `url` input may call. Empty: every `url` call is refused. Does not apply to named connections, which the operator configured. |
| `connections.<name>.url` | | Agent base URL (required, no user info). |
| `connections.<name>.bearer-token` / `api-key` | | Credentials (at most one). Never logged. |
| `connections.<name>.api-key-header` | `X-API-Key` | Header of the API key. |
| `connections.<name>.headers.<h>` | | Further fixed headers, treated as secrets. |
| `connections.<name>.connect-timeout` / `read-timeout` | `PT10S` / `PT30S` | HTTP timeouts (read: per request, covering the whole exchange: the response headers and the complete body; a stalled body fails the call when it expires). |
| `connections.<name>.allow-insecure-http` | `false` | Allow credentials over `http://` to a non-localhost host. |
| `connections.<name>.trust-agent-card-endpoint` | `false` | Allow an Agent Card to name an endpoint on another origin than the connection URL. The endpoint must also be covered by `allowed-urls`. |
| `server.enabled` | `false` | Expose the agent. |
| `server.path` | `/a2a` | JSON-RPC path. |
| `server.string-variable-limit` | `2000` | Longest message text stored as a string variable of the started process; a longer text is stored as a JSON object value that reads back as the same text, and the message is never refused for it (needs Spin JSON). 1 to 4000; anything else stops the start. |
| `server.name`, `server.description`, `server.version` (`1.0.0`) | | Agent Card fields (name and description required). |
| `server.public-url` | derived from the request | JSON-RPC URL announced in the card (an absolute http(s) URL, validated at startup); set it behind a proxy. Without it the card is served with `Cache-Control: private, max-age=60` and `Vary: Host`, so a shared cache cannot hand a Host-derived card to other callers; with it `max-age=60`. |
| `server.provider-organization`, `server.provider-url`, `server.documentation-url` | | Optional card fields. |
| `server.bearer-tokens` | | Accepted bearer tokens; the card advertises bearer authentication. The client id is derived from the token (see above). |
| `server.clients.<name>.token` | | A named client: the name is its client id. Tokens must be unique across `bearer-tokens` and `clients`. |
| `server.allow-anonymous` | `false` | Must be `true` when no token or client is configured (startup fails otherwise). |
| `server.blocking-timeout` / `server.poll-interval` | `PT30S` / `PT0.1S` | Wait of a blocking `SendMessage`. |
| `server.max-request-bytes` | `1048576` | Largest request body. |
| `server.skills.<id>.process-definition-key` / `description` | | Required. |
| `server.skills.<id>.name`, `tags`, `examples` | | Card fields. |
| `server.skills.<id>.output-variables` | | Variables returned as artifacts. |
| `server.skills.<id>.input-message-name` | | Message that makes the task input-required while awaited. |

Calls and credentials go only to the origin of the agent URL: a card that announces a JSON-RPC endpoint on another
origin fails the call, for a `url` call and for a connection with or without credentials, unless the connection sets
`trust-agent-card-endpoint` and `allowed-urls` covers the endpoint. A URL with user info (`user:pw@host`) is rejected.
A `headers` input cannot add a second value of the connection's API key header or of its fixed headers. Redirects are
not followed.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The A2A protocol version is 1.0 (specification v1.0.1, JSON-RPC binding, `A2A-Version: 1.0`).

## Example

[`example/`](example/): a product-brief process delegates its research step to a remote agent over A2A, while the
same application exposes a market-research process and a human expense approval as A2A skills.

## Development

```bash
cd connectors/a2a   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

Design notes and guesses:

- **Protocol implementation, no SDK.** The official A2A Java SDK (`a2aproject/a2a-java`, Apache-2.0) is built
  around protobuf, gRPC and Quarkus and brings no Spring Boot integration. The connector implements the needed
  JSON-RPC types with Jackson 2 (jackson-bom imported, as in the AI LLM connector) and the JDK `HttpClient`, written
  from the v1.0.1 specification and `a2a.proto`. The only ported file is `internal/LongText.java` (the conversion of
  long texts, copied from the AI LLM connector of this repository, which ported it from CIB seven, Apache-2.0, see `NOTICE`).
- **v1.0 only.** Enum values (`TASK_STATE_*`, `ROLE_*`), the unified `Part`, `supportedInterfaces` and PascalCase
  method names (`SendMessage`, `GetTask`, `CancelTask`) are v1.0; v0.3 peers are rejected with a clear message.
- **The A2A task is the process instance.** The server keeps no tables of its own and needs history `audit`/`full`.
- **Skill selection** by `message.metadata.skillId` is this connector's convention (the spec has no field for it).
- **`returnImmediately=true` plus polling** on the client gives the connector control over the timeout instead of
  holding one long HTTP request.
- Known limits: single tenant (a request with `tenant` is rejected: this agent has no tenant model to map it to); no
  `history` in returned tasks (a client reads the artifacts and the status message; the engine's history is the
  record); no Agent Card signature verification (the card is trusted for its origin only: it is read from a connection
  URL the operator configured or from an `allowed-urls` entry, over TLS where credentials are sent, redirects are off,
  and its endpoint must stay on that origin, so a forged card cannot move calls to another host); an inbound process
  incident keeps the task `working` (A2A has no stuck state) and is reported in its status message, the incident
  itself is handled in Cockpit.
