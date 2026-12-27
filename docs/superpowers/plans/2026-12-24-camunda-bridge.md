# Camunda 7 bridge Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A `plugins/camunda-bridge` extension that lets a named list of released Camunda 7 Community Hub extensions run unchanged on Operaton 2.0–2.2, built on the CIB seven bridge's generator and runtime.

**Architecture:** The same design as `plugins/cibseven-bridge`, mirroring `org.camunda.bpm.**` (Camunda 7.24.0 CE) instead of `org.cibseven.bpm.**`. `tools/bridge-generator` generates the declarations, facades and callback adapters; it is expected to need no change, because it is already parameterised by `--foreign-prefix`/`--foreign-label`. The hand-written runtime is **ported from `plugins/cibseven-bridge` by a mechanical rename**: the `core` package, the plugin, the delegate swap, the hand-written internal types, the connect, spring, starter and test modules, and every test. It is then corrected where Camunda 7.24 differs from CIB seven 2.2. A javap comparison found no Camunda-only members in the public API, in the 61 shared hand-written impl types or in the starter types, and only CIB-seven-only members to remove (plan review, plugin-engineer). Foreign standalone libraries (`camunda-bpmn-model`, `camunda-commons-typed-values`, `camunda-commons-logging`, `camunda-connect-core`, `camunda-spin-*`) stay on the classpath as released.

**Tech Stack:** as the CIB seven bridge: Java 17, Maven (repo parent POM), Operaton 2.x engine (provided), the bridge generator (ASM, JavaPoet), JUnit 5, AssertJ, Mockito, Awaitility, H2, Testcontainers (Keycloak, Mailpit), Spring Boot 4.2 (`parent/pom.xml:57`).

**Spec:** `docs/superpowers/specs/2026-12-23-platform-bridges-design.md`. The **template** for every mechanism is `docs/superpowers/plans/2026-12-23-cibseven-bridge.md` and its implementation in `plugins/cibseven-bridge/`. "As CIB seven Task N" means: do what that task's text and the template's code do, with the renames of Task 3 Step 2; every decision that differs is stated here.

## Terms

- **Rename table:** the substitutions of Task 3 Step 2.
- **`generatedSourcesAreUpToDate`:** the template's drift test (`GeneratedSourcesTest` in `cibseven-bridge-plugin-verification`): it runs `generate.sh` into a temp dir and compares the result with `src/main/generated`.
- **`COMPAT-4`, `TEST-2`, `COMPAT-8`:** requirement IDs of `docs/conventions/extension-guidelines.md`. `COMPAT-4`: a declared minor that cannot be made green is removed. `TEST-2`: no disabled or skipped tests; a test that cannot pass is deleted. `COMPAT-8`: skipped = 0 in every matrix entry.
- **Verified family:** one upstream repository; each of its released artifacts gets a line in `verified-extensions.txt`, either verified by a named test or `except <artifact> <reason>`.
- **Expected-failure test:** for an artifact that cannot run on the bridge (for example a Spring Boot 3 starter on Boot 4), a passing test that asserts the exact failure (exception class and message fragment). It is the evidence behind the artifact's `except` line. It does not count as verification.

## PRs

PRs: 1. The Camunda 7 bridge: `plugins/camunda-bridge/**`, its module line in `plugins/pom.xml`, `.github/dependabot.yml`, the root `NOTICE` and the scout-extensions step. It builds only `plugins/camunda-bridge`. If the generator changes, every `plugins/*-bridge` builds (`changed-extensions.sh:212-216`), and the PR says so. The per-minor `compat` job already builds the verification modules (`lib.sh` `artifact_modules` takes every `<name>-<kind>-*` folder; `compat-matrix.sh:67`), and `-am` adds the generator they depend on, so no CI change is needed (plan review round 2).

## Close-out

- The "Extension request" issue for `camunda-bridge` is created in Task 1; the PR body says `Closes #<n>`.
- Adversarial tests in three rounds. Each round has a **red anchor**: a deliberate mutation, run, reverted, with the failing output pasted into the PR.
  - Round 1, boundary contract (Tasks 2–4):
    - every ported core, wiring, connect, spring, starter and test-module test;
    - `PortedTypesMatchCamundaApi`, in both directions;
    - Red anchors: `NotImplemented.of` returning null fails `NotImplementedTest`; skipping the swap for `org.camunda` delegates fails `camundaTypedDelegateIsSwapped`; deleting one bridge member fails `PortedTypesMatchCamundaApiTest`, naming it.
  - Round 2, failure paths (Tasks 5–10): each family's failure tests, named in its task.
    - Red anchor: a verification test is first compiled against the bridge with its members still throwing `NotImplemented`, and fails on its assertion or on the named `UnsupportedOperationException`, not on `NoClassDefFoundError`.
  - Round 3, environment (Tasks 3, 7, 12):
    - `TwoEnginesTest`;
    - `batchSurvivesEngineRestart`;
    - `TypedValuesTest.dateRoundTripUnderNonUtcDefaultZone` (default zone `Asia/Kolkata`, restored in `@AfterEach`);
    - the matrix on every minor, with `EngineVersionCanaryTest`.
    - Red anchor: running the canary with a wrong expected version fails.
- Closed only when all of these hold:
  - the Task 12 matrix is green on 2.0, 2.1 and 2.2 by the report check (Task 12 Step 4), re-run after the last review fix;
  - `review-code` has run with its findings fixed;
  - the PR is merged with `build-result` green.

## Global Constraints

- Folder `plugins/camunda-bridge`; groupId `io.github.kthoms.operaton.plugin.camunda-bridge`; aggregator artifactId `camunda-bridge-plugin-parent`; wiring package `io.github.kthoms.operaton.plugin.camundabridge`. Version `0.1.0-SNAPSHOT`, never changed by this work.
- **Modules** (the folders carry the artifactIds), all created in Task 1:
  - Published: `camunda-bridge-plugin`, `camunda-bridge-plugin-connect`, `camunda-bridge-plugin-spring`, `camunda-bridge-plugin-spring-boot-starter`, `camunda-bridge-plugin-test`.
  - Test-only with deploy skipped: `camunda-bridge-plugin-verification` (wiring canary, version canary, split-package check, generator input, claim check), `-verification-mail`, `-verification-mail-run`, `-verification-data`, `-verification-batch`, `-verification-driven-testing`, `-verification-coverage`, `-verification-keycloak`, `-verification-keycloak-run`, `-verification-keycloak-all`, `-verification-keycloak-jwt`.
  - `example` (artifactId `camunda-bridge-plugin-example` per NAME-3/EX-2, deploy skipped).
  - The split per family follows the template; `-run`, `-all` and `-jwt` each get their own module because their auto-configurations and shaded classes cannot share a classpath (template precedent: keycloak-run/-all, mail-run).
- Foreign version mirrored: **Camunda 7.24.0** (`camunda.version`), tag `7.24.0` of github.com/camunda/camunda-bpm-platform, commit `43f5c7f41c46af2e2b7e35ed85290b117400b939`, Apache-2.0; the repository is archived and has no GitHub releases. Generation baseline on the Operaton side: **2.0.0**. Declared minors `[2.0, 2.1, 2.2]` at the patch versions `compatibility/operaton-*/pom.xml` pins. A minor that cannot be made green is removed in this PR (`COMPAT-4`). Hand-written code uses no Operaton member added after 2.0.
- **Verified families, the named list.** From the spec, "Camunda 7.24"; versions checked on Maven Central (repo1 `maven-metadata.xml`) on 2026-12-24.
  - **keycloak** `org.camunda.bpm.extension:camunda-platform-7-keycloak`, `-run`, `-all`, `-jwt`, all `7.24.0`. `-jwt` is a Spring Security filter for the web apps: verified, or excepted with an expected-failure test.
  - **mail** `org.camunda.bpm.extension:camunda-bpm-mail-core`, `camunda-bpm-mail-spring-boot-starter`, `camunda-bpm-mail-extension-run`, all `7.23.0`, the newest release. It is built on 7.23 and listed only if its tests pass. `camunda-bpm-mail-core-jakarta` is excepted as a superseded artifact or verified; Task 5 Step 0 decides by reading which mail API each artifact uses.
  - **mockito** `org.camunda.community.mockito:camunda-platform-7-mockito:7.24.2`.
  - **process-test-coverage** `org.camunda.community.process_test_coverage`, version `3.0.1`, every released artifact of the repository at that version: `-core`, `-engine-platform-7`, `-junit4-platform-7`, `-junit5-platform-7`, `-junit5-common`, `-report-generator`, `-spring-test-platform-7`, `-spring-test-common`, `-starter-platform-7` (template: nine lines). Task 9 Step 0 lists the exact artifactIds from the repository's POM at that tag.
  - **custom-batch** `org.camunda.community.batch:camunda-platform-7-custom-batch-core` and `-spring`, both `1.20.1`. The spec names 1.20.2, which is tagged upstream but not on Maven Central.
  - **bpmn-driven-testing** `org.camunda.community:bpmn-driven-testing-impl` and `-maven-plugin`, both `1.6.0`. The `-8` artifacts are for Camunda 8 and outside the claim.
  - **bpm-data** `io.holunda.data:camunda-bpm-data`: the newest release whose declared Camunda CE version is 7.24.0 or lower. Task 6 Step 0 reads it from the parent POM; 2025.05.1 (on 7.23.0) is the fallback. The chosen version and its declared Camunda version go into `verified-extensions.txt`, the README and the PR body.
  - **Camunda test libraries the generated or coverage code needs:** `org.camunda.bpm:camunda-bpm-assert:7.24.0` (verified as published under that groupId), and `camunda-bpm-assert-scenario` if the generated code uses it. Each is listed as verified by the test that uses it, or excepted.
- Facade types live in the foreign packages inside the bridge jars, under the convention exception already recorded for `*-bridge` plugins.
- A foreign member the bridge cannot back throws `UnsupportedOperationException("not implemented in the Camunda 7 bridge: <SimpleType>#<method>")`, built only by `NotImplemented.of(Class<?>, String)`.
- No swallowing `catch`. Exceptions cross the boundary only through `Exceptions`.
- Any Operaton `impl` type may be used (whitelisted for `*-bridge` plugins, `docs/conventions/internal-api.md:87`). Each one is listed per package in the README's `## Internal API`.
- **Banned on every non-verification module** (Enforcer `bannedDependencies`, as CIB seven Task 1): `org.camunda.bpm:camunda-engine*`, `org.camunda.bpm:camunda-bpm-junit5`, `org.camunda.bpm:camunda-bpm-assert*`, `org.camunda.bpm.springboot:*`, `org.camunda.bpm.dmn:*`. The verification modules may depend on `camunda-bpm-assert`, the released test library under test. They exclude the engine artifacts from every released extension, and each has `ForeignEngineAbsentTest`.
- **Headers, by file kind:**
  - A file in a foreign package (`org/camunda/**`), generated or hand-written, starts with:
    `// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.`
    `// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.`
  - A generated file adds `// GENERATED by tools/bridge-generator from camunda-engine 7.24.0 against operaton-engine 2.0.0 — do not edit.`
  - A hand-written foreign-package file whose body was carried over from CIB seven's own source keeps `and CIB seven contributors` in its copyright line, plus `// Ported from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0`. Task 3 Step 3 decides this per file, by diffing against CIB seven v2.2.0.
  - Files in `io.github.kthoms.operaton.plugin.camundabridge.**` are this repository's own code and keep their `SPDX-License-Identifier: Apache-2.0` header. The rename never touches it.
- **NOTICE, extension**, in the shape of `plugins/cibseven-bridge/NOTICE`:
  1. product line, `Copyright 2026 the Operaton Extensions contributors`, Apache-2.0;
  2. the trademark disclaimer;
  3. the port entry: Camunda, tag `7.24.0`, commit `43f5c7f4…` in full, Apache-2.0, files = the `org.camunda.*` declarations in the bridge jars, API signatures only, copyright line as above;
  4. the upstream NOTICE of tag 7.24.0, verbatim, between separator lines;
  5. the provenance note "hand-written runtime ported from plugins/cibseven-bridge of this repository", plus the CIB seven entry if any file kept CIB seven attribution;
  6. "Third-party libraries used as released (not copied)", each with its POM license.
- **NOTICE, root:** a "Third-party code" entry for Camunda (as the CIB seven entry, root NOTICE lines 112–115), "Used in: plugins/camunda-bridge".
- **Trademark disclaimer** (README and NOTICE): "Not affiliated with, endorsed or sponsored by Camunda Services GmbH. Camunda is a trademark of Camunda Services GmbH, named only to describe compatibility." Title in `extension.yml`: "Bridge for Camunda 7 extensions".
- **Dependabot:** in both the `main` and the `release` maven entries, beside the CIB seven lines, ignore exactly the mirrored and verified groups, as `group:artifact` patterns (the form of `dependabot.yml:234`): `org.camunda.bpm:*`, `org.camunda.bpm.*:*`, `org.camunda.commons:*`, `org.camunda.connect:*`, `org.camunda.spin:*`, `org.camunda.community:*`, `org.camunda.community.*:*`, `io.holunda.data:*`. Never `org.camunda.*`, which would also silence `org.camunda.feel`, a dependency of the Operaton engine. The comment says why.
- **Claim text** (spec, user decision): README `## Compatibility` says "Verified with the listed Camunda 7 Community Hub extensions", followed by the list with versions and the check date. Each `except` artifact is named with its reason. `shortDescription` carries the same claim. "All Camunda 7 extensions" is never claimed.
- **Exit capture:** every captured command runs under `bash -c '…'`, so `PS=("${PIPESTATUS[@]}")` and `${PS[0]}` work (this machine's shell is zsh). Logs go to the session scratch directory.

## Review Focus

1. **Split packages.** No jar on the bridge's runtime classpath other than the bridge's own may hold a class under the packages the bridge declares: `org/camunda/bpm/engine/`, `org/camunda/bpm/spring/boot/`, `org/camunda/bpm/engine/test/junit5/`. The foreign standalone libraries own `org/camunda/bpm/model/`, `org/camunda/connect/`, `org/camunda/spin/`, `org/camunda/commons/` and `org/camunda/bpm/engine/variable/` (camunda-commons-typed-values), and `camunda-bpm-assert` owns `org/camunda/bpm/engine/test/assertions/`; the test keeps that owner list per package, and `org.camunda.feel` comes from the Operaton engine; all of these are legal. → Task 1 `NoForeignPackageClashTest`.
2. **CIB-seven-only members surviving the rename**: `useCibSevenNamespace*`, the cron and MariaDB members, `authGroupFilterThreshold`, `likePatternIgnoreCase`, `HistoricActivityStatisticsPostQuery`. These must be absent from the `org.camunda` types, and every Camunda member must be present. → Task 3 `PortedTypesMatchCamundaApiTest`, both directions, over the core and test modules.
3. **A Camunda Spring Boot 3.5 starter on Spring Boot 4.2.** Expected: it is either active, proved by its exact bean class and absent when its property is off, or excepted with an expected-failure test. Never a context that starts with the extension silently inactive. → Tasks 5, 9, 10.
4. **A custom batch run by the job executor.** Each item is handled exactly once, retries are deterministic, and the handler is registered in Operaton's job and batch handler maps, again after a restart. → Task 7.
5. **Code generated by bpmn-driven-testing, compiled against the bridge.** It runs against the bridge's `ProcessEngineExtension`, never a real `camunda-engine`, and every `camunda-bpm-junit5` member it calls exists. → Task 8 and Task 3's test-module parity.

---

### Task 1: Scaffold every module, issue, Dependabot, NOTICE, canaries

**Files:**
- `plugins/camunda-bridge/**`, via `tools/new-extension.sh plugin camunda-bridge`, plus every module of Global Constraints with a minimal valid POM; the module line goes in `plugins/pom.xml` (as `plugins/pom.xml:49` does for cibseven-bridge), never the root POM.
- `origin.yml`:
  ```
  repo: camunda/camunda-bpm-platform
  license: Apache-2.0
  track: commits
  ported: 43f5c7f41c46af2e2b7e35ed85290b117400b939
  reviewed: 43f5c7f41c46af2e2b7e35ed85290b117400b939
  archived: true
  ```
- `NOTICE`, root `NOTICE`, `.github/dependabot.yml`.
- Tests in `camunda-bridge-plugin-verification/src/test/java/io/github/kthoms/operaton/plugin/camundabridge/verification/`: `VerificationWiringTest`, `NoForeignPackageClashTest`, `EngineVersionCanaryTest`.

- [ ] **Step 1 (baseline):** on the base commit, for each minor `m` with `v` from `compatibility/operaton-$m/pom.xml`, run `bash -c './mvnw -B -ntp -pl tools/bridge-generator -am install && ./mvnw -B -pl plugins/cibseven-bridge -am -amd verify -Doperaton.version=$v 2>&1 | tee <scratch>/cmb-baseline-$m.log; PS=("${PIPESTATUS[@]}"); exit ${PS[0]}'` → exit 0. Record the template's per-module test counts from the Surefire XML; this is the reference for the ported counts. Also confirm that each pin is the latest patch of its minor on Maven Central.
- [ ] **Step 1b (family inventory):** before any version property is written, settle the three open family facts from the released POMs and jars, and record them in the PR notes:
  - the bpm-data version (Global Constraints rule);
  - the exact process-test-coverage 3.0.1 artifactIds;
  - whether `camunda-bpm-mail-core-jakarta` is verified or excepted, by reading which mail API each mail artifact uses.
  Tasks 5, 6 and 9 consume these facts and do not decide them again.
- [ ] **Step 2:** Create the issue: `gh issue create -R kthoms/operaton-extensions --title "[Extension request]: camunda-bridge" --label "extension request"`, with a body that links the spec and lists the families. Record `#<n>`.
- [ ] **Step 3:** Scaffold, as CIB seven Task 1 Steps 2 and 5:
  - the aggregator properties `camunda.version=7.24.0` and one per verified artifact version;
  - the Enforcer rule;
  - Surefire default includes;
  - `NoForeignEngineOnClasspathTest` in each published module;
  - the `generator-input` `dependency:copy` execution in `camunda-bridge-plugin-verification/pom.xml`. It copies `camunda-engine`, `camunda-engine-dmn`, `camunda-engine-feel-api`, `camunda-bpm-junit5`, the standalone libraries, and `operaton-engine:2.0.0` / `operaton-commons-typed-values:2.0.0`.
  Each foreign library's POM license is checked to be Apache-2.0 and noted for the NOTICE. Write both NOTICEs, `origin.yml` and the Dependabot lines, per Global Constraints.
- [ ] **Step 4: Write the failing tests:**
  - `VerificationWiringTest.verificationClassesRun`.
  - `NoForeignPackageClashTest.noJarButTheBridgeAndTheStandaloneLibrariesOwnMirroredPackages`, written here and copied into every verification module in Tasks 5–10, next to `ForeignEngineAbsentTest`, because only there are the extension jars on the classpath. It checks every jar on the test runtime classpath: no entry under `org/camunda/bpm/engine/`, `org/camunda/bpm/spring/boot/` or `org/camunda/bpm/engine/test/junit5/` unless the jar is a `camunda-bridge-plugin*` jar. The message lists jar and entry. Red anchor: a fixture jar with such an entry on the test classpath makes it fail.
  - `EngineVersionCanaryTest.engineIsTheRequestedVersion`: the Operaton engine's implementation version equals the system property `operaton.version`, passed through Surefire `systemPropertyVariables`; the version is printed into the log.
  Run `bash -c './mvnw -B -pl plugins/camunda-bridge/camunda-bridge-plugin-verification -am verify'` → FAIL first, then PASS; the report lists all three classes.
- [ ] **Step 5:** `bash .github/scripts/check-structure.sh plugins/camunda-bridge` → 0. `bash .github/scripts/changed-extensions.sh origin/main HEAD` → `["plugins/camunda-bridge"]`.
- [ ] **Step 6:** Commit `chore(camunda-bridge): scaffold the extension`.

### Task 2: Scan and generate the Camunda 7.24 engine API

**Files:** `plugins/camunda-bridge/{generate.sh,bridge-callbacks.txt,bridge-handwritten.txt,bridge-header.txt,foreign-references.txt,bridge-ignored-references.txt}`, the generated metadata files (`bridge-name-map.txt`, `foreign-public-types.txt`, `bridge-skeleton-closure.txt`), and `camunda-bridge-plugin/src/main/generated/**`.

- [ ] **Step 1: Fetch the scan inputs.** A `scan-input` `dependency:copy` execution in `camunda-bridge-plugin-verification/pom.xml` copies the released jars of every verified family, at the versions of the aggregator properties.
- [ ] **Step 2: Scan.** Run `bash -c 'python3 tools/bridge-generator/scan/scan.py --prefix org/camunda --exclude-prefix org/camunda/bpm/extension --exclude-prefix org/camunda/community --foreign <generator-input jars> <scan-input jars> > plugins/camunda-bridge/foreign-references.txt'`. The exclusions are the extensions' own packages; `io.holunda` is outside the prefix anyway. The file is regenerated by this command only: later tasks re-run the command and never hand-edit it.
- [ ] **Step 3:** Copy and adapt the generation inputs from `plugins/cibseven-bridge`:
  - `generate.sh`: Camunda jar names, `--foreign-prefix org.camunda`, `--foreign-label Camunda`, `--core-package io.github.kthoms.operaton.plugin.camundabridge.core`, and the excludes of the template with the prefix renamed.
  - `bridge-callbacks.txt`.
  - `bridge-header.txt`.
  - `bridge-handwritten.txt`: the template's list, minus the types reached only from CIB-seven-only extensions (reactor, scenario, jgiven: a type stays when `foreign-references.txt` names it or the generator reports it as a concrete or abstract class). Task 3 ports exactly the types on this list; the generator's skeletons fill any type the list keeps but the template lacks. `bridge-skeleton-closure.txt` is recomputed by the generator, never edited.
- [ ] **Step 4:** Run `plugins/camunda-bridge/generate.sh`; it exits 0. Any generator failure caused by a Camunda-specific shape is fixed in `tools/bridge-generator` with a red-first test in its test suite. In that case the PR also builds `plugins/cibseven-bridge`, and its tests must stay green.
- [ ] **Step 5:** Commit `feat(camunda-bridge): scan the listed extensions and generate the Camunda 7.24 engine API`.

### Task 3: Port the runtime, its modules and every test

**Files:** every hand-written source and test file of `plugins/cibseven-bridge/cibseven-bridge-plugin{,-connect,-spring,-spring-boot-starter,-test}`, ported into the matching `camunda-bridge-plugin*` module. Excluded: files serving only reactor, scenario or jgiven, and the generated tree.

- [ ] **Step 1:** List every test method of the template's published modules: `grep -rhoE 'void [a-zA-Z0-9_]+\(' plugins/cibseven-bridge/cibseven-bridge-plugin*/src/test | sort > <scratch>/template-tests.txt`. Write the exclusions, each with its reason (CIB-seven-only type), into the PR notes.
- [ ] **Step 2: Copy, then rename.** Copy the files, then rename in this order:
  1. `org.cibseven.bpm` → `org.camunda.bpm`, `org.cibseven.connect` → `org.camunda.connect`, `org.cibseven.spin` → `org.camunda.spin`, `org.cibseven.commons` → `org.camunda.commons`, and the path segments with them;
  2. `cibsevenbridge` → `camundabridge`, `cibseven-bridge` → `camunda-bridge`, `CibsevenBridge` → `CamundaBridge`, `cibseven-engine` → `camunda-engine`, `cibseven-bpm-junit5` → `camunda-bpm-junit5`;
  3. In `org/camunda/**` files only, the first two header lines are replaced per Global Constraints. The `NotImplemented` message becomes "Camunda 7 bridge".
  Files in `io.github.kthoms.operaton.plugin.camundabridge.**` keep their SPDX header. Assertions are not changed, except where the Camunda 7.24 API differs; each such change goes in the API diff report (Step 6).
- [ ] **Step 3: Attribution check.** Diff each hand-written `org/camunda/**` file against the CIB seven v2.2.0 source of the same type, read with `gh api` from `cibseven/cibseven` at tag `v2.2.0`. A file with method bodies carried over from upstream keeps the CIB seven attribution (Global Constraints). Record the list in the extension NOTICE.
- [ ] **Step 4: Write the failing test** `PortedTypesMatchCamundaApiTest` in `camunda-bridge-plugin-verification`, where `generator-input` lives and where the template keeps its drift test (`GeneratedSourcesTest`). It has one test class for the core module's types and one for the `org.camunda.bpm.engine.test.**` types of `camunda-bridge-plugin-test`. It covers each hand-written type in a foreign package, from `bridge-handwritten.txt` plus the test module's files, reflected against the same type in the `generator-input` jars, loaded in an isolated class loader.
  - `everyCamundaMemberExists`: every public and protected Camunda member is on the bridge type with the same erased signature.
  - `noMemberCamundaLacks`: no public or protected bridge member is absent from the Camunda type.
  Each message lists the members.
- [ ] **Step 5: Add the round 1 tests:**
  - `camundaTypedDelegateIsSwapped`: a `camunda:class` delegate implementing `org.camunda.bpm.engine.delegate.JavaDelegate` sets `done=true`; red when the swap ignores `org.camunda` types.
  - `TypedValuesTest.dateRoundTripUnderNonUtcDefaultZone`.
  Then run every test class of the five modules and of `camunda-bridge-plugin-verification`: `bash -c './mvnw -B -pl plugins/camunda-bridge/camunda-bridge-plugin,plugins/camunda-bridge/camunda-bridge-plugin-connect,plugins/camunda-bridge/camunda-bridge-plugin-spring,plugins/camunda-bridge/camunda-bridge-plugin-spring-boot-starter,plugins/camunda-bridge/camunda-bridge-plugin-test,plugins/camunda-bridge/camunda-bridge-plugin-verification -am verify 2>&1 | tee <scratch>/cmb-port.log; PS=("${PIPESTATUS[@]}"); exit ${PS[0]}'` → FAIL.
- [ ] **Step 6: Make it compile and pass.** Remove the CIB-seven-only members. Add missing Camunda members: backed by Operaton, or throwing `NotImplemented` when no listed extension references them. Fix what the compiler reports. Write the **API diff report** into the PR notes: each member removed, added or changed, and each assertion changed, with the reason.
- [ ] **Step 7:** Re-run Step 5's command → PASS.
  - Every name in `template-tests.txt`, minus the exclusions, has a same-named method in the Camunda tree: `grep` check; the diff is empty.
  - `generatedSourcesAreUpToDate` (`GeneratedSourcesTest`, verification module) passes.
  - `grep -rL "Ported from https://github.com/camunda/camunda-bpm-platform" plugins/camunda-bridge/*/src/main/{java,generated}/org/camunda` prints nothing.
  - Run the round 1 red anchors (Close-out) and paste their output.
- [ ] **Step 8:** Commit `feat(camunda-bridge): port the runtime, connect, spring, starter and test modules`.

### Task 4: The bridge's Spring Boot starter on its own

The starter `camunda-bridge-plugin-spring-boot-starter` was ported in Task 3. This task proves it before any family starter depends on it.

- [ ] **Step 1:** The ported `AutoConfigurationTest` and `StarterTest` (Spring Boot 4.2, `ApplicationContextRunner`), plus:
  - `pluginFromListAndBeanRunsOncePerEngine`;
  - `foreignTypedServiceBeansAreExposed`: an `org.camunda.bpm.engine.RuntimeService` bean exists and starts a process.
  Run `bash -c './mvnw -B -pl plugins/camunda-bridge/camunda-bridge-plugin-spring-boot-starter -am test'` → PASS.
- [ ] **Step 2:** Commit `test(camunda-bridge): starter registers the bridge and exposes Camunda-typed beans` (if Step 1 changed anything).

### Tasks 5–10: one task per verified family (acceptance test first)

**Shared shape**, as CIB seven Tasks 6–11:

- **Step 0:** read the family's released jars (`javap -p`, `scan.py` output) and write the callback or abstract types it needs, its Camunda base version and its Spring API generation into the PR notes. The artifact list and versions come from Task 1 Step 1b.
- **Step 1:** `<module>/src/test/java/io/github/kthoms/operaton/plugin/camundabridge/verification/<Ext>VerificationTest.java`, against the **released** artifact. The foreign engine is excluded exactly as the README will list it. The extension is wired as its own README wires it. Where a CIB seven verification test exists for the same extension, it is ported with its assertions unchanged. The transitive standalone libraries are pinned to 7.24.0 by the aggregator's `dependencyManagement` (the version the mirror was generated from); the test runs with that. The PR notes record which versions the extension itself declares.
- **Step 2:** `bash -c './mvnw -B -pl plugins/camunda-bridge/<module> -am test -Dtest=<Ext>VerificationTest -Dsurefire.failIfNoSpecifiedTests=false'` → FAIL on an assertion or a named `NotImplemented`, and the report shows that the class ran (round 2 red anchor). The first missing member goes in the PR body.
- **Step 3:** fill the hand-written members it needs, per `foreign-references.txt`.
- **Step 4:** → PASS.
- **Step 5:** commit `feat(camunda-bridge): verified with <family> <version>`.

**Applies to every family:**
- Every verification module has `ForeignEngineAbsentTest` and `NoForeignPackageClashTest`.
- Every starter test asserts the extension's exact bean class, and asserts that it is absent with the extension's enabling property off.
- An artifact that cannot pass gets an expected-failure test and an `except` line, never a disabled test (`TEST-2`).
- Containers use Testcontainers: Keycloak with a 3-minute startup timeout and Mailpit waiting on `/readyz`, as in the template; `withTmpFs`; never a fixed host port. "System down" means the container is stopped inside the test, never mocked.

#### Task 5: mail 7.23.0 (`-verification-mail`, `-verification-mail-run`)
`ForeignConnectorProvider` over the real `camunda-connect-core` (ported in Task 3).

Ported tests (Mailpit):
- `sendMailConnectorDeliversMail`: exactly one mail, subject `Order 42`, to `ada@example.org`.
- `pollMailConnectorReturnsMails`.
- `deleteMailConnectorRemovesMail`.
- `sendWithInvalidRecipientFailsWithConnectorError`.

New:
- `mailpitDownFailsServiceTaskWithIncident`: an incident of type `failedJob`, with retries 0 and a message containing `Connection refused`.
- `pollMissingFolderFailsWithForeignConnectorException`: the cause chain holds `org.camunda.connect.ConnectorException`, and the message names the folder.
- `MailStarterVerificationTest`.
- `MailRunVerificationTest`.

#### Task 6: bpm-data and mockito 7.24.2 (`-verification-data`)
Ported:
- `guardListenerRejectsMissingVariable`.
- `processVariableFactoryReadsAndWrites`.
- `registeredDelegateMockIsCalled`.
- `fluentJavaDelegateMockSetsVariables`.
- `mockedDelegateInRealProcessOnEmbeddedEngine`.

New:
- `guardListenerRejectsWrongType`: the foreign exception's message names the expected and the actual type.
- `unmetMockVerificationFailsTheTest`: verifying a mocked delegate that was never invoked throws Mockito's `WantedButNotInvoked`, and the exception propagates.

#### Task 7: custom-batch 1.20.1 (`-verification-batch`), new
- **Step 0 (design):**
  - From `javap` on the custom-batch jars, list the engine types it extends or calls: `BatchJobHandler`, `AbstractBatchJobHandler`, `JobHandler`, `JobDeclaration`, `BatchJobConfiguration`, `Command`, and the command-executor path.
  - Add the interfaces to `bridge-callbacks.txt` and the abstract classes to `bridge-handwritten.txt`; re-run `generate.sh`.
  - `AbstractBatchJobHandler`'s logic delegates to Operaton's `AbstractBatchJobHandler` through an inner Operaton subclass that forwards each abstract method to the foreign object.
  - The foreign handler is adapted into Operaton's `getBatchHandlers()` and `getJobHandlers()` maps in `preInit`, keyed by its `getType()`.
- **Engine** (every test): real H2 engine, history level `full`, `defaultNumberOfRetries=1`, job executor with 3 threads. Completion is awaited with Awaitility (timeout 60 s, poll 100 ms) until no job is left, seed and monitor jobs included; never `Thread.sleep`. Handled items are collected in a `ConcurrentLinkedQueue`.
- **Tests:**
  - `handlerRegisteredInOperatonMapsBeforeEngineBuild`: both maps hold the type.
  - `customBatchRunsToCompletionUnderJobExecutor`: 10 items, `batchJobsPerSeed=3`, `invocationsPerBatchJob=1`.
    - The queue has size 10, and its set equals the input.
    - The seed job ran 4 times.
    - The batch, its seed job and its monitor job are gone.
    - The historic batch's end time is non-null and not before its start time.
  - `itemListLargerThanBatchSize`: 2 items, `batchJobsPerSeed=5`; both handled once.
  - `emptyItemListFailsLoudly`: building the batch throws, or the batch ends at once with no jobs. Step 0 decides which, from the upstream code; the test asserts exactly that.
  - `failingItemCreatesIncidentAndOtherJobsComplete`: the handler throws for the item with id 5.
    - Exactly one incident, on that item's job; the other 9 items are handled once.
    - After `setJobRetries(jobId, 1)` and a fixed handler, item 5 is handled exactly once more.
  - `handlerExceptionRollsBackItsWrites`: a handler that writes a variable and then throws leaves no variable.
  - `deletingBatchRemovesItsJobs`: `managementService.deleteBatch(id, true)` while jobs exist leaves no batch job.
  - `suspendedBatchRunsNoJobUntilActivated`.
  - `batchSurvivesEngineRestart`: the first engine has `jobExecutorActivate=false`. It runs on an H2 file in `@TempDir` with `DB_CLOSE_ON_EXIT=FALSE`, creates the batch, and closes.
    - The second engine, on the same file with the job executor on, has the handler in both maps again.
    - The batch completes; the queue across both engines has size 10.

#### Task 8: bpmn-driven-testing 1.6.0 (`-verification-driven-testing`), new
- **Step 0:** list the `camunda-bpm-junit5` and `camunda-bpm-assert` members that the generated code calls; check them against `camunda-bridge-plugin-test`'s `PortedTypesMatchCamundaApiTest`.
- **Module:** the module runs `bpmn-driven-testing-maven-plugin:1.6.0`, goal `generator` in phase `generate-test-sources`, on a fixture `order.bpmn`: one path through a user task, one through an error boundary event. Test sources compile against `camunda-bridge-plugin-test` and the released `camunda-bpm-assert:7.24.0`, with the foreign engine excluded.
- **Tests:**
  - `generatedHappyPathTestCasePasses`.
  - `wrongPathAssertionFailsWithAssertMessage`: a test that asserts the error path's end event against the happy-path run gets `AssertionError` with bpm-assert's message. It is caught and asserted, so it is an assertion failure, never a compile error.
  - `ForeignEngineAbsentTest`.
  - A malformed fixture (`broken.bpmn`, in a separate execution with `failOnError` at its default) fails the build. Step 0 records that the default is fail-loudly; if it is not, the execution sets it.

#### Task 9: process-test-coverage 3.0.1 (`-verification-coverage`)
- **Step 0:** the member list for the coverage engine configurations, as CIB seven Task 10 Step 0 (the artifactIds come from Task 1 Step 1b).
- **Ported:**
  - `junit5CoverageReportCountsNodes`: 4 flow nodes, 3 walked, coverage exactly `0.75`.
  - `junit4RuleReportsCoverage`.
  - `springTestListenerReportsCoverage`.
  - `coverageOfFailedTestStillReported`.
- **New:**
  - `noNodeWalkedIsZero`: `0.0`.
  - `allNodesWalkedIsOne`: `1.0`.
  - `callActivityCountedInParentAndChild`: the exact values come from the fixture's node counts.
  - The starter test.

#### Task 10: keycloak 7.24.0 (`-verification-keycloak`, `-keycloak-run`, `-keycloak-all`, `-keycloak-jwt`)
Same Keycloak realm fixture as the template.

Ported:
- `userQueryById`: first name `"Ada"`.
- `groupsOfUser`: `["operators"]`.
- `listPageAndOrderByLastName`.
- `adminGroupGrantsAuthorization`: group `camunda-admin`.

New:
- `unknownUserIsNull`.
- `wrongClientSecretFailsFirstQuery`: `org.camunda.bpm.engine.impl.identity.IdentityProviderException`, as the foreign type.
- `keycloakDownFailsQueryWithIdentityProviderException`: the container is stopped, then the query throws the foreign `IdentityProviderException` in the caller's thread.
- `-run`, `-all` and `-jwt` each get their verification test, or an expected-failure test that names the Spring Boot 4 / Spring Security 7 failure.

### Task 11: Claim check and keeping the list true

- `plugins/camunda-bridge/verified-extensions.txt`, in the template's format, with one line per artifact of Global Constraints.
- `ReadmeClaimMatchesVerificationTest`, ported. It keeps the README list, this file, the POM version properties and the `*VerificationTest` classes equal.
- `.claude/skills/scout-extensions/SKILL.md`, next to the CIB seven step (lines 21–26): a Camunda step. It compares the Camunda Community Hub repositories with a Camunda 7 release in 2025 or later against `verified-extensions.txt`, and proposes any that is missing.
- Commit `test(camunda-bridge): claim check`.

### Task 12: Documentation, example, release readiness, captured matrix

- [ ] **Step 1: README**, as CIB seven Task 13:
  - When to use.
  - Installation: the dependency swap, with the exact `<exclusions>` per listed artifact.
  - Usage.
  - Configuration: `camunda.bpm.*` vs `operaton.bpm.*`, `camunda-admin` vs `operaton-admin`.
  - Compatibility:
    - the claim, the list and the check date, and both version ranges;
    - the not-supported table, with every `except` line and its expected-failure test, the `-8` artifacts, and "REST clients need no bridge";
    - the type coverage table.
  - Example.
  - Development: regenerating, the scan, the transitive-version note (the standalone libraries are pinned to 7.24.0; versions the extensions declare themselves), the port record (Camunda tag and commit; the runtime ported from `plugins/cibseven-bridge`).
  - Internal API.
  - The disclaimer.
  - A pointer to `plugins/custom-batch`, the native Operaton port.
- [ ] **Step 2: Example.** `example/` is a Spring Boot app that uses camunda-bpm-mail through the bridge, with a `compose.yaml` for Mailpit. `ExampleApplicationTest` checks that one order process sends exactly one mail, subject `Order 42`, to `ada@example.org`.
- [ ] **Step 3: Static checks:**
  - `python3 tools/generate-catalog.py` → 0.
  - `bash .github/scripts/check-structure.sh plugins/camunda-bridge` → 0.
  - `grep -rnE "assume|@Disabled|@EnabledIf|@DisabledIf|disabledWithoutDocker" plugins/camunda-bridge/*/src/test` prints nothing.
  - `grep -rn "withFixedExposedPort\|setPortBindings" plugins/camunda-bridge` prints nothing.
- [ ] **Step 4: Captured matrix, with the report check.**
  - Check the Docker disk with `colima ssh -- df -h /var/lib/docker`, and prune per STORAGE.md first.
  - Then, in the background, one minor after another, for `m` in 2.0, 2.1, 2.2 with `v` from `compatibility/operaton-$m/pom.xml`: `bash -c './mvnw -B -ntp -pl tools/bridge-generator -am install && ./mvnw -B -pl plugins/camunda-bridge -am -amd verify -Doperaton.version=$v 2>&1 | tee <scratch>/cmb-matrix-$m.log; PS=("${PIPESTATUS[@]}"); exit ${PS[0]}'` → exit 0.
  - A short script parses every `target/surefire-reports/TEST-*.xml` under `plugins/camunda-bridge` and checks:
    - every module has `tests > 0`, with `failures = errors = skipped = 0`;
    - every `*VerificationTest`, `ForeignEngineAbsentTest`, `VerificationWiringTest`, `NoForeignPackageClashTest` and `EngineVersionCanaryTest` is present;
    - the canary logged `$v`;
    - the ported test counts are at least the template's baseline counts minus the recorded exclusions.
  - The per-minor table (tests, failures, errors, skipped) goes into the PR. This step is re-run after any review fix that touches code.
- [ ] **Step 5: Release dry run.** Do as `release-extension.yml` does, deploying to a local staging directory: `bash -c './mvnw -B -ntp -pl tools/bridge-generator -am install && ./mvnw -B -Prelease -f plugins/camunda-bridge/pom.xml deploy -DaltDeploymentRepository=local::file://<scratch>/cmb-staging 2>&1 | tee <scratch>/cmb-release.log; PS=("${PIPESTATUS[@]}"); exit ${PS[0]}'` → 0. The staging directory holds no `bridge-generator` and no parent `1-SNAPSHOT` artifact, and the release profile's pomchecker step passed (its log line is in the release log).
- [ ] **Step 6:** Commit `docs(camunda-bridge): README, example and catalog entry`.

### Task 13: Review gates and merge

- [ ] `test-engineer` agent on the branch diff, with no scoping prompt; fix what it finds.
- [ ] `review-code` on the branch; fix what it finds. Then re-run Task 12 Step 4 if any fix touched code.
- [ ] PR to `main`, with `Closes #<n>`. The body carries:
  - the per-minor table;
  - the API diff report;
  - the red anchors;
  - the `except` lines with their expected-failure tests;
  - the bpm-data choice;
  - the transitive-version note;
  - the attribution list.
  CI must select only `plugins/camunda-bridge`, plus every `plugins/*-bridge` if the generator changed. Merge once `build-result` is green; never bypass checks.

## Execution notes

- Budget mode Parallel. Order:
  - T1 → T2 → T3 → T4 → T5.
  - Then **T6 ∥ T7 ∥ T8 ∥ T10**, which touch disjoint modules and hand-written types.
  - Then T9 (needs T8's test-module checks and the starter) → T11 → T12 → T13.
- Shared files across parallel workers: `bridge-handwritten.txt`, `bridge-callbacks.txt` and the aggregator POM's module and property lists. Each worker appends only its own lines; the orchestrator merges, then re-runs `generate.sh` and the scan command once.
- Each worker runs only its own `-Dtest=<Class>` in its own module, under `bash -c`. The orchestrator runs Task 3 Step 5, Task 12 Step 4 and Task 12 Step 5, and keeps the logs.
