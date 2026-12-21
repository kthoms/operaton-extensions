# BPMN Lint Plugin

Validates BPMN models when they are deployed: an engine plugin runs a set of lint rules over every BPMN resource of a new deployment and rejects the deployment, or only warns, depending on the severity of each rule. The report names the rule, the resource, the element id and what to change. The same linter runs standalone (Java API, only the BPMN model API needed) in unit tests and builds.

For teams that deploy models from many hands into a shared engine and want the mistakes caught at the deployment gate (a service task nobody implemented, a gateway without default flow, a timer that cannot be parsed) instead of at 3 am in an incident.

## When to use

- You want a deployment to fail early and readably for models that would fail or misbehave at runtime, with rules you can tune per environment (`error` in production, `warning` in development).
- You want house rules (naming, mandatory properties) enforced by the engine itself, whatever tool produced the model.
- You want the same checks in a unit test or build step, without an engine.

Not for: validating that a model is well-formed BPMN or executable (the engine's own parse step does that, after the lint), or checking runtime data (variables, delegates that exist on the classpath). The rules look at the model only. For layout and modeling-style linting inside a modeler use [bpmnlint](https://github.com/bpmn-io/bpmnlint) (JavaScript).

### Rules

Built-in rules, with the default severity (override per rule, `OFF` disables):

| Rule id | Default | Checks |
|---|---|---|
| `service-task-implementation` | ERROR | A service task has `operaton:class`, `expression`, `delegateExpression`, `type="external"` with `topic`, another `type` (such as `mail`), or a connector. |
| `element-name` | WARNING | Tasks, call activities, sub processes, events and diverging gateways (more than one outgoing flow) have a name. A join needs none. |
| `exclusive-gateway-default-flow` | WARNING | An exclusive gateway with several outgoing flows declares a default flow. |
| `exclusive-gateway-conditions` | ERROR | Every outgoing flow of such a gateway except the default flow has a condition (expression text or `operaton:resource`). |
| `async-before-external-call` | WARNING | A service task (class, expression, delegate expression, connector, or another non-external `operaton:type` such as `mail`) or send task (same, except that only class, expression, delegate expression, connector and `type` count) that runs in the engine transaction has `operaton:asyncBefore` (on the task or its multi-instance body) or follows elements that all have `operaton:asyncAfter`. External tasks (`type="external"`) are not checked. |
| `timer-iso8601` | ERROR | `timeDate`, `timeDuration` and `timeCycle` are accepted by the engine's own timer parsing (`DueDateBusinessCalendar`, `DurationBusinessCalendar`, `CycleBusinessCalendar`: Joda ISO date-time parser, `DurationHelper`, cron), so exactly what the running engine accepts passes. Without an engine on the classpath (standalone) an approximation is used, see Usage. Expressions (`${...}`) are skipped. |
| `user-task-assignment` | WARNING | A user task has `operaton:assignee`, `candidateUsers`, `candidateGroups`, or a `humanPerformer` / `potentialOwner`. Assignment by a task listener is not detected. |
| `call-activity-called-element` | WARNING | A call activity's `calledElement` is a process in the same deployment or already deployed (latest version, same tenant or no tenant). Expressions and case calls are skipped. |
| `history-time-to-live` | WARNING | An executable process sets `operaton:historyTimeToLive`. |

Severities: `ERROR` rejects the deployment, `WARNING` is logged and reported but deploys, `OFF` skips the rule. `fail-on-warning` also rejects on warnings.

## Installation

Maven (embedded engine or Spring Boot):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.bpmn-lint</groupId>
  <artifactId>bpmn-lint-plugin</artifactId>
  <version>0.1.0</version>
</dependency>
```

**Plain engine**: register the plugin.

```java
BpmnLintPlugin plugin = new BpmnLintPlugin();
plugin.setSeverities("history-time-to-live=ERROR,element-name=OFF");   // optional
configuration.getProcessEnginePlugins().add(plugin);
```

or in `bpm-platform.xml` / `processEnginePlugins`:

```xml
<plugin>
  <class>io.github.kthoms.operaton.plugin.bpmnlint.BpmnLintPlugin</class>
  <properties>
    <property name="severities">history-time-to-live=ERROR</property>
  </properties>
</plugin>
```

**Spring Boot**: use the starter, which registers the plugin, binds the properties below, adds every `LintRule` bean and passes a `LintReportListener` bean to the plugin. Adding the starter switches the linting on with the default severities; `operaton.extensions.plugin.bpmn-lint.enabled=false` switches it off. A `LintRule` bean must not depend on engine beans (`RepositoryService` and the like): the plugin is part of the engine's configuration, so that would be a circular dependency.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.bpmn-lint</groupId>
  <artifactId>bpmn-lint-plugin-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

**Shared engine / distribution**: put `bpmn-lint-plugin.jar` into the engine's `lib/` and add the plugin class to `bpm-platform.xml`. The jar has no dependencies of its own.

## Usage

Deploy as usual. A model with errors fails the whole deployment (nothing is stored), the exception is a `BpmnLintException` (a `ProcessEngineException`) that carries the report:

```java
try {
    repositoryService.createDeployment().addClasspathResource("order.bpmn").deploy();
} catch (BpmnLintException e) {
    e.getReport().errors().forEach(f -> System.err.println(f));
}
```

```
BPMN lint rejected deployment 'order': 1 error(s), 1 warning(s)
[WARNING] user-task-assignment order.bpmn#approve: User task has no assignee, candidate users or candidate groups; nobody will find it in a task list.
[ERROR] service-task-implementation order.bpmn#charge: Service task has no implementation: set operaton:class, ...
```

All BPMN resources of one deployment (`*.bpmn`, `*.bpmn20.xml`) are linted together, so a call activity finds a process in the same deployment. Every finding is logged (logger `io.github.kthoms.operaton.plugin.bpmnlint.BpmnLintDeployer`): at `ERROR` when the deployment is rejected, at `WARN` otherwise (warnings, and errors with `fail-on-error=false`). If you set a `LintReportListener` (code, or a bean with the starter) it receives the whole report, errors and warnings, of every deployment with findings, before the deployment is accepted or rejected, for example to feed a metric. The report lists the findings in rule order (the order of the table above, then custom rules), per resource. A resource that is not parseable BPMN fails the deployment in every mode, also with `fail-on-error=false`. As the engine does, only processes with `isExecutable="true"` count: findings inside other processes are dropped (the engine does not deploy them), and they are not call targets.

```java
plugin.setReportListener((deploymentName, report) -> metrics.counter("bpmn.lint.findings").increment(report.findings().size()));
```

The plugin acts on deployments when they are created. A deployment that is loaded again from the database (engine restart, cache reload) is not linted again, and changing a rule does not re-check deployed models.

Own rules: implement `LintRule` (stateless, thread-safe) and register it as a Spring bean (starter), with `plugin.addRule(rule)`, or as a Java service in `META-INF/services/io.github.kthoms.operaton.plugin.bpmnlint.LintRule`:

```java
public class ProcessIdPrefixRule implements LintRule {
    public String id() { return "process-id-prefix"; }
    public String description() { return "Process ids start with 'acme-'."; }
    public Severity defaultSeverity() { return Severity.ERROR; }
    public void check(BpmnModelInstance model, LintContext context) {
        for (Process process : model.getModelElementsByType(Process.class)) {
            if (!process.getId().startsWith("acme-")) {
                context.report(process, "Process id '" + process.getId() + "' does not start with 'acme-'.");
            }
        }
    }
}
```

Its id is then available in the severity configuration like a built-in one. Rules, severities and the other settings are read when the engine starts (`preInit`); changing the plugin afterwards has no effect. A rule id that is not registered, a duplicate id, or a malformed severity fails the engine start.

Standalone, without an engine (needs `operaton-bpmn-model` on the classpath), for example in a unit test that guards the models of a module:

```java
BpmnLinter linter = BpmnLinter.builder().severity("history-time-to-live", Severity.ERROR).build();
LintReport report = linter.lint("order.bpmn", Files.newInputStream(Path.of("src/main/resources/order.bpmn")));
assertThat(report.errors()).as(report.format()).isEmpty();
```

Standalone, the timer rule has no engine to ask: it uses an approximation (durations through `javax.xml.datatype`, repeating intervals like `DurationHelper`, cron by field count, dates as `java.time` ISO date-time or date). It is stricter than the engine for partial dates such as `2026-12-31T23` and more lenient for an offset with a zone id such as `+01:00[Europe/Berlin]`; inside an engine the engine's own parsers decide. `linter.lint(Map<String, BpmnModelInstance>)` lints models that are deployed together; called with a single model, a call activity to another process is reported because that process is not in the run.

## Configuration

Plugin properties (bean properties of `BpmnLintPlugin`, usable in `bpm-platform.xml`) and, with the starter, `operaton.extensions.plugin.bpmn-lint.*`:

| Property | Default | Meaning |
|---|---|---|
| `enabled` (starter only) | `true` | Register the plugin. |
| `severities` | empty | Severity per rule id: `error`, `warning` or `off`. Plugin: one string `rule-id=ERROR,other-id=OFF`; starter: a map (`operaton.extensions.plugin.bpmn-lint.severities.history-time-to-live=error`). |
| `fail-on-error` / `failOnError` | `true` | Reject a deployment with ERROR findings; `false` only logs them (a rollout mode: see what would be rejected). BPMN that cannot be parsed is rejected in either mode. |
| `fail-on-warning` / `failOnWarning` | `false` | Reject a deployment with WARNING findings too. |
| `load-service-rules` / `loadServiceRules` | `true` | Load rules registered as Java services. |
| `reportListener` | none | `LintReportListener` that receives the whole report (errors and warnings) of every deployment with findings. No property: set it in code (`plugin.setReportListener(...)`), or with the starter define a `LintReportListener` bean. |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `BpmnLintPlugin` | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | parameter of the `preInit` hook, where the linter's deployer is added to `customPreDeployers` ahead of the engine's own | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.persistence.deploy.Deployer` | `BpmnLintDeployer` implements it: lints each new deployment before the engine stores it and rejects it on the configured findings | none: the public `DeploymentHandler` only decides which resources are deployed and detects duplicate deployments, so it cannot reject a deployment with a lint report | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.DeploymentEntity` | the deployment passed to `deploy`; its resources are linted | none: the deployer hook receives this entity; the public `Deployment` is not what the hook is given | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ResourceEntity` | the resources of the deployment (name and bytes), parsed as BPMN | none: the public `Resource` interface exists, but the hook reads the entities from `deployment.getResources()` | no (grandfathered) |
| `org.operaton.bpm.engine.impl.context.Context` | `Context.getCommandContext()` in `isDeployed`, to look up process definitions by key while the deployment command runs | partly: public `RepositoryService` process definition queries could answer the same question; not verified to behave the same inside the running deployment command | no (grandfathered) |
| `org.operaton.bpm.model.bpmn.impl.BpmnModelConstants` (static `OPERATON_NS`) | the `operaton` namespace URI, to read the `operaton:` attributes of BPMN elements in the rules | none: the constant exists only in this impl class (the public `Bpmn` class imports it too); a literal URI would copy it | no (grandfathered) |
| `org.operaton.bpm.engine.impl.calendar.CycleBusinessCalendar` | `EngineTimers` resolves `cycle` timer expressions with the engine's own calendar, so the lint verdict matches the engine's | none: the engine's business calendars are not in the public API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.calendar.DueDateBusinessCalendar` | the same for `dueDate` expressions | none: the engine's business calendars are not in the public API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.calendar.DurationBusinessCalendar` | the same for `duration` expressions | none: the engine's business calendars are not in the public API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionManager` | reached via `Context.getCommandContext().getProcessDefinitionManager()` (no import, caught by eye, not the `CODE-13` grep): looks up process definitions by key while the deployment command runs | partly: public `RepositoryService` process definition queries could answer the same question; not verified to behave the same inside the running deployment command | no (grandfathered) |

## Example

[`example/`](example/): an insurance claim intake process goes through a deployment pipeline; the draft is rejected with a precise report, the fixed model is deployed and run.

## Development

```bash
cd plugins/bpmn-lint   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl bpmn-lint-plugin -am verify -Doperaton.version=2.0.0   # another Operaton version
```

Design notes and decisions (best guesses):

- **Hook**: a `Deployer` in `ProcessEngineConfigurationImpl#customPreDeployers` (`ProcessEngineConfigurationImpl.java:2105-2121` in 2.1.6, `Deployer.deploy(DeploymentEntity)`), as in the dmn-xlsx plugin. The deployment cache runs it ahead of the engine's own deployers (`DeploymentCache.java:71`), and it acts only on new deployments. A `BpmnParseListener` was not used: it sees one process at a time while it is parsed (no view of the deployment for call activities), cannot see the raw model API (`operaton:*` attributes through typed getters), and an exception inside a parse listener surfaces as a parse problem of the engine's own parser rather than a lint report. The deployer parses the resources with the BPMN model API (`operaton-bpmn-model`, which the engine brings), so the same rules run standalone. The deployer changes nothing in the deployment.
- **Rule semantics** (best guesses, adjustable by severity): a converging gateway needs no name; `history-time-to-live` is a warning because an engine can configure a default time to live (an engine that enforces one fails the deployment itself); `async-before-external-call` treats every non-external service/send task as a possible call out; timer definitions are parsed with the engine's own business calendars when an engine is on the classpath (a table test compares the rule with the engine on every pinned Operaton version); `exclusive-gateway-conditions` duplicates what the engine refuses at parse time, but reports every flow together with the other findings; a process without `isExecutable` is not deployed by the engine for a new deployment and is therefore not checked.
- **Call activity resolution** inside the engine uses the process definition table (latest version, tenant of the deployment or no tenant), so a caller deployed after its callee (or in the same deployment) is fine.
- **Error model**: unparseable BPMN fails the deployment (`BPMN lint: cannot parse '<resource>'`) instead of being skipped; a rule that throws fails the deployment; configuration errors fail the engine start. Findings are never dropped, except those inside a process without `isExecutable="true"`, which the engine does not deploy either (see above).
- **Operaton namespace only**: attributes are read in `http://operaton.org/schema/1.0/bpmn`; models using another vendor namespace are linted as if the attribute were missing.
- **Not covered**: web service tasks, assignment by listeners, DMN/CMMN resources, re-linting already deployed models.
