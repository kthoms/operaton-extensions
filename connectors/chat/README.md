# Chat Connector

Sends messages from BPMN processes to Slack, Microsoft Teams, Mattermost and generic JSON webhooks through the Connect SPI connector `chat-send` or a `JavaDelegate`.

## When to use

Use it when a process has to talk to a team chat: announce an overdue approval, report a failed batch, reply in the same thread when the work is done. One normalised message (text, title, severity, fields, links, mentions, thread) is rendered to each system's native format: Slack Block Kit, a Teams Adaptive Card, Mattermost message attachments, or plain JSON.

Not for: receiving chat messages or button clicks (this is send-only), interactive Slack apps, file uploads, editing or deleting messages. For a plain HTTP call to an arbitrary API use the Operaton HTTP connector. The [incident notifier](../../plugins/incident-notifier) plugin is the choice for notifying operators about engine incidents without modelling anything.

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.chat</groupId>
  <artifactId>chat-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

Register the Connect plugin and the chat plugin (`operaton-engine-plugin-connect` must be on the classpath):

```xml
<property name="processEnginePlugins">
  <list>
    <bean class="org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin"/>
    <bean class="io.github.kthoms.operaton.connector.chat.ChatConnectorPlugin">
      <property name="channels">
        <map>
          <entry key="ops"><bean class="io.github.kthoms.operaton.connector.chat.ChatChannelConfig">
            <property name="provider" value="slack-api"/>
            <property name="token" value="#{systemEnvironment['SLACK_BOT_TOKEN']}"/>
            <property name="defaultChannel" value="C0123456789"/>
          </bean></entry>
        </map>
      </property>
    </bean>
  </list>
</property>
```

Spring Boot: the starter registers the plugin, the registry and the delegate bean `chatSendDelegate` from the properties below.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.chat</groupId>
  <artifactId>chat-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

Shared engine / distribution: put `chat-connector.jar` into the engine's `lib/` and add the plugin to the engine configuration as above.

```java
public class EnvChatConnectorPlugin extends ChatConnectorPlugin {
    public EnvChatConnectorPlugin() {
        this(System::getenv);
    }

    EnvChatConnectorPlugin(UnaryOperator<String> env) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("slack-webhook");
        config.setWebhookUrl(env.apply("CHAT_WEBHOOK_URL"));
        setChannels(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvChatConnectorPlugin</class>
</plugin>
```

Registered like this, with no `<properties>`, the plugin serves the connectors of every deployment of the engine (the test `SharedEnginePluginTest` registers exactly this class).

## Usage

Connector in BPMN (`operaton:connectorId` is `chat-send`; parameters are input parameters):

```xml
<bpmn:serviceTask id="alert" name="Alert Slack">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="config">ops-slack</operaton:inputParameter>
        <operaton:inputParameter name="title">Approval ${requestId} is overdue</operaton:inputParameter>
        <operaton:inputParameter name="text">**${requester}** is waiting.</operaton:inputParameter>
        <operaton:inputParameter name="severity">warning</operaton:inputParameter>
        <operaton:inputParameter name="mentions"><operaton:list><operaton:value>@here</operaton:value></operaton:list></operaton:inputParameter>
        <operaton:inputParameter name="fields">
          <operaton:list>
            <operaton:map><operaton:entry key="title">Amount</operaton:entry><operaton:entry key="value">${amount}</operaton:entry></operaton:map>
          </operaton:list>
        </operaton:inputParameter>
        <operaton:inputParameter name="links">
          <operaton:map><operaton:entry key="Open task">https://ops.example/tasks/${requestId}</operaton:entry></operaton:map>
        </operaton:inputParameter>
        <operaton:outputParameter name="slackThreadId">${threadId}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>chat-send</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

To reply in the thread later, pass the saved id as `threadId` (see the [example](example/)). Delegate alternative: `operaton:delegateExpression="${chatSendDelegate}"` (Spring Boot) or `operaton:class="io.github.kthoms.operaton.connector.chat.delegate.ChatSendDelegate"`, same parameters, results as process variables `chatOk`, `chatMessageId`, `chatThreadId`, `chatChannel`, `chatStatus`, `chatProvider`, `chatResponseBody` (prefix changeable with the delegate-only parameter `resultPrefix`). From Java: `ChatChannelRegistry.channel("ops").send(ChatMessage.builder().text("hi").build())`.

### Call parameters

| Parameter | Meaning |
|---|---|
| `config` | Name of the channel configuration; optional with one channel or a `default-config`. |
| `channel` | Room: Slack channel id (or webhook override), Mattermost channel id or, with `team` configured, its URL name. Defaults to `default-channel`. A Teams webhook is bound to one channel and rejects it. |
| `text` | The message. At least one of `text`, `title`, `fields` is required. |
| `format` | `markdown` (default) or `plain`. |
| `title` | Headline. |
| `severity` | `info`, `success`, `warning`, `error` (aliases `warn`, `critical`, `good`). |
| `color` | Hex colour `#RRGGBB`, overrides the severity colour (not on Teams). |
| `links` | List of `{label|text|title, url}`, a map label to URL, or JSON text. http(s) only. |
| `fields` | List of `{title|key|name, value, short}`, a map key to value, or JSON text. |
| `mentions` | List, comma-separated text or JSON array. |
| `threadId` | Id of the message to reply to (`threadId` of an earlier result). Slack API and Mattermost API only. |
| `broadcast` | Slack: also show the thread reply in the channel. |

Tokens, webhook URLs, base URLs and headers are never accepted as call parameters (the call fails); unknown parameter names fail the connector too.

### Results

`ok` (always true; failures throw), `messageId` (Slack `ts`, Mattermost post id, `null` for webhooks), `threadId` (the id to reply to), `channel`, `status` (HTTP status), `provider`, `responseBody` (the provider's answer, whole: neither the connector nor the delegate cuts it; how it is stored depends on who maps it, see below).

### Long texts and the string-variable-limit

A string variable is stored in the column `ACT_RU_VARIABLE.TEXT_`, which is `NVARCHAR2(2000)` on Oracle and 4000 characters wide on PostgreSQL, MySQL, MariaDB, SQL Server, DB2 and H2 (the engine's create scripts `org/operaton/bpm/engine/db/create/activiti.<database>.create.engine.sql` in `operaton-engine`). A longer string fails the transaction when the engine flushes it.

The delegate stores a result text longer than `string-variable-limit` (default 2000, 1 to 4000; any other value stops the engine) as an object value in the JSON data format, which reads back as the same string in expressions and delegates (`${chatResponseBody}`); that needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine and fails with an explanation without it. Only `responseBody` can be that long. In 0.1.x and 0.2.x both the delegate and the connector cut `responseBody` to the limit; now the delegate stores the whole answer (a JSON object value above the limit) and the connector returns it whole. **Upgrade from 0.1.x and 0.2.x:** an existing plain `${responseBody}` output mapping of a long answer now fails at flush, after the post, and the job retry posts the message again; change it to `${S(responseBody)}` (JSON answers) or use the delegate. The connector stores nothing itself, the output mapping does, and its result carries the whole `responseBody`: for a long answer that is JSON (the Slack and Mattermost APIs echo the message as JSON) map it through Spin, `<operaton:outputParameter name="answer">${S(responseBody)}</operaton:outputParameter>` (a JSON variable without a length limit); a plain `${responseBody}` mapping of a text over the limit fails at flush, that is after the post, and the job retry posts the message again. Plain text longer than the limit (a generic webhook's answer) needs the delegate.

**After a confirmed post the delegate never fails the job for a result it cannot store (`ERR-9`).** If an answer longer than `string-variable-limit` cannot be stored because the engine has no JSON serializer, the post stands, the job completes, a `WARN` names the channel, the provider and the message id (never the text), and that one variable, `chatResponseBody` (with a different `resultPrefix`, `<prefix>ResponseBody`), stays unset; the other result variables are still set. A process that reads `chatResponseBody` must therefore expect it to be unset on an engine without Spin. This happens only when a real answer is longer than the bound the delegate assumed before the call (see below, the bounds are assumptions); the refusal before the call is unchanged.

A post must not fail while storing its result, because the job would run again and post the message again. The delegate therefore computes before the call the longest text the result can hold. The `channel` and `threadId` results are stored unchanged only when they equal the `channel` and `threadId` the process passed in (the delegate refuses, before the request, such an input longer than 255 characters or than `string-variable-limit`); every other value goes through the conversion above: the message id, the thread id and the channel the provider answers (Slack `ts` and `channel`, Mattermost post id, `root_id` and `channel_id`) are assumed to fit 255 characters (neither Slack nor Mattermost documents a maximum), and the configured `default-channel` counts with its own length when the post uses it (it is stored as the `channel` result and not checked anywhere else). The answer of a Slack, Teams or Mattermost webhook is documented as `ok` or `1` and assumed to fit 255; the answer of the Slack ([`chat.postMessage`](https://docs.slack.dev/reference/methods/chat.postMessage)) and Mattermost ([create a post](https://api.mattermost.com/#tag/posts/operation/CreatePost)) APIs echoes the message as JSON and documents no maximum, so it is bounded by 1024 characters (an assumption for the metadata) plus 6 times the characters of the JSON request body the connector sends (the body is what the echo repeats, including the text twice in Slack, as the fallback `text` and in the blocks, and a character takes at most 6 characters in a JSON string, as a `\uXXXX` escape); the answer of a generic webhook is whatever your relay returns and has no known bound. If that exceeds `string-variable-limit` and the engine has no JSON serializer, the post is refused before any request. The 1024 for the structure is an assumption, not a documented maximum. So without Spin, webhooks of Slack, Teams and Mattermost work with the default limit (unless a `default-channel` is longer than the limit), and a generic webhook is always refused. For the Slack and Mattermost APIs the consequence is plain: with the default limit 2000 and no Spin JSON, a post whose rendered request body is longer than 162 characters (1024 + 6 x 162 = 1996) is refused before the call, which is a short message (the Slack body carries the text twice and adds the block structure); anything longer needs Spin (or a higher limit, at most 4000 on databases other than Oracle).

### Rendering per provider

| Provider | Rendering | Threads | Notes |
|---|---|---|---|
| `slack-api` | Block Kit: header, mentions, text, field sections (10 per block), link buttons (25 per block); with severity/colour the blocks sit in an attachment (colour bar) | `thread_ts`, `reply_broadcast` | Markdown is translated to mrkdwn (bold, links, strike, headings, bullets). Mentions: `U012ABC` becomes `<@U012ABC>`, `S012ABC` a user group, `here`/`channel`/`everyone` special mentions. Slack answers `ok:false` with HTTP 200: that is a failure. |
| `slack-webhook` | same payload, no token | no | Returns no message id. `channel` only works on legacy webhooks. |
| `teams-webhook` | Adaptive Card 1.4 in a `message` envelope: title, mentions, text, FactSet, `Action.OpenUrl` | no | Severity colours the title. Mentions by e-mail (`alice@example.com` or `Alice <alice@example.com>`). The Workflows webhook answers 202 before the flow ran; flow errors are not visible. TextBlocks always interpret a Markdown subset. |
| `mattermost-webhook` | one attachment (title, colour, text, fields, links as Markdown); mentions stay in the message text | no | Mattermost always renders Markdown. |
| `mattermost-api` | `POST /api/v4/posts` with `props.attachments` | `root_id` | `threadId` is the root post id. |
| `generic-webhook` | `{channel,title,text,format,severity,color,threadId,mentions,fields:[{title,value}],links:[{label,url}]}`, only the parts set | passed through | Optional bearer `token` and `headers`. |

A part a provider cannot express fails the call instead of being dropped (a thread on a webhook, a channel on Teams). Provider limits (Slack 3000 characters per section, 150 per header) are not worked around; the provider's rejection is the error.

### Failures and rate limits

Every failure throws and reaches the engine (the job fails, retries, creates an incident): `ChatSendException` (HTTP 4xx/5xx or Slack `ok:false`, with `getHttpStatus()` and `getProviderError()`), `ChatRateLimitedException`, `ChatException` (configuration, parameters, transport). HTTP 429 is retried `max-retries` times, waiting for `Retry-After` (seconds or HTTP date; Mattermost `X-RateLimit-Reset`; else `retry-delay`); a longer wait than `max-retry-wait` fails at once. Nothing else is retried, because a repeated post would duplicate the message. The waiting blocks the job executor thread. Messages never contain tokens or webhook URLs (only the channel name, provider and the provider's own error text, with configured secrets masked).

## Configuration

Spring Boot prefix `operaton.extensions.connector.chat.`; on a plain engine the same names are the setters of `ChatConnectorPlugin` (`channels`, `defaultConfig`, `stringVariableLimit`) and `ChatChannelConfig`.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switches the auto-configuration off. |
| `default-config` | | Channel configuration used when a call names none; optional with exactly one channel. |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable, 1 to 4000 (see [Long texts](#long-texts-and-the-string-variable-limit)). 2000 is the text column on Oracle; on the other databases you may raise it to 4000. A longer text is stored as a JSON object value (Spin JSON needed). A value outside 1 to 4000 stops the application at startup, since no supported database stores more. With a registry you build yourself: the `ChatChannelRegistry` constructor. |
| `channels.<name>.provider` | required | `slack-webhook`, `slack-api`, `teams-webhook`, `mattermost-webhook`, `mattermost-api`, `generic-webhook`. |
| `channels.<name>.webhook-url` | | Webhook providers: the complete URL (a secret). |
| `channels.<name>.token` | | API providers (required): bot or access token; `generic-webhook`: optional bearer token. A secret. |
| `channels.<name>.base-url` | `https://slack.com` for `slack-api` | Server URL; required for `mattermost-api`. |
| `channels.<name>.allow-insecure-http` | `false` | Allows an `http://` `webhook-url` or `base-url` for a host that is not a loopback address, and logs a warning at startup. Without it, plain http is accepted for `localhost`, `127.x.x.x`, `::1` and `0:0:0:0:0:0:0:1` only, so the webhook secret, the token and the messages do not travel in clear text. Only `http` and `https` are accepted either way. Upgrading from earlier versions: a plain `http://` URL to a non-loopback host (for example a Docker service name such as `http://minio:9000`) is now refused at startup; set `allow-insecure-http=true` for it, or use `https`. |
| `channels.<name>.default-channel` | | Room used when a call names none (not for Teams). |
| `channels.<name>.team` | | Mattermost team name: lets calls name channels by URL name (looked up once, cached). |
| `channels.<name>.username`, `icon-emoji`, `icon-url` | | Sender appearance (Slack, Mattermost webhook). |
| `channels.<name>.headers` | | `generic-webhook`: extra request headers (secrets). |
| `channels.<name>.connect-timeout` | `PT10S` | Connect timeout. |
| `channels.<name>.request-timeout` | `PT30S` | Timeout per request, covering the whole exchange: the response headers and the complete body (a server that stalls the body fails the call when it expires). |
| `channels.<name>.max-retries` | `3` | Retries on HTTP 429 (0 to 10). |
| `channels.<name>.max-retry-wait` | `PT30S` | Longest `Retry-After` that is waited for. |
| `channels.<name>.retry-delay` | `PT1S` | Wait after a 429 without `Retry-After`. |
| `channels.<name>.max-call-duration` | `PT4M` | The longest one call may take across all attempts, including the waits between them: no retry starts when it could not finish inside it (the wait plus one `request-timeout` must still fit). At least `request-timeout`, otherwise the engine refuses to start; at most `PT1H`. The default is above the worst case of the default retry settings (210 s), so it does not shorten a call that ran before this setting existed. |

Configuration is validated at startup; an unused or contradictory setting (a token on a webhook, `team` on Slack, a Teams `default-channel`) stops the start. Keep secrets in the environment or a secret store, for example `token: ${SLACK_BOT_TOKEN:}`.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): an approval that becomes overdue is announced in Slack and Mattermost; when it is handled, the reply goes into the same threads. From `connectors/chat`, `docker compose -f example/compose.yaml up -d --wait` starts PostgreSQL, Mattermost and a WireMock standing in for Slack; `./mvnw verify` runs the process against WireMock-backed Slack, Teams and Mattermost, and against a real Mattermost server.

## Development

Ported code: `delegate/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository (this copy is taken from the notion connector), see `NOTICE` and `origin.yml`.

```bash
cd connectors/chat   # the extension's root, with its own Maven Wrapper
./mvnw -B verify     # whole extension including the example (Docker needed)
./mvnw -B -pl chat-connector -am verify -Doperaton.version=2.1.6
```

Design notes and best-guess decisions:

- Only `java.net.http`; the JSON reader/writer is a small internal class (no JSON library). Rendering is deterministic (fixed key order), and the tests assert the posted JSON exactly against WireMock stubs of the Slack, Teams and Mattermost endpoints.
- One connector (`chat-send`) for all providers; the provider is a property of the named channel configuration, not of the call, so a process can switch from Slack to Mattermost by configuration. The call parameter `config` selects the configuration; `channel` is the room.
- Secrets and endpoints are configuration only; call parameters with such names fail. Unknown connector parameters fail (typos); the delegate reads only the parameters it knows from the local variables.
- Only HTTP 429 is retried; other failures are not, to avoid duplicate messages.
- Webhooks cannot thread (no message id to thread under); this fails loudly. Slack webhook `channel` is passed through but modern Slack apps ignore it.
- Teams: Adaptive Card version 1.4; custom hex colours are rejected, severity only.
- Plain text on Mattermost and Teams is sent as is (both render Markdown); only Slack has a real plain mode.
- Slack's single-asterisk Markdown italics are not translated (Slack shows bold).
- Mattermost `latest` images are amd64 only: the example IT against a real server runs emulated on Apple silicon (about two minutes) and natively on CI.
- Verified against WireMock stubs written from the providers' public API documentation, and for Mattermost additionally against a real `mattermost-team-edition` server; Slack and Teams were not exercised against the real services.
- Ideas for the feature scope come from the n8n Slack, Teams and Mattermost nodes; no code was copied from them; the only ported code is `delegate/LongText.java` (see above).
