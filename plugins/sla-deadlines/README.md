# SLA Deadlines

Declares SLAs on processes and user tasks as extension properties and reports breaches as log events, listener callbacks and Micrometer counters.

## When to use

A support process promises "first response within 4 hours" and "resolved within 24 hours". Modelling that with boundary timers changes the model, interrupts or branches the flow, and spreads the numbers over the diagram. This plugin keeps the promise next to the element instead: the process or the user task carries `sla.duration`, the plugin makes the engine create one timer per user task and schedules one persisted job per process instance, and when the duration has passed while the instance or task is still running it reports a breach. The process itself is not touched: no token moves, nothing is cancelled.

- A breach is a structured log line (with the business key), a call to every `SlaBreachListener` you register, and, when Micrometer is present, the counter `operaton.sla.breaches` that an operations dashboard can alert on.
- The deadline is resolved through the engine's business calendar manager, so a business calendar plugin (for example `plugins/business-calendar` of this repository) makes it count working time, without this plugin depending on it.
- The timers are persisted jobs of the job executor: they survive an engine restart and a process instance migration, and they are removed when the task completes or is cancelled and when the process instance ends. The task timer is the engine's own timeout listener timer, so it behaves as any timer of the model does.

Not covered, and what to use instead:

- Reacting to a breach inside the process (an escalation path, a notification task): use a boundary timer. Use both when you want the model to escalate and operations to be alerted.
- SLAs on other flow nodes (service tasks, call activities, sub processes, events): a deployment that carries `sla.*` there fails, see [Usage](#usage). Put the SLA on the process or on a user task.
- SLAs on CMMN human tasks: BPMN only.
- Pauses ("stop the clock while waiting for the customer") and changes of a running deadline: the deadline is fixed when the instance or the task is created.

Delivery is at least once: a listener that throws makes the job retry, so a listener must be idempotent. A retry does not call a listener again that already succeeded for the same breach (as long as the same engine node retries), so one flaky listener does not repeat the log line or the counter.

## Installation

Plain engine (the artifact is a `ProcessEnginePlugin`, Operaton stays `provided`):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.sla-deadlines</groupId>
  <artifactId>sla-deadlines-plugin</artifactId>
  <version>0.1.0</version>
</dependency>
```

```java
SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
plugin.addDefaultSla("support-ticket", "PT24H");                      // optional, see Configuration
plugin.addBreachListener(breach -> alert(breach.businessKey(), breach.slaName()));  // optional
configuration.getProcessEnginePlugins().add(plugin);                  // before the engine is built
```

Counting breaches in Micrometer needs Micrometer on the classpath (the host application provides it; the plugin declares it `provided` and optional). Register the counter yourself:

```java
plugin.addBreachListener(new MicrometerSlaBreachListener(meterRegistry));
```

Spring Boot (auto-configures the plugin from `application.yaml`; the Operaton Spring Boot starter registers every `ProcessEnginePlugin` bean). Every `SlaBreachListener` bean receives the breaches; when a `MeterRegistry` bean exists the counter is registered in it. `operaton.extensions.plugin.sla-deadlines.enabled=false` puts the plugin in quiet mode (read [Disabling](#disabling)):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.sla-deadlines</groupId>
  <artifactId>sla-deadlines-plugin-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Shared engine or distribution: put `sla-deadlines-plugin-0.1.0.jar` into the container's `lib/` and add to `bpm-platform.xml`. Only text and booleans can be set there, so the default SLAs are one `key=duration` per line; listeners and the counter need a small subclass of the plugin that calls `addBreachListener` in its constructor, named in `<class>` instead:

```xml
<plugin>
  <class>io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesPlugin</class>
  <properties>
    <property name="defaultSlasLines">support-ticket=PT24H
order-processing=P2D</property>
  </properties>
</plugin>
```

## Usage

### Declaring an SLA

Add Operaton extension properties to the `process` element or to a `userTask`:

```xml
<process id="support-ticket" isExecutable="true" operaton:historyTimeToLive="P30D">
  <extensionElements>
    <operaton:properties>
      <operaton:property name="sla.name" value="resolution" />
      <operaton:property name="sla.duration" value="PT24H" />
    </operaton:properties>
  </extensionElements>
  ...
  <userTask id="triageTicket" name="Triage ticket" operaton:candidateGroups="support">
    <extensionElements>
      <operaton:properties>
        <operaton:property name="sla.name" value="first-response" />
        <operaton:property name="sla.duration" value="PT4H" />
      </operaton:properties>
    </extensionElements>
  </userTask>
```

| Property | Required | Meaning |
|---|---|---|
| `sla.duration` | yes | Time from the start of the process instance or the creation of the task to the deadline: an ISO 8601 duration with whole numbers (`PT4H`, `P2D`, `P1DT12H`), at most 64 characters; or an expression (below). |
| `sla.name` | no | Name reported with a breach and used as a metric tag: letters, digits, `.`, `_`, `-`, at most 100 characters. Default: `process` for a process, the element id for a user task. |

One SLA per element. The plugin reads the properties when the model is parsed and fails the deployment, naming the element, for: an unknown `sla.*` property (a typo is never ignored), `sla.name` without `sla.duration`, a property without value or declared twice, an invalid name or duration, a calendar selector the engine cannot resolve, and any `sla.*` property on a flow node other than a user task. A model without `sla.*` properties is not touched.

The duration may be an expression, evaluated when the process instance starts or the task is created, with the instance's variables (for a user task by the engine, as it evaluates a timer `timeDuration`; for a process by the plugin). It must yield a duration text; otherwise the start (or the task creation) fails and nothing is created:

```xml
<operaton:property name="sla.duration" value="${priority == 'high' ? 'PT1H' : 'PT4H'}" />
```

Who can supply expressions: whoever deploys the model, as for every other expression of a model. The plugin adds no way for process data to inject an expression: only the value of the property is evaluated, never a variable's content.

A multi-instance user task gets one timer per task instance. A user task with an SLA becomes a scope in the engine's execution tree, as a task with a boundary event is.

### Business calendars

The deadline is resolved with the engine's `duration` business calendar, exactly as the engine resolves a timer duration. A business calendar plugin that replaces the engine's calendar manager therefore applies: its selector prefix works in `sla.duration` (`@support:PT4H`, four working hours of the calendar `support`), and so does its default calendar for durations without a prefix. Without such a plugin, a prefix fails the deployment. See the README of `plugins/business-calendar` for the calendars.

### Receiving breaches

Every breach is logged as one `WARN` line starting with `sla.breach` (logger `io.github.kthoms.operaton.plugin.sladeadlines.internal.LoggingSlaBreachListener`). Values with blanks, quotes or control characters are quoted and escaped, so a business key cannot forge a line:

```
sla.breach sla=first-response scope=TASK engine=default processDefinitionKey=support-ticket processInstanceId=1504 businessKey=T-1001 activityId=triageTicket taskId=1511 taskName="Triage ticket" assignee=alice tenantId=- duration=PT4H deadline=2026-03-06T14:00:00Z detectedAt=2026-03-06T14:00:30Z overdue=PT30S
```

A listener receives the same values as a `SlaBreach` (scope, SLA name, process definition key and id, process instance id, business key, tenant, task id, name and assignee for a user task, deadline, detection time):

```java
@Component
class EscalateLateTickets implements SlaBreachListener {
    @Override
    public void onBreach(SlaBreach breach) {
        if (breach.scope() == SlaScope.TASK && breach.slaName().equals("first-response")) {
            taskService.setPriority(breach.taskId(), 100);
        }
    }
}
```

A listener runs on a job executor thread inside the transaction of the breach job. If it throws, the job fails: the engine retries it (default 3 attempts) and then raises an incident (type `failedJob`, message "a breach listener failed for SLA ..."). All listeners are called even when one fails. Keep listeners short and idempotent.

### Metrics

With Micrometer, `MicrometerSlaBreachListener` counts breaches in `operaton.sla.breaches` (Prometheus: `operaton_sla_breaches_total`) with the tags `engine`, `process_definition_key`, `scope` (`PROCESS` or `TASK`) and `sla`. The tag values come from the deployed models, never from business data. The tag keys `engine` and `process_definition_key` and the prefix `operaton.` are those of the `micrometer-metrics` plugin of this repository: bind both to the same registry (in Spring Boot, the one `MeterRegistry` bean) and the meters appear side by side. This plugin has no dependency on that plugin. An alert on a first-response breach:

```
increase(operaton_sla_breaches_total{sla="first-response"}[5m]) > 0
```

### Disabling

`enabled=false` (`setEnabled(false)`, the property `enabled` in `bpm-platform.xml`, or the starter's `enabled`) puts the plugin in quiet mode: no process SLA is scheduled and no breach is reported, logged or counted. The plugin stays registered and still reads the models, so the breach job handler exists and the user task timers resolve their listener: jobs that already exist complete quietly (one `INFO` line for a process SLA job) instead of failing with an incident. The timers of user task SLAs keep being created as the model says (they are the engine's timers); they fire and do nothing. To remove the SLAs for good, remove the `sla.*` properties from the models and deploy them. Do not remove the plugin from the engine while SLA jobs exist: they fail with "Cannot find job handler" or "Cannot find timeout taskListener". The Spring Boot starter always registers the plugin for that reason; this is a deliberate difference from the on/off switch of the other starters.

### Limitations

- **Two kinds of job.** A user task SLA is an engine timer (`timer-task-listener`, with a job definition, found by `createJobQuery().processInstanceId(...)`). A process SLA is a message job with a due date that carries no process instance id, no execution id, no process definition id and no deployment id, only the instance id in its configuration; find it with `createJobQuery().messages()` and filter on the configuration. The reason is in the design notes.
- **Suspension.** Suspending a process instance or a process definition suspends the task timers (the engine does that for any timer) and activating resumes them. It does not touch the process SLA job: the clock of the process SLA runs while the instance exists, also while it is suspended, and a breach is reported then.
- **Migration.** Task timers migrate with their task (engine behaviour). The process SLA job is not touched by a migration: it keeps its deadline. If the target definition declares another process SLA (or none), the end listener of the target cannot find the job of the source SLA when the instance ends; the job stays until it is due and the handler then drops it with a `WARN` line (no breach is reported for an instance that no longer exists). Mitigation: none needed, the job removes itself at its due date.
- **A modification that ends the instance** leaves the process SLA job for the same reason; it is dropped when due.
- **The process end listener** finds the job by its exact configuration (a lookup on the handler type and configuration columns, which the engine indexes, once when an instance with a process SLA ends).
- **History.** The engine gives the historic job log rows and the historic incidents of a process SLA job no process instance id and no removal time (the job has no instance), so history cleanup would never remove them. The plugin removes them itself whenever the job is deleted (after it ran, when the instance ends, when it is dropped, when an operator deletes it): `ACT_HI_JOB_LOG` and `ACT_HI_INCIDENT` keep nothing of a finished process SLA job (tested at history `full`). While a breach job fails and its incident is open, the creation and failure rows (with the stack traces) and the historic incident stay, as they document the failure; deleting the job, a successful retry or the end of the instance removes them, and then the stack traces are gone: have a breach listener log what matters. This uses engine internals (`HistoricJobLogManager#deleteHistoricJobLogByJobId`, `IncidentManager`, `HistoricIncidentManager`, all in `internal/SlaJobLog`). At history levels below `full` the engine writes no job log, and the plugin queues no delete for it.
- **Index on the job log (history `full`).** The engine has no index on `ACT_HI_JOB_LOG(JOB_ID_)`, which the delete by job id needs: without it each deletion of a process SLA job scans the table (one row per job event of the whole engine), and on MySQL/MariaDB the scan locks rows and can deadlock with the job executor's inserts. No indexed alternative exists in 2.0 to 2.2 (the other indexed columns of the rows are empty for these jobs, and the row ids are not known). Create the index once, with the schema prefix of your tables, if any:

  ```sql
  create index SLA_IDX_HI_JOB_LOG_JOB_ID on ACT_HI_JOB_LOG(JOB_ID_);
  ```

  The plugin checks at startup and logs a `WARN` with this statement when the history level is `full` and the index is missing (or cannot be checked). Add the index to your own schema scripts: the engine's schema update does not know it.
- **Concurrency.** A breach job is not exclusive. A breach that runs while a user completes the task or ends the instance can make the user's command fail with an `OptimisticLockingException` that the caller retries, as for any timer.
- **Default SLAs** are keyed by process definition key, across tenants. The jobs carry the tenant id of the instance.
- **Every node needs the plugin.** The process SLA job has no deployment id, so every job executor on the database acquires it, also one whose engine lacks this plugin; that node fails it with "Cannot find job handler 'sla-breach'" (the handler type is the fixed name `sla-breach`), uses up its retries and can raise an incident. Install the plugin on every node that runs a job executor for the same database. User task timers carry a deployment id and are acquired by nodes that know the deployment; such a node must have the plugin as well, or the model's timeout listener fails to resolve ("Cannot find timeout taskListener").
- **Listener ids.** The timeout listener of a user task is named `sla-<task id>`; a model that already has a task listener with that id fails the deployment.
- **Namespaces.** Models in the Camunda extension namespace work: the injected listener uses the namespace of the task's own task listeners (the engine reads one namespace only).
- **No pause and no change** of a running deadline. A breach does not move the process: if the model has to react, add a boundary timer as well.

## Configuration

Plugin properties (setters of `SlaDeadlinesPlugin`; text and booleans only, so `bpm-platform.xml` can set them):

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | `false` is quiet mode: no process SLA is scheduled, no breach is reported (see [Disabling](#disabling)). |
| `logBreaches` | boolean | `true` | Log every breach as a `WARN` line starting with `sla.breach`. |
| `defaultSlasLines` | text | none | Default process SLAs, one `processDefinitionKey=duration` per line; blank lines and lines starting with `#` are skipped. A process that declares no `sla.*` property gets the default of its key; a declared SLA wins. The duration has the form of `sla.duration`, without expressions. |

In code: `addDefaultSla(key, duration)` (same as one line of `defaultSlasLines`; a key may be set only once across both) and `addBreachListener(SlaBreachListener)` (before the engine is built, otherwise `IllegalStateException`). An invalid default SLA fails the engine start and names the line. One plugin instance serves one engine.

Spring Boot properties (`operaton.extensions.plugin.sla-deadlines.*`):

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Maps to the plugin's `enabled`; the plugin is registered either way. See [Disabling](#disabling). |
| `log-breaches` | boolean | `true` | Same as `logBreaches`. |
| `metrics-enabled` | boolean | `true` | Register the Micrometer counter when Micrometer and a `MeterRegistry` bean exist. |
| `default-sla.<definitionKey>` | duration text | none | Default process SLA of that process definition key, for example `default-sla.support-ticket=PT24H`. Keys are case sensitive; write a key that is not lower case with brackets (`default-sla[SupportTicket]=PT24H`). |

Fixed values: the job handler type of a process SLA is `sla-breach`; a breach job gets the engine's default number of retries (`defaultNumberOfRetries`, 3); the persisted configuration of a process SLA job is bounded to 2000 characters (the narrowest job table column), which the limits on `sla.name` (100) and the expression (200) stay far below. The plugin installs its own BPMN parse factory (see Compatibility) and refuses to start if the engine configuration already has another one.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The plugin uses engine internals that are not public API (`org.operaton.bpm.engine.impl`): the job handler SPI (`JobHandler`, `customJobHandlers`), `MessageEntity`, `JobManager`, `ExecutionEntity`, `TaskDefinition`, `BpmnParse` (a subclass, installed through `BpmnParseFactory`) and the XML `Element`. They are used only in the `internal` package, in `SlaTimers`, `SlaBreachJobHandler`, `SlaBpmnParse`, `SlaModelRewriter` and `SlaParseListener`. The engine tests run unchanged on every declared minor; a new minor is claimed only after they pass. The tests run on H2; the example runs on PostgreSQL 17.

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.bpmn.behavior.UserTaskActivityBehavior` | `SlaParseListener` reads the user task's behaviour to get its `TaskDefinition`, to which the SLA's timeout listener is attached. | None found: the behaviour is engine-internal, and no public API attaches a timeout listener to a task definition. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.bpmn.parser.BpmnParse` | `SlaBpmnParse` subclasses it to rewrite the model before parsing (`SlaModelRewriter`), and `SlaProperties` reads the engine's extension namespace constant (`OPERATON_BPMN_EXTENSIONS_NS`). | None found: the parse class is installed through the engine's internal `BpmnParseFactory`. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener` | Interface of `SlaParseListener`, registered in `preInit` through `getCustomPostBPMNParseListeners()`. | None found: the parse listener is the engine's hook at deployment. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.bpmn.parser.BpmnParser` | Parameter of `SlaBpmnParse`'s constructor and of `createBpmnParse`. | None found: the parser type is engine-internal. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.calendar.BusinessCalendar` | `SlaTimers.resolveDeadline` resolves a literal duration to a due date with `resolveDuedate`, as the engine resolves a timer. | None found: no public business-calendar API was found in the 2.0.0 sources. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.calendar.BusinessCalendarManager` | `SlaTimers` gets the engine's business calendar manager, so an installed business calendar plugin applies. | None found: no public business-calendar API was found in the 2.0.0 sources. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.calendar.DurationBusinessCalendar` | The `NAME` constant of the duration calendar, used to look it up in the manager. | None found: no public business-calendar API was found in the 2.0.0 sources. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | Base class of `SlaDeadlinesPlugin`. | `CODE-6` requires every plugin class to extend it; there is no public base class to extend instead. | yes |
| `org.operaton.bpm.engine.impl.cfg.BpmnParseFactory` | `SlaBpmnParseFactory` implements it and is installed in `preInit`, so the SLA parse runs. | None found: `ProcessEngineConfiguration` (public) has no parse-factory accessor. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cfg.DefaultBpmnParseFactory` | `SlaDeadlinesPlugin` compares the configured parse factory with this class and refuses to start when another factory is set. | None found: no public accessor for the parse factory. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | The `preInit` parameter (job handler, parse factory and parse listener registration) and `postInit`. `SlaJobLog` reads the configuration through `Context`, and `postProcessEngineBuild` casts the engine's configuration for `SlaJobLogIndexCheck`. | For the hook parameter: pre-approved, no alternative, mandated by `CODE-6`. For the other uses: none found, `ProcessEngineConfiguration` (public) exposes none of the registries or the business-calendar manager used. | yes |
| `org.operaton.bpm.engine.impl.cfg.TransactionState` | `SlaDispatcher` registers a listener for the `COMMITTED` transaction state, to forget a delivered breach after its commit. | None found: the public API has no transaction-state hook. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.context.Context` | `TaskSlaListener` and `SlaJobLog` read the current command context and the engine configuration. | None found: `ProcessEngineContext` (public) does not expose the current command context. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.history.event.HistoryEventTypes` | `SlaJobLog` and `SlaJobLogIndexCheck` ask whether a job-create history event is written at the configured history level. | Partly: `ManagementService.getHistoryLevel()` (public) returns the level as an `int`, not the per-event decision. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext` | Parameter of the breach dispatch, the job handler's `onExecute` and the transaction listener; `TaskSlaListener` reads it from `Context`. | None found: the command context is engine-internal. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandContextListener` | `DeleteHistoricIncidents` and `RemoveWithEndedInstance` implement it, to act when the command closes, before the engine writes to the database. | None found: no public command-close hook. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.jobexecutor.JobHandler` | `SlaBreachJobHandler` implements it for the `sla-breach` job type, registered in `preInit` and checked in `postInit`. | None found: the public API has no job-handler extension point. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.jobexecutor.JobHandlerConfiguration` | `SlaJobConfiguration` implements it: the persisted configuration of an SLA job. | None found: no public job-handler configuration type. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity` | `TaskSlaListener` casts the task's execution to read and find the process instance; `SlaBreachJobHandler` and `SlaTimers` use it as well. | Partly: `DelegateTask.getExecution()` (public) returns the execution as a `DelegateExecution`, which lacks the entity operations used here. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.HistoricIncidentEntity` | `SlaJobLog` finds the historic incident of a failed SLA job and deletes it when the job is removed. | None found: `HistoryService` (public) has no delete for historic incidents. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.JobEntity` | `TaskSlaListener` and `SlaBreachJobHandler` read the current job from the command context; `onDelete` receives it. | None found: the public `Job` interface is read-only and has no handler type. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.MessageEntity` | `SlaTimers` creates the breach job (handler type, configuration and due date), and removes it when the command closes and the instance has already ended. | None found: `ManagementService` (public) has no way to create a job. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity` | Parameter of `SlaParseListener.parseProcess`; the parse callback reads the process key from it. | None found: the parse callback passes the engine's type. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.pvm.process.ActivityImpl` | Parameter of `SlaParseListener.parseUserTask`: the user task being parsed. | None found: the parse callback passes the engine's type. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.pvm.process.ScopeImpl` | Parameter of `SlaParseListener.parseUserTask`: the scope of the user task. | None found: the parse callback passes the engine's type. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.task.TaskDefinition` | The task definition that gets the SLA's timeout listener (`addTimeoutTaskListener`). | None found: no public API attaches a timeout listener to a task definition. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.ClockUtil` | `TaskSlaListener` and `SlaBreachJobHandler` take the breach time from the engine's clock. | None found: the public engine API has no clock. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.xml.Element` | The BPMN XML element that `SlaProperties` reads the SLA declaration from, and that `SlaModelRewriter` rewrites. | None found: the parse callback passes the engine's type. | no (grandfathered) |

## Example

[`example/`](example/): a support desk whose tickets have a 4-hour first-response SLA and a 24-hour resolution SLA, configured through the Spring Boot starter and run against PostgreSQL. A breach escalates the ticket task through a `SlaBreachListener` bean and is counted on `/actuator/prometheus`. From the extension's root: `cd plugins/sla-deadlines`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify`.

## Development

```bash
cd plugins/sla-deadlines   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                                         # artifact, starter and the example's Testcontainers tests (Docker)
./mvnw -B -pl sla-deadlines-plugin -am verify -Doperaton.version=2.1.6  # one Operaton version (pins: compatibility/operaton-<minor>/pom.xml)
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The plugin's tests use embedded engines on H2 and move the clock with `ClockUtil`; only the example needs Docker (PostgreSQL with the throwaway credentials `operaton`/`operaton`).

### Design notes and best-guess decisions

- **Kind and shape.** A plugin: it observes the engine (parse listener, task and execution listeners, a job handler); no process step calls it. It has a Spring Boot starter like its siblings. Written from scratch: nothing ported, no `NOTICE`, no `origin.yml`.
- **Properties.** `sla.duration` and `sla.name` on the `process` and on `userTask`, one SLA per element (several per element, such as `sla.<name>.duration`, are not supported). Other flow nodes are rejected at deployment rather than ignored. The process and user tasks are what the issue names.
- **Duration forms.** ISO 8601 with whole numbers, the business calendar selector `@name:`, and an expression evaluated at creation. Absolute dates and repeating intervals are not accepted: an SLA has a duration, and the narrow grammar keeps the persisted job configuration small and checkable.
- **Default SLA by definition key** applies to the process only; a task cannot have a default.
- **Business calendar integration** is the engine's own `BusinessCalendarManager`, read lazily at every resolution so the order in which plugins are registered does not matter. The repository's rules forbid depending on another extension, and the engine's SPI needs no dependency. The tests use a stand-in manager with a selector of its own (`@late:`), because `plugins/business-calendar` cannot be a dependency.
- **Micrometer** without a hard dependency: the counter is a `SlaBreachListener` in the `metrics` package, the only code that refers to Micrometer (`micrometer-core` is `provided` and optional; a class guard in the tests scans the bytecode). It uses the tag keys of the `micrometer-metrics` plugin so that both sit in one registry; it does not call that plugin.
- **Breach event.** One log line and a listener interface; a listener is invoked inside the job transaction so a failure is retried and ends in an incident (fail loudly), at the price of at-least-once delivery. The starter looks listener beans up when a breach happens: a listener that uses the `RuntimeService` would otherwise close a bean cycle with the plugin that the engine needs.
- **User task SLA = the engine's timeout task listener.** A job of our own for a user task was tried first (timer job, message job bound to the execution, message job bound by execution id only) and each variant lost or blocked something: the engine moves, merges and deletes the jobs of an execution when it expands or compacts the execution tree (a fork and join that is not in the start transaction, a non-interrupting event sub process), it sets the process instance id on a job it moves, a migration silently removes timer jobs it has no declaration for and refuses an instance with other jobs. The engine's own mechanism for a timer on a user task is the `timeout` task listener with a timer definition (`BpmnParse#parseTaskListeners` and `#parseTimeoutTaskListener`, `TaskEntity#triggerTimeoutEvent`, `TimerTaskListenerJobHandler`; `ActivityInstanceJobHandler#isNoTimeoutListenerOrMigrates` migrates it with the task): job definition, creation with the task, deletion with the task, moves with the execution, suspension with the instance, migration, expression and business calendar resolution are all the engine's. The same classes exist in 2.0.0, 2.1.6 and 2.2.2. A parse listener cannot add such a listener (it runs after the engine read the task listeners, and the timer declaration is created by the parse), so the plugin installs a `BpmnParse` subclass (`BpmnParseFactory`) whose `parseRootElement` first adds the `<operaton:taskListener event="timeout" ...>` element to every user task with `sla.*` properties, and a parse listener replaces the placeholder listener by the one that reports the breach. The cost is the parse factory: the plugin refuses to start when another one is configured.
- **Process SLA = a job that belongs to nothing.** The engine has no timer for a whole process. A job on the process instance's execution is moved or deleted by the same concurrency handling (found by tests that fork after a wait state), a job with the process instance id is read by migration (refused, or a `NullPointerException` without an execution), a job with the process definition id or key is suspended by definition suspension but not resumed by instance activation, and a job with a deployment id is never acquired by a deployment-aware job executor once the deployment is unregistered. So the job carries only the instance id, in its configuration; the built-in `end` listener of the process deletes it (not while a modification runs, `ExecutionEntity#isPreserveScope`), a command-close listener deletes it when the process starts and ends in one command (the database does not hold it yet), and the handler drops it with a `WARN` when the instance is gone. The price is in [Limitations](#limitations).
- **Delivery.** `SlaDispatcher` calls the listeners, remembers which succeeded for a breach (bounded, per engine node, dropped at commit) and skips them on a retry, so one counter increment and one log line per breach. After a restart or on another node a retry calls all listeners again: at least once.
- **Quiet mode** instead of unregistering, see [Disabling](#disabling); the starter always registers the plugin (CFG-8 asks for an on/off switch, here it would strand jobs).
- **Deadline reported with a breach** is the due date of the executing job, not a copy in the configuration.
- **Engine sources read** (Operaton 2.0.0, 2.1.6 and 2.2.2, package `org.operaton.bpm.engine.impl`): `jobexecutor/JobHandler` and `JobHandlerConfiguration` (type, `newConfiguration`); `cfg/ProcessEngineConfigurationImpl#customJobHandlers`, merged into `jobHandlers` by `initJobHandlers`, and `bpmnParseFactory` with `cfg/BpmnParseFactory`; `bpmn/parser/BpmnParse` (`parseRootElement`, `parseTaskListeners`, `parseTimeoutTaskListener`, `parseTimer`), `task/TaskDefinition` (`addTimeoutTaskListener`), `jobexecutor/TimerTaskListenerJobHandler`; `persistence/entity/JobEntity` (`insert`, `delete`, `execute`) and `JobManager` (`findJobsByExecutionId`); `ExecutionEntity#removeJobs`, `interrupt` and `destroy`, which show when the engine deletes timers; `persistence/entity/MessageEntity`, `JobManager#send` and `migration/instance/parser/ActivityInstanceJobHandler` (what a migration does with timer jobs) and `MigratingInstanceParser` (which jobs it reads); `TaskEntity#complete` and `delete` for the task events (`complete` fires on completion, `delete` only on cancellation); `bpmn/parser/BpmnParse#parseUserTask` and `BpmnParseListener`; `calendar/DurationBusinessCalendar` and `BusinessCalendarManager`.
