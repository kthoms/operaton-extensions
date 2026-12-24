# Camunda 7 bridge Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A `plugins/camunda-bridge` extension that lets a named list of released Camunda 7 Community Hub extensions run unchanged on Operaton 2.0–2.2, built on the CIB seven bridge's generator and runtime.

**Architecture:** The same design as `plugins/cibseven-bridge`, mirroring `org.camunda.bpm.**` (Camunda 7.24.0 CE) instead of `org.cibseven.bpm.**`. `tools/bridge-generator` (unchanged unless a Camunda-only API shape needs it) generates the declarations, facades and callback adapters. The hand-written runtime (the `core` package, the plugin, the delegate swap, the hand-written internal types) is **ported from `plugins/cibseven-bridge` by a mechanical rename** and then fixed where Camunda 7.24's API differs from CIB seven 2.2's. Foreign standalone libraries (`camunda-bpmn-model`, `camunda-commons-typed-values`, `camunda-commons-logging`, `camunda-connect-core`, `camunda-spin-*`) stay on the classpath as released.

**Tech Stack:** as the CIB seven bridge: Java 17, Maven (repo parent POM), Operaton 2.x engine (provided), the bridge generator (ASM, JavaPoet), JUnit 5, AssertJ, Mockito, H2, Testcontainers (Keycloak, Mailpit), Spring Boot 4.

**Spec:** `docs/superpowers/specs/2026-12-23-platform-bridges-design.md`. The **template** for every mechanism below is `docs/superpowers/plans/2026-12-23-cibseven-bridge.md` and its implementation in `plugins/cibseven-bridge/`: read the CIB seven plan's Task N when this plan says "as CIB seven Task N".

## PRs

PRs: 1 — the Camunda 7 bridge (`plugins/camunda-bridge`, root module line, Dependabot entry, scout-extensions step). One extension per PR (repo rule). The CI handling of `plugins/*-bridge` is already on `main` (#405), so this PR builds only `plugins/camunda-bridge`, and `tools/bridge-generator` if it is changed. Fluxnova and EximeeBPMS follow as their own PRs with their own plans.

## Close-out

- An "Extension request" issue for `camunda-bridge` is created before the PR (repo rule); the PR body says `Closes #<n>`.
- Adversarial tests in three rounds, each written red first. Round 1, the boundary contract: the ported core and wiring tests from Tasks 2–3, plus the Camunda-only API differences found in Task 2. Round 2, failure paths: Tasks 4–9, each with its external system down or its input invalid. Round 3, environment: the Task 11 matrix on every minor, two engines, restart and timezone. Each round's new tests are listed in the PR body.
- The plan is closed only when the Task 11 matrix run is green on 2.0, 2.1 and 2.2, `review-code` has run with its findings fixed, and CI's `build-result` is green.

## Global Constraints

- Folder `plugins/camunda-bridge`; groupId `io.github.kthoms.operaton.plugin.camunda-bridge`; aggregator artifactId `camunda-bridge-plugin-parent`; wiring package `io.github.kthoms.operaton.plugin.camundabridge`. Modules (folders carry the artifactIds): `camunda-bridge-plugin`, `camunda-bridge-plugin-connect`, `camunda-bridge-plugin-spring`, `camunda-bridge-plugin-spring-boot-starter`, `camunda-bridge-plugin-test`. Verification modules are test-only with deploy skipped, one per extension family: `camunda-bridge-plugin-verification` (wiring canary, generator input, drift test, claim check), `-verification-mail`, `-verification-data` (bpm-data, mockito), `-verification-batch`, `-verification-driven-testing`, `-verification-coverage`, `-verification-keycloak`, plus `example` (artifactId `camunda-bridge-example`). A verification module is split further only when two artifacts of one family cannot share a classpath, as CIB seven did for keycloak-run/-all and mail-run. Version `0.1.0-SNAPSHOT`, never changed by this work.
- Foreign version mirrored: **Camunda 7.24.0** (`camunda.version`), source tag `7.24.0` of github.com/camunda/camunda-bpm-platform (commit `43f5c7f41c46af2e2b7e35ed85290b117400b939`, Apache-2.0). Generation baseline on the Operaton side: **2.0.0**. Declared minors `[2.0, 2.1, 2.2]`, as `compatibility/` pins them; a minor that cannot be made green is removed in this PR (`COMPAT-4`). Hand-written code uses no Operaton member added after 2.0.
- **Verified extensions, the named list** (spec, "Camunda 7.24"; versions checked on Maven Central 2026-12-24). Each line is one family; every released artifact of it is either verified or gets an `except` line:
  - `org.camunda.bpm.extension:camunda-platform-7-keycloak{,-run,-all}:7.24.0`. `-jwt` is a Spring Security filter for the web apps; it is tried and either verified or listed with its reason.
  - `org.camunda.bpm.extension:camunda-bpm-mail-core`, `camunda-bpm-mail-spring-boot-starter` and `camunda-bpm-mail-extension-run`, all `7.23.0` (the newest release; built on 7.23, listed only if its tests pass against the bridge).
  - `org.camunda.community.mockito:camunda-platform-7-mockito:7.24.2`.
  - `org.camunda.community.process_test_coverage:camunda-process-test-coverage-{engine,junit4,junit5,spring-test,starter}-platform-7:3.0.1`.
  - `org.camunda.community.batch:camunda-platform-7-custom-batch-{core,spring}:1.20.1`. The spec names 1.20.2, which is tagged upstream but not on Maven Central; 1.20.1 is the newest release.
  - `org.camunda.community:bpmn-driven-testing-{impl,maven-plugin}:1.6.0` (the `-8` artifacts are for Camunda 8 and outside the claim).
  - `io.holunda.data:camunda-bpm-data`: the newest release whose declared Camunda CE version is 7.24.0 or lower (Task 5 Step 0 reads it from the parent POM; 2025.05.1, on 7.23.0, is the fallback). The chosen version and its declared Camunda version are recorded in the PR body.
- Facade types live in the foreign packages inside the bridge jars (the convention exception already recorded for `*-bridge` plugins).
- A foreign member the bridge cannot back throws `UnsupportedOperationException("not implemented in the Camunda 7 bridge: <SimpleType>#<method>")`, built only by `NotImplemented.of(Class<?>, String)`.
- No swallowing `catch`. Exceptions cross the boundary only through `Exceptions`.
- Any Operaton `impl` type may be used (already whitelisted for `*-bridge` plugins); each one is listed per package in the README's `## Internal API`.
- Banned on every module except the verification modules (Enforcer `bannedDependencies`, as CIB seven Task 1): `org.camunda.bpm:camunda-engine*`, `org.camunda.bpm:camunda-bpm-junit5`, `org.camunda.bpm:camunda-bpm-assert*`, `org.camunda.bpm.springboot:*`. The verification modules exclude these from each released extension instead, and each has `ForeignEngineAbsentTest`.
- Every generated and hand-written file in a foreign package starts with:
  `// Derived from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.`
  `// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.`
  plus, for generated files, `// GENERATED by tools/bridge-generator from camunda-engine 7.24.0 against operaton-engine 2.0.0 — do not edit.`
- NOTICE reproduces the upstream NOTICE of tag 7.24.0 verbatim. README carries: "Not affiliated with, endorsed or sponsored by Camunda Services GmbH. Camunda is a trademark of Camunda Services GmbH, named only to describe compatibility." Title in `extension.yml`: "Bridge for Camunda 7 extensions".
- Dependabot ignores `org.camunda.*`, `io.holunda.data:*` (all update types) on `main` and `release` for this extension: these are pinned facts, changed only by regenerating and re-verifying.
- Claim text (spec, user decision): README `## Compatibility` says "Verified with the listed Camunda 7 Community Hub extensions", followed by the list with versions and the check date; each failing part is named with its reason. `shortDescription` carries the same claim. "All Camunda 7 extensions" is never claimed.
- Spring Boot: Operaton 2.x runs on Spring Boot 4; the listed starters are built for Spring Boot 3.5 (keycloak root POM: `version.springBoot` 3.5.7). Each starter is tried; if it fails, it goes to the not-supported table with the failing test's output, and its plain-engine part stays verified.

## Review Focus

1. **Split packages with Operaton.** If any Operaton 2.x jar shipped a class under `org/camunda/`, the bridge's `org.camunda.*` declarations would clash. Expected: no Operaton jar has one. → Task 1 `NoOperatonClassInForeignPackagesTest`.
2. **A Camunda 7.24 API member that CIB seven 2.2 lacks, or the reverse**, behind a ported hand-written type. Expected: it compiles and is backed or throws `NotImplemented`; it never silently returns null. → Task 2 Step 4's API diff report and `PortedTypesMatchCamundaApiTest`.
3. **A Camunda Spring Boot 3 starter on Spring Boot 4.** Expected: a loud failure recorded as not supported; never a context that starts with the extension silently inactive. → Tasks 4, 8, 9: each starter test asserts the extension's bean is active.
4. **A custom batch job run by the engine's job executor**, not just created. Expected: every item is handled once, and the batch, its seed job and its monitor job end. → Task 6 `customBatchRunsToCompletionUnderJobExecutor`.
5. **Test code generated by bpmn-driven-testing and compiled against the bridge.** Expected: it runs against the bridge's `ProcessEngineExtension` and `camunda-bpm-assert`, never a real `camunda-engine`. → Task 7 `ForeignEngineAbsentTest` plus `generatedTestCasePassesAndFailsOnWrongPath`.

---

### Task 1: Scaffold, issue, Dependabot, split-package check, canary

**Files:** `plugins/camunda-bridge/**` via `tools/new-extension.sh plugin camunda-bridge` plus the module folders; `origin.yml` (`repo: camunda/camunda-bpm-platform`, `tag: 7.24.0`, license Apache-2.0); `NOTICE`; root `pom.xml` (one module line); `.github/dependabot.yml`; tests `camunda-bridge-plugin-verification/src/test/java/io/github/kthoms/operaton/plugin/camundabridge/verification/{VerificationWiringTest,NoOperatonClassInForeignPackagesTest}.java`.

- [ ] **Step 1:** Create the issue: `gh issue create -R kthoms/operaton-extensions --title "[Extension request]: camunda-bridge" --label "extension request"`, with a body linking the spec and the list above. Record `#<n>`.
- [ ] **Step 2:** Scaffold as CIB seven Task 1 Steps 2 and 5: the aggregator properties `camunda.version=7.24.0` and one per verified extension; the Enforcer rule; Surefire default includes; `NoForeignEngineOnClasspathTest` in each non-verification module. The `generator-input` `dependency:copy` execution goes in `camunda-bridge-plugin-verification/pom.xml`, with `camunda-engine`, `camunda-engine-dmn`, `camunda-engine-feel-api`, the standalone libraries and `operaton-engine:2.0.0` / `operaton-commons-typed-values:2.0.0`. Each foreign library's POM license is checked to be Apache-2.0.
- [ ] **Step 3: Write the failing tests:**
  - `VerificationWiringTest.verificationClassesRun`.
  - `NoOperatonClassInForeignPackagesTest.operatonJarsHaveNoOrgCamundaClasses`: for every jar on the test classpath whose name starts with `operaton-`, no entry starts with `org/camunda/`. The assertion message lists the offending entries.
  `./mvnw -B -pl plugins/camunda-bridge/camunda-bridge-plugin-verification -am verify` → FAIL first (classes missing), then PASS after they are added, and the report lists both classes.
- [ ] **Step 4:** `bash .github/scripts/check-structure.sh plugins/camunda-bridge` → 0. `bash .github/scripts/changed-extensions.sh origin/main HEAD` → `["plugins/camunda-bridge"]`.
- [ ] **Step 5:** Commit `chore(camunda-bridge): scaffold the extension`.

### Task 2: Generate the Camunda 7.24 engine API and port the runtime core

**Files:**
- `plugins/camunda-bridge/{generate.sh,bridge-callbacks.txt,bridge-handwritten.txt,bridge-header.txt,foreign-references.txt,bridge-ignored-references.txt}` and the generated metadata files.
- `camunda-bridge-plugin/src/main/generated/**` (generated).
- `camunda-bridge-plugin/src/main/java/io/github/kthoms/operaton/plugin/camundabridge/core/**`, `org/camunda/bpm/engine/ProcessEngines.java`, and the ported hand-written internal types.
- The ported tests (`BridgeTest`, `ExceptionsTest`, `NotImplementedTest`, `GeneratedFacadesTest`, `TypedValuesTest`, `RuntimeServiceRoundTripTest`) and `PortedTypesMatchCamundaApiTest`.

**Interfaces — Produces:** the same `core` API as CIB seven Task 2 (`Adapter`, `Bridge`, `Exceptions`, `NotImplemented`, `WeakIdentityCache`, `Registrations`, `HandwrittenRegistrations`, `Models`, `Values`) under `io.github.kthoms.operaton.plugin.camundabridge.core`, and the foreign public engine API under `org.camunda.bpm.engine.**`.

- [ ] **Step 1: The scan.** Run `python3 tools/bridge-generator/scan/scan.py --prefix org/camunda --exclude-prefix org/camunda/bpm/extension --exclude-prefix org/camunda/community --foreign <camunda-engine and the standalone libraries from generator-input> <the released jars of the list>`. The exclusions are the extensions' own packages; `io.holunda` is outside the prefix anyway. Write the output to `plugins/camunda-bridge/foreign-references.txt`.
- [ ] **Step 2: The port.** Copy `generate.sh`, the three list files and the header from `plugins/cibseven-bridge`, and the hand-written Java of `cibseven-bridge-plugin` (both `core` and the `org/cibseven/**` hand-written files, not `src/main/generated`). Rename, in this order:
  1. `org.cibseven.bpm` → `org.camunda.bpm`, `org.cibseven.connect` → `org.camunda.connect`, `org.cibseven.spin` → `org.camunda.spin`, `org.cibseven.commons` → `org.camunda.commons`, plus the matching path segments.
  2. `cibsevenbridge` → `camundabridge`, `cibseven-bridge` → `camunda-bridge`, `CibsevenBridge` → `CamundaBridge`, `cibseven-engine` → `camunda-engine`.
  3. The headers to the Global Constraints text, and the `NotImplemented` message to "Camunda 7 bridge".
  `bridge-handwritten.txt` keeps only the types that `foreign-references.txt` (Step 1) names or that the generator reports, so types needed only by CIB-seven-only extensions (reactor, scenario, jgiven) are not ported. `generate.sh` takes the Camunda jar names; `--foreign-label Camunda`.
- [ ] **Step 3: Write the failing test** `PortedTypesMatchCamundaApiTest.everyHandwrittenTypeHasEveryPublicAndProtectedCamundaMember`. Each hand-written type in a foreign package (from `bridge-handwritten.txt`) is reflected against the same type in `camunda-engine-7.24.0.jar` from `generator-input`, loaded in an isolated class loader. Every public and protected member of the Camunda type exists on the bridge type with the same erased signature; the assertion message lists the missing members. Run `./mvnw -B -pl plugins/camunda-bridge/camunda-bridge-plugin -am test -Dtest='BridgeTest,ExceptionsTest,NotImplementedTest,GeneratedFacadesTest,TypedValuesTest,RuntimeServiceRoundTripTest,PortedTypesMatchCamundaApiTest' -Dsurefire.failIfNoSpecifiedTests=false` → FAIL (not generated yet).
- [ ] **Step 4:** Run `plugins/camunda-bridge/generate.sh`, compile, and write the **API diff report** into the PR notes. It lists each compile error and each `PortedTypesMatchCamundaApiTest` gap, with the fix: a member added (backed by Operaton, or `NotImplemented` when no listed extension calls it), or a CIB-seven-only member removed.
- [ ] **Step 5:** Re-run Step 3's command → PASS. `generatedSourcesAreUpToDate` passes. `grep -rL "Derived from https://github.com/camunda/camunda-bpm-platform" plugins/camunda-bridge/*/src/main/{java,generated}/org/camunda` prints nothing.
- [ ] **Step 6:** Commit `feat(camunda-bridge): generated Camunda 7.24 engine API and the ported runtime core`.

### Task 3: Port the engine wiring

**Files:** `camundabridge/CamundaBridgePlugin.java`, `camundabridge/internal/**` (the delegate swap, as CIB seven Task 5), the hand-written `org/camunda/bpm/engine/impl/cfg/**`; the ported tests `CamundaBridgePluginTest`, `DelegateAdaptersTest`, `TwoEnginesTest`.

**Interfaces — Produces:** `public class CamundaBridgePlugin extends org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` with `setForeignPlugins(List<org.camunda.bpm.engine.impl.cfg.ProcessEnginePlugin>)`; the same lifecycle and swap rules as CIB seven Task 5.

- [ ] **Step 1:** Port the tests, renamed as in Task 2 Step 2. Add `camundaNamespaceDelegateExpressionIsSwapped`: a BPMN with `camunda:delegateExpression="${orderDelegate}"`, where the bean is an `org.camunda.bpm.engine.delegate.JavaDelegate`, sets `done=true`. `./mvnw -B -pl plugins/camunda-bridge/camunda-bridge-plugin -am test -Dtest='CamundaBridgePluginTest,DelegateAdaptersTest,TwoEnginesTest' -Dsurefire.failIfNoSpecifiedTests=false` → FAIL.
- [ ] **Step 2:** Port the implementation. Fix the API differences the compiler reports, and add them to Task 2's diff report.
- [ ] **Step 3:** Re-run → PASS. Every Review Focus item of the CIB seven plan has its ported test green: identity, foreign `BpmnError` on a boundary event, typed values, two engines.
- [ ] **Step 4:** Commit `feat(camunda-bridge): run Camunda 7 plugins, delegates and listeners on Operaton`.

### Tasks 4–9: one task per listed family (acceptance test first)

Shared shape, as CIB seven Tasks 6–11. **Step 1:** `<module>/src/test/java/io/github/kthoms/operaton/plugin/camundabridge/verification/<Ext>VerificationTest.java` against the **released** artifact, with the foreign engine excluded exactly as the README will list it, wired the way the extension's own README does it. Where a CIB seven verification test exists for the same extension, port it and keep its assertions. **Step 2:** `./mvnw -B -pl plugins/camunda-bridge/<module> -am test -Dtest=<Ext>VerificationTest -Dsurefire.failIfNoSpecifiedTests=false` → FAIL, and the report shows the class ran; the first missing type goes in the PR body. **Step 3:** fill the hand-written members it needs, per `foreign-references.txt`. **Step 4:** → PASS. **Step 5:** commit `feat(camunda-bridge): verified with <extension> <version>`. Every verification module has `ForeignEngineAbsentTest`. A part that cannot be made to pass has its test removed (`TEST-2`) and gets an `except` line with the reason. Containers: Testcontainers, explicit wait strategy, `withTmpFs`, no fixed host ports.

#### Task 4: mail 7.23.0 (connect module; `-verification-mail`, split for `-run` if needed)
`camunda-bridge-plugin-connect` with `ForeignConnectorProvider` over the real `camunda-connect-core`, as CIB seven Task 6. Tests (Mailpit), ported:
- `sendMailConnectorDeliversMail`: exactly one mail, subject `Order 42`, to `ada@example.org`.
- `pollMailConnectorReturnsMails`.
- `deleteMailConnectorRemovesMail`.
- `sendWithInvalidRecipientFailsWithConnectorError`.
- `mailpitDownFailsServiceTaskWithIncident`.
- The starter (`MailStarterVerificationTest`, Spring Boot 4) asserts the mail connector bean is active.

#### Task 5: bpm-data and mockito 7.24.2 (`-verification-data`)
- **Step 0:** pick the bpm-data version (Global Constraints) and record it.
- Tests ported from CIB seven Task 7:
  - `BpmDataVerificationTest.guardListenerRejectsMissingVariable`: the foreign `GuardViolationException` is the cause, and the message names `orderId`.
  - `processVariableFactoryReadsAndWrites`.
  - `MockitoVerificationTest.registeredDelegateMockIsCalled`, `fluentJavaDelegateMockSetsVariables`, `mockedDelegateInRealProcessOnEmbeddedEngine`.

#### Task 6: custom-batch 1.20.1 (`-verification-batch`) — new, no CIB seven counterpart
Wired as the extension's README does it: `CustomBatchBuilder` with a `CustomBatchJobHandler` subclass, and the plugin registered through `CamundaBridgePlugin.setForeignPlugins`. Tests (real H2 engine, job executor on):
- `customBatchRunsToCompletionUnderJobExecutor`: 10 items, batch size 3, invocations per job 1. The handler sees each item exactly once (set of 10 equals input). The batch, seed job and monitor job are gone at the end, and the historic batch has an end time.
- `failingItemCreatesIncidentAndOtherJobsComplete`: item 5 throws; exactly one incident, on that batch job; every other item is handled.
- `batchSurvivesEngineRestart`: the batch is created, the engine is closed before execution, rebuilt on the same H2 file, and the batch then completes.

#### Task 7: bpmn-driven-testing 1.6.0 (`-verification-driven-testing`) — new
The module runs `bpmn-driven-testing-maven-plugin:1.6.0` (goal `generator`, phase `generate-test-sources`) on a fixture `order.bpmn`, with one path through a user task and one through an error boundary. Test sources compile against the bridge's `camunda-bridge-plugin-test` (`ProcessEngineExtension`) and the released `camunda-bpm-assert`, with the foreign engine excluded. Tests:
- `generatedTestCasePassesAndFailsOnWrongPath`: the generated happy-path test case passes; a variant that asserts the error path's end event against a run that takes the happy path fails with the assert library's message.
- `ForeignEngineAbsentTest`.
If the plugin only generates code that needs `camunda-bpm-junit5` classes the test module does not back, the missing members are filled in `camunda-bridge-plugin-test` and listed in the PR.

#### Task 8: process-test-coverage 3.0.1 (`-verification-coverage`; needs the `camunda-bridge-plugin-spring` module and the starter from Task 9)
As CIB seven Task 10, including its Step 0 member list for the coverage engine configurations. Tests:
- `junit5CoverageReportCountsNodes`: 4 flow nodes, 3 walked, so coverage is exactly `0.75`.
- `junit4RuleReportsCoverage`.
- `springTestListenerReportsCoverage`.
- `coverageOfFailedTestStillReported`.
- The starter test asserts the coverage bean is active.

#### Task 9: keycloak 7.24.0 (`-verification-keycloak`, `-keycloak-run`, `-keycloak-all`, and `-jwt` tried) and the bridge's Spring Boot starter
As CIB seven Task 11, with the same Keycloak realm fixture:
- `userQueryById`: first name `"Ada"`.
- `groupsOfUser`: `["operators"]`.
- `listPageAndOrderByLastName`.
- `adminGroupGrantsAuthorization`: group `camunda-admin`.
- `keycloakDownFailsQueryWithIdentityProviderException`.

The bridge's starter `camunda-bridge-plugin-spring-boot-starter` registers `CamundaBridgePlugin`, passes it every foreign `ProcessEnginePlugin` bean once (`pluginFromListAndBeanRunsOncePerEngine`), and exposes foreign-typed engine and service beans. Order: Task 9 runs before Task 8.

### Task 10: Claim check and keeping the list true

- `plugins/camunda-bridge/verified-extensions.txt`, in the format of the CIB seven bridge's file. `ReadmeClaimMatchesVerificationTest` (ported) keeps the README list, this file, the POM version properties and the `*VerificationTest` classes equal.
- `.claude/skills/scout-extensions/SKILL.md`: the bridge-list step gets a Camunda line. It compares the Camunda Community Hub repositories with a Camunda 7 release in 2025 or later against `verified-extensions.txt`, and proposes a missing one for the list.
- Commit `test(camunda-bridge): claim check`.

### Task 11: Documentation, example, release readiness, captured matrix

- README sections, as CIB seven Task 13:
  - When to use.
  - Installation: the dependency swap, with the exact `<exclusions>` per listed extension.
  - Usage.
  - Configuration: `camunda.bpm.*` vs `operaton.bpm.*`, `camunda-admin` vs `operaton-admin`.
  - Compatibility: the claim, the list and check date, both version ranges, the not-supported table (the Spring Boot 3 starters that fail, with their output; `-8` artifacts; REST clients need no bridge), and the type coverage table.
  - Example.
  - Development.
  - Internal API.
  - The disclaimer.
  A line points to `plugins/custom-batch` (the native Operaton port) for users who can switch.
- `example/`: a Spring Boot app using camunda-bpm-mail through the bridge, with `compose.yaml` (Mailpit). `ExampleApplicationTest`: one order process sends exactly one mail, subject `Order 42`, to `ada@example.org`.
- `python3 tools/generate-catalog.py` and `bash .github/scripts/check-structure.sh plugins/camunda-bridge`, both → 0. `grep -rnE "assume|@Disabled|@EnabledIf|@DisabledIf" plugins/camunda-bridge/*/src/test` prints nothing.
- Release dry run, as release-extension.yml does it:
  - `./mvnw -B -ntp -pl tools/bridge-generator -am install`, then `./mvnw -B -Prelease -f plugins/camunda-bridge/pom.xml verify 2>&1 | tee /tmp/cmb-release.log; PS=("${PIPESTATUS[@]}")`.
  - `${PS[0]}` = 0.
- Captured matrix, in the background, one minor after another:
  - For `m` in 2.0, 2.1, 2.2, with `v` from `compatibility/operaton-$m/pom.xml`: the generator install above, then `./mvnw -B -pl plugins/camunda-bridge -am -amd verify -Doperaton.version=$v 2>&1 | tee /tmp/cmb-matrix-$m.log; PS=("${PIPESTATUS[@]}")`.
  - `${PS[0]}` = 0 for every minor, and skipped = 0.
  - Every `*VerificationTest`, `ForeignEngineAbsentTest`, `VerificationWiringTest` and `NoOperatonClassInForeignPackagesTest` appears in each minor's report.
  - The per-minor table goes into the PR.
- Commit `docs(camunda-bridge): README, example and catalog entry`.

### Task 12: Review gates

- [ ] `test-engineer` agent on the branch diff, with no scoping prompt; fix what it finds.
- [ ] `review-code` on the branch; fix what it finds.
- [ ] PR to `main` with `Closes #<n>`. The body carries the per-minor table, the API diff report, the red-then-green anchors, any `except` lines, and the bpm-data version choice. CI must select only `plugins/camunda-bridge`, plus the generator if it changed. Merge once `build-result` is green.

## Execution notes

- Budget mode Parallel. Order: T1 → T2 → T3 → T4. Then **T5 ∥ T6 ∥ T7 ∥ T9**, which touch disjoint hand-written types and modules. Then T8 (needs T9's starter) → T10 → T11 → T12.
- Shared files across parallel workers: `bridge-handwritten.txt`, the aggregator POM's module and version lists, and `foreign-references.txt`. Each worker appends only its own lines; the orchestrator merges.
- Each worker runs only its own `-Dtest=<Class>` in its own module. The orchestrator runs Task 11's matrix and keeps the logs.
