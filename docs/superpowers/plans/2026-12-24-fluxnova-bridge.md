# Fluxnova bridge Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A `plugins/fluxnova-bridge` extension that lets a named list of released FINOS Fluxnova extensions run unchanged on Operaton 2.0–2.2, built on the camunda-bridge's generator and runtime.

**Architecture:** Fluxnova 3.1.1 is a fork of Camunda 7.24.0 (verified by class-set, member-list and schema-log diffing; `docs/superpowers/sdd/.../fluxnova-research/report.md` §1) with a mechanical rename (`org.camunda.bpm.**` → `org.finos.fluxnova.bpm.**`, `Camunda*` → `Fluxnova*`, §2), a `javax` → `jakarta` switch for servlet/transaction/EL, and one added feature surface (the Configuration API, §5, absent in 3.0.0). Because the fork base is Camunda 7.24.0, not CIB seven 2.2.0, the **port template is `plugins/camunda-bridge`**, not `plugins/cibseven-bridge` (Ruling: fewer renames to undo, no CIB-seven-only members to strip, and the `javax`/`jakarta` gap is the same whichever Camunda-lineage bridge is the source — porting from `camunda-bridge` means doing that conversion exactly once). `tools/bridge-generator` is expected to need no change beyond passing `--foreign-prefix org.finos.fluxnova` and the exceptions list (§2 "kept Camunda names"); its callback/handwritten lists are copied from `camunda-bridge` and pruned to what Fluxnova's own, much smaller, verified-extension surface touches. Foreign standalone libraries (`fluxnova-bpmn-model`, `fluxnova-commons-*`, `fluxnova-connect-core`, `fluxnova-spin-*`) stay on the classpath as released.

**Tech Stack:** as `camunda-bridge`: Java 17, Maven (repo parent POM), Operaton 2.x engine (provided), the bridge generator (ASM, JavaPoet), JUnit 5, AssertJ, Mockito, Awaitility, H2, Spring Boot 4.2 (`parent/pom.xml:57`). Fluxnova's own libraries pull Spring Framework 7.0.7 / Boot 4.0.5 — binary-compatible with the repo's Boot 4.2 line (both Boot 4 generations; verified family tests prove it, not assumed).

**Spec:** `docs/superpowers/specs/2026-12-23-platform-bridges-design.md`. **Research:** the Fluxnova facts cited throughout (fork base, renames, artifact inventory, binary compatibility, shaded content) are from the research report copied at
`/private/tmp/claude-501/s/017350631282/scratchpad/fluxnova-research/report.md` (re-verify any cited fact still holds before relying on it; the report is a point-in-time scan, not a live source). **Template:** `docs/superpowers/plans/2026-12-24-camunda-bridge.md` and `plugins/camunda-bridge/` (once merged to `main`; if this plan starts before that merge, rebase this worktree onto `main` first — never port from an unmerged branch). "As Camunda Task N" means: do what that task's text and its code do, with the renames of Task 3 Step 2; every decision that differs is stated here.

## Terms

- **Rename table:** the substitutions of Task 3 Step 2, from the research report §2.
- **`generatedSourcesAreUpToDate`:** as the Camunda bridge's `GeneratedSourcesTest`.
- **`COMPAT-4`, `TEST-2`, `COMPAT-8`:** requirement IDs of `docs/conventions/extension-guidelines.md`, same meaning as the Camunda plan.
- **Verified family:** one upstream repository/artifact group; each released artifact gets a line in `verified-extensions.txt`, either verified by a named test or `except <artifact> <reason>`.
- **Expected-failure test:** for an artifact that cannot run on the bridge, a passing test that asserts the exact failure. Evidence behind an `except` line; does not count as verification.

## PRs

PRs: 1. The Fluxnova bridge: `plugins/fluxnova-bridge/**`, its module line in `plugins/pom.xml`, `.github/dependabot.yml`, the root `NOTICE` and the `scout-extensions` step. It builds only `plugins/fluxnova-bridge`, unless the generator changes (then every `plugins/*-bridge` builds, and the PR says so).

## Close-out

- The "Extension request" issue for `fluxnova-bridge` is created in Task 1; the PR body says `Closes #<n>`.
- Adversarial tests in three rounds, each with a **red anchor**: a deliberate mutation, run, reverted, failing output pasted into the PR.
  - Round 1, boundary contract (Tasks 2–4): every ported core/connect/spring/starter/test-module test; `PortedTypesMatchFluxnovaApi`, both directions. Red anchors: `NotImplemented.of` returning null fails `NotImplementedTest`; skipping the swap for `org.finos.fluxnova.bpm` delegates fails `fluxnovaTypedDelegateIsSwapped`; deleting one bridge member fails `PortedTypesMatchFluxnovaApiTest`, naming it; a `javax.transaction`/`javax.servlet` import surviving the port fails `NoJavaxServletOrTransactionReferenceTest` (new, §"javax→jakarta", below).
  - Round 2, failure paths (Tasks 5–6): each family's failure tests, named in its task. Red anchor: a verification test first compiled against the bridge with its members still throwing `NotImplemented`, fails on its assertion or the named `UnsupportedOperationException`, not `NoClassDefFoundError`.
  - Round 3, environment (Tasks 3, 8): `TwoEnginesTest`; `TypedValuesTest.dateRoundTripUnderNonUtcDefaultZone`; the matrix on every minor with `EngineVersionCanaryTest`; the Configuration API surface test (`ConfigurationServiceIsExposedOrExcepted`, Task 3 Step 6). Red anchor: running the canary with a wrong expected version fails. This bridge has no batch-style verified family (unlike `camunda-bridge`'s custom-batch), so there is **no engine-restart red anchor** in this plan — plan review confirmed the omission is correct, not an oversight, given no task here drives a job executor across a restart; Task 6's `junit5ExtensionStartsAndStopsEmbeddedEngine` still starts and stops an embedded engine within one JUnit5-extension lifecycle (see Task 6 Step 0's note on the known Operaton job-executor race), but never across a restart of the same engine instance.
- Closed only when all of these hold:
  - the Task 8 matrix is green on 2.0, 2.1 and 2.2 by the report check (Task 8 Step 4), re-run after the last review fix;
  - `review-code` has run with its findings fixed;
  - the PR is merged with `build-result` green.

## Global Constraints

- Folder `plugins/fluxnova-bridge`; groupId `io.github.kthoms.operaton.plugin.fluxnova-bridge`; aggregator artifactId `fluxnova-bridge-plugin-parent`; wiring package `io.github.kthoms.operaton.plugin.fluxnovabridge`. Version `0.1.0-SNAPSHOT`, never changed by this work.
- **Modules** (folders carry the artifactIds), all created in Task 1:
  - Published: `fluxnova-bridge-plugin`, `fluxnova-bridge-plugin-connect`, `fluxnova-bridge-plugin-spring`, `fluxnova-bridge-plugin-spring-boot-starter`, `fluxnova-bridge-plugin-test`.
  - Test-only, deploy skipped: `fluxnova-bridge-plugin-verification` (wiring canary, version canary, split-package check, generator input, claim check), `-verification-mcp`, `-verification-testing`.
  - `example` (artifactId `fluxnova-bridge-plugin-example`, deploy skipped).
  - Fewer verification modules than the Camunda bridge: Fluxnova has two verified families only (§"Verified families" below), not six.
- Foreign version mirrored: **Fluxnova 3.1.1** (`fluxnova.version`), tag `v3.1.1` of `github.com/finos/fluxnova-bpm-platform`, Apache-2.0 (user decision: "3.1.1 (Recommended)"). Generation baseline on the Operaton side: **2.0.0**. Declared minors `[2.0, 2.1, 2.2]` at the patch versions `compatibility/operaton-*/pom.xml` pins. A minor that cannot be made green is removed in this PR (`COMPAT-4`).
- **Verified families, the named list** (research report §3a; versions re-checked on Maven Central at Task 1 Step 1):
  - **AI plugins**: `org.finos.fluxnova.bpm:fluxnova-engine-plugins-ai-mcp-server:2.0.0`, `fluxnova-engine-plugins-ai-mcp-start-event:2.0.0` (depends on the server; built against `fluxnova-engine:3.0.0` provided — binary-compatible with 3.1.1 per §5, re-verified in Task 5).
  - **Testing family**: `org.finos.fluxnova.bpm.test:fluxnova-bpm-testing:2.0.0`, `-mockito:2.0.0`, `-process-coverage:2.0.0`, `-regression:2.0.0`. `fluxnova-bpm-testing`'s transitive webapp/rest/Spring Boot starters are excluded from the bridge's test dependency (§3a: "must be excluded/replaced") — the verification module depends on the artifact with those transitives excluded, same shape as the Camunda bridge's `camunda-bpm-mail-core-jakarta` decision.
  - **`fluxnova-bpm-junit5`, `fluxnova-bpm-assert`**: part of the bridged API itself (ported into `fluxnova-bridge-plugin-test`, like `camunda-bpm-junit5`/`-assert` in the Camunda bridge), not a separate verified-family task.
- **Named exceptions (claim reads "all Fluxnova extensions except these", per spec "Decided by the user")**:
  - `fluxnova-backward-compatibility-plugin:1.0.0` — **except**, reason: "uses the Fluxnova-only `ProcessEngineConfigurationImpl.getScriptPreprocessors/setScriptPreprocessors/setEnableScriptPreprocessing` hook and `ScriptPreprocessorRequest`, absent from Operaton; its purpose (rewriting Camunda-package script references to Fluxnova ones) does not apply when the engine already is Operaton" (Ruling: implementing a new engine SPI hook that neither the spec nor Operaton has is out of this plan's scope — a genuinely larger, separately-scoped change if ever wanted; the spec's own escape hatch for "a listed extension that cannot be bridged" covers this exactly). Expected-failure test in Task 5 Step 0 proves the named hook is absent, not merely "didn't try".
  - `fluxnova-dmn-junit5:3.1.1` — **except**, reason: "requires `fluxnova-engine-dmn`'s API to be bridged; out of this bridge's scope (the Camunda bridge likewise does not bridge `camunda-engine-dmn`)".
  - `fluxnova-engine-plugin-connect`, `fluxnova-engine-plugin-spin` — **except**, reason: "platform-internal plugins wiring Fluxnova's own Connect/Spin; Operaton has its own Connect/Spin plugins and bridging these needs the Connect/Spin APIs bridged too, which this plan does not do (the generic `ForeignConnectorProvider` adapter already in the template covers the connector surface the AI plugins and testing family need)".
  - `fluxnova-bpm-testing:1.0.1` / old id `bpm-testing:1.0.0` — **except**, reason: "targets `fluxnova-engine:2.0.1` (the 2.x/Spring 6 line), a different platform generation than the 3.1.1 this bridge mirrors (§3b)".
  - `fluxnova-bpm-coverage-collection-plugin`, `-archetype`, `-bom`, `-parent`, `fluxnova-bpm-archunit`, `fluxnova-test-utils-testcontainers`: **not listed at all** (Maven plugin / build template / BOM / build-time utility, not an engine extension — research §3a "no").
- **`javax` → `jakarta`.** Fluxnova's engine jar uses `jakarta.servlet/transaction/el`; Camunda 7.24 (and the ported `camunda-bridge` runtime) uses `javax.servlet/transaction`. Every hand-written type ported from `camunda-bridge` that references `javax.servlet.*`, `javax.transaction.*` or `javax.el.*` is rewritten to the `jakarta` equivalent during the port (Task 3 Step 2.5); `javax.script/sql/naming/management/xml` stay `javax` (JDK classes, unaffected). A grep-backed test (`NoJavaxServletOrTransactionReferenceTest`) fails if any such reference survives in `org/finos/fluxnova/**`.
- **Configuration API (Fluxnova-only, added 3.0.0→3.1.x, absent from Camunda 7.24 and from `camunda-bridge`'s generated/handwritten lists).** `ConfigurationService(+Impl)`, `engine.configuration.Configuration`, `ConfigurationEntity/Manager`, 5 `*ConfigurationCmd` classes, and `ProcessEngine.getConfigurationService()`. None of the verified families (research §5: "none of the 8 extension jars... references" the only two 3.0.0→3.1.1 breaking changes, and none of them touches the Configuration API either, confirmed by `foreign-references.txt` in Task 2) reference it. Task 3 Step 6 decides, from `foreign-references.txt`: if genuinely unreferenced by every verified family, the whole API throws `NotImplemented` (documented in the README's type-coverage table as "present on Fluxnova, not backed: no listed extension uses it"); if referenced, it is hand-written (adapted onto nothing — Operaton has no counterpart — so every method throws `NotImplemented` regardless, and the type still needs to exist for `everyFluxnovaMemberExists` to pass on `ProcessEngine`).
- Facade types live in the foreign packages inside the bridge jars, under the convention exception already recorded for `*-bridge` plugins.
- A foreign member the bridge cannot back throws `UnsupportedOperationException("not implemented in the Fluxnova bridge: <SimpleType>#<method>")`, built only by `NotImplemented.of(Class<?>, String)`.
- No swallowing `catch`. Exceptions cross the boundary only through `Exceptions`.
- Any Operaton `impl` type may be used (whitelisted for `*-bridge` plugins, `docs/conventions/internal-api.md:87`). Each one listed per package in the README's `## Internal API`.
- **Banned on every non-verification module** (Enforcer `bannedDependencies`): `org.finos.fluxnova.bpm:fluxnova-engine*`, `org.finos.fluxnova.bpm:fluxnova-bpm-junit5`, `org.finos.fluxnova.bpm:fluxnova-bpm-assert*`, `org.finos.fluxnova.bpm.springboot:*` (or whatever the exact starter groupId is — confirmed from the released POM in Task 1), `org.finos.fluxnova.bpm.dmn:*`. Verification modules may depend on `fluxnova-bpm-assert` and the two verified-family artifact groups; they exclude the engine artifacts from every released extension, each with `ForeignEngineAbsentTest`.
- **Headers, by file kind:**
  - A file in a foreign package (`org/finos/fluxnova/**`), generated or hand-written, starts with:
    `// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.`
    `// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.`
  - A generated file adds `// GENERATED by tools/bridge-generator from fluxnova-engine 3.1.1 against operaton-engine 2.0.0 — do not edit.`
  - A hand-written foreign-package file carried over from `camunda-bridge`'s own source keeps `and Camunda Services GmbH` in its copyright line, plus `// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0` (the two-hop provenance: Camunda → camunda-bridge → fluxnova-bridge). Task 3 Step 3 decides this per file.
  - Files in `io.github.kthoms.operaton.plugin.fluxnovabridge.**` are this repository's own code and keep their `SPDX-License-Identifier: Apache-2.0` header.
- **NOTICE, extension**, shape of `plugins/camunda-bridge/NOTICE`:
  1. product line, Copyright 2026 the Operaton Extensions contributors, Apache-2.0;
  2. trademark disclaimer;
  3. the port entry: FINOS Fluxnova, tag `v3.1.1`, Apache-2.0, files = the `org.finos.fluxnova.*` declarations, API signatures only;
  4. the upstream NOTICE of tag `v3.1.1`, verbatim, between separator lines;
  5. the provenance note "hand-written runtime ported from plugins/camunda-bridge of this repository, itself ported from Camunda 7.24.0", plus whichever files kept direct Camunda attribution;
  6. "Third-party libraries used as released (not copied)", each with its POM license.
- **NOTICE, root:** a "Third-party code" entry for FINOS Fluxnova, "Used in: plugins/fluxnova-bridge".
- **Trademark disclaimer** (README and NOTICE): "Not affiliated with, endorsed or sponsored by FINOS or the Fluxnova project. Fluxnova is a project of the Fintech Open Source Foundation (FINOS), named only to describe compatibility." Title in `extension.yml`: "Bridge for Fluxnova extensions".
- **Dependabot:** in both `main` and `release` maven entries, ignore the mirrored and verified groups: `org.finos.fluxnova.bpm:*`, `org.finos.fluxnova.bpm.*:*`, `org.finos.fluxnova.commons:*`, `org.finos.fluxnova.connect:*`, `org.finos.fluxnova.spin:*`. The comment says why (same reasoning as the Camunda bridge entry: a foreign-version bump must be a deliberate regenerate-and-reverify, never unattended).
- **Claim text** (spec + user decision "Named list, same as Camunda"): README `## Compatibility` says "Verified with the listed Fluxnova extensions", followed by the list with versions and the check date. Each `except` artifact is named with its reason, per Global Constraints above. "All Fluxnova extensions" is never claimed.
- **Exit capture:** every captured command runs under `bash -c '…'`, so `PS=("${PIPESTATUS[@]}")` and `${PS[0]}` work (zsh). Logs go to the session scratch directory.

## Review Focus

1. **Split packages.** No jar on the bridge's runtime classpath other than the bridge's own may hold a class under `org/finos/fluxnova/bpm/engine/`, `org/finos/fluxnova/bpm/spring/boot/`, `org/finos/fluxnova/bpm/engine/test/junit5/`. The foreign standalone libraries legally own `org/finos/fluxnova/bpm/model/`, `org/finos/fluxnova/connect/`, `org/finos/fluxnova/spin/`, `org/finos/fluxnova/commons/`. → Task 1 `NoForeignPackageClashTest`.
2. **`javax` survivors.** Any `javax.servlet`/`javax.transaction`/`javax.el` reference carried over unchanged from `camunda-bridge` silently breaks on Fluxnova's `jakarta`-based engine at runtime, not at compile time, if the bridge's own code still compiles against the JDK's `javax.*` by accident (classpath shadowing). → Task 3 `NoJavaxServletOrTransactionReferenceTest`, and a real Spring Boot starter context-load test (not just a grep) since this is exactly the kind of failure a grep alone can miss (a reflective lookup, a string-based class name).
3. **The Configuration API's existence vs its being used.** A verified family's test must not accidentally depend on `getConfigurationService()` returning something real — if Task 3 Step 6 decides to leave it fully `NotImplemented`, every verified-family test must prove it never calls it (rather than happening not to, by luck of the test's path). → Task 3 Step 6, Task 5/6 acceptance tests.
4. **`fluxnova-bpm-testing`'s excluded transitives.** The verification module's exact `<exclusions>` must match what the README tells a real user to exclude — a mismatch here means the claim doesn't match what was actually tested. → Task 6, README cross-check in Task 7's `ReadmeClaimMatchesVerificationTest`.
5. **Exception reasons are falsifiable, not assertions.** Each `except` line's reason must be backed by an expected-failure test (the backward-compatibility plugin) or a one-line grep/test proving the claimed gap genuinely exists in Operaton (the DMN/connect/spin exclusions), or a Maven Central check for the superseded-generation claim (`fluxnova-bpm-testing:1.0.1`) — never asserted from the research report alone without a check run against the actual, current `tools/bridge-generator` output or the released POM. → Task 5 Step 0 (backward-compatibility-plugin); Task 7 Steps 0a–0c (dmn-junit5, connect/spin, testing:1.0.1 — plan review finding: the original draft promised this here but never implemented it for three of the four exceptions).
6. **Every adapted SPI is actually exercised (spec requirement).** The spec requires, for Fluxnova specifically, "a reference extension written in this repository against each platform's API (an engine plugin, a parse listener, a delegate, listeners, a connector provider, a data format) so every adapted SPI is exercised" (`docs/superpowers/specs/2026-12-23-platform-bridges-design.md`). Engine plugin and parse listener are exercised by Task 5's AI-plugins family; delegate by Task 3 Step 5's `fluxnovaTypedDelegateIsSwapped`. Listeners, connector provider and data format had no test anywhere in the original draft (plan review BLOCK, zero-context reader) — fixed by Task 8 Step 2's expanded example/reference coverage.

---

### Task 1: Scaffold every module, issue, Dependabot, NOTICE, canaries

**Files:**
- `plugins/fluxnova-bridge/**`, via `tools/new-extension.sh plugin fluxnova-bridge`, plus every module of Global Constraints with a minimal valid POM; the module line goes in `plugins/pom.xml`, never the root POM.
- `origin.yml`:
  ```
  repo: finos/fluxnova-bpm-platform
  license: Apache-2.0
  track: tags
  ported: v3.1.1
  reviewed: v3.1.1
  archived: false
  ```
- `NOTICE`, root `NOTICE`, `.github/dependabot.yml`.
- Tests in `fluxnova-bridge-plugin-verification/src/test/java/io/github/kthoms/operaton/plugin/fluxnovabridge/verification/`: `VerificationWiringTest`, `NoForeignPackageClashTest`, `EngineVersionCanaryTest`.

- [ ] **Step 1 (baseline):** confirm `plugins/camunda-bridge` is on `main` (`git log main -- plugins/camunda-bridge | head -1`); if not, stop and tell the user — this plan ports from it. For each minor `m` with `v` from `compatibility/operaton-$m/pom.xml`, run `bash -c './mvnw -B -ntp -pl tools/bridge-generator -am install && ./mvnw -B -pl plugins/camunda-bridge -am -amd verify -Doperaton.version=$v 2>&1 | tee <scratch>/flx-baseline-$m.log; PS=("${PIPESTATUS[@]}"); exit ${PS[0]}'` → exit 0. Record the template's per-module test counts.
- [ ] **Step 1b (family inventory):** re-check on Maven Central (`maven-metadata.xml`) that every version named in Global Constraints is still the newest release; update the plan's version pins if not, and note the change in the PR body. Confirm `fluxnova-bpm-testing`'s exact transitive starter artifacts to exclude by reading its released POM.
- [ ] **Step 1c (engine license check — plan review finding, license-reviewer).** The research report's Apache-2.0 citation (§3a) only verifies the *extension* artifacts' license chain, never `fluxnova-engine`/`fluxnova-bpm-platform` itself — the artifact whose API this whole bridge mirrors. Before Task 2 scans or generates anything: fetch `fluxnova-engine:3.1.1`'s POM (and its parent chain) from Maven Central, or the `LICENSE` file at tag `v3.1.1` of `github.com/finos/fluxnova-bpm-platform`, and confirm Apache-2.0. Record the exact source checked (POM `<licenses>` block or `LICENSE` file path + line) in the PR notes. Not Apache-2.0, or unreadable → stop and tell the user; this changes the whole plan's premise.
- [ ] **Step 2:** Create the issue: `gh issue create -R kthoms/operaton-extensions --title "[Extension request]: fluxnova-bridge" --label "extension request"`, body linking the spec and listing the two verified families plus the four named exceptions. Record `#<n>`.
- [ ] **Step 3:** Scaffold, as Camunda Task 1 Step 3:
  - aggregator properties `fluxnova.version=3.1.1` and one per verified artifact version;
  - the Enforcer rule;
  - Surefire default includes;
  - `NoForeignEngineOnClasspathTest` in each published module;
  - the `generator-input` `dependency:copy` execution in `fluxnova-bridge-plugin-verification/pom.xml`: copies `fluxnova-engine:3.1.1`, the standalone libraries (`fluxnova-bpmn-model`, `fluxnova-commons-*`, `fluxnova-connect-core`, `fluxnova-spin-*`), `fluxnova-bpm-junit5:3.1.1`, `fluxnova-bpm-assert:3.1.1`, and `operaton-engine:2.0.0` / `operaton-commons-typed-values:2.0.0`.
  Each foreign library's POM license is checked to be Apache-2.0 and noted for the NOTICE. Write both NOTICEs, `origin.yml` and the Dependabot lines, per Global Constraints.
- [ ] **Step 4: Write the failing tests:**
  - `VerificationWiringTest.verificationClassesRun`.
  - `NoForeignPackageClashTest` as Camunda Task 1 Step 4, with the Fluxnova packages (Review Focus 1).
  - `EngineVersionCanaryTest.engineIsTheRequestedVersion`.
  Run `bash -c './mvnw -B -pl plugins/fluxnova-bridge/fluxnova-bridge-plugin-verification -am verify'` → FAIL first, then PASS.
- [ ] **Step 5:** `bash .github/scripts/check-structure.sh plugins/fluxnova-bridge` → 0. `bash .github/scripts/changed-extensions.sh origin/main HEAD` → `["plugins/fluxnova-bridge"]`.
- [ ] **Step 6:** Commit `chore(fluxnova-bridge): scaffold the extension`.

### Task 2: Scan and generate the Fluxnova 3.1.1 engine API

**Files:** `plugins/fluxnova-bridge/{generate.sh,bridge-callbacks.txt,bridge-handwritten.txt,bridge-header.txt,foreign-references.txt,bridge-ignored-references.txt}`, generated metadata files, `fluxnova-bridge-plugin/src/main/generated/**`.

- [ ] **Step 1: Fetch the scan inputs.** A `scan-input` `dependency:copy` execution copies the released jars of both verified families at the versions of Global Constraints.
- [ ] **Step 2: Scan.** `bash -c 'python3 tools/bridge-generator/scan/scan.py --prefix org/finos/fluxnova --foreign <generator-input jars> <scan-input jars> > plugins/fluxnova-bridge/foreign-references.txt'`. No `--exclude-prefix` is needed the way Camunda excluded `org.camunda.bpm.extension`/`org.camunda.community`: Fluxnova's own verified families live outside `org/finos/fluxnova` entirely (their own `org.finos.fluxnova.plugins`/`.bpm.test` groupIds, not under the engine's package root), so check whether the scan needs an equivalent exclude once the actual package names are seen; if so, add it and say so in the PR.
- [ ] **Step 3:** Copy and adapt the generation inputs from `plugins/camunda-bridge`:
  - `generate.sh`: Fluxnova jar names, `--foreign-prefix org.finos.fluxnova` (bare root — `NameMap` does a plain prefix-substring replace, and the real package root is `org/finos/fluxnova/bpm/engine/**`; same bare-root pattern as camunda-bridge's own `--foreign-prefix org.camunda`, not `.bpm` — Task 2's implementation found this plan text wrong and used the correct bare prefix, confirmed by its reviewer against `NameMap.java`), `--foreign-label Fluxnova`, `--core-package io.github.kthoms.operaton.plugin.fluxnovabridge.core`, excludes with the prefix renamed.
  - `bridge-callbacks.txt`, `bridge-header.txt`: copied from `camunda-bridge`, unchanged in shape.
  - `bridge-handwritten.txt`: the Camunda list, pruned to what `foreign-references.txt` actually shows the two verified families touching (Fluxnova's verified surface is much smaller than Camunda's six families — expect this list to shrink, not grow). Add the Configuration API types per Global Constraints' "Configuration API" decision once Step 6 of Task 3 is reached (this list is edited again there, not only here).
- [ ] **Step 4:** Run `plugins/fluxnova-bridge/generate.sh`; it exits 0. Any generator failure caused by a Fluxnova-specific shape (the Configuration API's new abstract types, the renamed-but-kept `CamundaFormRef` exceptions from research §2) is fixed in `tools/bridge-generator` with a red-first test in its test suite; if so, the PR also builds every other `plugins/*-bridge` and their tests must stay green.
- [ ] **Step 5:** Commit `feat(fluxnova-bridge): scan the listed extensions and generate the Fluxnova 3.1.1 engine API`.

### Task 3: Port the runtime, its modules and every test

**Files:** every hand-written source and test file of `plugins/camunda-bridge/camunda-bridge-plugin{,-connect,-spring,-spring-boot-starter,-test}`, ported into the matching `fluxnova-bridge-plugin*` module. Excluded: files serving only Camunda families that have no Fluxnova counterpart (mail, custom-batch, bpmn-driven-testing, process-test-coverage-specific types, keycloak), and the generated tree.

- [ ] **Step 1:** List every test method of the template's published modules: `grep -rhoE 'void [a-zA-Z0-9_]+\(' plugins/camunda-bridge/camunda-bridge-plugin*/src/test | sort > <scratch>/template-tests.txt`. Write the exclusions, each with its reason (Camunda-family-only type), into the PR notes.
- [ ] **Step 2: Copy, then rename.** Copy the files, then rename in this order:
  1. `org.camunda.bpm` → `org.finos.fluxnova.bpm`, `org.camunda.connect` → `org.finos.fluxnova.connect`, `org.camunda.spin` → `org.finos.fluxnova.spin`, `org.camunda.commons` → `org.finos.fluxnova.commons`, and path segments with them; every `Camunda*` type name → `Fluxnova*`, **except** the kept-name list from research §2 ("Exceptions: names that kept 'Camunda'": `CamundaFormRef`/`CamundaFormRefImpl`, `CamundaFormDefinitionEntity`, the MyBatis/liquibase/xsd resource names, and the member names listed there) — these stay `Camunda`-spelled in the Fluxnova tree exactly as upstream Fluxnova itself keeps them;
  2. `camundabridge` → `fluxnovabridge`, `camunda-bridge` → `fluxnova-bridge`, `CamundaBridge` → `FluxnovaBridge`, `camunda-engine` → `fluxnova-engine`, `camunda-bpm-junit5` → `fluxnova-bpm-junit5`;
  3. In `org/finos/fluxnova/**` files only, the first two header lines are replaced per Global Constraints.
  Files in `io.github.kthoms.operaton.plugin.fluxnovabridge.**` keep their SPDX header.
- [ ] **Step 2.5: `javax` → `jakarta`.** Grep every copied file for `javax.servlet`, `javax.transaction`, `javax.el` imports; replace with the `jakarta` equivalent. Write `NoJavaxServletOrTransactionReferenceTest` (Review Focus 2): scans the compiled `org/finos/fluxnova/**` classes' constant pools for `Ljavax/servlet`, `Ljavax/transaction`, `Ljavax/el` descriptors — red until every reference is converted.
- [ ] **Step 3: Attribution check.** Diff each hand-written `org/finos/fluxnova/**` file against the Camunda 7.24.0 source of the same type (`gh api` from `camunda/camunda-bpm-platform` at tag `7.24.0`, or the already-local `camunda-bridge` copy, whichever differs less from the ported file). A file whose body came from `camunda-bridge` unchanged keeps the Camunda attribution (Global Constraints). Record the list in the extension NOTICE.
- [ ] **Step 4: Write the failing test** `PortedTypesMatchFluxnovaApiTest`, structured like Camunda's `PortedTypesMatchCamundaApiTest` (one class for the core module's types, one for `org.finos.fluxnova.bpm.engine.test.**`):
  - `everyFluxnovaMemberExists`: every public and protected Fluxnova member is on the bridge type with the same erased signature.
  - `noMemberFluxnovaLacks`: no public or protected bridge member is absent from the Fluxnova type.
- [ ] **Step 5: Add the round 1 tests:**
  - `fluxnovaTypedDelegateIsSwapped`: a `camunda:class` delegate implementing `org.finos.fluxnova.bpm.engine.delegate.JavaDelegate` sets `done=true`.
  - `TypedValuesTest.dateRoundTripUnderNonUtcDefaultZone`.
  Then run every test class of the five modules and of `fluxnova-bridge-plugin-verification`: `bash -c './mvnw -B -pl plugins/fluxnova-bridge/fluxnova-bridge-plugin,plugins/fluxnova-bridge/fluxnova-bridge-plugin-connect,plugins/fluxnova-bridge/fluxnova-bridge-plugin-spring,plugins/fluxnova-bridge/fluxnova-bridge-plugin-spring-boot-starter,plugins/fluxnova-bridge/fluxnova-bridge-plugin-test,plugins/fluxnova-bridge/fluxnova-bridge-plugin-verification -am verify 2>&1 | tee <scratch>/flx-port.log; PS=("${PIPESTATUS[@]}"); exit ${PS[0]}'` → FAIL.
- [ ] **Step 6: Make it compile and pass, and settle the Configuration API.** Remove Camunda-family-only members the rename pulled in with no Fluxnova counterpart. Check `foreign-references.txt` (Task 2) for any reference to `ConfigurationService`, `Configuration`, `*ConfigurationCmd`: none of the two verified families is expected to reference it (research §5). If confirmed unreferenced, add the Configuration API types to `bridge-handwritten.txt`, generate them with every method as `NotImplemented` (Global Constraints), and write `ConfigurationServiceIsExposedOrExcepted`: `ProcessEngine.getConfigurationService()` returns a non-null facade whose every method throws `NotImplemented`. If a reference is found, stop and tell the user — that changes this task's scope (a genuinely new adapter, not a one-line addition). Write the **API diff report** into the PR notes: each member removed, added or changed vs Camunda 7.24, and the Configuration API decision.
- [ ] **Step 7:** Re-run Step 5's command → PASS.
  - Every name in `template-tests.txt`, minus the exclusions, has a same-named method in the Fluxnova tree.
  - `generatedSourcesAreUpToDate` passes.
  - `grep -rL "Ported from https://github.com/finos/fluxnova-bpm-platform" plugins/fluxnova-bridge/*/src/main/{java,generated}/org/finos/fluxnova` prints nothing.
  - `NoJavaxServletOrTransactionReferenceTest` passes.
  - Run the round 1 red anchors (Close-out) and paste their output.
- [ ] **Step 8:** Commit `feat(fluxnova-bridge): port the runtime, connect, spring, starter and test modules`.

### Task 4: The bridge's Spring Boot starter on its own

- [ ] **Step 1:** Ported `AutoConfigurationTest` and `StarterTest` (Spring Boot 4.2, `ApplicationContextRunner`), plus:
  - `pluginFromListAndBeanRunsOncePerEngine`;
  - `foreignTypedServiceBeansAreExposed`: an `org.finos.fluxnova.bpm.engine.RuntimeService` bean exists and starts a process;
  - a real context-load assertion that nothing on the classpath needs `javax.servlet`/`javax.transaction` at runtime (Review Focus 2 — not just the compile-time grep from Task 3).
  Run `bash -c './mvnw -B -pl plugins/fluxnova-bridge/fluxnova-bridge-plugin-spring-boot-starter -am test'` → PASS.
- [ ] **Step 2:** Commit `test(fluxnova-bridge): starter registers the bridge and exposes Fluxnova-typed beans` (if Step 1 changed anything).

### Task 5: AI plugins family (`-verification-mcp`)

- [ ] **Step 0 (design + exception evidence):**
  - From `javap` on `fluxnova-engine-plugins-ai-mcp-server:2.0.0` and `-ai-mcp-start-event:2.0.0`, confirm the exact engine API surface used: `RuntimeService.createProcessInstanceByKey`, `RepositoryService.getBpmnModelInstance`, model API `StartEvent`/`ExtensionElements`/`DomElement`, impl API `ProcessEngineConfigurationImpl.get/setCustomPostBPMNParseListeners`, `ActivityImpl`, `ProcessDefinitionEntity`, `util.xml.Element/Namespace` (research §3a). Add any missing ones to `bridge-callbacks.txt`/`bridge-handwritten.txt`; re-run `generate.sh`.
  - Write the `fluxnova-backward-compatibility-plugin` expected-failure test here too (it belongs with the AI-plugins family only in the sense that both are `fluxnova-engine-plugins-*`; keep it a clearly separate test class): `BackwardCompatibilityPluginRequiresScriptPreprocessingTest` — load the plugin's classes with reflection, assert `ProcessEngineConfigurationImpl` (the bridge's facade) has no `getScriptPreprocessors`/`setScriptPreprocessors`/`setEnableScriptPreprocessing` methods (confirms the exception's reason is real, not assumed), and that attempting to register the plugin via the bridge's normal plugin-list path throws `NotImplemented` naming those methods, not a silent no-op.
- [ ] **Tests** (`fluxnova-bridge-plugin-verification-mcp`), against the **released** `fluxnova-engine-plugins-ai-mcp-server:2.0.0` and `-ai-mcp-start-event:2.0.0`, foreign engine excluded:
  - `mcpServerPluginStartsAndRegisters`: the plugin's `preInit`/`postInit` run once per engine build (as `VerificationWiringTest`'s pattern), the MCP server bean/tool registry is non-null.
  - `mcpStartEventExtractsToolDefinitionFromExtensionElements`: a fixture process with the plugin's BPMN extension-element namespace on a start event; the extractor reads it via `DomElement` and the parse listener registers a start-event tool. Confirms Operaton's parser does not reject the unrecognized `http://fluxnova.finos.org/schema/1.0/ai/mcp` extension-element namespace (the research report's open item — this test is the verification, not a separate manual check).
  - `startEventTriggerStartsProcessInstance`: invoking the registered tool starts exactly one process instance via `RuntimeService.createProcessInstanceByKey`, and the started instance's process-definition key matches the fixture.
  - `MCPStarterVerificationTest`: the Spring Boot auto-configuration (webmvc) exposes the MCP endpoint, off when the extension's enabling property is off.
- [ ] **Step 1–4:** as the Camunda plan's shared family shape (acceptance test first, fails on the real artifact, fill handwritten members, passes).
- [ ] **Step 5:** Commit `feat(fluxnova-bridge): verified with fluxnova-engine-plugins-ai-mcp-server/-start-event 2.0.0`.

### Task 6: Testing family (`-verification-testing`)

- [ ] **Step 0:** From `javap -p` on `fluxnova-bpm-testing:2.0.0`, `-mockito:2.0.0`, `-process-coverage:2.0.0` (research §3a: 249 classes / 714 distinct engine refs in `-mockito` alone — the largest surface of this bridge), list every engine type referenced and check each against `foreign-references.txt`. Confirm the exact transitive artifacts to exclude from the verification module's dependency (the webapp/rest/Spring Boot starters `fluxnova-bpm-testing` pulls in per its released POM — read it, don't guess from the research report). **Note (plan review, test-engineer):** `junit5ExtensionStartsAndStopsEmbeddedEngine` below starts and stops an embedded `ProcessEngine` the same way `camunda-bridge`'s `camunda-bridge-plugin-verification-batch`'s `BatchVerificationTest.batchSurvivesEngineRestart` (`plugins/camunda-bridge/camunda-bridge-plugin-verification-batch/src/test/java/.../BatchVerificationTest.java:356-386`) does — that test exists because of a known Operaton race: `ProcessEngineImpl`'s constructor auto-starts the job executor before the `processEngine` field is assigned. Follow its same workaround (start the job executor explicitly after the engine object is fully built, never rely on the configuration's own auto-start) even though this task's test stays within one engine lifecycle and never restarts it (no batch family here — see the Close-out's Round 3 note on why there is no restart red anchor in this plan).
- [ ] **Tests**, against the released artifacts, foreign engine and the excluded transitives removed:
  - `junit5ExtensionStartsAndStopsEmbeddedEngine`.
  - `mockedDelegateInRealProcessOnEmbeddedEngine` (as the Camunda bridge's bpm-data/mockito family test).
  - `registeredDelegateMockIsCalled`; `unmetMockVerificationFailsTheTest` (Mockito's `WantedButNotInvoked` propagates through the bridge's exception translation).
  - `processCoverageReportCountsNodes`: a small fixture process, N flow nodes, M walked, coverage computed exactly.
  - `FluxnovaBpmTestingRegressionAggregateLoadsAllThree`: the 1-class aggregate jar (`fluxnova-bpm-testing-regression`) pulls in testing + mockito + process-coverage with no classpath conflict.
- [ ] **Step 1–4:** as the shared family shape.
- [ ] **Step 5:** Commit `feat(fluxnova-bridge): verified with fluxnova-bpm-testing family 2.0.0`.

### Task 7: Claim check and keeping the list true

**Plan review finding (plugin-engineer, zero-context — both REQUEST_CHANGES):** the original draft's Review Focus item 5 promised a falsifying check for every `except` line here, but only the backward-compatibility-plugin got one (Task 5 Step 0); the other three were left as unverified prose. Steps 0a–0c below close that gap.

- [ ] **Step 0a (dmn-junit5 exception):** grep `fluxnova-dmn-junit5:3.1.1`'s released POM/manifest for a dependency on `fluxnova-engine-dmn`; confirm the bridge's `bridge-handwritten.txt`/generated tree has no DMN engine API bridged. Write `DmnJunit5RequiresUnbridgedDmnEngineTest`: load `fluxnova-dmn-junit5`'s extension class via reflection and assert it fails (classloading or a thrown error) for the documented reason, not a silent pass.
- [ ] **Step 0b (connect/spin exceptions):** grep `fluxnova-engine-plugin-connect`/`-spin`'s released POM for their actual `ProcessEnginePlugin` implementation classes; write `ConnectAndSpinPluginsRequireTheirOwnSpiTest`: load each plugin class via reflection and assert registering it through the bridge's plugin-list path throws `NotImplemented` (or a classloading failure) naming the missing Connect/Spin SPI — not merely "we chose not to bridge this", a genuine check that the gap exists.
- [ ] **Step 0c (`fluxnova-bpm-testing:1.0.1` exception):** fetch `fluxnova-bpm-testing:1.0.1`'s POM from Maven Central; grep its `<dependency>` block for `fluxnova-engine` and confirm the version is `2.0.1` (the 2.x/Spring 6 line), not `3.1.1`. Record the exact POM coordinate and line checked in the PR notes — this is the falsifying evidence Review Focus 5 requires; a research-report citation alone is not enough (plan review finding, zero-context reader).
- `plugins/fluxnova-bridge/verified-extensions.txt`, template's format, one line per artifact of Global Constraints, `except` lines for the four named exceptions with their reasons.
- `ReadmeClaimMatchesVerificationTest`, ported: keeps the README list, this file, the POM version properties and the `*VerificationTest` classes equal.
- `.claude/skills/scout-extensions/SKILL.md`: a Fluxnova step next to the Camunda one, comparing `finos/fluxnova-plugins` and `finos/fluxnova-bpm-platform`'s test-library releases against `verified-extensions.txt`, proposing any new release.
- [ ] Commit `test(fluxnova-bridge): claim check, with falsifying evidence for every exception`.

### Task 8: Documentation, example, release readiness, captured matrix

- [ ] **Step 1: README**, as Camunda Task 12 Step 1: when to use; the dependency swap with exact `<exclusions>`; usage; configuration (`fluxnova.bpm.*` vs `operaton.bpm.*`); compatibility (the claim, the list and check date, both version ranges, the not-supported table with all four exceptions and their evidence, the type coverage table including the Configuration API's status); example; development (regenerating, the scan, the two-hop port record: Fluxnova tag → this repo via `camunda-bridge`); internal API; the disclaimer.
- [ ] **Step 2: Example + reference-extension coverage (spec requirement — plan review BLOCK, zero-context reader).** The spec requires, for Fluxnova specifically: "a reference extension written in this repository against each platform's API (an engine plugin, a parse listener, a delegate, listeners, a connector provider, a data format) so every adapted SPI is exercised" (`docs/superpowers/specs/2026-12-23-platform-bridges-design.md`). `example/` is a Spring Boot app using the AI MCP start-event plugin through the bridge (engine plugin + parse listener, already proven by Task 5), with a fixture BPMN process that additionally wires:
  - a Fluxnova-typed `JavaDelegate` service task (delegate — reuses the type Task 3 Step 5's `fluxnovaTypedDelegateIsSwapped` already proved works, not reimplemented here);
  - an `ExecutionListener` and a `TaskListener` on the same process, each recording one invocation (listeners — new, no test anywhere else in this plan);
  - a Connector registered and invoked through the bridge's `org.finos.fluxnova.bpm.connect.Connectors` facade from a Connector service task (connector provider — new; independent of the excepted `fluxnova-engine-plugin-connect`, which is about Fluxnova's own Connect *plugin*, not the generic Connect SPI the bridge itself adapts);
  - a Spin-style `json` `DataFormat` registered through the bridge, used to serialize and read back a typed process variable (data format — new; independent of the excepted `fluxnova-engine-plugin-spin` for the same reason).
  `ExampleApplicationTest` starts the fixture process through the registered MCP tool and asserts: the process completes, the delegate ran, both listeners fired exactly once, the connector call returned, and the data format round-tripped the variable unchanged. Add an **SPI-coverage table** to the README mapping each of the spec's six SPI kinds to the task/test that exercises it (engine plugin → Task 5; parse listener → Task 5; delegate → Task 3 Step 5; listeners, connector provider, data format → this step).
- [ ] **Step 3: Static checks:**
  - `python3 tools/generate-catalog.py` → 0.
  - `bash .github/scripts/check-structure.sh plugins/fluxnova-bridge` → 0.
  - `grep -rnE "assume|@Disabled|@EnabledIf|@DisabledIf|disabledWithoutDocker" plugins/fluxnova-bridge/*/src/test` prints nothing.
- [ ] **Step 4: Captured matrix, with the report check.** Check Docker disk usage first (STORAGE.md), prune if needed. Then, one minor after another, for `m` in 2.0, 2.1, 2.2 with `v` from `compatibility/operaton-$m/pom.xml`: `bash -c './mvnw -B -ntp -pl tools/bridge-generator -am install && ./mvnw -B -pl plugins/fluxnova-bridge -am -amd verify -Doperaton.version=$v 2>&1 | tee <scratch>/flx-matrix-$m.log; PS=("${PIPESTATUS[@]}"); exit ${PS[0]}'` → exit 0. Parse every `target/surefire-reports/TEST-*.xml` under `plugins/fluxnova-bridge`: every module `tests > 0`, `failures = errors = skipped = 0`; every `*VerificationTest`, `ForeignEngineAbsentTest`, `VerificationWiringTest`, `NoForeignPackageClashTest`, `EngineVersionCanaryTest`, `NoJavaxServletOrTransactionReferenceTest` present; canary logs `$v`. The per-minor table goes into the PR. Re-run after any review fix that touches code.
- [ ] **Step 5: Release dry run.** `bash -c './mvnw -B -ntp -pl tools/bridge-generator -am install && ./mvnw -B -Prelease -f plugins/fluxnova-bridge/pom.xml deploy -DaltDeploymentRepository=local::file://<scratch>/flx-staging 2>&1 | tee <scratch>/flx-release.log; PS=("${PIPESTATUS[@]}"); exit ${PS[0]}'` → 0; pomchecker passed.
- [ ] **Step 6:** Commit `docs(fluxnova-bridge): README, example and catalog entry`.

### Task 9: Review gates and merge

- [ ] `test-engineer` agent on the branch diff, with no scoping prompt; fix what it finds.
- [ ] `review-code` on the branch; fix what it finds. Re-run Task 8 Step 4 if any fix touched code.
- [ ] PR to `main`, with `Closes #<n>`. Body carries: the per-minor table; the API diff report; the red anchors; the four `except` lines with their evidence; the transitive-exclusion list for `fluxnova-bpm-testing`; the attribution list (two-hop: Fluxnova → Camunda).
  CI must select only `plugins/fluxnova-bridge`, plus every `plugins/*-bridge` if the generator changed. Merge once `build-result` is green; never bypass checks.

## Execution notes

- Budget mode Parallel. Order: T1 → T2 → T3 → T4 → T5 ∥ T6 (disjoint modules) → T7 → T8 → T9.
- Shared files across parallel workers (T5/T6): `bridge-handwritten.txt`, `bridge-callbacks.txt`, the aggregator POM's module/property lists. Each worker appends only its own lines; the orchestrator merges, re-runs `generate.sh` and the scan command once.
- Each worker runs only its own `-Dtest=<Class>` in its own module, under `bash -c`. The orchestrator runs Task 3 Step 5, Task 8 Step 4 and Step 5, and keeps the logs.
