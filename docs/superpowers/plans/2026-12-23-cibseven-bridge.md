# CIB seven bridge Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A `plugins/cibseven-bridge` extension that lets the released Java extensions of the CIB seven Community Hub run unchanged on Operaton 2.0–2.2, plus the shared bridge generator the later Camunda, Fluxnova and EximeeBPMS bridges reuse.

**Architecture:** The bridge jars contain the CIB seven engine API (`org.cibseven.bpm.engine.**`) implemented over Operaton. The generator emits the foreign public API declarations, facades (foreign interface over an Operaton object) and reverse adapters for callback interfaces (Operaton interface over a foreign object). Engine-internal types the extensions extend are hand-written. An Operaton `ProcessEnginePlugin` runs the foreign plugins and, through a post-parse listener, swaps the engine's delegate behaviours for bridge subclasses that wrap foreign delegates, listeners and expressions. Foreign standalone libraries (models, typed values, logging, connect-core, spin) stay on the classpath as released and are converted at the engine boundary.

**Tech Stack:** Java 17, Maven (repo parent POM), Operaton 2.x engine (provided), ASM + JavaPoet (generator only), JUnit 5, AssertJ, Mockito (test, from the parent's dependency management), H2, Testcontainers (Keycloak, Mailpit), Spring Boot 4.

**Spec:** `docs/superpowers/specs/2026-12-23-platform-bridges-design.md` (read it first; it holds the claim rules and the user's decisions).

## PRs

PRs: 1 — the CIB seven bridge, the generator, the convention edits. The Camunda 7, Fluxnova and EximeeBPMS bridges follow in this session as their own PRs, one extension per PR (repo rule: each extension has its own release lifecycle), with their own plans reusing Tasks 2–3.

## Close-out

- An "Extension request" issue for `cibseven-bridge` is created before the PR (repo rule: every new extension has an issue); the PR says `Closes #<n>`.
- The plan is closed only when Task 13's captured matrix run is green on 2.0, 2.1 and 2.2, `review-code` has run and its findings are fixed, and CI's `build-result` is green.

## Global Constraints

- Folder `plugins/cibseven-bridge`; groupId `io.github.kthoms.operaton.plugin.cibseven-bridge`; aggregator artifactId `cibseven-bridge-plugin-parent`; wiring package `io.github.kthoms.operaton.plugin.cibsevenbridge`. Module folders carry their artifactIds: `cibseven-bridge-plugin`, `cibseven-bridge-plugin-connect`, `cibseven-bridge-plugin-spring`, `cibseven-bridge-plugin-spring-boot-starter`, `cibseven-bridge-plugin-test`, `cibseven-bridge-plugin-verification` (test only, deploy skipped), `example` (artifactId `cibseven-bridge-example`, deploy skipped, as in every extension). Version `0.1.0-SNAPSHOT`, never changed by this work.
- Foreign version mirrored: **CIB seven 2.2.0** (`cibseven.version`). Generation baseline on the Operaton side: **2.0.0**, the lowest declared minor, so generated code only calls members present in 2.0. Declared minors `[2.0, 2.1, 2.2]`; a minor that cannot be made green is removed in the same PR (`COMPAT-4`). Hand-written code uses no Operaton member added after 2.0 (`Context.findCommandContext`, `getLoggingContextRootProcessInstanceId` are known examples).
- Facade types live in the foreign packages inside the bridge jars (documented exception, Task 1).
- A foreign member the bridge cannot back throws `UnsupportedOperationException("not implemented in the CIB seven bridge: <SimpleType>#<method>")`, built only by `NotImplemented.of(Class<?>, String)`.
- No swallowing `catch`. Exceptions cross the boundary only through `Exceptions` (Task 2).
- Any Operaton `impl` type may be used (user decision, whitelisted in Task 1); each one is listed per package in the README's `## Internal API`.
- Foreign standalone libraries, compile scope where used: `org.cibseven.bpm.model:cibseven-bpmn-model`, `-cmmn-model`, `-dmn-model`, `org.cibseven.commons:cibseven-commons-typed-values`, `cibseven-commons-logging` (core module); `org.cibseven.connect:cibseven-connect-core` (connect module); `org.cibseven.spin:cibseven-spin-core`, `cibseven-spin-dataformat-json-jackson` (verification module only, test scope). Each one's POM license is checked to be Apache-2.0 in Task 1.
- Banned on every module except verification (an Enforcer `bannedDependencies` execution with its own id in the aggregator's `<build><plugins>`, inherited, skipped in the verification module): `org.cibseven.bpm:cibseven-engine*`, `org.cibseven.bpm:cibseven-bpm-junit5`, `org.cibseven.bpm.springboot:*`. The verification module instead excludes the foreign engine from each released extension and has `ForeignEngineAbsentTest` (Task 6).
- Every generated and hand-written file in a foreign package starts with:
  `// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag <tag of 2.2.0>, API signatures only.`
  `// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.`
  plus, for generated files, `// GENERATED by tools/bridge-generator from cibseven-engine 2.2.0 against operaton-engine 2.0.0 — do not edit.`
  (the "Derived from" line also makes `check-structure.sh` require the NOTICE).
- NOTICE reproduces CIB seven's upstream NOTICE text verbatim (Camunda Services GmbH, ASF, and the other listed attributions), with the CIB seven tag. README carries: "Not affiliated with, endorsed or sponsored by CIB software GmbH. CIB seven and Camunda are trademarks of their respective owners, named only to describe compatibility." Title in `extension.yml`: "Bridge for CIB seven extensions".
- Dependabot ignores `org.cibseven.*` and `org.cibseven.community.*` (all update types) on `main` and `release`: the mirrored version and the verified versions are pinned facts, changed only by regenerating and re-verifying.
- Claim text: README `## Compatibility` says "Compatible with all Java extensions of the CIB seven Community Hub" + the list with versions and the check date. Any extension that cannot be made to pass is named ("… except X: <reason>"), per the user's decision. `extension.yml` `shortDescription` carries the same claim, including the exception if there is one.

## Review Focus

1. **The same engine object seen twice** (an extension stores a `DelegateExecution`, compares two services): `==`/`equals`/`hashCode` hold while the facade is alive → Task 2 identity tests, Task 5 `executionIdentityStableAcrossListenerAndDelegate`.
2. **A foreign delegate throwing `org.cibseven...BpmnError`** under an error boundary event: the boundary path is taken, no incident → Task 5 `foreignBpmnErrorTriggersBoundaryEvent`.
3. **A foreign plugin given both as a Spring bean and in the plugin list**: it runs once per engine → Task 11 `StarterTest.pluginFromListAndBeanRunsOncePerEngine`.
4. **Typed variables crossing the boundary** (null, object JSON, dates, file, bytes), set on one side and read on the other → Task 4 `typedValuesRoundTrip`.
5. **Two process engines in one JVM** (the coverage extension builds its own engine): facades and the configuration facade resolve to their own engine → Task 7 `facadesResolveToTheirOwnEngine`, Task 5 `onePluginInstanceOnTwoEngines`.

---

### Task 1: Scaffold, convention exceptions, Dependabot, test wiring canary

**Files:**
- Create: `plugins/cibseven-bridge/**` via `tools/new-extension.sh plugin cibseven-bridge`, the extra module folders with minimal valid POMs, `origin.yml`, `NOTICE`
- Modify: root `pom.xml` (module), `docs/conventions/internal-api.md`, `docs/conventions/module-structure.md`, `.github/dependabot.yml`, `.github/scripts/changed-extensions.sh` (a change under `tools/bridge-generator/` marks every `plugins/*-bridge` extension changed)
- Test: `cibseven-bridge-plugin-verification/src/test/java/.../verification/VerificationWiringTest.java`

- [ ] **Step 1 (baseline):** `./mvnw -B -pl plugins/mockito-helpers/mockito-helpers-plugin -am verify 2>&1 | tee /tmp/cb-baseline.log; PS=("${PIPESTATUS[@]}")` → `${PS[0]}` = 0. Repeat after Step 3 → still 0 (root POM edit leaves other extensions alone).
- [ ] **Step 2:** Scaffold; add modules; aggregator properties `cibseven.version=2.2.0` and one property per verified extension version; Enforcer rule as in Global Constraints; Surefire in the verification module includes `**/*VerificationTest.java`, `failIfNoSpecifiedTests=true`.
- [ ] **Step 3:** `internal-api.md` whitelist row: `| any type under org.operaton.bpm.**.impl | *-bridge plugins only: a bridge backs the mirrored platform's internal types, which extensions subclass, with Operaton's | user, 2026-12-23 |`. `module-structure.md`: a `*-bridge` plugin may have a second package root, the mirrored platform's packages, for facade types only. `origin.yml`: `repo: cibseven/cibseven`, `path: engine`, `license: Apache-2.0`, `track: releases`, `ported: <2.2.0 tag>`, `reviewed: <2.2.0 tag>`, `archived: false` (backport-check then reports later CIB seven releases: wanted). `dependabot.yml`: the ignore entries from Global Constraints. Check each foreign library's POM `<licenses>` (curl repo1) → Apache-2.0, recorded in NOTICE.
- [ ] **Step 4: Write the failing test** `VerificationWiringTest.verificationClassesRun` (asserts `true`; its job is to prove the include pattern). Run `./mvnw -B -pl plugins/cibseven-bridge/cibseven-bridge-plugin-verification -am test -Dtest=VerificationWiringTest` → report lists 1 test run. Run with `-Dtest=NoSuchVerificationTest` → build FAILS (no specified tests).
- [ ] **Step 5:** `bash .github/scripts/check-structure.sh plugins/cibseven-bridge` → 0; `./mvnw -B -pl plugins/cibseven-bridge -amd validate` → 0. Enforcer check: temporarily add `cibseven-engine` to the core POM → build FAILS with the banned-dependency message; remove.
- [ ] **Step 6:** Commit `chore(cibseven-bridge): scaffold the extension and record the bridge convention exceptions`.

### Task 2: Runtime core — registry, exceptions, not-implemented

**Files:** `cibseven-bridge-plugin/src/main/java/io/github/kthoms/operaton/plugin/cibsevenbridge/core/{Adapter,Bridge,Exceptions,NotImplemented,WeakIdentityCache}.java`; tests `core/{BridgeTest,ExceptionsTest,NotImplementedTest}.java`.

**Interfaces — Produces:**
- `interface Adapter<T> { T unwrap(); }` — every facade and reverse adapter implements it. Facade `equals(o)` = `o instanceof Adapter a && unwrap().equals(a.unwrap())`, `hashCode()` = `unwrap().hashCode()`, `toString()` = `"<ForeignSimpleName>[" + unwrap() + "]"`.
- `final class WeakIdentityCache<K,V>`: keys held weakly **by identity** (`System.identityHashCode`, `==`), values held through `WeakReference`, stale entries purged from a `ReferenceQueue` on each access; backed by `ConcurrentHashMap`; `V computeIfAbsent(K key, Function<K,V> f)` returns one value per live key under concurrency. Because the wrapper references its target strongly and the cache references the wrapper weakly, a wrapper lives as long as someone holds it, and a target can be collected once nobody holds it or its wrapper.
- `final class Bridge`: `static <F> F toForeign(Object operaton, Class<F> foreignType)`, `static <O> O toOperaton(Object foreign, Class<O> operatonType)`, `static void register(Class<?> foreignType, Class<?> operatonType, Function<Object,Object> toForeign, Function<Object,Object> toOperaton)`; registering the same pair twice → `IllegalStateException("bridge mapping registered twice for <type>")`. Null → null. An `Adapter` of the requested side is unwrapped, never double-wrapped. `List`/`Set`/`Map` (values) convert element-wise. Unknown pair → `IllegalStateException("no bridge mapping for <type>")`.
- `final class Exceptions`: `static RuntimeException toForeign(RuntimeException)`, `static Exception toOperaton(Exception)`. Only engine exceptions (classes under the mirrored platform's `org.cibseven.bpm.engine` / Operaton's `org.operaton.bpm.engine` packages, registered like `Bridge.register`) are translated, keeping message, original as cause, and the original stack trace (`setStackTrace`). An unmapped engine-package subclass maps to its nearest mapped superclass. Any other exception (a user's own exception, a plain `RuntimeException`, a checked exception from a delegate) passes through unchanged.
- `final class NotImplemented`: `static UnsupportedOperationException of(Class<?> type, String method)`.

- [ ] **Step 1: Write the failing tests:** `BridgeTest.sameObjectYieldsSameFacadeWhileHeld`, `facadeEqualsHashCodeFollowTarget`, `unwrapsInsteadOfDoubleWrapping`, `nullMapsToNull`, `collectionsConvertElementWise`, `unknownPairFails`, `registerTwiceFails`, `bridgeIsThreadSafeUnderConcurrentWrapping` (32 threads, one object → exactly one facade identity; bounded by a 10 s latch), `targetCollectableWhenNothingHoldsIt` (the only GC-based test: `WeakReference` to target cleared within a bounded 5 s `System.gc()` loop; not part of the claim set, named so in the README's Development section). `ExceptionsTest.engineExceptionMapsKeepingMessageCauseAndStackTrace`, `unmappedEngineSubclassMapsToNearestSuperclass`, `userExceptionPassesThroughUnchanged`, `checkedExceptionPassesThroughUnchanged`, `foreignBpmnErrorMapsToOperatonBpmnErrorWithCodeAndMessage`. `NotImplementedTest.messageFormat` (`"not implemented in the CIB seven bridge: RuntimeService#foo"`). Exception tests use two fixture exception pairs in `src/test`.
- [ ] **Step 2:** `./mvnw -B -pl plugins/cibseven-bridge/cibseven-bridge-plugin -am test -Dtest='BridgeTest,ExceptionsTest,NotImplementedTest'` → FAIL (classes missing).
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Re-run → PASS.
- [ ] **Step 5:** Commit `feat(cibseven-bridge): adapter registry, exception translation and not-implemented errors`.

### Task 3: Bridge generator

**Files:** `tools/bridge-generator/pom.xml` (packaging jar, not deployed, ASM 9, JavaPoet; included as a module by each bridge aggregator via `<module>../../tools/bridge-generator</module>` so its tests run in the bridge's CI build), `src/main/java/io/github/kthoms/operaton/tools/bridgegen/{Main,NameMap,ApiModel,DeclarationWriter,FacadeWriter,ReverseWriter,ExceptionWriter,EnumWriter,RegistrationWriter}.java`, `README.md`, `scan/scan.py` + `scan/README.md` (the jar-reference scanner, input: a jar list; output: `owner#member` lines). Tests: `src/test/java/.../{NameMapTest,DeclarationWriterTest,FacadeWriterTest,ReverseWriterTest,ExceptionWriterTest,EnumWriterTest,MainTest,GoldenTest}.java`, fixture classes under `src/test/java/fixture/{foreign,operaton}`, golden output under `src/test/resources/golden/`.

**Interfaces — Produces:** CLI `java -jar bridge-generator.jar --foreign <jar>... --foreign-prefix org.cibseven --foreign-label Camunda --operaton <jar>... --operaton-prefix org.operaton --include <pkg-glob>... --exclude <pkg-glob>... --callbacks <file> --handwritten <file> --header <file> --core-package <pkg> --out <dir>`. Exit 0 on success; exit 1 listing every foreign public type that is neither generatable nor in `--handwritten`. Writes `<out>/../bridge-name-map.txt` (foreign member → Operaton member or `NOT-IMPLEMENTED`) and `<out>/../foreign-public-types.txt` (every foreign public type under the includes and not under the excludes).

Rules (the decisions):
- **Type matching:** `org.cibseven.X.Y` ↔ `org.operaton.X.Y'`, `Y'` = `Y` with the `--foreign-label` prefix (`Camunda` for CIB seven and Camunda 7, `Fluxnova`, `EximeeBpms`) replaced by `Operaton`.
- **Method matching:** same name and erased parameter types after type mapping; else the name with the label replaced; else the facade method throws `NotImplemented`.
- **Declarations:** for every foreign public interface, annotation, enum and exception class under the includes, `DeclarationWriter` emits the foreign declaration itself (same package, name, type parameters with bounds, members, default methods, static methods, constants, nested types, annotation retention/target). A foreign interface with no Operaton counterpart is declared but gets no facade; its conversion fails with `IllegalStateException("no bridge mapping …")` if ever reached.
- **Facades** (`org.cibseven.bpm.engine.<pkg>.bridge.<Name>Facade`) implement the foreign interface over the Operaton one; arguments and returns converted with `Bridge`; each call wrapped `try { … } catch (RuntimeException e) { throw Exceptions.toForeign(e); }`; fluent query methods return `this`; default methods are not overridden unless the Operaton side has the matching method.
- **Reverse adapters** only for interfaces listed in `--callbacks` (`JavaDelegate`, `ExecutionListener`, `TaskListener`, `CaseExecutionListener`, `ActivityBehavior`, `SignallableActivityBehavior`, `DelegateListener`, `BpmnParseListener`, `CmmnTransformListener`, `HistoryEventHandler`, `ProcessEnginePlugin`, `EventHandler`, `SessionFactory`, `Session`, `ReadOnlyIdentityProvider`): `io…core.reverse.<Name>Reverse` implements the Operaton interface over the foreign object; methods that declare `throws Exception` keep it and pass foreign exceptions through `Exceptions.toOperaton`.
- **Exceptions** → declared with the foreign constructors and superclass chain; `RegistrationWriter` registers them in `Exceptions`.
- **Enums** → declared; converted by `name()`.
- **Other concrete or abstract classes** → must be in `--handwritten`, else exit 1.
- **Registration:** `RegistrationWriter` emits one `<core-package>.Registrations.registerAll()` that calls every facade's and reverse adapter's registration; `CibsevenBridgePlugin` calls it once (idempotent via a static flag).
- **Overloads whose erasures collide after mapping** → exit 1 naming both.

- [ ] **Step 1: Write the failing tests:** `NameMapTest.labelPrefixRenamed`, `methodRenamedWhenOnlyLabelVariantExists`; `DeclarationWriterTest.interfaceWithGenericsDefaultAndStaticMethodsRoundTrips` (declaration compiled with `javax.tools.JavaCompiler`, reflected signature equals the fixture's), `annotationKeepsRetentionAndTarget`; `FacadeWriterTest.generatedFacadeCompilesAndDelegates`, `unmatchedMethodThrowsNotImplemented`, `fluentQueryReturnsThis`, `runtimeExceptionTranslated`, `genericBoundedTypeParameterMapped`, `collectionArgumentsConverted`; `ReverseWriterTest.checkedExceptionPropagates`, `onlyListedCallbacksGetReverseAdapters`; `ExceptionWriterTest.constructorsAndSuperclassChainKept`; `EnumWriterTest.convertsByName`; `MainTest.unlistedConcreteClassFailsWithItsName`, `collidingOverloadsFailWithBothNames`; `GoldenTest.fixtureJarPairMatchesGoldenTree` (byte-for-byte).
- [ ] **Step 2:** `./mvnw -B -f tools/bridge-generator/pom.xml test` → FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Re-run → PASS.
- [ ] **Step 5:** Commit `feat(bridge-generator): generate foreign API declarations, facades and callback adapters`.

### Task 4: Generate the CIB seven engine public API

**Files:** generated `cibseven-bridge-plugin/src/main/java/org/cibseven/bpm/engine/**`; `plugins/cibseven-bridge/{bridge-callbacks.txt,bridge-handwritten.txt,bridge-header.txt,generate.sh,bridge-name-map.txt,foreign-public-types.txt}`; hand-written `org/cibseven/bpm/engine/ProcessEngines.java`, `core/{Models,Values}.java`. Test: `cibseven-bridge-plugin/src/test/java/.../{GeneratedFacadesTest,TypedValuesTest,RuntimeServiceRoundTripTest}.java`.

`generate.sh` fetches `cibseven-engine:2.2.0` and `operaton-engine:2.0.0` with `dependency:copy` into `target/generator-input`, runs the generator with include `org.cibseven.bpm.engine.**`, exclude `**.impl.**`, `org.cibseven.bpm.engine.variable.**` (from typed-values), `org.cibseven.bpm.engine.test.**` (Task 9), `org.cibseven.bpm.engine.spring.**` (Task 10). `foreign-public-types.txt` therefore lists only included types.

**Interfaces — Consumes:** Tasks 2, 3. **Produces:** the foreign public engine API (`ProcessEngine`, the services, `delegate.*`, `runtime.*`, `task.*`, `history.*`, `repository.*`, `identity.*`, `authorization.*`, `management.*`, `form.*`, exceptions) and `ProcessEngines` (lookup by name returns the facade of the Operaton engine of that name, or null). `Models.toOperaton/toForeign(BpmnModelInstance)` (XML round trip, also CMMN and DMN), `Values.toOperaton/toForeign(TypedValue)` and `VariableMap` conversion, registered in `Bridge`.

- [ ] **Step 1: Write the failing tests:** `GeneratedFacadesTest.everyForeignPublicTypeIsPresent` (each line of `foreign-public-types.txt` loads), `everyFacadeMethodDelegatesOrThrowsNotImplemented` (unit level, Mockito mock of the Operaton side — reported as a mocked layer; the real-engine tests below and in Task 5 carry the boundary), `generatedSourcesAreUpToDate` (runs the generator from the reactor-built jar into `target/regen` and diffs against `src/main/java/org/cibseven` — fails on drift or hand edits), `generatedHeaderNamesPinnedVersions` (every generated file's header names `cibseven-engine 2.2.0` and the POM's `cibseven.version` is `2.2.0`). `TypedValuesTest.typedValuesRoundTrip` (real H2 engine; table over every `ValueType` of typed-values with `assertThat(table).hasSameSizeAs(ValueType.ALL)`-style size assertion; null, string, integer, long, double, short, boolean, date, bytes, file, object JSON-serialized; set via the `RuntimeService` facade, read via Operaton, and reverse), `objectValueWithClassNotOnClasspathFailsLoudly`, `dateKeepsMillisAcrossTimezones` (second Surefire execution with `-Duser.timezone=Pacific/Kiritimati`). `RuntimeServiceRoundTripTest.startSignalCorrelateQueryWithExactValues` (start by key with `VariableMap`, message correlation, signal, `createProcessInstanceQuery().list/count/singleResult/listPage(0,1)` exact), `nullArgumentsPassThrough`, `unknownEngineNameReturnsNull`.
- [ ] **Step 2:** `./mvnw -B -pl plugins/cibseven-bridge/cibseven-bridge-plugin -am test -Dtest='GeneratedFacadesTest,TypedValuesTest,RuntimeServiceRoundTripTest'` → FAIL.
- [ ] **Step 3:** Run `plugins/cibseven-bridge/generate.sh`; hand-write `ProcessEngines`, `Models`, `Values`.
- [ ] **Step 4:** Re-run → PASS. `grep -rL "Derived from https://github.com/cibseven/cibseven" plugins/cibseven-bridge/*/src/main/java/org/cibseven` prints nothing.
- [ ] **Step 5:** Commit `feat(cibseven-bridge): generated CIB seven engine API over Operaton`.

### Task 5: Engine wiring — plugin, delegate behaviours, configuration facade

**Files:** `cibsevenbridge/CibsevenBridgePlugin.java`; `cibsevenbridge/internal/{DelegateSwapParseListener,BridgeClassDelegateActivityBehavior,BridgeClassDelegateExecutionListener,BridgeClassDelegateTaskListener,BridgeDelegateExpressionActivityBehavior,BridgeDelegateExpressionExecutionListener,BridgeDelegateExpressionTaskListener}.java`; hand-written `org/cibseven/bpm/engine/impl/cfg/{ProcessEnginePlugin,AbstractProcessEnginePlugin,CompositeProcessEnginePlugin,ProcessEngineConfigurationImpl}.java`, `org/cibseven/bpm/engine/impl/ProcessEngineImpl.java`, `org/cibseven/bpm/engine/impl/context/{Context,BpmnExecutionContext}.java`. Tests: `cibsevenbridge/{CibsevenBridgePluginTest,DelegateAdaptersTest,TwoEnginesTest}.java`; reference extension in `src/test/java/reference/` compiled against the foreign API: `GreetingDelegate` (with a `camunda:field`-injected `Expression greetingPrefix`), `AuditListener`, `AssignListener`, `ThrowingDelegate` (foreign `BpmnError("E1")`), `FailingDelegate` (plain `IllegalStateException("boom")`), `CheckedDelegate` (throws `java.io.IOException`), `ReferencePlugin extends AbstractProcessEnginePlugin` (adds a pre-parse listener), `PreInitFailingPlugin`; BPMN fixtures using `camunda:class`, `camunda:delegateExpression` (beans map) and `camunda:field`.

**Interfaces — Produces:**
- `public class CibsevenBridgePlugin extends org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin`; setter `setForeignPlugins(List<org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin>)` (de-duplicated by identity). `preInit`: `Registrations.registerAll()`, registers `DelegateSwapParseListener` as a custom **post** BPMN parse listener, then each foreign plugin's `preInit(ProcessEngineConfigurationImpl.of(cfg))`. `postInit` and `postProcessEngineBuild` likewise. No `ServiceLoader` discovery (neither CIB seven nor Operaton loads plugins that way).
- `DelegateSwapParseListener` (Operaton `BpmnParseListener`): in every `parse*` callback, replaces on the parsed `ActivityImpl` / `TransitionImpl` / `TaskDefinition`: `ClassDelegateActivityBehavior` → `BridgeClassDelegateActivityBehavior(className, fieldDeclarations)`; `ServiceTaskDelegateExpressionActivityBehavior` → `BridgeDelegateExpressionActivityBehavior(expression, fieldDeclarations)`; `ClassDelegateExecutionListener`/`DelegateExpressionExecutionListener`/`ClassDelegateTaskListener`/`DelegateExpressionTaskListener` → their bridge counterparts. Each bridge class extends the Operaton class and overrides only the instance-resolution step (Step 3 names the exact protected hook after reading the bytecode): instantiate via `ClassDelegateUtil.instantiateDelegate(className, fieldDeclarations)` (fields land on the foreign object) or evaluate the expression; if the result implements a foreign callback type, return `Bridge.toOperaton(result, <Operaton type>)`; otherwise behave exactly as the superclass.
- `org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` (abstract, hand-written): `static ProcessEngineConfigurationImpl of(org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)` (cached per Operaton configuration via `Bridge`); delegating members from the scan: `getAdminGroups/setAdminGroups/getAdminUsers/setAdminUsers`, `getCommandExecutorTxRequired`, `getProcessEngineName`, `isAuthorizationEnabled`, `setIdentityProviderSessionFactory(SessionFactory)` (Task 11 provides `SessionFactory`), `get/setCustomPreBPMNParseListeners`, `get/setCustomPostBPMNParseListeners`, `get/setCustomPreCmmnTransformListeners`, `get/setCustomEventHandlers`, `getEventHandler(String)`, `getProcessEnginePlugins`. List getters return a live view whose `add`/`remove` write through to Operaton's list as reverse adapters. Every other public member: `NotImplemented`. `Context.getProcessEngineConfiguration()` returns `of(...)` of the current Operaton configuration.

- [ ] **Step 1: Write the failing tests** (real H2 engine, Operaton `StandaloneInMemProcessEngineConfiguration`, no mocks): `CibsevenBridgePluginTest.foreignPluginLifecycleOrder` (preInit < postInit < postProcessEngineBuild), `foreignParseListenerSeesDeployment`, `adminGroupsWriteThrough`, `samePluginInListTwiceRunsOnce`, `foreignPluginThrowsInPreInitFailsEngineStartup` (build fails, original message in the cause chain); `DelegateAdaptersTest.classDelegateRuns` (`greeting="Hello Ada"`), `fieldInjectionReachesForeignDelegate` (`greeting="Hi Ada"` from the injected prefix), `delegateExpressionRuns`, `executionAndTaskListenersRun` (audit exactly `["start:task1","end:task1"]`, assignee `ada`), `operatonDelegatesUnaffected` (an Operaton `JavaDelegate` in the same process still runs), `foreignBpmnErrorTriggersBoundaryEvent` (ends in `errorEnd`, no incident), `foreignRuntimeExceptionCreatesIncidentWithOriginalMessage` (async; incident message `boom`; first stack frame in `FailingDelegate`), `checkedExceptionFromForeignDelegatePropagatesUnchanged`, `foreignDelegateThrowsInsideCommandRollsBackVariables` (variable set by a preceding delegate in the same transaction is absent; instance at the previous wait state), `optimisticLockingInForeignDelegateIsRetriedNotIncident` (job retried; the Operaton exception class reaches the job executor), `executionIdentityStableAcrossListenerAndDelegate` (same facade within one command; a second process instance gets a different facade); `TwoEnginesTest.onePluginInstanceOnTwoEngines` (each engine's parse listener sees only its own deployments; configuration facades differ).
- [ ] **Step 2:** `./mvnw -B -pl plugins/cibseven-bridge/cibseven-bridge-plugin -am test -Dtest='CibsevenBridgePluginTest,DelegateAdaptersTest,TwoEnginesTest'` → FAIL.
- [ ] **Step 3:** Read `ClassDelegateActivityBehavior`, `ClassDelegateExecutionListener`, `ClassDelegateTaskListener`, `ServiceTaskDelegateExpressionActivityBehavior`, `DelegateExpression*Listener` in `operaton-engine-2.0.0` with `javap -c -p`; pick the override point in each (the method that turns the instantiated object into the Operaton behaviour/listener); confirm it is identical in 2.2.3. Implement.
- [ ] **Step 4:** Re-run → PASS.
- [ ] **Step 5:** Commit `feat(cibseven-bridge): run CIB seven plugins, delegates and listeners on Operaton`.

### Tasks 6–12: one task per listed extension (acceptance test first)

Shared shape:
- **Step 1:** write `cibseven-bridge-plugin-verification/src/test/java/io/github/kthoms/operaton/plugin/cibsevenbridge/verification/<Ext>VerificationTest.java`. It depends on the **released** artifact (version property in the aggregator POM), with the foreign engine artifacts excluded exactly as the README's Installation section will list them. The extension is wired the way its own README does it (plugin list, Spring bean or auto-configuration).
- **Step 2:** `./mvnw -B -pl plugins/cibseven-bridge/cibseven-bridge-plugin-verification -am test -Dtest=<Ext>VerificationTest 2>&1 | tee /tmp/cb-<ext>-red.log` → FAIL. The first missing type (`NoClassDefFoundError`/`NoSuchMethodError` naming it) goes into the PR body.
- **Step 3:** hand-write the internal types listed for the task, with exactly the members listed. Every other member of those types throws `NotImplemented`. Add each type to `bridge-handwritten.txt`. The member lists come from `tools/bridge-generator/scan/scan.py` run over the listed jars; its output is committed as `plugins/cibseven-bridge/foreign-references.txt` in Task 6, Step 0.
- **Step 4:** re-run → PASS.
- **Step 5:** commit `feat(cibseven-bridge): verified with <extension> <version>`.

If an extension cannot be made to pass, its test is removed, not disabled (`TEST-2`). The extension moves to the README's not-supported table with the reason, the claim becomes "… except X", and the PR body says so.

Containers: Testcontainers with an explicit wait strategy and startup timeout, `withTmpFs` where the image writes data, no fixed host ports.

#### Task 6: verification foundations and mail-connectors 2.2.0 (connect module)

- **Step 0:** run `scan.py` over the 14 listed extension jars (versions from the aggregator POM) → commit `foreign-references.txt`. Write `ForeignEngineAbsentTest.foreignEngineClassesComeFromTheBridge`: `org.cibseven.bpm.engine.impl.ProcessEngineImpl`'s code source is the bridge jar, and no `cibseven-engine*.jar` is on the test classpath.
- Module `cibseven-bridge-plugin-connect` (no engine plugin): `io…cibsevenbridge.connect.ForeignConnectorProvider` implements Operaton's `org.operaton.connect.spi.ConnectorProvider` and is registered in `META-INF/services/org.operaton.connect.spi.ConnectorProvider`. For every connector id the foreign `org.cibseven.connect.Connectors` knows (real `cibseven-connect-core`), it provides an Operaton `Connector` whose requests and responses delegate to the foreign connector and convert parameter and response maps.
- Hand-written internal types: none (`connect.impl.*` comes from `cibseven-connect-core`).
- Tests (Mailpit): `sendMailConnectorDeliversMail` (exactly one mail, subject `Order 42`, to `ada@example.org`), `pollMailConnectorReturnsMails` (`mails` size 1, subject equal), `deleteMailConnectorRemovesMail`, `sendWithInvalidRecipientFailsWithConnectorError`, `mailpitDownFailsServiceTaskWithIncident` (container stopped before send; incident carries the SMTP error).

#### Task 7: bpm-data 2.2.0 and mockito 2.2.0

- Internal types: `impl.cmmn.entity.runtime.CaseExecutionEntity` (`<init>()` and the fields the fake sets, per `foreign-references.txt`), `impl.cmmn.execution.CaseExecutionState` (`getStateCode`, constants ACTIVE, AVAILABLE, CLOSED, COMPLETED, DISABLED, ENABLED, FAILED, SUSPENDED, TERMINATED with Operaton's state codes), `impl.core.variable.scope.{AbstractVariableScope,VariableStore,SimpleVariableInstance}` (standalone in-memory implementations used by the fakes without an engine). A Spin JSON value set as a variable is converted by `core/Values` to a JSON-serialized object value.
- Tests: `BpmDataVerificationTest.guardListenerRejectsMissingVariable` (start without `orderId` → foreign `GuardViolationException` is the cause of the Operaton exception; message names `orderId`), `processVariableFactoryReadsAndWrites`; `MockitoVerificationTest.registeredDelegateMockIsCalled`, `fluentJavaDelegateMockSetsVariables`, `mockedDelegateInRealProcessOnEmbeddedEngine`, `delegateExecutionFakeHoldsVariables`, `facadesResolveToTheirOwnEngine` (engines `a` and `b`; a facade from `a` sees only `a`'s instances).

#### Task 8: platform-scenario 2.0.0, bpm-jgiven 2.2.0 and the test module

- Internal types: `impl.util.ClockUtil` (`setCurrentTime`, `getCurrentTime`, `reset` → Operaton's), `impl.calendar.DurationHelper` (`<init>(String)`, `getDateAfter`), `impl.persistence.entity.{JobEntity,TimerEntity}` (`getJobHandlerType`, `getJobHandlerConfigurationRaw`) as facades.
- Test support: `org.cibseven.bpm.engine.test.ProcessEngineRule` (core module, JUnit 4 optional dependency) and `org.cibseven.bpm.engine.test.Deployment` (declared by the generator if it is under the includes of a second generator run over `org.cibseven.bpm.engine.test` annotations; otherwise hand-written with the same members) in `cibseven-bridge-plugin`; `org.cibseven.bpm.engine.test.junit5.ProcessEngineExtension` in `cibseven-bridge-plugin-test` (builds or looks up an Operaton engine with `CibsevenBridgePlugin`, foreign-typed services, CIB seven's public members).
- Tests (fixed clock via `ClockUtil.setCurrentTime`, `reset()` in `@AfterEach`): `ScenarioVerificationTest.scenarioDrivesUserTaskAndTimer` (ends in `end`, clock moved exactly 1 day), `clockResetAfterTestEvenWhenScenarioFails`; `JGivenVerificationTest.givenWhenThenStagesPass`.

#### Task 9: reactor 2.2.0 (core, spring, spring-starter) — needs Task 11's starter for the Spring part; runs after Task 11

- Internal types: `impl.bpmn.parser.{BpmnParseListener,AbstractBpmnParseListener}`, `impl.cmmn.transformer.AbstractCmmnTransformListener`, `impl.pvm.process.{ActivityImpl,TransitionImpl,ScopeImpl}` (`addListener(String,DelegateListener)`, `getActivityBehavior`, `getActivityId`, `getProcessDefinition`, `getProperty`), `impl.cmmn.model.CmmnActivity` (`addListener`, `getActivityBehavior`), `impl.task.TaskDefinition` (`addTaskListener`, `get/setTaskListeners`), `impl.bpmn.behavior.UserTaskActivityBehavior` and `impl.cmmn.behavior.HumanTaskActivityBehavior` (`getTaskDefinition`), `impl.util.xml.Element` (`attribute`, `elements`, `getTagName`, `getText`). These wrap the Operaton parse objects passed to the reverse parse-listener adapter. `addListener` installs a reverse-adapted listener on the Operaton object.
- Tests: `ReactorVerificationTest.allEventsPublished` (event bus receives exactly `[process start, task create, task assignment, task complete, process end]`), `sameActivityWrappedTwiceIsSameFacade`, `subscriberExceptionDoesNotCorruptTransaction`, `springStarterAutowires` (Spring Boot 4 app, Operaton starter + bridge starter + reactor starter; `CamundaReactorAutoConfiguration` bean present; `camunda.bpm.reactor.reactor-listener-first-on-user-task=true` honoured).

#### Task 10: process-test-coverage 2.2.0 (engine, junit4, junit5, spring-test, starter) — runs after Tasks 8 and 11

- **Step 0:** from the coverage jars (`javap -p`), list every member `ProcessCoverageInMemProcessEngineConfiguration` and both `SpringProcessWithCoverageEngineConfiguration`s override or whose protected fields they touch; record it in this task's PR notes.
- Internal types: `impl.cfg.StandaloneInMemProcessEngineConfiguration` (`<init>()`, `init()`, `buildProcessEngine()`, plus each member from Step 0). An inner Operaton `StandaloneInMemProcessEngineConfiguration` subclass forwards each init hook from Step 0 to the foreign object. Protected foreign fields from Step 0 are copied onto the Operaton configuration right before `init()` and read back after it. `impl.event.{EventHandler,CompensationEventHandler}` (`handleEvent(EventSubscriptionEntity,Object,Object,Object,String,CommandContext)`: the reverse adapter calls the subclass, and `super.handleEvent` reaches Operaton's). `impl.persistence.entity.{EventSubscriptionEntity,ExecutionEntity,ProcessDefinitionEntity}` (`getActivity`, `getProcessEngineServices`, `getKey`), `impl.bpmn.helper.BpmnProperties.COMPENSATION_BOUNDARY_EVENT`, `impl.core.model.PropertyKey#getName`, and `impl.interceptor.CommandContext` (the members Task 11 defines; this task adds none).
- Module `cibseven-bridge-plugin-spring`: `org.cibseven.bpm.engine.spring.SpringProcessEngineConfiguration`, same pattern over Operaton's `SpringProcessEngineConfiguration`. Starter: `org.cibseven.bpm.spring.boot.starter.configuration.impl.AbstractCamundaConfiguration` (subclasses applied to Operaton's configuration through a `ProcessEnginePlugin` bean).
- Tests: `ProcessTestCoverageVerificationTest.junit5CoverageReportCountsNodes` (4 flow nodes, 3 walked → coverage exactly `0.75`), `junit4RuleReportsCoverage`, `springTestListenerReportsCoverage`, `compensationEventsCounted` (exactly 1 compensation event on `compensateShipping`), `coverageOfFailedTestStillReported`, `subclassInitHookAndFieldReachEngine` (from Step 0's list: one overridden hook and one protected field write both take effect).

#### Task 11: keycloak 2.2.1 (identity) and the Spring Boot starter — runs before Tasks 9 and 10

- Internal types: `impl.interceptor.{SessionFactory,Session,CommandContext,CommandExecutor}` (`CommandContext`: `getAuthenticatedUserId`, `getAuthorizationManager`, `getReadOnlyIdentityProvider`; `CommandExecutor` facade over Operaton's), `impl.identity.{ReadOnlyIdentityProvider,IdentityProviderException}`, `impl.{UserQueryImpl,GroupQueryImpl,TenantQueryImpl}` (`<init>()`, `<init>(CommandExecutor)`, the criteria getters, paging (`firstResult`, `maxResults`) and ordering state, `executeList(CommandContext, Page)`/`executeCount(CommandContext)` abstract hooks, `list()`/`count()`/`singleResult()` running through the `CommandExecutor` facade). The reverse `ReadOnlyIdentityProvider` adapter returns **Operaton `UserQueryImpl`/`GroupQueryImpl`/`TenantQueryImpl` subclasses** that, on `executeList`/`executeCount`, copy every criterion, the page and the orderings into a query from the foreign provider's `createUserQuery()` and run it. It covers both `createUserQuery()` and `createUserQuery(CommandContext)` overloads. `impl.{UserQueryProperty,GroupQueryProperty}` constants, `impl.{Direction,QueryOrderingProperty}`, `impl.persistence.entity.{AuthorizationManager,AuthorizationEntity,UserEntity,GroupEntity}` (members per `foreign-references.txt`).
- Starter `cibseven-bridge-plugin-spring-boot-starter`: auto-configuration that registers `CibsevenBridgePlugin` as a `ProcessEnginePlugin` bean, passes it every foreign `ProcessEnginePlugin` bean (de-duplicated by identity with any explicit list), and exposes foreign-typed `ProcessEngine` and service beans.
- Tests (Keycloak realm fixture: user `ada` "Ada Lovelace" in group `operators`; group `camunda-admin` maps to the admin group): `KeycloakVerificationTest.userQueryById` (first name `"Ada"`), `groupsOfUser` (`["operators"]`), `listPageAndOrderByLastName` (two users, `listPage(1,1)` after `orderByUserLastName().asc()` returns exactly the second), `adminGroupGrantsAuthorization` (`ada` in the admin group has `ALL` on `Resources.PROCESS_DEFINITION` `*`), `unknownUserIsNull`, `wrongPasswordRejected`, `keycloakDownYieldsIdentityProviderException` (container stopped → foreign `IdentityProviderException` surfaces, never null or empty). `StarterTest.pluginFromListAndBeanRunsOncePerEngine` (`preInit` counter 1 per engine; with two engines, 2).

#### Task 12: the not-supported outcomes and the claim check

- `ReadmeClaimMatchesVerificationTest` (in the verification module): every extension in the README's verified list has exactly one `<Ext>VerificationTest` class, and its version equals the aggregator POM property. Every extension named under "except" has none.
- Spring-Boot-3-only parts (none expected for the CIB seven hub, which builds on Boot 4.0.6): any part that fails is listed in the not-supported table with its failing test output. No hand-written table entry.

### Task 13: Documentation, example, release readiness, captured matrix

**Files:** `plugins/cibseven-bridge/README.md`:
- `## When to use`
- `## Installation`: the dependency swap, with the exact `<exclusions>` per listed extension, and "never next to the real cibseven-engine".
- `## Usage`
- `## Configuration`: the `camunda.bpm.*`/`operaton.bpm.*` and `camunda-admin`/`operaton-admin` differences.
- `## Compatibility`: the claim with the list, versions and check date; the two version ranges; the not-supported table, which includes `cibseven-bpm-api` (an API copy, not an extension), rest-client-java and the Python client ("REST clients need no bridge"), and the unreleased repositories; the type coverage table generated from `bridge-name-map.txt` and `bridge-handwritten.txt`.
- `## Example`
- `## Development`: regenerating, the scan, the GC test note, and that the API is a re-implementation derived from CIB seven.
- `## Internal API`: per package, last section.
- The not-affiliated disclaimer.

Also `example/` (Spring Boot app using cibseven-mail-connectors and cibseven-reactor through the bridge, `compose.yaml` with Mailpit, deploy skipped), `extension.yml` (`coordinates` lists `cibseven-bridge-plugin`, `-connect`, `-spring`, `-spring-boot-starter`, `-test`; not verification or example), `CHANGELOG.md`, the catalog via `tools/generate-catalog.py`.

- [ ] **Step 1:** Write the docs and example. Then `python3 tools/generate-catalog.py` and `bash .github/scripts/check-structure.sh plugins/cibseven-bridge`, both exit 0. `grep -rnE "assume|@Disabled|@EnabledIf|@DisabledIf" plugins/cibseven-bridge/*/src/test` prints nothing (one-off review check, `TEST-2`).
- [ ] **Step 2:** Release dry run: `./mvnw -B -Prelease -pl plugins/cibseven-bridge -amd verify 2>&1 | tee /tmp/cb-release.log; PS=("${PIPESTATUS[@]}")`, and `${PS[0]}` must be 0. This covers sources and javadoc jars of the generated tree and the pomchecker.
- [ ] **Step 3 (close-out matrix, captured):** for each minor `m` in 2.0, 2.1, 2.2, with `v` = the `operaton.version` in `compatibility/operaton-$m/pom.xml`, run
  `./mvnw -B -pl plugins/cibseven-bridge -amd verify -Doperaton.version=$v 2>&1 | tee /tmp/cb-matrix-$m.log; PS=("${PIPESTATUS[@]}")`
  in the background, one minor after another.
  - `${PS[0]}` must be 0 for every minor.
  - Paste a per-minor table into the PR: tests run, failures, errors, skipped. Skipped must be 0 (`COMPAT-8`).
  - Every `*VerificationTest` class must appear in each minor's report.
  - A minor that cannot be made green is removed from `compatibility` in this PR (`COMPAT-4`).
- [ ] **Step 4:** Commit `docs(cibseven-bridge): README, example and catalog entry`.

### Task 14: Review gates

- [ ] Test-thoroughness pass: `test-engineer` agent on the branch diff (no scoping prompt beyond the diff); fix what it finds.
- [ ] `review-code` on the branch; fix what it finds; re-run only the checks whose inputs changed (cite the earlier green otherwise).
- [ ] Ship through the `checkpoint`/`ship` flow: PR to `main` with `Closes #<n>`. The PR body carries the per-minor table, the red-then-green anchors from Tasks 6–11, any "except X", and "folded in: changed-extensions.sh maps tools/bridge-generator to the bridges".

## Execution notes

- Budget mode Parallel. Order: T1 → T2 → T3 → T4 → T5 → T6. Then **T7 ∥ T8 ∥ T11** run in parallel: their hand-written types are disjoint, and they touch separate test classes and separate POM blocks. Then **T9 ∥ T10** (both need T11's starter; T10 needs T8's test module) → T12 → T13 → T14.
- Shared files across parallel workers: `bridge-handwritten.txt` and the verification POM. Each worker appends only its own lines, and the orchestrator merges. `CommandContext` is owned by T11.
- Each worker may run only its own `-Dtest=<Class>` in its module. The orchestrator runs Task 13 Step 3 and keeps the logs.
