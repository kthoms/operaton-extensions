# Bridge for Camunda 7 extensions

Lets a named list of released Camunda 7 Community Hub extensions run unchanged on Operaton 2.x: the bridge jars
contain the Camunda engine API (`org.camunda.bpm.engine.**`), implemented over Operaton, and a process engine plugin
that runs the foreign plugins and delegates. Built on the generator and runtime of the
[CIB seven bridge](../cibseven-bridge/README.md).

> **Incubating** (scaffold): the modules, the build, the version canary and the split-package check exist; the engine API,
> the plugin and the verified extensions follow. No artifact is released (`0.1.0-SNAPSHOT`).

Not affiliated with, endorsed or sponsored by Camunda Services GmbH. Camunda is a trademark of Camunda Services GmbH,
named only to describe compatibility.

## When to use

When a process application depends on a Camunda 7 Community Hub extension that has no Operaton counterpart, and you
want to run the extension's released jar as it is, not a fork. Where an Operaton extension of this repository covers
the need, use that one instead.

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

| Artifact | Purpose |
|---|---|
| `camunda-bridge-plugin` | the Camunda engine API over Operaton, the engine plugin |
| `camunda-bridge-plugin-spring-boot-starter` | Spring Boot auto-configuration |
| `camunda-bridge-plugin-connect` | Camunda connectors in Operaton's connector registry |
| `camunda-bridge-plugin-spring` | Camunda's Spring classes |
| `camunda-bridge-plugin-test` | `ProcessEngineExtension` (JUnit 5) and `Mocks` for the Camunda test extensions |

## Usage

Not available yet: the runtime is ported from the CIB seven bridge in the next steps of the implementation plan.

## Configuration

None yet.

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
- `org.camunda.community:bpmn-driven-testing-impl:1.6.0` (`DrivenTestingVerificationTest`)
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
  Operaton engine (2.22), otherwise the engine does not start (`Scala module 2.22.1 requires Jackson Databind version >= 2.22.0 ... Found ... 2.15.2`; pinned by `JacksonGenerationTest`).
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

- except org.camunda.bpm.extension:camunda-bpm-mail-core-jakarta: superseded by camunda-bpm-mail-core: both hold the same 37 classes in the same packages (org.camunda.bpm.extension.mail.**) and use the Jakarta Mail API, so the two cannot share a class path; its last release is 7.19.2, camunda-bpm-mail-core is the current line (7.23.0)
- except org.camunda.bpm.extension:camunda-platform-7-keycloak-jwt: KeycloakJwtAuthenticationFilter and KeycloakJwtAuthenticationProvider extend Camunda webapp and REST classes (camunda-webapp-jakarta, camunda-engine-rest-jakarta) that the bridge does not mirror: NoClassDefFoundError (KeycloakJwtExpectedFailureTest)
- except org.camunda.community.batch:camunda-platform-7-custom-batch-spring: FailsafeCustomBatchJobHandler is broken in the extension itself: its TransactionProxyFactoryBean with proxyTargetClass=true over a lambda yields a proxy that is no BiConsumer (ClassCastException, which the extension catches; the default handleRuntimeException ignores it, so every item is dropped silently and the batch completes); the ClassCastException is the same on Spring 6.2.12 and 7.0, only CustomBatchBuilderSupplier works (BatchSpringExpectedFailureTest)

### Outside the claim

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

[`example/`](example/): a skeleton Spring Boot application with the starter; the scenario with the verified extensions
replaces it.

## Development

```bash
cd plugins/camunda-bridge   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

Modules: the published modules above; the test-only `camunda-bridge-plugin-verification*` modules (deploy skipped, the
foreign engine allowed on purpose: wiring canary, engine version canary, split-package check, generator input, and
one module per verified extension family); `example`.

Sources and attribution: the Camunda API declarations are generated from Camunda 7.24.0 by `tools/bridge-generator`
(API signatures only); the hand-written runtime is ported from `plugins/cibseven-bridge`. See [NOTICE](NOTICE),
[origin.yml](origin.yml) and the root NOTICE.
