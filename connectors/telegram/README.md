# Telegram connector

Sends Telegram messages, files and inline keyboards from BPMN and starts processes or correlates messages from bot updates (long polling or webhook).

## When to use

Use it when a process has to talk to people in Telegram: ask an approver with two buttons and continue when one is pressed, send a report as a document, edit the question afterwards ("approved by alice"), or let users start a process with a command (`/ticket printer is on fire`). It calls the documented [Telegram Bot API](https://core.telegram.org/bots/api) over the JDK HTTP client, with a configurable base URL (a local Bot API server works), and has no third-party runtime dependency.

Not for: user accounts (MTProto, "userbots"), payments, games, inline mode, stickers, polls, media groups, or sending to a Telegram user who never wrote to the bot (Telegram refuses that). For sending the same notification to Slack, Teams or Mattermost use the [chat connector](../chat), which is send-only and does not cover Telegram.

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.telegram</groupId>
  <artifactId>telegram-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

Register the Connect plugin (`operaton-engine-plugin-connect` must be on the classpath) and the Telegram plugin:

```xml
<property name="processEnginePlugins">
  <list>
    <bean class="org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin"/>
    <bean class="io.github.kthoms.operaton.connector.telegram.TelegramConnectorPlugin">
      <property name="defaultBot" value="approvals"/>
      <property name="bots">
        <map>
          <entry key="approvals"><bean class="io.github.kthoms.operaton.connector.telegram.TelegramBotConfig">
            <property name="token" value="#{systemEnvironment['TELEGRAM_BOT_TOKEN']}"/>
            <property name="defaultChatId" value="-1001234567890"/>
            <property name="inboundMode" value="POLLING"/>
          </bean></entry>
        </map>
      </property>
      <property name="routes"><list><!-- InboundRoute beans, see Usage --></list></property>
    </bean>
  </list>
</property>
```

Spring Boot: the starter registers the plugin, the registry, the delegate bean `telegramDelegate`, starts the inbound side when the application context has started and, in a servlet web application, exposes the webhook endpoint.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.telegram</groupId>
  <artifactId>telegram-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

Shared engine / distribution: put `telegram-connector.jar` into the engine's `lib/` and add the plugin to the engine configuration as above. The inbound side starts when the engine has been built.

```java
public class EnvTelegramConnectorPlugin extends TelegramConnectorPlugin {
    public EnvTelegramConnectorPlugin() {
        this(System::getenv);
    }

    EnvTelegramConnectorPlugin(UnaryOperator<String> env) {
        TelegramBotConfig config = new TelegramBotConfig();
        config.setToken(env.apply("TELEGRAM_BOT_TOKEN"));
        setBots(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvTelegramConnectorPlugin</class>
</plugin>
```

Registered like this, with no `<properties>`, the plugin serves the connectors of every deployment of the engine (the test `SharedEnginePluginTest` registers exactly this class).

## Usage

### Sending

The connector id is `telegram`; the parameter `method` picks the Bot API method (`sendMessage`, `sendDocument`, `sendPhoto`, `editMessageText`, `deleteMessage`, `answerCallbackQuery`). Parameters are input parameters:

```xml
<bpmn:serviceTask id="ask" name="Ask approver in Telegram">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="method">sendMessage</operaton:inputParameter>
        <operaton:inputParameter name="text">Order &lt;b&gt;${orderId}&lt;/b&gt; needs approval.</operaton:inputParameter>
        <operaton:inputParameter name="inlineKeyboard">
          <operaton:list>
            <operaton:map>
              <operaton:entry key="text">Approve</operaton:entry>
              <operaton:entry key="callbackData">approve:${orderId}</operaton:entry>
            </operaton:map>
            <operaton:map>
              <operaton:entry key="text">Reject</operaton:entry>
              <operaton:entry key="callbackData">reject:${orderId}</operaton:entry>
            </operaton:map>
          </operaton:list>
        </operaton:inputParameter>
        <operaton:outputParameter name="questionMessageId">${messageId}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>telegram</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Parameters marked \* are required. `config` (the bot's name; the default bot when absent) and `bpmnErrorOn` apply to every method.

| Method | Parameters |
|---|---|
| all | `config`, `bpmnErrorOn` |
| `sendMessage` | `chatId`, `text`\*, `parseMode`, `inlineKeyboard`, `disableLinkPreview`, `messageThreadId`, `disableNotification`, `replyToMessageId` |
| `sendDocument` | `chatId`, `document`\*, `fileName`, `contentType`, `caption`, `parseMode`, `inlineKeyboard`, `messageThreadId`, `disableNotification`, `replyToMessageId` |
| `sendPhoto` | `chatId`, `photo`\*, `fileName`, `contentType`, `caption`, `parseMode`, `inlineKeyboard`, `messageThreadId`, `disableNotification`, `replyToMessageId` |
| `editMessageText` | `chatId`, `messageId`\*, `text`\*, `parseMode`, `inlineKeyboard`, `disableLinkPreview` |
| `deleteMessage` | `chatId`, `messageId`\* |
| `answerCallbackQuery` | `callbackQueryId`\*, `text`, `showAlert` |

- `chatId`: a numeric chat id (negative for groups and channels) or `@channelusername`. Required unless the bot has a `default-chat-id`.
- `parseMode`: `HTML`, `MarkdownV2` or `Markdown`; the bot's `default-parse-mode`, else plain text. Telegram reports unparsable markup as a 400.
- `inlineKeyboard`: a list of rows, each a list of buttons; a list of buttons alone is one row; a text is parsed as JSON of that shape. A button is a map with `text` and exactly one of `callbackData` (1 to 64 **bytes**, checked before the call) or `url`.
- `document` / `photo`: a text is a Telegram `file_id` or an HTTP URL, sent as is. Bytes (a `byte[]` variable), an input stream or a file variable are uploaded as multipart form data; they need `fileName` (a file variable brings its own) and are limited by `max-upload-bytes`. `contentType` defaults to `application/octet-stream`.
- Unknown parameters, and parameters that do not apply to the method, are errors in the connector. The delegate ignores them, because it reads all local variables.

Results (output parameters of the connector): `ok` (always `true`; failures throw) and, when Telegram answers with a message, `messageId`, `chatId`, `date` (epoch seconds) and, for `sendDocument` and `sendPhoto`, `fileId` (reusable as `document` / `photo`; for a photo the largest size). `deleteMessage` and `answerCallbackQuery` return `ok` only; an output mapping of `${messageId}` fails for them.

**Delegate.** `io.github.kthoms.operaton.connector.telegram.delegate.TelegramDelegate` (bean `telegramDelegate` with the starter) takes the same parameters from the task's input parameters and writes `<resultPrefix><Name>` variables (default prefix `telegram`: `telegramOk`, `telegramMessageId`, ...; only the results that exist). Delegate-only parameters: `resultPrefix`, `documentVariable` and `photoVariable` (the name of a process variable that holds a file or bytes). Declare the delegate's parameters as input parameters: it reads all variables local to the execution, so a business variable named `text` or `chatId` on a task without input parameters would be picked up.

### Errors

- **Incidents by default.** A failed call is an exception that reaches the engine: `TelegramApiException` for an error answer (`errorCode()`, `description()`, `retryAfter()`), `TelegramException` for configuration, parameters and transport. Messages never contain the bot token. The engine's job retry repeats a failed call; a `sendMessage` whose answer was lost is sent again.
- **Flood control (429)** is retried inside the call up to `max-retries` times, waiting `retry_after` seconds as Telegram asks (at most `max-retry-wait`). Server errors and transport failures are not retried by the connector, because the call may have been carried out.
- **BPMN errors are opt-in.** `bpmnErrorOn` (a list or a text such as `FORBIDDEN,NOT_FOUND`) selects failures that are thrown as a BPMN error: `BAD_REQUEST` (HTTP 400, code `TELEGRAM_BAD_REQUEST`), `FORBIDDEN` (403, `TELEGRAM_FORBIDDEN`, for example "bot was blocked by the user"), `NOT_FOUND` (404, `TELEGRAM_NOT_FOUND`). Catch them with an error boundary event; `operaton:errorMessageVariable` receives `Telegram bot '<name>': <method> failed with HTTP <status>: <Telegram's description>`. 429 and 5xx never become BPMN errors.

### Receiving updates

A route says which update starts a process or correlates a message. The first route of a bot (in order) whose `update-type` and pattern match and whose sender is allowed handles the update.

```yaml
operaton.extensions.connector.telegram:
  bots:
    approvals:
      token: ${TELEGRAM_BOT_TOKEN:}
      default-chat-id: -1001234567890
      inbound-mode: polling            # none (default), polling or webhook
  routes:
    - id: approval-decision
      update-type: callback-query      # message, edited-message, channel-post, callback-query
      data-pattern: "(?<decision>approve|reject):(?<order>[A-Za-z0-9-]+)"
      allowed-user-ids: [123456789]    # who may press; or allow-any-sender: true
      correlate-message: approval-decision
      correlation-keys:
        orderId: group:order           # the waiting instance must have orderId = <order>
      variables:
        decision: group:decision
        approver: username
      answer-text: Decision recorded
      unmatched-answer-text: This request is no longer open
    - id: ticket-command
      update-type: message
      text-pattern: "(?s)/ticket(?:@\\w+)?\\s+(?<subject>.+)"
      allowed-chat-ids: [42]
      start-process: support-ticket
      business-key: updateId
      variables:
        subject: group:subject
        requester: userId
```

- **Target** (exactly one): `start-process` (process definition key), `start-message` (a message start event's name), `correlate-message` (delivers to a waiting instance; needs `business-key` or `correlation-keys`). A correlating route only ever reaches a waiting execution, never a message start event of the same name. No waiting instance matching (a stale button): the update is dropped, and a callback is answered with `unmatched-answer-text` as an alert; several matching instances: the update is dropped with an ERROR log.
- **Match**: `text-pattern` (message types) or `data-pattern` (callback queries) is a Java regular expression the whole text must match; named groups are `group:<name>`. A message's caption counts as its text. In groups Telegram appends `@BotName` to commands (`/ticket@MyBot`).
- **Sender**: every route needs `allowed-chat-ids` and/or `allowed-user-ids` (both set: both must match) or an explicit `allow-any-sender: true`, because anyone who finds the bot can write to it. A refused sender is logged at WARN (no names, no text) and the update is dropped.
- **Values**: `business-key`, `correlation-keys` and `variables` map a name to `chatId`, `userId`, `messageId`, `updateId` (numbers), `username`, `firstName`, `text`, `data`, `callbackQueryId` or `group:<name>` (text). A value the update does not carry (a user without a username, an optional group that did not match) drops the update with an ERROR log naming the route and the reference; use a second route for the other shape. Text is never cut. A text variable longer than `string-variable-limit` is stored whole as an object value in the JSON data format, which needs the engine's JSON serializer (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`); without it the update fails before anything is started: the webhook answers 500, polling retries it up to `max-handling-attempts` times and then drops it (see [Long texts and the string-variable-limit](#long-texts-and-the-string-variable-limit)); the ERROR log names the route, the variable and the length. A correlation key longer than `string-variable-limit` (no string variable can equal it) and a business key longer than 255 characters (the engine's column) drop the update the same way. Telegram messages hold up to 4096 characters, so a route that maps `text` or a free-text group needs Spin or a limit that fits.
- **Button presses** are answered with `answerCallbackQuery` after they were handled (stops the spinner in the client; `answer-text` is shown as a notification). A failing answer is logged (WARN for an error from Telegram, ERROR for anything else) and never retried, because the press was handled. A press whose update is dropped as invalid (a value it does not carry, a value too long, several waiting instances) is answered with `unmatched-answer-text` as an alert, so the user sees that it was refused; a press from a refused sender or one that matches no route is not answered. Set `answer-callback: false` to answer yourself: map `callbackQueryId` in `variables` and call `answerCallbackQuery`.
- **Long polling** (`inbound-mode: polling`): one daemon thread per bot calls `getUpdates` (after one `deleteWebhook`, since a bot is polled or has a webhook) and asks only for the update types its routes use.
- **Webhook** (`inbound-mode: webhook`): Telegram posts to `POST <base-path>/<bot>` (default `/telegram/webhook/<bot>`, Spring Boot servlet applications; any other web layer calls `TelegramConnectorPlugin.webhookHandler(bot)`). `webhook-secret-token` is required and compared in constant time with the header `X-Telegram-Bot-Api-Secret-Token`. With `webhook-url` set (a public HTTPS URL) the connector registers the webhook, secret and update types with `setWebhook` at startup and fails the startup if Telegram refuses; without it you register it yourself.

**Delivery guarantees.** At-least-once. The polling offset advances only past an update that was handled or deliberately dropped, and Telegram forgets an update only when a later call carries a higher offset, so a crash never loses one. The batch in flight at a crash comes again after the restart. Within one running engine a redelivered `update_id` is dropped (the last `seen-updates` ids per bot are remembered in memory, in that process only). Across a restart that memory is empty, and a webhook redelivery that reaches another node of a cluster is handled again: a correlating route is naturally idempotent (the second press finds no waiting instance), and for a starting route set `business-key: updateId` so a duplicate is visible. A failing update is retried: a temporary engine problem (optimistic locking, database unavailable) until it passes, with a WARN per attempt (the bot then receives nothing else until the database is back, and nothing is confirmed, so nothing is lost); any other failure `max-handling-attempts` times and then dropped with an ERROR log naming the update id, so one bad update cannot block the bot. A dropped update is gone from Telegram: watch the ERROR log (logger `io.github.kthoms.operaton.connector.telegram.inbound`) if dropped messages matter. In webhook mode the answer tells Telegram what to do: 200 handled or dropped for good (body `REJECTED` for an update that cannot be handled, for example a JSON object without `update_id`), 503 temporary problem (Telegram retries), 500 unexpected failure (retries), 401 wrong secret, 400 a body that is not a JSON object, 413 a body over 1 MiB, 404 a bot that has no webhook (starter endpoint).

**Startup and shutdown.** Telegram keeps the updates that arrived while the engine was down and delivers them at once. In Spring Boot the inbound side starts when the application context has started (after the auto-deployment) and stops before the engine. On a plain engine it starts when the engine has been built: deploy the routed processes before that, or set `autoStartInbound` to `false` and call `startInbound(engine)` after the deployment, otherwise a backlog update for a process that is not deployed yet fails `max-handling-attempts` times and is dropped. A plain engine has no close hook for plugins: call `TelegramConnectorPlugin.close()` before `ProcessEngine.close()`, or the polling thread keeps running. Starting and stopping hold no lock that connector calls need: while a webhook registration is slow, a process can still send through the bot, and `close()` called while an update handler is inside a call that needs the bot registry does not wait for the shutdown timeout. A closed plugin refuses `getRegistry()` (the connector then fails the task).

**Outbound calls and job retries.** Only flood control (429) is retried inside a call, by sleeping in the calling thread (the job executor thread and its transaction for a service task) for up to `max-retry-wait`, at most `max-retries` times. A transport failure or a 5xx answer fails the call; the job retry then sends again, and if Telegram had already carried out the first request the chat gets the message twice. Configure job retries with that in mind.

### Long texts and the string-variable-limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on the other databases. The connector writes text into variables in two places, and both go through `LongText`, a per-connector copy of the helper that CIB seven uses for its AI agent connector: text up to `string-variable-limit` (default 2000, 1 to 4000; any other value stops the application at startup) is stored as a string, longer text as an object value in the JSON data format that reads back as the same string. That needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine.

- **Inbound.** The variables of a route (see [Receiving updates](#receiving-updates), Values). Without Spin an update with a text over the limit fails before anything is started or correlated: the webhook answers 500 and Telegram resends the update, polling retries it up to `max-handling-attempts` times and then drops it with an ERROR log, and Telegram does not redeliver it, because the polling offset has moved past it: only the webhook path recovers once Spin is added (Telegram resends). So add Spin (or raise `string-variable-limit`, at most 4000) before you enable polling. A correlation key over the limit is dropped too.
- **Outbound.** The delegate stores `telegramFileId` through `LongText`. The [Bot API](https://core.telegram.org/bots/api#file) documents no maximum for a `file_id`, so the delegate assumes it fits 512 characters; 512 is an assumption, not a documented limit. `sendDocument` and `sendPhoto` send a file, and a failure to store the answer afterwards would make every job retry send the file again, so with a `string-variable-limit` below 512 and no Spin the delegate refuses them before the request. With the default limit they need no Spin. If, against that assumption, Telegram answers a `fileId` longer than the limit on an engine without Spin, the file has been sent and the job does not fail (`ERR-9`): a `WARN` names the method, the chat and the message id (never the value), `telegramFileId` (`<resultPrefix>FileId`) stays unset, and `telegramOk` is set; `telegramMessageId`, `telegramChatId` and `telegramDate` are set only when the answer carries them (see below). A process that reads `telegramFileId` must expect it to be unset after `sendDocument` and `sendPhoto` on such an engine. `sendMessage` and the other methods answer with numbers only (`messageId`, `chatId`, `date`) and are never refused. The same holds if Telegram confirms a send (`ok: true`) with an answer in which `message_id`, `chat.id` or `date` is missing or not a number, in which (for `sendDocument` and `sendPhoto`) the file id is missing, or which is not a message at all, none of which the Bot API documents: the call completes, a `WARN` names the method, the chat and the field (never its value), the variable that field fills (`messageId`, `chatId`, `date`, `fileId`) stays unset while the variables of the readable fields are set (for an answer that is not a message all four stay unset), and a process must expect each of these variables to be unset after a confirmed call. The connector (Connect API) returns its results to the output mapping of the modeller, which stores them; map a long text there with `${S(value)}`.

## Configuration

Spring Boot prefix `operaton.extensions.connector.telegram.`; on a plain engine the same names are the setters of `TelegramConnectorPlugin` (`bots`, `defaultBot`, `stringVariableLimit`, `routes`, `autoStartInbound`, `shutdownTimeout`), `TelegramBotConfig` and `InboundRoute`.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Starter only: `false` switches the auto-configuration off. |
| `default-bot` | | Bot used when a call names none; optional with exactly one bot. |
| `string-variable-limit` | `2000` | Longest text the connector stores as a string variable (text from an update, the delegate's `fileId`), 1 to 4000; longer text is never cut but stored as a JSON object value (see [Long texts](#long-texts-and-the-string-variable-limit)). 2000 is the text column on Oracle; on the other databases you may raise it to 4000. A value outside 1 to 4000 stops the application at startup. Plugin setter `setStringVariableLimit`. |
| `shutdown-timeout` | `PT10S` | How long stopping waits for an update in progress. |
| `webhook.base-path` | `/telegram/webhook` | Starter only: path prefix of the webhook endpoint. |
| `bots.<name>.token` | (required) | Bot token from BotFather. Never logged, never in a message. |
| `bots.<name>.base-url` | `https://api.telegram.org` | Bot API server. Every request carries the token in its path, so `http` is accepted only for a loopback host (local stubs) unless `allow-insecure-http` is set; credentials, a query or a fragment are refused. |
| `bots.<name>.allow-insecure-http` | `false` | Accept an `http` `base-url` on another host (a self-hosted Bot API server in a trusted network): the token then crosses that network in clear text. |
| `bots.<name>.connect-timeout` | `PT5S` | TCP connect timeout. |
| `bots.<name>.request-timeout` | `PT30S` | Time the whole answer of a call may take; a long poll adds `poll-timeout`. |
| `bots.<name>.max-retries` | `2` | Retries after flood control (429); `0` turns them off. |
| `bots.<name>.retry-delay` | `PT1S` | Wait before a retry when Telegram names none. |
| `bots.<name>.max-retry-wait` | `PT30S` | Longest wait accepted for one retry; a longer request fails the call. |
| `bots.<name>.max-call-duration` | `PT5M` | The longest one call may take across all attempts, including the waits between them: no retry starts when it could not finish inside it (the wait plus one attempt must still fit; an attempt is `request-timeout`, a long poll adds `poll-timeout`). At least `request-timeout`, and with `inbound-mode: polling` at least `request-timeout + poll-timeout`, otherwise the engine refuses to start; at most `PT1H`. The default is above the worst case of the default retry settings (240 s for a long poll), so it does not shorten a call that ran before this setting existed. |
| `bots.<name>.default-chat-id` | | Chat used when a call names none. |
| `bots.<name>.default-parse-mode` | | `HTML`, `MarkdownV2` or `Markdown`. |
| `bots.<name>.max-upload-bytes` | `52428800` | Largest file uploaded from memory (the Bot API's limit for documents). |
| `bots.<name>.inbound-mode` | `none` | `none`, `polling` or `webhook`; a bot that receives needs a route, a route needs a bot that receives. |
| `bots.<name>.poll-timeout` | `PT30S` | Long-poll timeout sent to `getUpdates`, whole seconds, 0 to 3600. With `0` (short polling) an empty answer is followed by a pause of `retry-backoff`. |
| `bots.<name>.poll-limit` | `100` | Updates per `getUpdates`, 1 to 100. |
| `bots.<name>.retry-backoff` | `PT1S` | First wait after a failed poll or update, doubled up to `max-retry-backoff`. |
| `bots.<name>.max-retry-backoff` | `PT30S` | Upper bound of that wait. |
| `bots.<name>.max-handling-attempts` | `3` | Attempts for an update that fails for a reason other than a temporary engine problem. |
| `bots.<name>.seen-updates` | `1000` | Handled `update_id`s remembered to drop a redelivery. |
| `bots.<name>.webhook-secret-token` | | Required in webhook mode: 1 to 256 characters of `A-Z a-z 0-9 _ -`. |
| `bots.<name>.webhook-url` | | Public HTTPS URL to register with `setWebhook` at startup (webhook mode). |
| `routes[n].id` | (required) | Unique route name, used in logs. |
| `routes[n].bot` | | Bot of the route; optional with a default or one bot. |
| `routes[n].update-type` | (required) | `message`, `edited-message`, `channel-post` or `callback-query`. |
| `routes[n].text-pattern` / `data-pattern` | | Regular expression the whole text / callback data must match. |
| `routes[n].allowed-chat-ids` / `allowed-user-ids` | | Accepted senders (both set: both must match). |
| `routes[n].allow-any-sender` | `false` | Accept every sender; contradicts an allow list. |
| `routes[n].start-process` / `start-message` / `correlate-message` | | The target; exactly one. |
| `routes[n].tenant-id` | | Tenant of the target. |
| `routes[n].business-key` | | Value reference for the business key. |
| `routes[n].correlation-keys` | | Process variable name to value reference (correlating routes). |
| `routes[n].variables` | | Process variable name to value reference. |
| `routes[n].answer-callback` | `true` | Answer handled button presses. |
| `routes[n].answer-text` | | Notification shown after a handled press (at most 200 characters). |
| `routes[n].unmatched-answer-text` | | Alert shown when no waiting instance matches (correlating routes). |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): an order approval. The process asks an approver in Telegram with Approve and Reject buttons, waits for the press, marks the message "approved by @alice" or "rejected" and ends. `compose.yaml` starts PostgreSQL and a WireMock stub of the Bot API; environment variables point the application at a real bot. `./mvnw verify` runs the process end to end with Testcontainers (PostgreSQL) and a Bot API stub that delivers the button presses.

## Development

Ported code: `internal/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository (this copy is taken from the aws-dynamodb connector), see `NOTICE` and `origin.yml`.

```bash
cd connectors/telegram   # the extension's root, with its own Maven Wrapper
./mvnw -B verify         # unit and engine tests, the starter's tests, the example's integration tests (Docker)
./mvnw -B -pl telegram-connector,telegram-connector-spring-boot-starter -am verify -Doperaton.version=2.1.6
```

The tests run the connector against a real HTTP server that speaks the Bot API's wire format (`FakeBotApi`, a JDK `HttpServer`: it answers each method in the documented shape, holds queued updates until an offset confirms them and records every request), with embedded H2 engines running real BPMN. They check exact request bodies, multipart bodies, retry behaviour, offsets, log output and process state, not mocks of a client.

Design decisions (best guesses, to be confirmed in review):

- **One connector id `telegram` with a `method` parameter** instead of one connector per method: one place for `config`, `bpmnErrorOn` and result mapping, and the same shape as the delegate. The method names are the Bot API's own.
- **Own JSON reader/writer** (a copy of the chat connector's, no library), JDK `HttpClient`, no Telegram SDK: the surface is six methods and `getUpdates`, and the connector then adds no dependency to the engine's classpath.
- **Only flood control is retried** inside a call. A transport failure or 5xx may follow a carried-out `sendMessage`, so the connector reports it instead of repeating it; the job retry is the user's visible decision.
- **Routes require a sender allow list or an explicit `allow-any-sender`.** A bot token's bot is public; a route that starts processes from anybody's message must be a deliberate choice.
- **Polling deletes a webhook once at start** (`deleteWebhook`, pending updates kept) because Telegram refuses `getUpdates` while a webhook is set; a bot is either polled or has a webhook. Two engines polling the same bot fight over the updates; run inbound on one node.
- **Dedup is in memory, not in the database.** The offset protocol already makes polling at-least-once only across crashes; a persistent store (as the webhook connector has) was left out to keep the connector free of a schema. Correlating routes are idempotent, starting routes can use `business-key: updateId`.
- **A poison update is dropped after `max-handling-attempts`** (ERROR log with the update id) instead of blocking the bot; temporary engine failures are never counted.
- **Text from updates is never cut.** A long text variable becomes a JSON object value, as in the other connectors of this repository (ai-llm, msgraph, google-workspace); where that cannot work (no JSON serializer, a key) the update is refused loudly, since a silently shortened message is wrong data in a running process.
- **No `inline_message_id` edits, no `parse_mode` entities list, no media groups, no polls**: not needed for the process patterns above.
- The webhook endpoint is a plain servlet controller in the starter; the core module has a framework-neutral `TelegramWebhookHandler` for other web layers.
- Answers of the Bot API are read into memory up to 8 MiB (ample for 100 updates); a larger answer is cut off while it arrives and fails the call.

Sources and licenses: written from scratch against the public Bot API documentation (https://core.telegram.org/bots/api). `internal/Json.java` is copied from this repository's chat connector (Apache-2.0, same owner; its header names the origin), which needs no NOTICE entry; `internal/LongText.java` is ported code, see above.
