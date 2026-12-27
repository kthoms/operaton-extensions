# Bridge for CIB seven extensions

Lets the released Java extensions of the CIB seven Community Hub run unchanged on Operaton 2.x: the bridge
jars contain the CIB seven engine API, implemented over Operaton, and a process engine plugin that runs the
foreign plugins and delegates.

> **Incubating** (issue [#377](https://github.com/kthoms/operaton-extensions/issues/377)): no artifact is released
> yet (`0.1.0-SNAPSHOT`). The released Java extensions of the CIB seven Community Hub listed under
> [Compatibility](#compatibility) are verified on Operaton 2.0, 2.1 and 2.2.

Not affiliated with, endorsed or sponsored by CIB software GmbH. CIB seven and Camunda are trademarks of their
respective owners, named only to describe compatibility.

## When to use

When a process application depends on an extension of the CIB seven Community Hub (mail, keycloak, reactor, bpm-data,
mockito, process-test-coverage, platform-scenario, jgiven) that has no Operaton counterpart, and you want to run the
extension's released jar as it is, not a fork. Where an Operaton extension of this repository covers the need, use that one instead.

How it works: the bridge jars contain the CIB seven engine API (`org.cibseven.bpm.engine.**`), implemented over the
Operaton engine; a CIB seven extension, compiled against that API, finds its classes where it expects them. An
Operaton process engine plugin (`CibsevenBridgePlugin`) runs the extension's CIB seven plugins and swaps the delegates,
listeners and expressions that the extension's classes implement for wrappers Operaton can call. Objects cross the
boundary as facades over the Operaton object (a CIB seven `DelegateExecution` over an Operaton one) and the other way
as adapters over the CIB seven object, so the same engine object seen twice is `==` and `equals` while its facade lives.

When not to use it:

- **Never next to the real CIB seven engine.** The bridge jars declare the same classes; the build bans
  `org.cibseven.bpm:cibseven-engine*` in its own modules, and each extension is added without the foreign engine
  (see [Installation](#installation)).
- **REST clients and the Python client** talk to the REST API and load no engine class: they need no bridge.
- **An extension that is not in the verified list** may call a member of the CIB seven API that the bridge does not
  back: that call throws `UnsupportedOperationException("not implemented in the CIB seven bridge: <Type>#<method>")`, and a
  class the bridge does not declare fails to load. The bridge declares the public API of CIB seven 2.2.0 only.
- **Spin data format providers** are not bridged (no listed extension ships one); a CIB seven Spin value is converted at the
  engine boundary, with `cibseven-spin-*` as a library on the class path.

## Installation

No artifact is released yet; the coordinates will be (all with the groupId
`io.github.kthoms.operaton.plugin.cibseven-bridge`):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.cibseven-bridge</groupId>
  <artifactId>cibseven-bridge-plugin</artifactId>
  <version>VERSION</version>
</dependency>
```

| Artifact | Add it when |
|---|---|
| `cibseven-bridge-plugin` | always: the CIB seven engine API over Operaton, the engine plugin, `ProcessEngineRule` (JUnit 4) |
| `cibseven-bridge-plugin-spring-boot-starter` | the application is a Spring Boot application: runs the CIB seven plugin beans and defines the CIB seven views of the engine and its services |
| `cibseven-bridge-plugin-connect` | an extension provides CIB seven connectors (mail): they are registered in Operaton's connector registry |
| `cibseven-bridge-plugin-spring` | CIB seven's Spring classes are used (`SpringProcessEngineConfiguration`, `SpringProcessEnginePlugin`); the starter brings it |
| `cibseven-bridge-plugin-test` | test scope: `ProcessEngineExtension` (JUnit 5) and `Mocks`, for the CIB seven test extensions (bpm-data, mockito, platform-scenario, jgiven, process-test-coverage) |

Plain engine: the dependency above, the CIB seven extension, and the bridge plugin in the engine's plugin list
(see [Usage](#usage)). Spring Boot: the starter beside Operaton's Spring Boot starter and the extension; no further
configuration. A shared engine or distribution (`bpm-platform.xml`) is not verified.

Add each CIB seven extension **without the CIB seven engine**: swap the dependency by excluding what pulls the foreign
engine in, on every artifact of the extension (the Hub's artifacts declare the engine `provided` or `test`, so nothing
foreign reaches the class path; the exclusions keep it so):

```xml
<dependency>
  <groupId>org.cibseven.community.mail</groupId>
  <artifactId>cibseven-mail-core</artifactId>
  <version>2.2.0</version>
  <exclusions>
    <exclusion>
      <groupId>org.cibseven.bpm</groupId>
      <artifactId>*</artifactId>
    </exclusion>
    <exclusion>
      <groupId>org.cibseven.bpm.springboot</groupId>
      <artifactId>*</artifactId>
    </exclusion>
  </exclusions>
</dependency>
```

Exactly those two exclusions are declared on every Hub artifact of the verified list below, with one exception: the
runnable jar `cibseven-mail-extension-run` is a shaded jar (connectors, mail core and Jakarta Mail in one), and is
declared with the exclusion `*:*` (groupId `*`, artifactId `*`), taking nothing else from it. What a project needs beside
the extension:

| Extension | Needs |
|---|---|
| mail (`cibseven-mail-core`, `-spring-boot-starter`, `-extension-run`) | `cibseven-bridge-plugin-connect` and Operaton's `operaton-engine-plugin-connect`; with Spring Boot the mail starter reads its own `camunda.bpm.plugin.mail.*` properties. The connector id is `mail-send`. Every connector of the CIB seven registry gets its id in Operaton; an id Operaton provides itself (`http-connector`, `soap-http-connector`) keeps Operaton's connector |
| keycloak (`cibseven-keycloak`, `-all`, `-run`) | nothing beside the extension: the plugin class is `org.cibseven.community.keycloak.plugin.KeycloakIdentityProviderPlugin` (see [Configuration](#configuration) for the admin group) |
| bpm-data (`cibseven-bpm-data`) | Operaton's Spin plugin and the JSON data format, for lists and maps (they are written as JSON object values) |
| mockito (`cibseven-mockito`) | `mockito-core`, `cibseven-bridge-plugin-test` and the engine's expression manager `org.operaton.bpm.engine.impl.mock.MockExpressionManager` (Operaton's class; the CIB seven one is not bridged). The mocks registry is `org.cibseven.bpm.engine.test.mock.Mocks` of the test module |
| platform-scenario (`-runner`, `-report`, `-cucumber`), jgiven (`cibseven-bpm-jgiven`) | `cibseven-bridge-plugin-test`, a `camunda.cfg.xml` on the class path, `spring-beans` and a JDBC driver; jgiven also `org.cibseven.bpm:cibseven-bpm-assert` (a foreign library, declared with the two exclusions above) and a JGiven JUnit 5 integration; the report and Cucumber modules need a BPMN with a diagram |
| reactor (`-core`, `-spring`, `-eventbus`, `-spring-starter`) | with Spring Boot: the reactor starter beside the bridge starter; without: [Usage](#usage) |
| process-test-coverage (the `junit5-platform-7`, `junit4-platform-7` and `starter-platform-7` entry artifacts, and the core, engine, common, report and Spring test artifacts behind them) | `org.jetbrains.kotlin:kotlin-reflect` on the test classpath (the extension declares it only in a build profile of its parent), JUnit 4 (`junit:junit`) for the JUnit 4 rule, `cibseven-bridge-plugin-test` |

**Class path alignment.** A library that pins an older `jackson-annotations` than the engine's `jackson-databind`
(Testcontainers' `docker-java-api` pins 2.20) makes the FEEL engine fail with `NoClassDefFoundError: JsonSerializeAs`:
keep the engine's Jackson line and exclude the other `jackson-annotations` (as the verification modules do).

## Usage

Add the CIB seven extension jar (without the CIB seven engine) next to the bridge.

**Spring Boot.** The starter adds the bridge plugin to Operaton's engine and runs every CIB seven plugin bean: the plugin
bean of an extension's own auto-configuration (the reactor starter's `ReactorProcessEnginePlugin`, the mail starter's
configuration), or one you define. A plugin listed on your own `CibsevenBridgePlugin` bean and defined as a bean runs
once. With a single (or `@Primary`) `ProcessEngine` bean, CIB seven's views of the engine and its services are beans named
`cibsevenProcessEngine`, `cibsevenRuntimeService` and so on, for CIB seven code that injects them by type. CIB seven's
`AbstractCamundaConfiguration` beans are picked up too. Nothing else is configured: see the [example](example/).

**Plain engine.** Give the CIB seven plugins to `CibsevenBridgePlugin` and put it in the engine's plugin list:

```java
// Operaton's configuration; the reactor extension's plugin is a CIB seven ProcessEnginePlugin
CamundaEventBus eventBus = new CamundaEventBus();
CibsevenBridgePlugin bridge = new CibsevenBridgePlugin();
bridge.setForeignPlugins(List.of(CamundaReactor.plugin(eventBus)));

StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
configuration.getProcessEnginePlugins().add(bridge);
ProcessEngine engine = configuration.buildProcessEngine();
```

With the connect module on the class path the plugin registers the CIB seven connectors when the engine is built;
without an engine, `ForeignConnectors.registerAll()` registers them.

**In a process model.** Name CIB seven classes where a model names a delegate, a listener or a variable mapping
(`class`, `delegateExpression`, `expression`, in the `camunda:` or the `operaton:` namespace); the bridge swaps them when the
process is parsed:

- A delegate or listener class that implements the CIB seven callback (`JavaDelegate`, `ExecutionListener`,
  `TaskListener`, `CaseExecutionListener`, `ActivityBehavior`, variable mapping and others) runs with a CIB seven
  `DelegateExecution`; a class that cannot be loaded at deployment is logged at INFO and left to Operaton, which fails at
  run time as it does for any class it cannot load.
- A delegate expression is rebuilt around the Operaton behaviour for every element that declares one (the bean is known
  only at run time); a bean that is a CIB seven object runs through its adapter, any other object exactly as in Operaton.
- Method expressions (`${guard.check(execution)}`) convert the Operaton arguments to CIB seven ones through the engine's
  EL resolver when the called public method (a unique one, by name) takes CIB seven types; this needs Operaton's
  `JuelExpressionManager` (the default).
- A CIB seven `BpmnError` thrown by an extension's delegate reaches the error boundary event, with no incident. An
  extension's own exception that extends the CIB seven `ProcessEngineException` (or another engine exception) arrives in
  Operaton as the cause of Operaton's counterpart exception; when it crosses back to the extension's code, it is the
  identical original.
- Typed values (null, object JSON, dates, files, bytes) set on one side are read unchanged on the other.
- A CIB seven identity provider (`setIdentityProviderSessionFactory`, as the Keycloak extension does) serves Operaton's
  identity service; its user, group and tenant queries copy criteria, paging and ordering onto the provider's own query.

**Engine-wide effects.** With the bridge plugin in the engine, even when no CIB seven plugin is given, the bridge
wraps the engine's expression factory and rebuilds the behaviour of every element that declares a delegate expression,
for the whole engine. Plain Operaton expressions, delegates and listeners behave as before (Operaton's own classes
and dispatch run; a test covers field injection into an Operaton delegate expression).

Known limit: a composite plugin list seen from CIB seven code is a snapshot. `CompositeProcessEnginePlugin#getPlugins()` is an
unmodifiable list with the bridge plugin expanded into its CIB seven plugins; add plugins through `addProcessEnginePlugin(s)`, which writes through; removing
or reordering through the list is not possible, and the bridge plugin's own composite view refuses additions (its CIB
seven plugins are configured on the bridge plugin).

A converted model (a BPMN or CMMN model element that crosses the boundary) is kept per model instance: a model that
an extension changes after one of its elements crossed is not converted again, the other side sees it as it was at the
first conversion; the engine's deployed models do not change after deployment. Elements without an id convert by
their place in the document. A parse listener receives facades over the parse objects, which expose their public
members only. `ProcessDefinitionEntityFacade` serves every `ProcessDefinition` slot that holds an Operaton entity
(`RepositoryService` query results included), so CIB seven code receives the entity facade, which is also a
`ProcessDefinitionImpl`/`ProcessDefinitionEntity`, where it asked for a `ProcessDefinition`.

### Testing with CIB seven's test support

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

## Configuration

The Spring Boot starter has one property; the bridge plugin has no other settings. A CIB seven extension is configured as it
documents it (its own properties or plugin setters).

| Property | Type | Default | Meaning |
|---|---|---|---|
| `operaton.extensions.plugin.cibseven-bridge.enabled` | boolean | `true` | Whether the bridge is configured: the bridge plugin, the CIB seven plugin beans it runs and the CIB seven views of the engine and its services |
| `CibsevenBridgePlugin#setForeignPlugins(List)` | CIB seven `ProcessEnginePlugin`s | none | The CIB seven plugins the bridge runs; de-duplicated by identity |

`camunda.bpm.*` and `operaton.bpm.*`: Operaton's engine and its Spring Boot starter read `operaton.bpm.*`
(`operaton.bpm.admin-user`, `operaton.bpm.job-execution`, …); the bridge reads no `camunda.bpm.*` property and does not
translate any. A CIB seven extension keeps its own prefix, which it reads itself: the mail extension
`camunda.bpm.plugin.mail.*`, the reactor `camunda.bpm.reactor.*`. CIB seven's `camundaBpmProperties` of
`AbstractCamundaConfiguration` is not bridged. Properties of Operaton's engine stay `operaton.bpm.*` also when the extension
documents the `camunda.bpm.*` spelling of them.

`camunda-admin` and `operaton-admin`: CIB seven's administrator group id is `camunda-admin` (the constant
`Groups.CAMUNDA_ADMIN`), Operaton's is `operaton-admin`. The bridge does not rename either. An extension that makes a
group an administrator group (the Keycloak plugin's `administratorGroupName`) makes exactly the group you name an
Operaton admin group and grants it all authorizations on every resource: name the group of your identity provider that
should administer Operaton, not the constant you know from CIB seven.

## Compatibility

Compatible with all Java extensions of the CIB seven Community Hub, checked on 2026-12-23 on Operaton 2.0, 2.1 and
2.2, except `cibseven-bpm-engine-api` and `cibseven-dmn-engine-api` (the engine API artifacts, see "Not supported").
Each artifact below is listed with the verification test that exercises it, in a real embedded engine; the entry
artifacts of an extension and every other released artifact of it (its Spring Boot starter, its runnable jar, its report
and Cucumber modules) are listed. How a test exercises its artifact differs, and the list is exact about it:

- **A class of its own, jar asserted:** `ProcessTestCoverageVerificationTest` loads one class of each of the nine
  process-test-coverage artifacts and asserts the jar it comes from, then runs the JUnit 5 and JUnit 4 extensions and
  the Spring starter; `ReactorVerificationTest` asserts the jars of `cibseven-reactor-spring` (its configuration class)
  and `cibseven-reactor-eventbus` (the event bus), and runs the plugin of `-core` and the auto-configuration of
  `-spring-starter`; `MailRunVerificationTest` asserts that the mail service and the `mail-send` connector come from the
  runnable jar `cibseven-mail-extension-run`.
- **Its own entry class, no jar assertion:** the test uses the artifact's plugin, auto-configuration or runner as the
  only copy of the extension on the module's class path (one module per artifact): mail core, the mail starter,
  `cibseven-keycloak`, `cibseven-keycloak-all`, `cibseven-keycloak-run` (the plugin class `KeycloakRunVerificationTest`
  and the starter `KeycloakRunStarterVerificationTest`), bpm-data, mockito, platform-scenario runner, report and
  Cucumber, jgiven.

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

### Versions

Two version ranges apply: the Operaton versions the bridge runs on, and the CIB seven API it declares.

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The bridge is one jar for all three minors: the generated code calls only members that Operaton 2.0.0 has, and the
hand-written code uses no Operaton member added after 2.0 (`Context.findCommandContext` is an example); the release jar
is compiled against the newest minor. CI runs the bridge's artifact modules, the generator's tests and every
verification module (a real embedded engine, no mocks of engine APIs) on **every** declared minor (`-Doperaton.version`);
the example (with its Testcontainers ITs) runs once, at the default Operaton version of the parent POM, in the
whole-extension build. Pull requests into `main` build the newest declared minor only; pushes to `main` and `release`
and manual runs build all three.

A callback interface that gains an abstract method in a later minor is caught by that matrix: `operaton.version` is the
version of the engine on the compile class path, so the bridge's facades and reverse adapters are compiled against each
minor's latest patch, and a new abstract callback method fails that build. The method is then generated into the
reverse adapter (delegating when the CIB seven side has it, otherwise the not-implemented error), which is harmless on
2.0.
Operaton 1.x is out of scope. External systems of the verification: Keycloak 26.5.0 (the Keycloak modules) and Mailpit
v1.21 (the mail modules and the example).

The CIB seven side is pinned: the API mirrors **CIB seven 2.2.0** (`cibseven.version`), and the extensions are the
versions in the list above. Another CIB seven version, or an extension version that is not listed, is not verified and
not claimed; Dependabot ignores `org.cibseven.*` for that reason (see [Development](#development)).

### Limits of verified extensions

- **Keycloak.** `cibseven-keycloak` 2.2.1 is verified with Keycloak 26.5, the line it is built against: users, groups,
  paging and ordering, admin-group authorizations, passwords, an unreachable Keycloak. With Keycloak 26.8 (where the change was
  observed) a wrong password raises `IdentityProviderException` instead of making `checkPassword` return `false`; that is
  the extension's behaviour, not the bridge's. Tenant membership and potential-starter criteria fail
  with `UnsupportedOperationException` as they do on CIB seven; the tenant query returns empty.
- **Reactor.** At history level `none` the reactor's "listener first on user task" mode does not run its create listener
  (the engine installs no history parse listener, so nothing rebuilds the task listener list): the reactor's own
  behaviour (CIB seven 2.2.0's `TaskDefinition` has the same bytecode). Task events carry no element type (subscribe with
  `selector().task()`), CMMN events have the type `planItem`, and a subscriber's exception rolls back the command
  (Operaton reports it as `ENGINE-03051`, the reactor appends its `ValueCause`). The reactor's event bus is reachable by
  `CamundaReactor.eventBus()` in both setups.
- **Process-test-coverage.** Runs unchanged with its README wiring: a `camunda.cfg.xml` whose engine configuration bean
  is `org.cibseven.community.process_test_coverage.engine.platform7.ProcessCoverageInMemProcessEngineConfiguration`, plus
  one of its starters (JUnit 5 `@ExtendWith(ProcessEngineCoverageExtension.class)`; JUnit 4 `@ClassRule @Rule
  TestCoverageProcessEngineRule`; the Spring Boot starter beside Operaton's and the bridge starter). Its Spring test listener is
  a Kotlin class: Spring instantiates it only with `kotlin-reflect` on the test classpath (CIB seven needs it too).
- **Platform-scenario and jgiven.** The scenario runner sets and resets the clock itself. In JGiven stages,
  `@ScenarioState ProcessEngine` is initialised in a field initialiser after the extension field.
- **Mail.** The mail extension keeps its configuration in static singletons: in one JVM each
  test class sets its own (the verification module forks one JVM per test class).

### Not supported

- except org.cibseven.community.cibseven-api:cibseven-bpm-engine-api: slimmed copy of the engine API: 341 of its 370 classes have the bridge's class names, so the two cannot share a class path
- except org.cibseven.community.cibseven-api:cibseven-dmn-engine-api: declares DmnDecisionResult and DmnDecisionTableResult, which the bridge also declares with a different shape; on one class path one copy shadows the other (AbstractMethodError or NoSuchMethodError)

### Not backed by the bridge

`DecisionService` and the DMN results: `DmnDecisionResult` and `DmnDecisionTableResult` are empty marker interfaces in the
bridge (declared only because the engine API's `DecisionService` and `DecisionsEvaluationBuilder` signatures name
them), so a CIB seven caller cannot read the result of evaluating a decision. None of the listed extensions calls
the decision service (`foreign-references.txt` names the type and `ProcessEngine#getDecisionService()` only).

Other members that are not backed:

- Writable CIB seven identity providers: the bridge does not provide `WritableIdentityProvider`, so a writable
  provider class fails with a `NoClassDefFoundError` naming that type when it is loaded. Should the type reach the
  bridge anyway (the CIB seven engine on the class path, which the bridge's Enforcer rule bans), the engine fails at
  start with `not implemented in the CIB seven bridge: writable identity providers (<provider type>)`. Only read-only
  providers (such as Keycloak) are backed.
- A CIB seven class that none of the engine's class loaders can link because it needs a CIB seven type the bridge
  does not provide fails its deployment with a `ProcessEngineException`: `CIB seven bridge: class <class> of element
  <id> cannot be linked at deployment, a type it needs is missing: <type>; the CIB seven bridge does not provide it`.
  The class is loaded, without running its static initializer, when the process is deployed. A class that cannot be
  found at all, and any other linkage error (a missing non-CIB seven type, a class file version), is left to Operaton
  exactly as without the bridge.
- Members of a CIB seven type that no listed extension calls throw `UnsupportedOperationException("not implemented in the CIB seven
  bridge: <Type>#<method>")`, built in one place (`NotImplemented.of`).
- `IoMapping` parameters and the on-parts and if-part of `CmmnSentryDeclaration`: the listeners receive the objects, but
  code that reads those members does not compile against the bridge.
- `ProcessEngineFactoryBean` of CIB seven's Spring support.
- In `org.cibseven.bpm.engine.impl.test.TestHelper`, what the platform-scenario Cucumber plugin calls is backed
  (`annotationDeploymentSetUp` with a `@Deployment`, `annotationDeploymentTearDown`, `deleteDeployment`,
  `getProcessEngine(String)`); its other static members are absent (`NoSuchMethodError`).

### Type coverage

What the bridge declares of the CIB seven 2.2.0 engine API, per package: the generator's `bridge-name-map.txt` (one line
per generated type and per member it maps to an Operaton member, or marks `NOT-IMPLEMENTED`) and
`bridge-handwritten.txt` (the types written by hand: the generator only writes a skeleton once, the rest is edited).
A hand-written type backs what the verified extensions call; its other members throw the not-implemented error. The
table is derived, not written by hand: `ReadmeTypeCoverageTest` fails when it differs from the two files.

<!-- type-coverage:begin (derived from bridge-name-map.txt and bridge-handwritten.txt by ReadmeTypeCoverageTest) -->
| Package (below `org.cibseven.bpm`) | Generated types | Hand-written types | Not backed types | Members mapped | Members marked not implemented |
|---|---:|---:|---:|---:|---:|
| `engine` | 27 | 13 | 0 | 611 | 7 |
| `engine.authorization` | 4 | 12 | 1 | 43 | 0 |
| `engine.batch` | 6 | 0 | 0 | 97 | 0 |
| `engine.context` | 0 | 2 | 0 | 0 | 0 |
| `engine.delegate` | 19 | 1 | 0 | 298 | 0 |
| `engine.dmn` | 2 | 0 | 0 | 10 | 0 |
| `engine.exception` | 13 | 0 | 0 | 0 | 0 |
| `engine.externaltask` | 8 | 0 | 0 | 131 | 0 |
| `engine.filter` | 2 | 0 | 0 | 27 | 0 |
| `engine.form` | 8 | 0 | 0 | 40 | 0 |
| `engine.history` | 63 | 3 | 1 | 1204 | 0 |
| `engine.identity` | 10 | 1 | 0 | 90 | 1 |
| `engine.impl` | 0 | 10 | 0 | 24 | 0 |
| `engine.impl.bpmn` | 1 | 3 | 0 | 48 | 0 |
| `engine.impl.calendar` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.cfg` | 1 | 5 | 0 | 313 | 0 |
| `engine.impl.cmmn` | 1 | 8 | 0 | 80 | 0 |
| `engine.impl.context` | 0 | 4 | 0 | 7 | 0 |
| `engine.impl.core` | 0 | 8 | 0 | 15 | 0 |
| `engine.impl.db` | 0 | 1 | 0 | 6 | 0 |
| `engine.impl.event` | 1 | 1 | 0 | 2 | 0 |
| `engine.impl.identity` | 1 | 1 | 0 | 13 | 0 |
| `engine.impl.interceptor` | 3 | 1 | 0 | 65 | 1 |
| `engine.impl.persistence` | 0 | 9 | 0 | 109 | 0 |
| `engine.impl.pvm` | 0 | 5 | 0 | 34 | 0 |
| `engine.impl.task` | 0 | 1 | 0 | 7 | 0 |
| `engine.impl.util` | 0 | 2 | 0 | 5 | 0 |
| `engine.impl.variable` | 0 | 1 | 0 | 0 | 0 |
| `engine.management` | 24 | 3 | 0 | 169 | 0 |
| `engine.migration` | 12 | 2 | 0 | 55 | 0 |
| `engine.query` | 5 | 0 | 0 | 16 | 0 |
| `engine.repository` | 29 | 6 | 0 | 364 | 0 |
| `engine.runtime` | 45 | 0 | 0 | 643 | 0 |
| `engine.task` | 10 | 1 | 0 | 230 | 1 |
| `engine.telemetry` | 8 | 0 | 1 | 22 | 1 |
| **Total** | 303 | 105 | 3 | 4778 | 11 |
<!-- type-coverage:end -->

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

[`example/`](example/): an order process on Operaton that sends its confirmation mail with the released CIB seven mail
extension and is observed by a subscriber of the released CIB seven reactor extension, both running through the bridge
in a Spring Boot application. Run it from the extension's root with its own `./mvnw`:

```bash
cd plugins/cibseven-bridge                           # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # Mailpit: SMTP on 1025, web UI on http://localhost:8025
(cd ../.. && ./mvnw -B -ntp -pl tools/bridge-generator -am install)   # once: the shared generator, needed by the build
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
curl -X POST 'http://localhost:8080/orders/42?customerEmail=ada@example.org'   # the mail shows in Mailpit
```

Its README shows the process model, the walkthrough and how the code uses the extensions.

## Development

```bash
./mvnw -B -ntp -pl tools/bridge-generator -am install   # once, from the repository's root: the shared generator is
                                                        # a test dependency of the verification module, never released
cd plugins/cibseven-bridge              # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

The tests that need an external system (Keycloak, Mailpit) run it with Testcontainers; the build needs Docker. On
Colima, Testcontainers' Ryuk container cannot mount the Docker socket: run with `TESTCONTAINERS_RYUK_DISABLED=true`, or
point Testcontainers at the socket inside the VM with `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.
Run against one Operaton version with `-Doperaton.version=<x.y.z>` (the versions are in
`compatibility/operaton-<minor>/pom.xml` at the repository's root), one run per declared minor, from the repository's root, as CI does (`-am` builds and tests the shared generator `tools/bridge-generator`,
which the verification module depends on):

```bash
./mvnw -B -pl plugins/cibseven-bridge -am -amd verify -Doperaton.version=2.1.6
```

Modules (the folder is the artifactId):

| Module | Released | Contains |
|---|---|---|
| `cibseven-bridge-plugin` | yes | the CIB seven engine API over Operaton, the engine plugin |
| `cibseven-bridge-plugin-connect` | yes | CIB seven connect support |
| `cibseven-bridge-plugin-spring` | yes | CIB seven's Spring classes over Operaton's |
| `cibseven-bridge-plugin-spring-boot-starter` | yes | auto-configuration and property binding only |
| `cibseven-bridge-plugin-test` | yes | CIB seven test helper support |
| `cibseven-bridge-plugin-verification`, `-verification-mail`, `-mail-run`, `-data`, `-scenario`, `-reactor`, `-coverage`, `-keycloak`, `-keycloak-all`, `-keycloak-run` | no | test-only: one module per extension family (and per released runnable or shaded artifact), so their auto-configurations, service entries and static registries never share a classpath |
| `example` | no | runnable example |

The foreign engine (`org.cibseven.bpm:cibseven-engine*`, `cibseven-bpm-junit5`, `org.cibseven.bpm.springboot:*`)
is banned from every module but the verification modules by the Enforcer rule `ban-foreign-engine`, and
each released module's `NoForeignEngineOnClasspathTest` checks the test classpath on every build. Each verification
module excludes the foreign engine from the extensions it loads and has a `ForeignEngineAbsentTest`.

The `## Internal API` list below is derived mechanically from the published modules (core, connect, Spring, Spring
Boot starter, test): every `org.operaton.**.impl.*` type their compiled classes refer to, plus every one their
sources name; `ReadmeInternalApiTest` (verification module) fails the build when the list and the code differ.

### Design notes and best-guess decisions

- **Exceptions crossing the boundary.** An extension's own exception that extends the CIB seven `ProcessEngineException`
  (or another engine exception) reaches Operaton as the cause of Operaton's counterpart exception, and the identical
  original comes back to extension code. An exception with no registered engine superclass (the mail extension's
  `MailConnectorException`) passes through unchanged.
- **Connectors.** The connect module registers every connector of the CIB seven registry generically; ids Operaton
  provides itself (`http-connector`, `soap-http-connector`) keep Operaton's connector.
- **Unbacked fields fail loudly.** Writing a protected configuration field the bridge does not back fails when the
  engine is built, naming the field; an unbacked member throws `UnsupportedOperationException("not implemented in the
  CIB seven bridge: <Type>#<method>")`. There are no stubs and no silent defaults.
- **Delegate expressions and method expressions.** Delegate expressions are rebuilt around Operaton's own behaviour
  classes (Operaton's dispatch and messages stay Operaton's); method expressions go through a bridge EL resolver,
  because Operaton's EL factory checks argument types before the engine's converter runs.
- **Any Operaton `impl` type may be used** (whitelisted for `*-bridge` plugins); each one is listed in `## Internal API`.
- **Conventions over the plan.** The extension has no `CHANGELOG.md` (the release generates it), the example's artifactId
  is `cibseven-bridge-plugin-example`, and the example follows the example conventions (PostgreSQL, Failsafe ITs).
- **Claim.** An engine API artifact that is not an extension (`cibseven-bpm-engine-api`, `cibseven-dmn-engine-api`)
  is named as an exception to the claim, as the user decided; REST clients are outside it.

### Regenerating the API

The CIB seven API declarations (`cibseven-bridge-plugin/src/main/generated`, never edited by hand) and the type lists
(`bridge-name-map.txt`, `foreign-public-types.txt`, `bridge-skeleton-closure.txt`, `bridge-ignored-references.txt`)
come from the generator in `tools/bridge-generator`:

```bash
plugins/cibseven-bridge/generate.sh   # builds the generator, copies cibseven-engine 2.2.0 and operaton-engine 2.0.0, regenerates
```

The input is pinned (CIB seven 2.2.0 and Operaton 2.0.0, the lowest declared minor, so generated code calls only
members present in 2.0), independent of `operaton.version`. The drift test `generatedSourcesAreUpToDate`
(`GeneratedSourcesTest` in `cibseven-bridge-plugin-verification`) runs `generate.sh` with the generator of the build (the
surefire test class path) and the pinned inputs copied by that module's `generator-input` execution (`cibseven-engine`
2.2.0 and `operaton-engine` 2.0.0 with their libraries, whatever `operaton.version` the build runs with), and fails when
the committed tree or the reports differ from the fresh run. A type the generator cannot generate goes into `bridge-handwritten.txt`
(the generator writes a skeleton once, then it is edited by hand); `bridge-callbacks.txt` lists the callback interfaces
that get a reverse adapter. Options and decisions: [tools/bridge-generator/README.md](../../tools/bridge-generator/README.md).

### Scanning an extension

`foreign-references.txt` lists the CIB seven members the verified extension jars reference: the work list of the
hand-written part. It is produced by `tools/bridge-generator/scan/scan.py` (see its README for the arguments), and its
unit test runs with:

```bash
python3 -m unittest discover -s tools/bridge-generator/scan -p 'test_*.py'   # from the repository's root
```

A newer extension version is added by scanning its jars, regenerating and extending the verification module and
`verified-extensions.txt`; `ReadmeClaimMatchesVerificationTest` keeps the claim, the list and the verification modules
equal.

### Tests that depend on the garbage collector

`BridgeTest`, `WeakIdentityCacheTest` and `WeakIdentityMapTest` prove that the facade caches hold their keys weakly (an
entry or a wrapped object is collected once nothing else holds it): they call `System.gc()` in a loop until it is gone or
5 seconds have passed. They need a JVM
that honours `System.gc()` (not `-XX:+DisableExplicitGC`).

### Sources and attribution

The API declarations derive from CIB seven 2.2.0 (tag `v2.2.0`, Apache-2.0); see [NOTICE](NOTICE). The bridge is a
re-implementation: the CIB seven classes in the bridge jars carry the API signatures only (every file in a foreign
package starts with the "Derived from" header), the implementation behind them is written for Operaton. The CIB seven
version is mirrored in `cibseven.version` of the aggregator POM; Dependabot ignores `org.cibseven.*` because
the mirrored and the verified versions are pinned facts, changed only by regenerating and re-verifying. Dependabot raises no security update for the ignored group either: when CIB seven
releases a security fix, check it by hand and regenerate the bridge.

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
