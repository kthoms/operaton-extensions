# Webhook connector

Starts Operaton processes and correlates messages from signed inbound HTTP webhooks (GitHub, Stripe and any other sender), with HMAC and token verification and idempotent delivery.

## When to use

External systems (GitHub, Stripe, Shopify, Jira, any SaaS) POST an event to a URL; this connector turns the call into a process start or a message correlation, after checking that it is authentic, and answers with a precise status code.

- Use it when a SaaS pushes events and you do not want to write a controller, signature check and de-duplication per sender.
- It is the HTTP counterpart of the [Kafka](../kafka/) and [mail](../mail/) inbound sides and uses the same mapping vocabulary (`$.json.path`, `header:`, `const:`, trailing `?` for optional).
- Not for outbound HTTP calls (use the Operaton HTTP connector) and not a general REST API for the engine (use the engine REST API). A public endpoint belongs behind a reverse proxy that terminates TLS and rate-limits.

What it provides:

1. A framework-neutral core: `WebhookRoute`, `WebhookHandler.handle(WebhookRequest) -> WebhookResponse`, verifiers, idempotency stores.
2. A Spring Boot starter with a servlet `@RestController` at `/operaton-webhooks/{route}` configured by `operaton.extensions.connector.webhook.routes.<id>.*`.
3. A small JDK `com.sun.net.httpserver` server for plain engines, off by default.

## Installation

Spring Boot (servlet web application with the Operaton starter):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.webhook</groupId>
  <artifactId>webhook-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Plain engine (core only; Jackson is the only third-party dependency):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.webhook</groupId>
  <artifactId>webhook-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register `io.github.kthoms.operaton.connector.webhook.WebhookConnectorPlugin` in `processEnginePlugins`, give it the routes and set `serverEnabled` to start the built-in server. In a servlet container without Spring, call `plugin.getHandler()` from your own servlet: read the body with `handler.readBody(routeId, in)` and pass a `WebhookRequest`.

Shared engine: put the jar in the engine's `lib/` and register the plugin in `bpm-platform.xml`.

## Usage

Enable the endpoints and declare routes (secrets come from the environment, never from source):

```yaml
operaton:
  extensions:
    connector:
      webhook:
        enabled: true
        idempotency:
          store: jdbc
        routes:
          github-push:                       # POST /operaton-webhooks/github-push
            preset: github
            signature:
              secret: ${GITHUB_WEBHOOK_SECRET:}
            process-definition-key: deployment-approval
            business-key: "$.after"
            variables:
              repository: "$.repository.full_name"
              event: "header:X-GitHub-Event"
          payments:                          # POST /operaton-webhooks/payments
            preset: stripe
            signature:
              secret: ${PAYMENT_WEBHOOK_SECRET:}
            message-name: payment_succeeded
            business-key: "$.data.object.metadata.commit"
```

### What a delivery does

The dispatch order (the mail connector's routes use the same order, but they do not yet restrict a correlating route to waiting executions, so a message start event of the same message can still start a process there):

1. `message-name` set and a business key or correlation keys present in the delivery: the message is correlated with a *waiting* instance (200). A correlating route never starts a process: even when the same message also has a message start event, no waiting instance means 404. The connector restricts the correlation with `MessageCorrelationBuilderImpl#executionsOnly()`, a non-public engine class that exists on every supported minor (2.0, 2.1, 2.2; the tests of each cover it); any other builder class fails the delivery loudly.
2. Otherwise with a `process-definition-key`: a process instance is started (202).
3. Otherwise (only a `message-name`): the message starts a process through its message start event (202). When no active definition starts on the message the answer is 500 `target_not_found`; when several do (one per tenant), the answer is the same 500 `target_not_found` (set the route's `tenant-id`; the log under the `errorId` says which of the two it is).

Without any `variables` mapping, the variable `payload` receives the body text.

#### Long values and the string variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the transaction at the database, and the whole delivery with it (500, and the sender retries a delivery that can never succeed). The body can be 1 MiB by default, so `payload` (the body) and any JSON path or header value can exceed that. The handler therefore stores every mapped text value longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String` in expressions and delegates. A delivery is never refused for the length of a value. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`); without it the delivery is answered `500 internal_error` with an `errorId` (the explanation is in the log under it), before the idempotency key is claimed and before anything is started, so the sender's retry is processed after you add Spin. On a database other than Oracle you may raise the limit up to 4000. Numbers, booleans and the business key are not affected (the business key has its own column). A **correlation key** longer than the limit cannot match a variable (a variable that long is stored as a JSON object value, not a string), so such a correlating delivery finds no waiting instance (404). This connector has no BPMN connector id, so there is no output mapping to unwrap a converted value.

### Source expressions

| Expression | Value |
|---|---|
| `body` | the whole body as text |
| `method`, `route` | HTTP method, route id |
| `received` | arrival time, epoch milliseconds (number) |
| `header:<name>` | request header (case-insensitive) |
| `query:<name>` | first value of a query parameter |
| `$`, `$.a.b[0]`, `$['a.b']` | path into the JSON body (or the form fields); scalars keep their type (text, long, double, boolean), objects and arrays become compact JSON text |
| `const:<text>` | a constant |
| trailing `?` | optional: absent yields no value instead of a 422 |

### Responses

Every response is JSON: `{"status":"accepted|correlated|duplicate|error", "route":..., "processInstanceId":..., "error":<code>, "message":..., "errorId":...}`.

| Status | Code | Meaning |
|---|---|---|
| 202 | `accepted` | process started; the body has the instance id |
| 200 | `correlated` | message correlated |
| 409 or 200 | `duplicate` | the idempotency key was seen before and its first delivery completed; nothing started (200 when `on-duplicate: ok`) |
| 401 | `missing_signature`, `missing_token`, `missing_timestamp` | credentials absent |
| 403 | `invalid_signature`, `invalid_token`, `timestamp_out_of_tolerance`, `invalid_timestamp` | credentials wrong, or a replay outside the tolerance |
| 404 | `unknown_route` | no such route |
| 404 | `no_correlation_target` | no instance waits for the message (the sender should retry) |
| 405 | `method_not_allowed` | only POST |
| 409 | `ambiguous_correlation_target` | more than one instance matches |
| 413 | `payload_too_large` | body over `max-body-size` |
| 415 | `unsupported_content_type` | the route reads JSON fields but the body is neither JSON nor form |
| 422 | `unmappable_payload`, `invalid_json`, `invalid_form` | the body does not fit the mapping; `invalid_json` names only the parser exception class and the line and column, never the body text |
| 500 | `engine_failure`, `target_not_found`, `internal_error` | engine failure, or a route whose target cannot be reached: no process definition for the route's key in its tenant, no active definition starting on its message, or the key or message ambiguous across tenants (`target_not_found`). A suspended latest version of a process definition key is not a missing target: the engine refuses the start and the answer is `engine_failure`. The body carries only the generic code and an `errorId`; the process definition key, message name and tenant layout are never in a response (also not in the 404 and 409 correlation answers, which carry an `errorId` as well), only in the log under that `errorId`. The kind is decided from the exception type and engine queries, never from the wording of an engine message; when a query itself fails, the original failure is logged (query failure attached) and the answer follows from the exception type alone |
| 503 | `engine_unavailable`, `idempotency_store_unavailable`, `delivery_in_progress` | retrying may succeed (`Retry-After` is set): optimistic locking, transient database failure, idempotency store down, or a duplicate arrived while the first delivery with that key is still being processed |

Rejections are logged at WARN, engine failures at ERROR with the same `errorId`. Secrets and payloads are never logged or returned.

### Verification

A route must have at least one of `token` or `signature`, or say `allow-unauthenticated: true` explicitly; a route without either does not start. All configured checks must pass. Comparisons run in constant time.

- **Token**: `token.value` in the header `token.header` (default `Authorization` with prefix `Bearer `; use `header: X-Gitlab-Token`, `prefix: ""` for GitLab-style tokens). `previous-value` is accepted during rotation.
- **HMAC signature** of the raw body: `header`, `algorithm` (`HmacSHA256`, `HmacSHA1`, `HmacSHA512`), `prefix` (`sha256=`), `encoding` (`hex`, `base64`), optionally a `timestamp-header` with `tolerance` and a `signed-payload` template (`{timestamp}.{body}`) for replay protection. `previous-secret` is accepted during rotation.
- **Presets**: `github` (`X-Hub-Signature-256`, `sha256=`, idempotency key `X-GitHub-Delivery`) and `stripe` (`Stripe-Signature: t=...,v1=...`, five minute tolerance, idempotency key `$.id`, duplicates answered with 200 because Stripe retries every non-2xx). Explicit properties override a preset.
- Other senders are configured with the generic properties, for example Shopify: `header: X-Shopify-Hmac-Sha256`, `encoding: base64`, `idempotency.key: header:X-Shopify-Webhook-Id`. Only the GitHub and Stripe layouts are covered by known-vector tests.

### Idempotency

`idempotency.key` (a source expression) makes a route skip deliveries it has seen: a claim is stored before the engine call, completed after it, and released when the engine call fails, so the sender's retry is processed. Guarantees:

- A duplicate of a delivery that is still being processed is *not* acknowledged: it gets 503 `delivery_in_progress` with `Retry-After`, because the first delivery may still fail. Only a completed delivery is answered as `duplicate`.
- A claim is owned: `claim` returns a token and `release` frees only the unfinished claim that carries it. A late failure of a delivery whose claim expired (and was won again) or completed never frees another delivery's claim or forgets a completed key. The JDBC store uses the claim's expiry as the token, so the table is unchanged.
- The JDBC store restores the auto-commit setting of every connection it borrows, also when a statement fails. If handing the connection back fails after a claim was inserted, the claim counts as not acquired: it is released at once and the delivery is answered 503 `idempotency_store_unavailable` with `Retry-After`.
- `complete` is not guarded by the claim token: it records the outcome of the delivery under the key, and a late success of a delivery whose claim expired marks the key done even if another delivery has claimed it since. That is by design (the same event was processed, so a retry of it is a duplicate), and it is the reason the processing timeout should exceed the longest expected engine call.

Stores:

- `memory` (default): TTL map in the JVM; lost on restart, not shared between nodes.
- `jdbc`: a small table `OPERATON_WEBHOOK_IDEMPOTENCY` in the engine's database, using the engine's `DataSource` with its own auto-commit statements. Create it with `webhook-idempotency.sql` (Oracle: `webhook-idempotency-oracle.sql`, both in the jar under `io/github/kthoms/operaton/connector/webhook/idempotency/`) or set `initialize-schema: true`.
- Your own: implement `IdempotencyStore` (`claim` returning an `IdempotencyClaim` with a token, `complete`, `release(route, key, token)`) and expose it as a bean.

`idempotency.variable` additionally sets the key as a process variable so the process can detect duplicates itself.

Delivery is at-least-once: if the JVM dies between the engine commit and the completion of the claim, a redelivery after `processing-timeout` is processed again.

## Configuration

Prefix `operaton.extensions.connector.webhook.` (Spring Boot starter).

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `false` | expose the endpoints (they are public, so opt-in) |
| `base-path` | `/operaton-webhooks` | URL prefix, starts with `/`, no trailing `/` |
| `string-variable-limit` | `2000` | longest text stored as a string variable; longer values become JSON object values (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start |
| `idempotency.store` | `memory` | `memory` or `jdbc` |
| `idempotency.processing-timeout` | `5m` | how long a claimed, unfinished delivery blocks duplicates |
| `idempotency.table-name` | `OPERATON_WEBHOOK_IDEMPOTENCY` | JDBC table |
| `idempotency.initialize-schema` | `false` | create the JDBC table when missing |
| `routes.<id>.process-definition-key` | | definition to start |
| `routes.<id>.message-name` | | message to correlate or start by |
| `routes.<id>.tenant-id` | | tenant of definition or message |
| `routes.<id>.business-key` | | source expression |
| `routes.<id>.correlation-keys.<var>` | | source expressions; the target must have the variable equal to the value |
| `routes.<id>.variables.<var>` | `payload: body` | source expressions of the variables to set |
| `routes.<id>.body-format` | `auto` | `auto` (from Content-Type), `json`, `form`, `raw` |
| `routes.<id>.max-body-size` | `1MB` | larger bodies are refused with 413 |
| `routes.<id>.preset` | | `github` or `stripe` |
| `routes.<id>.allow-unauthenticated` | `false` | explicitly allow anonymous deliveries |
| `routes.<id>.token.value` / `previous-value` | | shared token (secret) |
| `routes.<id>.token.header` / `prefix` | `Authorization` / `Bearer ` | where the token is |
| `routes.<id>.signature.secret` / `previous-secret` | | HMAC secret (secret) |
| `routes.<id>.signature.header` | preset | signature header |
| `routes.<id>.signature.algorithm` | `HmacSHA256` | `HmacSHA1`, `HmacSHA256`, `HmacSHA512` |
| `routes.<id>.signature.prefix` | preset or empty | text before the signature |
| `routes.<id>.signature.encoding` | `hex` | `hex` or `base64` |
| `routes.<id>.signature.scheme` | `simple` | `simple` or `stripe` |
| `routes.<id>.signature.timestamp-header` | | header with the signed timestamp (unix seconds) |
| `routes.<id>.signature.signed-payload` | `{body}` | template with `{body}` and `{timestamp}` |
| `routes.<id>.signature.tolerance` | preset or none | maximum clock skew; enables replay protection |
| `routes.<id>.idempotency.key` | preset | source expression of the delivery id |
| `routes.<id>.idempotency.ttl` | `24h` | how long a key is remembered |
| `routes.<id>.idempotency.on-duplicate` | `conflict` | `conflict` (409) or `ok` (200) |
| `routes.<id>.idempotency.variable` | | also set the key as this process variable |

The route id is the last URL segment: letters, digits, `-` and `_`, up to 64 characters. Invalid configuration stops the startup with the route and the reason.

Plain engine plugin (`WebhookConnectorPlugin` setters): `routes`, `idempotencyStore`, `processingTimeoutMillis`, `stringVariableLimit` (default `2000`, see above), `serverEnabled` (default `false`), `serverHost` (`127.0.0.1`), `serverPort` (`8088`), `serverBasePath`, `serverThreads` (`8`), `serverRequestTimeoutMillis` (`10000`). The JDK server disconnects a client that takes longer than the request timeout to send the request body, so a stalled client cannot hold a worker thread; the time it spends on the request line and headers is not bounded by the connector (bound it in the reverse proxy, for example nginx `client_header_timeout`, or with the JDK system property `sun.net.httpserver.maxReqTime`). The JDK server speaks plain HTTP only and binds to loopback by default: put a reverse proxy in front for TLS.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The starter and the example are built against Spring Boot 4.1 (Operaton 2.2).

## Example

[`example/`](example/): a release gate. A signed GitHub `push` webhook starts the `deployment-approval` process, a signed Stripe-style `payment_succeeded` webhook releases the deployment; PostgreSQL via `compose.yaml`, Testcontainers IT with real signed HTTP requests.

## Development

```bash
cd connectors/webhook   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl webhook-connector -am verify -Doperaton.version=2.0.0   # another Operaton version
```

Design decisions and best guesses:

- The route id is the URL segment; there is no separate path property.
- POST only. PUT with form bodies is not supported because Spring consumes such bodies before the controller.
- A missing credential is 401, a wrong one 403; no matching waiting instance is 404 so that retrying senders try again.
- Bodies are read as UTF-8; the signature is computed over the raw bytes.
- The idempotency store is not part of the engine transaction (own auto-commit statements); the claim is released explicitly when the engine call fails.
- The in-memory store is capped (100000 keys) and fails loudly with 503 rather than dropping protection.
- Engine error messages are not returned to the sender; the `errorId` links the response to the log entry.
- Known-vector tests: the GitHub documentation example, RFC 2202/4231 vectors, and Stripe/Shopify-style vectors computed with `openssl`.
- **Long values:** the mapped variables pass through `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven, Apache-2.0, see `NOTICE`); it is the only ported code. n8n's Webhook node was only an inspiration for the scope.

Limitations: no TLS or rate limiting (use a reverse proxy); no WebFlux endpoint (servlet only); the JDK server has no header size limits beyond the JDK's own `sun.net.httpserver.*` properties.
