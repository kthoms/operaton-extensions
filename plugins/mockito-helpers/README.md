# Mockito Helpers

Registers Mockito mocks of delegates, listeners, call activities and fluent query results in the Operaton test expression resolver, so BPMN process tests run without the real services.

## When to use

Use it when you test a BPMN process on an embedded engine with JUnit 5 and want the process, not its
surroundings, under test: the JavaDelegates, ExecutionListeners and TaskListeners a model references as
`${bean}`, the processes its call activities call, and the services your own code queries
(`taskService.createTaskQuery()...`) are replaced by mocks that you describe in one line and verify
afterwards.

Not for: tests that need the job executor to run mocked delegates (see
[Limitations](#development)), or running a process against the real systems (use an integration test, as
the [example](example/) does for the same process).

## Installation

The artifact is a test dependency. The engine and JUnit are provided by your project; Mockito comes with
the artifact.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.mockito-helpers</groupId>
  <artifactId>mockito-helpers-plugin</artifactId>
  <version>0.1.0</version>
  <scope>test</scope>
</dependency>
```

No engine configuration is needed: Operaton's default expression manager and the Spring expression manager
of a Spring-managed engine (`@SpringBootTest`) both already resolve the mock registry that the helpers fill.
In a Spring-managed engine the registry is consulted ahead of the Spring beans, so a registered name shadows
the bean of that name, on the test thread only (call `Expressions.reset()` after the test, or use
`MockitoHelpersExtension`). There is no Spring Boot starter, because there is nothing to configure.

## Usage

```java
@ExtendWith(MockitoHelpersExtension.class)        // empties the registry before and after every test
class LoanApprovalTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @Test
    @Deployment(resources = "bpmn/loan-approval.bpmn")
    void lowRiskLoanIsApproved() {
        // a mock for every ${delegate}, execution listener and task listener of the model
        autoMock("bpmn/loan-approval.bpmn");
        getJavaDelegateMock("creditScoreDelegate").onExecutionSetVariable("creditScore", 780);

        // the process the call activity calls: a deployed stub
        registerCallActivityMock("risk-assessment")
                .onExecutionAddVariable("riskClass", "LOW")
                .deploy(engine.getProcessEngine());

        ProcessInstance loan = runtimeService.startProcessInstanceByKey("loan-approval", variables);

        verifyJavaDelegateMock("approveLoanDelegate").executed();       // exactly once
        verifyTaskListenerMock("reviewAssignmentListener").executedNever();
    }
}
```

**Delegates and listeners** (`DelegateExpressions`): `registerJavaDelegateMock(name | type)`,
`registerExecutionListenerMock`, `registerTaskListenerMock` return a fluent mock:

| Method | The mock, when executed |
|---|---|
| `onExecutionSetVariable(key, value)`, `onExecutionSetVariables(map)` | sets the variables |
| `onExecutionSetVariables(map1, map2, ...)` | sets `map1` on the first invocation, `map2` on the second; the last map repeats. The count belongs to the mock, as with Mockito's `thenReturn(a, b, c)` |
| `onExecutionThrowBpmnError(code[, message])` | throws a BpmnError (caught by an error boundary event) |
| `onExecutionThrowException(exception)` | throws the exception (a TaskListener wraps a checked one in a RuntimeException) |

`getJavaDelegateMock(name)` fetches a registered mock again; `getMock()` is the Mockito mock;
`verifyJavaDelegateMock(name)`, `verifyExecutionListenerMock`, `verifyTaskListenerMock` return a
verification whose `executed()`, `executed(times(n))` and `executedNever()` give the `ArgumentCaptor` of the
`DelegateExecution` or `DelegateTask`. `autoMock(resource | URL)` registers a mock for every
`delegateExpression` of a model, on service, send and business rule tasks, message event definitions and
listeners (Operaton namespace, and the legacy Camunda one). An expression that is not a plain `${beanName}`,
or a name used both as delegate and as listener, fails with a message: register that mock yourself.

**Any bean** (`Expressions`): `registerInstance(name, instance)`, `registerMockInstance(name | type)`,
`registerNewInstance`, `registerMockInstances(types...)`, `registerInstancesForFields(testInstance)`,
`registerMockInstancesForNestedTypes(class)`, `getRegistered(name | type)`. The name of a type is the value of
`@Component`, `@Service` or `@Named`, else the simple class name with a lower-case first letter
(`CreditScoreDelegate` becomes `creditScoreDelegate`).

**Called processes** (`ProcessExpressions.registerCallActivityMock(key)`): builds and deploys a stub process
with that key. Steps run in the order of the calls: `onExecutionSetVariables`, `onExecutionAddVariable(s)`,
`onExecutionDo(consumer)`, `onExecutionSendMessage(message[, businessKey])`,
`onExecutionWaitForMessage`, `onExecutionWaitForSignal`, `onExecutionWaitForTimerWithDuration` and
`...WithDate`, `onExecutionRunIntoError(throwable)`; the stub ends with `onExecutionThrowError(code)` or
`onExecutionThrowEscalation(code)`; the end is set once (a second call fails), which a boundary event on the call activity
catches. Describe all steps before `deploy(engine)`; a step added after the model was built fails. Delete the
deployment after the test, or let your engine extension clean up.

**Queries** (`QueryMocks`): `QueryMocks.mockTaskQuery(taskServiceMock)` makes
`taskService.createTaskQuery()` return a query mock whose fluent methods return itself; stub the result with
`.list(...)`, `.singleResult(...)`, `.count(n)`, `.listPage(result, first, max)`. Unstubbed, `list()` is empty,
`singleResult()` null and `count()` zero. There is a factory for 37 query types, for example
`mockProcessInstanceQuery(runtimeService)`, `mockHistoricProcessInstanceQuery(historyService)`,
`mockJobQuery(managementService)`, `mockUserQuery(identityService)`. The service must be a Mockito mock.

## Configuration

There are no configuration properties and no engine configuration. The only switch is registering
`MockitoHelpersExtension` (`@ExtendWith`) when you want the registry emptied around every test; without it
call `Expressions.reset()` yourself.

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
| `org.operaton.bpm.engine.impl.mock.Mocks` | `Expressions` registers mocks and test instances under names (`Mocks.register`), reads and resets them (`Mocks.get`, `Mocks.reset`), so `${name}` expressions in test BPMN resolve to them | none found: the public `ProcessEngineConfiguration` has no bean-registration method (checked in the 2.3.0-SNAPSHOT engine jar) | no (grandfathered) |

## Example

[`example/`](example/): a loan approval process with a call activity and credit-bureau delegates, tested in
isolation with the helpers and end to end against PostgreSQL.

## Development

```bash
cd plugins/mockito-helpers   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl mockito-helpers-plugin -am verify -Doperaton.version=2.1.6
```

Design:

- The registry is the engine's own `org.operaton.bpm.engine.impl.mock.Mocks` (an `impl` package, but
  identical in 2.0, 2.1 and 2.2). It is a thread-local map that the default expression manager resolves.
  Consequently mocks registered by a test are visible to the process that the test drives on the same
  thread, **not to the job executor**: drive asynchronous continuations with
  `managementService.executeJob(...)` in the test, or run them with the job executor off.
- The fluent mocks wrap a Mockito mock of `JavaDelegate`, `ExecutionListener` or `TaskListener`;
  `getMock()` returns it.
- The library keeps no static state of its own.

Decisions and best guesses:

- The original `camunda-platform-7-mockito` is ported in its core: delegate, listener and call activity mocks,
  `autoMock`, the registry helpers and the query mocks. A `ProcessEnginePlugin` that installs the mock
  expression manager is not needed: Operaton's default expression manager resolves the registry in all
  three tested minors (a test showed it), so there is none.
- Consecutive-invocation stubbing (`onExecutionSetVariables(a, b, c)`) counts invocations per mock, not per
  process instance, and stores no helper variable in the process (the original wrote a random-named process
  variable). `setVariables` on a call activity mock does not remove existing variables (the original's
  documentation said it replaced them; the engine's `setVariables` only updates); it equals `addVariables`.
- `autoMock` reads models with a hardened XML parser (no DOCTYPE) and fails loudly for expressions it cannot
  turn into a bean name, where the original registered whatever the regex returned.
- `QueryMocks` list and count are empty/zero by default (the original returned null for `list()`), and
  a non-mock service is refused. Query mocks whose service method takes arguments
  (`ActivityStatistics`, `HistoricActivityStatistics`) did not work in the original either and are left out.
- Bean names follow Spring's rule (`Introspector.decapitalize`), so `URLDelegate` stays `URLDelegate`.
- No Spring Boot starter: nothing to configure (see Installation).

Left out of the port (no Operaton counterpart, or outside the core): the `camunda-bpm-data`
`VariableFactory` overloads (a Camunda-community library without an Operaton port); the hand-written fakes
`DelegateExecutionFake`, `DelegateTaskFake`, `TaskFake`, `LockedExternalTaskFake`, `ProcessInstanceFake`,
`ProcessDefinitionFake`, the CMMN fakes; the service stub builders and verifications
(`RuntimeServiceStubBuilder`, `TaskServiceStubBuilder`, `*ServiceVerification`), the
`MessageCorrelationBuilder` mock; `CallActivityMockForSpringContext` and the Spring-bean based registry.

Known limitations: mocks are thread-local (above); `CallActivityMock` instances are not thread-safe; the
Mocks registry class is an engine `impl` class, so a future Operaton minor may move it (the build of every
declared minor would fail first).

### Sources and attribution

Ported from
[camunda-community-hub/camunda-platform-7-mockito](https://github.com/camunda-community-hub/camunda-platform-7-mockito)
(Apache-2.0, archived), adapted to `org.operaton`, JUnit 5 and Mockito 5 and reworked as described above.
Ported files carry the original license reference; see [NOTICE](NOTICE).
