# Bridge for CIB seven extensions

Lets the released Java extensions of the CIB seven Community Hub run unchanged on Operaton 2.x: the bridge
jars contain the CIB seven engine API, implemented over Operaton, and a process engine plugin that runs the
foreign plugins and delegates.

> **Incubating** (issue [#377](https://github.com/kthoms/operaton-extensions/issues/377)): no artifact is released
> yet (`0.1.0-SNAPSHOT`). The released Java extensions of the CIB seven Community Hub listed under
> [Compatibility](#compatibility) are verified on Operaton 2.0, 2.1 and 2.2; the remaining sections are written in the
> documentation task.

Not affiliated with, endorsed or sponsored by CIB software GmbH. CIB seven and Camunda are trademarks of their
respective owners, named only to describe compatibility.

## When to use

When a process application depends on a CIB seven Community Hub extension (mail, keycloak, reactor, bpm-data,
mockito, process-test-coverage, platform-scenario, jgiven) that has no Operaton counterpart. Where an Operaton
extension of this repository covers the need, use that one instead.

## Installation

No artifact is released yet. The coordinates will be:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.cibseven-bridge</groupId>
  <artifactId>cibseven-bridge-plugin</artifactId>
  <version>VERSION</version>
</dependency>
```

The Spring Boot starter is `cibseven-bridge-plugin-spring-boot-starter`, with the same groupId.

## Usage

Add the CIB seven extension jar (without the CIB seven engine) next to the bridge. In a Spring Boot application the
starter adds the bridge plugin to Operaton's engine and runs every CIB seven plugin bean (such as the plugin bean of
an extension's own auto-configuration); without Spring Boot, give the CIB seven plugins to `CibsevenBridgePlugin`
(`setForeignPlugins`) and put it in the engine's plugin list. The verification modules show each listed extension
wired this way. Known limit so far: a CIB seven delegate or listener class named in `camunda:class` must be
loadable when the process is deployed; a class that cannot be loaded then is left to Operaton, which fails at run
time as it does for any class it cannot load.

## Configuration

The Spring Boot starter is switched off with `operaton.extensions.plugin.cibseven-bridge.enabled=false`; the bridge has
no other properties. A CIB seven extension is configured as it documents it (its own properties or plugin setters).

## Compatibility

Compatible with all Java extensions of the CIB seven Community Hub, checked on 2026-12-23 on Operaton 2.0, 2.1 and
2.2, except `cibseven-bpm-engine-api` and `cibseven-dmn-engine-api` (the engine API artifacts, see "Not supported").
Each artifact below runs its own verification test, in a real embedded engine, on every declared minor; the entry
artifacts of an extension and every other released artifact of it (its Spring Boot starter, its runnable jar, its report
and Cucumber modules) are listed, each with the test that loads and uses it.

<!-- verified-extensions:begin (kept equal to verified-extensions.txt by ReadmeClaimMatchesVerificationTest) -->
- `org.cibseven.community.mail:cibseven-mail-core:2.2.0` (`MailVerificationTest`)
- `org.cibseven.community.mail:cibseven-mail-spring-boot-starter:2.2.0` (`MailStarterVerificationTest`)
- `org.cibseven.community.mail:cibseven-mail-extension-run:2.2.0` (`MailRunVerificationTest`)
- `org.cibseven.community.keycloak:cibseven-keycloak:2.2.1` (`KeycloakVerificationTest`)
- `org.cibseven.community.keycloak:cibseven-keycloak-all:2.2.1` (`KeycloakAllVerificationTest`)
- `org.cibseven.community.keycloak:cibseven-keycloak-run:2.2.1` (`KeycloakRunStarterVerificationTest`)
- `org.cibseven.community.keycloak:cibseven-keycloak-run:2.2.1` (`KeycloakRunVerificationTest`)
- `org.cibseven.community.data:cibseven-bpm-data:2.2.0` (`BpmDataVerificationTest`)
- `org.cibseven.community.mockito:cibseven-mockito:2.2.0` (`MockitoVerificationTest`)
- `org.cibseven.community.scenario:cibseven-platform-scenario-runner:2.0.0` (`ScenarioVerificationTest`)
- `org.cibseven.community.scenario:cibseven-platform-scenario-report:2.0.0` (`ScenarioReportVerificationTest`)
- `org.cibseven.community.scenario:cibseven-platform-scenario-cucumber:2.0.0` (`ScenarioCucumberVerificationTest`)
- `org.cibseven.community:cibseven-bpm-jgiven:2.2.0` (`JGivenVerificationTest`)
- `org.cibseven.community.reactor:cibseven-reactor-core:2.2.0` (`ReactorVerificationTest`)
- `org.cibseven.community.reactor:cibseven-reactor-spring:2.2.0` (`ReactorVerificationTest`)
- `org.cibseven.community.reactor:cibseven-reactor-eventbus:2.2.0` (`ReactorVerificationTest`)
- `org.cibseven.community.reactor:cibseven-reactor-spring-starter:2.2.0` (`ReactorVerificationTest`)
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-junit4-platform-7:2.2.0` (`ProcessTestCoverageVerificationTest`)
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-junit5-platform-7:2.2.0` (`ProcessTestCoverageVerificationTest`)
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-starter-platform-7:2.2.0` (`ProcessTestCoverageVerificationTest`)
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-core:2.2.0` (`ProcessTestCoverageVerificationTest`)
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-engine-platform-7:2.2.0` (`ProcessTestCoverageVerificationTest`)
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-junit5-common:2.2.0` (`ProcessTestCoverageVerificationTest`)
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-report-generator:2.2.0` (`ProcessTestCoverageVerificationTest`)
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-spring-test-common:2.2.0` (`ProcessTestCoverageVerificationTest`)
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-spring-test-platform-7:2.2.0` (`ProcessTestCoverageVerificationTest`)
<!-- verified-extensions:end -->

### Not supported

- except org.cibseven.community.cibseven-api:cibseven-bpm-engine-api: slimmed copy of the engine API: 341 of its 370 classes have the bridge's class names, so the two cannot share a class path
- except org.cibseven.community.cibseven-api:cibseven-dmn-engine-api: declares DmnDecisionResult and DmnDecisionTableResult, which the bridge also declares with a different shape; on one class path one copy shadows the other (AbstractMethodError or NoSuchMethodError)

### Not backed by the bridge

`DecisionService` and the DMN results: `DmnDecisionResult` and `DmnDecisionTableResult` are empty marker interfaces in the
bridge (declared only because the engine API's `DecisionService` and `DecisionsEvaluationBuilder` signatures name
them), so a CIB seven caller cannot read the result of evaluating a decision. None of the listed extensions calls
the decision service (`foreign-references.txt` names the type and `ProcessEngine#getDecisionService()` only).

### Outside the claim

REST clients need no bridge: they talk to the REST API and load no engine class.

<!-- rest-clients:begin -->
- `org.cibseven.community.rest-client:cibseven-engine-rest-client-openapi-java` — REST client
- `org.cibseven.community.rest-client:cibseven-engine-rest-client-openapi-springboot` — REST client
- `org.cibseven.community.rest-client:cibseven-engine-rest-client-complete-springboot-starter` — REST client
- `org.cibseven.community.rest-client:cibseven-engine-rest-client-root` — REST client
<!-- rest-clients:end -->

The Python external task client (`cibseven-external-task-client-python3`) is a REST client too, and not a Maven artifact.

Of the repositories of the hub that hold extensions (`community-hub-extension-example` is a template, the others
are infrastructure, documentation and charts), these have no release by the CIB seven Community Hub (no CIB seven
artifact on Maven Central): `cibseven-custom-batch` (its artifacts are Camunda 7.21 ones in the Camunda Community Hub namespace), `cibseven-camel-common` (the Camunda namespace, last released 2020), `cibseven-process-instance-migrator` (unreleased; groupId `com.jeevision.bpm`) and `cibseven-extension-collection` (no release).

Tooling that never loads the engine API (no class of the 2.2.0 jar references `org.cibseven.bpm.engine`, checked on 2026-12-23): the report aggregators and the Sonar plugin of process-test-coverage run in Maven, Gradle and SonarQube.

<!-- no-engine-tooling:begin -->
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-report-aggregator-maven-plugin` — no reference to org.cibseven.bpm.engine
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-report-aggregator-gradle-plugin` — no reference to org.cibseven.bpm.engine
- `org.cibseven.community.process_test_coverage:sonar-cibseven-process-test-coverage-plugin` — no reference to org.cibseven.bpm.engine
<!-- no-engine-tooling:end -->

POM-only artifacts (parents, roots, BOM) carry no code.

<!-- pom-only:begin -->
- `org.cibseven.community:release-parent`
- `org.cibseven.community:cibseven-bpm-jgiven-parent`
- `org.cibseven.community.cibseven-api:cibseven-api-parent`
- `org.cibseven.community.data:cibseven-bpm-data-parent`
- `org.cibseven.community.keycloak:cibseven-keycloak-root`
- `org.cibseven.community.mail:cibseven-mail-root`
- `org.cibseven.community.mail:cibseven-mail-extension-root`
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-bom`
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-parent`
- `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-root`
- `org.cibseven.community.reactor.project:cibseven-reactor-root`
- `org.cibseven.community.reactor.project:cibseven-reactor-extension-root`
- `org.cibseven.community.reactor.project:cibseven-reactor-example-root`
- `org.cibseven.community.scenario.project:cibseven-platform-scenario-root`
<!-- pom-only:end -->

Example and cross-version test modules of the extensions' own builds, published with them; they are not extensions to install.

<!-- examples:begin -->
- `org.cibseven.community.keycloak.examples:cibseven-keycloak-examples`
- `org.cibseven.community.keycloak.examples:cibseven-keycloak-examples-sso-kubernetes`
- `org.cibseven.community.reactor.example:cibseven-reactor-example-bpmn-execution-listener`
- `org.cibseven.community.reactor.example:cibseven-reactor-example-bpmn-task-listener`
- `org.cibseven.community.reactor.example:cibseven-reactor-example-cmmn-task-listener`
- `org.cibseven.community.reactor.example:cibseven-reactor-example-spring-plugin`
- `org.cibseven.community.reactor.example:cibseven-reactor-example-spring-starter`
- `org.cibseven.community.scenario.project:cibseven-platform-scenario-example`
- `org.cibseven.community.scenario.project:cibseven-platform-scenario-test`
- `org.cibseven.community.scenario.project:cibseven-platform-scenario-test-7.0`
- `org.cibseven.community.scenario.project:cibseven-platform-scenario-test-7.1`
- `org.cibseven.community.scenario.project:cibseven-platform-scenario-test-7.10`
- `org.cibseven.community.scenario.project:cibseven-platform-scenario-test-7.12`
- `org.cibseven.community.scenario.project:cibseven-platform-scenario-test-7.4`
- `org.cibseven.community.scenario.project:cibseven-platform-scenario-test-7.5`
- `org.cibseven.community.scenario.project:cibseven-platform-scenario-test-7.6`
- `org.cibseven.community.scenario.project:cibseven-platform-scenario-test-7.7`
<!-- examples:end -->

## Example

[`example/`](example/): under construction.

## Development

```bash
cd plugins/cibseven-bridge   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

Modules (the folder is the artifactId):

| Module | Released | Contains |
|---|---|---|
| `cibseven-bridge-plugin` | yes | the CIB seven engine API over Operaton, the engine plugin |
| `cibseven-bridge-plugin-connect` | yes | CIB seven connect support |
| `cibseven-bridge-plugin-spring` | yes | Spring support |
| `cibseven-bridge-plugin-spring-boot-starter` | yes | auto-configuration and property binding only |
| `cibseven-bridge-plugin-test` | yes | CIB seven test helper support |
| `cibseven-bridge-plugin-verification`, `-verification-mail`, `-data`, `-scenario`, `-reactor`, `-coverage`, `-keycloak` | no | test-only: one module per extension family, so their auto-configurations, service entries and static registries never share a classpath |
| `example` | no | runnable example |

The foreign engine (`org.cibseven.bpm:cibseven-engine*`, `cibseven-bpm-junit5`, `org.cibseven.bpm.springboot:*`)
is banned from every module but the verification modules by the Enforcer rule `ban-foreign-engine`, and
each released module's `NoForeignEngineOnClasspathTest` checks the test classpath on every build.

The `## Internal API` list below is derived mechanically from the published modules (core, connect, Spring, Spring
Boot starter, test): every `org.operaton.**.impl.*` type their compiled classes refer to, plus every one their
sources name; `ReadmeInternalApiTest` (verification module) fails the build when the list and the code differ.

### Sources and attribution

The API declarations derive from CIB seven 2.2.0 (tag `v2.2.0`, Apache-2.0); see [NOTICE](NOTICE). The CIB seven
version is mirrored in `cibseven.version` of the aggregator POM; Dependabot ignores `org.cibseven.*` because
the mirrored and the verified versions are pinned facts, changed only by regenerating and re-verifying.

### Convention exceptions

Facade types live in the foreign packages (`org.cibseven.**`) inside the bridge jars, a second package root
beside `io.github.kthoms.operaton.plugin.cibsevenbridge`
([module-structure.md](../../docs/conventions/module-structure.md)). Any Operaton `impl` type may be used, as
whitelisted for `*-bridge` plugins in [internal-api.md](../../docs/conventions/internal-api.md).

## Internal API

The Operaton `impl` types production code uses (hand-written and generated, in the published modules), per
package. Almost all appear because the CIB seven API itself declares them (callbacks such as `ProcessEnginePlugin`,
`BpmnParseListener`, `CommandContext`, the parse model): the bridge pairs each with Operaton's. The hand-written
code adds `BuiltinExceptionCode` (the default error code), `EnsureUtil` (the `BpmnError` setters) and the typed value
implementations (file and object values keep their state). The engine wiring (`CibsevenBridgePlugin` and
`cibsevenbridge.internal`) adds what swapping CIB seven delegates needs: the class-delegate and delegate-expression
behaviours and listeners it subclasses or rebuilds (`ClassDelegate*`, `DelegateExpression*`,
`ServiceTask*ActivityBehavior`, `CallActivityBehavior`), the parse model it reads (`BpmnParse` constants,
`FieldDeclaration`, `FixedValue`, `TaskDefinition`, `CoreModelElement`, `UserTaskActivityBehavior`,
`HumanTaskActivityBehavior`), `ClassDelegateUtil`, `ReflectUtil` and `ClassLoaderUtil` (instantiating delegate
classes as the engine does, and looking them up at deployment with the engine's class loaders without initializing them), and `JuelExpressionManager` (its expression factory is wrapped so method expressions pass CIB seven
arguments; the current factory is read from its protected `expressionFactory` field, which has no getter, by
reflection; the engine fails to start, naming the field, where that read is refused). A CIB seven identity provider
(`setIdentityProviderSessionFactory`) adds the identity types: Operaton's `ReadOnlyIdentityProvider`, whose queries
the bridge implements as subclasses of Operaton's `UserQueryImpl`, `GroupQueryImpl` and `TenantQueryImpl` that copy
the criteria, the paging (`Page`, `AbstractQuery`) and the orderings (`QueryOrderingProperty`, `Direction`, the
`*QueryProperty` constants) onto the provider's own query; the entities a provider builds (`UserEntity`,
`GroupEntity`, `AuthorizationEntity`), the `AuthorizationManager` of the command context, `IdentityProviderException`
and `QueryMaxResultsLimitUtil` (the engine's query result limit on a CIB seven query, as in CIB seven); Operaton's `CaseExecutionState`, whose state codes and names the hand-written CIB seven `CaseExecutionState` constants carry. The facades over the parse objects a CIB seven parse or transform listener receives
(`ActivityImpl`, `TransitionImpl`, `ProcessDefinitionEntity`, `CmmnActivity`, `CmmnCaseDefinition`, `Element`, and
through them `TaskDefinition` and the activity behaviours, `ActivityBehavior` and `CmmnActivityBehavior` among them)
use those types' public members only; the engine's plugin list is shown to CIB seven code with Operaton's
`CompositeProcessEnginePlugin` (the Spring Boot starter's composite of the plugin beans) as a CIB seven composite.
The CIB seven configuration classes an extension instantiates or subclasses (`StandaloneInMemProcessEngineConfiguration`)
are built over Operaton's `StandaloneInMemProcessEngineConfiguration` (subclassed, so the extension's `init()` runs
inside Operaton's); the test support reads a `camunda.cfg.xml` as Operaton's `BeansConfigurationHelper` does, with its
`SpringBeanFactoryProxyMap`. A CIB seven event handler that subclasses `CompensationEventHandler` reaches Operaton's;
the compensation boundary event is read under Operaton's `BpmnProperties` key, and the execution of the current
`BpmnExecutionContext` is shown as a CIB seven `ExecutionEntity` (its engine services only).

- `org.operaton.bpm.engine.impl`: `AbstractQuery`, `Direction`, `GroupQueryImpl`, `GroupQueryProperty`, `Page`, `ProcessDefinitionQueryImpl`, `ProcessEngineImpl`, `QueryOrderingProperty`, `TenantQueryImpl`, `TenantQueryProperty`, `UserQueryImpl`, `UserQueryProperty`
- `org.operaton.bpm.engine.impl.bpmn.behavior`: `CallActivityBehavior`, `ClassDelegateActivityBehavior`, `ServiceTaskDelegateExpressionActivityBehavior`, `ServiceTaskJavaDelegateActivityBehavior`, `UserTaskActivityBehavior`
- `org.operaton.bpm.engine.impl.bpmn.helper`: `BpmnProperties`
- `org.operaton.bpm.engine.impl.bpmn.listener`: `ClassDelegateExecutionListener`, `DelegateExpressionExecutionListener`
- `org.operaton.bpm.engine.impl.bpmn.parser`: `BpmnParse`, `BpmnParseListener`, `FieldDeclaration`
- `org.operaton.bpm.engine.impl.calendar`: `DurationHelper`
- `org.operaton.bpm.engine.impl.cfg`: `AbstractProcessEnginePlugin`, `CompositeProcessEnginePlugin`, `ProcessEngineConfigurationImpl`, `ProcessEnginePlugin`, `SpringBeanFactoryProxyMap`, `StandaloneInMemProcessEngineConfiguration`
- `org.operaton.bpm.engine.impl.cmmn.behavior`: `CmmnActivityBehavior`, `HumanTaskActivityBehavior`
- `org.operaton.bpm.engine.impl.cmmn.execution`: `CaseExecutionState`
- `org.operaton.bpm.engine.impl.cmmn.listener`: `ClassDelegateCaseExecutionListener`, `DelegateExpressionCaseExecutionListener`
- `org.operaton.bpm.engine.impl.cmmn.model`: `CmmnActivity`, `CmmnCaseDefinition`, `CmmnSentryDeclaration`
- `org.operaton.bpm.engine.impl.cmmn.transformer`: `CmmnTransformListener`
- `org.operaton.bpm.engine.impl.context`: `BpmnExecutionContext`, `Context`
- `org.operaton.bpm.engine.impl.core.instance`: `CoreExecution`
- `org.operaton.bpm.engine.impl.core.model`: `CallableElement`, `CoreModelElement`, `PropertyKey`
- `org.operaton.bpm.engine.impl.core.variable.mapping`: `IoMapping`
- `org.operaton.bpm.engine.impl.el`: `Expression`, `ExpressionManager`, `FixedValue`, `JuelExpressionManager`
- `org.operaton.bpm.engine.impl.errorcode`: `BuiltinExceptionCode`
- `org.operaton.bpm.engine.impl.event`: `CompensationEventHandler`, `EventHandler`
- `org.operaton.bpm.engine.impl.identity`: `Account`, `Authentication`, `IdentityProviderException`, `ReadOnlyIdentityProvider`
- `org.operaton.bpm.engine.impl.interceptor`: `Command`, `CommandContext`, `CommandExecutor`, `Session`, `SessionFactory`
- `org.operaton.bpm.engine.impl.mock`: `Mocks`
- `org.operaton.bpm.engine.impl.persistence.entity`: `AuthorizationEntity`, `AuthorizationManager`, `EventSubscriptionEntity`, `ExecutionEntity`, `GroupEntity`, `JobEntity`, `ProcessDefinitionEntity`, `TimerEntity`, `UserEntity`
- `org.operaton.bpm.engine.impl.pvm.delegate`: `ActivityBehavior`, `ActivityExecution`
- `org.operaton.bpm.engine.impl.pvm.process`: `ActivityImpl`, `ProcessDefinitionImpl`, `ScopeImpl`, `TransitionImpl`
- `org.operaton.bpm.engine.impl.task`: `TaskDefinition`
- `org.operaton.bpm.engine.impl.task.listener`: `ClassDelegateTaskListener`, `DelegateExpressionTaskListener`
- `org.operaton.bpm.engine.impl.test`: `TestHelper`
- `org.operaton.bpm.engine.impl.util`: `ClassDelegateUtil`, `ClassLoaderUtil`, `ClockUtil`, `EnsureUtil`, `QueryMaxResultsLimitUtil`, `ReflectUtil`
- `org.operaton.bpm.engine.impl.util.xml`: `Element`, `Namespace`
- `org.operaton.bpm.engine.impl.variable`: `VariableDeclaration`
- `org.operaton.bpm.engine.impl.variable.listener`: `ClassDelegateCaseVariableListener`, `DelegateExpressionCaseVariableListener`
- `org.operaton.bpm.engine.variable.impl.value`: `FileValueImpl`, `ObjectValueImpl`
- `org.operaton.bpm.model.cmmn.impl.instance`: `CasePlanModel`
- `org.operaton.connect.impl`: `AbstractConnector`, `AbstractConnectorRequest`, `AbstractConnectorResponse`, `AbstractRequestInvocation`

The list is derived from the code, not kept by hand: `ReadmeInternalApiTest` in `cibseven-bridge-plugin-verification`
collects the types from the compiled classes of every published module (their constant pools, so a type reached only
through a member chain such as a call's return type counts) and from their sources (a compile-time constant leaves no
reference in the class file), and fails when this list differs; update the list from its failure message.

Types the code refers to without naming them in its source: `ProcessDefinitionQueryImpl` (the facade of a CIB seven
process definition query), `CoreExecution` (the current execution of Operaton's `Context`), `CallableElement` and
`Namespace` (read by the delegate swap and the field declarations at parse time), `Account` (the identity service's
user account calls), `ProcessDefinitionImpl` (an activity's process definition). `PropertyKey` is the key type of
the `BpmnProperties` the compensation event handler reads. The connect module subclasses Operaton connect's
`AbstractConnector`, `AbstractConnectorRequest`, `AbstractConnectorResponse` and `AbstractRequestInvocation` to run
CIB seven connectors in Operaton's registry. The test module (`cibseven-bridge-plugin-test`) uses
`org.operaton.bpm.engine.impl.mock.Mocks`: the registry behind CIB seven's `org.cibseven.bpm.engine.test.mock.Mocks`,
which the CIB seven mockito extension registers its mocks in.

The test support (`ProcessEngineRule`, `ProcessEngineExtension`) uses `TestHelper` (Operaton's own engine lookup, the
`@Deployment` setup and teardown, the clean-database check and the id generator reset), the CIB seven platform-scenario
runner reads the clock (`ClockUtil`), the timer duration of a catch event (`DurationHelper`) and the handler type and
configuration of a job (`JobEntity`, `TimerEntity`, which the bridge hands out as facades of Operaton's job entities).

### Test support notes

- The engine of `ProcessEngineRule` and `ProcessEngineExtension` is built once per configuration resource (default
  `camunda.cfg.xml`, an Operaton or a CIB seven engine configuration in Spring beans XML, so `spring-beans` is on the
  test classpath),
  with the bridge plugin added, and stays in the `ProcessEngines` registry for the life of the JVM: neither closes it.
  After each test, including a failing one, the deployment is deleted and the id generator and the clock are reset; a
  failing cleanup is reported and does not leave the clock set.
- A CIB seven configuration class (`StandaloneInMemProcessEngineConfiguration`, `SpringProcessEngineConfiguration`,
  or an extension's subclass of one) is built over its Operaton counterpart. Backed, through the setters (and so in
  `camunda.cfg.xml`) and as protected fields a subclass writes before `super.init()`: `processEngineName`, `jdbcUrl`,
  `databaseSchemaUpdate`, `jobExecutorActivate`, `history`, `enforceHistoryTimeToLive`, `authorizationEnabled`,
  `adminUsers`, `adminGroups`, the custom pre and post BPMN parse listeners and CMMN transform listeners,
  `customEventHandlers` and `processEnginePlugins` (CIB seven plugins run through the bridge plugin, Operaton plugins
  join Operaton's list). A write to any other protected configuration field fails when the engine is built, naming
  the field (`not implemented in the CIB seven bridge: ProcessEngineConfiguration#mailServerHost`), also when the
  subclass writes it after `super.init()`.
- CIB seven process-test-coverage 2.2.0 runs on the bridge with its `ProcessCoverageInMemProcessEngineConfiguration`
  named in `camunda.cfg.xml` and one of its starters (`process-test-coverage-junit5-platform-7`,
  `-junit4-platform-7`, `-starter-platform-7`). Its Spring test listener is a Kotlin class: Spring instantiates it
  only with `org.jetbrains.kotlin:kotlin-reflect` on the test classpath (without it the listener is skipped and the
  test fails with "Coverage state must be initialized").
- `org.cibseven.bpm.engine.impl.test.TestHelper` is backed for what released extensions call: `annotationDeploymentSetUp`
  (the overload with a `@Deployment`), `annotationDeploymentTearDown`, `deleteDeployment` and `getProcessEngine(String)`
  (the platform-scenario Cucumber plugin uses all four); its other static members are absent (`NoSuchMethodError`).
- JUnit 4 (`junit:junit`, EPL-1.0) is an optional dependency of `cibseven-bridge-plugin`: it is only needed by tests
  that use `ProcessEngineRule`, and those have JUnit 4 already. It is never pulled in transitively.
