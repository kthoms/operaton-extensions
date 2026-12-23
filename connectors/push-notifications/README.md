# Push notifications connector

Sends mobile push notifications through Firebase Cloud Messaging and the Apple Push Notification service from BPMN and returns the tokens a provider reports as invalid to the process.

This connector talks to Firebase Cloud Messaging (FCM) and the Apple Push Notification service (APNs). One provider-neutral operation, `push-send` (an Operaton Connect connector, and a `JavaDelegate` with the same parameters), takes a title, a body, custom data and a list of device tokens, sends one notification per token and returns a result per token. A token that FCM or APNs says is no longer registered is a **result** (`INVALID_TOKEN`), not a failure, so the process can remove it from its device register.

## When to use

- A process has to tell a customer, driver or employee on their phone that something happened (an order shipped, a task is due) and should keep its register of device tokens clean.
- You want one BPMN task for both Android (FCM) and iOS (APNs, directly or through FCM) without a vendor SDK in the engine.

**At-least-once.** The send is not part of the engine transaction: a job retry, or a rollback of the transaction after the call, sends again to every token of the call. Mitigations: keep the send task `asyncBefore` and last in its transaction (so nothing after it can roll it back), and set `collapseKey` where a newer message may replace an older one (see [Retries and duplicates](#retries-and-duplicates)).

Not for: topic or condition messages, silent/background pushes, rich media, scheduled or bulk campaigns with delivery analytics (use the provider's console or a campaign tool), or web push. Delivery to a device is never confirmed: the provider accepting a notification (`SENT`) means it will try to deliver it.

## Installation

Maven (embedded engine):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.push-notifications</groupId>
  <artifactId>push-notifications-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

**Plain engine**: the engine needs the Operaton Connect plugin (for the connector) and the push plugin with the provider configurations:

```java
PushProviderConfig fcm = new PushProviderConfig();
fcm.setProvider("fcm");
fcm.setServiceAccountJson(System.getenv("FCM_SERVICE_ACCOUNT_JSON"));

PushProviderConfig ios = new PushProviderConfig();
ios.setProvider("apns");
ios.setPrivateKey(System.getenv("APNS_KEY_P8"));
ios.setKeyId("ABC123DEFG");
ios.setTeamId("TEAM123456");
ios.setTopic("com.example.shop");

PushNotificationsPlugin plugin = new PushNotificationsPlugin();
plugin.setProviders(Map.of("android", fcm, "ios", ios));
processEngineConfiguration.getProcessEnginePlugins().add(plugin);
```

**Spring Boot**: the starter registers the plugin, the registry and the delegate bean `pushSendDelegate` from the properties under [Configuration](#configuration); set `operaton.extensions.connector.push-notifications.enabled=false` to switch it off.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.push-notifications</groupId>
  <artifactId>push-notifications-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

**Shared engine / distribution**: put `push-notifications-connector-VERSION.jar` in the container's `lib/` folder and register the plugin in `bpm-platform.xml`. Plugin `<properties>` there are plain values and cannot describe the provider map, so register `EnvPushNotificationsPlugin`, whose no-arg constructor builds **one** provider configuration from environment variables:

```xml
<plugin>
  <class>io.github.kthoms.operaton.connector.pushnotifications.EnvPushNotificationsPlugin</class>
</plugin>
```

| Variable | Required | Meaning |
|---|---|---|
| `PUSH_PROVIDER` | yes | `fcm` or `apns`. |
| `PUSH_PROVIDER_NAME` | no | The configuration's name, default `default`. |
| `FCM_SERVICE_ACCOUNT_JSON` | fcm | The content of the service account key file. |
| `APNS_KEY`, `APNS_KEY_ID`, `APNS_TEAM_ID`, `APNS_TOPIC` | apns | The `.p8` key content (a literal `\n` counts as a line break), the key id, the team id and the topic. |
| `APNS_ENVIRONMENT` | no | `production` (default) or `sandbox`. |
| `PUSH_TEST_BASE_URL` | no | Tests only, same rule as `test-base-url`. |

A missing or blank required variable stops the engine from starting; the message names the variable and never its value. For several providers or other settings, write your own subclass of `PushNotificationsPlugin` whose constructor calls `setProviders` (the pattern of `EnvPushNotificationsPlugin`). Operaton Connect must be on the engine's class path. The jar has no other runtime dependency.

## Usage

### As a connector

```xml
<bpmn:serviceTask id="SendShipmentNotification" name="Send shipment notification" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:failedJobRetryTimeCycle>R3/PT1M</operaton:failedJobRetryTimeCycle>
    <operaton:connector>
      <operaton:connectorId>push-send</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="provider">fcm</operaton:inputParameter>
        <operaton:inputParameter name="title">Your order ${orderId} has shipped</operaton:inputParameter>
        <operaton:inputParameter name="body">It is on its way.</operaton:inputParameter>
        <operaton:inputParameter name="data">
          <operaton:map><operaton:entry key="orderId">${orderId}</operaton:entry></operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="tokens">${deviceTokens}</operaton:inputParameter>
        <operaton:outputParameter name="invalidTokens">${invalidTokens}</operaton:outputParameter>
        <operaton:outputParameter name="sentCount">${sentCount}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The connector stores nothing itself; the output mapping chooses the variables.

**Set `asyncBefore` and an explicit `failedJobRetryTimeCycle` on the send task** (as above, or the same two attributes on a delegate task). A `Retry-After` longer than `max-retry-wait` fails the job at once instead of sleeping on the job thread, and without a cycle the engine retries a failed job immediately, three times, which lands inside the provider's rate limit. `R3/PT1M` retries three times, a minute apart; choose an interval at least as long as the longest `Retry-After` you expect.

### As a delegate

`operaton:delegateExpression="${pushSendDelegate}"` (Spring Boot) or `operaton:class="io.github.kthoms.operaton.connector.pushnotifications.delegate.PushSendDelegate"` reads the same parameters from the task's input parameters and writes the results as process variables `<resultPrefix><Name>`, default prefix `push`: `pushConfig`, `pushProvider`, `pushSentCount`, `pushInvalidCount`, `pushFailedCount`, `pushResults`, `pushInvalidTokens`, `pushFailedTokens`. See [`example/`](example/) for a process that removes the invalid tokens.

### Parameters

Unknown connector parameters are rejected. The delegate reads only these names from its local variables and leaves other local variables alone, except credential and endpoint names (`token`, `password`, `secret`, `url`, `apikey`, `baseUrl`, `testBaseUrl`, `serviceAccountJson`, `privateKey`, `keyId`, `teamId`, `topic`, `environment`, compared case-insensitively), which it refuses: such values are configuration, never call input.

| Parameter | Type | Required | Meaning |
|---|---|---|---|
| `tokens` | list of strings, or one string | yes | Device tokens, 1 to 500 per call, duplicates removed, each at most 4096 characters without whitespace or control characters. |
| `body` | string | yes | The notification text, at most 4096 characters. |
| `title` | string | no | The notification title, at most 1024 characters. |
| `data` | map | no | Custom data delivered with the notification: string, number or boolean values (sent as strings), at most 100 entries. The key `aps` (APNs) and FCM's reserved keys (`from`, `notification`, `message_type`, keys starting with `google` or `gcm`) are refused. |
| `config` | string | no | The name of the provider configuration. |
| `provider` | `fcm` or `apns` | no | Selects the only configuration of that provider; with `config` it must agree. Without both: the `default-config`, else the only configuration. |
| `collapseKey` | string | no | Makes the provider keep only the latest undelivered notification with this key per device; none is set by default. 1 to 64 visible ASCII characters (the APNs limit). See [Retries and duplicates](#retries-and-duplicates). |
| `resultPrefix` | string | no | Delegate only: the prefix of the result variables, default `push`. |

The whole notification must fit the provider's payload limit (4096 bytes for FCM and APNs); a larger one fails before anything is sent.

### Results

| Result | Type | Meaning |
|---|---|---|
| `config`, `provider` | string | The configuration and provider that were used. |
| `sentCount`, `invalidCount`, `failedCount` | integer | Tokens per outcome (`failedCount` counts `FAILED` and `NOT_ATTEMPTED`). |
| `results` | list of maps | One entry per token, in the order of the call: `token`, `status`, `messageId`, `errorCode`, `errorMessage`, `retryable`. |
| `invalidTokens` | list of strings | The tokens with status `INVALID_TOKEN`: remove them. |
| `failedTokens` | list of strings | The tokens with status `FAILED` or `NOT_ATTEMPTED`. |

The lists are `java.util.ArrayList` values (stored by the engine as serialized Java objects); read them in expressions (`${invalidTokens}`, `${invalidTokens.size()}`) or iterate them with a multi-instance task.

| Status | Meaning |
|---|---|
| `SENT` | The provider accepted the notification. `messageId` is FCM's message name or APNs' `apns-id`. It can be `null` after a confirmed send whose answer could not be read (the call is not failed: a retry would notify the device again; the connector logs a warning). |
| `INVALID_TOKEN` | FCM answered `UNREGISTERED`, or `INVALID_ARGUMENT` for the token field; APNs answered `410 Unregistered`, or `400 BadDeviceToken` or `DeviceTokenNotForTopic`; or the token is not a hexadecimal APNs device token (checked without a request). `errorCode` holds the provider's code. |
| `FAILED` | The provider call for this token failed after earlier tokens had been accepted. `retryable` tells whether a later call can deliver. |
| `NOT_ATTEMPTED` | The call stopped before this token (after a `FAILED` one). Always retryable. |

### Failures and incidents

The exception text of an FCM rejection carries the HTTP status, the FCM error code and the status, never Google's free-text message (it can echo the notification's title, body or data, which may be personal data); the connector logs that message at DEBUG only. APNs failures carry only APNs' `reason` code.

A failure that is not a per-token result throws, so the job fails, is retried by the engine's retry cycle (`operaton:failedJobRetryTimeCycle`) and ends in an incident when the retries are used up. Make the send task `asyncBefore` so that the retries and the incident belong to it:

- **429 and 5xx** (500, 502, 503, 504): the connector retries inside the call up to `max-attempts`, waiting the provider's `Retry-After` (whole seconds or an HTTP date; a date in the past means no wait; a negative or unparseable value is logged at WARN) or 1 s, 2 s, 4 s without it. A `Retry-After` longer than `max-retry-wait`, or a wait that would pass `max-call-duration`, fails the call at once instead of sleeping on the job thread. The message names the status and the limit.
- **Rejected credentials or payload** (401 after one renewal of the token, 403, 400 other than an invalid token, 413): not retryable, fails the call.
- **Timeouts and network errors**: fail the call; the message says the notification may or may not have been accepted.
- **OAuth2 token request of FCM rejected**: fails the call (`invalid_grant` usually means a wrong key or a skewed clock).

### Retries and duplicates

A push notification cannot be undone, so the connector avoids notifying a device twice wherever it can (the delivery is still at-least-once, see [When to use](#when-to-use)):

- The call **fails the job only while no token has been accepted**. Then no token was confirmed, and the retry sends to every token once. A timeout or a 5xx on the first token may still have been delivered, and the retry can then notify that device twice. After a token was accepted, any failure (a provider failure, an exhausted `max-call-duration`, or an unexpected runtime exception, logged at `ERROR` with its cause) is recorded for its token (`FAILED`), the remaining tokens are `NOT_ATTEMPTED`, and the call returns normally: failing the job would notify the accepted tokens again. The process decides what to do with `failedTokens` (for example a second call with just those).
- **No collapse key is set by default.** A device that is offline keeps at most 4 pending collapse keys at FCM (and only the latest notification per key); an implicit per-call key would therefore make FCM drop the notifications of a device that stays offline. Duplicate protection comes from the rule above: a call is never retried after a token was accepted. Set `collapseKey` only when a newer notification should replace an older undelivered one (an order status, a counter): it goes to FCM as `android.collapse_key` and `apns-collapse-id` (for iOS devices behind FCM) and to APNs as `apns-collapse-id`. Mind the provider limits: [FCM collapsible messages](https://firebase.google.com/docs/cloud-messaging/concept-options#collapsible_and_non-collapsible_messages) (4 different collapse keys per device) and APNs (`apns-collapse-id` of at most 64 bytes).

### What a process author can reach

Hosts are fixed: FCM goes to `https://fcm.googleapis.com` and `https://oauth2.googleapis.com` (the `token_uri` of the key file is used only when it is exactly that host, `https`, no user info), APNs to `https://api.push.apple.com` or, with `environment: sandbox`, `https://api.sandbox.push.apple.com`. No host, URL, header or key comes from a process variable or task parameter: the device token is placed in the JSON body (FCM) or, after a hexadecimal check, in the path (APNs). Redirects are never followed. TLS verification is on and cannot be switched off. `test-base-url` replaces the hosts, accepts only `http` on `localhost`, `127.0.0.1` or `[::1]` and logs a warning at startup; it exists for tests and the offline example.

## Configuration

Properties of one provider configuration (`PushProviderConfig`, plugin setter `providers`; Spring Boot: `operaton.extensions.connector.push-notifications.providers.<name>.*`). The name matches `[A-Za-z0-9][A-Za-z0-9._-]{0,63}`. An invalid configuration stops the engine (or application) from starting; the message names the property and the expected form, never a secret.

| Property | Type | Default | Applies to | Meaning |
|---|---|---|---|---|
| `provider` | `fcm` / `apns` | required | both | The provider. |
| `service-account-json` | string, secret | required | fcm | The content of the service account key file (JSON) of a Firebase project with the Cloud Messaging API enabled. Its `project_id` fixes the endpoint, its `private_key` (PKCS #8) signs the OAuth2 grant. |
| `private-key` | string, secret | required | apns | The content of the `.p8` authentication key (`-----BEGIN PRIVATE KEY-----`, PKCS #8). A literal `\n` counts as a line break, so it can be one line in an environment variable. |
| `key-id` | string | required | apns | The 10-character id of the key. |
| `team-id` | string | required | apns | The 10-character Apple developer team id. |
| `topic` | string | required | apns | The topic, normally the app's bundle id. |
| `environment` | `production` / `sandbox` | `production` | apns | Fixes the APNs host. |
| `connect-timeout` | duration | `10s` | both | Time to connect, positive, at most 10 minutes. |
| `request-timeout` | duration | `30s` | both | One request, answer included, positive, at most 10 minutes. |
| `max-call-duration` | duration | `2m` | both | The whole connector call: every request, the OAuth2 token request and the waits. At least `request-timeout`, at most 10 minutes. |
| `max-retry-wait` | duration | `30s` | both | The longest `Retry-After` waited for inside the call, 0 to 10 minutes. |
| `max-attempts` | integer | `3` | both | Attempts per request for 429/5xx, 1 to 10. |
| `test-base-url` | string | unset | both | Tests only, see [What a process author can reach](#what-a-process-author-can-reach). |

Plugin and starter level:

| Property | Type | Default | Meaning |
|---|---|---|---|
| `operaton.extensions.connector.push-notifications.enabled` | boolean | `true` | Whether the Spring Boot auto-configuration is active. |
| `operaton.extensions.connector.push-notifications.default-config` | string | unset | The configuration used when a call names none and more than one exists (plugin: `setDefaultConfig`). |
| `operaton.extensions.connector.push-notifications.providers.<name>.*` | map | empty | The provider configurations above (plugin: `setProviders`). At least one is required: with none, the engine (or application) does not start and the message says "No push provider is configured". |

Secrets are never defaulted and never read from process variables. Keep them in environment variables or a secret store and refer to them with `${...}` placeholders. The plugin's `setClock` and `setSleeper` are test seams.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against protocol-level WireMock stubs of FCM HTTP v1, Google's OAuth2 token endpoint and APNs (no emulator exists); no Firebase or Apple account is needed.

## Example

[`example/`](example/): a web shop that notifies the devices of a customer when an order ships and removes the device tokens FCM reports as unregistered; WireMock plays FCM offline (the `stale-*` devices are unregistered, the `rate-*` devices are rate limited).

Run it from the extension's root (Docker and JDK 21 needed):

```bash
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, WireMock playing FCM on 8091
./mvnw install -Dmaven.test.skip                      # the artifacts the example uses
FCM_TEST_BASE_URL=http://localhost:8091 ./mvnw -pl example spring-boot:run
```

`FCM_TEST_BASE_URL` (the `test-base-url` of the example's provider `fcm`) switches the example to the offline WireMock. Leave it unset and set `FCM_SERVICE_ACCOUNT_JSON` to your Firebase service account key to talk to the real FCM. Never set both.

## Development

```bash
cd connectors/push-notifications   # the extension's root, with its own Maven Wrapper
./mvnw -B -pl push-notifications-connector -am verify -Doperaton.version=2.0.0   # one Operaton version (2.0.0, 2.1.6 or 2.2.2)
./mvnw -B verify                                                                  # everything, the example included (Docker needed)
```

**Design decisions** (best guesses recorded for review):

- Provider-neutral send with the provider chosen by the *named configuration* (`config`), so one deployment can hold several FCM projects or APNs teams; `provider` selects a configuration by kind for the common one-each case.
- One request per token (FCM HTTP v1 has no batch send; APNs has none). The result list has one entry per token in call order.
- Invalid tokens are results; every other failure throws, except after a token was accepted (see [Retries and duplicates](#retries-and-duplicates)). That is the one deliberate exception to "failures fail the job", made so that a retry does not notify the tokens that were already accepted again.
- `Retry-After` (whole seconds or an HTTP date) is honoured only up to `max-retry-wait`; there is no failed-job command factory that moves the job's due date, because the engine's retry cycle of the task already spaces retries and the longer provider wait is only logged in the failure message.
- FCM's `INVALID_ARGUMENT` is an invalid token only when its details name a field containing `token`; any other `INVALID_ARGUMENT` is a rejected payload and fails the call. `SENDER_ID_MISMATCH` (403) fails the call.
- APNs `DeviceTokenNotForTopic` counts as an invalid token (the token belongs to another app).
- No JSON or JWT library: the connector copies the small JSON reader/writer of `connectors/sms` (Apache-2.0, same repository; `internal/Json.java` says so) and signs the JWTs with the JDK (`SHA256withRSA` for FCM, `SHA256withECDSAinP1363Format` for APNs). There is no runtime dependency besides Operaton, Operaton Connect and SLF4J (all `provided`). Result texts that come from a provider (`errorMessage`) are cut to 300 characters and held in list/map values, never in String variables, so the `string-variable-limit` of other connectors does not apply and `LongText` is not needed.
- The FCM access token is cached until a minute before it expires, the APNs JWT is renewed after 45 minutes (Apple accepts tokens up to 60 minutes and refuses renewals more often than every 20). A 401 (FCM) or `ExpiredProviderToken` (APNs) renews the token once.
- APNs requires HTTP/2: the client asks for it, and a failure answer over another version fails the call (an accepted 2xx answer over another version is logged at WARN and still counts as sent, because failing it would make a retry notify the device again). WireMock cannot be reached over HTTP/2 from `java.net.http.HttpClient` without TLS (the JDK upgrades from HTTP/1.1 only for requests without a body), and `test-base-url` only allows cleartext loopback, so the APNs tests speak HTTP/1.1 to the stub and skip the version check for `test-base-url`; the check itself is unit-tested (`ApnsProviderTest#aFailureAnswerOverAnotherHttpVersionThanHttp2IsRefusedUnlessTheTestEndpointIsSet` and `#anAcceptedAnswerOverAnotherHttpVersionIsNotFailedButLoggedAtWarn`).
- No emulator or image of FCM or APNs exists, so the tests use protocol-level stubs (WireMock, `TEST-6` exception) with the answer shapes of the vendor documentation: FCM [HTTP v1 error codes](https://firebase.google.com/docs/reference/fcm/rest/v1/ErrorCode), the Google [OAuth2 service-account flow](https://developers.google.com/identity/protocols/oauth2/service-account), and APNs [token-based connection](https://developer.apple.com/documentation/usernotifications/establishing-a-token-based-connection-to-apns) and [response codes](https://developer.apple.com/documentation/usernotifications/handling-notification-responses-from-apns). The tests generate throwaway RSA and EC keys; no key is stored in the repository.
- The artifact never depends on Spring Boot; the starter only binds properties and registers beans.

**Known limits and what to do about them**:

- Delivery is not confirmed (`SENT` means the provider accepted the notification); a process that needs proof has to ask its app.
- Topic/condition messages, silent pushes and per-platform overrides (Android channels, APNs priority, badge, sound other than `default`) are not exposed: call the provider's REST API with the HTTP connector for those.
- A connector call is sequential, so 500 tokens take 500 requests, bounded by `max-call-duration`: split a larger audience over several calls (a multi-instance task).
- A token that FCM reports with a status this connector does not know fails the call: the job fails, is retried by the task's `failedJobRetryTimeCycle` and ends in an incident that names the status.

**Sources and licenses**: written from scratch from the public FCM HTTP v1 and APNs documentation; nothing is copied from n8n or Camunda 8. `internal/Json.java` is copied from `connectors/sms` (same repository and license).
