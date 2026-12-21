# OpenTelemetry Tracing

Creates OpenTelemetry spans for process instances, activities, jobs and external tasks and propagates the trace context through the process instance.

## When to use

Use it when you run Operaton next to other traced services (OpenTelemetry, Jaeger, Tempo, any OTLP backend) and want
to see where time goes inside a process: which activity is slow, which job failed, how an order moved through
the engine, an asynchronous job and an external task worker, all in one trace.

Do not use it for engine metrics (use a metrics plugin) or as an audit log (use history). The plugin needs only the
OpenTelemetry **API**; the application must provide the SDK and the exporter. Without an SDK all spans are no-ops.

## Installation

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.opentelemetry-tracing</groupId>
  <artifactId>opentelemetry-tracing-plugin-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
<!-- your SDK and exporter, for example -->
<dependency>
  <groupId>io.opentelemetry</groupId>
  <artifactId>opentelemetry-exporter-otlp</artifactId>
</dependency>
```

The starter registers the plugin as a `ProcessEnginePlugin` bean. It uses the application's `OpenTelemetry` bean, or
`GlobalOpenTelemetry` (for example set by the Java agent) when there is none.

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.opentelemetry-tracing</groupId>
  <artifactId>opentelemetry-tracing-plugin</artifactId>
  <version>0.1.0</version>
</dependency>
```

```java
OpenTelemetryTracingPlugin plugin = new OpenTelemetryTracingPlugin();
plugin.setOpenTelemetry(openTelemetry);
configuration.getProcessEnginePlugins().add(plugin);
```

Shared engine / distribution: put the plugin jar and `opentelemetry-api` (plus SDK) on the engine class path (for
example `lib/`) and add `io.github.kthoms.operaton.plugin.opentelemetrytracing.OpenTelemetryTracingPlugin` as a plugin in
`bpm-platform.xml`. The engine converts a plugin property only to `int`, `long`, `float` or `boolean` and
otherwise passes the text on, which covers every setting except `openTelemetry` (an object): there the plugin
uses `GlobalOpenTelemetry`, so register the SDK globally (or supply the instance from code). The engine reads each `<property>` text as written, so it is not trimmed (`<property name="maxAttempts"> 5 </property>` fails with a number format error; the text setters below strip their own elements), and it resolves `${name}` against the JVM's system properties (an undefined name becomes the empty string); this was checked in the engine sources of 2.0, 2.1 and 2.2.

## Usage

Nothing changes in the models. Starting a process, working on a user task or running a job produces this hierarchy:

```
process order-fulfilment                      (instance start to end)
  serviceTask validateOrder
  userTask approveOrder
  job async-continuation                      (job execution)
    serviceTask chargePayment
    serviceTask shipOrder
      external-task fetch ship-order          (fetchAndLock command)
      external-task complete ship-order       (complete command)
  noneEndEvent orderFulfilled
```

Rules:

- **Incoming context.** A process instance started while a span is current (an HTTP server span, a Kafka consumer span)
  becomes its child. A called process becomes a child of its call activity.
- **Continuation.** At start the W3C `traceparent` of the process span is stored in the process variable `_traceparent`.
  Jobs, user task completion and the external task API call commands read it, so they continue the same trace even
  on another node or after a restart.
- **Current span in your code.** While an activity runs, its span is current, so spans created by instrumented
  clients inside a delegate (HTTP, JDBC) are children of the activity. A job span is current for everything the job runs.
- **Attributes.** Process definition key and id, process instance id, business key, tenant, activity id, name, type and
  instance id, job id, type, category and retries, external task id, topic and worker id. Names are constants in
  `OperatonTracingAttributes`.
- **Failures.** An exception that fails a job or command is recorded on the job span (`ERROR`). Spans opened by a
  command that rolls back are closed with `operaton.cancel.reason = transaction rolled back`.
- **External task commands** (`fetchAndLock`, `complete`, `handleFailure`, `handleBpmnError`, `extendLock`) are traced where the
  engine API is called. If a span is already current (a REST server span in your own endpoint) it becomes the parent
  and the process span is added as a link; the worker's own processing time is outside the engine and is not measured.

## Configuration

Plugin properties (setters of `OpenTelemetryTracingPlugin`) and, in the starter, the same names in kebab-case under
`operaton.extensions.plugin.opentelemetry-tracing.*`:

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` (starter only) | boolean | `true` | Register the plugin. |
| `openTelemetry` (plugin only) | `OpenTelemetry` | `GlobalOpenTelemetry.get()` | The OpenTelemetry instance. The starter injects the `OpenTelemetry` bean. |
| `instrumentationScopeName` | string | `io.github.kthoms.operaton.opentelemetry-tracing` | Instrumentation scope of the spans. Dashboards and processors that filter on the scope name use this value; set the property to keep a different one. |
| `traceparentVariable` | string | `_traceparent` | Process variable holding the `traceparent`. |
| `storeTraceparent` | boolean | `true` | Store the variable. When `false`, jobs and later commands only continue the trace while the process span is open in the same JVM. |
| `traceProcessInstances` | boolean | `true` | Span per process instance. |
| `traceActivities` | boolean | `true` | Span per activity instance. |
| `traceGateways` | boolean | `false` | Include gateways in activity spans. |
| `traceJobs` | boolean | `true` | Span per job execution. |
| `traceExternalTasks` | boolean | `true` | Spans for the external task engine API commands. |
| `includeBusinessKey` | boolean | `true` | Add the business key attribute (turn off if keys are personal data). |
| `maxOpenSpans` | int | `10000` | Bound of spans held open for running instances; the oldest is ended early and flagged `operaton.span.evicted`. |

Invalid values (`maxOpenSpans < 1`, a blank `traceparentVariable`) stop the engine from starting.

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
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | parameter of the lifecycle hooks, where the plugin installs its parse listener and command interceptors | pre-approved: no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | the plugin interface the Spring Boot starter registers as a bean (`processEnginePlugins`) | pre-approved: no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener` | `TracingParseListener` attaches execution listeners to processes and activities at deployment | none found: the public API exposes no parse listener, and the public `ExecutionListener` is attached to elements only through this hook | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity`, `org.operaton.bpm.engine.impl.pvm.process.ActivityImpl`, `org.operaton.bpm.engine.impl.pvm.process.ScopeImpl`, `org.operaton.bpm.engine.impl.util.xml.Element` | the parse-time objects (definition, activity, scope and BPMN element) the listeners are attached to and the activity kind is read from | none found: same reason as the parse listener | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.Command`, `org.operaton.bpm.engine.impl.interceptor.CommandInterceptor`, `org.operaton.bpm.engine.impl.interceptor.CommandContext` | `FrameInterceptor` and `OperationInterceptor` are command interceptors that open spans around each command; the context gives access to the job, task and variable entities | none: the public `ProcessEngineConfiguration` has no interceptor setter | no (grandfathered) |
| `org.operaton.bpm.engine.impl.context.Context` | always used by its fully-qualified name, no import (not caught by the `CODE-13` grep, found by eye): the simple name `Context` is already imported for `io.opentelemetry.context.Context`, so the engine type is spelled out inline. `Context.getCommandContext()` in `OperationInterceptor` and `Tracing` reads the running command's `CommandContext` to reach the job, task, external task and variable entities a span is named and tagged from | none: the public API exposes no "current command's context" accessor | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cmd.ExecuteJobsCmd`, `org.operaton.bpm.engine.impl.cmd.FetchExternalTasksCmd`, `org.operaton.bpm.engine.impl.cmd.CompleteExternalTaskCmd`, `org.operaton.bpm.engine.impl.cmd.ExtendLockOnExternalTaskCmd`, `org.operaton.bpm.engine.impl.cmd.ExternalTaskCmd`, `org.operaton.bpm.engine.impl.cmd.HandleExternalTaskCmd`, `org.operaton.bpm.engine.impl.cmd.HandleExternalTaskBpmnErrorCmd`, `org.operaton.bpm.engine.impl.cmd.HandleExternalTaskFailureCmd` | `instanceof` checks in `OperationInterceptor` that name the span after the operation (job execution, external task fetch, complete, lock extension, handle, BPMN error, failure) | none: the operation is identified by its command class | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ExternalTaskEntity`, `org.operaton.bpm.engine.impl.persistence.entity.JobEntity`, `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity`, `org.operaton.bpm.engine.impl.persistence.entity.VariableInstanceEntity` | the task, job, execution and variable the span and the trace-context variable are read from, inside the command | partial: the public `ExternalTaskService` and `ManagementService` queries exist but run as nested commands; the plugin reads the entities in the running command | no (grandfathered) |

## Example

[`example/`](example/): an order fulfilment process (validation, approval, asynchronous payment, external task shipping) in a Spring Boot application, traced to Jaeger over OTLP.

```bash
cd plugins/opentelemetry-tracing                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip                                  # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run                                # Jaeger UI: http://localhost:16686
./mvnw verify                                                     # the extension's tests and the example's IT: Testcontainers with PostgreSQL and Jaeger, asserts the span hierarchy
```

## Development

```bash
cd plugins/opentelemetry-tracing   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl opentelemetry-tracing-plugin -am verify -Doperaton.version=2.0.0
```

Tests use `opentelemetry-sdk-testing`'s `InMemorySpanExporter` with an embedded engine (H2); the example IT uses Testcontainers (PostgreSQL, Jaeger). On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.

Design notes:

- Fresh implementation, no code ported. Depends on `opentelemetry-api` 1.62 (`provided`); no SDK dependency.
- `BpmnParseListener` adds start (built-in, so it runs before model listeners) and end execution listeners to the process and to every flow node. `ProcessEnginePlugin` also installs two command interceptors: an outer one that scopes bookkeeping to a command, and one inside the command context that creates job and external task spans.
- Spans of running instances are kept in memory, keyed by process or activity instance id (bounded by `maxOpenSpans`). An end that finds no open span (restart, another cluster node) records a short span flagged `operaton.span.start_missing`, parented through the stored `traceparent`. The open span that was lost is never exported, so such spans show a missing parent in the backend.
- Ends are applied only after the transaction commits; a rollback restores or closes the spans so that the registry never leaks.
- Current spans (scopes) are closed when the command ends, never left on a job executor thread.
- Reads `jobId`, `externalTaskId` and `workerId` from engine command classes by reflection (protected fields without getters); the plugin refuses to start if a field is missing in the engine version.
- Guesses: gateways are off by default; the process span covers the whole instance lifetime (long-running instances keep a span open in memory); `traceparent` is a visible process variable (set `storeTraceparent=false` to avoid it); a listener running outside the command chain fails with an `IllegalStateException` rather than being ignored.
- Known limitations: no `tracestate`/baggage propagation; worker time of external tasks and traces of the REST API are not covered; engine commands on a different engine in the same JVM need their own plugin instance. The example README links the BPMN source; a rendered PNG is not included (no renderer was available).
