# PagerDuty connector

Triggers, acknowledges and resolves PagerDuty incidents and sends change events from BPMN processes through the PagerDuty Events API v2.

## When to use

Use this connector when a process must page a human or report a change to PagerDuty:

- **trigger** opens (or re-opens) an incident from a failed deployment, a monitoring event or any process step that needs an on-call engineer.
- **acknowledge** and **resolve** update the same incident by its dedup key, for example when the first responder claims a user task and when the post-mortem is done.
- **change** reports a deployment or configuration change without opening an incident.

The dedup key is what ties the events of one incident together. `trigger` defaults it to the process instance id, so a later `acknowledge` or `resolve` in the same instance addresses the same incident with `<operaton:inputParameter name="dedupKey">${execution.processInstanceId}</operaton:inputParameter>`. When the incident belongs to something with its own id (a deployment, an order), pass that id as `dedupKey` to every event instead, as the examples below do.

When not to use it:

- For PagerDuty REST API work (services, schedules, users, incident queries), not event reporting, use an HTTP connector against the PagerDuty REST API; this connector only speaks the Events API v2.
- For plain e-mail or chat notifications use the mail or chat connectors.

**Effects on PagerDuty are not part of the engine's transaction.** The call happens inside the job, but PagerDuty keeps the event even if the transaction is rolled back afterwards; a job retry can send the event again. PagerDuty deduplicates events with the same dedup key (a repeated `trigger` updates the incident, `acknowledge`/`resolve` are idempotent), so always keep the dedup key stable per incident to make the step safe to retry. **`change` events have no dedup key**: a job retry after a rolled-back transaction sends a second change event, which PagerDuty shows twice on the service's change timeline. Use `change` where a duplicate entry is harmless.

## Installation

Maven (embedded engine):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.pagerduty</groupId>
  <artifactId>pagerduty-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

The connector id `pagerduty` needs the Operaton Connect plugin in the engine (`operaton-engine-plugin-connect`); the delegate works without it. Both need the `PagerDutyPlugin` with its configuration.

**Plain engine**: register the plugin in code (or as a bean in a Spring XML engine configuration, `operaton.cfg.xml`):

```java
PagerDutyConfig config = new PagerDutyConfig();
config.setRoutingKey(System.getenv("PAGERDUTY_ROUTING_KEY"));
PagerDutyPlugin plugin = new PagerDutyPlugin();
plugin.setConfig(config);
processEngineConfiguration.getProcessEnginePlugins().add(plugin);
```

**Spring Boot**: the starter registers the plugin, the registry and the delegate bean `pagerDutyDelegate` from the properties under [Configuration](#configuration). A missing or invalid configuration stops the application at startup.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.pagerduty</groupId>
  <artifactId>pagerduty-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      pagerduty:
        routing-key: ${PAGERDUTY_ROUTING_KEY:}
```

**Shared engine / distribution**: put `pagerduty-connector-VERSION.jar` into the engine's `lib/` folder and register the plugin in `bpm-platform.xml`. Plugin `<properties>` there are plain values and cannot describe a `PagerDutyConfig`, so register a small subclass of `PagerDutyPlugin` whose constructor sets the configuration, reading the routing key from the environment:

```java
public class EnvPagerDutyPlugin extends PagerDutyPlugin {
    public EnvPagerDutyPlugin() {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey(System.getenv("PAGERDUTY_ROUTING_KEY"));
        setConfig(config);
    }
}
```

```xml
<plugin>
  <class>com.example.EnvPagerDutyPlugin</class>
</plugin>
```

## Usage

The connector id is `pagerduty`. Every call takes `operation`:

| Operation | What it does | Required parameters |
|---|---|---|
| `trigger` | Opens or updates an incident | `summary`, `source`, `severity` |
| `acknowledge` | Acknowledges the incident with the dedup key | `dedupKey` |
| `resolve` | Resolves the incident with the dedup key | `dedupKey` |
| `change` | Sends a change event (no incident) | `summary`, `source` |

Trigger an incident from a service task:

```xml
<bpmn:serviceTask id="page-engineer" name="Page on-call engineer">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">trigger</operaton:inputParameter>
        <operaton:inputParameter name="summary">${summary}</operaton:inputParameter>
        <operaton:inputParameter name="source">operaton-deployment</operaton:inputParameter>
        <operaton:inputParameter name="severity">critical</operaton:inputParameter>
        <operaton:inputParameter name="dedupKey">${deploymentId}</operaton:inputParameter>
        <operaton:inputParameter name="customDetails"><operaton:map><operaton:entry key="deploymentId">${deploymentId}</operaton:entry></operaton:map></operaton:inputParameter>
        <operaton:outputParameter name="pageStatus">${status}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>pagerduty</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Resolve the same incident later, here with the `JavaDelegate` `PagerDutyDelegate`, which takes the same parameters as input parameters of the service task and writes the response as variables prefixed with `resultPrefix` (default `pagerDuty`). With the starter use the bean (`operaton:delegateExpression="${pagerDutyDelegate}"`); without Spring instantiate it by class name (`operaton:class="io.github.kthoms.operaton.connector.pagerduty.delegate.PagerDutyDelegate"`), which finds the configuration through the engine's `PagerDutyPlugin`:

```xml
<bpmn:serviceTask id="resolve-incident" name="Resolve the incident" operaton:delegateExpression="${pagerDutyDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="operation">resolve</operaton:inputParameter>
      <operaton:inputParameter name="dedupKey">${deploymentId}</operaton:inputParameter>
      <operaton:inputParameter name="resultPrefix">resolve</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The delegate then sets `resolveStatus`, `resolveMessage` and `resolveDedupKey`.

### Parameters

| Parameter | Type | Operations | Meaning |
|---|---|---|---|
| `operation` | text | all | `trigger`, `acknowledge`, `resolve` or `change`; required |
| `summary` | text | `trigger`, `change` | A short description of the incident or change; required |
| `source` | text | `trigger`, `change` | The origin of the event, for example the system or host; required |
| `severity` | text | `trigger` | `critical`, `error`, `warning` or `info`; required |
| `dedupKey` | text | `trigger`, `acknowledge`, `resolve` | The key that identifies one incident across events; `trigger` defaults it to the process instance id |
| `customDetails` | map or JSON object text | `trigger`, `change` | Free-form details, sent as `custom_details` |
| `component` | text | `trigger` | The component the incident belongs to |
| `group` | text | `trigger` | The logical grouping of the component |
| `class` | text | `trigger` | The class of the incident, for example `deployment` |
| `resultPrefix` | text | delegate only | The prefix of the result variables; default `pagerDuty` |

The connector is strict: a parameter the operation does not know fails the task. The delegate reads only the parameters above from the task's local variables and ignores every other local variable (a multi-instance `loopCounter`, an unrelated input mapping). A parameter or local variable named like a credential or an endpoint (`routingKey`, `integrationKey`, `token`, `apiKey`, `secret`, `password`, `url`, `baseUrl`, `headers`, `authorization`, in any case) fails the task in both: the routing key and the endpoint are configuration, never call input.

### Response parameters

| Name | Meaning |
|---|---|
| `status` | PagerDuty's answer status, `success` when accepted |
| `message` | PagerDuty's answer message |
| `dedupKey` | The dedup key PagerDuty echoes for the event |

### HTTP status handling

| Status | Handled as |
|---|---|
| 202 | Success: the event was accepted. A 202 whose answer cannot be read (empty, not JSON, larger than 64 KiB) is still success, logged as a warning, with `status` = `success`, the dedup key that was sent and no `message`: failing the job would send the accepted event again on the retry |
| 400 (and other 4xx) | Non-retryable failure: `PagerDutyApiException` with `PagerDutyErrorKind.NON_RETRYABLE`; the request is wrong |
| 429 | Retryable: retried in the call up to `max-retries`, waiting `Retry-After` (seconds or an HTTP date) or, without it, `retry-delay` doubling per retry; then `PagerDutyApiException` with `PagerDutyErrorKind.RETRYABLE` |
| 5xx | Retryable like 429 |
| other (200, 3xx, ...) | Non-retryable failure; redirects are never followed |
| no answer (connection refused or reset, request timeout) | `PagerDutyException` without an error kind, not retried in the call; the job retry repeats it |

A wait longer than `max-retry-wait` fails the call at once instead of blocking the job executor thread, and so does a wait that would end after `max-call-duration`; each request's timeout is cut to what is left of `max-call-duration`. The call runs inside the engine transaction, so the whole operation must stay below the job lock time (5 minutes by default).

Every failure is an exception: on a job (asynchronous continuation) it fails the job and, when the retries are used up, creates an incident whose message has the operation and the HTTP status; on a synchronous call it rolls back the transaction to the caller. The message has PagerDuty's `message` and `errors` texts, with control characters replaced and cut to 200 characters. The engine does not read `PagerDutyErrorKind`: a 400 is retried by the job retry like any other failure, so give the task a short `operaton:failedJobRetryTimeCycle`, or catch `PagerDutyApiException` in your own delegate and check `getErrorKind()`. Error answers larger than 64 KiB fail without being read. Error messages and logs never contain the routing key.

### String variable limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on other databases. The delegate stores a result text longer than `string-variable-limit` (default 2000, 1 to 4000) as an object value in the JSON data format, which reads back as the same string; that needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine and fails with a message naming the setting when it is missing. PagerDuty's answers are short (`status`, `message` and a `dedup_key` of at most 255 characters; the delegate assumes at most 512 characters per text). With a limit below 512 on an engine without Spin JSON the delegate refuses the operation before the call, because a failure to store the result after PagerDuty accepted the event would make every job retry send it again.

## Configuration

Properties of `operaton.extensions.connector.pagerduty.*` (Spring Boot starter). `PagerDutyConfig`, set on `PagerDutyPlugin` with `setConfig`, has the same settings as camel-case setters (`setRoutingKey`, `setMaxRetryWait`, ...).

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switches the auto-configuration off (starter only). |
| `routing-key` | required | The integration (routing) key of the PagerDuty service; printable ASCII. A secret: never logged, never part of a message or `toString()`. |
| `base-url` | `https://events.pagerduty.com` | The Events API base URL; https only, plain http for `localhost`, `127.0.0.1` and `[::1]` (tests, stubs). No user info or query. Redirects are never followed. |
| `connect-timeout` | `10s` | The TCP connect timeout; positive. |
| `request-timeout` | `20s` | The timeout of one HTTP exchange; positive, at most `max-call-duration`. |
| `max-retries` | `2` | How often a 429 or 5xx answer is retried in the call; 0 to 10. |
| `retry-delay` | `500ms` | The first wait before a retry when PagerDuty sends no `Retry-After`, doubling per retry; positive. |
| `max-retry-wait` | `60s` | The longest single wait before a retry; a longer `Retry-After` fails the call at once. Positive. |
| `max-call-duration` | `240s` | The longest one operation may take, retries and waits included; positive and at least `request-timeout`. Keep it below the engine's job lock time (5 minutes by default; not checked by the connector). |
| `string-variable-limit` | `2000` | Longest text the delegate stores as a string variable; 1 to 4000. Below 512 the delegate needs Spin JSON in the engine (see "String variable limit"). |

Durations accept `PT20S` and `20s` in the starter. An invalid configuration (missing routing key, a malformed URL, a value outside its bounds) fails engine startup, or the Spring application start, with a message naming the property.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against the PagerDuty Events API v2 contract with a WireMock stub; no PagerDuty account is needed.

## Example

[`example/`](example/): a deployment-incident process that pages the on-call engineer, waits for the investigation task and resolves the incident, with the Spring Boot starter, PostgreSQL and WireMock playing the PagerDuty Events API, so it runs offline.

## Development

```bash
cd connectors/pagerduty   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl pagerduty-connector -am verify -Doperaton.version=2.1.6   # another Operaton version
```

Docker is needed for the example (PostgreSQL and WireMock via Testcontainers). The tests of the artifact use a real embedded engine (H2) and WireMock with the request and answer shapes of the Events API v2 documentation (`202` with `status`, `message` and `dedup_key`, `400` with `errors`, `429` with `Retry-After`).

### Design notes and best-guess decisions

- **Spring Boot starter** with the property prefix `operaton.extensions.connector.pagerduty`, as every other connector of this repository has, so Spring users configure it like its siblings.
- **One routing key per engine, no named connections**: the Events API uses one routing key per PagerDuty service, and issue #258 asks for one. An engine pages exactly one service; paging several services from one engine needs named connections (as the Notion and HubSpot connectors have), which this version does not offer.
- **Dedup key default**: `trigger` defaults `dedupKey` to the process instance id (from the current execution); `acknowledge` and `resolve` require it because a process may resolve an incident opened elsewhere.
- **Retries**: 429 and 5xx are retried in-process (bounded by `maxRetries`), then reported as retryable; 400 and other 4xx are not retried. PagerDuty's documentation says to retry 429 and 5xx and not 400.
- **Bounded waits**: `Retry-After` is honoured only up to `max-retry-wait`, and the whole call is bounded by `max-call-duration`, because the call holds the job executor thread and the engine transaction (as the Notion connector).
- **Sent in the transaction, not after commit**: the event is sent while the job runs, so a failed call fails the job and the process does not move on without a page. The messaging connectors that publish after commit (`cloudevents`, `gcp-pubsub`) do so to never publish for a rolled-back step; for PagerDuty a missed page is worse than a repeated one, which the dedup key absorbs (except for `change`, see "When to use").
- **No BPMN error mapping**: every failure is an exception and the job retry handles it; issue #258 asks for none. `PagerDutyErrorKind` is there for callers that catch the exception.
- **WireMock instead of Testcontainers**: PagerDuty is a hosted vendor API with no container; the stub answers in the shapes of the Events API v2 documentation.

Sources and attribution: written from scratch against the public PagerDuty Events API v2 reference (https://developer.pagerduty.com/api-reference/368ae3d938c9e-send-an-event-to-pager-duty). `delegate/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM and Notion connectors of this repository, see `NOTICE` and `origin.yml`. `Params` and `Sleeper` are copied from the Notion connector of this repository (their headers say so); `Json` is written for this connector in the style of the Notion and HubSpot readers.
