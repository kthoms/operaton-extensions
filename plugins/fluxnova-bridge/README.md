# Bridge for Fluxnova extensions

Lets a named list of released FINOS Fluxnova extensions run unchanged on Operaton 2.x: the bridge jars contain the
Fluxnova engine API (`org.finos.fluxnova.bpm.**`), implemented over Operaton, and a process engine plugin that runs
the foreign plugins, delegates and listeners. Built on the generator and runtime of the
[Camunda 7 bridge](../camunda-bridge/README.md) (Fluxnova 3.1.1 is a fork of Camunda 7.24.0, not of CIB seven, so the
Camunda bridge is the port template, not the CIB seven bridge; see the plan's Architecture section for the ruling).

> **Incubating** (issue [#466](https://github.com/kthoms/operaton-extensions/issues/466)): no artifact is released
> yet (`0.1.0-SNAPSHOT`). The FINOS Fluxnova extensions listed under [Compatibility](#compatibility) are verified on
> Operaton 2.0, 2.1 and 2.2.

Not affiliated with, endorsed or sponsored by FINOS or the Fluxnova project. Fluxnova is a project of the Fintech
Open Source Foundation (FINOS), named only to describe compatibility.

## When to use

When a process application depends on a released FINOS Fluxnova extension (the AI/MCP plugins, the testing family)
that has no Operaton counterpart, and you want to run the extension's released jar as it is, not a fork.

How it works: the bridge jars contain the Fluxnova engine API (`org.finos.fluxnova.bpm.**`), implemented over the
Operaton engine; a Fluxnova extension, compiled against that API, finds its classes where it expects them. An
Operaton process engine plugin (`FluxnovaBridgePlugin`) runs the extension's Fluxnova plugins and swaps the
delegates, listeners and expressions that the extension's classes implement for wrappers Operaton can call. Objects
cross the boundary as facades over the Operaton object (a Fluxnova `DelegateExecution` over an Operaton one) and the
other way as adapters over the Fluxnova object, so the same engine object seen twice is `==` and `equals` while its
facade lives.

When not to use it:

- **Never next to the real Fluxnova engine.** The bridge jars declare the same classes; the build bans
  `org.finos.fluxnova.bpm:fluxnova-engine*` (and the other foreign-engine artifacts, see
  [Development](#development)) in its own modules, and each extension is added without the foreign engine (see
  [Installation](#installation)).
- **An extension that is not in the verified list** may call a member of the Fluxnova API that the bridge does not
  back: that call throws `UnsupportedOperationException("not implemented in the Fluxnova bridge: <Type>#<method>")`,
  and a class the bridge does not declare fails to load. The bridge declares the public API of Fluxnova 3.1.1 only.
- **Fluxnova's own Connect and Spin plugins** (`fluxnova-engine-plugin-connect`, `fluxnova-engine-plugin-spin`) are
  not bridged: Operaton has its own Connect and Spin plugins, and a Fluxnova connector or Spin value crosses the
  engine boundary as a library on the class path (see [Not supported](#not-supported) and
  [Example](#example)) instead.
- **Fluxnova's web applications, REST API and DMN engine** (`fluxnova-webapp-*`, `fluxnova-engine-rest*`,
  `fluxnova-engine-dmn`) are out of this bridge's scope (see [Not supported](#not-supported)).

## Installation

No artifact is released yet; the coordinates will be (all with the groupId
`io.github.kthoms.operaton.plugin.fluxnova-bridge`):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.fluxnova-bridge</groupId>
  <artifactId>fluxnova-bridge-plugin</artifactId>
  <version>VERSION</version>
</dependency>
```

| Artifact | Add it when |
|---|---|
| `fluxnova-bridge-plugin` | always: the Fluxnova engine API over Operaton, the engine plugin |
| `fluxnova-bridge-plugin-spring-boot-starter` | the application is a Spring Boot application: runs the Fluxnova plugin beans and defines the Fluxnova views of the engine and its services |
| `fluxnova-bridge-plugin-connect` | an extension (or your own process) uses a Fluxnova connector: it is registered in Operaton's connector registry |
| `fluxnova-bridge-plugin-spring` | Fluxnova's Spring classes are used (`SpringProcessEngineConfiguration`, `SpringProcessEnginePlugin`); the starter brings it |
| `fluxnova-bridge-plugin-test` | test scope: `fluxnova-bpm-junit5`/`-assert` run on the bridge (ported into this module, not a separate verified family) |

Plain engine: the dependency above, the Fluxnova extension, and the bridge plugin in the engine's plugin list (see
[Usage](#usage)). Spring Boot: the starter beside Operaton's Spring Boot starter and the extension; no further
configuration. A shared engine or distribution (`bpm-platform.xml`) is not verified.

Add each Fluxnova extension **without the Fluxnova engine**, excluding what pulls the foreign engine in:

```xml
<dependency>
  <groupId>org.finos.fluxnova.bpm</groupId>
  <artifactId>fluxnova-engine-plugins-ai-mcp-server</artifactId>
  <version>2.0.0</version>
  <exclusions>
    <exclusion>
      <groupId>org.finos.fluxnova.bpm</groupId>
      <artifactId>*</artifactId>
    </exclusion>
  </exclusions>
</dependency>
```

The exclusions each verification module declares are the tested truth:

| Artifact | Exclusions |
|---|---|
| `fluxnova-engine-plugins-ai-mcp-server`, `fluxnova-engine-plugins-ai-mcp-start-event` | `org.finos.fluxnova.bpm:*` |
| `fluxnova-bpm-testing` | `org.finos.fluxnova.bpm:*`, `org.finos.fluxnova.bpm.springboot:*`, `org.finos.fluxnova.bpm.webapp:*` (its transitive webapp/rest/Spring Boot starters are not bridgeable and must be excluded or replaced) |
| `fluxnova-bpm-testing-mockito`, `-process-coverage` | `org.finos.fluxnova.bpm:*` |
| `fluxnova-bpm-testing-regression` | `org.finos.fluxnova.bpm:*`, `org.finos.fluxnova.bpm.springboot:*`, `org.finos.fluxnova.bpm.webapp:*` (it depends on the full `fluxnova-bpm-testing` transitively, with no exclusions of its own; adding only `-regression` with just `org.finos.fluxnova.bpm:*` excluded still pulls in its Spring Boot/webapp starters, confirmed with `mvn dependency:tree -Dverbose=true` against a standalone POM declaring only `-regression`) |

What a project needs beside the extension:

| Extension | Needs |
|---|---|
| AI/MCP plugins (`fluxnova-engine-plugins-ai-mcp-server`, `-ai-mcp-start-event`) | a `McpSyncServer` bean (for example `org.springframework.ai:spring-ai-starter-mcp-server-webmvc`); both plugins' own released Spring Boot auto-configurations then wire a `ToolRegistry` and a `FluxnovaBridgePlugin`-compatible `ProcessEnginePlugin` bean automatically, given the bridge starter's Fluxnova `RuntimeService`/`RepositoryService` beans. Outside Spring, build them by hand and add them to `FluxnovaBridgePlugin#setForeignPlugins` (see [Usage](#usage)) |
| testing family (`fluxnova-bpm-testing`, `-mockito`, `-process-coverage`, `-regression`) | the exclusions above; `fluxnova-bpm-junit5`/`-assert` are part of the bridge's own test module, not a separate dependency |

## Usage

Add the Fluxnova extension jar (without the Fluxnova engine) next to the bridge.

**Spring Boot.** The starter adds the bridge plugin to Operaton's engine and runs every Fluxnova plugin bean: the
plugin bean of an extension's own auto-configuration (the AI/MCP plugins' own auto-configurations), or one you
define. A plugin listed on your own `FluxnovaBridgePlugin` bean and defined as a bean runs once. With a single (or
`@Primary`) `ProcessEngine` bean, Fluxnova's views of the engine and its services are beans named
`fluxnovaProcessEngine`, `fluxnovaRuntimeService` and so on, for Fluxnova code that injects them by type. Nothing
else is configured: see the [example](example/).

**Plain engine.** Give the Fluxnova plugins to `FluxnovaBridgePlugin` and put it in the engine's plugin list:

```java
FluxnovaBridgePlugin bridge = new FluxnovaBridgePlugin();
bridge.setForeignPlugins(List.of(/* the extension's Fluxnova ProcessEnginePlugin(s) */));

StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
configuration.getProcessEnginePlugins().add(bridge);
ProcessEngine engine = configuration.buildProcessEngine();
```

With the connect module on the class path the plugin registers the Fluxnova connectors in Operaton's connector
registry when the engine is built; without an engine, `ForeignConnectors.registerAll()` registers them.

**In a process model.** Name Fluxnova classes where a model names a delegate, a listener or a variable mapping
(`class`, `delegateExpression`, `expression`, in the `operaton:` namespace); the bridge swaps them when the process
is parsed:

- A delegate or listener class that implements the Fluxnova callback (`JavaDelegate`, `ExecutionListener`,
  `TaskListener`, `CaseExecutionListener`, variable mapping and others) runs with a Fluxnova `DelegateExecution`; a
  class that cannot be loaded at deployment is logged at INFO and left to Operaton, which fails at run time as it
  does for any class it cannot load.
- Method expressions (`${guard.check(execution)}`) convert the Operaton arguments to Fluxnova ones through the
  engine's EL resolver when the called public method (a unique one, by name) takes Fluxnova types; this needs
  Operaton's `JuelExpressionManager` (the default).
- A Fluxnova `BpmnError` thrown by an extension's delegate reaches the error boundary event, with no incident. An
  extension's own exception that extends the Fluxnova `ProcessEngineException` (or another engine exception) arrives
  in Operaton as the cause of Operaton's counterpart exception; when it crosses back to the extension's code, it is
  the identical original.
- Typed values (null, object JSON, dates, files, bytes, Spin `json`/`xml`) set on one side are read unchanged on the
  other; see [Example](#example) for the Spin `json` round trip.
- A Fluxnova connector, registered through Fluxnova's own `ConnectorProvider` service file, is reached from an
  Operaton connector service task through `org.finos.fluxnova.connect.Connectors`, republished in Operaton's own
  connector registry (`ForeignConnectors.registerAll()`); see [Example](#example).

**Engine-wide effects.** With the bridge plugin in the engine, even when no Fluxnova plugin is given, the bridge
wraps the engine's expression factory and rebuilds the behaviour of every element that declares a delegate
expression, for the whole engine. Plain Operaton expressions, delegates and listeners behave as before.

## Configuration

The Spring Boot starter has one property; the bridge plugin has no other settings. A Fluxnova extension is
configured as it documents it (its own properties or plugin setters).

| Property | Type | Default | Meaning |
|---|---|---|---|
| `operaton.extensions.plugin.fluxnova-bridge.enabled` | boolean | `true` | Whether the bridge is configured: the bridge plugin, the Fluxnova plugin beans it runs and the Fluxnova views of the engine and its services |
| `FluxnovaBridgePlugin#setForeignPlugins(List)` | Fluxnova `ProcessEnginePlugin`s | none | The Fluxnova plugins the bridge runs; de-duplicated by identity |

`fluxnova.bpm.*` and `operaton.bpm.*`: Operaton's engine and its Spring Boot starter read `operaton.bpm.*`; the
bridge reads no `fluxnova.bpm.*` property and does not translate any. A Fluxnova extension keeps its own prefix,
which it reads itself.

## Compatibility

Operaton 2.0, 2.1 and 2.2 are declared in `extension.yml`; each is built in CI at its latest patch, and
`EngineVersionCanaryTest` fails a matrix entry that runs on another engine version. The Fluxnova version mirrored is
3.1.1 (tag `v3.1.1` of `finos/fluxnova-bpm-platform`, Apache-2.0).

Verified with the listed FINOS Fluxnova extensions, checked on 2026-12-28 on Operaton 2.0, 2.1 and 2.2, except
`fluxnova-backward-compatibility-plugin`, `fluxnova-dmn-junit5`, `fluxnova-engine-plugin-connect`,
`fluxnova-engine-plugin-spin` and the superseded `fluxnova-bpm-testing:1.0.1` (see "Not supported"). Each artifact
below is listed with the verification test that exercises it, in a real embedded engine (no mocks of engine APIs);
the versions are the ones the verification modules declare, read from Maven Central on 2026-12-27. "All Fluxnova
extensions" is not claimed: an extension or a version that is not listed is not verified.

<!-- verified-extensions:begin (kept equal to verified-extensions.txt by ReadmeClaimMatchesVerificationTest) -->
- `org.finos.fluxnova.bpm:fluxnova-engine-plugins-ai-mcp-server:2.0.0` (`AiMcpVerificationTest`)
- `org.finos.fluxnova.bpm:fluxnova-engine-plugins-ai-mcp-start-event:2.0.0` (`AiMcpVerificationTest`)
- `org.finos.fluxnova.bpm.test:fluxnova-bpm-testing:2.0.0` (`FluxnovaBpmTestingVerificationTest`)
- `org.finos.fluxnova.bpm.test:fluxnova-bpm-testing-mockito:2.0.0` (`MockitoVerificationTest`)
- `org.finos.fluxnova.bpm.test:fluxnova-bpm-testing-process-coverage:2.0.0` (`ProcessCoverageVerificationTest`)
- `org.finos.fluxnova.bpm.test:fluxnova-bpm-testing-regression:2.0.0` (`RegressionAggregateTest`)
<!-- verified-extensions:end -->

### Versions

Two version ranges apply: the Operaton versions the bridge runs on, and the Fluxnova API it declares.

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The bridge is one jar for all three minors: the generated code calls only members that Operaton 2.0.0 has, and the
hand-written code uses no Operaton member added after 2.0; the release jar is compiled against the newest minor. CI
runs the bridge's artifact modules, the generator's tests and every verification module (a real embedded engine, no
mocks of engine APIs) on **every** declared minor (`-Doperaton.version`); the example (with its Testcontainers IT)
runs once, at the default Operaton version of the parent POM, in the whole-extension build. Pull requests into
`main` build the newest declared minor only; pushes to `main` and `release` and manual runs build all three.
Operaton 1.x is out of scope.

The Fluxnova side is pinned: the API mirrors **Fluxnova 3.1.1** (`fluxnova.version`, tag `v3.1.1` of
`finos/fluxnova-bpm-platform`, Apache-2.0), and the extensions are the versions in the list above. Another Fluxnova
version, or an extension version that is not listed, is not verified and not claimed; Dependabot ignores the
Fluxnova groups for that reason (see [Development](#development)).

Versions behind the list:

- **AI/MCP plugins** 2.0.0, the only released version; built against `fluxnova-engine:3.0.0` provided, confirmed
  binary-compatible with the mirrored 3.1.1 (no reference to either of the two 3.0.0→3.1.1 breaking changes;
  `AiMcpVerificationTest`).
- **Testing family** 2.0.0, the newest release that declares `fluxnova-parent:3.0.1` (not above the mirrored
  version); `fluxnova-bpm-testing:1.0.1` and its predecessor artifactId (`bpm-testing`, version 1.0.0) target the
  older `fluxnova-engine:2.0.1` (2.x/Spring 6) generation and are excepted (see "Not supported").

### Not supported

An artifact of a verified family (or a sibling artifact of the same group) that cannot run next to the bridge
(`except`, with its reason):

- except org.finos.fluxnova.plugins:fluxnova-backward-compatibility-plugin: preInit references the real engine's ScriptPreprocessor type, banned from this bridge's classpath: registering the plugin crashes with NoClassDefFoundError before the bridge's own NotImplemented guard on setEnableScriptPreprocessing is ever reached (BackwardCompatibilityPluginRequiresScriptPreprocessingTest)
- except org.finos.fluxnova.bpm.dmn:fluxnova-dmn-junit5: requires fluxnova-engine-dmn's API to be bridged (the released POM depends on it, provided scope; its DmnEngineExtension constructs a DmnEngineConfiguration directly); out of this bridge's scope (the Camunda bridge likewise does not bridge camunda-engine-dmn): DmnEngine/DmnEngineConfiguration are OMITTED from bridge-name-map.txt and absent from bridge-handwritten.txt, so using the extension fails to link with NoClassDefFoundError (DmnJunit5RequiresUnbridgedDmnEngineTest)
- except org.finos.fluxnova.bpm:fluxnova-engine-plugin-connect: platform-internal plugin wiring Fluxnova's own Connect; Operaton has its own Connect plugin and bridging this needs the Connect APIs bridged too, which this plan does not do (the generic ForeignConnectorProvider adapter already in the template covers the connector surface the AI plugins and testing family need): registering ConnectProcessEnginePlugin and building the engine fails with UnsupportedOperationException naming the generated-but-unimplemented ClassLoaderUtil#getClassloader, its preInit's first call (ConnectAndSpinPluginsRequireTheirOwnSpiTest)
- except org.finos.fluxnova.bpm:fluxnova-engine-plugin-spin: platform-internal plugin wiring Fluxnova's own Spin; Operaton has its own Spin plugin and bridging this needs the Spin APIs bridged too, which this plan does not do (the generic ForeignConnectorProvider adapter already in the template covers the connector surface the AI plugins and testing family need): registering SpinProcessEnginePlugin and building the engine fails with UnsupportedOperationException naming the generated-but-unimplemented ClassLoaderUtil#getClassloader, its preInit's first call (ConnectAndSpinPluginsRequireTheirOwnSpiTest)
- except org.finos.fluxnova.bpm.test:fluxnova-bpm-testing:1.0.1: targets fluxnova-engine 2.0.1 (the 2.x/Spring 6 line, confirmed from the released POM's parent fluxnova-bpm-testing-parent:1.0.1 -> fluxnova-parent:2.0.1, version.fluxnova=2.0.1, imported into fluxnova-bom), a different platform generation than the 3.1.1 this bridge mirrors; the old id org.finos.fluxnova.bpm.test:bpm-testing:1.0.0 is its predecessor, same generation (SupersededTestingGenerationPomTest)

Each line is backed by a passing expected-failure test that asserts the exact failure; it is the evidence for the
exception and does not count as verification.

### Not backed by the bridge

- A Fluxnova class that none of the engine's class loaders can link because it needs a Fluxnova type the bridge does
  not provide fails its deployment with a `ProcessEngineException` naming the missing type. A class that cannot be
  found at all, and any other linkage error, is left to Operaton exactly as without the bridge.
- Members of a Fluxnova type that no listed extension calls throw `UnsupportedOperationException("not implemented
  in the Fluxnova bridge: <Type>#<method>")`, built in one place (`NotImplemented.of`): see "Type coverage" below.
- **The Configuration API** (`ConfigurationService(+Impl)`, `engine.configuration.Configuration`,
  `ConfigurationEntity`/`Manager`, the five `*ConfigurationCmd` classes), added in Fluxnova 3.0.0 and absent from
  Camunda 7.24: `foreign-references.txt` shows no verified family references it, so `ProcessEngine#getConfigurationService()`
  and `ProcessEngineConfiguration#getConfigurationService()` both return a non-null facade
  (`ConfigurationServiceImpl`) whose every method throws `NotImplemented` — the type exists (so
  `everyFluxnovaMemberExists` passes on `ProcessEngine`), nothing behind it does
  (`ConfigurationServiceIsExposedOrExceptedTest`). A verified-family test must not accidentally rely on it returning
  something real: none does, by construction, since none calls it.

### Type coverage

What the bridge declares of the Fluxnova 3.1.1 engine API, per package (below `org.finos.fluxnova.bpm`): the
generator's `bridge-name-map.txt` (one line per generated type and per member it maps to an Operaton member, or
marks `NOT-IMPLEMENTED`) and `bridge-handwritten.txt` (the types written by hand: the generator only writes a
skeleton once, the rest is edited). A hand-written type backs what the verified extensions call; its other members
throw the not-implemented error.

| Package (below `org.finos.fluxnova.bpm`) | Generated types | Hand-written types | Not backed types | Members mapped | Members marked not implemented |
|---|---:|---:|---:|---:|---:|
| `engine` | 27 | 13 | 1 | 608 | 23 |
| `engine.authorization` | 4 | 13 | 1 | 43 | 0 |
| `engine.batch` | 4 | 0 | 0 | 67 | 0 |
| `engine.batch.history` | 2 | 0 | 0 | 30 | 0 |
| `engine.configuration` | 0 | 0 | 1 | 0 | 0 |
| `engine.context` | 0 | 2 | 0 | 0 | 0 |
| `engine.delegate` | 19 | 1 | 1 | 298 | 24 |
| `engine.dmn` | 2 | 0 | 0 | 10 | 0 |
| `engine.exception` | 5 | 0 | 0 | 0 | 0 |
| `engine.exception.cmmn` | 5 | 0 | 0 | 0 | 0 |
| `engine.exception.dmn` | 3 | 0 | 0 | 0 | 0 |
| `engine.externaltask` | 8 | 0 | 0 | 131 | 0 |
| `engine.filter` | 2 | 0 | 0 | 27 | 0 |
| `engine.form` | 8 | 0 | 1 | 40 | 0 |
| `engine.history` | 63 | 3 | 0 | 1204 | 5 |
| `engine.identity` | 10 | 1 | 0 | 90 | 0 |
| `engine.impl` | 0 | 12 | 0 | 0 | 0 |
| `engine.impl.batch` | 1 | 4 | 0 | 10 | 0 |
| `engine.impl.bpmn.behavior` | 0 | 5 | 0 | 0 | 0 |
| `engine.impl.bpmn.helper` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.bpmn.parser` | 1 | 2 | 0 | 38 | 0 |
| `engine.impl.cfg` | 1 | 5 | 0 | 3 | 0 |
| `engine.impl.cmmn.behavior` | 0 | 2 | 0 | 0 | 0 |
| `engine.impl.cmmn.entity.runtime` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.cmmn.execution` | 0 | 2 | 0 | 0 | 0 |
| `engine.impl.cmmn.model` | 0 | 3 | 0 | 0 | 0 |
| `engine.impl.cmmn.transformer` | 1 | 0 | 0 | 13 | 0 |
| `engine.impl.context` | 0 | 4 | 0 | 0 | 0 |
| `engine.impl.core.instance` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.core.model` | 0 | 3 | 0 | 0 | 0 |
| `engine.impl.core.variable.mapping` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.core.variable.scope` | 0 | 3 | 0 | 0 | 0 |
| `engine.impl.db` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.db.entitymanager` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.db.sql` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.event` | 1 | 2 | 0 | 2 | 0 |
| `engine.impl.history` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.identity` | 1 | 1 | 0 | 13 | 0 |
| `engine.impl.interceptor` | 3 | 2 | 0 | 4 | 1 |
| `engine.impl.jobexecutor` | 1 | 2 | 0 | 4 | 0 |
| `engine.impl.persistence` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.persistence.entity` | 0 | 16 | 0 | 0 | 0 |
| `engine.impl.pvm.process` | 0 | 4 | 0 | 0 | 0 |
| `engine.impl.pvm.runtime` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.task` | 0 | 1 | 0 | 0 | 0 |
| `engine.impl.util` | 0 | 2 | 0 | 0 | 0 |
| `engine.impl.util.xml` | 0 | 2 | 0 | 0 | 0 |
| `engine.impl.variable` | 0 | 1 | 0 | 0 | 0 |
| `engine.management` | 24 | 3 | 0 | 169 | 0 |
| `engine.migration` | 12 | 2 | 0 | 55 | 0 |
| `engine.query` | 5 | 0 | 0 | 16 | 0 |
| `engine.repository` | 29 | 6 | 0 | 364 | 0 |
| `engine.runtime` | 45 | 0 | 0 | 643 | 6 |
| `engine.task` | 10 | 1 | 0 | 230 | 2 |
| `engine.telemetry` | 8 | 0 | 1 | 22 | 1 |
| `engine.test` | 0 | 1 | 0 | 0 | 0 |
| **Total** | 305 | 134 | 6 | 4134 | 62 |

(`engine.impl.*` above is Fluxnova's own internal API, part of the mirrored surface, not to be confused with
Operaton's `impl` types the bridge itself uses — see [Internal API](#internal-api).) Derived from
`bridge-name-map.txt` and `bridge-handwritten.txt`, re-run whenever the generator output changes (no
`ReadmeTypeCoverageTest` exists for this bridge; keep it in step by hand).

### Outside the claim

Build-time tooling (a Maven plugin, archetype, BOM or parent POM) that loads no Fluxnova engine API at run time, so
it is not an "extension" in this claim's sense (research report §3a):

<!-- build-tooling:begin -->
- `org.finos.fluxnova.bpm.test:fluxnova-bpm-coverage-collection-plugin` — Maven plugin, not an engine extension
- `org.finos.fluxnova.bpm.test:fluxnova-bpm-testing-archetype` — Maven archetype, no engine API
- `org.finos.fluxnova.bpm.test:fluxnova-bpm-testing-bom` — BOM, no code
- `org.finos.fluxnova.bpm.test:fluxnova-bpm-testing-parent` — parent POM, no code
- `org.finos.fluxnova.bpm:fluxnova-bpm-archunit` — platform build/test utility (ArchUnit), not an engine extension
- `org.finos.fluxnova.bpm:fluxnova-test-utils-testcontainers` — platform build/test utility (Testcontainers), not an engine extension
<!-- build-tooling:end -->

`fluxnova-bpm-junit5` and `fluxnova-bpm-assert` are part of the bridged API itself (ported into
`fluxnova-bridge-plugin-test`, like `camunda-bpm-junit5`/`-assert` in the Camunda 7 bridge), not a separate verified
family or an "outside the claim" entry.

A predecessor artifactId named in an except line's reason above, not itself excepted at a pinned version:

<!-- superseded-artifact-ids:begin -->
- `org.finos.fluxnova.bpm.test:bpm-testing` — predecessor artifactId of `fluxnova-bpm-testing`, superseded (see "Not supported")
<!-- superseded-artifact-ids:end -->

## Example

[`example/`](example/): a Spring Boot application that greets a user through a process started by the released
Fluxnova AI/MCP plugins' own registered tool, running on Operaton through the bridge. Beyond the AI/MCP plugins
(already proven by the verification module above), the fixture process exercises every remaining SPI kind the
[spec](../../docs/superpowers/specs/2026-12-23-platform-bridges-design.md) requires a reference extension for:

| Spec's SPI kind | Exercised by |
|---|---|
| Engine plugin | `fluxnova-engine-plugins-ai-mcp-server`/`-start-event`, `AiMcpVerificationTest` (verification module) |
| Parse listener | the same two plugins' `McpParseListener`, `AiMcpVerificationTest` |
| Delegate | `fluxnovaTypedDelegateIsSwapped` (`DelegateAdaptersTest`, core module); reused, not reimplemented, by the example's `GreetingDelegate` |
| Listeners | the example's `RecordingExecutionListener` and `RecordingTaskListener`, asserted by `ExampleApplicationIT` |
| Connector provider | the example's `ExampleConnector`, reached through `org.finos.fluxnova.connect.Connectors` and the bridge's `ForeignConnectors`, asserted by `ExampleApplicationIT` |
| Data format | the example's `JsonRoundTripDelegate` (a Spin `json` value, converted at the boundary by `SpinConversions`), asserted by `ExampleApplicationIT` |

Run it from the extension's root with its own `./mvnw`:

```bash
cd plugins/fluxnova-bridge                            # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait    # PostgreSQL
(cd ../.. && ./mvnw -B -ntp -pl tools/bridge-generator -am install)   # once: the shared generator, needed by the build
./mvnw install -Dmaven.test.skip                       # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
```

Its [README](example/README.md) shows the process model, the walkthrough and how the code uses the extension.

## Development

```bash
./mvnw -B -ntp -pl tools/bridge-generator -am install   # once, from the repository's root: the shared generator is
                                                        # a test dependency of the verification module, never released
cd plugins/fluxnova-bridge              # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

Run against one Operaton version with `-Doperaton.version=<x.y.z>` (the versions are in
`compatibility/operaton-<minor>/pom.xml` at the repository's root), one run per declared minor, from the
repository's root, as CI does (`-am` builds and tests the shared generator `tools/bridge-generator`, which the
verification module depends on):

```bash
./mvnw -B -pl plugins/fluxnova-bridge -am -amd verify -Doperaton.version=2.1.6
```

Modules (the folder is the artifactId):

| Module | Released | Contains |
|---|---|---|
| `fluxnova-bridge-plugin` | yes | the Fluxnova engine API over Operaton, the engine plugin |
| `fluxnova-bridge-plugin-connect` | yes | Fluxnova connect support |
| `fluxnova-bridge-plugin-spring` | yes | Fluxnova's Spring classes over Operaton's |
| `fluxnova-bridge-plugin-spring-boot-starter` | yes | auto-configuration and property binding only |
| `fluxnova-bridge-plugin-test` | yes | `fluxnova-bpm-junit5`/`-assert` ported onto the bridge |
| `fluxnova-bridge-plugin-verification`, `-verification-mcp`, `-verification-testing` | no | test-only: wiring canary, engine version canary, split-package check, generator input, claim check, and one module per verified family (AI/MCP plugins; the testing family), so their auto-configurations and static registries never share a classpath |
| `example` | no | runnable example |

The foreign engine (`org.finos.fluxnova.bpm:fluxnova-engine*`, `fluxnova-bpm-junit5`, `fluxnova-bpm-assert*`,
`org.finos.fluxnova.bpm.springboot:*`, `org.finos.fluxnova.bpm.dmn:*`) is banned from every module but the
verification modules by the Enforcer rule `ban-foreign-engine`; the verification modules may depend on
`fluxnova-bpm-assert`, the released test library under test. Each verification module excludes the foreign engine
from the extensions it loads and has a `ForeignEngineAbsentTest`; `NoForeignPackageClashTest` fails when a jar on
the class path other than the bridge's holds a class under a package the bridge declares
(`org/finos/fluxnova/bpm/engine/`, `org/finos/fluxnova/bpm/spring/boot/`,
`org/finos/fluxnova/bpm/engine/test/junit5/`) — the foreign standalone libraries (`fluxnova-bpmn-model`,
`fluxnova-commons-*`, `fluxnova-connect-core`, `fluxnova-spin-*`) legally own their own packages
(`org/finos/fluxnova/bpm/model/`, `org/finos/fluxnova/connect/`, `org/finos/fluxnova/spin/`,
`org/finos/fluxnova/commons/`) and stay on the class path as released.

The `## Internal API` list below is derived mechanically from the published modules (core, connect, spring, spring
boot starter, test): every `org.operaton.**.impl.*` type their compiled classes refer to. There is no
`ReadmeInternalApiTest` for this bridge (unlike the Camunda 7 bridge); re-grep and keep the list in step by hand
when the hand-written runtime changes.

### Design notes and best-guess decisions

- **Ported, not rewritten, two hops.** The hand-written runtime is ported from
  [`plugins/camunda-bridge`](../camunda-bridge/README.md) (itself derived from Camunda 7.24.0) by the rename table
  (`org.camunda.bpm.**` → `org.finos.fluxnova.bpm.**`, `Camunda*` → `Fluxnova*`), a `javax` → `jakarta` switch for
  servlet/transaction/EL (Fluxnova's engine jar uses `jakarta.servlet/transaction/el`;
  `NoJavaxServletOrTransactionReferenceTest` and a real Spring Boot starter context-load test
  (`javaxServletTransactionAndElAreAbsentFromTheRuntimeClasspath`, `StarterTest`) both guard it: a grep alone could
  miss a reflective lookup or a string-built class name), and corrections where Fluxnova 3.1.1 differs from Camunda
  7.24.0 (the Configuration API, added 3.0.0→3.1.x and absent from Camunda 7.24). `PortedTypesMatchFluxnovaApiTest`
  compares the bridge with the Fluxnova 3.1.1 API in both directions.
- **javax → jakarta.** Every hand-written type ported from `camunda-bridge` that referenced `javax.servlet.*` or
  `javax.transaction.*` was rewritten to the `jakarta` equivalent; `javax.script/sql/naming/management/xml` stay
  `javax` (JDK classes, unaffected by the fork).
- **The Configuration API** (Fluxnova-only, Camunda 7.24 has no counterpart): exists on `ProcessEngine` and
  `ProcessEngineConfiguration` (so `everyFluxnovaMemberExists` passes), fully `NotImplemented` behind it, since no
  verified family calls it and Operaton has nothing to adapt it onto (see "Not backed by the bridge").
- **Exceptions crossing the boundary.** An extension's own exception that extends the Fluxnova
  `ProcessEngineException` (or another engine exception) reaches Operaton as the cause of Operaton's counterpart
  exception, and the identical original comes back to extension code.
- **Connectors.** The connect module registers every connector of the Fluxnova registry generically; ids Operaton
  provides itself keep Operaton's connector.
- **Any Operaton `impl` type may be used** (whitelisted for `*-bridge` plugins); each one is listed in
  [Internal API](#internal-api).
- **Claim.** "Verified with the listed FINOS Fluxnova extensions": never "all Fluxnova extensions". Every released
  artifact of a verified family is listed, excepted, or named outside the claim.
- **Fluxnova libraries as released.** The standalone libraries (`fluxnova-bpmn-model`, `fluxnova-commons-*`,
  `fluxnova-connect-core`, `fluxnova-spin-*`) stay on the class path as released, pinned to 3.1.1 in the aggregator
  POM.
- **`VariableOptions` is a deliberate same-name shadow, not a facade.** `fluxnova-commons-typed-values` (one of the
  libraries above) calls `org.finos.fluxnova.bpm.engine.variable.VariableOptions`'s own static factories directly
  from its bytecode, so the bridge ships a hand-written class with that exact binary name (fields, constructors and
  factories mirrored from the real class) rather than a facade compared against it — whichever copy the classpath
  resolves first is the one that runs. This is intentionally excluded from `NoForeignPackageClashTest`'s clash guard
  (see that type's own header and `bridge-handwritten.txt`); it depends on build-tool classpath ordering staying what
  it is today, and a future Maven/shading change that reordered the two jars could silently swap which copy wins.

### Regenerating the API

The Fluxnova API declarations (`fluxnova-bridge-plugin/src/main/generated`, never edited by hand) and the type lists
(`bridge-name-map.txt`, `foreign-public-types.txt`, `bridge-skeleton-closure.txt`, `bridge-ignored-references.txt`)
come from the generator in `tools/bridge-generator`:

```bash
plugins/fluxnova-bridge/generate.sh   # builds the generator, copies fluxnova-engine 3.1.1 and operaton-engine 2.0.0,
                                       # regenerates with --foreign-prefix org.finos.fluxnova
```

The input is pinned (Fluxnova 3.1.1 and Operaton 2.0.0, the lowest declared minor, so generated code calls only
members present in 2.0), independent of `operaton.version`. The drift test `generatedSourcesAreUpToDate`
(`GeneratedSourcesTest` in `fluxnova-bridge-plugin-verification`) runs `generate.sh` with the generator of the build
and the pinned inputs copied by that module's `generator-input` execution, and fails when the committed tree or the
reports differ from the fresh run. A type the generator cannot generate goes into `bridge-handwritten.txt` (the
generator writes a skeleton once, then it is edited by hand); `bridge-callbacks.txt` lists the callback interfaces
that get a reverse adapter.

### Scanning an extension

`foreign-references.txt` lists the Fluxnova members the verified extension jars reference: the work list of the
hand-written part. It is produced by `tools/bridge-generator/scan/scan.py` (see its README for the arguments). A
newer extension version is added by scanning its jars, regenerating and extending the verification modules and
`verified-extensions.txt`; `ReadmeClaimMatchesVerificationTest` keeps the claim, the list and the verification
modules equal. The scout-extensions skill compares FINOS Fluxnova's released artifacts with
`verified-extensions.txt`.

### Sources and attribution

The API declarations derive from Fluxnova 3.1.1 (tag `v3.1.1` of `finos/fluxnova-bpm-platform`, commit
`3ac64ca2c3d7c93f00395e18b9dc3218e5250264`, Apache-2.0, confirmed from `fluxnova-engine:3.1.1`'s own license
chain at Task 1 Step 1c; verified a fork of Camunda 7.24.0 by class-set, member-list and schema-log diffing in
the research report, `docs/superpowers/sdd/.../fluxnova-research/report.md` §1); see [NOTICE](NOTICE). The bridge is a re-implementation: the Fluxnova
classes in the bridge jars carry the API signatures only (every file in a foreign package starts with the "Ported
from" header), the implementation behind them is written for Operaton. The hand-written runtime is ported from
[`plugins/camunda-bridge`](../camunda-bridge/README.md) of this repository (itself derived from Camunda 7.24.0, a
two-hop provenance: Camunda → `camunda-bridge` → `fluxnova-bridge`); the files whose bodies came from Camunda's own
source keep that attribution in their header and in the NOTICE. The Fluxnova version is mirrored in
`fluxnova.version` of the aggregator POM; Dependabot ignores the mirrored and verified groups
(`org.finos.fluxnova.bpm:*`, `org.finos.fluxnova.bpm.*:*`, `org.finos.fluxnova.commons:*`,
`org.finos.fluxnova.connect:*`, `org.finos.fluxnova.spin:*`), because the mirrored and the verified versions are
pinned facts, changed only by regenerating and re-verifying. Dependabot raises no security update for the ignored
groups either: when Fluxnova or a verified extension releases a security fix, check it by hand and regenerate the
bridge.

### Convention exceptions

Facade types live in the foreign packages (`org.finos.fluxnova.**`) inside the bridge jars, a second package root
beside `io.github.kthoms.operaton.plugin.fluxnovabridge`
([module-structure.md](../../docs/conventions/module-structure.md)). Any Operaton `impl` type may be used, as
whitelisted for `*-bridge` plugins in [internal-api.md](../../docs/conventions/internal-api.md).

## Internal API

The Operaton `impl` types production code uses (hand-written and generated, in the published modules: core,
connect, spring, spring boot starter, test), per package. Almost all appear because the Fluxnova API itself
declares them (callbacks such as `ProcessEnginePlugin`, `BpmnParseListener`, `CommandContext`, the parse model): the
bridge pairs each with Operaton's. The engine wiring (`FluxnovaBridgePlugin` and `fluxnovabridge.internal`) adds
what swapping Fluxnova delegates needs: the class-delegate and delegate-expression behaviours and listeners it
subclasses or rebuilds (`ClassDelegateActivityBehavior`, `ServiceTaskJavaDelegateActivityBehavior`,
`ServiceTaskDelegateExpressionActivityBehavior`, `CallActivityBehavior`, `UserTaskActivityBehavior`,
`HumanTaskActivityBehavior`), the parse model it reads (`BpmnParse`, `FieldDeclaration`, `FixedValue`,
`TaskDefinition`, `CoreModelElement`, `IoMapping`), `ClassDelegateUtil`, `ReflectUtil` and `ClassLoaderUtil`
(instantiating delegate classes as the engine does, and looking them up at deployment with the engine's class
loaders without initializing them), and `JuelExpressionManager` (its expression factory is wrapped so method
expressions pass Fluxnova arguments; the current factory is read from its protected `expressionFactory` field,
which has no getter, by reflection; the engine fails to start, naming the field, where that read is refused). The
facades over the parse objects a Fluxnova parse or transform listener receives (`ActivityImpl`, `TransitionImpl`,
`ScopeImpl`, `ProcessDefinitionEntity`, `CmmnActivity`, `CmmnCaseDefinition`, `CmmnSentryDeclaration`, `Element`, and
through them `TaskDefinition` and the activity behaviours) use those types' public members only. The Fluxnova API
declares more of the batch and identity internals than the hand-written part of the bridge needs for a verified
family today, because the generated/handwritten lists were copied from `camunda-bridge` and only partly pruned
(`BatchEntity`, `BatchJobConfiguration`, `BatchJobHandler`, `ReadOnlyIdentityProvider`, `EventSubscriptionEntity`,
`ExecutionEntity`, `JobEntity`, `MessageEntity`, `ProcessDefinitionEntity`); none of the verified families calls
into that surface, but the types must exist for `everyFluxnovaMemberExists` to pass.

- `org.operaton.bpm.engine.impl`: `GroupQueryImpl`, `JobQueryProperty`, `Page`, `TenantQueryImpl`, `UserQueryImpl`
- `org.operaton.bpm.engine.impl.batch`: `BatchEntity`, `BatchJobConfiguration`, `BatchJobHandler`
- `org.operaton.bpm.engine.impl.bpmn.behavior`: `CallActivityBehavior`, `ClassDelegateActivityBehavior`, `ServiceTaskDelegateExpressionActivityBehavior`, `ServiceTaskJavaDelegateActivityBehavior`, `UserTaskActivityBehavior`
- `org.operaton.bpm.engine.impl.bpmn.listener`: `ClassDelegateExecutionListener`, `DelegateExpressionExecutionListener`
- `org.operaton.bpm.engine.impl.bpmn.parser`: `BpmnParse`, `BpmnParseListener`, `FieldDeclaration`
- `org.operaton.bpm.engine.impl.cfg`: `AbstractProcessEnginePlugin`, `ProcessEngineConfigurationImpl`, `ProcessEnginePlugin`
- `org.operaton.bpm.engine.impl.cmmn.behavior`: `HumanTaskActivityBehavior`
- `org.operaton.bpm.engine.impl.cmmn.listener`: `ClassDelegateCaseExecutionListener`, `DelegateExpressionCaseExecutionListener`
- `org.operaton.bpm.engine.impl.cmmn.model`: `CmmnActivity`, `CmmnCaseDefinition`, `CmmnSentryDeclaration`
- `org.operaton.bpm.engine.impl.cmmn.transformer`: `CmmnTransformListener`
- `org.operaton.bpm.engine.impl.context`: `Context`
- `org.operaton.bpm.engine.impl.core.model`: `CoreModelElement`
- `org.operaton.bpm.engine.impl.core.variable.mapping`: `IoMapping`
- `org.operaton.bpm.engine.impl.el`: `Expression`, `ExpressionManager`, `FixedValue`, `JuelExpressionManager`
- `org.operaton.bpm.engine.impl.errorcode`: `BuiltinExceptionCode`
- `org.operaton.bpm.engine.impl.event`: `EventHandler`
- `org.operaton.bpm.engine.impl.identity`: `ReadOnlyIdentityProvider`
- `org.operaton.bpm.engine.impl.interceptor`: `CommandContext`, `CommandExecutor`, `Session`, `SessionFactory`
- `org.operaton.bpm.engine.impl.jobexecutor`: `JobDeclaration`, `JobHandler`, `JobHandlerConfiguration`
- `org.operaton.bpm.engine.impl.persistence.entity`: `EventSubscriptionEntity`, `ExecutionEntity`, `JobEntity`, `MessageEntity`, `ProcessDefinitionEntity`
- `org.operaton.bpm.engine.impl.pvm.delegate`: `ActivityBehavior`, `ActivityExecution`
- `org.operaton.bpm.engine.impl.pvm.process`: `ActivityImpl`, `ScopeImpl`, `TransitionImpl`
- `org.operaton.bpm.engine.impl.task`: `TaskDefinition`
- `org.operaton.bpm.engine.impl.task.listener`: `ClassDelegateTaskListener`, `DelegateExpressionTaskListener`
- `org.operaton.bpm.engine.impl.test`: `TestHelper`
- `org.operaton.bpm.engine.impl.util`: `ClassDelegateUtil`, `ClassLoaderUtil`, `ClockUtil`, `EnsureUtil`, `ReflectUtil`
- `org.operaton.bpm.engine.impl.util.xml`: `Element`
- `org.operaton.bpm.engine.impl.variable`: `VariableDeclaration`
- `org.operaton.bpm.engine.impl.variable.listener`: `ClassDelegateCaseVariableListener`, `DelegateExpressionCaseVariableListener`
- `org.operaton.bpm.model.cmmn.impl.instance`: `CasePlanModel`
- `org.operaton.connect.impl`: `AbstractConnector`, `AbstractConnectorRequest`, `AbstractConnectorResponse`, `AbstractRequestInvocation`
