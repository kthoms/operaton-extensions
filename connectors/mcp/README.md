# Model Context Protocol (MCP)

Calls tools, resources and prompts of remote MCP servers from BPMN service tasks and exposes selected processes as MCP tools.

Lets Operaton processes work with AI agents over the [Model Context Protocol](https://modelcontextprotocol.io), in both
directions, on top of the official [MCP Java SDK](https://github.com/modelcontextprotocol/java-sdk) (2.2.0):

- **Outbound:** the Connect connector `mcp` (and the JavaDelegate `McpDelegate`) calls a remote MCP server over Streamable HTTP
  (or the older HTTP+SSE transport): it lists tools, resources and prompts, calls a tool with JSON arguments, reads a resource
  and renders a prompt, and maps the result into process variables.
- **Inbound:** the Spring Boot starter serves a stateless Streamable HTTP MCP endpoint that exposes selected process definitions
  as MCP tools. An AI agent starts a process through a tool (the input schema is derived from the configured variable
  declarations) and asks a second tool for the status of the instance it started.

## When to use

- A process step should use a capability an MCP server offers (a search, a lookup, a calculation, a document) and needs the
  answer as process data, with a tool's own failure routed in BPMN.
- An AI assistant (an MCP client such as an agent framework or a desktop assistant) should be able to start and follow your
  business processes, for example a purchase approval, without a bespoke API.

When not to use it:

- The server's resources and prompts are not exposed inbound, only tools. The inbound endpoint is stateless: no sessions,
  no server-to-client requests (sampling, elicitation, roots), no notifications, no streaming of progress. Tool calls of
  the outbound side are plain request/response too (no progress, no client capabilities).
- MCP over stdio is not supported (the connector never starts a process); the remote server must speak HTTP.
- Calling a language model directly: use the AI LLM connector. Calling another agent that is not an MCP server: use the A2A
  connector.
- An outbound call holds a job-executor thread for as long as the tool runs (at most `request-timeout`). Make the task
  asynchronous (`operaton:asyncBefore="true"`) and keep the timeout short. A task whose tool has side effects is run again when
  the task fails and the engine retries it (default 3 times): a timeout leaves the tool running at the server, so give such
  tasks `operaton:failedJobRetryTimeCycle` with one retry or a server that deduplicates.

## Installation

Spring Boot (registers the plugin and the endpoint):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.mcp</groupId>
  <artifactId>mcp-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
<!-- Connect runs the connector (not needed for the delegate) -->
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

The inbound endpoint additionally needs a servlet web application (Spring Boot with an embedded servlet container, for
example `spring-boot-starter-web`) and the history level `audit` or `full` (checked at startup).

Embedded or shared engine: depend on `mcp-connector`, register `io.github.kthoms.operaton.connector.mcp.McpPlugin` as a
process engine plugin (with its `connections`) and, for the connector, the Connect plugin:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.mcp</groupId>
  <artifactId>mcp-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

The inbound side outside Spring Boot: construct `McpProcessServer` with the engine and an `McpServerConfig`, call
`buildServer(transport)` with the SDK transport of your container (a stateless servlet transport, for instance), put your
own authentication in front of it (`authenticate(authorizationHeader)` returns the client) and give the transport a context
extractor that sets `McpProcessServer.CONTEXT_CLIENT`.

## Usage

### Calling an MCP server

```xml
<serviceTask id="Task_CheckBudget" name="Check budget" operaton:asyncBefore="true">
  <extensionElements>
    <operaton:connector>
      <operaton:connectorId>mcp</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="connection">finance</operaton:inputParameter>
        <operaton:inputParameter name="tool">check_budget</operaton:inputParameter>
        <operaton:inputParameter name="arguments">{"amount": ${amount}}</operaton:inputParameter>
        <operaton:outputParameter name="verdict">${text}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

`connection` names a configured connection (URL, transport and credentials); `url` instead calls a server without
credentials, and only if the URL is covered by the plugin's `allowed-urls` (see Configuration; with the default, an empty
list, every `url` call is refused, so a process variable cannot send the engine to an arbitrary host). Exactly one of the two.

Every call opens its own client session (initialize, the operation, close). Nothing is shared between calls, so a
restarted server or an expired session needs no repair; the price is one handshake per call.

| Operation (`operation`) | What it does |
|---|---|
| `callTool` (default) | Calls the tool `tool` with `arguments`. Not repeated by the connector, but an incident of the task makes the engine run it again (see Outcomes). |
| `listTools` | Lists the server's tools. |
| `listResources` | Lists the server's resources. |
| `readResource` | Reads the resource `uri`. |
| `listPrompts` | Lists the server's prompts. |
| `getPrompt` | Renders the prompt `prompt` with `arguments`. |

Inputs (literals or expressions): `connection` or `url` (exactly one); `transport` (`streamable-http` or `sse`; only with
`url`, a connection sets its own); `tool` (`callTool`); `arguments` (a map or a JSON object string; for `getPrompt` the prompt
arguments); `uri` (`readResource`); `prompt` (`getPrompt`); `headers` (extra non-secret headers); `onToolError`;
`errorVariablePrefix` (default `mcp`). Listings follow the server's pagination (at most 100 pages).

Outputs (a name the operation has no value for is null, so any output can be mapped by any task):

| Output | Operations | Content |
|---|---|---|
| `text` | `callTool`, `readResource`, `getPrompt` | The text parts of the result, joined by a newline (embedded text resources included); null when there is none. |
| `isError` | `callTool` | Whether the tool reported an error (`true` only with `onToolError=result`, see below). |
| `content` | `callTool` | The result's content blocks as a JSON array string, with the `type` of each. |
| `structuredContent` | `callTool` | The tool's structured result as a JSON string, or null (also null when `truncated`). |
| `tools`, `resources`, `prompts` | `listTools`, `listResources`, `listPrompts` | The listing as a JSON array string. |
| `names` | the list operations | Tool names, resource URIs or prompt names as a JSON array string. |
| `count` | the list operations | The number of entries. |
| `contents`, `mimeType` | `readResource` | The resource contents as JSON; the MIME type of the first. |
| `description`, `messages` | `getPrompt` | The prompt's description; its messages as JSON. |
| `truncated` | `callTool` | `true` when the tool's answer was longer than `max-result-chars` (see below), else `false`. |

A listing, a resource or a prompt longer than `max-result-chars` fails the call (reading again costs nothing). A tool answer
longer than that does **not** fail it: the tool has already run, perhaps with side effects, and a failed task would make the
engine run it again. Instead `text` is cut to `max-result-chars`, `content` and `structuredContent` (which would no longer be
valid JSON) are null, `truncated` is `true` and the engine log gets a warning. A process that cannot accept a cut answer
routes on `truncated`. A binary resource (a blob) is only in `contents`, as base64.

#### String variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the task when the transaction ends, and a job retry calls the tool again. `max-result-chars` (default 1,000,000) does not help: it bounds an answer far above that column. Where the connector or delegate writes a variable itself, it therefore stores a text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String`; that needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`):

- **The delegate**: `resultVariable` and every output variable (`<resultVariable>Content`, `...StructuredContent`, `...Names`, ...). A `callTool` may change something on the server, and its answer can be as long as `max-result-chars`, so with a `max-result-chars` above the limit the delegate refuses before the call when the engine has no JSON serializer: a failure to store the answer after the tool ran would make every retry run the tool again. Without Spin, set `max-result-chars` to the limit: the answer is then cut to it (`truncated` is `true`).
- **The tool error variables** `mcpTool` and `mcpErrorText` (or your `errorVariablePrefix`) that go with the BPMN error: they follow the same rule for the connector and the delegate. When such a text cannot be stored because the engine has no JSON serializer, the call ends as an incident that names the reason instead of as the BPMN error (the tool's own error text is in the message), and never as a database error at flush time.

**The connector's output mapping** cannot do this conversion: an expression such as `${text}` unwraps the value to a plain `String`. Map JSON outputs through Spin, `<operaton:outputParameter name="structured">${S(structuredContent)}</operaton:outputParameter>` (a JSON variable without a length limit; `S(content)`, `S(tools)`, `S(names)`, `S(resources)`, `S(prompts)`, `S(messages)` and `S(contents)` likewise). `text` is not JSON in general: use the delegate for a tool whose text can be longer than your database's limit (2000 on Oracle, 4000 otherwise), or set `max-result-chars` to that limit so that the text is cut and `truncated` tells the process.

The inbound server has its own `server.string-variable-limit` for the arguments of a tool call (see [Exposing processes as MCP tools](#exposing-processes-as-mcp-tools)).

#### Outcomes: BPMN error or incident

| Situation | Result |
|---|---|
| Tool result without `isError` | outputs as above |
| Tool result with `isError=true` | by `onToolError`: **`bpmnError`** (default) throws a BPMN error with code `MCP_TOOL_ERROR` and the tool's text as error message; **`incident`** fails the task (`McpToolErrorException`: incident, retries); **`result`** returns normally and the process routes on `isError`. |
| JSON-RPC error of the server (unknown tool, invalid arguments, unknown resource), HTTP error, unreachable server, timeout, bad input | incident (`McpProtocolException` / `McpException`) |

Before a BPMN error is thrown, the variables `mcpTool` and `mcpErrorText` (prefix: `errorVariablePrefix`; the tool's text with
the connection's credentials replaced by `[redacted]`) are set. Use
`operaton:errorCodeVariable` / `errorMessageVariable` on the boundary event for the code and the message. The tool is not
retried by the connector; an incident is retried by the engine (default 3 retries), so a task whose tool has side effects
needs `operaton:failedJobRetryTimeCycle` set accordingly or a server that deduplicates. Error texts show at most 200
characters of a server's answer, with the connection's credentials replaced by `[redacted]`: that holds for the messages of
incidents, BPMN errors and exceptions, for the tool's error text too, and for the exceptions attached as causes. The query of a
connection URL is never shown (messages and logs name scheme, host and path only) and is redacted if a server echoes it;
still, put credentials in `bearer-token`, `api-key` or `headers`, not in the URL.

The delegate (`io.github.kthoms.operaton.connector.mcp.delegate.McpDelegate`, `operaton:class`, for engines without
Connect) takes the same inputs as fields plus `resultVariable` (required). It sets `<resultVariable>` to the text (the JSON
listing for the list operations) and every other output of the operation to `<resultVariable>` plus the output name
capitalized: `<resultVariable>IsError`, `...Content`, `...StructuredContent`, `...Names`, `...Count`.

### Exposing processes as MCP tools

```yaml
operaton.extensions.connector.mcp:
  server:
    enabled: true
    name: Purchasing assistant
    bearer-tokens: ${AGENT_TOKEN:}
    tools:
      request_purchase:
        process-definition-key: purchase-request
        description: Files a purchase request; a manager approves or rejects it.
        inputs:
          item: { description: What is to be bought, required: true }
          amount: { type: number, description: Price in euro, required: true }
        output-variables: approved, comment
```

The endpoint is a Streamable HTTP MCP server at `/mcp` (stateless: no sessions, so any node can answer any request) and
offers the configured tools plus `get_process_instance_status`.

**Starting.** A tool call is not idempotent: every call starts a new instance, so a client that repeats a call (after a
timeout or a lost answer, say) starts a second instance. A client that cares asks `get_process_instance_status` for the
instance it already has before it repeats, or the process deduplicates itself (a business key or a check at its start).
Calling a tool starts the latest version of its process definition. The arguments become process variables of
the same names: `string`, `boolean` as such, `integer` as `Long`, `number` as `Double`, `object` and `array` as JSON strings.
The input schema sent to clients is built from the declarations (`additionalProperties: false`; `required` from `required`),
and the SDK validates every call against it; an invalid call is a tool error and starts nothing. The call then waits up to
`blocking-timeout` (default 5 s, polling every `poll-interval`) for the instance to end, so a short process answers with its
result and a long one with `running`; `PT0S` returns at once. Every instance also gets the variables `mcpClient` and
`mcpTool`.

**Result.** A tool result holds one text block with a JSON object and the same object as `structuredContent`:

```json
{"processInstanceId":"42","tool":"request_purchase","status":"running"}
{"processInstanceId":"42","tool":"request_purchase","status":"completed","outputs":{"approved":true,"comment":"Go ahead"}}
```

| Process instance | `status` | `isError` |
|---|---|---|
| running (also at a user task, timer, external task) | `running` | no |
| running with an open incident | `running` with `message` "The process is blocked by an incident and waits for an operator" (the incident text is not sent) | no |
| suspended | `suspended` | no |
| ended normally | `completed` with the `output-variables` as `outputs`; a variable that is not set makes it `failed` ("ended without setting the output variables [...]") | no (`failed`: yes) |
| deleted through Cockpit or the REST API (external termination) | `canceled`, message "The process was canceled" | no |
| terminated otherwise (deleted through the Java API, internal termination) | `failed`, message "The process was terminated" (the delete reason stays in the engine) | yes |

A terminate end event of the process itself completes it normally in the engine's history, so it is `completed`.

**Status.** `get_process_instance_status` takes `processInstanceId` and returns the same object. It answers only for
instances started through a tool of this server by the same client; for any other id (unknown, another client's, started
outside MCP) the answer is the same tool error, so it does not tell which exist. A start that fails (the process throws in
its synchronous part, no such process definition) is a tool error with a generic text and the reason in the engine log; no
instance is created. The server reads results from the history: level `audit` or `full` is required.

**Clients.** Every token identifies a client, recorded in the variable `mcpClient`. A token in `bearer-tokens` is the client
`client-<first 12 hex digits of its SHA-256>`: the id depends on the token only, so adding, removing or reordering other
tokens never moves a process instance to another client. A named client (`clients.<name>.token`) has the readable id `<name>`
and may carry a `tools` list. To revoke a token, delete it; its instances then belong to a client nobody can log in as any
more. Renaming a client or changing its token also leaves its instances behind, which is the same thing.

**Per-tool authorization.** A client with a `tools` list may call only those tools (tool names, and
`get_process_instance_status`); any other call is a tool error ("This client is not allowed to call the tool ...") that starts
nothing, and the engine log gets a warning. A client without the list, and every bare `bearer-tokens` token, may call every tool.
`tools/list` shows a client only the tools it may call.

Without tokens or clients the server needs `allow-anonymous: true` and every caller is the client `anonymous` with every tool;
startup fails otherwise, and also when `allow-anonymous` is set without `allowed-origins` or `allowed-hosts`, and a warning
is logged. A filter in front of the endpoint checks the token (constant-time, against SHA-256 digests) and answers 401 with
`WWW-Authenticate: Bearer` before the request reaches the SDK or the engine.

**Origin and Host (DNS rebinding).** The endpoint always validates the `Origin` header, as the MCP specification requires.
Without `allowed-origins` and `allowed-hosts` it accepts a request that has no `Origin` header (every non-browser client) or
whose `Origin` has the host and port of the request's own `Host` header, and answers 403 to any other origin, so a page from
another site that rebinds a name to this server cannot call it. With `allowed-origins` only the listed origins pass (and a
request without `Origin`); with `allowed-hosts` the `Host` header must match too (421 otherwise).

A tool call that waits holds a servlet thread for up to `blocking-timeout` (at most one minute, startup fails above that) and
queries the history every `poll-interval`; the number of such calls is not limited by the connector, so size the container's
thread pool for the clients you serve, put a rate limit in front of the endpoint if the clients are not trusted, or use `PT0S`.

Limits of the synchronous start: the call starts the process in the request, so it runs to its first wait state before the
answer; `blocking-timeout` bounds only the waiting afterwards. A process whose first activities are slow or can throw should
have `operaton:asyncBefore="true"` on its first activity (the start then returns at once and a failure becomes an incident,
visible as above). The server has no deduplication: a client that repeats a call starts a second instance.

## Configuration

All under `operaton.extensions.connector.mcp.` (Spring Boot). The plugin has the same settings as setters.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Register the `McpPlugin` (outbound). |
| `default-request-timeout` | `PT30S` | Request timeout of a `url` call. |
| `max-result-chars` | `1000000` | Largest text of one output. |
| `string-variable-limit` | `2000` | Longest text the delegate and the tool error variables store as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit`. See [String variable limit](#string-variable-limit). |
| `allowed-urls` | empty | URL prefixes (origin, optionally a path: `https://tools.example.com`, `https://hub.example.com/mcp`) that the `url` input may call. Empty: every `url` call is refused. Does not apply to named connections, which the operator configured. The path of a `url` is normalized first and the normalized path is the one sent; a path with an encoded dot, slash or backslash (`%2e`, `%2f`, `%5c`) or a path parameter (`;`) is refused. |
| `connections.<name>.url` | | MCP endpoint URL (required, no user info, no fragment); without a path `/mcp` (`/sse` for SSE). |
| `connections.<name>.transport` | `streamable-http` | Or `sse`: the older HTTP+SSE transport, the URL is the event stream. |
| `connections.<name>.bearer-token` / `api-key` | | Credentials (at most one). Never logged. |
| `connections.<name>.api-key-header` | `X-API-Key` | Header of the API key. |
| `connections.<name>.headers.<h>` | | Further fixed headers, treated as secrets. |
| `connections.<name>.connect-timeout` / `request-timeout` | `PT10S` / `PT30S` | HTTP connect timeout; timeout of each MCP request and of the handshake. |
| `connections.<name>.allow-insecure-http` | `false` | Allow credentials over `http://` to a non-localhost host. |
| `server.enabled` | `false` | Expose the MCP server. |
| `server.path` | `/mcp` | Endpoint path. |
| `server.name` (required), `server.version` (`1.0.0`), `server.instructions` | | What the server announces to clients. |
| `server.bearer-tokens` | | Accepted bearer tokens, each a client `client-<hash of the token>` that may call every tool. A token must be unique. |
| `server.clients.<name>.token` / `tools` | | A named client: the name is its id (1 to 64 letters, digits, `_`, `.`, `-`; not `anonymous`, not `client-...`), `tools` the tools it may call (empty: all). |
| `server.allow-anonymous` | `false` | Must be `true` when no token or client is configured (startup fails otherwise), and then needs `allowed-origins` or `allowed-hosts`. |
| `server.blocking-timeout` / `server.poll-interval` | `PT5S` / `PT0.1S` | Wait of a tool call for the instance to end; at most `PT1M`. |
| `server.status-tool` | `true` | Offer `get_process_instance_status`. |
| `server.string-variable-limit` | `2000` | Longest tool argument stored as a string variable of the started process; a longer argument (a `string`, or the JSON text of an `object` or `array`) is stored as a JSON object value that reads back as the same text, and the call is never refused for its length. 1 to 4000, as above; set it alongside `string-variable-limit`. The engine needs Spin JSON for a longer argument; without it the tool call fails with an explanation and no process is started. |
| `server.max-request-bytes` | `1048576` | Largest request body. |
| `server.allowed-origins` / `server.allowed-hosts` | empty | Accepted `Origin` and `Host` header values; a `:*` suffix matches any port. Empty: an `Origin` must be the server's own host, the `Host` is not checked. |
| `server.tools.<name>.process-definition-key` / `description` | | Required. The name is 1 to 128 letters, digits, `_`, `.` or `-`. |
| `server.tools.<name>.title` | the name | Display title. |
| `server.tools.<name>.inputs.<variable>.type` / `description` / `required` | `string` / (required) / `false` | One argument and process variable: `string`, `integer`, `number`, `boolean`, `object`, `array`. `mcpClient` and `mcpTool` are reserved. |
| `server.tools.<name>.output-variables` | | Variables returned as `outputs` on completion. |

Calls and credentials go only to the origin of the connection URL: the HTTP client does not follow redirects, a URL with
user info (`user:pw@host`) is rejected, and every request to another origin, such as a message endpoint an SSE server names, is
refused before it is sent. Credentials over plain `http://` are refused unless the host is localhost or `allow-insecure-http`
is set; the same rule applies to the `headers` input of a call. A `headers` input cannot add a second
value of the connection's API key header or of its fixed headers, nor set `Authorization`, `Content-Type`, `Accept`, `Host`,
`Mcp-Session-Id` or `Mcp-Protocol-Version`.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The MCP protocol versions are negotiated by the SDK (2.2.0): the client offers its latest, the server answers with the
newest it shares with the peer. Java 17 or later.

## Example

[`example/`](example/): an AI assistant files a purchase request through the MCP tool `request_purchase`; the process asks a
finance MCP server for the budget with the `mcp` connector, rejects what does not fit and sends the rest to a manager.

## Development

```bash
cd connectors/mcp   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

Design notes and guesses:

- **Official SDK, classic API.** The connector uses `io.modelcontextprotocol.sdk:mcp-core` and `mcp-json-jackson2` 2.2.0
  (MIT). The SDK's 2.x line also ships a newer, stateless client and server API (`io.modelcontextprotocol.modern`);
  the connector uses the established `McpClient.sync` / `McpServer.sync(StatelessTransport)` API, which negotiates the
  protocol version with any server. The Jackson 2 binding is chosen on purpose: the engine's FEEL implementation brings
  `jackson-module-scala`, which refuses to load next to a newer `jackson-databind`, so the connector imports one Jackson 2
  line (jackson-bom, as the other connectors do).
- **A client session per call.** No pooling and no cached sessions: always correct after a server restart, and no state
  in the plugin. The cost is the handshake.
- **Stateless inbound server.** Start-a-process and read-a-status need no session, so the servlet transport of the SDK runs
  stateless and any node answers any request. Tools only: resources and prompts have no natural process mapping.
- **The process instance is the state.** The server keeps no tables of its own: ownership (`mcpClient`) and the tool
  (`mcpTool`) are process variables, results come from the history.
- **Outputs as strings.** Every output is a string, boolean or number, so an engine without object serialization
  settings can hold them; JSON outputs are strings a process parses with Spin, FEEL or a bean. A text longer than the
  `string-variable-limit` is stored by the delegate (and the error variables, and the inbound server) as a JSON object
  value, which needs Spin JSON in the engine, see [String variable limit](#string-variable-limit).
- **Ported code:** `internal/LongText.java` (CIB seven, Apache-2.0, via the AI LLM connector of this repository, see
  `NOTICE`); nothing else is ported.
- **Content blocks are serialized with their `type`.** Jackson erases the element type of a bare `List`, which drops the
  polymorphic `type` of MCP content blocks, so lists are written with their element type declared.
- **Engine versions.** `Context.getProcessEngineConfiguration()` throws `IllegalStateException` outside a command in Operaton
  2.2 and returns null in 2.0 and 2.1; the connector handles both and reports the same message.
- **Tests** run the SDK's own server in an embedded Tomcat (Streamable HTTP and SSE) for the outbound side and the SDK
  client against the starter in an embedded Tomcat for the inbound side; the engine is a real embedded engine. No mock of an
  MCP or engine API.
- Known limits: no OAuth for outbound calls (bearer token, API key, fixed headers only); no `notifications/*` handling
  in either direction; one tenant (no tenant id is mapped); the status of a process blocked by an incident is `running`
  with a message, the incident itself is handled in Cockpit.
