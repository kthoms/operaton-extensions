# Bridge for Camunda 7 extensions

Lets a named list of released Camunda 7 Community Hub extensions run unchanged on Operaton 2.x: the bridge jars
contain the Camunda engine API (`org.camunda.bpm.engine.**`), implemented over Operaton, and a process engine plugin
that runs the foreign plugins and delegates. Built on the generator and runtime of the
[CIB seven bridge](../cibseven-bridge/README.md).

> **Incubating** (issue [#411](https://github.com/kthoms/operaton-extensions/issues/411)): no artifact is released yet
> (`0.1.0-SNAPSHOT`). The Camunda 7 Community Hub extensions listed under [Compatibility](#compatibility) are verified on
> Operaton 2.0, 2.1 and 2.2.

Not affiliated with, endorsed or sponsored by Camunda Services GmbH. Camunda is a trademark of Camunda Services GmbH,
named only to describe compatibility.

## When to use

When a process application depends on a Camunda 7 Community Hub extension (keycloak, mail, mockito,
process-test-coverage, custom-batch, bpmn-driven-testing, bpm-data) that has no Operaton counterpart, and you want to run
the extension's released jar as it is, not a fork. Where an Operaton extension of this repository covers the need, use
that one instead (for custom batches: [`plugins/custom-batch`](../custom-batch/README.md), the native Operaton port).

How it works: the bridge jars contain the Camunda engine API (`org.camunda.bpm.engine.**`), implemented over the
Operaton engine; a Camunda 7 extension, compiled against that API, finds its classes where it expects them. An Operaton
process engine plugin (`CamundaBridgePlugin`) runs the extension's Camunda 7 plugins and swaps the delegates, listeners
and expressions that the extension's classes implement for wrappers Operaton can call. Objects cross the boundary as
facades over the Operaton object (a Camunda `DelegateExecution` over an Operaton one) and the other way as adapters over
the Camunda object, so the same engine object seen twice is `==` and `equals` while its facade lives.

When not to use it:

- **Never next to the real Camunda 7 engine.** The bridge jars declare the same classes; the build bans
  `org.camunda.bpm:camunda-engine*` in its own modules, and each extension is added without the foreign engine
  (see [Installation](#installation)).
- **REST clients** (and the Camunda external task client, which talks to the REST API) load no engine class: they need
  no bridge.
- **An extension that is not in the verified list** may call a member of the Camunda API that the bridge does not back:
  that call throws `UnsupportedOperationException("not implemented in the Camunda 7 bridge: <Type>#<method>")`, and a
  class the bridge does not declare fails to load. The bridge declares the public API of Camunda 7.24.0 only.
- **Camunda's web applications and REST API** (`camunda-webapp-*`, `camunda-engine-rest-*`) and **Spin data format
  providers** are not bridged; a Camunda Spin value is converted at the engine boundary, with `camunda-spin-*` as a
  library on the class path.

## Installation

No artifact is released yet; the coordinates will be (all with the groupId
`io.github.kthoms.operaton.plugin.camunda-bridge`):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.camunda-bridge</groupId>
  <artifactId>camunda-bridge-plugin</artifactId>
  <version>VERSION</version>
</dependency>
```

| Artifact | Add it when |
|---|---|
| `camunda-bridge-plugin` | always: the Camunda engine API over Operaton, the engine plugin, `ProcessEngineRule` (JUnit 4) |
| `camunda-bridge-plugin-spring-boot-starter` | the application is a Spring Boot application: runs the Camunda 7 plugin beans and defines the Camunda 7 views of the engine and its services |
| `camunda-bridge-plugin-connect` | an extension provides Camunda connectors (mail): they are registered in Operaton's connector registry |
| `camunda-bridge-plugin-spring` | Camunda's Spring classes are used (`SpringProcessEngineConfiguration`, `SpringProcessEnginePlugin`); the starter brings it |
| `camunda-bridge-plugin-test` | test scope: `ProcessEngineExtension` (JUnit 5) and `Mocks`, for the Camunda test extensions (bpm-data, mockito, bpmn-driven-testing, process-test-coverage) |

Plain engine: the dependency above, the Camunda 7 extension, and the bridge plugin in the engine's plugin list (see
[Usage](#usage)). Spring Boot: the starter beside Operaton's Spring Boot starter and the extension; no further
configuration. A shared engine or distribution (`bpm-platform.xml`) is not verified.

Add each Camunda 7 extension **without the Camunda engine**: swap the dependency by excluding what pulls the foreign
engine in, on every artifact of the extension (the Hub's artifacts declare the engine `provided` or `test` where they
declare it at all, so nothing foreign reaches the class path; the exclusions keep it so):

```xml
<dependency>
  <groupId>org.camunda.bpm.extension</groupId>
  <artifactId>camunda-bpm-mail-core</artifactId>
  <version>7.23.0</version>
  <exclusions>
    <exclusion>
      <groupId>org.camunda.bpm</groupId>
      <artifactId>*</artifactId>
    </exclusion>
    <exclusion>
      <groupId>org.camunda.bpm.springboot</groupId>
      <artifactId>*</artifactId>
    </exclusion>
  </exclusions>
</dependency>
```

The exclusions each verification module declares are the tested truth; every artifact of the verified list takes exactly
those two (`org.camunda.bpm:*` and `org.camunda.bpm.springboot:*`), with these exceptions:

| Artifact | Exclusions |
|---|---|
| `camunda-bpm-mail-extension-run` | `*:*` (groupId `*`, artifactId `*`): the runnable jar is shaded (connectors, mail core and Jakarta Mail in one) and takes nothing else |
| `bpmn-driven-testing-impl` | `org.camunda.bpm:camunda-engine`, `org.camunda.bpm:camunda-engine-spring`, `org.camunda.bpm:camunda-engine-plugin-spin`, `org.camunda.bpm:camunda-external-task-client`, `org.camunda.spin:camunda-spin-dataformat-json-jackson`, `org.camunda.bpm.assert:camunda-bpm-assert` (see [Install requirements](#install-requirements) for the Spin artifact) |
| `camunda-bpm-assert` (the released Camunda test library, test scope) | `org.camunda.bpm:camunda-engine` |
| `bpmn-driven-testing-maven-plugin` | none: a build plugin, its class path is the plugin's own |

What a project needs beside the extension:

| Extension | Needs |
|---|---|
| mail (`camunda-bpm-mail-core`, `-spring-boot-starter`, `-extension-run`) | `camunda-bridge-plugin-connect` and Operaton's `operaton-engine-plugin-connect`; with Spring Boot the mail starter reads its own `camunda.bpm.plugin.mail.*` properties. The connector id is `mail-send`. Every connector of the Camunda registry gets its id in Operaton; an id Operaton provides itself (`http-connector`, `soap-http-connector`) keeps Operaton's connector |
| keycloak (`camunda-platform-7-keycloak`, `-all`, `-run`) | nothing beside the extension, except a Spring web generation for two of them (see [Install requirements](#install-requirements)): the plugin class is `org.camunda.bpm.extension.keycloak.plugin.KeycloakIdentityProviderPlugin` (see [Configuration](#configuration) for the admin group) |
| bpm-data (`camunda-bpm-data`) | Operaton's Spin plugin and the JSON data format, for lists and maps (they are written as JSON object values) |
| mockito (`camunda-platform-7-mockito`) | `mockito-core`, `camunda-bridge-plugin-test` and the engine's expression manager `org.operaton.bpm.engine.impl.mock.MockExpressionManager` (Operaton's class). The mocks registry is `org.camunda.bpm.engine.test.mock.Mocks` of the test module |
| custom-batch (`camunda-platform-7-custom-batch-core`) | nothing beside the extension |
| bpmn-driven-testing (`bpmn-driven-testing-impl`, the Maven plugin) | `camunda-bridge-plugin-test` and `camunda-bpm-assert` (see [Install requirements](#install-requirements) for Jackson) |
| process-test-coverage (the `junit5-platform-7`, `junit4-platform-7` and `starter-platform-7` entry artifacts, and the core, engine, common, report and Spring test artifacts behind them) | JUnit 4 (`junit:junit`) for the JUnit 4 rule, `camunda-bridge-plugin-test`; `org.jetbrains.kotlin:kotlin-reflect` on the test classpath when the literal 3.0.1 jars are used (see [Install requirements](#install-requirements)) |

**Class path alignment.** A library that pins an older `jackson-annotations` than the engine's `jackson-databind`
(Testcontainers' `docker-java-api` pins 2.20) makes the FEEL engine fail with `NoClassDefFoundError: JsonSerializeAs`:
keep the engine's Jackson line and exclude the other `jackson-annotations` (as the verification modules and the example do).

## Usage

Add the Camunda 7 extension jar (without the Camunda 7 engine) next to the bridge.

**Spring Boot.** The starter adds the bridge plugin to Operaton's engine and runs every Camunda 7 plugin bean: the plugin
bean of an extension's own auto-configuration (the mail starter's `MailConnectorConfiguration`), or one you define. A plugin listed on your own `CamundaBridgePlugin` bean and defined as a bean runs
once. With a single (or `@Primary`) `ProcessEngine` bean, Camunda 7's views of the engine and its services are beans named
`camundaProcessEngine`, `camundaRuntimeService` and so on, for Camunda 7 code that injects them by type. Camunda 7's
`AbstractCamundaConfiguration` beans are picked up too. Nothing else is configured: see the [example](example/).

**Plain engine.** Give the Camunda 7 plugins to `CamundaBridgePlugin` and put it in the engine's plugin list:

```java
// Operaton's configuration; the keycloak extension's plugin is a Camunda 7 ProcessEnginePlugin
KeycloakIdentityProviderPlugin keycloak = new KeycloakIdentityProviderPlugin();
// ... set the Keycloak URLs, realm and client as the extension documents ...
CamundaBridgePlugin bridge = new CamundaBridgePlugin();
bridge.setForeignPlugins(List.of(keycloak));

StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
configuration.getProcessEnginePlugins().add(bridge);
ProcessEngine engine = configuration.buildProcessEngine();
```

With the connect module on the class path the plugin registers the Camunda 7 connectors when the engine is built;
without an engine, `ForeignConnectors.registerAll()` registers them.

**In a process model.** Name Camunda 7 classes where a model names a delegate, a listener or a variable mapping
(`class`, `delegateExpression`, `expression`, in the `camunda:` or the `operaton:` namespace); the bridge swaps them when the
process is parsed:

- A delegate or listener class that implements the Camunda 7 callback (`JavaDelegate`, `ExecutionListener`,
  `TaskListener`, `CaseExecutionListener`, `ActivityBehavior`, variable mapping and others) runs with a Camunda 7
  `DelegateExecution`; a class that cannot be loaded at deployment is logged at INFO and left to Operaton, which fails at
  run time as it does for any class it cannot load.
- A delegate expression is rebuilt around the Operaton behaviour for every element that declares one (the bean is known
  only at run time); a bean that is a Camunda 7 object runs through its adapter, any other object exactly as in Operaton.
- Method expressions (`${guard.check(execution)}`) convert the Operaton arguments to Camunda 7 ones through the engine's
  EL resolver when the called public method (a unique one, by name) takes Camunda 7 types; this needs Operaton's
  `JuelExpressionManager` (the default).
- A Camunda 7 `BpmnError` thrown by an extension's delegate reaches the error boundary event, with no incident. An
  extension's own exception that extends the Camunda 7 `ProcessEngineException` (or another engine exception) arrives in
  Operaton as the cause of Operaton's counterpart exception; when it crosses back to the extension's code, it is the
  identical original.
- Typed values (null, object JSON, dates, files, bytes) set on one side are read unchanged on the other.
- A Camunda 7 identity provider (`setIdentityProviderSessionFactory`, as the Keycloak extension does) serves Operaton's
  identity service; its user, group and tenant queries copy criteria, paging and ordering onto the provider's own query.

**Engine-wide effects.** With the bridge plugin in the engine, even when no Camunda 7 plugin is given, the bridge
wraps the engine's expression factory and rebuilds the behaviour of every element that declares a delegate expression,
for the whole engine. Plain Operaton expressions, delegates and listeners behave as before (Operaton's own classes
and dispatch run; a test covers field injection into an Operaton delegate expression).

Known limit: `getProcessEnginePlugins()` of a configuration that runs the bridge holds a Camunda 7 plugin inside the bridge's
composite plugin, not in Operaton's plugin list: `contains(p)`, `indexOf(p)` and `size()` see the composite, and the plugin
is reachable as the same object only through `CompositeProcessEnginePlugin#getPlugins`.

Known limit: a composite plugin list seen from Camunda 7 code is a snapshot. `CompositeProcessEnginePlugin#getPlugins()` is an
unmodifiable list with the bridge plugin expanded into its Camunda 7 plugins; add plugins through `addProcessEnginePlugin(s)`, which writes through; removing
or reordering through the list is not possible, and the bridge plugin's own composite view refuses additions (its Camunda
7 plugins are configured on the bridge plugin).

A converted model (a BPMN or CMMN model element that crosses the boundary) is kept per model instance: a model that
an extension changes after one of its elements crossed is not converted again, the other side sees it as it was at the
first conversion; the engine's deployed models do not change after deployment. Elements without an id convert by
their place in the document. A parse listener receives facades over the parse objects, which expose their public
members only. `ProcessDefinitionEntityFacade` serves every `ProcessDefinition` slot that holds an Operaton entity
(`RepositoryService` query results included), so Camunda 7 code receives the entity facade, which is also a
`ProcessDefinitionImpl`/`ProcessDefinitionEntity`, where it asked for a `ProcessDefinition`.

### Testing with Camunda 7's test support

- The engine of `ProcessEngineRule` and `ProcessEngineExtension` is built once per configuration resource (default
  `camunda.cfg.xml`, an Operaton or a Camunda 7 engine configuration in Spring beans XML, so `spring-beans` is on the
  test classpath),
  with the bridge plugin added, and stays in the `ProcessEngines` registry for the life of the JVM: neither closes it.
  After each test, including a failing one, the deployment is deleted and the id generator and the clock are reset; a
  failing cleanup is reported and does not leave the clock set.
- A Camunda 7 configuration class (`StandaloneInMemProcessEngineConfiguration`, `SpringProcessEngineConfiguration`,
  or an extension's subclass of one) is built over its Operaton counterpart. Backed, through the setters (and so in
  `camunda.cfg.xml`) and as protected fields a subclass writes before `super.init()`: `processEngineName`, `jdbcUrl`,
  `databaseSchemaUpdate`, `jobExecutorActivate`, `history`, `historyLevel`, `enforceHistoryTimeToLive`,
  `authorizationEnabled`, `cmmnEnabled`, `isMetricsEnabled`, `dataSource`, `expressionManager`, `adminUsers`,
  `adminGroups`, the custom pre and post BPMN parse listeners and CMMN transform listeners,
  `customBatchJobHandlers`, `customEventHandlers` and `processEnginePlugins` (Camunda 7 plugins run through the bridge plugin, Operaton plugins
  join Operaton's list). A write to any other protected configuration field fails when the engine is built, naming
  the field (`not implemented in the Camunda 7 bridge: ProcessEngineConfiguration#mailServerHost`), also when the
  subclass writes it after `super.init()`.
- process-test-coverage 3.0.1 runs on the bridge with its `ProcessCoverageInMemProcessEngineConfiguration`
  (`org.camunda.community.process_test_coverage.engine.platform7`) named in `camunda.cfg.xml` and one of its starters
  (`-junit5-platform-7`, `-junit4-platform-7`, `-starter-platform-7`). Its Spring test listener is a Kotlin class: Spring
  instantiates it only with `org.jetbrains.kotlin:kotlin-reflect` on the test classpath (Maven and Gradle bring it
  transitively; see [Install requirements](#install-requirements)).
- JUnit 4 (`junit:junit`, EPL-1.0) is an optional dependency of `camunda-bridge-plugin`: it is only needed by tests
  that use `ProcessEngineRule`, and those have JUnit 4 already. It is never pulled in transitively.

## Configuration

The Spring Boot starter has one property; the bridge plugin has no other settings. A Camunda 7 extension is configured as it
documents it (its own properties or plugin setters).

| Property | Type | Default | Meaning |
|---|---|---|---|
| `operaton.extensions.plugin.camunda-bridge.enabled` | boolean | `true` | Whether the bridge is configured: the bridge plugin, the Camunda 7 plugin beans it runs and the Camunda 7 views of the engine and its services |
| `CamundaBridgePlugin#setForeignPlugins(List)` | Camunda 7 `ProcessEnginePlugin`s | none | The Camunda 7 plugins the bridge runs; de-duplicated by identity |

`camunda.bpm.*` and `operaton.bpm.*`: Operaton's engine and its Spring Boot starter read `operaton.bpm.*`
(`operaton.bpm.admin-user`, `operaton.bpm.job-execution`, …); the bridge reads no `camunda.bpm.*` property and does not
translate any. A Camunda 7 extension keeps its own prefix, which it reads itself: the mail extension
`camunda.bpm.plugin.mail.*`, the keycloak plugin its own setters. Camunda 7's `camundaBpmProperties` of
`AbstractCamundaConfiguration` is not bridged. Properties of Operaton's engine stay `operaton.bpm.*` also when the extension
documents the `camunda.bpm.*` spelling of them.

`camunda-admin` and `operaton-admin`: Camunda 7's administrator group id is `camunda-admin` (the constant
`Groups.CAMUNDA_ADMIN`), Operaton's is `operaton-admin`. The bridge does not rename either. An extension that makes a
group an administrator group (the Keycloak plugin's `administratorGroupName`) makes exactly the group you name an
Operaton admin group and grants it all authorizations on every resource: name the group of your identity provider that
should administer Operaton, not the constant you know from Camunda 7.

## Compatibility

Operaton 2.0, 2.1 and 2.2 are declared in `extension.yml`; each is built in CI at its latest patch, and
`EngineVersionCanaryTest` fails a matrix entry that runs on another engine version. The Camunda version mirrored is
7.24.0 (tag `7.24.0` of camunda/camunda-bpm-platform, Apache-2.0).

Verified with the listed Camunda 7 Community Hub extensions, checked on 2026-12-24 on Operaton 2.0, 2.1 and
2.2, except `camunda-bpm-mail-core-jakarta`, `camunda-platform-7-keycloak-jwt` and `camunda-platform-7-custom-batch-spring`
(see "Not supported"). Each artifact below is listed with the verification test that exercises it, in a real embedded
engine (no mocks of engine APIs); the versions are the ones the verification modules declare, read from Maven Central
on 2026-12-24. "All Camunda 7 extensions" is not claimed: an extension or a version that is not listed is not verified.

<!-- verified-extensions:begin (kept equal to verified-extensions.txt by ReadmeClaimMatchesVerificationTest) -->
- `org.camunda.bpm.extension:camunda-bpm-mail-core:7.23.0` (`MailVerificationTest`)
- `org.camunda.bpm.extension:camunda-bpm-mail-spring-boot-starter:7.23.0` (`MailStarterVerificationTest`)
- `org.camunda.bpm.extension:camunda-bpm-mail-extension-run:7.23.0` (`MailRunVerificationTest`)
- `org.camunda.bpm.extension:camunda-platform-7-keycloak:7.24.0` (`KeycloakVerificationTest`)
- `org.camunda.bpm.extension:camunda-platform-7-keycloak-all:7.24.0` (`KeycloakAllVerificationTest`)
- `org.camunda.bpm.extension:camunda-platform-7-keycloak-run:7.24.0` (`KeycloakRunStarterVerificationTest`)
- `org.camunda.bpm.extension:camunda-platform-7-keycloak-run:7.24.0` (`KeycloakRunVerificationTest`)
- `io.holunda.data:camunda-bpm-data:2026.12.1` (`BpmDataVerificationTest`)
- `org.camunda.community.mockito:camunda-platform-7-mockito:7.24.2` (`MockitoVerificationTest`)
- `org.camunda.community.batch:camunda-platform-7-custom-batch-core:1.20.1` (`BatchVerificationTest`)
- `org.camunda.community:bpmn-driven-testing-impl:1.6.0` (`DrivenTestingVerificationTest`) (limits: see Limits of verified extensions)
- `org.camunda.community:bpmn-driven-testing-maven-plugin:1.6.0` (`DrivenTestingVerificationTest`)
- `org.camunda.bpm:camunda-bpm-assert:7.24.0` (`DrivenTestingVerificationTest`)
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-junit4-platform-7:3.0.1` (`ProcessTestCoverageVerificationTest`)
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-junit5-platform-7:3.0.1` (`ProcessTestCoverageVerificationTest`)
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-starter-platform-7:3.0.1` (`ProcessTestCoverageVerificationTest`)
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-core:3.0.1` (`ProcessTestCoverageVerificationTest`)
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-engine-platform-7:3.0.1` (`ProcessTestCoverageVerificationTest`)
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-junit5-common:3.0.1` (`ProcessTestCoverageVerificationTest`)
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-report-generator:3.0.1` (`ProcessTestCoverageVerificationTest`)
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-spring-test-common:3.0.1` (`ProcessTestCoverageVerificationTest`)
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-spring-test-platform-7:3.0.1` (`ProcessTestCoverageVerificationTest`)
<!-- verified-extensions:end -->

### Versions

Two version ranges apply: the Operaton versions the bridge runs on, and the Camunda API it declares.

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The bridge is one jar for all three minors: the generated code calls only members that Operaton 2.0.0 has, and the
hand-written code uses no Operaton member added after 2.0; the release jar is compiled against the newest minor. CI runs
the bridge's artifact modules, the generator's tests and every verification module (a real embedded engine, no mocks of
engine APIs) on **every** declared minor (`-Doperaton.version`); the example (with its Testcontainers ITs) runs once, at
the default Operaton version of the parent POM, in the whole-extension build. Pull requests into `main` build the newest
declared minor only; pushes to `main` and `release` and manual runs build all three. Operaton 1.x is out of scope.
External systems of the verification: Keycloak 26.5.0 (the Keycloak modules) and Mailpit v1.21 (the mail modules and the
example).

The Camunda side is pinned: the API mirrors **Camunda 7.24.0** (`camunda.version`, tag `7.24.0` of
camunda/camunda-bpm-platform, Apache-2.0; the repository is archived), and the extensions are the versions in the list
above. Another Camunda version, or an extension version that is not listed, is not verified and not claimed; Dependabot
ignores the Camunda groups for that reason (see [Development](#development)).

Versions behind the list:

- **mail** 7.23.0, the newest release (built on Camunda 7.23); the three artifacts are all newest releases.
- **bpm-data** 2026.12.1, the newest release that declares Camunda 7.24.0 (not above the mirrored version).
- **mockito** 7.24.2. **keycloak** 7.24.0 (`-jwt` excepted). **custom-batch** 1.20.1, the newest release on Maven Central
  (1.20.2 is tagged upstream, not published); only `-core` is verified.
- **bpmn-driven-testing** 1.6.0: `-impl` and the Maven plugin; the `-8` artifacts are for Camunda 8 and outside the
  claim. `camunda-bpm-assert` 7.24.0 is the released Camunda test library the generated code needs.
- **process-test-coverage** 3.0.1, all nine platform 7 artifacts. Eight of the nine coordinates are Maven relocations:
  Maven and Gradle resolve them to the `io.holunda.c7` artifacts at version 2025.12.2 (same packages, recompiled), only
  `-junit4-platform-7` is a real 3.0.1 jar. The verification runs what Maven resolves and again with the literal 3.0.1 jars.

### Install requirements

These are facts about the released extensions on Operaton's newer Spring and Jackson generations, each pinned by a
test; the bridge cannot change them.

- **keycloak, keycloak-run.** `camunda-platform-7-keycloak` and `camunda-platform-7-keycloak-run` declare spring-web 6.2
  (Spring Boot 3.5); an Operaton application must manage spring-web to its Spring 7 generation (for example by importing
  the Spring Boot 4 BOM), or the first query fails with `NoClassDefFoundError: org/springframework/util/MimeType$SpecificityComparator`.
  (`camunda-platform-7-keycloak-all` shades its own Spring 6 and needs nothing; pinned by `SpringWebGenerationTest`.)
- **bpmn-driven-testing.** `bpmn-driven-testing-impl` 1.6.0 depends on `camunda-spin-dataformat-json-jackson` 7.24.0, which
  brings Jackson 2.15.2; exclude that artifact (`org.camunda.spin:camunda-spin-dataformat-json-jackson`; only the
  `ExternalTaskClientHandler`, which the bridge does not support, needs Spin) or manage Jackson to the generation of the
  Operaton engine (the minor its FEEL engine's Scala module requires, which follows the Operaton minor: 2.21 with Operaton 2.0.0), otherwise the engine does not start (for example `Scala module 2.22.1 requires Jackson Databind version >= 2.22.0 ... Found ... 2.15.2`; pinned by `JacksonGenerationTest` on every declared minor).
- **process-test-coverage, literal 3.0.1 jars only.** If you use the 3.0.1 jars directly (not through Maven or Gradle
  resolution, which relocates them to `io.holunda.c7` 2025.12.2), add `org.jetbrains.kotlin:kotlin-reflect` to the test
  class path: without it Spring skips the extension's test listener and the Spring fixture fails with
  `IllegalArgumentException: Coverage state must be initialized`. Maven and Gradle consumers get it transitively.

### Limits of verified extensions

- **process-test-coverage.** Maven and Gradle resolve its coordinates to the relocated `io.holunda.c7` 2025.12.2
  artifacts, which count compensation boundary events on Camunda 7.24 and on the bridge. Only the literal 3.0.1 jars lose
  that counting: their `CompensationEventCoverageHandler` overrides a five-argument `handleEvent` that Camunda 7.24 does
  not have (7.24 has only the six-argument one). That is an incompatibility of the extension with Camunda 7.24, not a gap
  of the bridge; the compensation itself runs. A run in which no element is walked writes no report (coverage 0/0 is not a number).
- **bpmn-driven-testing.** Verified for the user task, service task, external task and error boundary paths. A test case
  through a call activity fails when the process is deployed (the extension casts the activity's behaviour to
  `CallActivityBehavior`, the parse listener hands it the bridge's generic behaviour facade: `ClassCastException` inside
  `ENGINE-01009`, `CallActivityLimitationTest`). The generated `ExternalTaskClientHandler` (generated when
  `camunda-external-task-client` is on the class path) needs `org.camunda.spin.plugin.variable.SpinValues` and `JsonValue`,
  which the bridge does not provide, so it does not compile (`KnownLimitationsTest`). The plugin's `generator` goal fails
  the build on a missing BPMN directory or a malformed file (`GeneratorFailsLoudlyTest`).
- **custom-batch.** `-core` is verified (a batch created with an empty item list has no jobs and ends).
- **mail.** The released extension calls no engine member; it uses the connect API only. A poll of a missing folder
  surfaces the extension's own `MailConnectorException` unwrapped (Mailpit's POP3 serves INBOX only).
- **processEnginePlugins.** A Camunda 7 plugin is held inside the bridge's composite plugin, not in Operaton's plugin
  list: `getProcessEnginePlugins().contains(p)`, `indexOf(p)` and `size()` see the composite; the plugin is reachable as the
  same object only through `CompositeProcessEnginePlugin#getPlugins`.

### Not supported

An artifact of a verified repository that cannot run next to the bridge (`except`, with its reason):

- except org.camunda.bpm.extension:camunda-bpm-mail-core-jakarta: superseded by camunda-bpm-mail-core: both hold the same 37 classes in the same packages (org.camunda.bpm.extension.mail.**) and use the Jakarta Mail API, so the two cannot share a class path; its last release is 7.19.2, camunda-bpm-mail-core is the current line (7.23.0)
- except org.camunda.bpm.extension:camunda-platform-7-keycloak-jwt: KeycloakJwtAuthenticationFilter and KeycloakJwtAuthenticationProvider extend Camunda webapp and REST classes (camunda-webapp-jakarta, camunda-engine-rest-jakarta) that the bridge does not mirror: NoClassDefFoundError (KeycloakJwtExpectedFailureTest)
- except org.camunda.community.batch:camunda-platform-7-custom-batch-spring: FailsafeCustomBatchJobHandler is broken in the extension itself: its TransactionProxyFactoryBean with proxyTargetClass=true over a lambda yields a proxy that is no BiConsumer (ClassCastException, which the extension catches; the default handleRuntimeException ignores it, so every item is dropped silently and the batch completes); the ClassCastException is the same on Spring 6.2.12 and 7.0, only CustomBatchBuilderSupplier works (BatchSpringExpectedFailureTest)

Each `except` line other than the superseded artifact is backed by a passing expected-failure test that asserts the
exact failure; it is the evidence for the exception and does not count as verification:

| Artifact | Expected-failure test |
|---|---|
| `camunda-platform-7-keycloak-jwt` | `KeycloakJwtExpectedFailureTest` (`camunda-bridge-plugin-verification-keycloak-jwt`) |
| `camunda-platform-7-custom-batch-spring` | `BatchSpringExpectedFailureTest` (`camunda-bridge-plugin-verification-batch`) |

The Camunda 8 artifacts (the `-8` artifacts of process-test-coverage and bpmn-driven-testing) are outside the claim, and
REST clients need no bridge: see "Outside the claim".

### Not backed by the bridge

- Writable Camunda identity providers: the bridge does not provide `WritableIdentityProvider`, so a writable provider
  class fails with a `NoClassDefFoundError` naming that type when it is loaded. Should the type reach the bridge anyway,
  the engine fails at start with `not implemented in the Camunda 7 bridge: writable identity providers (<provider type>)`.
  Only read-only providers (such as Keycloak) are backed.
- A Camunda class that none of the engine's class loaders can link because it needs a Camunda type the bridge does not
  provide fails its deployment with a `ProcessEngineException`: `Camunda 7 bridge: class <class> of element <id> cannot
  be linked at deployment, a type it needs is missing: <type>`. A class that cannot be found at all, and any other
  linkage error, is left to Operaton exactly as without the bridge.
- Members of a Camunda type that no listed extension calls throw `UnsupportedOperationException("not implemented in the
  Camunda 7 bridge: <Type>#<method>")`, built in one place (`NotImplemented.of`): see the "Members marked not
  implemented" column below.
- A write to a protected configuration field of a Camunda configuration class that the bridge does not back fails when
  the engine is built, naming the field. There are no stubs and no silent defaults.

### Type coverage

What the bridge declares of the Camunda 7.24.0 engine API, per package: the generator's `bridge-name-map.txt` (one line
per generated type and per member it maps to an Operaton member, or marks `NOT-IMPLEMENTED`) and
`bridge-handwritten.txt` (the types written by hand: the generator only writes a skeleton once, the rest is edited). A
hand-written type backs what the verified extensions call; its other members throw the not-implemented error. The table
is derived, not written by hand: `ReadmeTypeCoverageTest` fails when it differs from the two files.

<!-- type-coverage:begin (derived from bridge-name-map.txt and bridge-handwritten.txt by ReadmeTypeCoverageTest) -->
| Package (below `org.camunda.bpm`) | Generated types | Hand-written types | Not backed types | Members mapped | Members marked not implemented |
|---|---:|---:|---:|---:|---:|
| `engine` | 27 | 13 | 0 | 611 | 6 |
| `engine.authorization` | 4 | 12 | 1 | 43 | 0 |
| `engine.batch` | 6 | 0 | 0 | 97 | 0 |
| `engine.context` | 0 | 2 | 0 | 0 | 0 |
| `engine.delegate` | 19 | 1 | 0 | 298 | 0 |
| `engine.dmn` | 2 | 0 | 0 | 10 | 0 |
| `engine.exception` | 13 | 0 | 0 | 0 | 0 |
| `engine.externaltask` | 8 | 0 | 0 | 131 | 0 |
| `engine.filter` | 2 | 0 | 0 | 27 | 0 |
| `engine.form` | 8 | 0 | 0 | 40 | 0 |
| `engine.history` | 63 | 3 | 0 | 1204 | 0 |
| `engine.identity` | 10 | 1 | 0 | 90 | 0 |
| `engine.impl` | 0 | 10 | 0 | 22 | 0 |
| `engine.impl.batch` | 1 | 4 | 0 | 12 | 0 |
| `engine.impl.bpmn` | 1 | 5 | 0 | 45 | 0 |
| `engine.impl.cfg` | 1 | 5 | 0 | 280 | 0 |
| `engine.impl.cmmn` | 1 | 8 | 0 | 67 | 0 |
| `engine.impl.context` | 0 | 4 | 0 | 3 | 0 |
| `engine.impl.core` | 0 | 8 | 0 | 30 | 0 |
| `engine.impl.db` | 0 | 3 | 0 | 50 | 0 |
| `engine.impl.el` | 0 | 0 | 0 | 1 | 0 |
| `engine.impl.event` | 1 | 2 | 0 | 5 | 0 |
| `engine.impl.history` | 0 | 1 | 0 | 2 | 0 |
| `engine.impl.identity` | 1 | 1 | 0 | 13 | 0 |
| `engine.impl.interceptor` | 3 | 2 | 0 | 59 | 1 |
| `engine.impl.jobexecutor` | 1 | 2 | 0 | 7 | 0 |
| `engine.impl.persistence` | 0 | 17 | 0 | 185 | 0 |
| `engine.impl.pvm` | 0 | 5 | 0 | 38 | 0 |
| `engine.impl.task` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.util` | 0 | 3 | 0 | 5 | 0 |
| `engine.impl.variable` | 0 | 1 | 0 | 0 | 0 |
| `engine.management` | 24 | 3 | 0 | 169 | 0 |
| `engine.migration` | 12 | 2 | 0 | 55 | 0 |
| `engine.query` | 5 | 0 | 0 | 16 | 0 |
| `engine.repository` | 29 | 6 | 0 | 364 | 0 |
| `engine.runtime` | 45 | 0 | 0 | 643 | 0 |
| `engine.task` | 10 | 1 | 0 | 230 | 0 |
| `engine.telemetry` | 8 | 0 | 1 | 22 | 1 |
| **Total** | 305 | 126 | 2 | 4874 | 8 |
<!-- type-coverage:end -->

### Outside the claim

REST clients need no bridge: they talk to the REST API and load no engine class.

Camunda 8 artifacts of process-test-coverage 3.0.1 load no Camunda 7 engine API:

<!-- camunda-8:begin -->
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-engine-platform-8` — Camunda 8
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-junit5-platform-8` — Camunda 8
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-spring-test-platform-8` — Camunda 8
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-starter-platform-8` — Camunda 8
<!-- camunda-8:end -->

Build tooling of process-test-coverage that never loads the engine API (it runs in Maven and Gradle):

<!-- no-engine-tooling:begin -->
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-report-aggregator-maven-plugin` — build tooling, no engine API
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-report-aggregator-gradle-plugin` — build tooling, no engine API
<!-- no-engine-tooling:end -->

POM-only artifacts carry no code.

<!-- pom-only:begin -->
- `org.camunda.community.process_test_coverage:camunda-process-test-coverage-bom`
<!-- pom-only:end -->

## Example

[`example/`](example/): an order process on Operaton that confirms every order by mail with the released Camunda 7 mail
extension (`camunda-bpm-mail-core` and its Spring Boot starter), running through the bridge in a Spring Boot application.
Run it from the extension's root with its own `./mvnw`:

```bash
cd plugins/camunda-bridge                            # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL, Mailpit: SMTP on 1025, web UI on http://localhost:8025
(cd ../.. && ./mvnw -B -ntp -pl tools/bridge-generator -am install)   # once: the shared generator, needed by the build
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
curl -X POST 'http://localhost:8080/orders/42?customerEmail=ada@example.org'   # the mail shows in Mailpit
```

Its README shows the process model, the walkthrough and how the code uses the extension.

## Development

```bash
./mvnw -B -ntp -pl tools/bridge-generator -am install   # once, from the repository's root: the shared generator is
                                                        # a test dependency of the verification module, never released
cd plugins/camunda-bridge              # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

The tests that need an external system (Keycloak, Mailpit, PostgreSQL) run it with Testcontainers; the build needs Docker.
On Colima, Testcontainers' Ryuk container cannot mount the Docker socket: run with `TESTCONTAINERS_RYUK_DISABLED=true`, or
point Testcontainers at the socket inside the VM with `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.
Run against one Operaton version with `-Doperaton.version=<x.y.z>` (the versions are in
`compatibility/operaton-<minor>/pom.xml` at the repository's root), one run per declared minor, from the repository's
root, as CI does (`-am` builds and tests the shared generator `tools/bridge-generator`, which the verification module
depends on):

```bash
./mvnw -B -pl plugins/camunda-bridge -am -amd verify -Doperaton.version=2.1.6
```

Modules (the folder is the artifactId):

| Module | Released | Contains |
|---|---|---|
| `camunda-bridge-plugin` | yes | the Camunda engine API over Operaton, the engine plugin |
| `camunda-bridge-plugin-connect` | yes | Camunda connect support |
| `camunda-bridge-plugin-spring` | yes | Camunda's Spring classes over Operaton's |
| `camunda-bridge-plugin-spring-boot-starter` | yes | auto-configuration and property binding only |
| `camunda-bridge-plugin-test` | yes | Camunda test helper support (`ProcessEngineExtension`, `Mocks`) |
| `camunda-bridge-plugin-verification`, `-verification-mail`, `-mail-run`, `-data`, `-batch`, `-driven-testing`, `-coverage`, `-keycloak`, `-keycloak-run`, `-keycloak-all`, `-keycloak-jwt` | no | test-only: wiring canary, engine version canary, split-package check, generator input, claim check, and one module per extension family (and per released runnable, shaded or conflicting artifact), so their auto-configurations, service entries and static registries never share a classpath |
| `example` | no | runnable example |

The foreign engine (`org.camunda.bpm:camunda-engine*`, `camunda-bpm-junit5`, `camunda-bpm-assert*`,
`org.camunda.bpm.springboot:*`, `org.camunda.bpm.dmn:*`) is banned from every module but the verification modules by the
Enforcer rule `ban-foreign-engine`; the verification modules may depend on `camunda-bpm-assert`, the released test
library under test. Each verification module excludes the foreign engine from the extensions it loads and has a
`ForeignEngineAbsentTest`; `NoForeignPackageClashTest` fails when a jar on the class path other than the bridge's holds a
class under a package the bridge declares.

The `## Internal API` list below is derived mechanically from the published modules (core, connect, Spring, Spring Boot
starter, test): every `org.operaton.**.impl.*` type their compiled classes refer to, plus every one their sources name;
`ReadmeInternalApiTest` (verification module) fails the build when the list and the code differ.

### Design notes and best-guess decisions

- **Ported, not rewritten.** The hand-written runtime is ported from `plugins/cibseven-bridge` by a mechanical rename
  and then corrected where Camunda 7.24 differs from CIB seven 2.2.0: `PortedTypesMatchCamundaApiTest` and
  `PortedTestModuleTypesMatchCamundaApiTest` compare the bridge with the Camunda 7.24.0 API in both directions (every
  Camunda member present, no CIB-seven-only member such as `useCibSevenNamespace*`, the cron and MariaDB members, or
  `authGroupFilterThreshold` left over).
- **Exceptions crossing the boundary.** An extension's own exception that extends the Camunda `ProcessEngineException`
  (or another engine exception) reaches Operaton as the cause of Operaton's counterpart exception, and the identical
  original comes back to extension code. An exception with no registered engine superclass (the mail extension's
  `MailConnectorException`) passes through unchanged.
- **Connectors.** The connect module registers every connector of the Camunda registry generically; ids Operaton provides
  itself (`http-connector`, `soap-http-connector`) keep Operaton's connector.
- **Delegate expressions and method expressions.** Delegate expressions are rebuilt around Operaton's own behaviour
  classes (Operaton's dispatch and messages stay Operaton's); method expressions go through a bridge EL resolver, because
  Operaton's EL factory checks argument types before the engine's converter runs.
- **Any Operaton `impl` type may be used** (whitelisted for `*-bridge` plugins); each one is listed in `## Internal API`.
- **Conventions over the plan.** The extension has no `CHANGELOG.md` (the release generates it), the example's artifactId
  is `camunda-bridge-plugin-example`, and the example follows the example conventions (PostgreSQL, Failsafe ITs).
- **Claim.** "Verified with the listed Camunda 7 Community Hub extensions": never "all Camunda 7 extensions". Every
  released artifact of a verified repository is listed, excepted, or named outside the claim.
- **Camunda libraries as released.** The standalone libraries (`camunda-bpmn-model`, `camunda-commons-typed-values`,
  `camunda-commons-logging`, `camunda-connect-core`, `camunda-spin-*`) stay on the class path as released, pinned to
  7.24.0 in the aggregator POM; the versions the extensions declare themselves are the ones in the verified list (a
  transitive version an extension brings is whatever its POM declares, so a build that needs another one manages it, as
  [Install requirements](#install-requirements) shows for Jackson and Spring).

### Regenerating the API

The Camunda API declarations (`camunda-bridge-plugin/src/main/generated`, never edited by hand) and the type lists
(`bridge-name-map.txt`, `foreign-public-types.txt`, `bridge-skeleton-closure.txt`, `bridge-ignored-references.txt`) come
from the generator in `tools/bridge-generator`:

```bash
plugins/camunda-bridge/generate.sh   # builds the generator, copies camunda-engine 7.24.0 and operaton-engine 2.0.0, regenerates
```

The input is pinned (Camunda 7.24.0 and Operaton 2.0.0, the lowest declared minor, so generated code calls only members
present in 2.0), independent of `operaton.version`. The drift test `generatedSourcesAreUpToDate` (`GeneratedSourcesTest`
in `camunda-bridge-plugin-verification`) runs `generate.sh` with the generator of the build and the pinned inputs copied
by that module's `generator-input` execution, and fails when the committed tree or the reports differ from the fresh run.
A type the generator cannot generate goes into `bridge-handwritten.txt` (the generator writes a skeleton once, then it is
edited by hand); `bridge-callbacks.txt` lists the callback interfaces that get a reverse adapter. Options and decisions:
[tools/bridge-generator/README.md](../../tools/bridge-generator/README.md).

### Scanning an extension

`foreign-references.txt` lists the Camunda members the verified extension jars reference: the work list of the
hand-written part. It is produced by `tools/bridge-generator/scan/scan.py` (see its README for the arguments), and its unit
test runs with:

```bash
python3 -m unittest discover -s tools/bridge-generator/scan -p 'test_*.py'   # from the repository's root
```

A newer extension version is added by scanning its jars, regenerating and extending the verification module and
`verified-extensions.txt`; `ReadmeClaimMatchesVerificationTest` keeps the claim, the list and the verification modules
equal. The scout-extensions skill compares the Camunda Community Hub's released repositories with
`verified-extensions.txt`.

### Tests that depend on the garbage collector

`BridgeTest`, `WeakIdentityCacheTest` and `WeakIdentityMapTest` prove that the facade caches hold their keys weakly (an
entry or a wrapped object is collected once nothing else holds it): they call `System.gc()` in a loop until it is gone or
5 seconds have passed. They need a JVM that honours `System.gc()` (not `-XX:+DisableExplicitGC`).

### Sources and attribution

The API declarations derive from Camunda 7.24.0 (tag `7.24.0` of camunda/camunda-bpm-platform, commit
`43f5c7f41c46af2e2b7e35ed85290b117400b939`, Apache-2.0); see [NOTICE](NOTICE) and [origin.yml](origin.yml). The bridge is a
re-implementation: the Camunda classes in the bridge jars carry the API signatures only (every file in a foreign package
starts with the "Ported from" header), the implementation behind them is written for Operaton. The hand-written runtime
is ported from [`plugins/cibseven-bridge`](../cibseven-bridge/README.md) of this repository (itself derived from CIB seven
2.2.0); the files whose bodies came from CIB seven's own source keep that attribution in their header and in the NOTICE.
The Camunda version is mirrored in `camunda.version` of the aggregator POM; Dependabot ignores the mirrored and verified
groups (`org.camunda.bpm:*`, `org.camunda.bpm.*:*`, `org.camunda.commons:*`, `org.camunda.connect:*`,
`org.camunda.spin:*`, `org.camunda.community:*`, `org.camunda.community.*:*`, `io.holunda.data:*`), because the mirrored
and the verified versions are pinned facts, changed only by regenerating and re-verifying. It does not ignore
`org.camunda.feel`, a dependency of the Operaton engine. Dependabot raises no security update for the ignored groups
either: when Camunda 7 or a verified extension releases a security fix, check it by hand and regenerate the bridge.

### Convention exceptions

Facade types live in the foreign packages (`org.camunda.**`) inside the bridge jars, a second package root beside
`io.github.kthoms.operaton.plugin.camundabridge` ([module-structure.md](../../docs/conventions/module-structure.md)). Any
Operaton `impl` type may be used, as whitelisted for `*-bridge` plugins in
[internal-api.md](../../docs/conventions/internal-api.md).

## Internal API

The Operaton `impl` types production code uses (hand-written and generated, in the published modules), per
package. Almost all appear because the Camunda 7 API itself declares them (callbacks such as `ProcessEnginePlugin`,
`BpmnParseListener`, `CommandContext`, the parse model): the bridge pairs each with Operaton's. The hand-written
code adds `BuiltinExceptionCode` (the default error code), `EnsureUtil` (the `BpmnError` setters) and the typed value
implementations (file and object values keep their state). The engine wiring (`CamundaBridgePlugin` and
`camundabridge.internal`) adds what swapping Camunda 7 delegates needs: the class-delegate and delegate-expression
behaviours and listeners it subclasses or rebuilds (`ClassDelegate*`, `DelegateExpression*`,
`ServiceTask*ActivityBehavior`, `CallActivityBehavior`), the parse model it reads (`BpmnParse` constants,
`FieldDeclaration`, `FixedValue`, `TaskDefinition`, `CoreModelElement`, `UserTaskActivityBehavior`,
`HumanTaskActivityBehavior`), `ClassDelegateUtil`, `ReflectUtil` and `ClassLoaderUtil` (instantiating delegate
classes as the engine does, and looking them up at deployment with the engine's class loaders without initializing them), and `JuelExpressionManager` (its expression factory is wrapped so method expressions pass Camunda 7
arguments; the current factory is read from its protected `expressionFactory` field, which has no getter, by
reflection; the engine fails to start, naming the field, where that read is refused). A Camunda 7 identity provider
(`setIdentityProviderSessionFactory`) adds the identity types: Operaton's `ReadOnlyIdentityProvider`, whose queries
the bridge implements as subclasses of Operaton's `UserQueryImpl`, `GroupQueryImpl` and `TenantQueryImpl` that copy
the criteria, the paging (`Page`, `AbstractQuery`) and the orderings (`QueryOrderingProperty`, `Direction`, the
`*QueryProperty` constants) onto the provider's own query; the entities a provider builds (`UserEntity`,
`GroupEntity`, `AuthorizationEntity`), the `AuthorizationManager` of the command context, `IdentityProviderException`
and `QueryMaxResultsLimitUtil` (the engine's query result limit on a Camunda 7 query, as in Camunda 7); Operaton's `CaseExecutionState`, whose state codes and names the hand-written Camunda 7 `CaseExecutionState` constants carry. The facades over the parse objects a Camunda 7 parse or transform listener receives
(`ActivityImpl`, `TransitionImpl`, `ProcessDefinitionEntity`, `CmmnActivity`, `CmmnCaseDefinition`, `Element`, and
through them `TaskDefinition` and the activity behaviours, `ActivityBehavior` and `CmmnActivityBehavior` among them)
use those types' public members only; the engine's plugin list is shown to Camunda 7 code with Operaton's
`CompositeProcessEnginePlugin` (the Spring Boot starter's composite of the plugin beans) as a Camunda 7 composite.
The Camunda 7 configuration classes an extension instantiates or subclasses (`StandaloneInMemProcessEngineConfiguration`)
are built over Operaton's `StandaloneInMemProcessEngineConfiguration` (subclassed, so the extension's `init()` runs
inside Operaton's); the test support reads a `camunda.cfg.xml` as Operaton's `BeansConfigurationHelper` does, with its
`SpringBeanFactoryProxyMap`. A Camunda 7 event handler that subclasses `CompensationEventHandler` reaches Operaton's;
the compensation boundary event is read under Operaton's `BpmnProperties` key, and the execution of the current
`BpmnExecutionContext` is shown as a Camunda 7 `ExecutionEntity` (its engine services only).
 The Camunda API declares more of the batch and persistence internals than the hand-written part of the bridge
needs elsewhere, because the custom-batch extension implements them: its `BatchJobHandler`s (`BatchEntity`,
`BatchJobConfiguration`, `BatchJobContext`, `BatchJobDeclaration`, `JobHandler`, `JobDeclaration`,
`JobHandlerConfiguration`) and their persistence (`DbEntityManager`, `DbEntity`, `BatchManager`, `ByteArrayManager`,
`ByteArrayEntity`, `JobManager`, `JobDefinitionEntity`, `MessageEntity`, `JobQueryProperty`), plus `DbSqlSessionFactory`,
`HistoryLevel`, `EventType` and `StringUtil` of the engine configuration and entity types; the bridge pairs each with
Operaton's, and registers a Camunda batch handler in Operaton's job and batch handler maps.

- `org.operaton.bpm.engine.impl`: `AbstractQuery`, `Direction`, `GroupQueryImpl`, `GroupQueryProperty`, `JobQueryProperty`, `Page`, `ProcessDefinitionQueryImpl`, `ProcessEngineImpl`, `QueryOrderingProperty`, `TenantQueryImpl`, `TenantQueryProperty`, `UserQueryImpl`, `UserQueryProperty`
- `org.operaton.bpm.engine.impl.batch`: `BatchEntity`, `BatchJobConfiguration`, `BatchJobContext`, `BatchJobDeclaration`, `BatchJobHandler`
- `org.operaton.bpm.engine.impl.bpmn.behavior`: `CallActivityBehavior`, `ClassDelegateActivityBehavior`, `ServiceTaskDelegateExpressionActivityBehavior`, `ServiceTaskJavaDelegateActivityBehavior`, `UserTaskActivityBehavior`
- `org.operaton.bpm.engine.impl.bpmn.helper`: `BpmnProperties`
- `org.operaton.bpm.engine.impl.bpmn.listener`: `ClassDelegateExecutionListener`, `DelegateExpressionExecutionListener`
- `org.operaton.bpm.engine.impl.bpmn.parser`: `BpmnParse`, `BpmnParseListener`, `FieldDeclaration`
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
- `org.operaton.bpm.engine.impl.db`: `DbEntity`
- `org.operaton.bpm.engine.impl.db.entitymanager`: `DbEntityManager`
- `org.operaton.bpm.engine.impl.db.sql`: `DbSqlSessionFactory`
- `org.operaton.bpm.engine.impl.el`: `Expression`, `ExpressionManager`, `FixedValue`, `JuelExpressionManager`
- `org.operaton.bpm.engine.impl.errorcode`: `BuiltinExceptionCode`
- `org.operaton.bpm.engine.impl.event`: `CompensationEventHandler`, `EventHandler`, `EventType`
- `org.operaton.bpm.engine.impl.history`: `HistoryLevel`
- `org.operaton.bpm.engine.impl.identity`: `Account`, `Authentication`, `IdentityProviderException`, `ReadOnlyIdentityProvider`
- `org.operaton.bpm.engine.impl.interceptor`: `Command`, `CommandContext`, `CommandExecutor`, `Session`, `SessionFactory`
- `org.operaton.bpm.engine.impl.jobexecutor`: `JobDeclaration`, `JobHandler`, `JobHandlerConfiguration`
- `org.operaton.bpm.engine.impl.mock`: `Mocks`
- `org.operaton.bpm.engine.impl.persistence.entity`: `AuthorizationEntity`, `AuthorizationManager`, `BatchManager`, `ByteArrayEntity`, `ByteArrayManager`, `EventSubscriptionEntity`, `ExecutionEntity`, `GroupEntity`, `JobDefinitionEntity`, `JobEntity`, `JobManager`, `MessageEntity`, `ProcessDefinitionEntity`, `TimerEntity`, `UserEntity`
- `org.operaton.bpm.engine.impl.pvm.delegate`: `ActivityBehavior`, `ActivityExecution`
- `org.operaton.bpm.engine.impl.pvm.process`: `ActivityImpl`, `ProcessDefinitionImpl`, `ScopeImpl`, `TransitionImpl`
- `org.operaton.bpm.engine.impl.task`: `TaskDefinition`
- `org.operaton.bpm.engine.impl.task.listener`: `ClassDelegateTaskListener`, `DelegateExpressionTaskListener`
- `org.operaton.bpm.engine.impl.test`: `TestHelper`
- `org.operaton.bpm.engine.impl.util`: `ClassDelegateUtil`, `ClassLoaderUtil`, `ClockUtil`, `EnsureUtil`, `QueryMaxResultsLimitUtil`, `ReflectUtil`, `StringUtil`
- `org.operaton.bpm.engine.impl.util.xml`: `Element`, `Namespace`
- `org.operaton.bpm.engine.impl.variable`: `VariableDeclaration`
- `org.operaton.bpm.engine.impl.variable.listener`: `ClassDelegateCaseVariableListener`, `DelegateExpressionCaseVariableListener`
- `org.operaton.bpm.engine.variable.impl.value`: `FileValueImpl`, `ObjectValueImpl`
- `org.operaton.bpm.model.cmmn.impl.instance`: `CasePlanModel`
- `org.operaton.connect.impl`: `AbstractConnector`, `AbstractConnectorRequest`, `AbstractConnectorResponse`, `AbstractRequestInvocation`
