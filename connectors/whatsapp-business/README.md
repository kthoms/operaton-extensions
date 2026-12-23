# WhatsApp Business connector

Sends WhatsApp Business template and text messages from BPMN and correlates customer replies and delivery status updates from the Meta webhook to waiting process instances.

## When to use

Use it when a process talks to a person on WhatsApp and has to wait for the answer: an appointment process sends a template message with *Confirm* and *Cancel* buttons and waits at a message event for the customer's button reply; an order process sends a notice and wants to know when it was delivered or read.

It uses the [WhatsApp Business Cloud API](https://developers.facebook.com/docs/whatsapp/cloud-api) (Graph API, host `graph.facebook.com`, version pinned in configuration):

- **Template messages** with body parameters, a header parameter and quick-reply buttons. A business starts a conversation with a template that Meta approved.
- **Text messages** inside the 24-hour customer service window that opens when the customer writes to the business.
- **The webhook**: the `GET` verification handshake and signed `POST` deliveries (`X-Hub-Signature-256`). A customer message (text, button reply, list or button choice) is correlated by the sender's phone number; a status update (`sent`, `delivered`, `read`, `failed`) by the id of the sent message. Only waiting executions are correlated; no process is started.

Not for: media messages (sending images, documents or audio) and fetching received media (a media reply is correlated with its type only and nothing is downloaded), interactive list or reply-button messages as outbound messages, managing templates, the On-Premises API, group chats. A text message outside the 24-hour window is refused by WhatsApp (error `131047`, kind `OUTSIDE_WINDOW`): send a template instead.

Semantics to know before using it:

- **Sends are not part of the engine transaction.** A message that WhatsApp accepted stays sent if the transaction rolls back afterwards. A retried job does not send it a second time because the step carries an `idempotencyKey`: the connector remembers the confirmation of the key in memory (10,000 keys, per engine instance, lost on restart) and returns it instead of calling the API. Unless the model sets one, the connector and the delegate both derive the key from the step that runs, see [The derived idempotency key](#the-derived-idempotency-key): a loop, a multi-instance step, a called process or several process instances continued by one job send every message, and only a retry of the same job is skipped. After a restart, or on another node, a retry after a rolled-back transaction can send again. A key you set yourself replaces the derived one and is yours to keep unique: the same key with the same message is sent once, wherever it appears (for example `${execution.id}:${execution.currentActivityId}` in a loop sends once).
- **A timeout or a server error does not mean "not sent".** Only throttling (HTTP 429 or the Graph error codes 4, 80007, 130429, 131048 and 131056, which Meta's error reference lists as limits reached so that the message is not sent) is retried inside the call, at most `max-retries` times and within `max-call-duration`. `131048` is Meta's spam rate limit: repeated sends after it, the bounded retries included, can lower the phone number's quality rating; keep `max-retries` low if that matters. A transport failure, a timeout or a 5xx fails the step and the job retry sends again, which can deliver the message twice when WhatsApp had accepted it. WhatsApp has no idempotency key of its own.
- **Result variables can be unset after a confirmed send.** When WhatsApp answers 2xx but the answer carries no readable message id, or the answer is larger than 1 MiB (it is then not read at all), the step completes, a `WARN` is logged, and `messageId`, `recipient` and `messageStatus` that could not be read are `null` (the delegate leaves `whatsappMessageId`, `whatsappRecipient` and `whatsappMessageStatus` unset; over 1 MiB all three), so a reply or status update that correlates by `whatsappMessageId` finds no match for that message. Failing the step then would make the job retry send the message again. An error answer (non-2xx) over 1 MiB still fails the step.
- **A status update triggers one correlation per status.** One message produces `sent`, `delivered` and `read` in turn. A message catch event consumes the first; model a loop back to the catch event (or an event sub-process) to see later statuses.

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.whatsapp-business</groupId>
  <artifactId>whatsapp-business-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

The `whatsapp-business-send` connector needs the Connect plugin (`operaton-engine-plugin-connect`) next to the extension's plugin; the delegate does not. With the webhook on (app secret and verify token set) the engine needs Spin JSON (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`): a customer's reply can have 4096 characters, more than the largest string variable, and a reply longer than `string-variable-limit` is stored as a JSON value. The engine does not start with the webhook on and no JSON serializer, instead of dropping the first long reply later. Register the plugin in the engine configuration:

```java
WhatsappBusinessConfig whatsapp = new WhatsappBusinessConfig();
whatsapp.setAccessToken(System.getenv("WHATSAPP_ACCESS_TOKEN"));
whatsapp.setPhoneNumberId("106540352242922");
whatsapp.setAppSecret(System.getenv("WHATSAPP_APP_SECRET"));            // only for the webhook
whatsapp.setWebhookVerifyToken(System.getenv("WHATSAPP_VERIFY_TOKEN")); // only for the webhook
WhatsappBusinessPlugin plugin = new WhatsappBusinessPlugin();
plugin.setConfig(whatsapp);
processEngineConfiguration.getProcessEnginePlugins().add(plugin);
```

Without Spring, serve the webhook from any web layer through the handler the plugin creates once the engine is built; pass the raw request body and the header value unchanged:

```java
WhatsappWebhookHandler handler = plugin.webhookHandler().orElseThrow();
// GET  ?hub.mode=...&hub.verify_token=...&hub.challenge=...  ->  handler.verify(mode, token, challenge)
// POST with header X-Hub-Signature-256                        ->  handler.receive(signatureHeader, rawBody)
// answer with Response.status() and Response.body() (text/plain)
```

Spring Boot: the starter registers the plugin, the delegate bean `whatsappDelegate` and, in a servlet web application with `webhook.enabled=true`, the endpoint `GET|POST <webhook.path>`.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.whatsapp-business</groupId>
  <artifactId>whatsapp-business-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

```yaml
operaton.extensions.connector.whatsapp-business:
  access-token: ${WHATSAPP_ACCESS_TOKEN}
  phone-number-id: "106540352242922"
  app-secret: ${WHATSAPP_APP_SECRET}
  webhook-verify-token: ${WHATSAPP_VERIFY_TOKEN}
  webhook.enabled: true
```

The webhook endpoint is off by default because it needs a public URL and the app secret. With `webhook.enabled: true` and no `app-secret` or no `webhook-verify-token` the application does not start; the message names the missing property (never a value). While the process engine is still starting, the endpoint answers `503` (Meta retries). In the Meta app dashboard (WhatsApp, Configuration) enter `https://<public host>/operaton-whatsapp-business/webhook` as callback URL and the verify token, and subscribe to the field `messages`. The endpoint authenticates every request by its signature and must be reachable without a login. With Spring Security on the classpath, permit the path and exempt it from CSRF protection, and keep any filter in front of it from reading the body (for example through `getParameter`): the signature covers the raw bytes.

Shared engine / distribution: put `whatsapp-business-connector.jar` into the engine's `lib/` and register the plugin in code (a `ProcessEnginePlugin` or a process application that sets the configuration object). The settings are a bean with durations, which `bpm-platform.xml` cannot express, so they cannot be set there.

## Usage

### Send a template message with buttons and wait for the reply

Connector (`operaton:connectorId` is `whatsapp-business-send`), followed by the catch event for the reply:

```xml
<bpmn:message id="reply" name="whatsappReply"/>
...
<bpmn:serviceTask id="ask" name="Ask for confirmation">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:connectorId>whatsapp-business-send</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="to">${mobile}</operaton:inputParameter>
        <operaton:inputParameter name="template">appointment_reminder</operaton:inputParameter>
        <operaton:inputParameter name="language">en_US</operaton:inputParameter>
        <operaton:inputParameter name="bodyParameters">
          <operaton:list>
            <operaton:value>${patientName}</operaton:value>
            <operaton:value>${appointmentTime}</operaton:value>
          </operaton:list>
        </operaton:inputParameter>
        <operaton:inputParameter name="quickReplyPayloads">
          <operaton:list>
            <operaton:value>confirm</operaton:value>
            <operaton:value>cancel</operaton:value>
          </operaton:list>
        </operaton:inputParameter>
        <operaton:outputParameter name="whatsappMessageId">${messageId}</operaton:outputParameter>
        <operaton:outputParameter name="whatsappContact">${recipient}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
<bpmn:intermediateCatchEvent id="replyReceived" name="Reply received">
  <bpmn:messageEventDefinition messageRef="reply"/>
</bpmn:intermediateCatchEvent>
<!-- then branch on ${execution.getVariable('whatsappReplyPayload') == 'confirm'} -->
```

**Make the element after the catch event asynchronous** (`operaton:asyncBefore="true"` on it, as the [example](example/) does at the gateway `Confirmed?`). A correlated reply continues the process inside the webhook request from Meta, and Meta waits at most 20 seconds for the answer before it delivers the event again. Without the asynchronous boundary the work after the reply (an outbound Graph call, a database write, a slow listener) runs inside that request: when it is slow or fails, Meta gets a `500` or a timeout and redelivers, and the retries pile up. With it, the webhook only stores the reply and answers `200`; the rest runs in a job with the job executor's retries.

The output parameters matter for the inbound side: a reply is correlated to the instances whose process variable `whatsappContact` (`contact-variable`) equals the sender's number, and a status update to the instances whose `whatsappMessageId` (`message-id-variable`) equals the id of the message. `recipient` is the number as WhatsApp reports it, which is what its webhook reports as sender, so use it rather than the number you passed in.

Delegate (same parameters as input parameters; results as variables `<resultPrefix><Name>`, prefix `whatsapp` by default, which are `whatsappMessageId`, `whatsappRecipient` and `whatsappMessageStatus`):

```xml
<bpmn:serviceTask id="confirm" name="Send confirmation" operaton:delegateExpression="${whatsappDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="to">${whatsappContact}</operaton:inputParameter>
      <operaton:inputParameter name="text">Thank you, your appointment is confirmed.</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Without Spring, use `operaton:class="io.github.kthoms.operaton.connector.whatsappbusiness.delegate.WhatsappDelegate"`. The delegate reads only the parameters below from its local variables and leaves other local variables alone; a local variable named `token`, `accessToken`, `password`, `secret`, `appSecret`, `url`, `baseUrl`, `phoneNumberId`, `apiVersion` or `webhookVerifyToken` (any case) fails the task, because those are configuration.

### Call parameters

| Parameter | Required | Meaning |
|---|---|---|
| `to` | yes | Recipient in international format: digits with an optional leading `+`, 7 to 15 digits, no spaces. |
| `template` | one of `template` / `text` | The name of an approved template: lower-case letters, digits and `_`. |
| `language` | with `template` | The template's language code, `en` or `en_US`. |
| `bodyParameters` | no | A list of up to 50 texts (each 1 to 1024 characters) for `{{1}}`, `{{2}}`, ... of the body. |
| `headerParameters` | no | A list of at most one text for a text header. |
| `quickReplyPayloads` | no | A list of up to 10 payloads (each up to 256 characters); entry *n* is the payload of quick-reply button *n*. The customer's tap arrives as the reply's `whatsappReplyPayload`. |
| `text` | one of `template` / `text` | A free-form text of 1 to 4096 characters, only deliverable inside the 24-hour window. |
| `previewUrl` | no | With `text`: render a link preview (`true` or `false`, default `false`). |
| `idempotencyKey` | no | Up to 200 characters. Calls with the same key and the same message send once; the same key with a different message fails. Both the connector and the delegate default it to a key derived from the running step (see *Sends are not part of the engine transaction* above); set it only to share one key between steps on purpose. |
| `bpmnErrorOn` | no | A list or comma-separated text of non-retryable error kinds that are thrown as a BPMN error `WHATSAPP_<KIND>`: `AUTHENTICATION`, `INVALID_REQUEST`, `RECIPIENT`, `OUTSIDE_WINDOW`, `TEMPLATE`, `OTHER`. A retryable kind is refused here. |
| `resultPrefix` | no | Delegate only: prefix of the result variables (default `whatsapp`). |

Exactly one of `template` and `text` is required. Unknown parameters fail the connector task. Parameters that do not fit the kind of message (`language` with `text`, `previewUrl` with `template`) fail it too.

### The derived idempotency key

When the model gives no `idempotencyKey`, the connector and the delegate derive one from the step that runs. Inside a job (a step after an asynchronous continuation, a timer or a message) it is `job:<job id>:<anchor>:<path>:<n>`, built only from what is the same when the job is retried:

- **anchor**: the id of the root process instance of the sending step's instance tree, when that instance existed before the job ran; `+<process definition key>` when the job itself started it (a timer, message or signal start event, or a process started by a delegate), because such an instance gets a new id on every run.
- **path**: from the root down, for each process level the process definition key followed by the `loopCounter` of every multi-instance execution on the way (`#0`, `#1`, ...), the id of the call activity between two levels, and the id of the sending activity at the end, joined by `/`. Ids of executions, activity instances or process instances that the job created are never used: they are new on every run.
- **n**: the number of sends with the same anchor and path in this run of the job (a loop through the step), counted per engine command, so a retry counts from 1 again.

In the plain case (the job's own process instance, no call activity, no multi-instance) the key is `job:<job id>:<activity id>:<n - 1>`, the key of earlier versions, so a job that failed before an upgrade keeps its keys when it is retried after it. Outside a job (the step runs inside the command of an API call) the key is `act:<activity instance id>`, new for every visit, so it does not protect a retry: see "A send outside a job is not protected" below. A key longer than 200 characters is replaced by `sha256:` and its SHA-256.

#### A send outside a job is not protected

A send that does not run in a job gets a fresh `act:` key on every run, so running it again sends again. Something does run such a step again: the connector's own webhook answers `503` when storing a reply hits an optimistic-lock conflict, Meta redelivers the event, and a send step reached synchronously from the correlated reply (no asynchronous continuation in between) runs a second time, with a new key, so the customer gets the message twice. The same holds for any caller of your own that retries an API call that runs a send. Put `operaton:asyncBefore="true"` on every send step that can be reached synchronously from a correlated reply (or from any retrying caller); the send then runs in a job and the job-derived key applies:

```xml
<bpmn:intermediateCatchEvent id="replyReceived" name="Reply received">
  <bpmn:messageEventDefinition messageRef="reply"/>
</bpmn:intermediateCatchEvent>
<bpmn:serviceTask id="sendConfirmation" name="Send confirmation" operaton:asyncBefore="true">
  <!-- the connector call -->
</bpmn:serviceTask>
```

The [example](example/) does this: the gateway `Confirmed?` after the reply is `asyncBefore`, so `Send confirmation` runs in a job. The connector does not detect or warn about the unprotected case.

Limits, where a retry can still derive a different key (and send again) or two sends can share one (the second fails with "already used for a different message", or is skipped when the message is identical):

- **The multi-instance collection changes between the runs.** `loopCounter` *i* names position *i*, not the element: a collection that evaluates differently on the retry (changed in between, or computed from external state) reuses key *i* for another element. Mitigation: set an explicit `idempotencyKey` built from the element (for example the appointment id), or put `operaton:asyncBefore` before the multi-instance activity so the collection is evaluated and stored once.
- **The model changes between the runs**: a redeployment that a call activity with `binding="latest"` picks up, with renamed activities, or a process instance migration, gives new keys. Mitigation: pin the call activity to a version (`binding="version"` or `deployment`) and let running instances finish before a rename, or set an explicit `idempotencyKey` on sends that must survive a redeployment.
- **Several tokens of one instance with the same path triggered by one throw** (two tokens waiting at the same catch event in the same scope) are told apart only by `n`, in the engine's order of their event subscriptions. That order stays the same unless the set of subscriptions changes between the runs. Mitigation: give each token its own send step, or an explicit `idempotencyKey` built from data of the token (a business id such as an order or appointment id; not the contact number, which is personal data).
- **Delegate code whose number of sends depends on time, randomness or external reads** shifts `n`. Mitigation: keep the delegate's number of sends fixed, or set an explicit `idempotencyKey` per message.
- **A new job is new work**: a manual restart, a process instance modification or the next timer cycle runs under another job id and sends again. Mitigation: set an explicit `idempotencyKey` that names the business message (for example `confirm-A-1001`), so a restart, a modification or a new cycle is recognised as the same message and skipped.
- **Engines that share a WhatsApp number.** The confirmations are remembered per engine instance in memory, so two engines never share a key. Two engines in one JVM with the plain engine's default `DbIdGenerator` (numeric ids, one sequence per database) can derive the same key for different work; use the UUID generator (`StrongUuidGenerator`, the default of the Operaton Spring Boot starter) there. Mitigation: for several engines sharing one number, also set an explicit `idempotencyKey` and accept that the memory is per engine, so a shared guard needs one engine to send (a queue in front).

### Results

| Connector output / delegate variable | Meaning |
|---|---|
| `messageId` / `whatsappMessageId` | The id of the message (`wamid...`). |
| `recipient` / `whatsappRecipient` | The `wa_id` WhatsApp resolved the recipient to. |
| `messageStatus` / `whatsappMessageStatus` | The `message_status` of the answer, for example `accepted`. |

### Errors

| Kind | HTTP / Graph codes | Retryable | Meaning |
|---|---|---|---|
| `RATE_LIMITED` | 429; 4, 80007, 130429, 131048, 131056 | yes | Throttled; the message was not accepted. The call itself retries (HTTP 429 and each of these codes, whatever the HTTP status) up to `max-retries` times, waiting `Retry-After` (seconds or an HTTP date; else, or when it is negative or unparseable and logged at `WARN`, `retry-delay`) but never more than `max-retry-wait`; a longer wait fails the step at once so the job retry takes over. |
| `TEMPORARY` | 5xx; 1, 2, 131000 | yes | A failure on Meta's side. Not retried inside the call (the message may have been accepted); the job retry decides. |
| `AUTHENTICATION` | 401; 0, 10, 190, 200 to 299 | no | The token is invalid, expired or lacks a permission. |
| `INVALID_REQUEST` | 400; 100, 131008, 131009 | no | A malformed request. |
| `RECIPIENT` | 131026, 131030 | no | The recipient cannot receive the message (not on WhatsApp, or not in the allowed list of a test number). |
| `OUTSIDE_WINDOW` | 131047 | no | A free-form message outside the 24-hour window. |
| `TEMPLATE` | 132000 to 132099 | no | The template does not exist, is not approved or its parameters do not match. |
| `OTHER` | anything else | no | |

Every failure throws `WhatsappApiException` (kind, HTTP status, Graph code, `fbtrace_id` in the message) so the job fails visibly with the job's retries and an incident; kinds named in `bpmnErrorOn` throw a `BpmnError` instead. An exception message never contains the access token, the app secret or the verify token; the text of Meta's error is cut to 300 characters and cleaned of the configured secrets.

### Inbound events

What the webhook correlates, and the variables it sets (all `String` unless noted; texts over `string-variable-limit` are stored as JSON object values, which need Spin JSON; the engine refuses to start with the webhook on and no JSON serializer):

| Event | Message name | Correlated to | Variables |
|---|---|---|---|
| Customer message | `reply-message-name` (`whatsappReply`) | instances with `contact-variable` = sender | `whatsappReplyType` (`text`, `button`, `interactive`, `image`, ...), `whatsappReplyText` (the text, button text or chosen title), `whatsappReplyPayload` (quick-reply payload or chosen option id), `whatsappReplyMessageId`, `whatsappReplyTo` (id of the message answered), `whatsappReplyTimestamp` (`Long`, epoch seconds). A variable the event has no value for is not set. |
| Status update | `status-message-name` (`whatsappStatus`) | instances with `message-id-variable` = message id | `whatsappStatus` (`sent`, `delivered`, `read`, `failed`, `deleted`), `whatsappStatusTimestamp` (`Long`), `whatsappStatusErrorCode` and `whatsappStatusErrorTitle` of a failed message. |

How a delivery is answered: `200` handled, also for an event no execution waits for (logged at `INFO`), so that Meta stops resending it; `400` signed but not a WhatsApp Business notification (including a body that cannot be parsed at all), or an event without id or sender; an event without `metadata.phone_number_id` is ignored with a `WARN` (the number cannot be checked), like one for another number; `401` missing or wrong signature; `413` body over 3 MiB; `503` a temporary engine problem such as a concurrent update, or the process engine not built yet (Meta retries); `500` any other failure. The handshake answers `403` for a wrong token or mode and `400` for a challenge that is not 1 to 256 characters of letters, digits, `.`, `_`, `~`, `-`.

## Configuration

Plugin properties are the setters of `WhatsappBusinessConfig`; the starter binds the same names under `operaton.extensions.connector.whatsapp-business.*`. Invalid values stop the engine at startup with a message that names the setting.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Spring Boot only: whether the auto-configuration is active. |
| `access-token` | String | | **Required.** The access token of the WhatsApp Business account. Never defaulted, never logged. |
| `phone-number-id` | String | | **Required.** The id of the business phone number (digits). |
| `business-account-id` | String | | The id of the WhatsApp Business account (digits); informational. |
| `api-version` | String | `v21.0` | The Graph API version, `v<major>.<minor>`. |
| `base-url` | String | `https://graph.facebook.com` | The API host. Set from configuration only: a call never takes a host from a process variable. Plain `http` is refused unless the host is `localhost`, `127.0.0.1` or `[::1]`, or `allow-insecure-http` is on. Redirects are not followed. |
| `allow-insecure-http` | boolean | `false` | Allows plain `http` to a non-loopback host, for a proxy in a trusted network. The token then travels unencrypted; a `WARN` is logged at startup when this applies. |
| `connect-timeout` | Duration | `5s` | Connection setup, above 0 up to 10 minutes. |
| `request-timeout` | Duration | `15s` | One attempt until the answer is read completely, above 0 up to 10 minutes. |
| `max-call-duration` | Duration | `45s` | The whole call including retries and waits; at least `request-timeout`, up to 10 minutes. |
| `max-retries` | int | `2` | How often a throttled call (HTTP 429 or a throttling error code) is repeated, 0 to 10. |
| `retry-delay` | Duration | `1s` | The wait before a retry when the answer has no `Retry-After`, 0 up to 10 minutes. |
| `max-retry-wait` | Duration | `30s` | The longest `Retry-After` waited for, 0 up to 10 minutes; a longer one fails the call at once. |
| `string-variable-limit` | int | `2000` | The longest text stored in a string variable, 1 to 4000 (2000 is the Oracle column width, 4000 the width of the other databases). A longer reply is stored as a JSON object value. |
| `app-secret` | String | | The app secret of the Meta app: the HMAC key of `X-Hub-Signature-256`. Required with `webhook-verify-token` for the webhook; setting only one fails startup. |
| `webhook-verify-token` | String | | The verify token entered in the Meta app dashboard. |
| `reply-message-name` | String | `whatsappReply` | The BPMN message name of customer replies; no whitespace, up to 100 characters. |
| `status-message-name` | String | `whatsappStatus` | The BPMN message name of status updates. |
| `contact-variable` | String | `whatsappContact` | The process variable that holds the contact's number. |
| `message-id-variable` | String | `whatsappMessageId` | The process variable that holds a sent message's id. |
| `max-event-age` | Duration | `0` (off) | Events older than this, by the timestamp WhatsApp reports, are acknowledged and ignored; up to 30 days. |
| `remembered-events` | int | `10000` | How many event ids are remembered to drop duplicate deliveries, 1 to 1,000,000. |
| `webhook.enabled` | boolean | `false` | Spring Boot only: expose the webhook endpoint. Off by default: it needs a public URL and the app secret; `true` without `app-secret` and `webhook-verify-token` stops the start. |
| `webhook.path` | String | `/operaton-whatsapp-business/webhook` | Spring Boot only: the path of the endpoint. |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against a stub of the Graph API (see Development), shaped after the documented API of version `v21.0`.

## Example

[`example/`](example/): an appointment process sends a template message with *Confirm* and *Cancel* buttons, waits a day for the reply, sends a text confirmation for *Confirm* and asks the front desk to call the patient otherwise. WireMock plays the Graph API; the integration test plays Meta's signed webhook against the running application. Run it from the extension's root with its own `./mvnw`, see its [README](example/README.md).

## Development

```bash
cd connectors/whatsapp-business   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl whatsapp-business-connector,whatsapp-business-connector-spring-boot-starter -am verify -Doperaton.version=2.2.2   # one Operaton version
```

### Tests

The engine tests deploy BPMN models that use the connector, the delegate and the webhook on an embedded engine (in-memory H2) with the plugin registered. No emulator or image of the WhatsApp Business Cloud API exists, so the Graph API is a protocol-level stub (WireMock); the request and answer shapes follow the [Cloud API reference](https://developers.facebook.com/docs/whatsapp/cloud-api/reference/messages) and the webhook payloads the [payload examples](https://developers.facebook.com/docs/whatsapp/cloud-api/webhooks/payload-examples) of Meta's documentation, with throwaway numbers, ids and secrets. Deliveries are signed in the tests with the algorithm of the documentation (HMAC-SHA256 of the raw body, `sha256=` prefix). Three rounds: the happy path (template, text, delegate, button, text and interactive replies, statuses), bad input (parameters, signatures, body one byte over the cap, malformed deliveries, stale events, hostile handshake challenges, invalid settings at the boundaries) and failures (429 with and without `Retry-After`, 5xx, stalled and dribbling answers, an answer over the cap, an incident after the retries, a retried job that does not send twice, a loop and a multi-instance step that send every message, the class of the derived key in one table test (a multi-instance task, a loop, a multi-instance call activity, a called process called twice, a signal throw continuing three instances and a timer start, each run in one job that fails and is retried: every key of a run distinct, the retry deriving the same keys, a fourth receiver of the signal leaving the others' keys unchanged), a concurrent update answered `503`, two concurrent deliveries of one event correlating once, a redirect of the Graph API that is not followed).

### Design notes and best-guess decisions

- **Dependencies**: only the JDK `HttpClient`; `internal/LongText.java` is ported from CIB seven connect/ai-agent (Apache-2.0) via `connectors/ai-llm` (this copy from `connectors/telegram`, header kept), see `NOTICE` and `origin.yml`; `internal/Json.java` is copied from `connectors/telegram` (same owner, no NOTICE entry). Test dependencies: WireMock (Apache-2.0), the Operaton test and Spin modules (Apache-2.0), JUnit (EPL-2.0), AssertJ (Apache-2.0), H2 (MPL-2.0/EPL-1.0, test only), Logback (EPL-1.0/LGPL-2.1, test only).
- **One account per engine.** The issue lists one phone number id and one account; several numbers (CFG-6) are not modelled. A second number needs a second engine.
- **The connector id is `whatsapp-business-send`** (`<name>-<operation>`); sending is the only outbound operation of the issue. A delegate offers the same operation.
- **Correlation keys are process variables** (`whatsappContact`, `whatsappMessageId`), set by an output mapping, so the model states what a message waits for. Correlation is to waiting executions only (`executionsOnly`, through `MessageCorrelationBuilderImpl`, as in `connectors/sms`; every engine implementation type the connector uses is listed in [Internal API](#internal-api)); a reply with nobody waiting starts nothing even when a message start event has the same name. `correlateAll` is used: two instances waiting for the same number both continue.
- **No signed timestamp.** Meta signs the body but defines no replay window. Replays are met by the duplicate check (the ids of the last `remembered-events` events, in memory, lost on restart); `max-event-age` additionally ignores events whose own timestamp is old. After a restart a replay of a delivery older than the process's wait can correlate again; keep `max-event-age` on if replays matter. The default is `0` (off) on purpose: Meta redelivers an unacknowledged delivery for up to several days, and a short default would drop real retries. **Recommended: `max-event-age: P7D`** once the webhook is public; a captured signed delivery older than that is then ignored even after a restart. Caller-supplied idempotency keys are never logged or put in an error message; only a short SHA-256 prefix is.
- **Body cap 3 MiB**: Meta's documentation states payloads of up to 3 MB; this is an assumption taken from it, not a value tested against Meta.
- **Idempotency in memory.** Meta offers no idempotency key, so the connector's memory of confirmations (keyed by `idempotencyKey`) is the guard against a double send on a job retry in the same JVM; the limits are stated in [When to use](#when-to-use). The derived default key reads the current job from the engine's `CommandContext` and walks the running `ExecutionEntity` up to its root (engine implementation classes, see [Internal API](#internal-api)), because the job id, the ids of instances that existed before the job, definition keys, activity ids and loop counters are the only identifiers that are the same on every retry of a step.
- **Retries.** Only throttling is retried inside the call: HTTP 429 and the codes 4, 80007, 130429, 131048, 131056, which Meta's error reference (checked against https://developers.facebook.com/docs/whatsapp/cloud-api/support/error-codes) describes as rate or throughput limits that stop the message from being sent. The retry uses the same bounds as a 429 (`max-retries`, `Retry-After` up to `max-retry-wait`, `max-call-duration`). The error codes in the table above are the ones listed in Meta's error documentation at the time of writing, `OTHER` catches the rest.
- **Media** is never fetched, so there is no SSRF surface from media URLs. A media reply carries its type only.
- **Status updates per status** (see When to use) is how Meta delivers them; filtering a status in the extension would hide events from the model.
- **The base URL is configurable** for tests and proxies; it is configuration, never a call input.

### Internal API

The connector uses these engine implementation types in `src/main`. They exist with the same signatures in Operaton 2.0, 2.1 and 2.2, and the tests of every minor declared in `extension.yml` exercise them. "Whitelisted" refers to [`docs/conventions/internal-api.md`](../../docs/conventions/internal-api.md), whose approval rule covers plugins; a connector documents its uses here.

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | the plugin hooks (`preInit`), finding the plugin of the running engine, the variable serializers that store long text | none: the plugin contract takes this type | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin`, `AbstractProcessEnginePlugin` | the plugin base class and the plugin list | none: the plugin contract | yes |
| `org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin` | finding the plugin inside the composite that the Spring Boot starter wraps plugins in (`WhatsappAccount.find`) | none: the configuration exposes the plugin list only | no (connector) |
| `org.operaton.bpm.engine.impl.context.Context` | the configuration of the engine running the step (`WhatsappAccount.current`, the delegate), the command context and the BPMN execution context (connector, derived key) | none: a connector has no `DelegateExecution` and no public way to the running engine | no (connector) |
| `org.operaton.bpm.engine.impl.context.BpmnExecutionContext` | the execution running the connector, for the derived key (`WhatsappConnector`) | none: the connector API does not pass the execution | no (connector) |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext` | the job being executed (`getCurrentJob`) and the command the derived key's counter belongs to (`DefaultIdempotencyKey`) | none: no public API names the current job; the activity instance id changes on a retry | no (connector) |
| `org.operaton.bpm.engine.impl.persistence.entity.JobEntity` | the id and process instance of the current job (`DefaultIdempotencyKey`) | none, as above | no (connector) |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity` | walking from the sending execution to its root instance: parents, super executions, local `loopCounter`, definition keys (`DefaultIdempotencyKey`) | `DelegateExecution` has no parent or super execution | no (connector) |
| `org.operaton.bpm.engine.impl.db.entitymanager.DbEntityManager`, `cache.DbEntityCache` (`isTransient`) | telling a root instance that existed before the job from one the job created (`DefaultIdempotencyKey`) | none: no public API says whether an instance was created in the current command; verified on 2.0, 2.1, 2.2 | no (connector) |
| `org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl` | `executionsOnly()`: correlate webhook events to waiting executions only, never start a process (`WhatsappWebhookHandler`); checked when the handler is built | none: the public `MessageCorrelationBuilder` has no such switch | no (connector) |
