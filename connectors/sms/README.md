# SMS connector

Sends SMS from BPMN through Twilio, Vonage or a generic HTTP gateway by an engine job after the transaction commits, and correlates delivery-status callbacks back into the process.

## When to use

Use it when a process sends a text message to a person and has to know whether it arrived: appointment reminders, delivery notices, two-step confirmations. The service task creates an engine job in its transaction, and the job executor hands the message to the provider after the commit, so a rolled-back transaction sends nothing and a crash after the commit loses nothing. The provider's delivery receipt comes back as a signed HTTP callback, is verified, and is correlated as a BPMN message into the process instance that sent it, so the model can branch on "delivered" or "failed".

One model works with three providers, chosen by configuration: the Twilio Messages API, the Vonage SMS API, or any HTTP gateway that follows the small JSON contract described below.

Not for: MMS, WhatsApp, Verify one-time codes or fetching a message's status on demand (use the [Twilio connector](../twilio/), which covers more of the Twilio API but neither the job-based send nor the correlated callbacks); receiving inbound SMS; bulk campaigns. The send is at least once, not exactly once: see [Delivery semantics](#delivery-semantics).

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.sms</groupId>
  <artifactId>sms-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the plugin with its providers; the `sms-send` connector also needs the Connect plugin (`operaton-engine-plugin-connect` on the classpath), the delegate does not. The default delivery mode sends by an engine job, so the engine needs an active job executor, and every engine that shares the database must register the plugin, also one that only serves Cockpit or the REST API: any of them may run a send job (without the plugin it fails with `Cannot find job handler 'sms-send'` and uses up its retries at once) or delete one (without the plugin the stored message stays behind; see [Delivery semantics](#delivery-semantics) for the clean-up). The job carries the deployment of its process definition, so a deployment-aware job executor runs it only on nodes that registered that deployment, and the priority `job-priority` (default 0):

```xml
<property name="processEnginePlugins">
  <list>
    <bean class="org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin"/>
    <bean class="io.github.kthoms.operaton.connector.sms.SmsConnectorPlugin">
      <property name="providers">
        <map>
          <entry key="twilio"><bean class="io.github.kthoms.operaton.connector.sms.SmsProviderConfig">
            <property name="provider" value="twilio"/>
            <property name="accountSid" value="#{systemEnvironment['TWILIO_ACCOUNT_SID']}"/>
            <property name="authToken" value="#{systemEnvironment['TWILIO_AUTH_TOKEN']}"/>
            <property name="from" value="+15005550006"/>
            <property name="callbackUrl" value="https://bpm.example.com/operaton-sms/callbacks/twilio"/>
          </bean></entry>
        </map>
      </property>
    </bean>
  </list>
</property>
```

Without a web container, serve the callbacks with the built-in server. It speaks plain HTTP and binds to the loopback address; put a TLS reverse proxy in front of it that forwards `https://bpm.example.com/operaton-sms/callbacks/` to it:

```java
SmsCallbackHttpServer server = SmsCallbackHttpServer.builder(
                new SmsCallbackHandler(processEngine, plugin.getRegistry()))
        .host("127.0.0.1")
        .port(8089)
        .basePath("/operaton-sms/callbacks")
        .requestTimeout(Duration.ofSeconds(10))
        .build();
server.start();
```

The server disconnects a client that takes longer than `requestTimeout` (default 10 s) to send the body, and refuses bodies over 64 KiB. The time the JDK server spends reading the request line and headers is not bounded by the connector: bound it in the reverse proxy (for example nginx `client_header_timeout`) or with the JDK system property `sun.net.httpserver.maxReqTime`.

Spring Boot: the starter registers the plugin, the registry, the delegate bean `smsSendDelegate` and, in a servlet web application, the callback endpoint `GET|POST <base-path>/{config}`.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.sms</groupId>
  <artifactId>sms-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

The provider must reach the endpoint from the internet at the configured `callback-url`, without a login: the endpoint authenticates each request by the provider's signature. With Spring Security on the classpath, permit the path and exempt it from CSRF protection, or every callback is refused with 401 or 403; no filter in front of it may read the body (for example through `getParameter`), because the signature covers the raw body:

```java
@Bean
@Order(1)
SecurityFilterChain smsCallbacks(HttpSecurity http) throws Exception {
    return http.securityMatcher("/operaton-sms/callbacks/**")
            .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
            .csrf(csrf -> csrf.disable())
            .build();
}
```

Shared engine / distribution: put `sms-connector.jar` into the engine's `lib/`, add the plugin to `bpm-platform.xml` or the engine configuration as above, and start an `SmsCallbackHttpServer` (for example from a process application's `@PostDeploy`).

## Usage

Connector (`operaton:connectorId` is `sms-send`), followed by a catch event for the delivery status:

```xml
<bpmn:message id="status" name="SmsDeliveryStatus"/>
...
<bpmn:serviceTask id="sendReminder" name="Send reminder SMS">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:connectorId>sms-send</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="to">${mobile}</operaton:inputParameter>
        <operaton:inputParameter name="text">Your appointment is on ${appointmentTime}.</operaton:inputParameter>
        <operaton:outputParameter name="smsReference">${reference}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
<bpmn:intermediateCatchEvent id="statusReceived" name="Delivery status received">
  <bpmn:messageEventDefinition messageRef="status"/>
</bpmn:intermediateCatchEvent>
<!-- then branch on ${smsDeliveryStatus == 'DELIVERED'} -->
```

Delegate (same parameters as input parameters; results as variables `<resultPrefix><Name>`, prefix `sms` by default):

```xml
<bpmn:serviceTask id="sendReminder" operaton:delegateExpression="${smsSendDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="to">${mobile}</operaton:inputParameter>
      <operaton:inputParameter name="text">Your appointment is on ${appointmentTime}.</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Without Spring, use `operaton:class="io.github.kthoms.operaton.connector.sms.delegate.SmsSendDelegate"`.

Put the catch event (or an event-based gateway with it and a timer) directly after the send task, in the same transaction, so the process waits for the message when the callback arrives.

### Call parameters

| Parameter | Required | Meaning |
|---|---|---|
| `to` | yes | Recipient in E.164 form (`+4915112345678`: '+', country code, 7 to 15 digits, no spaces). Anything else fails the task before anything is sent. |
| `text` | yes | 1 to 1600 characters; providers split long texts into segments. Vonage gets `type=unicode` when the text has characters outside the GSM 03.38 alphabet. |
| `from` | no | Sender: an E.164 number or an alphanumeric sender id (1 to 11 letters, digits, spaces). Default: the configuration's `from` (Twilio: else its Messaging Service). |
| `config` | no | The provider configuration; default: `default-config`, or the only one configured. |
| `deliveryMode` | no | `JOB` (default) or `IMMEDIATE`, see [Delivery semantics](#delivery-semantics). |
| `statusMessageName` | no | The BPMN message the delivery status is correlated to; default: the configuration's `status-message-name` (`SmsDeliveryStatus`). A letter and up to 29 letters, digits, `_`, `.`, `-`. Use different names when a process instance waits for two SMS at the same time: a second send under the same name replaces the reference the instance waits for, so the first SMS's status then matches nothing. |
| `resultPrefix` | no | Delegate only: prefix of the result variables (default `sms`). |

Unknown parameters fail the task.

### Results

| Connector output / delegate variable | Meaning |
|---|---|
| `reference` / `smsReference` | `<processInstanceId>:<statusMessageName>:<nonce>`, sent to the provider and echoed by its callbacks |
| `provider` / `smsProvider` | `twilio`, `vonage` or `http` |
| `config` / `smsConfig` | the configuration used |
| `deliveryMode` / `smsDeliveryMode` | `JOB` or `IMMEDIATE` |
| `messageId` / `smsMessageId` | the provider's message id; `null` with `JOB` (it arrives with the callback) |
| `providerStatus` / `smsProviderStatus` | the provider's first status (`queued`, `0`, ...); `null` with `JOB` |

When the configuration has a `callback-url`, the send also sets the process variable `smsAwaitedReference_<statusMessageName>` of the process instance to the reference; see below.

### Delivery-status callbacks

A configuration with `callback-url` asks the provider for status callbacks at that URL (Twilio: `StatusCallback` with `?ref=<reference>`; Vonage: `callback` and `client-ref`; gateway: `callbackUrl` and `reference`). The endpoint `<base-path>/<config>` verifies each callback with the configuration's secret, acknowledges intermediate states (queued, sent, accepted, buffered) without correlating them, and correlates the final one into the process instance named in the reference, with these variables:

| Variable | Meaning |
|---|---|
| `smsDeliveryStatus` | `DELIVERED`, `FAILED` or `UNKNOWN` |
| `smsProviderStatus` | the provider's status text (`delivered`, `undelivered`, `expired`, ...) |
| `smsMessageId` | the provider's message id |
| `smsErrorCode` | the provider's error code, or `null` |
| `smsReference`, `smsProvider` | as above |

The correlation is bound to what the send stored: it correlates the message named in the reference only into an execution of that process instance whose variable `smsAwaitedReference_<statusMessageName>` holds exactly this reference (`MessageCorrelationBuilder.processInstanceVariableEquals`), and sets that variable to `null` in the same transaction. A callback cannot choose another message name, another process instance or another SMS: a stale status of an earlier SMS (after a resend under the same name), a replayed callback and a reference with a made-up nonce match nothing. "Match nothing" includes message start events: a process instance id does not stop the engine from starting a process through a message start event of the same name when no execution matches, so the handler restricts the correlation to waiting executions with the engine's non-public `MessageCorrelationBuilderImpl#executionsOnly()` (present in 2.0, 2.1 and 2.2). A message start event named like the status message is therefore never started by a callback, and the handler refuses to be built (at startup) on an engine without it.

| Provider status | `smsDeliveryStatus` |
|---|---|
| Twilio `delivered`, `read`; Vonage and gateway `delivered` | `DELIVERED` |
| Twilio `failed`, `undelivered`, `canceled`; Vonage `failed`, `expired`, `rejected`; gateway `failed`, `undelivered`, `expired`, `rejected` | `FAILED` |
| Vonage and gateway `unknown` | `UNKNOWN` |

Verification per provider:

- **Twilio**: `X-Twilio-Signature` is the Base64 HMAC-SHA1, keyed with the auth token, of the callback URL (as configured, with the received query) followed by the POST parameters sorted by name ([Twilio webhook security](https://www.twilio.com/docs/usage/security)). The configured `callback-url` must be the public URL Twilio calls; the handler accepts it with and without the scheme's default port (`:443`), but not behind a path rewrite or another host name. A refused signature is logged with the URL it was checked against.
- **Vonage**: the `sig` parameter, computed with the dashboard's signature method (`md5hash`, `md5`, `sha1`, `sha256` or `sha512`) and signature secret over the sorted parameters, and a `timestamp` within `max-signature-age` ([Vonage signing messages](https://developer.vonage.com/en/getting-started/concepts/signing-messages)). Receipts may arrive as GET query, form POST or JSON POST. Signed receipts must be enabled for the Vonage account; otherwise `allow-unsigned-callbacks: true` accepts them unverified. Then anyone who can reach the endpoint and knows the full reference of an SMS (the process instance id, the status message name and the 16 hex digits of the nonce, which travel to Vonage in `client-ref` and back in every receipt) can report a final status for that SMS while its process instance waits for it, and anyone who can read the receipts on their way can replay one before the genuine one arrives. A reference that is not the one the instance waits for still matches nothing, so the risk is limited to the status of SMS whose reference leaked.
- **Gateway**: `X-Sms-Signature: sha256=<lower-case hex HMAC-SHA256 of the body (UTF-8)>`, keyed with `callback-secret`.

Answers:

| Status | When |
|---|---|
| 200 | correlated, an intermediate status, or a repeat of a final status that was already correlated (also on another node, after a restart, or after the instance ended) |
| 400, 405, 415 | an unreadable callback, a wrong method or media type |
| 403 | a missing or wrong signature |
| 404 | no configuration of this name accepts callbacks (unknown, or without `callback-url`; one answer for both) |
| 409 | no process instance waits for this reference: it ended, a later send replaced the reference, or it is not at the catch event; or it changed concurrently in three attempts in a row |
| 413 | a body over 64 KiB |
| 422 | an unknown status |
| 500 | the correlation failed in the engine, or the status has a text longer than `string-variable-limit` and the engine has no JSON serializer to store it (see "Long texts"); nothing is correlated and the provider retries |

Every refusal is logged at WARN, with control characters in request values replaced. A 409 for a process instance that holds the reference but does not wait at the catch event, or for one the engine does not know (an `IMMEDIATE` send whose callback overtook the commit), is logged at ERROR: the status is lost unless the provider retries. Vonage and gateways that retry non-2xx answers deliver it again; do not rely on Twilio retrying a status callback.

### Delivery semantics

| Mode | Behaviour |
|---|---|
| `JOB` (default) | The message is validated in the transaction (invalid input and provider limits, such as Vonage's 100-character `client-ref`, fail the task) and stored with a job of type `sms-send`; the job executor sends it after the commit. Nothing is sent when the transaction rolls back, and a crash after the commit leaves the job for the job executor. A failed send (HTTP error, provider error code, timeout) fails the job: the engine retries it with `job-retry-time-cycle` (default `R5/PT1M`: five attempts, a minute apart) and then records a `failedJob` incident on the process instance, at the activity it waits in, with the provider's error. Fix the cause and set the job's retries (Cockpit or `ManagementService.setJobRetries`) to send it again, or delete the job to drop the message; do it before the instance moves on (see above). At least once: a crash between the provider's answer and the job's commit, or a timeout after the provider accepted the message, sends it again on the retry. |
| `IMMEDIATE` | The message is sent inside the transaction and a failure fails the task; with `operaton:asyncBefore` the job is retried and ends in a `failedJob` incident. A rollback after a successful send cannot recall the message, and a retry after a timeout may send it twice. A fast callback may reach the endpoint before the transaction committed and then gets 409. |

The send job has two phases:

- **Queued** (from the send until its last retry): the job belongs to no execution and no process instance; it carries the process definition, the deployment and the tenant, and its stored message names the instance in the reference. The end or cancellation of the instance does not delete it (an instance that sends and ends in the same transaction still sends), suspending the instance does not hold it, and process-instance migration does not see it, so migration works while an SMS is queued. A job query by process instance does not find it; query by process definition, or by job id from the logs.
- **Failed** (from the last retry on): before its last retry the job is bound to the instance's execution, so the `failedJob` incident is recorded on the instance (when the instance has already ended, the job stays unbound and the incident belongs to no instance). From then on the job belongs to the instance: the end or cancellation of the instance (for example a timer path that ends it) deletes the job, its stored message and the incident (the historic incident is marked deleted, not resolved), and migration of the instance is refused ("Process instance contains not migrated ...") until the job is retried successfully or deleted.

The job is not exclusive, so a slow provider does not hold up the instance's other jobs. While the job waits, the message (recipient, sender, text, reference and the configuration name, never a credential) is stored as a runtime byte array (`ACT_GE_BYTEARRAY`, `NAME_ = 'sms-send-job'`, with the tenant and the root process instance) in the engine's database; the plugin deletes it with the job. An engine without the plugin that deletes the job leaves it behind; find such rows with

```sql
select B.ID_ from ACT_GE_BYTEARRAY B
where B.NAME_ = 'sms-send-job'
  and not exists (select 1 from ACT_RU_JOB J where J.HANDLER_TYPE_ = 'sms-send' and J.HANDLER_CFG_ = B.ID_)
```

and delete them (they hold phone numbers and texts). A provider call runs in the job's transaction, holds a job executor thread and its database connection for up to `connect-timeout` plus `request-timeout`, and never the connection of the transaction that sent.

A provider call is bounded by `request-timeout`, response body included; after a timeout the provider may still have accepted the message, and the error says so. Error messages, incidents and logs never contain credentials, and phone numbers in them are masked (`+49*********78`).

## Configuration

Spring Boot properties `operaton.extensions.connector.sms.*` (plain engine: the same names in camel case on `SmsConnectorPlugin` and `SmsProviderConfig`):

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Registers the connector beans |
| `default-config` | the only configuration | Configuration used when a task names none |
| `string-variable-limit` | `2000` | Longest text written into a String variable from external data (message ids, statuses, error codes), 1 to 4000; a longer text is stored as a JSON object value (Spin JSON needed), see "Long texts" |
| `job-priority` | `0` | Priority of send jobs; a job executor with `jobExecutorPriorityRangeMin` above it never runs them |
| `job-retry-time-cycle` | `R5/PT1M` | Retries of a failed send job, as `operaton:failedJobRetryTimeCycle`: a repeating interval (`R5/PT1M`) or a list of durations (`PT1M,PT10M,PT1H`); no expressions |
| `callback.enabled` | `true` | Registers the callback endpoint (servlet web application with a process engine) |
| `callback.base-path` | `/operaton-sms/callbacks` | Path prefix of the endpoint; callbacks of configuration `<name>` arrive at `<base-path>/<name>` |
| `callback.remembered-references` | `10000` | Correlated references remembered per JVM to answer repeated callbacks without a query |

### Long texts and the string-variable-limit

Operaton stores a String variable in a column of 4000 characters, except in its Oracle schema, which uses `NVARCHAR2(2000)` (`activiti.oracle.create.engine.sql` of the engine); the default limit 2000 fits every database, without Oracle you may raise it to 4000. Values outside 1 to 4000 stop the engine or application from starting. Plain engine: `stringVariableLimit` on `SmsConnectorPlugin`, or the `int` argument of `SmsProviderRegistry` when you pass the plugin a registry.

The status callback handler and the delegate store a text longer than `string-variable-limit` as an object value in the JSON data format, which reads back as the same string in expressions and delegates. That needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine and fails with an explanation without it. This holds for:

- **the status callback**: `smsMessageId`, `smsProviderStatus`, `smsErrorCode`, `smsReference`, `smsDeliveryStatus` and `smsProvider` are converted before the correlation. Without a JSON serializer a status with such a text is answered with 500 and logged as an error, nothing is correlated, and the provider's retry can succeed once the text fits or Spin is added; a status is never dropped silently.
- **the delegate** (`SmsSendDelegate`): its result variables. The connector stores nothing itself, the output mapping does, so the connector computes the same bound as the delegate (below) before the call and refuses the send, with or without Spin, whenever the bound exceeds `string-variable-limit`: raise the limit to the bound, or use the delegate, which stores a longer text as a JSON object value. If a provider nevertheless answers with a message id or status longer than the limit (the Vonage and HTTP gateway bounds are assumptions), the send was already accepted, so the job is not failed (a retry would send the message again, `ERR-9`): the connector returns that one result as `null` (as for a `JOB` send, whose message id does not exist yet, so an output mapping of it still works), logs a `WARN` with the SMS reference, the configuration name and the provider's message id (cut to 200 characters), and returns the other results unchanged.

A send must not fail while storing its result, because the job would run again and send the message again. The delegate therefore computes before the call the longest text its result can hold: the reference (at most 112 characters), the configuration name and, with `IMMEDIATE`, the message id and status of the provider's answer (a Twilio SID has 34 characters; a Vonage message id is assumed to fit 64, its example has 17; the id and status of an HTTP gateway, which your gateway defines, are assumed to fit 255). If that exceeds `string-variable-limit` and the engine has no JSON serializer, the delegate refuses the send before the provider is called; the connector refuses it whenever it exceeds the limit. With the default limit a send needs no Spin. The bound is 255 only for an HTTP gateway in `IMMEDIATE` mode; with Twilio or Vonage it is 112, because the reference dominates the provider ids (34 and 64 characters), and `JOB` is 112 for every provider. A send needs Spin with a limit below that bound.

After the provider accepted the message nothing fails the job any more (`ERR-9`; a retry would send the message again). If a provider answers with a text longer than the limit and the engine has no JSON serializer, the delegate logs a `WARN` (SMS reference, configuration name and the provider message id, cut to 200 characters) and leaves that one variable unset; the other result variables are still set. The variables that can be unset after a confirmed send are therefore `smsMessageId` and `smsProviderStatus` (with your `resultPrefix`), which hold the provider's answer; the reference, provider, configuration and delivery mode are never longer than the pre-call bound and are always set. Only the missing serializer is handled this way; every other failure still fails the task.

The reference is the exception: it is the correlation key of the delivery status, which the callback handler finds with `processInstanceVariableEquals`, and the engine compares only String variables. It is written to `smsAwaitedReference_<statusMessageName>` as a String; a send whose reference is longer than `string-variable-limit` (a limit below 112 and a long process instance id) is refused before anything is sent, with or without Spin, as long as the configuration has a `callback-url`.

Per provider configuration, `providers.<name>.*`:

| Property | Provider | Default | Meaning |
|---|---|---|---|
| `provider` | all | (required) | `twilio`, `vonage` or `http` |
| `from` | all | | Default sender; required for `vonage` and `http`, for `twilio` unless `messaging-service-sid` is set |
| `callback-url` | all | none: no callbacks | Public URL of this configuration's callback endpoint, without query |
| `status-message-name` | all | `SmsDeliveryStatus` | Default BPMN message for delivery statuses |
| `connect-timeout` | all | `10s` | TCP connect timeout |
| `request-timeout` | all | `30s` | Bound of one provider call, body included |
| `base-url` | twilio, vonage | `https://api.twilio.com`, `https://rest.nexmo.com` | API base URL (tests, proxies) |
| `account-sid` | twilio | (required) | `AC` and 32 hex digits |
| `auth-token` | twilio | | Basic auth when no API key is set; required with `callback-url` (verifies `X-Twilio-Signature`) |
| `api-key`, `api-secret` | twilio | | API key SID and secret for sending, instead of the auth token |
| `messaging-service-sid` | twilio | | Send through a Messaging Service (`MG...`) when no `from` is given |
| `api-key`, `api-secret` | vonage | (required) | HTTP basic auth of the SMS API |
| `signature-secret`, `signature-method` | vonage | | Verify `sig` of delivery receipts; required with `callback-url` unless `allow-unsigned-callbacks` |
| `max-signature-age` | vonage | `5m` | Allowed distance of a signed receipt's `timestamp` from now |
| `allow-unsigned-callbacks` | vonage | `false` | Accept unsigned delivery receipts (see the risk above) |
| `url` | http | (required) | Endpoint of the gateway's send request |
| `authorization` | http | | `Authorization` header sent to the gateway |
| `message-id-field` | http | `messageId` | Top-level field of the gateway's answer that holds the message id |
| `callback-secret` | http | | HMAC-SHA256 key of `X-Sms-Signature`; required with `callback-url` |

`base-url`, `url` and `callback-url` must use https, because they carry credentials, phone numbers and texts; plain http is accepted only for `localhost`, `127.0.0.1` and `[::1]` (a local stub), as in the Twilio connector. Invalid configuration (a missing credential, a malformed SID, an unknown signature method, a callback URL without its secret, a plain-http URL to another host, a Vonage callback URL over 100 characters, an invalid retry cycle) stops the engine or application from starting, listing every problem. Secrets have no defaults and are never logged.

### Generic HTTP gateway contract

Send: `POST <url>` with `Content-Type: application/json`, the configured `Authorization`, and

```json
{"to": "+4915112345678", "from": "+4930123456", "text": "...", "reference": "...", "callbackUrl": "https://..."}
```

A 2xx answer is a JSON object with the message id in `message-id-field` and optionally `status`; any other answer fails the send. Callback: `POST <callbackUrl>` with `{"reference": "...", "messageId": "...", "status": "delivered", "errorCode": null}` and `X-Sms-Signature`. Statuses: `queued`, `accepted`, `sending`, `sent`, `buffered` (intermediate), `delivered`, `failed`, `undelivered`, `expired`, `rejected`, `unknown`.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a dental practice reminds patients of appointments by SMS through Twilio; a delivered reminder ends the process, an undelivered one (or none within a day) asks the front desk to call the patient.

## Development

Ported code: `internal/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository (this copy is taken from the notion connector), see `NOTICE` and `origin.yml`.

```bash
cd connectors/sms   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl sms-connector -am verify -Doperaton.version=2.0.0   # another Operaton minor
```

The engine tests run an embedded engine (H2) with WireMock standing in for Twilio, Vonage and a gateway, and run the send jobs themselves; the example's integration test runs on PostgreSQL (Testcontainers, Docker required) with the job executor.

Design decisions (best guesses, open to change):

- Fresh implementation on the JDK `HttpClient`; no provider SDK, so the connector adds no runtime dependency. n8n's SMS nodes gave the idea only; no code was copied from them. The only ported code is `internal/LongText.java` (see above). The bounded HTTP exchange and the JSON reader are copied from this repository's chat connector (same license), because extensions share no code.
- One provider SPI (`SmsProvider`) with Twilio, Vonage and a generic gateway; the gateway contract is defined by this connector, not by an external standard.
- Delivery by an engine job (`JOB`, the default) rather than a transaction listener after the commit: the job is created in the transaction, so a rollback sends nothing, a crash after the commit loses nothing, a failed send uses the engine's job retries and `failedJob` incident, and the provider call does not run on the committing thread. The price is at-least-once delivery and the message stored in the database until it is sent. The job is a custom job handler (`sms-send`) registered by `SmsConnectorPlugin`. The engine applies `failedJobRetryTimeCycle` only to the jobs of BPMN activities, so the plugin wraps the engine's failed-job command factory and applies `job-retry-time-cycle` to `sms-send` jobs (every other job keeps the engine's behaviour); before the last retry it binds the job to its process instance, so the incident shows on the instance. Until then the job belongs to no execution and carries no process instance id, so the end of the instance does not delete it and migration does not see it; from the binding on it belongs to the instance (see [Delivery semantics](#delivery-semantics)). The wrapping happens in the plugin's `postInit`: a plugin registered after it that replaces (rather than wraps) the failed-job command factory turns the cycle off (send jobs are then retried at once and their incident belongs to no instance).
- Correlation uses a reference the connector writes (`<processInstanceId>:<statusMessageName>:<nonce>`) rather than the provider's message id: with a job send the message id is only known after the transaction ended, and a callback can arrive before it could be stored. The send stores the reference in `smsAwaitedReference_<statusMessageName>`, and a callback correlates only while the instance holds exactly that reference, so neither the message name nor the instance comes from the request alone, and a stale or replayed reference matches nothing.
- Only final statuses are correlated; intermediate ones are acknowledged. Repeats of a correlated final status answer 200: one handler serializes the callbacks of one reference, so concurrent repeats are duplicates; across nodes and restarts a repeat is recognized from the engine (`smsReference` holds the reference and the awaited variable no longer does), in history once the instance ended. That needs history level `audit` or higher (variable history): with `activity` a repeat after the end is answered 409 (Vonage then retries it until it gives up), with `none`, or after history cleanup removed the instance, it is answered 409 and logged at ERROR as unknown. A correlation that meets a concurrent update of the instance (for example two callbacks of parallel branches) is tried up to three times before it is answered 409.
- Vonage multi-part messages: each part has its own message id and receipt; the first final receipt of the reference decides, later ones are answered as repeats.
- Unknown provider statuses are refused (422) instead of being mapped to a guess. Texts that do not fit into a String variable (`string-variable-limit`, default 2000 because Operaton's Oracle schema stores String variables in `NVARCHAR2(2000)`, 4000 elsewhere) are stored as JSON object values, see "Long texts".
- Plain http only for loopback hosts, as in the Twilio connector, because every provider call carries credentials and personal data.

Provider documentation used:

- Twilio Message resource and status callbacks: https://www.twilio.com/docs/messaging/api/message-resource
- Twilio webhook signatures: https://www.twilio.com/docs/usage/security
- Twilio API error responses: https://www.twilio.com/docs/usage/twilios-response
- Vonage SMS API: https://developer.vonage.com/en/api/sms
- Vonage delivery receipts: https://developer.vonage.com/en/messaging/sms/guides/delivery-receipts
- Vonage signed messages: https://developer.vonage.com/en/getting-started/concepts/signing-messages
- Vonage SMS status codes: https://developer.vonage.com/en/messaging/sms/guides/troubleshooting-sms

Known limitations: at-least-once delivery (see [Delivery semantics](#delivery-semantics)); a status that arrives while no execution waits for the reference is answered 409 and logged, not buffered; only form-encoded Twilio status callbacks (not JSON bodies with `bodySHA256`); only the Vonage SMS API, not its Messages API with JWT-signed webhooks; no inbound SMS.
