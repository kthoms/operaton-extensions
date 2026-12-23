# Platform bridges: run CIB seven, Camunda 7, Fluxnova and EximeeBPMS extensions on Operaton

Status: awaiting approval. Date: 2026-12-23.

## Intent

Operaton, CIB seven, Camunda 7 CE, FINOS Fluxnova and EximeeBPMS are all Camunda 7 code bases
with different Java packages and names. Their extension ecosystems (engine plugins, connectors,
test libraries, Spring Boot starters) are compiled against their own engine API, so none of them
runs on Operaton today. A **bridge** is an adapter jar that contains the foreign platform's API
types and methods (`org.cibseven.bpm.*`, `org.camunda.bpm.*`, `org.finos.fluxnova.bpm.*`,
`org.eximeebpms.bpm.*`) whose implementation calls Operaton. A user replaces the extension's
dependency on the foreign engine with the bridge, and the unchanged extension jar runs on an
Operaton engine.

Why: Operaton users get the other forks' ecosystems without waiting for every extension to be
ported, and "Is there an extension for ...?" gets a yes for everything those ecosystems already
have.

## Goals

- Four bridges, each its own extension, in this order: **CIB seven**, **Camunda 7**,
  **Fluxnova**, **EximeeBPMS**.
- An adapter layer, not bytecode rewriting: the extension jar is used as released, unchanged.
- Each bridge documents two ranges: the **foreign platform version** whose API it provides and
  the **Operaton minors** it is verified on.
- **CIB seven claim: "compatible with all CIB seven extensions"**, where "all" is a named list
  (decided by the user, option A): every extension on the list runs on Operaton through the
  bridge in CI with exact expected behaviour, on every declared Operaton minor. The list is
  printed next to the claim wherever the claim appears, with the date it was last checked
  against the CIB seven Community Hub.

## Non-goals

- Bytecode rewriting, relocation, Eclipse Transformer, class-loading agents (rejected by the user).
- Providing the foreign platform's *engine features* that Operaton does not have (EximeeBPMS
  business events and Script Guard, Fluxnova ad hoc sub process, CIB seven-only engine features).
  An extension that needs one is not on the list, and the README says why.
- Web application plugins (Cockpit, Tasklist, Admin plugin APIs, CIB seven webclient): a
  different runtime (the webapps), not the engine.
- Database or deployment migration between platforms (`operaton-migration` and the recipes do that).
- Making a foreign extension's Spring code binary-compatible with a different Spring generation.
  The bridge adapts the engine API only; an extension compiled against Spring Boot 3 that breaks
  on Spring Boot 4 is reported as not supported.

## Anti-goals (a failure even if it technically works)

- A claim wider than the tests: an extension or version in the README that CI does not run.
- Silent partial behaviour: a facade method that returns a default or does nothing. Every
  method not backed by Operaton throws
  `UnsupportedOperationException("not implemented in the <platform> bridge: <Type#method>")`.
- Users needing the real foreign engine on the classpath next to Operaton (split packages,
  two engines).

## Constraints (facts from the research)

| | CIB seven | Camunda 7 CE | Fluxnova | EximeeBPMS | Operaton |
|---|---|---|---|---|---|
| Java package | `org.cibseven.bpm`, `.connect`, `.spin` | `org.camunda.bpm`, `.connect`, `.spin` | `org.finos.fluxnova.bpm`, ... | `org.eximeebpms.bpm`, ... | `org.operaton.bpm`, ... |
| `CamundaX` type names | kept | original | renamed `FluxnovaX` | renamed `EximeeBpmsX` | renamed `OperatonX` |
| Spring Boot prefix | `camunda.bpm` | `camunda.bpm` | `fluxnova.bpm` | `eximeebpms.bpm` | `operaton.bpm` |
| BPMN extension namespace | camunda | camunda | camunda (+ fluxnova alt.) | camunda | operaton, camunda accepted |
| Spring generation of current lines | 2.2: Boot 3.5 and Boot 4 (`*-4` starters); 3.0: Boot 4.1 | 7.24 (last CE): Boot 3.x | 2.0.x: Boot 3.5; 3.x: Boot 4.0 | 1.4: Boot 4.1 | 2.x: Boot 4, Spring 7 |
| Versions to mirror | 2.2.0 (hub extensions are built on it, with Spring Boot 4.0.6, Java 17) | 7.24.0 (CE ended there; only x.0 releases 7.20 to 7.24 on Central; repo archived) | 2.0.x and 3.x lines | 1.4.x | 2.0, 2.1, 2.2 |

- Operaton renamed about 340 methods and 160 constants (`getCamunda*` → `getOperaton*`,
  `CAMUNDA_*` → `OPERATON_*`); the name map is derivable from two exact source tags (as the
  `cibseven/operaton-migration` generator does). Constants are inlined at compile time and need
  no facade.
- BPMN files with `camunda:` attributes deploy on Operaton unchanged (`Bpmn.java`
  `alternativeNamespace(CAMUNDA_NS, OPERATON_NS)`), so processes shipped by an extension work.
- All four sources are Apache-2.0; the facades reproduce their API signatures, so each bridge's
  NOTICE attributes the platform it mirrors.
- Repository rules that apply: Operaton 2.x only; every declared minor verified with real-engine
  tests (`TEST-2`, `COMPAT-*`); no stubs or silent errors; internal Operaton API needs the
  maintainer's approval (`docs/conventions/internal-api.md`); one shared build file
  (`parent/pom.xml`), self-contained extensions.

## Approaches considered

1. **Hand-written facades for exactly what the listed extensions use.** Smallest surface, matches
   the claim, but each new extension release can hit an uncovered member.
2. **Generated facades for the whole foreign API.** Widest coverage, but thousands of generated
   engine-internal classes whose behaviour no test checks, shipped into other teams' engines.
3. **Hybrid (chosen by the user).** Generated delegation for the public API (engine services,
   `DelegateExecution`/`DelegateTask`, variables and typed values, queries, model API entry
   points: types that map one-to-one by name); hand-written adapters for the engine-internal
   types the listed extensions actually reference. A scan of the listed extension jars decides
   which internal types get an adapter.

Bytecode rewriting (the first proposal) was rejected by the user in favour of an adapter layer.

## Design

### Placement and naming

Each bridge is a plugin-kind extension: `plugins/<platform>-bridge` with the standard layout
(`<platform>-bridge-plugin`, `-spring-boot-starter`, `-example`), groupId
`io.github.kthoms.operaton.plugin.<platform>-bridge`, wiring code under
`io.github.kthoms.operaton.plugin.<platform>bridge`. Platforms: `cibseven`, `camunda`,
`fluxnova`, `eximee`. The facade types live in the foreign packages (`org.cibseven.bpm...`) in
the same jar: a documented exception to "packages equal the groupId", added to
`docs/conventions/module-structure.md` (`check-structure.sh` needs no change: it requires the
standard package and does not forbid a second root).

Users swap the dependency with a Maven `<exclusion>` of the foreign engine artifacts on the
extension, plus the bridge (and the bridge starter for Spring Boot). The README gives the exact
exclusion list per listed extension. The bridge cannot be published under the foreign groupId.

### How an extension reaches the engine

- **Entry point.** The bridge plugin is an Operaton `ProcessEnginePlugin` (extending
  `AbstractProcessEnginePlugin`, `CODE-6`). It is given the foreign `ProcessEnginePlugin`s the way
  the foreign platform registers them (a list on the plain engine; Spring beans of the foreign
  type in the starter; no `ServiceLoader`, which neither platform uses for plugins), and calls their `preInit`/`postInit`/`postProcessEngineBuild` with an adapted
  configuration.
- **Delegates and listeners named in BPMN** (`camunda:class`, `camunda:delegateExpression`): a
  bridge post-parse listener replaces the engine's class- and expression-delegate behaviours and
  listeners with bridge subclasses. At run time they instantiate or resolve the object as the
  engine does (so `camunda:field` injection reaches the foreign object), and wrap it in an
  Operaton adapter only when it implements a foreign callback type. (An `ArtifactFactory` cannot
  do this: the engine applies field declarations to the object the factory returns, and
  delegate expressions never pass through the factory. Found in plan review.)
- **Connect and Spin.** Foreign `ConnectorProvider` service entries are discovered (the released
  foreign connect-core finds them) and offered to Operaton Connect through an adapter provider.
  Foreign Spin values are converted at the variable boundary; Spin data-format providers are not
  bridged, since no listed extension ships one.
- **Spring Boot starter.** Exposes foreign-typed beans (`ProcessEngine`, the services,
  `ProcessEngineConfiguration` facade) next to Operaton's, so a foreign starter that autowires
  them starts. Configuration stays Operaton's (`operaton.bpm.*`); the README maps the foreign
  property names that listed extensions read.

### The adapter core (per bridge, generated plus hand-written)

- **Two directions.** Facades (foreign type implemented over an Operaton object: services,
  `DelegateExecution`, queries, typed values) and reverse adapters (Operaton type implemented over
  a foreign object: `JavaDelegate`, listeners, `ProcessEnginePlugin`, `BpmnParseListener`,
  `HistoryEventHandler`, identity provider sessions, connector and data-format providers).
- **Identity.** One wrap/unwrap registry with a weak identity cache: the same Operaton object
  always yields the same facade, a facade handed back into the engine is unwrapped to its
  original, and a foreign object handed in is wrapped once. `==`, `equals` and `hashCode` hold.
- **Exceptions in both directions.** Operaton exceptions crossing into foreign code are
  translated to the foreign class of the same role (`OptimisticLockingException`,
  `NullValueException`, `BpmnError`, ...), keeping message and cause; foreign `BpmnError`,
  `ProcessEngineException` and subclasses thrown by an extension are translated to Operaton's,
  so error boundary events and incidents behave as on the foreign engine. An exception type
  with no counterpart is wrapped in the base class with the original as cause, never dropped.
- **Values.** Typed values and `VariableMap` convert by value type; the foreign `Variables`
  factory creates foreign values that are converted on the way into the engine. Model API
  instances (`BpmnModelInstance`) cross by XML round trip.
- **Not backed:** throws the not-implemented error above. The README lists every foreign type in
  the bridge as generated (delegating), adapted (hand-written) or absent.
- **Generator.** `tools/bridge-generator/` (not shipped) reads the foreign API jar of the pinned
  version and the Operaton jar, derives the name map (`CamundaX`→`OperatonX`, renamed methods,
  constants) and writes the public-API facades and reverse adapters into each bridge's
  `src/main/java` with a "generated, do not edit" header. Generated code is committed so review
  sees it; regenerating for a new foreign or Operaton version is one command.

### What the claim covers (the lists)

- **CIB seven 2.2** (the version the hub extensions are built against): the Java extensions of
  the CIB seven Community Hub that run in or against an engine: process-test-coverage, keycloak,
  reactor, bpm-data, mockito, mail-connectors, platform-scenario (2.0.0), bpm-jgiven, bpm-api,
  each at its released version on Maven Central (2.2.x unless noted). REST-based ones
  (rest-client-java, the Python external task client) need no adapter and are outside the
  bridge's claim. `cibseven-bpm-api` is a slimmed copy of the engine API, not an extension: it
  holds the same classes as the bridge and cannot be used next to it.
  Repositories with no release or still in the Camunda namespace (custom-batch, camel-common,
  process-instance-migrator: unreleased, groupId `com.jeevision.bpm`) are listed as "not released
  by the CIB seven Community Hub".
- **Camunda 7.24**: a named list of Camunda Community Hub extensions with a 2025/2026 release:
  keycloak identity plugin 7.24.0, mail connectors 7.23.0, mockito 7.24.2, process-test-coverage 3.0.1, custom-batch 1.20.2, bpmn-driven-testing
  1.6.0, holunda camunda-bpm-data 2025.05.1. Several are archived upstream (final releases).
  Unlike CIB seven, these are built for Spring Boot 3.x: their plain-engine parts are bridged, their
  starters are tried and listed as not supported where Spring Boot 4 breaks them.
- **Fluxnova** and **EximeeBPMS**: their own published extensions (Fluxnova: the
  `fluxnova-plugins` families that use only engine features Operaton has; EximeeBPMS: none
  published outside its core), plus a reference extension written in this repository against
  each platform's API (an engine plugin, a parse listener, a delegate, listeners, a connector
  provider, a data format) so every adapted SPI is exercised.

An extension that fails is not silently dropped: it moves to the README's "not supported" table
with the reason, and the claim text names the list it covers.

### Verification

- Per listed extension, one integration test module in the bridge (`src/test` or a `-it`
  module): depends on the extension's **released** artifact from Maven Central with the foreign
  engine excluded, starts an embedded Operaton engine (or the Spring Boot app for starters) with
  the bridge, and runs the extension's documented behaviour with exact assertions (a
  delegate's output variables, a listener's side effect, a test library's assertion passing and
  failing on a known process).
- Runs on every declared Operaton minor through the existing matrix (`compatibility/operaton-*`).
- The foreign side is pinned in the bridge's own POM (foreign version and each listed
  extension's version). Dependabot ignores them: a new foreign version means regenerating the
  facades and re-verifying, a deliberate change, never an unattended bump.
- Keeping "all" true: the `scout-extensions` skill (already run periodically) compares the CIB
  seven Community Hub repository list with the bridge's list and proposes any new extension for
  the list. No new workflow.

### Documentation per bridge

README sections: when to use, the dependency swap (exclusions), the two version ranges, the
verified-extension list with versions, the not-supported list with reasons, foreign property and
group-name differences (`camunda-admin` vs `operaton-admin`), the type coverage table, internal
API table (`DOC-15`). The catalog entry states the claim with the list link.

## Calls made while writing (the builder's, open to correction)

- **The foreign engine artifacts are bridged; the foreign standalone libraries are used as they
  are.** A scan of the 14 listed CIB seven extension jars (140 public and 58 internal foreign
  classes, 75 inheritance edges) shows two groups. Engine artifacts (`cibseven-engine`,
  `-engine-spring`, `-engine-plugin-connect`, `-bpm-junit5`, the Spring Boot starters) contain an
  engine and are replaced by bridge modules (`cibseven-bridge-plugin`, `-connect`, `-spring`,
  `-spring-boot-starter`, `-test`). Standalone libraries with no engine in them
  (`cibseven-bpmn-model`/`-cmmn-model`/`-dmn-model`, `cibseven-commons-typed-values`,
  `cibseven-commons-logging`, `cibseven-connect-core`, `cibseven-spin-*`) stay on the classpath as
  released: they hold no engine state, so the anti-goal "two engines" does not apply, and the
  extensions get their exact behaviour (for example `AbstractConnector`, `ObjectValueImpl`). The
  bridge converts at the engine boundary: typed values by value type, model instances by XML
  round trip, connectors through an Operaton connector that delegates to the foreign `Connectors`.
  `cibseven-bpm-assert` is declared by jgiven and bpm-data but referenced by no class, so it gets
  no bridge module.
- **One foreign version per bridge**, the one the listed extensions are built on: CIB seven 2.2,
  Camunda 7.24, Fluxnova 3.x (the Spring Boot 4 line; 2.0.x is Boot 3.5), EximeeBPMS 1.4. An
  extension built on an older version of the same line (cibseven-platform-scenario 2.0.0) is on
  the list only if its tests pass against the bridge. CIB seven 3.0 is out of scope until a hub
  extension is released for it; then it is a new bridge version, generated again.
- **No second CI axis.** The foreign version is a property in the bridge's own POM (pinned,
  ignored by Dependabot), not a folder under `compatibility/`, so the
  compatibility matrix itself (`compat-matrix.sh`) stays unchanged and a foreign bump rebuilds only the bridge. The CI
  change the shared generator needs (the generator installed before a `*-bridge` build or release, the
  `changed-extensions.sh` mapping) landed on its own in #405, before the first bridge, so that a bridge PR builds only
  that bridge (maintainer, 2026-12-24: "Make sure that the next bridges won't trigger so many extensions in the
  matrix"). The generator is registered once in the root `pom.xml`; the Dependabot entry for it comes with the bridge.
- **Only Java extensions that need the adapter are on the list.** rest-client-java and the Python
  external task client talk to the REST API and do not load the foreign engine API; they are not
  part of the bridge's claim and the README says so ("REST clients need no bridge").
  "All CIB seven extensions" therefore reads "all Java extensions of the CIB seven Community Hub".

## Decided by the user

- Claim scope: option A, a named list. Adapter layer, not bytecode rewriting. Hybrid facades.
  A fourth bridge, Camunda 7.
- **A listed extension that cannot be bridged:** the bridge ships with "all Java extensions of the
  CIB seven Community Hub except X", X named with the reason in the README; X moves to the
  not-supported table.
- **Internal API:** `*-bridge` plugins may use any Operaton `impl` type, in generated and
  hand-written code, documented per package in the README's Internal API section (`DOC-15`).
  Added as one row to the whitelist in `docs/conventions/internal-api.md`.
- **Camunda 7.24 list** as above, claim worded "verified with the listed extensions".

## Left to the builder

The scan tooling, the generator's implementation (reflection over jars vs source parsing), the
exact module split, test fixture processes, and the wording of not-supported reasons.
