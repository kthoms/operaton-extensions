# Process Test Coverage

Measures which BPMN flow nodes and sequence flows your process tests execute, asserts a minimum coverage and writes an HTML and JSON report.

## When to use

Use it when you test BPMN processes with Operaton's JUnit 5 `ProcessEngineExtension` and want to know
which paths of a model no test reaches, or want the build to fail when coverage drops below a
threshold. Coverage is computed per process definition, per test class and per test method.

Not for: measuring Java code coverage (use JaCoCo), measuring what happens in production (use
history or tracing), or JUnit 4 and Spring-managed engines (see [Development](#development)).

## Installation

The artifact is a test dependency; the engine and JUnit are provided by your project.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.process-test-coverage</groupId>
  <artifactId>process-test-coverage-plugin</artifactId>
  <version>0.1.0</version>
  <scope>test</scope>
</dependency>
```

- **Plain engine / JUnit 5** (the main use): the dependency above, plus `operaton-bpm-junit5` and
  JUnit Jupiter, which you already have when you use `ProcessEngineExtension`. Replace that extension
  by `ProcessTestCoverageExtension`; it installs the plugin itself.
- **Engine built elsewhere**: register `ProcessTestCoveragePlugin` in the engine configuration
  (`processEnginePlugins` in `operaton.cfg.xml`) and use `useProcessEngine(engine)` on the builder.
  The plugin records events only while a test run is active, so it is harmless otherwise.
- **Spring Boot / shared engine**: there is no starter; coverage is a test-time concern. See
  [Development](#development).

## Usage

```java
class InvoiceApprovalTest {

    @RegisterExtension
    static ProcessTestCoverageExtension coverage = ProcessTestCoverageExtension.newBuilder()
            .withMinimumCoverage(0.8)               // whole class, over all its test methods
            .withMinimumMethodCoverage(0.5)         // every method on its own (optional)
            .withMinimumMethodCoverage("smallInvoice", 0.6)   // one method (optional)
            .build();

    RuntimeService runtimeService;   // injected, as with ProcessEngineExtension

    @Test
    @Deployment(resources = "bpmn/invoice-approval.bpmn")
    void smallInvoice() { /* start the process, drive it */ }
}
```

- Register in a **static** field (or `@ExtendWith(ProcessTestCoverageExtension.class)`); an instance
  field is rejected with an `IllegalStateException`, because class coverage needs `@BeforeAll` and
  `@AfterAll`.
- The extension is a `ProcessEngineExtension`: use it instead of that extension, not next to it. It
  accepts the same options (`configurationResource`, `configurator`, `ensureCleanAfterTest`) and gets
  its own engine, closed after the class.
- Coverage of a process counts **flow nodes plus sequence flows** of the executable process; a node
  counts when the engine started it, a flow when it was taken. Only processes that were executed by
  the tests are included: a process that is deployed but never started does not lower the coverage.
  Call activities are covered in the called process's own model.
- `@ExcludeFromProcessCoverage` on a class or method removes it from coverage; process keys are
  excluded with `excludeProcessDefinitionKeys(...)`.
- A failed coverage assertion throws an `AssertionFailedError` that names the subject, the achieved
  and the required percentage, and the coverage of every process. A test method that fails or is
  aborted is not additionally judged on coverage. A minimum with no executed process fails.

### Report

After each test class, `target/process-test-coverage/<fully qualified class name>/` contains:

| File | Content |
|---|---|
| `index.html` | One page: choose "All tests" or a single test method, choose a process; covered elements are green, uncovered red, with percentages and the lists of elements |
| `coverage.json` | The same data: models (ids, BPMN XML), coverage per suite and per run, and every recorded event |

The page renders the BPMN with [bpmn-js](https://bpmn.io) loaded from a CDN (jsDelivr, pinned
version). Without network it shows the lists only. Point it to a mirror with `bpmnJs(scriptUrl,
cssUrl)`.

## Configuration

Builder methods of `ProcessTestCoverageExtension.newBuilder()`:

| Method | Default | Meaning |
|---|---|---|
| `withMinimumCoverage(double)` | none | Minimum class coverage, 0 to 1 |
| `withMinimumMethodCoverage(double)` | none | Minimum coverage of every test method |
| `withMinimumMethodCoverage(String, double)` | none | Minimum coverage of one test method (by method name) |
| `excludeProcessDefinitionKeys(String...)` | none | Process keys that are not recorded |
| `reportDirectory(Path)` | `target/process-test-coverage` | Where the per-class folders go (relative to the working directory) |
| `withoutReport()` | report is written | Skip HTML and JSON |
| `bpmnJs(String, String)` | jsDelivr `bpmn-js@17.11.1` | bpmn-js script and CSS URLs for the report |
| `configurationResource(String)`, `configurator(Consumer)`, `ensureCleanAfterTest(boolean)` | `operaton.cfg.xml` or in-memory H2 | As in `ProcessEngineExtension` |

System properties, used when the builder does not set the value (also for `@ExtendWith`):

| Property | Meaning |
|---|---|
| `operaton.process-test-coverage.minimum-coverage` | Minimum class coverage, 0 to 1; a malformed value fails the test class |
| `operaton.process-test-coverage.report-directory` | Report directory |
| `operaton.process-test-coverage.excluded-process-keys` | Comma separated process keys to exclude |

Plugin property (when registering `ProcessTestCoveragePlugin` yourself): `excludedProcessDefinitionKeys`
(list of keys).

## Compatibility

| Operaton | Verified |
|---|---|
| 2.2 | yes |
| 2.1 | yes |
| 2.0 | yes |

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener` | Interface of `CoverageParseListener`, registered in `preInit` through `getCustomPostBPMNParseListeners()`. It records each activity and sequence flow of a deployed process as coverable. | None found: the parse listener is the engine's hook at deployment. `RepositoryService.getBpmnModelInstance` (public) reads the model after deployment instead. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener` | Base class of `CoverageParseListener`, which overrides the parse callbacks for start events, end events, intermediate catch events and sequence flows. | None found: the same deployment hook as `BpmnParseListener`. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | Base class of `ProcessTestCoveragePlugin`. | `CODE-6` requires every plugin class to extend it; there is no public base class to extend instead. | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | The `preInit` parameter, where the plugin adds its parse listener and event handler. `ProcessTestCoverageExtension` also sets the plugin list and reads the plugin back from the configuration. | For the `preInit` parameter: pre-approved, no alternative, mandated by `CODE-6`. For the extension's uses: none found, `ProcessEngineConfiguration` (public) has no plugin-list or parse-listener accessor. | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | Element of the engine's plugin list; `ProcessTestCoverageExtension` appends `ProcessTestCoveragePlugin` to it. | `CODE-6` requires the plugin to be registered through `processEnginePlugins`; there is no public interface to register instead. | yes |
| `org.operaton.bpm.engine.impl.event.EventHandler` | Interface of `CompensationCoverageHandler`, added to the engine's custom event handlers in `preInit`. It records compensation boundary events. | None found: per the handler's Javadoc, compensation boundary events never run as activities, so an activity-based listener does not see them. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.event.CompensationEventHandler` | Base class of `CompensationCoverageHandler`; the handler overrides `handleEvent` and calls the base method. | None found: the same event hook as `EventHandler`. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.bpmn.helper.BpmnProperties` | The property key `COMPENSATION_BOUNDARY_EVENT`, under which the engine stores the boundary event on the attached activity. | None found: an engine-internal property key. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext` | The `handleEvent` parameter. The handler reads the repository service from its configuration to load the process model. | None found: the parameter type is fixed by `EventHandler.handleEvent`. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.EventSubscriptionEntity` | The `handleEvent` and `record` parameter; `getActivity()` gives the attached activity whose boundary event is recorded. | Partly: `EventSubscription.getActivityId()` (public) gives the id, not the activity whose property is read. None found for the entity. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity` | `CoverageExecutionListener` casts the `DelegateExecution` to read the process definition's key (`getProcessDefinition().getKey()`) as an in-memory field, with no repository round trip; the listener runs once per recorded flow-node and link, so this avoids a query per event. | A public alternative exists and is not used here: `execution.getProcessEngineServices().getRepositoryService().getProcessDefinition(id).getKey()`. The same listener already uses that repository service for `ProcessModel.load`, once per event, not once per execution. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity` | `CompensationCoverageHandler` casts `activity.getProcessDefinition()` to read the key, again as an in-memory field read with no repository round trip. | A public alternative exists and is not used here: `RepositoryService.getProcessDefinition(id).getKey()`, reachable from the handler's `CommandContext`. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.pvm.process.ActivityImpl` | The parse callbacks and `CompensationCoverageHandler` read the engine's activity: its id and its properties. | None found: the parse callbacks pass the engine's type. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.pvm.process.ScopeImpl` | Parse callback parameter: the scope that contains the parsed element. | None found: the parse callback passes the engine's type. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.pvm.process.TransitionImpl` | Parse callback parameter (`parseSequenceFlow`): the sequence flow being recorded. | None found: the parse callback passes the engine's type. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.xml.Element` | The BPMN XML element passed to each parse callback. | None found: the parse callback passes the engine's type. | no (grandfathered) |

## Example

[`example/`](example/): an invoice approval process whose tests together must execute every element;
dropping a test fails the build and the report shows the missing path. Run it with
`./mvnw verify` in the extension's root (`plugins/process-test-coverage`), then open
`example/target/process-test-coverage/.../index.html`.

## Development

```bash
cd plugins/process-test-coverage   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl process-test-coverage-plugin -am verify -Doperaton.version=2.1.6
```

Design:

- `ProcessTestCoveragePlugin` adds a `BpmnParseListener` that attaches an execution listener (`start`)
  to every activity and a `take` listener to every sequence flow, and a `CompensationEventHandler`
  that records compensation boundary events. Recorded events go to the plugin's thread-safe
  `CoverageCollector`, attributed to the active test run.
- The engine does not take the flow behind an event-based gateway and does not run link throw events;
  both are derived from the BPMN model when the following catch event starts.
- Elements of the model are read from the deployed definition when its first event arrives.

Decisions and best guesses:

- Java instead of the original's Kotlin; only JUnit 5 with Operaton's `ProcessEngineExtension`.
  JUnit 4, the Gradle/Maven report aggregators, the Sonar plugin and the Spring Boot starter of the
  original were left out (lean scope).
- No Spring Boot starter: engines in Spring Boot tests are created by the Spring context, which the
  JUnit extension cannot hook into cheaply. Register `ProcessTestCoveragePlugin` as a bean and read its
  `CoverageCollector` if you need that.
- The report is one self-contained HTML file using bpmn-js from a CDN instead of the original's
  bundled React application; there is no cross-class index page.
- The extension creates a private engine (random name) to be sure the plugin is installed; the
  original shared the default engine.
- Tests of one class must run sequentially (the active run is one per engine).

Known limitations: parallel test execution within a class; coverage of elements the engine never
announces (for example a boundary event that is only a compensation trigger is covered through the
compensation handler, other exotic constructs are untested); the report diagram rendering needs a
browser with network access to the CDN (not verified visually in this build, the data is covered by
tests).

### Sources and attribution

The listener design, the compensation handling, the model/coverage calculation and the extension
lifecycle are ported (translated from Kotlin to Java and reworked) from
[camunda-community-hub/camunda-process-test-coverage](https://github.com/camunda-community-hub/camunda-process-test-coverage)
(Apache-2.0, archived). Ported files keep the original copyright header; see [NOTICE](NOTICE).
