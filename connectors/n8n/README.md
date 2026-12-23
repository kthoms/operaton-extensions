# n8n connector

Triggers n8n workflows from BPMN through their webhooks, reads execution status and data from the n8n public API, and receives signed callbacks that start a process or correlate a message.

Works with [n8n](https://n8n.io); it talks to a running n8n over HTTP and contains no n8n code.

## When to use

Use this connector when a process hands a step to an n8n workflow, for example creating accounts in SaaS tools during onboarding, and continues when n8n reports back:

- **`trigger`** posts the selected data to the webhook of a workflow (the Webhook node) and returns the HTTP status and, when the workflow answers with one, its execution id.
- **`get-execution`** reads the status (and optionally the data) of an execution through the n8n public REST API (`/api/v1/executions/{id}`).
- **The signed callback** is an endpoint of your application that n8n calls when its workflow is done. It verifies an HMAC-SHA256 signature and then correlates a message with a waiting process instance or starts a process, with the n8n result as variables.

When not to use it:

- To call an ordinary REST API from BPMN, use the HTTP connector of Operaton; n8n adds value when the workflow itself talks to several SaaS systems.
- To manage workflows (create, activate, edit), use the n8n API directly; this connector only triggers workflows and reads executions.
- To receive signed calls from senders other than n8n, use [connectors/webhook](../webhook/), the generic HMAC-signed inbound endpoint that starts or correlates. The callback of this connector is built in because it answers the workflows this connector triggered: it correlates only with waiting executions, has a fixed field contract that an n8n node fills, and shares the n8n configuration.

**Effects in n8n are not part of the engine's transaction.** The call happens inside the job; n8n starts the workflow even if the transaction is rolled back afterwards, and a job retry calls the webhook again. To make the step safe to retry every trigger carries an idempotency key, the same for every attempt of the same job: the HTTP header `Idempotency-Key` and the field `idempotencyKey` of the JSON body. **A trigger can reach n8n up to (1 + `max-retries`) x job retries times with the same key** (a `429`/`5xx` is retried inside the call, `max-retries` default 2, and every failed call fails the job, which the engine retries, 3 times by default: 9 deliveries with the defaults; n8n answers `500` also after a workflow that ran and then failed). **n8n does not deduplicate on its own: the workflow must check the key** (for example an IF node against a data table or Redis, as the first node after the Webhook node) if running it twice is harmful.

The default key (when `idempotencyKey` is not set):

- **Inside a job** (an asynchronous continuation, a timer, a retried job): `n8n:<jobId>:<anchor>:<path>:<n>`. It is the same on every retry of the job and distinct for every trigger one run of the job sends. `anchor` is the root process instance id, or `+<process definition key>` when the job itself created the root instance (a timer start event). `path` is the place of the call in the instance tree from the root down: per process level the definition key with `#<loopCounter>` for every multi-instance level above the call, the call activity between levels, and the service task id last (for example `onboarding#2/create-accounts/accounts/trigger-workflow` for the third instance of a multi-instance call activity `create-accounts` that calls the process `accounts`). `n` counts the triggers with the same anchor and path in one run (a loop inside the job). Ids that the job creates (executions, activity instances, called or started process instances) are never part of the key, because they are new on every run. A key over 255 characters, or with a character outside printable ASCII, is sent as `n8n:<SHA-256 hex>` of it.
- **Outside a job** (the trigger runs in the caller's transaction, nothing retries it): `<processInstanceId>:<activityInstanceId>`, unique per visit of the task (the activity instance id carries the activity id; a key over 255 characters, or with a character outside printable ASCII such as a Cyrillic activity id, is sent as `n8n:<SHA-256 hex>` of it).
- **Outside a process instance**: none; `idempotencyKey` is required.

Where the derived key can still change on a retry or repeat for different work:

- The multi-instance collection or a loop condition evaluates differently on the retry (changed outside the job, or read from an external system): `#<i>` names the position, not the element.
- The model changes between two runs (a redeployment with `calledElementBinding="latest"` that renames activities, a process instance migration): the retry gets new keys.
- Several tokens of one instance with the identical path, continued by one signal or message throw, are told apart only by `n`, in the engine's order of their event subscriptions; that order changes when a subscription is added or removed between two runs.
- Delegate code whose number of triggers depends on time, randomness or external reads shifts `n`.
- A new job id is new work: a manual restart, a process instance modification or the next timer cycle sends new keys.
- Across engines: with the engine's default `DbIdGenerator` (plain engine) job and process instance ids repeat across separate databases and after a restore from a backup. When several plain engines trigger the same n8n workflow, use the UUID id generator (`StrongUuidGenerator`, the default of the Operaton Spring Boot starter) or set `idempotencyKey` yourself.

A 2xx answer of a webhook is never turned into a failure: once n8n has answered 2xx the call succeeds even when its answer cannot be read (empty, over 64 KiB, or broken after the status line); `executionId` and `response` are then `null` (connector) or unset (delegate) and a warning is logged. A retry would start the workflow again. The same holds for n8n's default answer of a Webhook node set to "Respond Immediately", `{"message":"Workflow was started"}`, which names no execution id: an output mapping `${executionId}` then maps `null`.

## Installation

Maven (embedded engine):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.n8n</groupId>
  <artifactId>n8n-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

The connector id `n8n` needs the Operaton Connect plugin in the engine (`operaton-engine-plugin-connect`); the delegate works without it. Both need the `N8nPlugin` with its configuration. The signed callback needs the Spring Boot starter or your own endpoint calling `N8nCallbackHandler`.

**Plain engine**: register the plugin in code (or as a bean in a Spring XML engine configuration, `operaton.cfg.xml`):

```java
N8nConfig config = new N8nConfig();
config.setBaseUrl("https://n8n.example.com");
config.setWebhooks(Map.of("onboarding", "onboarding-9f2c"));
config.setApiKey(System.getenv("N8N_API_KEY"));
N8nPlugin plugin = new N8nPlugin();
plugin.setConfig(config);
processEngineConfiguration.getProcessEnginePlugins().add(plugin);
```

For the callback, call the handler from your own HTTP endpoint with the raw body bytes and the two headers:

```java
N8nCallbackHandler handler = new N8nCallbackHandler(runtimeService, callbackConfig);
N8nCallbackHandler.Response response = handler.handle(
        request.getHeader("X-Operaton-Timestamp"), request.getHeader("X-Operaton-Signature"), rawBody);
// answer with response.status() and response.body()
```

**Spring Boot**: the starter registers the plugin, the registry, the delegate bean `n8nDelegate` and, with `callback.enabled=true` in a servlet web application, the callback endpoint, from the properties under [Configuration](#configuration). A missing or invalid configuration stops the application at startup. The callback endpoint is **off by default**: it exposes an HTTP endpoint and needs a secret and allow-lists, so you switch it on knowingly.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.n8n</groupId>
  <artifactId>n8n-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      n8n:
        base-url: https://n8n.example.com
        api-key: ${N8N_API_KEY}
        webhooks:
          onboarding: onboarding-9f2c        # the path of the Webhook node
        callback:
          enabled: true
          secret: ${N8N_CALLBACK_SECRET}     # at least 32 characters
          allowed-messages: n8n-result
```

**Shared engine / distribution**: put `n8n-connector-VERSION.jar` into the engine's `lib/` folder and register the plugin in `bpm-platform.xml`. Plugin `<properties>` there are plain values and cannot describe an `N8nConfig` (it holds a map and durations), so register a small subclass of `N8nPlugin` whose constructor sets the configuration, reading the secrets from the environment:

```java
public class EnvN8nPlugin extends N8nPlugin {
    public EnvN8nPlugin() {
        N8nConfig config = new N8nConfig();
        config.setBaseUrl(System.getenv("N8N_BASE_URL"));
        config.setWebhooks(Map.of("onboarding", System.getenv("N8N_WEBHOOK_ONBOARDING")));
        config.setApiKey(System.getenv("N8N_API_KEY"));
        setConfig(config);
    }
}
```

```xml
<plugin>
  <class>com.example.EnvN8nPlugin</class>
</plugin>
```

## Usage

### Trigger a workflow

A service task with the connector `n8n`. The `webhook` is a name from the configuration, never a URL; `payload` is the data the workflow gets as `body.data`:

```xml
<bpmn:serviceTask id="trigger-workflow" name="Start account workflow in n8n">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">trigger</operaton:inputParameter>
        <operaton:inputParameter name="webhook">onboarding</operaton:inputParameter>
        <operaton:inputParameter name="payload">
          <operaton:map>
            <operaton:entry key="employee">${employee}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:outputParameter name="n8nExecutionId">${executionId}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>n8n</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The workflow receives this JSON in the Webhook node (`$json.body`), with the header `Idempotency-Key` (here the key of a task that runs in the caller's transaction: `<processInstanceId>:<activityInstanceId>`; inside a job it has the form described under [When to use](#when-to-use)):

```json
{"idempotencyKey": "12:trigger-workflow:15", "processInstanceId": "12", "businessKey": "emp-001", "data": {"employee": "Alice Example"}}
```

The same with the delegate, sending selected process variables (`variables` lists their names; a name that `payload` also has is an error):

```xml
<bpmn:serviceTask id="trigger-workflow" name="Start account workflow in n8n"
                  operaton:class="io.github.kthoms.operaton.connector.n8n.delegate.N8nDelegate">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="operation">trigger</operaton:inputParameter>
      <operaton:inputParameter name="webhook">onboarding</operaton:inputParameter>
      <operaton:inputParameter name="variables">employee,department</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

`test=true` calls the test URL (`/webhook-test/<path>`) of the editor instead of the production URL (`/webhook/<path>`). `includeResponse=true` also returns the workflow's answer text as `response`.

### Read an execution

```xml
<operaton:inputParameter name="operation">get-execution</operaton:inputParameter>
<operaton:inputParameter name="executionId">${n8nExecutionId}</operaton:inputParameter>
<operaton:inputParameter name="includeData">false</operaton:inputParameter>
```

It needs `api-key` (an n8n API key; the connector sends it as `X-N8N-API-KEY`).

### Receive the callback

Model a message catch event (or a start event reached by `processDefinitionKey`) and let the last step of the n8n workflow post the result to the endpoint, default `POST /operaton-n8n/callback`:

```json
{"messageName": "n8n-result", "businessKey": "emp-001", "variables": {"accountsCreated": 3, "mailbox": "alice@example.com"}}
```

Headers: `X-Operaton-Timestamp` is the time in seconds since the epoch; `X-Operaton-Signature` is the hexadecimal HMAC-SHA256, keyed with `callback.secret`, of the text `<timestamp>.<raw body>` (an optional prefix `sha256=` is accepted). In n8n a Code node can compute it (`crypto.createHmac('sha256', secret).update(timestamp + '.' + body).digest('hex')`, which needs `NODE_FUNCTION_ALLOW_BUILTIN=crypto` in n8n) or the Crypto node (action HMAC, type SHA256, encoding hex) on the same string; the HTTP Request node must then send exactly that string as the raw body. **A secret typed into the Crypto node (or any node parameter) is stored in plain text in the workflow JSON**, which is exported, backed up and shared: keep the secret in an n8n credential or an environment variable that the node reads instead.

| Field | Meaning |
|---|---|
| `messageName` | Correlates this message; must be in `callback.allowed-messages`. Needs `businessKey` or `processInstanceId`. Exactly one of `messageName` and `processDefinitionKey`. |
| `processDefinitionKey` | Starts the latest version of this process; must be in `callback.allowed-process-definitions`. |
| `businessKey` | Correlation key of a message, or business key of the started instance. |
| `processInstanceId` | Correlates the message with this instance (with `messageName` only). |
| `variables` | Object of at most 100 variables; names `[A-Za-z_][A-Za-z0-9_]*`. Booleans and strings become typed variables (a string longer than `callback.string-variable-limit` is refused); an integer becomes a Long (more than 63 bits: `400 malformed`), a decimal becomes a Double only when a double holds it exactly as written, else `400 malformed` (send such values as strings); an object or array becomes its JSON text. Any other field is refused. |

Answers: `200` with `{"result":"correlated"|"started","processInstanceId":...}` or `{"result":"duplicate"}` (the same signature was already accepted and took effect; nothing is done again, so an n8n retry is harmless); `400 malformed`; `401 missing_signature | invalid_signature | missing_timestamp | invalid_timestamp | stale_timestamp`; `403 not_allowed`; `404 no_match` (no instance waits for the message yet; n8n can retry, and the refused attempt is not remembered); `409 ambiguous` (several waiting instances match the business key or instance id, ENGINE-13031; **not retryable**, nothing was changed, the correlation keys must be made unique); `413 too_large` (body over 64 KiB); `500` when the engine fails (an allow-listed process definition that is not deployed, an exception in a listener or delegate of the continued process): the signature is released, so the same callback may be sent again once the cause is fixed; `503 in_progress` (the same signature is still being processed, its outcome is not known yet) and `503 busy` (the replay memory is full of callbacks that are still inside `callback.timestamp-tolerance`): both are **retryable**. Let the n8n HTTP Request node retry on `404`, `500` and `503` only: `400`, `401`, `403`, `409` and `413` repeat the same answer for the same request. A signature is remembered until its timestamp leaves the tolerance window and is never evicted before; a callback that failed is forgotten at once and may be sent again. The memory is per engine node and lost on restart, so within the tolerance window a captured callback can still be replayed against another node or after a restart. Variables a callback sets overwrite process variables of the same name: allow-list only the messages and process definitions you accept that from.

**Security: the callback secret is write access.** A correctly signed callback can set any process variable whose name matches `[A-Za-z_][A-Za-z0-9_]{0,63}` on the instance it correlates (including variables that drive gateways or assignees, and `n8nExecutionId`); `allowed-messages` and `allowed-process-definitions` restrict only which messages and definitions it may reach, not which variables. Whoever holds `callback.secret` therefore has write access to the variables of every instance waiting for an allowed message: keep the secret in a secret store, rotate it, and never share it with workflow authors who must not have that access. Refused callbacks are logged with the request-derived text stripped of control characters and cut to 120 characters.

### Parameters

| Parameter | Operation | Meaning |
|---|---|---|
| `operation` | both | `trigger` or `get-execution`; required. |
| `webhook` | trigger | The name of a configured webhook; required. |
| `test` | trigger | `true` for the test URL; default `false`. |
| `payload` | trigger | Map or JSON object text, sent as `data`; default empty object. |
| `idempotencyKey` | trigger | Printable ASCII, at most 255 characters; default: inside a job derived from the job, outside one `<processInstanceId>:<activityInstanceId>`; see [When to use](#when-to-use). Required outside a process instance. |
| `includeResponse` | trigger | `true` to return the answer text as `response`; default `false`. With the delegate it needs Spin JSON in the engine (see "String variable limit"). |
| `executionId` | get-execution | 1 to 64 letters, digits, `-` or `_`; required. |
| `includeData` | get-execution | `true` to return the execution data as `data`; default `false`. |
| `variables`, `resultPrefix` | delegate only | Names of process variables to send; prefix of the result variables, default `n8n`. |

Unknown parameters are rejected. Names that look like credentials or endpoints (`url`, `baseUrl`, `apiKey`, `token`, `secret`, `path`, `host`, `headers`, `Authorization` ... compared case-insensitively) are refused by name: they are configuration. The delegate reads only the documented names from the local variables and ignores the others, except those credential and endpoint names, which fail the task.

### Response parameters

| Name | Operation | Meaning |
|---|---|---|
| `statusCode` | both | The HTTP status, as text. |
| `executionId` | trigger, get-execution | The execution id (trigger: from the workflow's JSON answer, only if it is a valid id; `null` (connector) / unset (delegate) when the answer has none or cannot be read). |
| `response` | trigger | The answer text; only with `includeResponse`; `null` (connector) / unset (delegate) when the answer is empty or cannot be read. |
| `executionStatus`, `finished`, `workflowId`, `mode`, `startedAt`, `stoppedAt` | get-execution | Fields of the execution, as text, when n8n returns them. |
| `data` | get-execution | The execution data as JSON text; only with `includeData`. |

The connector returns them as response parameters (map them with `operaton:outputParameter`); the delegate writes them as `<resultPrefix><Name>` (`n8nStatusCode`, `n8nExecutionId`, ...).

### HTTP status handling

2xx is success. `429` and `5xx` are retried inside the call up to `max-retries`, honouring `Retry-After` (seconds or an HTTP date) up to `max-retry-wait`, then fail the call. A `Retry-After` above `max-retry-wait`, or a wait that would exceed `max-call-duration`, fails the call at once. Other 4xx and redirects (never followed) fail without a retry inside the call. Every failed call fails the job, and the engine's job executor retries every failed job alike (an incident after the job's retries); the `N8nErrorKind` of the `N8nApiException` (`RETRYABLE` for 429 and 5xx, `NON_RETRYABLE` for the rest) only classifies the failure for your own error handling. Answers are read size-bounded: 64 KiB for a webhook, 1 MiB for an execution; a larger execution answer fails the call, a larger webhook answer is ignored after a 2xx (see "When to use").

### String variable limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on other databases. The delegate stores a result text longer than `string-variable-limit` (default 2000, 1 to 4000) as an object value in the JSON data format, which reads back as the same string; that needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine and fails with a message naming the setting when it is missing. Execution data and webhook answers can be long, so the delegate refuses a `trigger` with `includeResponse=true` before the call when the engine has no JSON serializer, because a failure to store the response after n8n started the workflow would make every job retry trigger it again. The other trigger results are short (`statusCode` 3 characters, an execution id at most 64): with a `string-variable-limit` below 64 the delegate refuses every `trigger` before the call when the engine has no JSON serializer.

## Configuration

Properties of `operaton.extensions.connector.n8n.*` (Spring Boot starter). `N8nConfig`, set on `N8nPlugin` with `setConfig`, has the same settings as camel-case setters; `CallbackConfig` has the `callback.*` ones.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switches the auto-configuration off (starter only). |
| `base-url` | required | The root URL of the n8n instance, may contain a path prefix; https only, plain http for `localhost`, `127.0.0.1` and `[::1]` or with `allow-insecure-http`. No user info or query. Redirects are never followed. A process variable can never change it. |
| `allow-insecure-http` | `false` | Accepts a plain `http` base URL for another host (a cluster-internal n8n). The API key and the callback body then travel unencrypted. |
| `webhooks.<name>` | none | The path of the Webhook node of a workflow (what follows `/webhook/`); letters, digits, `.`, `_`, `~`, `-` and `/`, no `..`. A call selects it by `<name>` (letters, digits, `.`, `_`, `-`). |
| `webhook-header-name`, `webhook-header-value` | none | A header sent with every webhook call (the Webhook node's Header Auth); both or neither. The value is a secret. |
| `api-key` | none | The n8n API key for `get-execution`; printable ASCII. A secret: never logged, never part of a message or `toString()`. |
| `connect-timeout` | `10s` | The TCP connect timeout; positive. |
| `request-timeout` | `20s` | The timeout of one HTTP exchange; positive, at most `max-call-duration`. |
| `max-retries` | `2` | How often a 429 or 5xx answer is retried in the call; 0 to 10. |
| `retry-delay` | `500ms` | The first wait before a retry when n8n sends no `Retry-After`, doubling per retry; positive. |
| `max-retry-wait` | `60s` | The longest single wait before a retry; a longer `Retry-After` fails the call at once. Positive. |
| `max-call-duration` | `240s` | The longest one operation may take, retries and waits included; positive and at least `request-timeout`. Keep it below the engine's job lock time (5 minutes by default; not checked by the connector). |
| `string-variable-limit` | `2000` | Longest text the delegate stores as a string variable; 1 to 4000. |
| `callback.enabled` | `false` | Registers the callback endpoint (starter, servlet web application with a process engine). |
| `callback.path` | `/operaton-n8n/callback` | The endpoint path; starts with `/`, does not end with `/`. Secure it like any other endpoint; it accepts only signed requests. |
| `callback.secret` | required with the endpoint | The shared HMAC secret, at least 32 characters. A secret: never logged. |
| `callback.timestamp-tolerance` | `5m` | The accepted difference between the callback timestamp and the server clock, in both directions; positive, at most 1 hour. |
| `callback.remembered-signatures` | `10000` | How many accepted signatures are remembered to answer a repeat as `duplicate` (in memory, per node); 1 to 1000000. It also caps the rate: a signature stays until it leaves the tolerance window, so the default admits about 33 callbacks a second (10000 in 5 minutes) before new ones get `503 busy`. Raise it with the tolerance and the callback rate in mind; a full memory is scanned under one lock on each new callback. |
| `callback.string-variable-limit` | `2000` | Longest string a callback may set as a variable; 1 to 4000. |
| `callback.allowed-messages` | empty | The message names a callback may correlate. |
| `callback.allowed-process-definitions` | empty | The process definition keys a callback may start. At least one of the two lists is required. |

Durations accept `PT20S` and `20s` in the starter. An invalid configuration (missing base URL or secret, a malformed URL, a value outside its bounds) fails engine startup, or the Spring application start, with a message naming the property.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The connector's tests run against WireMock stubs in the request and answer shapes of the n8n documentation (webhooks and the public API); the example's integration test runs against a real n8n 2.50.18 (`docker.n8n.io/n8nio/n8n:2.50.18`), `trigger`, the signed callback and `get-execution` included.

## Example

[`example/`](example/): an employee-onboarding process that triggers an n8n workflow, waits for n8n's signed callback at a message event and with the Spring Boot starter, PostgreSQL and a real n8n container that runs a workflow imported at startup.

## Development

```bash
cd connectors/n8n   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl n8n-connector -am verify -Doperaton.version=2.1.6   # another Operaton version
```

Docker is needed for the example (PostgreSQL and n8n via Testcontainers). The tests of the artifact use a real embedded engine (H2) and WireMock with the request and answer shapes of the n8n documentation (webhook answers, `GET /api/v1/executions/{id}` with the `X-N8N-API-KEY` header, `404`, `429` with `Retry-After`).

### Design notes and best-guess decisions

- **Tests: WireMock for the connector, a real n8n for the example**: the artifact's tests use WireMock in the shapes of the n8n documentation, which lets them cover 429, 5xx, stalled and oversized answers and `get-execution`. The example's integration test runs a pinned `n8n` container (`docker.n8n.io/n8nio/n8n:2.50.18`) with a workflow imported and published by n8n's CLI before it starts. It sets up the owner account (`POST /rest/owner/setup`) and creates an API key with the scope `execution:read` (`POST /rest/api-keys`, with the session cookie of the setup and the same `browser-id` header) over HTTP, the steps of the editor UI, and then reads the triggered execution with `get-execution`.
- **Named webhooks, no host from a process variable (SSRF)**: the base URL and the webhook paths are configuration; a call picks a name. Redirects are not followed; plain http needs `localhost` or the named opt-in.
- **Idempotency**: a header and a body field carry a key that is stable across the retries of one job and distinct for every trigger of one run (see "When to use" for the derivation and its limits). It follows the Stripe connector of this repository (job id plus a per-command call counter), anchored on the root process instance and the path of the call in the instance tree; ids the job creates are never used, because they are new on every run. The connector does not record triggers itself: that would need its own persistent store, and the engine transaction cannot cover the call to n8n. The workflow deduplicates.
- **Envelope body**: the webhook gets `{idempotencyKey, processInstanceId, businessKey, data}` so that the metadata can never collide with a payload field.
- **Callback signature**: HMAC-SHA256 over `<timestamp>.<raw body>` (as Stripe and Slack sign), checked over the raw bytes before anything is parsed, in constant time, with a timestamp window and an in-memory memory of accepted signatures. The memory is per node and lost on restart: a replay after a restart is still bounded by the timestamp window, and starting a process twice from a replayed callback is possible inside that window on a restarted or second node; give such a process a business key and a unique start guard if that matters.
- **Callback allow-lists, nothing allowed by default**: the shared secret is the only authentication, so a leaked secret can only do what the two lists permit. A callback never selects the process version, the tenant or a user.
- **Retries of 5xx on a trigger**: a `5xx` can mean the workflow ran. It is retried with the same idempotency key, like a job retry would.
- **API key only for `get-execution`**: webhooks authenticate with the optional header; the n8n API key is never sent to a webhook URL.
- **One connector id**: the single id `n8n` with an `operation` parameter follows the PagerDuty, Notion and HubSpot connectors of this repository.
- **Callback built in, not left to connectors/webhook**: the callback correlates only with executions that wait (a trigger's answer must never start a process through a message start event), its fields are a fixed contract that one n8n node fills, and it shares the configuration of the trigger. [connectors/webhook](../webhook/) is the generic HMAC-signed inbound alternative for other senders.

Sources and attribution: written from scratch against the public n8n documentation (Webhook node, public REST API), without n8n code; n8n is under the Sustainable Use License and is only called over HTTP. `delegate/LongText.java` is ported from CIB seven (Apache-2.0) via the PagerDuty, Notion and AI LLM connectors of this repository, see `NOTICE` and `origin.yml`. `Json`, `Params`, `Sleeper`, the HTTP exchange of `N8nClient`, the registry, the plugin and the delegate follow the PagerDuty connector of this repository (their headers say so); the signature check follows the webhook connector's `HmacVerifier`.

### Internal API

The connector uses these non-public engine types (in `src/main`), verified on Operaton 2.0, 2.1 and 2.2 by the tests of every declared minor:

| Type | Used for | Public alternative considered |
|---|---|---|
| `org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl#executionsOnly()` | the callback correlates only with waiting executions; without it the engine starts a process through a message start event of the same name when no execution matches (an ended instance, a replayed callback) and answers as if the result had been correlated. The handler checks the builder class once when it is built, so an engine without it stops the startup instead of failing on the first callback. | none: the public `MessageCorrelationBuilder` has no such restriction |
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin`, `ProcessEnginePlugin`, `ProcessEngineConfigurationImpl`, `CompositeProcessEnginePlugin` | the plugin, and finding it in the engine (also inside Spring Boot's composite plugin) | none (`CODE-6`) |
| `org.operaton.bpm.engine.impl.context.Context`, `CoreExecutionContext`, `BpmnExecutionContext` | the engine and the execution of the current command (connector) | none: a connector gets no `DelegateExecution` |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext#getCurrentJob()`, `getDbEntityManager().getDbEntityCache().isTransient(...)` (`org.operaton.bpm.engine.impl.db.entitymanager.cache.DbEntityCache`) | the default idempotency key: the job id, and whether the root process instance was created by the job | none: the public API exposes neither the current job nor the state of an entity in the command |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity`, `JobEntity` | the process instance tree (parent, super execution, root, definition key, loop counters) for the default idempotency key | `DelegateExecution` has no super execution or parent chain |
| `org.operaton.connect.impl.AbstractConnector`, `AbstractConnectorRequest`, `AbstractConnectorResponse`, `AbstractRequestInvocation` | the connector classes of Operaton Connect | none: the Connect SPI is built on these |
