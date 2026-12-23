# DocuSign connector

Sends documents for e-signature through DocuSign from BPMN processes: creates envelopes from templates, reads their status, downloads the signed PDF, voids envelopes and correlates DocuSign Connect callbacks (completed, declined, voided) back to the waiting process.

## When to use

Use it when a process needs a legally binding signature from people outside the engine: a contract process creates an envelope from a template, waits at a message event until the signers have finished, then downloads the signed PDF. The connector talks to the DocuSign eSignature REST API v2.1 with the JDK HTTP client (no vendor SDK) and authenticates with the JWT grant, so no user signs in and no token is stored.

Not for everything in DocuSign: there are no ad-hoc documents (templates only), no embedded signing, no bulk send, no templates or users administration. **Several accounts** are not supported: one engine, one DocuSign account (run another engine or register your own client for more). Connect callbacks are verified with HMAC only; Connect's Basic authentication and the XML format are not supported.

What to expect at run time: the create call goes to DocuSign **outside the engine's transaction**, so a job that fails after DocuSign accepted the envelope is retried; the retry finds that envelope by its `transactionId` instead of sending a second one, for as long as DocuSign keeps the transaction id (seven days, see [Failures and retries](#failures-and-retries)). Void is safe to repeat too, and the reads only read. Connect delivers **at least once**: an event is redelivered after any answer other than 200 (a 404 when no instance waits yet, a 500 when the engine failed), and a duplicate is answered 200 without being correlated twice (see [Duplicate events and history](#duplicate-events-and-history)). The signed PDF is stored in the engine's database and capped by `max-document-bytes` (default 25 MiB, at most 100 MiB); a text from DocuSign longer than `string-variable-limit` is stored as a JSON object value (see [Long texts](#long-texts-and-the-string-variable-limit)). A failure never becomes a BPMN error: it fails the job, which the engine retries and then turns into an incident.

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

```yaml
operaton:
  extensions:
    connector:
      docusign:
        account-id: ${DOCUSIGN_ACCOUNT_ID:}
        integration-key: ${DOCUSIGN_INTEGRATION_KEY:}
        user-id: ${DOCUSIGN_USER_ID:}
        private-key: ${DOCUSIGN_PRIVATE_KEY:}
        environment: DEMO            # PRODUCTION for live envelopes
        connect:
          enabled: true              # only to receive Connect events
          hmac-keys: ${DOCUSIGN_CONNECT_HMAC_KEY:}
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

DocuSign must reach the endpoint from the internet without a login: the endpoint authenticates each request by its HMAC signature. With Spring Security on the classpath, permit the path and exempt it from CSRF protection, or every delivery is refused with 401 or 403; no filter in front of it may read the body (for example through `getParameter`), because the signature covers the raw body:

```java
@Bean
@Order(1)
SecurityFilterChain docusignConnect(HttpSecurity http) throws Exception {
    return http.securityMatcher("/operaton-docusign/connect")
            .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
            .csrf(csrf -> csrf.disable())
            .build();
}
```

Without Spring Boot, route the Connect webhook yourself: call `plugin.connectHandler().handle(headers, rawBodyBytes)` from your servlet or router and answer with the status and body it returns. Read at most `handler.maxBodyBytes() + 1` bytes and pass the bytes unchanged: the signature covers the exact bytes.

**Shared engine / distribution**: put `docusign-connector-VERSION.jar` into the engine's `lib/` folder (it has no runtime dependencies) and register the plugin in `bpm-platform.xml`. Plugin `<properties>` there are plain values and cannot describe a `DocusignConfig`, so register a small subclass of `DocusignPlugin` whose no-argument constructor sets the configuration, reading the secrets from the environment:

```java
public class EnvDocusignPlugin extends DocusignPlugin {
    public EnvDocusignPlugin() {
        DocusignConfig config = new DocusignConfig();
        config.setAccountId(System.getenv("DOCUSIGN_ACCOUNT_ID"));
        config.setIntegrationKey(System.getenv("DOCUSIGN_INTEGRATION_KEY"));
        config.setUserId(System.getenv("DOCUSIGN_USER_ID"));
        config.setPrivateKey(System.getenv("DOCUSIGN_PRIVATE_KEY"));
        setConfig(config);
    }
}
```

```xml
<process-engine name="default">
  <!-- ... -->
  <plugins>
    <plugin>
      <class>com.example.EnvDocusignPlugin</class>
    </plugin>
  </plugins>
</process-engine>
```

The subclass's JAR goes into `lib/` next to the connector. `DocusignSharedEnginePluginTest` registers such a subclass by class name, without properties, and runs a delegate through it. Connect events then need your own route to `plugin.connectHandler().handle(...)`, as described above.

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

**Mark the step after the catch events `operaton:asyncBefore="true"`** (the download task in the [example](example/)). Without it, the correlation runs that step inside DocuSign's Connect request: a slow download keeps DocuSign waiting up to `max-call-duration`, and a failed one rolls the correlation back and answers 500, so the failure shows up as a redelivery in DocuSign's Connect log rather than as an incident in the engine. With it, the correlation commits at once and the step is a job with retries and an incident.

**Connect endpoint** (Spring Boot, `connect.enabled=true`): `POST /operaton-docusign/connect`, in a servlet web application only. Answers:

| Status | Meaning |
|---|---|
| 200 | correlated; ignored (an event that is not completed/declined/voided); `not_awaited` (logged as a WARN): the running instances that hold the envelope id wait at catch events for its other outcomes only, for example `completed` but not `declined`, so a redelivery cannot help; or a duplicate: the running instances that hold the envelope id already hold this status in `docusignEnvelopeStatus` (it was correlated before), or only ended instances held it and their history is still there, see [Duplicate events and history](#duplicate-events-and-history) |
| 401 | no `X-DocuSign-Signature-1` header |
| 403 | no configured key produces a signature of the body, or `generatedDateTime` is outside the replay window |
| 400 | not JSON, or no event name, or no valid `data.envelopeId` |
| 404 | no execution waits for that envelope id, and the event was not correlated before: DocuSign redelivers. `not_waiting` (logged as a WARN): a **running** process instance holds the envelope id but is not at the catch event yet (a user task, a reminder, an async continuation before the gateway); the redelivery reaches it once it waits. `unknown_envelope`: no process instance holds it, which covers an event that arrives before the create task committed. It is also the answer to a late event of an ended instance when the history is not kept (history level below `audit`, or the instance already removed by history cleanup): DocuSign then redelivers until `connect.tolerance` (default 24 h) makes the delivery a 403 (stale) |
| 413 | the body is larger than `connect.max-body-bytes` |
| 500 | `engine_failure` (logged at ERROR with the exception): the engine failed while correlating, for example a synchronous step after the catch event failed or the database refused. The correlation is rolled back and DocuSign redelivers; make the step after the catch events asynchronous (see above) |
| 503 | the engine is not built yet (logged at WARN). With `connect.enabled=true` and no `connect.hmac-keys` the application does not start at all, see below |

The signature is checked over the raw bytes before anything is parsed, in constant time, against every key in `connect.hmac-keys` and every `X-DocuSign-Signature-<n>` header, so keys can be rotated: configure old and new, switch DocuSign, remove the old one.

#### Duplicate events and history

When no execution waits for the envelope, the handler first looks at the **running** process instances whose variable `docusignEnvelopeId` holds it. If there are any, the event is a duplicate (200) only when every one of them already holds the event's status in `docusignEnvelopeStatus`, which only a correlation sets; otherwise it came too early (the instance is in a user task, a reminder or an async continuation before the catch event) and is answered 404 `not_waiting` with a WARN, so that DocuSign redelivers it until the instance waits. An instance that waits at the catch events of the envelope's other outcomes only (the model awaits `completed` and not `declined`) gets 200 `not_awaited` with a WARN: it is at its wait state, and a redelivery could not reach it. The `not_awaited` answer is given only when no running instance holds a subscription for this event's own status (one that reached the catch event after the failed correlation gets 404 `not_waiting`, so the redelivery correlates). Apart from `not_awaited` and the duplicate answers above, a running instance is never answered with a 200: it is either correlated or answered 404.

Only when no running instance holds the envelope id is the history read: a historic variable instance of the envelope id variable with that envelope id, whose process instance has **ended**, makes a late or duplicate event a 200. That needs **history level `audit` or `full`** (the engine writes historic variable instances from `audit` on; at `activity` and `none` it writes none) **and** an instance that history cleanup has not removed yet (`historyTimeToLive` of the process). Without it, an event for an envelope that no instance waits for is indistinguishable from an event that came too early, and is answered with 404 (`unknown_envelope`): DocuSign redelivers it until `connect.tolerance` makes it a 403 (`stale_delivery`, default after 24 h), which ends the redelivery. This is harmless for the process (nothing is correlated twice) but noisy for the DocuSign Connect log, and it is covered by tests at the history levels `full`, `audit`, `activity` and `none`, and with a user task between the create task and the catch event.

**Replay window.** A delivery is accepted while its signed `generatedDateTime` is at most `connect.tolerance` (default `PT24H`) in the past and at most 5 minutes in the future (clock skew) of the engine's clock. The signature covers the body only, so within that window a captured, validly signed delivery can be sent again by anyone who can reach the endpoint. Against the instance it was meant for this changes nothing (a duplicate, see above). It is correlated, though, to **any other** instance that waits for the same envelope id at that time, for example a new instance started with an envelope id copied from the first one. Keep `connect.tolerance` as short as the redelivery you need to survive, restrict who can reach the endpoint (DocuSign's published IP ranges, mutual TLS at the proxy), and do not start several instances that wait for one envelope id. `connect.tolerance` is at most `PT72H`. Turning the window off takes two settings, so it cannot happen through a mistyped value: `connect.tolerance=PT0S` **and** `connect.allow-replay=true` (either one alone stops the engine at startup), and a WARN is logged when the handler is built; any captured delivery can then be replayed at any time.

### What a process author can reach

A process author chooses the operation and its business inputs only: the template, the signers, an envelope id, a reason. The connector calls **only the configured DocuSign account's API** through the four operations. There is no URL, host or header input: the OAuth host comes from `environment`/`auth-host`, the API root from the account's `base_uri` (from `base-uri` or the userinfo answer, and in both cases the host must match `allowed-hosts`, the scheme must be `https`, redirects are never followed), and envelope ids are checked to be GUIDs before they are put in a path. The account id, the integration key, the user and the private key are configuration, never process variables.

For the same reason a delegate refuses a **local variable** (for example an input parameter) whose name is a credential or endpoint name: `token`, `accessToken`, `password`, `secret`, `privateKey`, `hmacKeys`, `integrationKey`, `url`, `baseUrl`, `baseUri`, `authHost`, `host` (case-insensitive). The task fails with a message naming the variable, never its value. Other local variables belong to the modeller and are ignored.

### Failures and retries

A failed call fails the job: the engine retries it (default 3 attempts) and raises an incident when they are used up. Inside one attempt the connector repeats an operation after a timeout, 429 or 5xx up to `max-retries` times. A 4xx other than 429 is not repeated.

Three settings bound the time, none of them is exceeded silently:

- `request-timeout` bounds **one HTTP request** (one attempt), headers and body: a server that stalls the body is cut there. What is left of `max-call-duration` caps it further.
- `max-call-duration` bounds the **whole connector call**: every request of it (the OAuth token and userinfo requests, the lookup, the operation, the repeat after a 401, and the wait for another call that is getting a token) and the waits between attempts. Before each repeat the connector fails the call at once when the wait plus one more `request-timeout` would pass it. The engine refuses to start when it is smaller than `request-timeout` or larger than one hour, and logs a WARN at startup when it reaches the job executor's lock time (`lockTimeInMillis`, 5 minutes by default): a call that outlives the job's lock lets another node run the job again while the first still runs, and both can miss the envelope in their lookup and create one each. Its default of 2 minutes stays below the default lock time: raise it only together with the job's lock time.
- `max-retry-wait` caps a wait before a repeat. Without a `Retry-After` the wait is the exponential backoff: `retry-delay` (default 500 ms), doubled per repeat. `Retry-After` is read as whole seconds or as an HTTP date (RFC 1123, measured against the engine's clock; a date in the past is no wait). A negative or unparseable value is logged at WARN (without the value) and the exponential backoff decides. A `Retry-After` (or backoff) **longer than `max-retry-wait` is not slept**: the call fails at once with a `DocusignApiException` carrying the HTTP status (never a BPMN error), and the job's own retry takes over. A wait of exactly `max-retry-wait` is honoured.

**A retried job never creates a second envelope.** The create task sends a DocuSign `transactionId` derived from the job and the call's place in the process (see [The derived idempotency key](#the-derived-idempotency-key)), and looks the envelope up by it (`GET /envelopes?transaction_ids=`) before every create. An envelope found by it is returned **whatever its status** (`created`, `sent`, `completed`, `declined`, `voided`): it is the envelope this job made, and the task reports its current status rather than creating another one. DocuSign keeps transaction ids for seven days, so a retry later than that creates a new envelope. Mitigation: keep the create task's automatic retries inside seven days (a `failedJobRetryTimeCycle` on the task whose total wait stays below seven days). An **incident on a create task that is older than seven days** is resolved by checking DocuSign before retrying: look in the account for an envelope from that template to that signer, and if one exists, set `docusignEnvelopeId` on the instance and move the instance past the create task (process instance modification) instead of retrying the job; retry the job only when there is none. **Void** reads the status first: an envelope that is voided already counts as success, a completed or declined one fails the task. Reads and the download are plain repeats.

#### The derived idempotency key

Unless the task sets `idempotencyKey`, the key (a name-based UUID of it is the `transactionId`) is derived only from what stays the same when the engine retries a failed job:

```
operaton:<job id>:<anchor>:<path>:<n>
```

- **job id**: the engine keeps it across the retries of a job.
- **anchor**: the id of the root process instance of the calling execution, when that root existed before the job ran; `+<process definition key>` of the root when the job itself created it (a timer start event, a delegate that starts a process), because such a root gets a new id on every run.
- **path**: from the root down to the task, per process level the process definition key, followed by `#<loopCounter>` of each multi-instance level, outermost first, and between two levels the call activity's id; at the end the task's id. Example: `contract#1/signAll/signing#0/createEnvelope`.
- **n**: the number of this call among the calls with the same anchor and path in this run of the job: a loop back to the task, or several tokens of one instance at the same task.

No id that the engine creates inside the job is used (executions, called process instances, event subscriptions, activity instances), and no process definition id (a call activity with `binding="latest"` can resolve to a newer version on the retry). So the keys are distinct for every call of one run (multi-instance items, call activity children, loop passes, the instances a signal or message thrown in the job continues), and the retry of the job derives the same keys in the same order. Each receiver of a signal is anchored by its own root, so a receiver that starts or stops waiting between two runs does not move a key from one instance to another.

**The plain case has a short form:** a call in the job's own process instance, at its top level and outside multi-instance, gets `operaton-<process instance>-<job>-<activity>-<n>`: the anchor is the job's own process instance and the path is the activity id alone, so nothing more is needed to keep the keys apart.

Limits: in these cases the retry can derive another key, or reuse one, and set `idempotencyKey` yourself when they apply to you.

- **The collection of a multi-instance activity changes between two runs.** `#<loopCounter>` names a position, not the element: when the collection evaluates differently on the retry (the variable was changed between the runs, the expression reads external state), position *i* gets the key of the earlier element *i*, and the lookup returns that element's envelope.
- **The model changes between two runs**: a redeployment that a call activity with `binding="latest"` picks up and that renames activities, or a migration of the instance. The new keys create a second envelope.
- **Several tokens with the identical path in one pre-existing instance, continued by one throw** (two tokens waiting at the same catch event in the same scope) fall back to `n`, which follows the engine's order of their event subscriptions. That order is stable while the set of subscriptions does not change between the runs.
- **Delegate code whose number of calls depends on time, randomness or external reads** shifts `n`.
- **A retry under a new job id is new work to the key**: a manual restart, a process instance modification, a new timer cycle.
- **Engines that share one DocuSign account and use the engine's default `DbIdGenerator`** (plain engines; the Spring Boot starter uses UUIDs) can derive equal keys: numeric job and process instance ids repeat across separate databases, and after a database is restored from a backup. Configure the UUID id generator (`StrongUuidGenerator`) for such engines, or give each its own DocuSign account. DocuSign keeps a transaction id for seven days.

#### Long texts and the string-variable-limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on the other databases. The delegates store every text that comes from DocuSign (`docusignStatus`, `docusignStatusDateTime`, `docusignVoidedReason`) through one chokepoint: a text longer than `string-variable-limit` (default 2000, 1 to 4000; any other value stops the engine) is stored as an object value in the JSON data format, which reads back as the same string in expressions and delegates. That needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine; without it the task fails with a message naming the setting, never with a database error at flush time. The envelope id (`docusignEnvelopeId`) is the exception: it is checked to be a GUID (36 characters) and stored as a plain string, whatever `string-variable-limit` is, because the Connect handler correlates on it as a string. The status, the date and the voided reason are DocuSign's texts, and the voided reason is free text a sender types. Unlike a connector whose writes are not safe to repeat, no operation is refused before the call when Spin is missing: a failure to store the result after DocuSign answered is retried, and the retry finds the envelope by its `transactionId` (create) or reads the status first (void), so nothing is done twice. The status the Connect handler sets (`completed`, `declined`, `voided`) is a fixed short text.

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
| `max-call-duration` | `PT2M` | Longest the whole connector call may take: every request of it (token and userinfo included) and the waits between attempts. At least `request-timeout`, at most `PT1H`; keep it below the job executor's lock time (5 min by default): the engine logs a WARN at startup when it is not. |
| `max-retries` | `2` | Repeats after a timeout, 429 or 5xx (0 to 10). |
| `retry-delay` | `PT0.5S` | First wait before a repeat when DocuSign sends no `Retry-After`, doubled per repeat. Positive. |
| `max-retry-wait` | `PT10S` | Longest wait before a repeat. A longer `Retry-After` fails the call at once (the job's retry takes over); it is never shortened or slept. Positive. |
| `max-document-bytes` | `26214400` | Largest PDF the download accepts, 1 byte to 104857600 (100 MiB; any other value stops the engine). The download is held in memory two to three times and the file is stored in the engine's database: keep it small. |
| `string-variable-limit` | `2000` | Longest DocuSign text a delegate stores as a string variable, 1 to 4000 (2000 is the text column on Oracle, 4000 fits the other databases); a longer text is stored as a JSON object value (Spin JSON needed), see [Long texts](#long-texts-and-the-string-variable-limit). |
| `connect.enabled` | `false` | Registers the Connect endpoint (Spring Boot, servlet). |
| `connect.path` | `/operaton-docusign/connect` | The endpoint path. |
| `connect.hmac-keys` | none | Connect HMAC keys; at least one is needed to receive callbacks, and `connect.enabled=true` without one stops the application at startup. Secret. |
| `connect.tolerance` | `PT24H` | A delivery whose `generatedDateTime` is older than this, or more than 5 minutes in the future, is refused (403). Positive, at most `PT72H`; `PT0S` only together with `connect.allow-replay=true`. DocuSign redelivers a failed delivery with its original timestamp, so keep it longer than an outage you want to survive. |
| `connect.allow-replay` | `false` | The explicit opt-in to turn the replay check off: needs `connect.tolerance=PT0S` (and is refused with any other value). See [Replay window](#duplicate-events-and-history). |
| `connect.max-body-bytes` | `1048576` | Largest accepted Connect body, in bytes: 1 to 16777216 (16 MiB), checked at startup. |
| `connect.message-prefix` | `docusign-envelope-` | Message names are this prefix plus `completed`, `declined`, `voided`. |
| `connect.envelope-id-variable` | `docusignEnvelopeId` | The process variable matched against the envelope id. |
| `connect.status-variable` | `docusignEnvelopeStatus` | The variable that receives the status. Must not be `docusignStatus`, the variable the delegates write the polled status to (refused at startup): the duplicate check would read it as an event that was correlated before. The same holds for a variable a `resultPrefix` makes the delegates write. |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

External systems: the tests run against WireMock 3.13.2 stubs of the DocuSign eSignature REST API v2.1 and its OAuth (JWT grant) endpoints, and against signed Connect JSON SIM event payloads; no test calls DocuSign's servers (see [Development](#development)).

## Example

[`example/`](example/): a contract signing process that sends a contract for signature, waits for DocuSign Connect to report the outcome, downloads the signed PDF and withdraws the request after 14 days.

## Development

```bash
cd connectors/docusign   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl docusign-connector,docusign-connector-spring-boot-starter -am verify -Doperaton.version=2.0.0
```

Tests run against a real embedded engine (H2) and WireMock for DocuSign's REST and OAuth endpoints: signed Connect payload fixtures (valid, rotated key, wrong key, tampered body, stale, one byte over the cap, hostile JSON), JWT claims and signature, token cache and renewal, a refused `base_uri`, 429 with `Retry-After` at and above `max-retry-wait`, 5xx (the token endpoint included), a stalled body, `max-call-duration` across token, userinfo and retries, the delegates in a real process (with `resultPrefix`), the duplicate answer at each history level and for a running instance that does not wait yet, a retried job that finds its envelope, and the derived idempotency key per shape of repeated call in one job (parallel multi-instance task, loop, multi-instance call activity, a called multi-instance process called twice, a signal that continues three instances, a timer start), each run, failed and run again (`DocusignKeyDerivationTest`). A Connect event never starts a process, not even one with a message start event of the same name.

Fixture source: the WireMock responses and the Connect payloads are written by hand in the shapes of the [eSignature REST API v2.1 reference](https://developers.docusign.com/docs/esign-rest-api/reference/) (Envelopes: create, get, list status changes; EnvelopeDocuments: get), the [JWT grant and userinfo documentation](https://developers.docusign.com/platform/auth/jwt/jwt-get-token/) and the [Connect JSON SIM event format](https://developers.docusign.com/platform/webhooks/connect/json-sim-event-model/) with its [HMAC signature](https://developers.docusign.com/platform/webhooks/connect/hmac/). They are not recorded from DocuSign's servers; behaviour of the hosted service beyond those documents is not covered by a test.

Design decisions (best guesses, change them by issue):

- **No SDK.** The JWT is built and signed with the JDK (`SHA256withRSA`), the HTTP calls use `java.net.http`, JSON uses a small reader/writer copied from `connectors/stripe` (`internal/Json.java`), so the artifact has no runtime dependency. The PKCS#1 to PKCS#8 wrapping lets the key DocuSign generates be used as is.
- **One account per engine**, configured on the plugin (the other connectors with accounts keep a registry by name; DocuSign integrations seldom need more than one).
- **Templates only** for envelope creation: signer roles and text tab values. Embedded signing, custom documents and other tab types need more parameters than are justified without a use case.
- **Idempotency by `transactionId`** rather than a custom field, because DocuSign documents it for this purpose and offers a lookup by it. The lookup depends on DocuSign's list endpoint being up to date a moment after a create; in the rare case it is not, a retry creates a second envelope, and the first one stays open until it is voided. Mitigation: both envelopes carry the same `transactionId` and the same template and signer, so a stray one is found in DocuSign and voided there, or with `VoidEnvelopeDelegate`. The signers of the stray envelope receive a second invitation until it is voided. An answer that is not a list, or a list whose entries are not objects, fails the job instead of being read as "none found".
- **404 for an unknown envelope** so that DocuSign redelivers; the price is that Connect configurations at account level, covering envelopes this engine did not create, produce 404s. Use envelope-level or sender-filtered Connect configurations.
- **Secrets** are never read from process variables, never in messages, logs or `toString()`.
- **Document size and clock skew**: `max-document-bytes` is at most 100 MiB (the download is buffered in memory two to three times), and a Connect delivery dated more than 5 minutes in the future is refused; both numbers are best guesses, change them by issue.
- **Connect HMAC keys are used as text**: each key of `connect.hmac-keys` is used as its UTF-8 bytes, exactly as the DocuSign admin console shows it, not Base64-decoded. The signature header is Base64 of the HMAC-SHA256 of the raw body. This is a best guess from DocuSign's [HMAC verification guide](https://developers.docusign.com/platform/webhooks/connect/hmac/), not checked against DocuSign's servers (the tests sign with the key's UTF-8 bytes); if a key from the admin console does not verify, open an issue.
- **The envelope id is a plain String variable**, not a long-text value: the Connect handler correlates on it as a string, so `docusignEnvelopeId` is stored as a STRING whatever `string-variable-limit` is, after a check that it is a GUID (36 characters). The other texts DocuSign returns still go through the limit (see [Long texts](#long-texts-and-the-string-variable-limit)).
- **No BPMN error mapping**: every failure is an exception; the job fails, the engine retries it and raises an incident. A best guess: DocuSign's refusals (a bad template, a voided envelope) are configuration or process faults that a retry after a fix resolves, not business outcomes. The outcomes that are business events (completed, declined, voided) arrive as Connect messages.
- **Delegates only, no Connect connector ids** (`operaton:connector` with `docusign-<operation>`): the create operation derives its idempotency key from the job it runs in, which needs the delegate's `DelegateExecution`; a Connect connector gets only its input parameters. Offering the other three operations as connector ids and create as a delegate would split one connector into two calling styles. The delegates are plain `JavaDelegate` classes, so the engine needs no `operaton-engine-plugin-connect`.
- **Retry backoff**: `retry-delay` doubled per repeat, as in `connectors/pagerduty` and `connectors/stripe`, capped by `max-retry-wait`.
- **Copied code:** `internal/Json.java` and `internal/CallContext.java` come from `connectors/stripe` (same repository, same license), with a "Copied from" note in the header. `CallContext` carries the canonical key derivation shared (as private copies) by the connectors that derive a key inside a job.
- **Dependencies:** none at runtime. Test: WireMock standalone, Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`, for the string-variable-limit tests) and Awaitility (all Apache-2.0).
- **Ported code:** `internal/LongText.java` is ported from CIB seven's `AgentResponseImpl` (Apache-2.0) through `connectors/ai-llm`, with the original header and a "Ported from" line; see `NOTICE`.

### Internal API

The connector uses these non-public engine APIs (package `org.operaton.bpm.engine.impl`), each verified on Operaton 2.0, 2.1 and 2.2 by the tests of each minor. Everything else uses the public engine API.

| Type and member | Used by | Why | Verified on |
|---|---|---|---|
| `MessageCorrelationBuilderImpl#executionsOnly()` | Connect handler | The public `MessageCorrelationBuilder` has no way to say "correlate to waiting executions only", and without it the engine starts a process through a message start event of the same name when no execution matches (an ended instance, a replayed event), answering as if the event had been correlated. A Connect event must never start a process. On an engine whose builder is another class, or which lacks the method, the handler refuses to be built: the engine fails at startup (or at the first use, for a handler created by hand), never on a callback. | 2.0, 2.1, 2.2 |
| `context.Context#getCommandContext()`, `#getBpmnExecutionContext()` (with `context.BpmnExecutionContext#getExecution()`), `#getProcessEngineConfiguration()`; `interceptor.CommandContext#getCurrentJob()`, `#getDbEntityManager()` | delegates (finding the plugin of the engine), [derived idempotency key](#the-derived-idempotency-key) | The engine that runs the delegate, the job the call runs in and the run of it (a retry is a new command context). | 2.0, 2.1, 2.2 |
| `persistence.entity.ExecutionEntity` (`getProcessInstance`, `getSuperExecution`, `getParent`, `getProcessDefinition`, `getActivityId`, `getVariableLocal`) | derived idempotency key | The path from the calling execution up to its root process instance, across call activities, with the multi-instance loop counters. | 2.0, 2.1, 2.2 |
| `persistence.entity.JobEntity#getId()`, `#getProcessInstanceId()` | derived idempotency key | The job id, and the plain case with the short form of the key. | 2.0, 2.1, 2.2 |
| `db.entitymanager.DbEntityManager#getDbEntityCache()`, `db.entitymanager.cache.DbEntityCache#isTransient(DbEntity)` | derived idempotency key | Whether the root process instance was created inside this run of the job (then its id is new on every run and is not used): no public API tells it. | 2.0, 2.1, 2.2 |
| `cfg.ProcessEnginePlugin`, `cfg.AbstractProcessEnginePlugin`, `cfg.CompositeProcessEnginePlugin`, `cfg.ProcessEngineConfigurationImpl` | `DocusignPlugin` | The engine's plugin contract (the type every process engine plugin implements), and finding the plugin inside the composite plugin Spring Boot wraps plugins in. | 2.0, 2.1, 2.2 |
| `cfg.ProcessEngineConfigurationImpl#getVariableSerializers()` (with `variable.serializer.VariableSerializers#findSerializerForValue`), reached through `context.Context#getProcessEngineConfiguration()` | delegates (`internal/LongText`) | Whether the engine can store a text over `string-variable-limit` as a JSON object value, so that a missing Spin fails the task with an explanation instead of a database error at flush time. No public API tells whether a data format has a serializer. | 2.0, 2.1, 2.2 |
| `jobexecutor.JobExecutor#getLockTimeInMillis()` | `DocusignPlugin#postInit` | The startup WARN when `max-call-duration` reaches the job's lock time. | 2.0, 2.1, 2.2 |
