# DocuSign connector

Sends documents for e-signature through DocuSign from BPMN processes: creates envelopes from templates, reads their status, downloads the signed PDF, voids envelopes and correlates DocuSign Connect callbacks (completed, declined, voided) back to the waiting process.

## When to use

Use it when a process needs a legally binding signature from people outside the engine: a contract process creates an envelope from a template, waits at a message event until the signers have finished, then downloads the signed PDF. The connector talks to the DocuSign eSignature REST API v2.1 with the JDK HTTP client (no vendor SDK) and authenticates with the JWT grant, so no user signs in and no token is stored.

Not for everything in DocuSign: there are no ad-hoc documents (templates only), no embedded signing, no bulk send, no templates or users administration. **Several accounts** are not supported: one engine, one DocuSign account (run another engine or register your own client for more). Connect callbacks are verified with HMAC only; Connect's Basic authentication and the XML format are not supported.

## Installation

The delegates are plain `JavaDelegate` classes, so the host needs nothing beyond the engine. The artifact has no runtime dependencies: calls use the JDK HTTP client.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.docusign</groupId>
  <artifactId>docusign-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

Configure the account (see [Configuration](#configuration)); the engine refuses to start with a missing or invalid setting, an unreadable private key or an OAuth host outside `allowed-hosts`.

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.docusign</groupId>
  <artifactId>docusign-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

```java
DocusignConfig config = new DocusignConfig();
config.setAccountId(System.getenv("DOCUSIGN_ACCOUNT_ID"));
config.setIntegrationKey(System.getenv("DOCUSIGN_INTEGRATION_KEY"));
config.setUserId(System.getenv("DOCUSIGN_USER_ID"));
config.setPrivateKey(System.getenv("DOCUSIGN_PRIVATE_KEY"));
config.setConnectHmacKeys(List.of(System.getenv("DOCUSIGN_CONNECT_HMAC_KEY"))); // only to receive Connect events
configuration.getProcessEnginePlugins().add(new DocusignPlugin(config));
```

Without Spring Boot, route the Connect webhook yourself: call `plugin.connectHandler().handle(headers, rawBodyBytes)` from your servlet or router and answer with the status and body it returns. Read at most `handler.maxBodyBytes() + 1` bytes and pass the bytes unchanged: the signature covers the exact bytes.

**Shared engine / distribution**: put `docusign-connector-VERSION.jar` into the engine's `lib/`. `DocusignConfig` is an object, which the `bpm-platform.xml` property mapping (text, numbers, booleans only) cannot set: subclass `DocusignPlugin`, build the config from environment variables in the constructor and register the subclass by class name.

### One-time DocuSign setup

1. Create an integration key (app) in the DocuSign admin console, add an RSA key pair and keep the private key. PKCS#8 (`BEGIN PRIVATE KEY`) and PKCS#1 (`BEGIN RSA PRIVATE KEY`, what DocuSign generates) are both read.
2. Have the impersonated user grant consent once (scope `signature impersonation`). Until then the token call fails with `consent_required`, and the message says so.
3. For callbacks: add a Connect configuration with JSON (not XML) delivery, the events *Envelope Completed*, *Declined* and *Voided*, the URL of your endpoint, and "Include HMAC Signature" with a key. Do not include documents in the payload: the connector fetches them itself.

## Usage

The four operations are delegates of service tasks. Parameters are the task's **input parameters** (`operaton:inputOutput`); results are process variables named `<resultPrefix><Name>` (default prefix `docusign`).

| Delegate class (package `...docusign.delegate`) | Input parameters | Results |
|---|---|---|
| `CreateEnvelopeDelegate` | `templateId`, `signers`, optional `emailSubject`, `emailBlurb`, `sent` (default `true`), `idempotencyKey`, `resultPrefix` | `docusignEnvelopeId`, `docusignStatus`, `docusignStatusDateTime` |
| `GetEnvelopeStatusDelegate` | `envelopeId`, optional `resultPrefix` | `docusignEnvelopeId`, `docusignStatus`, `docusignStatusDateTime`, `docusignVoidedReason` (voided envelopes only) |
| `DownloadSignedDocumentDelegate` | `envelopeId`, optional `resultPrefix` | `docusignDocument` (file value `<envelopeId>.pdf`, `application/pdf`), `docusignDocumentBytes` |
| `VoidEnvelopeDelegate` | `envelopeId`, `reason`, optional `resultPrefix` | `docusignEnvelopeId`, `docusignStatus` (`voided`) |

`signers` is a list of maps with `roleName` (the template's role), `name`, `email` and optionally `tabs`, a map of tab label to the value filled into the template's text tab. In BPMN:

```xml
<bpmn:serviceTask id="createEnvelope" name="Send contract for signature" operaton:asyncBefore="true"
                  operaton:class="io.github.kthoms.operaton.connector.docusign.delegate.CreateEnvelopeDelegate">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="templateId">${templateId}</operaton:inputParameter>
      <operaton:inputParameter name="signers">
        <operaton:list>
          <operaton:map>
            <operaton:entry key="roleName">Customer</operaton:entry>
            <operaton:entry key="name">${signerName}</operaton:entry>
            <operaton:entry key="email">${signerEmail}</operaton:entry>
            <operaton:entry key="tabs"><operaton:map><operaton:entry key="amount">${amount}</operaton:entry></operaton:map></operaton:entry>
          </operaton:map>
        </operaton:list>
      </operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Mark the create task `operaton:asyncBefore="true"`: the job id is what makes a retry safe (see below). Without it the task fails with a message that says so, unless you set `idempotencyKey` yourself.

**Waiting for the signers.** After "create", wait at message catch events named `docusign-envelope-completed`, `docusign-envelope-declined` and `docusign-envelope-voided` (an event-based gateway with all three, plus a timer, is the usual shape, see the [example](example/)). The connector correlates a Connect event to the process instances whose variable `docusignEnvelopeId` (the one the create task wrote) equals the envelope id, to **executions only**: it never starts a process, and a message start event is never triggered. It also sets `docusignEnvelopeStatus` to `completed`, `declined` or `voided`. A process that holds several envelopes needs one `resultPrefix` per envelope and a matching `connect.envelope-id-variable`, or one process instance per envelope.

**Connect endpoint** (Spring Boot, `connect.enabled=true`): `POST /operaton-docusign/connect`, in a servlet web application only. Answers:

| Status | Meaning |
|---|---|
| 200 | correlated; ignored (an event that is not completed/declined/voided); or a duplicate (an instance with that envelope id already ran and its history is still there, see [Duplicate events and history](#duplicate-events-and-history)) |
| 401 | no `X-DocuSign-Signature-1` header |
| 403 | no configured key produces a signature of the body, or `generatedDateTime` is outside the replay window |
| 400 | not JSON, or no event name, or no valid `data.envelopeId` |
| 404 | no waiting process instance holds that envelope id, and no history of one: DocuSign redelivers, which covers an event that arrives before the process reached its wait state. It is also the answer to a late or duplicate event when the history is not kept (history level below `audit`, or the instance already removed by history cleanup): DocuSign then redelivers until `connect.tolerance` (default 24 h) makes the delivery a 403 (stale) |
| 413 | the body is larger than `connect.max-body-bytes` |
| 503 | the engine is not built yet |

The signature is checked over the raw bytes before anything is parsed, in constant time, against every key in `connect.hmac-keys` and every `X-DocuSign-Signature-<n>` header, so keys can be rotated: configure old and new, switch DocuSign, remove the old one.

#### Duplicate events and history

The 200 answer for a duplicate (or late) event is read from the engine's history: the handler looks for a historic variable instance of the envelope id variable with that envelope id. That needs **history level `audit` or `full`** (the engine writes historic variable instances from `audit` on; at `activity` and `none` it writes none) **and** an instance that history cleanup has not removed yet (`historyTimeToLive` of the process). Without it, an event for an envelope that no instance waits for is indistinguishable from an event that came too early, and is answered with 404 (`unknown_envelope`): DocuSign redelivers it until `connect.tolerance` makes it a 403 (`stale_delivery`, default after 24 h), which ends the redelivery. This is harmless for the process (nothing is correlated twice) but noisy for the DocuSign Connect log, and it is covered by tests at the history levels `full`, `audit`, `activity` and `none`.

### What a process author can reach

A process author chooses the operation and its business inputs only: the template, the signers, an envelope id, a reason. The connector calls **only the configured DocuSign account's API** through the four operations. There is no URL, host or header input: the OAuth host comes from `environment`/`auth-host`, the API root from the account's `base_uri` (from `base-uri` or the userinfo answer, and in both cases the host must match `allowed-hosts`, the scheme must be `https`, redirects are never followed), and envelope ids are checked to be GUIDs before they are put in a path. The account id, the integration key, the user and the private key are configuration, never process variables.

For the same reason a delegate refuses a **local variable** (for example an input parameter) whose name is a credential or endpoint name: `token`, `accessToken`, `password`, `secret`, `privateKey`, `hmacKeys`, `integrationKey`, `url`, `baseUrl`, `baseUri`, `authHost`, `host` (case-insensitive). The task fails with a message naming the variable, never its value. Other local variables belong to the modeller and are ignored.

### Failures and retries

A failed call fails the job: the engine retries it (default 3 attempts) and raises an incident when they are used up. Inside one attempt the connector repeats an operation after a timeout, 429 or 5xx up to `max-retries` times. A 4xx other than 429 is not repeated.

Three settings bound the time, none of them is exceeded silently:

- `request-timeout` bounds **one HTTP request** (one attempt), headers and body: a server that stalls the body is cut there. What is left of `max-call-duration` caps it further.
- `max-call-duration` bounds the **whole connector call**: every request of it (the OAuth token and userinfo requests, the lookup, the operation, the repeat after a 401) and the waits between attempts. Before each repeat the connector fails the call at once when the wait plus one more `request-timeout` would pass it. The engine refuses to start when it is smaller than `request-timeout` or larger than one hour. Its default of 2 minutes stays below the job executor's default lock time of 5 minutes: raise it only together with the job's lock time.
- `max-retry-wait` caps a wait before a repeat. A `Retry-After` (or backoff) **longer than `max-retry-wait` is not slept**: the call fails at once with a `DocusignApiException` carrying the HTTP status (never a BPMN error), and the job's own retry takes over. A wait of exactly `max-retry-wait` is honoured.

**A retried job never creates a second envelope.** The create task sends a DocuSign `transactionId` derived from the job, the activity and the pass, and looks the envelope up by it (`GET /envelopes?transaction_ids=`) before every create. An envelope found by it is returned **whatever its status** (`created`, `sent`, `completed`, `declined`, `voided`): it is the envelope this job made, and the task reports its current status rather than creating another one. DocuSign keeps transaction ids for seven days, so a retry later than that creates a new envelope. **Void** reads the status first: an envelope that is voided already counts as success, a completed or declined one fails the task. Reads and the download are plain repeats.

## Configuration

Plugin settings are the setters of `DocusignConfig`; in Spring Boot the properties below bind to them.

| Property (`operaton.extensions.connector.docusign.`) | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Whether the auto-configuration is active. |
| `account-id` | required | The DocuSign account (GUID) envelopes are created in. |
| `integration-key` | required | The integration key (client id) of the app. |
| `user-id` | required | The GUID of the impersonated user. |
| `private-key` | required | PEM RSA private key of the integration key; `\n` stands for a line break. Secret: from the environment or a secret store, never a process variable. |
| `environment` | `DEMO` | `DEMO` (`account-d.docusign.com`) or `PRODUCTION` (`account.docusign.com`). |
| `auth-host` | from `environment` | Overrides the OAuth host (`host[:port]`); must be in `allowed-hosts`. |
| `base-uri` | from userinfo | Overrides the account's `base_uri`; must be in `allowed-hosts`. |
| `allowed-hosts` | `*.docusign.net,*.docusign.com` | Hosts the connector may call: exact names or `*.suffix` (not the suffix itself). The `base_uri` DocuSign reports is accepted only if its host matches. |
| `allow-insecure-http` | `false` | Accept `http` URLs and talk plain HTTP to the OAuth host, which sends the JWT assertion and the access token unencrypted. Tests and local stand-ins only; a warning is logged at startup when it is on. |
| `connect-timeout` | `PT5S` | TCP connect timeout. |
| `request-timeout` | `PT15S` | Longest one attempt (one HTTP request, response body included). |
| `max-call-duration` | `PT2M` | Longest the whole connector call may take: every request of it (token and userinfo included) and the waits between attempts. At least `request-timeout`, at most `PT1H`; keep it below the job lock time (5 min by default). |
| `max-retries` | `2` | Repeats after a timeout, 429 or 5xx (0 to 10). |
| `max-retry-wait` | `PT10S` | Longest wait before a repeat. A longer `Retry-After` fails the call at once (the job's retry takes over); it is never shortened or slept. Positive. |
| `max-document-bytes` | `26214400` | Largest PDF the download accepts. The file is stored in the engine's database: keep it small. |
| `connect.enabled` | `false` | Registers the Connect endpoint (Spring Boot, servlet). |
| `connect.path` | `/operaton-docusign/connect` | The endpoint path. |
| `connect.hmac-keys` | none | Connect HMAC keys; at least one is needed to receive callbacks. Secret. |
| `connect.tolerance` | `PT24H` | A delivery whose `generatedDateTime` is further from the clock is refused (403). `PT0S` turns the check off. DocuSign redelivers a failed delivery with its original timestamp, so keep it longer than an outage you want to survive. |
| `connect.max-body-bytes` | `1048576` | Largest accepted Connect body, in bytes: 1 to 16777216 (16 MiB), checked at startup. |
| `connect.message-prefix` | `docusign-envelope-` | Message names are this prefix plus `completed`, `declined`, `voided`. |
| `connect.envelope-id-variable` | `docusignEnvelopeId` | The process variable matched against the envelope id. |
| `connect.status-variable` | `docusignEnvelopeStatus` | The variable that receives the status. |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a contract signing process that sends a contract for signature, waits for DocuSign Connect to report the outcome, downloads the signed PDF and withdraws the request after 14 days.

## Development

```bash
cd connectors/docusign   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl docusign-connector,docusign-connector-spring-boot-starter -am verify -Doperaton.version=2.0.0
```

Tests run against a real embedded engine (H2) and WireMock for DocuSign's REST and OAuth endpoints: signed Connect payload fixtures (valid, rotated key, wrong key, tampered body, stale, one byte over the cap, hostile JSON), JWT claims and signature, token cache and renewal, a refused `base_uri`, 429 with `Retry-After` at and above `max-retry-wait`, 5xx (the token endpoint included), a stalled body, `max-call-duration` across token, userinfo and retries, the delegates in a real process (with `resultPrefix`), the duplicate answer at each history level, and a retried job that finds its envelope. A Connect event never starts a process, not even one with a message start event of the same name.

Fixture source: the WireMock responses and the Connect payloads are written by hand in the shapes of the [eSignature REST API v2.1 reference](https://developers.docusign.com/docs/esign-rest-api/reference/) (Envelopes: create, get, list status changes; EnvelopeDocuments: get), the [JWT grant and userinfo documentation](https://developers.docusign.com/platform/auth/jwt/jwt-get-token/) and the [Connect JSON SIM event format](https://developers.docusign.com/platform/webhooks/connect/json-sim-event-model/) with its [HMAC signature](https://developers.docusign.com/platform/webhooks/connect/hmac/). They are not recorded from DocuSign's servers; behaviour of the hosted service beyond those documents is not covered by a test.

Design decisions (best guesses, change them by issue):

- **No SDK.** The JWT is built and signed with the JDK (`SHA256withRSA`), the HTTP calls use `java.net.http`, JSON uses a small reader/writer copied from `connectors/stripe` (`internal/Json.java`), so the artifact has no runtime dependency. The PKCS#1 to PKCS#8 wrapping lets the key DocuSign generates be used as is.
- **One account per engine**, configured on the plugin (the other connectors with accounts keep a registry by name; DocuSign integrations seldom need more than one).
- **Templates only** for envelope creation: signer roles and text tab values. Embedded signing, custom documents and other tab types need more parameters than are justified without a use case.
- **Idempotency by `transactionId`** rather than a custom field, because DocuSign documents it for this purpose and offers a lookup by it. The lookup depends on DocuSign's list endpoint being up to date a moment after a create; in the rare case it is not, a retry creates a second envelope, and the first one stays open until it is voided.
- **404 for an unknown envelope** so that DocuSign redelivers; the price is that Connect configurations at account level, covering envelopes this engine did not create, produce 404s. Use envelope-level or sender-filtered Connect configurations.
- **Secrets** are never read from process variables, never in messages, logs or `toString()`.
- **Copied code:** `internal/Json.java` and `internal/CallContext.java` come from `connectors/stripe` (same repository, same license), with a "Copied from" note in the header.
- **Dependencies:** none at runtime. Test: WireMock standalone (Apache-2.0).

## Internal API

The Connect handler uses one non-public engine API: `MessageCorrelationBuilderImpl#executionsOnly()` (`org.operaton.bpm.engine.impl`). The public `MessageCorrelationBuilder` has no way to say "correlate to waiting executions only", and without it the engine starts a process through a message start event of the same name when no execution matches (an ended instance, a replayed event), answering as if the event had been correlated. A Connect event must never start a process, so the handler restricts every correlation with it. The method is present in Operaton 2.0, 2.1 and 2.2 (covered by the tests of each). On an engine whose builder is another class, or which lacks the method, the handler refuses to be built: the engine fails at startup (or at the first use, for a handler created by hand), never on a callback. Everything else uses the public engine API.
