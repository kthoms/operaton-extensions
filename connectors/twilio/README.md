# Twilio connector

Sends SMS, MMS and WhatsApp messages (free text and approved content templates), starts and checks Twilio Verify one-time-code verifications and fetches message status through the Twilio REST API from BPMN service tasks.

## When to use

Use it when a process has to reach a person on their phone: text a delivery notice, send a WhatsApp template message ("your appointment is tomorrow"), confirm a sensitive step with a one-time code (payout release, password reset, sign-off), or look up whether a message was delivered. It authenticates with an account SID plus auth token or an API key and calls the Twilio REST API directly with the JDK HTTP client; there is no Twilio SDK on the classpath.

Not for everything in Twilio: voice calls, Conversations, Lookup, number provisioning and the Verify TOTP, push and passkey factors are not covered (the Verify channels `sms`, `call`, `whatsapp` and `email` are). Inbound traffic (delivery-status callbacks, incoming messages) is not handled here; see "Inbound callbacks" below for what the [webhook connector](../webhook/) can and cannot do. For SMS whose verified delivery status is correlated back into the sending process instance, use the [SMS connector](../sms/).

Phone numbers are personal data. The connector never writes a number in full to a log or an exception message (it shows `+*********10`), but the numbers you pass in and Twilio's answer (`to`, `from`) become process variables if you map them, and end up in history. Map only what you need and set a short history time to live.

## Installation

The connectors are registered through the Operaton Connect SPI. The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here, so add it yourself if your application does not have it. The artifact has no other runtime dependencies.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.twilio</groupId>
  <artifactId>twilio-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Configure at least one account (see Configuration); the application refuses to start without one. The starter also registers the delegate beans `sendMessageDelegate`, `fetchMessageDelegate`, `verifyStartDelegate` and `verifyCheckDelegate`.

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.twilio</groupId>
  <artifactId>twilio-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

```java
TwilioAccountConfig sms = new TwilioAccountConfig();
sms.setAccountSid(System.getenv("TWILIO_ACCOUNT_SID"));
sms.setApiKeySid(System.getenv("TWILIO_API_KEY_SID"));
sms.setApiKeySecret(System.getenv("TWILIO_API_KEY_SECRET"));
sms.setDefaultFrom(System.getenv("TWILIO_FROM"));
TwilioConnectorPlugin twilio = new TwilioConnectorPlugin();
twilio.setAccounts(Map.of("sms", sms));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(twilio);
```

**Shared engine**: put `twilio-connector-0.2.0.jar` into the engine's `lib/`. The plugin's `accounts` are objects, which the `bpm-platform.xml` property mapping (text, numbers, booleans only) cannot set, so a shared engine needs a small subclass of `TwilioConnectorPlugin` that builds its accounts in the constructor from environment variables, registered in `bpm-platform.xml` by its class name.

```java
public class EnvTwilioConnectorPlugin extends TwilioConnectorPlugin {
    public EnvTwilioConnectorPlugin() {
        this(System::getenv);
    }

    EnvTwilioConnectorPlugin(UnaryOperator<String> env) {
        TwilioAccountConfig config = new TwilioAccountConfig();
        config.setAccountSid(env.apply("TWILIO_ACCOUNT_SID"));
        config.setAuthToken(env.apply("TWILIO_AUTH_TOKEN"));
        config.setDefaultFrom(env.apply("TWILIO_FROM"));
        setAccounts(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvTwilioConnectorPlugin</class>
</plugin>
```

Registered like this, with no `<properties>`, the plugin serves the connectors of every deployment of the engine (the test `SharedEnginePluginTest` registers exactly this class).

**Twilio side**: create an API key (Console, Account, API keys) rather than using the auth token, buy or verify a sender (a number, a WhatsApp sender or an alphanumeric id) or create a Messaging Service, and for one-time codes create a Verify Service (`VA...`). WhatsApp template messages need a content template approved by WhatsApp (`HX...`).

## Usage

Four connector ids, each also available as a delegate. Parameters are the service task's input parameters; the response parameters are mapped with output parameters.

| Connector id | Delegate bean | What it does |
|---|---|---|
| `twilio-send-message` | `${sendMessageDelegate}` | send an SMS, MMS or WhatsApp message |
| `twilio-fetch-message` | `${fetchMessageDelegate}` | read the current status of a message |
| `twilio-verify-start` | `${verifyStartDelegate}` | send a one-time code |
| `twilio-verify-check` | `${verifyCheckDelegate}` | check a code the person entered |

Every connector also accepts `account` (the configured account name; optional when there is one account or a default) and `bpmnErrorOn` (see Errors). A misspelled or unknown parameter name fails the task. A required parameter that is missing or blank fails it too; there is no silent default except the ones named below.

**`twilio-send-message`**

| Parameter | Meaning |
|---|---|
| `to` (required) | E.164 number (`+4915112345678`), or `whatsapp:+4915112345678` for WhatsApp |
| `from` / `messagingServiceSid` | the sender (E.164, `whatsapp:+...` or alphanumeric id) or a Messaging Service (`MG...`); give at most one. With neither, the account's `default-from`, else its `default-messaging-service-sid`. For WhatsApp `to` and `from` must both carry the `whatsapp:` prefix |
| `body` | free text, up to 1600 characters (SMS, MMS and WhatsApp alike, as Twilio documents for one API request) |
| `mediaUrl` | up to 10 http(s) URLs: sends an MMS (or a WhatsApp media message). A collection, or text separated by whitespace or newlines (not by commas or semicolons: those can be part of a URL) |
| `contentSid`, `contentVariables` | an approved content template (`HX...`) and its variables, as a map or the text of a JSON object (`{"1":"Alice"}`); a template excludes `body` and `mediaUrl` |
| `statusCallback` | URL that receives delivery status updates; https (plain http for localhost only); default the account's `default-status-callback`. A callback URL that carries a secret belongs in `default-status-callback`, not here (see "What the history keeps") |

One of `body`, `mediaUrl` or `contentSid` is required. Results: `messageSid`, `status` (`queued`, `sent`, `delivered`, ...), `to`, `from`, `messagingServiceSid`, `direction`, `numSegments`, `numMedia`, `errorCode`, `errorMessage`, `dateCreated`, `dateSent`, `dateUpdated`, `price`, `priceUnit`. Absent values are `null`.

```xml
<bpmn:serviceTask id="notify" name="Text the customer">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="to">${customerPhone}</operaton:inputParameter>
        <operaton:inputParameter name="body">Your order ${orderId} has shipped.</operaton:inputParameter>
        <operaton:outputParameter name="messageSid">${messageSid}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>twilio-send-message</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

A WhatsApp template:

```xml
<operaton:inputParameter name="to">whatsapp:${customerPhone}</operaton:inputParameter>
<operaton:inputParameter name="from">whatsapp:+14155238886</operaton:inputParameter>
<operaton:inputParameter name="contentSid">HXxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx</operaton:inputParameter>
<operaton:inputParameter name="contentVariables">
  <operaton:map><operaton:entry key="1">${customerName}</operaton:entry></operaton:map>
</operaton:inputParameter>
```

**`twilio-fetch-message`**: `messageSid` (required). Same results as a send, with the current `status`, `errorCode`, `dateSent` and `price`. Use it after a wait to check delivery, or take the status from a callback.

**`twilio-verify-start`**: `to` (required; E.164 without the `whatsapp:` prefix, or an email address for channel `email`), `channel` (`sms` by default, `call`, `whatsapp`, `email`), `verifyServiceSid` (else the account's `default-verify-service-sid`), `locale` (for example `de`, `pt-BR`). Results: `verificationSid`, `status` (`pending`), `channel`, `to`.

**`twilio-verify-check`**: exactly one of `to` and `verificationSid` (`VE...`), the code as `code` (text of 4 to 10 digits; a number is refused because it would lose leading zeros) or as `codeVariable` (the name of a transient variable that holds it, see "What the history keeps"), optionally `verifyServiceSid`. Results: `approved` (boolean), `status` (`approved` or `pending`), `verificationSid`, `channel`, `to`. A wrong code is `approved = false` with status `pending`, not an error: loop back to ask again. Twilio limits the attempts per verification (five by default); beyond that it answers HTTP 429 with Twilio error 60202, which the check does not retry (see Errors). The code is never logged and never part of an exception message, and a wrong code is not echoed anywhere.

**Delegates** take the same parameters from the task's local input parameters and write results as variables `<prefix><Name>`: `twilioMessageSid`, `twilioStatus`, ... Delegate-only parameters: `resultPrefix` changes the prefix, `omitResults` (comma separated result names, for example `to,from`) leaves results out, so phone numbers are not written as variables. A delegate reads **all local variables of its activity**, so always declare its parameters as input parameters (`operaton:inputOutput` on the service task): with them the activity has its own scope and process variables do not leak in (tested, also with process variables named `password`, `token` and `headers`). Without an `inputOutput` block the activity runs in the process instance's scope and every process variable is a candidate. Consequences: unlike a connector a delegate ignores parameter names it does not know (a multi-instance task adds `loopCounter`; this is the repo's delegate convention), so a misspelled parameter name is silently ignored there, check the spelling; and a local variable named like a credential or endpoint (`password`, `token`, `secret`, `authToken`, `apiKey`, `baseUrl`, `headers`, ...) fails the delegate, in connectors and delegates alike.

```xml
<bpmn:serviceTask id="notify" name="Text release notice" operaton:delegateExpression="${sendMessageDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="to">${approverPhone}</operaton:inputParameter>
      <operaton:inputParameter name="body">Payout ${payoutId} was released.</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

### Long texts and the string-variable-limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on other databases. A delegate stores a result text longer than `string-variable-limit` (default 2000, 1 to 4000; any other value stops the engine) as an object value in the JSON data format, which reads back as the same string in expressions and delegates; that needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine and fails with an explanation without it. In practice only `errorMessage` can be that long. A connector leaves storing to your output mapping.

A send, a verification start and a code check must not fail while storing their result, because the job would run again and send the message or the code again. A delegate therefore computes before the call, for the operation and for the results the call does not list in `omitResults`, the longest text its result can hold. The numbers: SIDs 34 characters (two letters and 32 hex digits); message dates 31 (RFC 2822, for example `Thu, 30 Jul 2015 20:12:31 +0000`); message `status` up to 19 (`partially_delivered`), `direction` up to 14 (`outbound-reply`); message `to` and `from` up to 25 (`whatsapp:` plus an E.164 number of 16 characters; an alphanumeric sender id is 11); `priceUnit` 3; verification `status` up to 20 (`max_attempts_reached`), `channel` up to 8 (`whatsapp`) and verification `to` up to 254 (an email address, RFC 5321; a phone number is 16). Twilio's `errorMessage` (the [Message resource](https://www.twilio.com/docs/messaging/api/message-resource) documents a nullable string without a maximum) is **assumed** to fit 512 characters and `price` (a decimal string, also without a documented maximum) 32: assumptions, not documented numbers. That makes the bound **512** for `twilio-send-message` (**34** when the call lists `errorMessage` in `omitResults`, because the SID and the dates still have to be stored) and **254** for `twilio-verify-start` and `twilio-verify-check` (they have no `errorMessage`, so `omitResults=errorMessage` is rejected there as not a result of the operation). If the bound exceeds `string-variable-limit` and the engine has no JSON serializer, the operation is refused before any request. With the default limit of 2000 these operations need no Spin; a send needs it with a limit below 512, a verification with a limit below 254. `twilio-fetch-message` is not refused: a read changes nothing, so a failure to store the result is harmless to repeat.

After Twilio confirmed a send, a verification start or a code check, nothing fails the job any more (`ERR-9`; a retry would send the message or the code again). Two things can leave a result variable unset after a confirmed call, each with a `WARN` (operation, account, Twilio SID, the result name; never the value) and every other result variable still set. First, a result text longer than `string-variable-limit` when the engine has no JSON serializer (in practice Twilio's `errorMessage`, beyond the assumed 512 characters): `twilioErrorMessage` (with your `resultPrefix`). Second, a result that Twilio answers as an object or a list instead of a text, number or boolean: any text result of the operation (`status`, `to`, `from`, `price`, `priceUnit`, `direction`, `messagingServiceSid`, the dates; `verificationSid`, `status`, `channel`, `to` of a verification) stays unset, as do `numSegments`, `numMedia` and `errorCode` (`twilioNumSegments`, ...) when a send answers a non-numeric `num_segments`, `num_media` or `error_code` (Twilio documents numbers). A process must therefore expect any result except the SID to be unset after a confirmed call; the SID is set unless Twilio answered it as an object. Every other failure still fails the task; `twilio-fetch-message` still fails when its result cannot be stored or is an object or a list.

### Errors

- Every failure is an exception that reaches the engine, so the job fails, retries and creates an incident. `TwilioApiException` carries `getHttpStatus()`, `getTwilioCode()` (for example 21211, invalid `To` number) and `getMoreInfo()`; the message names the account, the operation, the HTTP status and Twilio's error code and text, with phone numbers masked and the account's secrets removed. `TwilioTimeoutException` is a call that exceeded `request-timeout`.
- `bpmnErrorOn` (comma separated) turns selected failures into a BPMN error you catch with an error boundary event. Entries are a status kind (`BAD_REQUEST` 400, `FORBIDDEN` 403, `NOT_FOUND` 404, `CONFLICT` 409) or a Twilio error code (`21211` invalid number, `21610` recipient unsubscribed, `60202` max check attempts). The BPMN error code is `TWILIO_` plus the entry: `TWILIO_NOT_FOUND`, `TWILIO_21610`. A Twilio code beats the status kind when both select the failure. The exact rule: only HTTP 4xx answers can become BPMN errors, and not an authentication failure (401, Twilio code 20003) and not throttling (429 with code 20429 or without a Twilio code); 5xx never can. A 429 with another code is a business result and can (Verify's 60202). A code entry for 20003, 20429 or 20500 to 20599 fails the task at once as a misconfiguration; a selector that matches a failure that may not become a BPMN error simply leaves it an exception and an incident. An entry that is neither a kind nor a number fails the task.
- Retries inside a call: HTTP 429 with Twilio code 20429 (or no Twilio error body) is repeated after `Retry-After` (else `retry-delay`), up to `max-retries`, and fails at once when Twilio asks for longer than `max-retry-wait`. A read (`twilio-fetch-message`) is also repeated after a 5xx. A send, a verification start or a check is **never** repeated after a server error, a lost connection or a timeout, because Twilio may already have processed it and the recipient would get a second message. Other 429 answers, for example Verify's 60202, are results and fail at once.
- `request-timeout` bounds the whole exchange, including reading the response body, not only the time until the headers.
- A response body is read up to 1 MiB (1048576 bytes); a larger answer fails the call with a `TwilioException` naming the operation and the cap, it is never truncated.
- Use `operaton:asyncBefore` and a bounded `failedJobRetryTimeCycle` on service tasks that send, so a retried job after an incident is a conscious decision. The plugin warns at startup when an account's worst-case call time exceeds the engine's job lock time, because a second node could then run the job again and send twice.

### Inbound callbacks (delivery status, incoming messages)

Twilio can POST a form (`application/x-www-form-urlencoded`) to your `statusCallback` URL on every status change (`MessageSid`, `MessageStatus`, optional `ErrorCode`) and to a number's incoming-message URL. The [webhook connector](../webhook/) can receive such a form and correlate a message or start a process from its fields, so this connector does not need an inbound side.

**The webhook connector cannot verify Twilio's `X-Twilio-Signature`.** The header is `base64(HMAC-SHA1(auth token, full request URL + the POST parameters sorted by name, each as name followed by value))`. The webhook connector's HMAC check does support `HmacSHA1` and `base64`, but it signs only the raw body (`signed-payload` templates know `{body}` and `{timestamp}`, not the request URL or sorted parameters), so it cannot reproduce this scheme, and no Twilio route preset exists. Nothing was added to the webhook connector for this.

What works today is authenticating the route with the webhook connector's token check instead of a signature: Twilio accepts HTTP Basic credentials in a callback URL (`https://twilio:LONG-RANDOM-SECRET@your.host/operaton-webhooks/twilio-status`), which it sends as an `Authorization: Basic ...` header. This proves the caller knows the shared secret; it does not protect the body against modification by a party who can read the traffic, so use HTTPS only (Twilio then also protects the secret in transit). This pairing was designed from both connectors' documentation; it was not run against live Twilio, and the YAML below is illustrative: its property names come from the webhook connector's README and are not checked by a test here.

```yaml
operaton:
  extensions:
    connector:
      webhook:
        enabled: true
        routes:
          twilio-status:                      # POST /operaton-webhooks/twilio-status
            token:
              value: ${TWILIO_CALLBACK_BASIC:}   # base64 of "twilio:LONG-RANDOM-SECRET"
              header: Authorization
              prefix: "Basic "
            body-format: form
            message-name: twilio_message_status
            correlation-keys:
              messageSid: "$.MessageSid"
            variables:
              messageStatus: "$.MessageStatus"
              messageErrorCode: "$.ErrorCode?"
```

A process that waits for the status stores the `messageSid` of the send as a process variable and waits on an intermediate message catch event named `twilio_message_status`. Twilio sends several callbacks per message (`queued`, `sent`, `delivered`), so catch them in a loop or use `twilio-fetch-message` after a wait instead. Adding true `X-Twilio-Signature` verification would need a new signature scheme in the webhook connector (a signed-payload template with the request URL and the sorted form parameters).

### What the history keeps

Verified by engine tests of this connector (embedded engine, history level `full`):

- A connector's input parameters (`operaton:inputOutput` inside `operaton:connector`) live in the connector's own scope and are **not** written as variables or history. The *source* of an expression such as `code = ${userCode}` is: the process variable `userCode` and its update details stay in the database and the history until the history time to live ends.
- A delegate's input parameters (`operaton:inputOutput` on the service task) are local variables of the activity and **are** historised (the test finds `code` in the historic variable instances).
- A **transient** variable is never persisted. Pass the Verify code through one: set a transient variable (`Variables.stringValue(code, true)`, or `{"value":"123456","type":"String","valueInfo":{"transient":true}}` in the REST API when completing a task) and name it in `codeVariable` (`<operaton:inputParameter name="codeVariable">otp</operaton:inputParameter>`). The connector or delegate reads it itself, and fails loudly (without echoing it) if the variable is missing, is not text or is **not transient**. The tests find the code in no runtime variable, historic variable or variable update. A transient variable lives for one command: the check must run in the same transaction as the step that sets it. Do not put `asyncBefore` (or any wait state) on the check task; if the variable is missing at an async boundary the task fails with a message that says exactly that (tested). Consequences of running the check inside the caller's transaction: the task completion that supplies the code fails if the check fails; and if Twilio approved the code but the answer was lost (timeout, connection loss), the transaction rolls back and the same code is then answered with 404 ("expired or already used"). Model that 404 as a path that sends a new code, as the example does (`bpmnErrorOn` `NOT_FOUND`). The window is `request-timeout` (worst case with retries `request-timeout * (max-retries + 1) + max-retry-wait * max-retries`, 130 s by default), spent inside an open database transaction and the caller's request.
- The example uses `codeVariable`. Task forms of Tasklist cannot set transient variables; submit the code through your own UI, the REST API or `PayoutService.enterCode` as the example does.
- A per-call `statusCallback` with credentials in the URL would be a process variable. Configure such a URL as `default-status-callback`. Credentials in a callback URL are scrubbed from error messages, and only https (or loopback) callback URLs are accepted.
- Phone numbers: connector results are mapped by you; a delegate writes every result (`twilioTo`, `twilioFrom`, ...) unless you list it in `omitResults`.

## Configuration

Prefix `operaton.extensions.connector.twilio.` (Spring Boot starter); on a plain engine the same names are setters of `TwilioAccountConfig` and `TwilioConnectorPlugin`. Secrets are never defaulted, never logged and never part of `toString()`. Invalid configuration stops the startup with the account and the reason.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | switch the auto-configuration off |
| `default-account` | | account used when a call names none; optional with exactly one account |
| `string-variable-limit` | `2000` | longest text a delegate stores as a string variable, 1 to 4000 (2000 is the text column on Oracle, 4000 fits the other databases); a longer text is stored as a JSON object value (Spin JSON needed), see "Long texts" |
| `accounts.<name>.account-sid` | | account SID `AC...` (required) |
| `accounts.<name>.auth-token` | | auth token (secret); use this or an API key |
| `accounts.<name>.api-key-sid` / `api-key-secret` | | API key `SK...` and its secret (secret); the calls still run in `account-sid` |
| `accounts.<name>.base-url` | `https://api.twilio.com/2010-04-01` | Messaging API endpoint; HTTPS required, plain HTTP only for localhost |
| `accounts.<name>.verify-base-url` | `https://verify.twilio.com/v2` | Verify API endpoint; same rule |
| `accounts.<name>.default-from` | | sender used when a call names none |
| `accounts.<name>.default-messaging-service-sid` | | Messaging Service `MG...` used when a call names none; excludes `default-from` |
| `accounts.<name>.default-verify-service-sid` | | Verify Service `VA...` used when a call names none |
| `accounts.<name>.default-status-callback` | | delivery status URL of every message of the account; https, plain http for localhost only; may carry Basic credentials |
| `accounts.<name>.connect-timeout` | `10s` | TCP connect timeout |
| `accounts.<name>.request-timeout` | `30s` | deadline of one whole exchange, body included |
| `accounts.<name>.max-retries` | `2` | repeats after HTTP 429 (and a 5xx on reads); 0 to 10 |
| `accounts.<name>.retry-delay` | `1s` | wait between retries when Twilio names none |
| `accounts.<name>.max-retry-wait` | `20s` | longest accepted `Retry-After` |
| `accounts.<name>.max-call-duration` | `PT3M` | The longest one call may take across all attempts, including the waits between them: no retry starts when it could not finish inside it (the wait plus one `request-timeout` must still fit). At least `request-timeout`, otherwise the engine refuses to start; at most `PT1H`. The default is above the worst case of the default retry settings (130 s), so it does not shorten a call that ran before this setting existed. |

Redirects are never followed, so the credentials only go to the configured host. Each duration is limited to one hour. The registry copies each account into a frozen snapshot when the engine starts: later changes to the configuration objects have no effect and the snapshot's setters throw. There is no proxy option: the client connects directly.

## Compatibility

Declared in `extension.yml`. The connector module and the Spring Boot starter module are built and tested (unit, WireMock and embedded-engine tests) on each of these versions; the example module and its integration test run once, on the default Operaton version of the build, not per minor:

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

Operaton 2.2's `Context.getProcessEngineConfiguration()` throws `IllegalStateException` outside a command where 2.0 and 2.1 return `null`; the account lookup handles both and reports a `TwilioException`.

## Example

[`example/`](example/): a payout confirmation. A large payout starts the `payout-confirmation` process, the approver is texted a one-time code (Verify), enters it through `PayoutService.enterCode` (a transient variable), a wrong code asks again, an expired or exhausted code ends the process through BPMN errors, and a right code releases the payout and texts a notice. WireMock stands in for Twilio; PostgreSQL via `compose.yaml`, Testcontainers IT.

## Development

Ported code: `delegate/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository (this copy is taken from the notion connector), see `NOTICE` and `origin.yml`.

```bash
cd connectors/twilio   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl twilio-connector -am verify -Doperaton.version=2.0.0   # another Operaton version
```

Tests use WireMock; no real Twilio call is made and no real credential appears anywhere (all SIDs and secrets in tests and the example are fake). The call-bounding tests use a local server that never answers and one that stalls the body.

Design decisions and best guesses:

- Connectors (not external-task workers) with delegate twins, in the shape of the Microsoft Graph connector: a `ProcessEnginePlugin` holds named accounts, connectors are registered through the Connect SPI, the starter adds the delegates.
- JSON through a small internal reader and writer (no JSON library); form-encoded requests built with the JDK.
- Strict inputs: in a connector, unknown parameter names, malformed numbers and SIDs, a template together with a body, and WhatsApp/plain mismatches fail before any request; a delegate (which sees all local variables) ignores unknown names but refuses credential-looking ones. Messages never repeat the offending value.
- A wrong Verify code is a result (`approved = false`), expiry (404) and exhaustion (429, 60202) are failures selectable with `bpmnErrorOn`.
- A send is not idempotent at Twilio, so only throttling answers (where Twilio did not process the request) are retried; a server error on a send surfaces as an incident.
- The Verify channel defaults to `sms`; this and the default sender, Messaging Service and Verify Service of an account are the only defaults.
- Sender kinds other than numbers, WhatsApp and alphanumeric ids (short codes) are not validated specially: a short code such as `12345` is refused as `from`; use a Messaging Service for those. No message scheduling, `ValidityPeriod`, `MaxPrice` or `SendAt` parameters; no Verify custom codes, rate-limit or fraud-guard parameters.
- Sources: written from the public Twilio API references (Messages, Content, Verify); no Twilio SDK code was used or ported; the only ported code is `delegate/LongText.java` (see above).
