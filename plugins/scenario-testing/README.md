# Scenario Testing

Runs a process from start to end against scenarios that define how each wait state behaves, then asserts the path taken, including deferred actions and time jumps.

## When to use

Use it to test the path of a BPMN process as a story: "when the process waits at *Review order*,
approve it; when it waits for the shipment, confirm it two hours later; when nobody confirms, let
three days pass". You describe the behaviour of every wait state (user task, receive task, message,
signal and timer catch events, event-based gateway, external tasks, call activities, conditional
events) and the scenario runner drives the process to its end, in the right order, on a simulated
clock: timers fire without waiting, and actions can be deferred by a period (`defer("PT30M", ...)`).
You then assert which activities ran, were completed or were cancelled.

A wait state without an action fails the run with the activity and its type
(`... waits at an unexpected UserTask 'review'.`), so a model change that adds a wait state breaks
the scenario instead of passing silently.

Not for: unit tests of a single delegate (plain JUnit), tests that need real time or a running job
executor, or measuring which model elements the tests reach (use
[process-test-coverage](../process-test-coverage/)). Verified with JUnit 5; JUnit 4 is not tested.

## Installation

A test dependency; the engine is provided by your project.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.scenario-testing</groupId>
  <artifactId>scenario-testing-plugin</artifactId>
  <version>0.1.0</version>
  <scope>test</scope>
</dependency>
```

- **Plain engine / JUnit 5**: the dependency above plus `operaton-bpm-junit5` and a mocking library
  such as Mockito (the examples use `mock(ProcessScenario.class)`; hand-written implementations of
  `ProcessScenario` work as well). The runner finds the engine in `ProcessEngines` when exactly one
  is registered, which is the case with Operaton's `ProcessEngineExtension`.
- **Spring Boot**: there is no starter (see [Development](#development)). Inject the `ProcessEngine`
  and pass it with `.engine(processEngine)`. Switch the job executor off in tests
  (`operaton.bpm.job-execution.enabled=false`), because scenarios fire jobs themselves.
- **Shared engine / distribution**: not applicable, this is a test library.

## Usage

```java
@SpringBootTest(properties = "operaton.bpm.job-execution.enabled=false")
class OrderTest {

    @Autowired
    ProcessEngine engine;

    ProcessScenario order = mock(ProcessScenario.class);
    ProcessScenario notification = mock(ProcessScenario.class);

    @Test
    void paidAndShipped() {
        when(order.waitsAtServiceTask("chargePayment")).thenReturn(task -> task.complete(Map.of("paid", true)));
        when(order.waitsAtEventBasedGateway("awaitShipment")).thenReturn(gateway ->
                gateway.defer("PT6H", () -> gateway.getEventSubscription("shipmentConfirmed").receive()));
        // the call activity runs the process customer-notification with its own scenario
        when(order.runsCallActivity("notifyCustomer")).thenReturn(Scenario.use(notification));
        when(notification.waitsAtServiceTask("sendConfirmation")).thenReturn(task -> task.complete());

        Scenario run = Scenario.run(order)
                .startByKey("order-fulfilment", Map.of("sku", "monitor", "quantity", 2, "amount", 300))
                .engine(engine)
                .execute();

        verify(order).hasCompleted("chargePayment");
        verify(order, never()).hasStarted("cancelOrder");
        assertThat(run.instance(order)).isNotNull();
    }
}
```

The model is the one of the [example](example/) (it uses Spring beans as delegates, so the test runs on
the Spring Boot engine); a process without delegates and call activities needs only the stubs of its
own wait states, on a plain `ProcessEngineExtension`.

### Wait states and their actions

`ProcessScenario` has one method per wait state; the action it returns receives a delegate to act on.

| `ProcessScenario` method | Wait state | The delegate can |
|---|---|---|
| `waitsAtUserTask` | user task | `complete`, `handleBpmnError`, `handleEscalation`, read and set task properties |
| `waitsAtReceiveTask`, `waitsAtMessageIntermediateCatchEvent`, `waitsAtSignalIntermediateCatchEvent` | receive task, message and signal catch events | `receive()` / `receive(variables)` |
| `waitsAtTimerIntermediateEvent` | timer catch event | nothing needed: the timer fires on the simulated clock; the action may do something meanwhile |
| `waitsAtEventBasedGateway` | event-based gateway | `getEventSubscription(activityId).receive()` to take a branch; do nothing to let the timer branch win |
| `waitsAtServiceTask`, `waitsAtSendTask`, `waitsAtBusinessRuleTask`, `waitsAtMessageIntermediateThrowEvent`, `waitsAtMessageEndEvent` | external tasks (`operaton:type="external"`) | `complete`, `handleBpmnError` |
| `waitsAtConditionalIntermediateEvent` | conditional catch event | set the variables that fulfil the condition |
| `runsCallActivity` | call activity | return `Scenario.use(subScenario)` to run the called process with its own scenario |
| `waitsAtMockedCallActivity` | call activity of a process mocked with `withMockedProcess(key)` | `complete`, `handleBpmnError`, `handleEscalation` |

Service tasks implemented as Java delegates are not wait states: they run inside the engine. All
delegates are `Deferrable`: `defer(period, action)` runs the action after an ISO-8601 period on the
simulated clock, unless the activity is gone by then (completed, cancelled by a boundary timer).
Callbacks `hasStarted`, `hasFinished`, `hasCompleted` and `hasCanceled` report every activity of the
run; stub them with `doAnswer` or verify them in order with `inOrder`.

### Starting and running

| Call | Meaning |
|---|---|
| `Scenario.run(scenario).startByKey(key[, businessKey][, variables])` | start by process definition key |
| `.startByMessage(name[, variables])` | start by message |
| `.startBy(ProcessStarter)` | start by your own code |
| `.fromBefore(activityId)` / `.fromAfter(activityId)` | start at an activity instead of the start event |
| `.withMockedProcess(key)` | deploy a stand-in process (start, one wait state, end) for the run |
| `.engine(processEngine)` | use this engine (needed when several are registered) |
| `.run(otherScenario)` | add another process instance to the same run |
| `.execute()` | run; returns the `Scenario` (`instance(s)`, `instances(s)`) |

The run starts the clock at "now" (at half a second), jumps it to the next due action or job, and
resets it at the end. A `Scenario.run(...)` can be executed once.

## Configuration

There is no configuration: no properties, no registration. Behaviour is chosen per scenario in code.

Logging: the runner logs the story of the run (started, acting on, fast-forwarding, completed,
canceled) through SLF4J under the logger `io.github.kthoms.operaton.plugin.scenariotesting`; `INFO` shows the
actions and time jumps, `DEBUG` adds started activities and executed jobs.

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
| `org.operaton.bpm.engine.impl.calendar.DurationHelper` | `Time.dateAfter(period)` computes the date that an ISO-8601 duration reaches, for the simulated time jumps of a scenario. | None found in the public engine API (no public duration class in the 2.0.0 sources). `java.time` parses either the date part (`Period`) or the time part (`Duration`) of an ISO period, not both. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | `ScenarioImpl` reads the engine's history level to refuse runs below `activity`. This is not a lifecycle hook. | `ManagementService.getHistoryLevel()` (public) returns the level as an `int` and would serve the comparison; not used. | yes |
| `org.operaton.bpm.engine.impl.history.HistoryLevel` | The level compared with `HISTORY_LEVEL_ACTIVITY`; its name is given in the refusal message. | `ManagementService.getHistoryLevel()` (public) returns the level as an `int`, which carries no name for the message. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.JobEntity` | `JobExecutable` and `Executable.Jobs` cast a public `Job` to read its job handler type and raw configuration, to choose how the runner drives the job and to log it. | None found: the public `Job` interface has no job handler type, and the runner dispatches on it. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.ClockUtil` | `Time` reads and sets the engine's clock, which moves the scenario in simulated time. | None found: the public engine API has no clock (no clock class in the 2.0.0 sources). | no (grandfathered) |

## Example

[`example/`](example/): scenario tests of an order fulfilment process (stock reservation, review of
high-value orders, payment as external task, shipment confirmation raced against a three-day timeout,
a notification call activity) on the Spring Boot engine and PostgreSQL. Run them with
`./mvnw verify` in the extension's root, `plugins/scenario-testing` (Docker required).

## Development

```bash
cd plugins/scenario-testing   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl scenario-testing-plugin -am verify -Doperaton.version=2.1.6
```

The tests run real scenarios on an embedded engine (H2) for every wait state type, timers with
deferred actions and the simulated clock, call activities with sub-scenarios and mocked call
activities, and the failure messages.

Decisions and best guesses:

- The API (`Scenario`, `ProcessScenario`, `act`, `defer`, `delegate`, `run`) is the original's, with
  the packages moved to `io.github.kthoms.operaton.plugin.scenariotesting`; the original's `impl` is
  `internal`. A scenario written for camunda-platform-scenario ports by changing imports.
- Reworked while porting: no static mutable state (the deferred-action registry belongs to one
  run, log indentation is per thread), wait state and job executables are created by a `switch`
  instead of reflection, the runtime feature probing for old Camunda versions is gone, and the
  delegates implement the interfaces of Operaton 2 (`Task`, `ExternalTask`, `Execution`).
- Dropped from the original: the `cucumber`, `report` and `deprecated` modules and its version-specific
  test suites; only the `runner` module is ported.
- No Spring Boot starter: there is nothing to configure or register, so a starter would only be an
  empty dependency. Spring users pass the engine with `.engine(...)`.
- Not verified: using the scenarios together with `operaton-bpm-assert` (no released version of it
  is available for 2.0 to 2.2 in the build; the runner does not depend on it).

Known limitations: the engine needs history level `activity` or higher, because the runner follows the process
through the history (a run on level `none` fails with an exception); the simulated clock is `ClockUtil`,
which is global to the JVM, so scenarios must not run in parallel; the job executor of the engine under test must be off; the runner supports the
default engine id generators (numeric or UUID ids).

### Sources and attribution

The runner is ported from
[camunda-community-hub/camunda-platform-scenario](https://github.com/camunda-community-hub/camunda-platform-scenario)
(Apache-2.0, module `runner`), adapted to Operaton and reworked as described above. Ported files carry
the original license and a `Ported from` line; see [NOTICE](NOTICE).
