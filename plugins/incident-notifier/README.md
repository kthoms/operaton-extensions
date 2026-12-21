# Incident Notifier Plugin

Notifies operators about Operaton incidents by mail, generic webhook, Slack and Microsoft Teams, with per-process-definition throttling.

## When to use

Use it when nobody watches Cockpit but incidents (failed jobs, failed external tasks) must reach a person or a channel quickly: a mail to the team inbox, a Slack or Teams message, or a JSON POST into your alerting system.

- Incidents are announced only after their transaction committed; a failing notification never affects the engine, it is logged with context and counted.
- A throttle window per process definition turns an incident storm into one digest.
- Not a monitoring system: there is no acknowledgement, retry queue or persistence. Pending digests are lost if the JVM dies. For metrics use a Micrometer/Prometheus plugin and alert on the incident count.

### Concepts

| Term | Meaning |
|---|---|
| Observed types | Incident types whose handler is decorated (default `failedJob`, `failedExternalTask`). The original handler keeps creating and resolving incidents. |
| Digest | The incidents of one process definition collected in one throttle window. |
| Throttle | Leading plus trailing edge: the first incident of a quiet period is sent at once, those arriving in the next `throttleMillis` are sent as one digest when the window ends. `0` sends every incident on its own. |
| Channel | Destination: `email`, `webhook`, `slack`, `teams`, or your own `NotificationChannel`. |

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.incident-notifier</groupId>
  <artifactId>incident-notifier-plugin</artifactId>
  <version>0.2.0</version>
</dependency>
```

Register the plugin (the engine converts a plugin property of `bpm-platform.xml` to `int`, `long`, `float` or `boolean` where the setter has that type and otherwise passes the text on, so every setting works there; the header map has the text property `webhookHeadersLines`; property texts are read as written, not trimmed, and `${name}` is resolved against the JVM's system properties, an undefined name becoming the empty string, as checked in the engine sources of 2.0, 2.1 and 2.2):

```xml
<plugin>
  <class>io.github.kthoms.operaton.plugin.incidentnotifier.IncidentNotifierPlugin</class>
  <properties>
    <property name="mailHost">smtp.example.org</property>
    <property name="mailFrom">operaton@example.org</property>
    <property name="mailTo">ops@example.org</property>
    <property name="throttleMillis">60000</property>
  </properties>
</plugin>
```

Or in Java: `configuration.getProcessEnginePlugins().add(plugin)`; call `plugin.close()` after the engine is closed so buffered digests are flushed and the threads stop.

Spring Boot (the Operaton starter picks up the plugin bean):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.incident-notifier</groupId>
  <artifactId>incident-notifier-plugin-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

Shared engine / distribution: put the plugin jar and `angus-mail` (with `jakarta.mail-api`, `angus-activation`) into the engine's `lib/` and add the `<plugin>` entry above to `bpm-platform.xml`.

## Usage

Configure at least one channel; an engine with no channel, or an invalid value, refuses to start.

```yaml
operaton:
  extensions:
    plugin:
      incident-notifier:
        throttle: PT1M
        cockpit-base-url: https://operaton.example.org/operaton
        email: { host: smtp.example.org, from: operaton@example.org, to: ops@example.org }
        slack: { url: https://hooks.slack.com/services/... }
```

Per process instance the mail recipients can be set with the variables `incidentNotificationReceiver` and `incidentNotificationCc` (names configurable); otherwise `to` is used. Incidents of one digest with different recipients are mailed separately.

### Templates

Placeholders start with `@`; substituted values are never re-interpreted; an unknown placeholder fails the start.

| Template | Placeholders |
|---|---|
| `subject` | `@COUNT`, `@PROCESS_DEFINITION_KEY`, `@PROCESS_DEFINITION_NAME` |
| `bodyTemplate` | the subject ones and `@INCIDENTS` |
| `incidentTemplate` | `@INCIDENT_ID`, `@INCIDENT_TYPE`, `@MESSAGE`, `@ACTIVITY`, `@PROCESS_DEFINITION_ID`, `@PROCESS_DEFINITION_KEY`, `@PROCESS_DEFINITION_NAME`, `@PROCESS_INSTANCE_ID`, `@BUSINESS_KEY`, `@TENANT_ID`, `@TIME`, `@URL` |

`@URL` is `<cockpitBaseUrl>/app/cockpit/default/#/process-instance/<id>` (empty without a base URL).

### Payloads

- Generic webhook: JSON `{"event":"operaton.incident.digest","processDefinitionKey","count","suppressed","subject","text","incidents":[{id,type,message,activityId,processDefinitionId,processDefinitionKey,processDefinitionName,processInstanceId,executionId,businessKey,tenantId,timestamp,cockpitUrl}]}`.
- Slack: `{"text": "*subject*\n..."}` (mrkdwn, `& < >` escaped).
- Teams: `{"type":"message","attachments":[Adaptive Card]}` as accepted by Teams Workflows webhooks.

### Statistics and custom channels

`plugin.getStatistics()` returns counters (observed, collection failures, dropped, per channel digests/incidents sent and failed). `plugin.addChannel(NotificationChannel)` adds your own destination before the engine is built.

## Configuration

Plugin property (Java / `bpm-platform.xml`) and Spring Boot property (prefix `operaton.extensions.plugin.incident-notifier.`):

| Plugin property | Spring Boot property | Default | Meaning |
|---|---|---|---|
| | `enabled` | `true` | Register the plugin. |
| `incidentTypes` | `incident-types` | `failedJob,failedExternalTask` | Incident types to observe. |
| `throttleMillis` | `throttle` (Duration) | 60 s | Window per process definition, `0` = no throttling. |
| `cockpitBaseUrl` | `cockpit-base-url` | empty | Base URL of the web apps, for links. |
| `maxIncidentsPerMessage` | `max-incidents-per-message` | `20` | Incidents rendered per message, rest summarised. |
| `maxBufferedIncidents` | `max-buffered-incidents` | `500` | Buffer per process definition and window; oldest dropped (counted). |
| `senderThreads` | `sender-threads` | `2` | Delivery threads (queue of 1000 digests, then dropped and counted). |
| `timeZone` | `time-zone` | system | Zone for rendered times. |
| `recipientVariable` / `ccVariable` | `recipient-variable` / `cc-variable` | `incidentNotificationReceiver` / `incidentNotificationCc` | Process variables with mail recipients. |
| `subject` | `template.subject` | `[Operaton] @COUNT incident(s) in process @PROCESS_DEFINITION_KEY` | Subject / title. |
| `bodyTemplate` | `template.body` | see source | Body template. |
| `incidentTemplate` | `template.incident` | see source | One incident. |
| `mailHost` | `email.host` | none | SMTP host; enables the email channel. |
| `mailPort` | `email.port` | `587` | SMTP port. |
| `mailUsername` / `mailPassword` | `email.username` / `email.password` | none | SMTP auth (only when a username is set). |
| `mailFrom` | `email.from` | none | Sender (required with a host). |
| `mailTo` / `mailCc` | `email.to` / `email.cc` | none / none | Default recipients (`to` required with a host). |
| `mailStartTls` | `email.starttls` | `true` | STARTTLS when offered. |
| `mailStartTlsRequired` | `email.starttls-required` | `false` | Fail when STARTTLS is not offered. |
| `mailSsl` | `email.ssl` | `false` | Implicit TLS (SMTPS). |
| `mailTimeoutMillis` | `email.timeout` | 10 s | Connect/read/write timeout. |
| `webhookUrl` | `webhook.url` | none | Generic webhook; enables the channel. |
| `allowInsecureHttp` | `allow-insecure-http` | `false` | Allows `http://` webhook URLs (`webhookUrl`, `slackWebhookUrl`, `teamsWebhookUrl`) for hosts that are not loopback addresses, and logs a warning at startup. Without it, plain http is accepted for `localhost`, `127.x.x.x`, `::1` and `0:0:0:0:0:0:0:1` only, so the incident details and webhook secrets do not travel in clear text. Only `http` and `https` are accepted either way. Upgrading from earlier versions: a plain `http://` URL to a non-loopback host (for example a Docker service name such as `http://minio:9000`) is now refused at startup; set `allow-insecure-http=true` for it, or use `https`. |
| `webhookHeaders` (Map; `webhookHeadersLines` in `bpm-platform.xml`: one `Name=value` per line, blank and `#` lines ignored) | `webhook.headers.<name>` | none | Extra headers, e.g. `Authorization`. |
| `webhookTimeoutMillis` | `webhook.timeout` | 10 s | Timeout of all webhook channels, covering the whole exchange: the response headers and the complete body (Spring Boot: `webhook.timeout`). |
| `slackWebhookUrl` | `slack.url` | none | Slack incoming webhook. |
| `teamsWebhookUrl` | `teams.url` | none | Teams webhook. |

Webhook answers are read size-bounded: at most 64 KiB (`HttpJsonPoster.MAX_ANSWER_BYTES`, a constant, not a property). The status decides first: a 2xx answer is a delivered notification whatever its size (a warning is logged when it is over the cap); a non-2xx answer over the cap, announced by `Content-Length` or read, fails the post with the status and the cap in the message and without quoting the body; an error answer within the cap is quoted up to 200 characters.

Secrets (SMTP password, webhook URLs and headers) are never logged; failures log the scheme, host and port only.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.2 | yes |
| 2.1 | yes |
| 2.0 | yes |

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of the plugin | pre-approved: no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | parameter of the lifecycle hooks, where the plugin reads the registered incident handlers and installs its decorating handlers | pre-approved: no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.incident.IncidentHandler` | the handler SPI: `IncidentNotifyingHandler` decorates each registered handler, keeping its behaviour and adding the notification | none found: incident handlers are registered on the impl configuration only; the public `HistoricIncidentQuery` reads after the fact | no (grandfathered) |
| `org.operaton.bpm.engine.impl.incident.IncidentContext` | parameter of the decorated callbacks (`handleIncident`, `resolveIncident`, `deleteIncident`), read for the incident's execution and definition | none: the handler SPI is typed on it | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cfg.TransactionState` | `COMMITTED`: the notification is sent once the incident change is committed | none found: transaction listeners are impl-only | no (grandfathered) |
| `org.operaton.bpm.engine.impl.context.Context` | reads the current command context and engine configuration inside the handler | none found: `ProcessEngineContext` manages the context lifecycle only | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity`, `org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity` | the execution and definition the notification payload names | partial: public `RuntimeService` and `RepositoryService` queries could return them; the handler reads them in the failing command's transaction | no (grandfathered) |

## Example

[`example/`](example/): a payment process whose "Charge payment" service task fails for large amounts; the resulting incident is mailed to a Mailpit inbox and posted to a webhook. From the extension's root: `cd plugins/incident-notifier`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify` (see its README).

## Development

```bash
cd plugins/incident-notifier   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl incident-notifier-plugin -am verify -Doperaton.version=2.1.6
```

Tests: unit tests (renderer, JSON, dispatcher, configuration validation), embedded-engine tests with `ProcessEngineExtension` and H2 (failed job and external task incidents, rollback, failing channel), GreenMail for SMTP, a JDK `HttpServer` for the webhooks; the example runs the full scenario with PostgreSQL and Mailpit via Testcontainers.

### Design notes and decisions

- The handlers are decorated in `postInit` (after the engine built its handler map), so default, composite and user-registered handlers keep their behaviour.
- Notification data is collected inside the command (no engine access later) and handed over in a `COMMITTED` transaction listener. The engine fires `COMMITTED` *before* it closes the command's database connection, so the listener only queues the incident for the notifier's own threads (the design of the [cloudevents connector](../../connectors/cloudevents/README.md)); mail, webhook and chat calls never run on the committing thread or hold a pooled connection, however slow or down the destination is. Collecting and the hand-over are the only places that catch and count exceptions inside the engine: a failure is logged at `ERROR` with the incident id and counted as dropped (`incidentsDropped`), and deliberately not rethrown, because an exception from a `COMMITTED` listener cannot undo the commit and would make the engine skip the remaining `COMMITTED` listeners of the command (other plugins' after-commit work). There is no throwing failure mode. Delivery runs on daemon threads.
- Throttle key is the process definition key (all versions together). Windows, buffers and the sender queue are bounded; overflow is counted as dropped and mentioned in the digest.
- The engine has no shutdown hook for plugins: close the plugin (the starter registers it as a bean `close()`), otherwise the daemon threads end with the JVM and buffered digests are lost.
- On `close()` the notifier delivers what is buffered and waits up to 10 seconds for running and queued deliveries. Digests still undelivered after that are abandoned loudly: an `ERROR` line per digest with its process definition and incident ids (never the message text), counted in `incidentsDropped`; an interrupted running delivery is counted as a failed digest of its channel.
- JSON is written by a small internal writer so the artifact has no JSON library dependency (the starter works with Jackson 2 and 3 alike).
- Guesses: Teams uses the Adaptive Card message format of Workflows webhooks (the retired Office 365 connector cards are not produced); mail is plain text; default STARTTLS is opportunistic, set `mailStartTlsRequired` to enforce it; webhook headers are set from `bpm-platform.xml` with `webhookHeadersLines`.
- Known limitations: no retry of failed deliveries, no persistence of pending digests, one plugin instance per engine, the starter is built against the parent's Spring Boot version and only the artifact module is verified on each Operaton minor.

### Sources and attribution

Port and generalisation of [camunda-community-hub/email-incident-notification-plugin](https://github.com/camunda-community-hub/email-incident-notification-plugin) (Apache-2.0, Copyright 2020 J-IT IT-Dienstleistungs GesmbH): the idea of decorating the incident handlers, the placeholder syntax, per-instance recipient variables and the mail grouping. Ported files keep the original header with a "Ported from" line; see [NOTICE](NOTICE). New compared to the source: asynchronous delivery after commit, per-definition throttling, webhook/Slack/Teams channels, Spring Boot starter, Operaton/Jakarta APIs.
