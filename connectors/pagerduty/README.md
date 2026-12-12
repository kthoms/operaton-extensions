# PagerDuty connector

Triggers, acknowledges and resolves PagerDuty incidents and sends change events from BPMN processes through the PagerDuty Events API v2.

## When to use

Use this connector when a process must page a human or report a change to PagerDuty:

- **trigger** opens (or re-opens) an incident from a failed deployment, a monitoring event or any process step that needs an on-call engineer.
- **acknowledge** and **resolve** update the same incident by its dedup key, for example when the first responder claims a user task and when the post-mortem is done.
- **change** reports a deployment or configuration change without opening an incident.

The dedup key is what ties the events of one incident together: `trigger` defaults it to the process instance id, so a later `acknowledge`/`resolve` in the same instance addresses the same incident when it sends that id as `dedupKey` (the process instance id is available in the process as a variable only if the model sets it; pass the same value explicitly to be sure).

When not to use it:

- For PagerDuty REST API work (services, schedules, users, incident queries), not event reporting, use an HTTP connector against the PagerDuty REST API; this connector only speaks the Events API v2.
- For plain e-mail or chat notifications use the mail or chat connectors.

**Effects on PagerDuty are not part of the engine's transaction.** The call happens inside the job, but PagerDuty keeps the event even if the transaction is rolled back afterwards; a job retry can send the event again. PagerDuty deduplicates events with the same dedup key (a repeated `trigger` updates the incident, `acknowledge`/`resolve` are idempotent), so always keep the dedup key stable per incident to make the step safe to retry.

## Installation

Maven:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.pagerduty</groupId>
  <artifactId>pagerduty-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

The connector needs the Operaton Connect plugin on the engine (`operaton-engine-plugin-connect`) and the `PagerDutyPlugin` with its configuration. There is no Spring Boot starter: register the plugin as a bean.

Plain engine:

```java
PagerDutyConfig config = new PagerDutyConfig();
config.setRoutingKey(System.getenv("PAGERDUTY_ROUTING_KEY"));
PagerDutyPlugin plugin = new PagerDutyPlugin();
plugin.setConfig(config);
processEngineConfiguration.getProcessEnginePlugins().add(plugin);
```

Spring Boot:

```java
@Bean
PagerDutyPlugin pagerDutyPlugin(@Value("${pagerduty.routing-key}") String routingKey) {
    PagerDutyConfig config = new PagerDutyConfig();
    config.setRoutingKey(routingKey);
    PagerDutyPlugin plugin = new PagerDutyPlugin();
    plugin.setConfig(config);
    return plugin;
}
```

Shared engine: put the jar into the engine's `lib/` folder and register the plugin in `bpm-platform.xml`:

```xml
<plugin>
  <class>io.github.kthoms.operaton.connector.pagerduty.PagerDutyPlugin</class>
  <properties>
    <property name="config">
      <bean class="io.github.kthoms.operaton.connector.pagerduty.PagerDutyConfig">
        <property name="routingKey" value="${PAGERDUTY_ROUTING_KEY}" />
      </bean>
    </property>
  </properties>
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
        <operaton:inputParameter name="customDetails"><operaton:map><operaton:entry key="deploymentId">${deploymentId}</operaton:entry></operaton:map></operaton:inputParameter>
        <operaton:outputParameter name="pageStatus">${status}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>pagerduty</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Resolve the same incident later, here with the `JavaDelegate` (class `io.github.kthoms.operaton.connector.pagerduty.delegate.PagerDutyDelegate`) that takes the same parameters and writes the response as variables prefixed with `resultPrefix` (default `pagerDuty`):

```xml
<bpmn:serviceTask id="resolve-incident" name="Resolve the incident" operaton:class="io.github.kthoms.operaton.connector.pagerduty.delegate.PagerDutyDelegate">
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

Unknown parameters are rejected. The routing key and the endpoint are never call input; they are configuration.

### Response parameters

| Name | Meaning |
|---|---|
| `status` | PagerDuty's answer status, `success` when accepted |
| `message` | PagerDuty's answer message |
| `dedupKey` | The dedup key PagerDuty echoes for the event |

### HTTP status handling

| Status | Handled as |
|---|---|
| 202 | Success: the event was accepted |
| 400 (and other 4xx) | Non-retryable failure: `PagerDutyApiException` with `PagerDutyErrorKind.NON_RETRYABLE`; the request is wrong |
| 429 | Retryable: retried up to `max-retries` (honouring `Retry-After`), then `PagerDutyApiException` with `PagerDutyErrorKind.RETRYABLE` |
| 5xx | Retryable like 429 |

A failure reaches the engine as a failed job, so the engine's job retry can run it again; the exception kind tells a wrong request from a passing condition. Error messages never contain the routing key.

## Configuration

`PagerDutyConfig` (set on `PagerDutyPlugin` with `setConfig`):

| Property | Default | Meaning |
|---|---|---|
| `routingKey` | (required) | The integration (routing) key of the PagerDuty service; a secret, never logged |
| `baseUrl` | `https://events.pagerduty.com` | The Events API base URL; plain `http` only for a loopback host |
| `connectTimeout` | 10 s | The TCP connect timeout |
| `requestTimeout` | 20 s | The timeout of one HTTP exchange |
| `maxRetries` | 2 (0 to 10) | How often a 429 or 5xx answer is retried |
| `retryDelay` | 500 ms | The wait before a retry when PagerDuty sends no `Retry-After`; grows by attempt |

An invalid configuration (missing routing key, a malformed URL, a non-positive timeout) fails engine startup with a message naming the property.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against the PagerDuty Events API v2 contract with a WireMock stub; no PagerDuty account is needed.

## Example

[`example/`](example/): a deployment-incident process that pages the on-call engineer, waits for the investigation task and resolves the incident, run against PostgreSQL and a WireMock PagerDuty stub.

## Development

```bash
cd connectors/pagerduty
./mvnw -B verify
# one Operaton minor:
./mvnw -B -pl pagerduty-connector -am verify -Doperaton.version=<x.y.z>
```

### Design notes and best-guess decisions

- **No Spring Boot starter**: the connector needs no auto-configuration beyond registering one plugin bean; the README shows the bean. Add one when a second bean or properties class appears.
- **No named connections**: the Events API uses one routing key per service, and a process that pages several services can model one `PagerDutyPlugin` per engine (or extend this to named connections later). The issue asked for one routing key.
- **Dedup key default**: `trigger` defaults `dedupKey` to the process instance id (from the current execution); `acknowledge` and `resolve` require it because a process may resolve an incident opened elsewhere.
- **Retries**: 429 and 5xx are retried in-process (bounded by `maxRetries`), then reported as retryable; 400 and other 4xx are not retried. PagerDuty's documentation says to retry 429 and 5xx and not 400.
- **WireMock instead of Testcontainers**: PagerDuty is a hosted vendor API with no container; the stub answers in the shapes of the Events API v2 documentation.
