# Extension guidelines

The authoritative, step-by-step specification for building an extension (a plugin, a connector or
a client) in this repository. It is written so that a person or an AI coding agent
with no prior context can implement an extension from an issue alone, and so that a reviewer can
check the result requirement by requirement.

- **Every requirement has a stable ID** (`STRUCT-3`, `TEST-2`, ...). Cite the ID in commits, PR
  descriptions and review findings. The review skill
  [`/review-extension`](../../.claude/skills/review-extension/SKILL.md) walks every ID of this
  document and reports one row per ID.
- This document consolidates the other [conventions](README.md); it does not replace them. When
  this document and [repository-design.md](repository-design.md) disagree, repository-design.md
  wins, and the disagreement is a bug in this document: fix it first, then the code
  ([change the convention first](README.md#rule-for-changing-conventions)).
- Requests for new extensions arrive as an issue created with the form
  [`new-extension.yml`](../../.github/ISSUE_TEMPLATE/new-extension.yml); its acceptance criteria
  point at the [Definition of Done](#definition-of-done) below.

## How to read the requirement tables

| Column | Meaning |
|---|---|
| ID | Stable identifier, `<AREA>-<n>`. IDs are never renumbered or reused; a removed requirement keeps its number as "withdrawn". |
| Sev | `B` blocking: a violation stops the merge. `N` non-blocking: a violation is a finding the author fixes or justifies in the README's `## Development` section. |
| Applies | `A` every extension; `J` Java extensions (plugin, connector and the client `java-rest`); `P` plugin; `C` connector; `K` client. `java-rest` is both `J` and `K`, a library that calls the engine over HTTP: `CLI-12` and `CLI-13` replace `TEST-1` and `TEST-4`; `CLI-1`, `CLI-2` and `TEST-15` do not apply; its example is a plain Java program with a `compose.yaml` (of `EX-2` the coordinates and Failsafe, of `EX-3` the `demo/demo` user apply). |
| Verify | `tool:` a command that fails when the rule is broken (CI or local); `review:` a person or agent reads the code and cites `file:line`. |

Inside a table cell, `\|` stands for a literal `|` (in a `grep -E` pattern it is the alternation
operator; type it as `|` in the shell).

Keywords: MUST (Sev `B`) and SHOULD (Sev `N`) as in RFC 2119. Wherever a rule says "the extension
root", it means `<kinds>/<name>/` (`plugins/<name>/`, `connectors/<name>/`, `clients/<language>/`).
`<kind>` is `plugin` or `connector` (`client` for `java-rest`); `<kinds>` is `plugins`, `connectors` or `clients`; `<name>` is
the extension's kebab-case name; `<pkg>` is `<name>` without dashes.

## The domain invariant (read first)

> Every extension declares the Operaton minor versions it supports, and its build verifies each one
> (one check per minor, `x.y.0` included, at that minor's latest patch); a version that is not
> verified is never claimed.

This repository ships libraries that run inside other teams' production engines. A wrong
compatibility claim costs users a broken engine after an upgrade (a `NoSuchMethodError`, a changed
default, a skipped listener). Operaton 1.x is out of scope; only Operaton 2.x minors are declared
(REST API clients: 1.0 and newer, `SCOPE-4`).
The requirements `COMPAT-1` to `COMPAT-8` and `TEST-1` to `TEST-3` implement the invariant.

## Procedure: from issue to merged PR

Do the steps in this order. Each step names the requirement IDs it satisfies. All commands run from
the repository's root unless a `cd` is shown. Use a feature branch from `origin/main` (`PR-1`).

| # | Step | Command or action | IDs |
|---|---|---|---|
| 1 | Read the issue; extract kind, name, purpose, target system, operations, configuration, minors, sources | the issue created with `new-extension.yml` | SCOPE-1..8 |
| 2 | Check that it does not exist | catalog in [README.md](../../README.md#extension-catalog), [backlog](../backlog.md), `ls plugins connectors clients`, open issues, Operaton core (`connect/`, `engine-plugins/`, `spring-boot-starter/` in operaton/operaton) | SCOPE-2 |
| 3 | Decide and record the source and license of everything you will reuse | `gh api repos/<owner>/<repo> -q .license.spdx_id` | LIC-1..8 |
| 4 | Create the branch | worktree skill, or `git worktree add --no-track -b feature/<kind>-<name> ../operaton-extensions-worktrees/feature-<kind>-<name> origin/main` | PR-1 |
| 5 | Scaffold | `tools/new-extension.sh <plugin\|connector> <name> "<Title>"`; for a client see [Clients](#clients-k) | STRUCT-1..4, STRUCT-7, NAME-1..8 |
| 6 | Fill the manifest `extension.yml` | [Manifest](#manifest-man); then `python3 .github/scripts/ext.py manifest-check <kinds>/<name>` | MAN-1..11 |
| 7 | Implement in the artifact module, starting from the scaffold's `<Name>Plugin`; map its settings in the scaffolded starter `<name>-<kind>-spring-boot-starter` (`<Name>Properties`, `<Name>AutoConfiguration` and its `ApplicationContextRunner` test). A plugin exempt from `STRUCT-7` deletes the starter module, its `<module>` and its manifest coordinate, points `example/pom.xml` at the artifact, and states why in the README's `## Development` | [Code](#code-code), [Errors](#errors-err), [Configuration](#configuration-cfg), [Security](#security-sec) | CODE-*, ERR-*, CFG-*, SEC-*, STRUCT-7 |
| 8 | Test on the embedded engine and against the real external system | [Tests](#tests-test) | TEST-* |
| 9 | Verify every declared minor | [Compatibility](#compatibility-compat), loop in the [Definition of Done](#definition-of-done) | COMPAT-* |
| 10 | Write the example, then render the process model | [Example](#example-ex); `tools/render-bpmn.sh <kinds>/<name>` | EX-* |
| 11 | Write the documentation | [Documentation](#documentation-doc) | DOC-* |
| 12 | Regenerate the catalog, remove the backlog entry | `python3 tools/generate-catalog.py` | CAT-* |
| 13 | Run the Definition of Done checklist | [Definition of Done](#definition-of-done) | DOD-* |
| 14 | Run `review-code` and fix what it finds; then the fresh-context loop of `PR-7` (`/review-extension --branch`, fix, repeat); open the PR to `main` with the template's evidence filled in | [Pull request](#pull-request-pr) | PR-* |

Releasing is not part of this procedure: only a maintainer starts a release
([versioning-and-release.md](versioning-and-release.md)). Never tag, never edit a version, never
edit `CHANGELOG.md`.

---

## Scope and kind decision (SCOPE)

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| SCOPE-1 | B | A | One extension per pull request. The one exception is a class sweep: the same defect, or the same newly stated requirement, brought in line at every sibling extension in one change (CLAUDE.md "Fix the class", for example a sweep of `CFG-9`). A sweep may change several extensions when the maintainer approves it on record, and the PR body quotes the approval verbatim with the question it answered. Such a PR brings each extension in line in a commit of its own, so it can be reviewed one extension at a time (later review fixes may span several). It uses the kind as its title scope (`PR-2`), and it touches no shared build file. Shared build files (`parent/`, `compatibility/`, root POM, workflows) are not touched by an extension PR; a change to them is its own PR. | review: `git diff --name-only origin/main...HEAD` shows one extension folder plus the files listed in `PR-4` |
| SCOPE-2 | B | A | The extension does not duplicate an existing one: the catalog, the backlog, `ls plugins connectors clients`, open issues and Operaton core were checked, and the PR body says what was found. An existing equivalent means: extend it (a change to that extension) or stop and report it. | review: PR body, README catalog |
| SCOPE-3 | B | A | The kind is chosen by this table; a borderline choice is stated as a best guess in the PR body and the README `## Development`. | review |
| SCOPE-4 | B | A | Only Operaton 2.x is targeted: no matrix entries, claims or code paths for 1.x. The one exception is a REST API client (`clients/<language>-rest`), which may declare 1.0 and 1.1 ([compatibility.md](compatibility.md#scope)); the pins of these two minors exist for them alone. | tool: `ext.py manifest-check` |
| SCOPE-5 | B | J | The extension depends on Operaton, its own third-party libraries and the parent POM, never on another extension of this repository. Shared code is copied, not shared. | review: POMs; `grep -rn "io.github.kthoms.operaton" <kinds>/<name> --include=pom.xml` lists only the extension's own groupId and the parent |
| SCOPE-6 | N | A | Ambiguities in the issue are resolved as best guesses, recorded in the README `## Development` ("Design notes and best-guess decisions") and in the PR body. Do not stop to ask unless the issue lacks what the manifest requires. | review |
| SCOPE-7 | B | K | The eight client languages (`js`, `python`, `go`, `rust`, `dotnet`, `bash`, `php`, `ruby`) all exist under `clients/`. A REST API client is one of `java-rest`, `js-rest`, `python-rest`, `rust-rest` and `dotnet-rest`. A request for a client that exists is a change to that client, not a run of `tools/new-extension.sh`. A request for another language first changes the conventions and the tooling that enumerate the languages (`module-structure.md`, `clients.md`, `tools/new-extension.sh`, `.github/scripts/check-structure.sh`, `.github/scripts/client-build.sh`, `.github/scripts/ext.py` `BUILDS`/`CLIENT_BUILDS`, `.github/workflows/build.yml`, `.github/dependabot.yml`, the release workflows) in a separate, earlier PR and is proposed to the maintainer before any code is written. | review: `ls clients` |
| SCOPE-8 | B | A | The implementation covers every operation or feature the issue lists, or the PR body names each one that is not covered with the reason. No stubs for the rest (`ERR-4`). | review: issue checklist vs diff |

### Kind decision

| Kind | Choose it when | Lives in | Language |
|---|---|---|---|
| plugin | The extension changes or observes the engine itself: a `ProcessEnginePlugin` that registers parse listeners, execution or task listeners, history or job handlers, engine configuration hooks, or exposes engine data. No process step "calls" it. | `plugins/<name>/` | Java 17 |
| connector | A process step talks to an external system: an Operaton Connect connector id, a `JavaDelegate`, or an external task worker that integrates a third-party system (messaging, HTTP APIs, mail, storage, SaaS, databases). | `connectors/<name>/` | Java 17 |
| client | An external task client for a language other than Java, talking to the engine's REST API (fetch-and-lock). | `clients/<language>/` | JS/TS, Python, Go, Rust, C#, Bash, PHP, Ruby |
| client | A REST API client: the whole REST API, generated from Operaton's OpenAPI document. | `clients/<language>-rest/` | Java, JS/TS, C#, Python, Rust |

An extension that needs both an engine hook and an external system is a connector unless its main
purpose is engine behaviour.

---

## Naming and coordinates (NAME)

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| NAME-1 | B | A | `<name>` is lower-case kebab-case starting with a letter (`^[a-z][a-z0-9]*(-[a-z0-9]+)*$`), equal to the folder name and to the manifest `id`. Clients: the folder is the language, with the suffix `-rest` for a REST API client. | tool: `tools/new-extension.sh` refuses other names; `ext.py manifest-check` |
| NAME-2 | B | J | groupId of every module of the extension: `io.github.kthoms.operaton.<kind>.<name>` (`io.github.kthoms.operaton.connector.kafka`). | tool: `check-structure.sh` (aggregator), `ext.py manifest-check` (coordinates) |
| NAME-3 | B | J | artifactIds: aggregator `<name>-<kind>-parent`; artifact `<name>-<kind>`; starter `<name>-<kind>-spring-boot-starter` (`STRUCT-7`); further published modules `<name>-<kind>-<suffix>` (for example `typed-variables-plugin-test`), each with a manifest coordinate; example `<name>-<kind>-example`. Module folder = artifactId; the example folder is `example`. | tool: `check-structure.sh`, `ext.py manifest-check` (the coordinate and module sets must match); review for the example |
| NAME-4 | B | J | Java package: `io.github.kthoms.operaton.<kind>.<pkg>` (dashes removed: `history-kafka` gives `historykafka`). Sub-packages are free ([module-structure.md](module-structure.md#naming)); `internal` marks non-API types; the example uses `<pkg>.example`. | tool: `check-structure.sh` (package folder exists); review |
| NAME-5 | B | J | Configuration property prefix: `operaton.extensions.<kind>.<name>.` (`operaton.extensions.connector.kafka.`). | review: grep the prefix in the starter |
| NAME-6 | B | K | Client project and package names are fixed per language: `js` npm `@kthoms/operaton-external-task-client`; `python` PyPI `operaton-external-task-client`; `go` module `github.com/kthoms/operaton-extensions/clients/go`; `rust` crates.io `operaton-external-task-client`; `dotnet` NuGet `Kthoms.Operaton.ExternalTaskClient` (namespace `Kthoms.Operaton.ExternalTaskClient`, solution `Kthoms.Operaton.ExternalTaskClient.sln`); `php` Packagist `kthoms/operaton-external-task-client` (namespace `Kthoms\Operaton\ExternalTaskClient`).  `bash` no registry: the file `operaton-etc.sh` of the tag `clients/bash/v<version>`; `ruby` RubyGems `operaton-external-task-client` (module `Operaton::ExternalTaskClient`, gemspec `operaton-external-task-client.gemspec`). REST API clients: `java-rest` Maven `io.github.kthoms.operaton.client.java-rest:java-rest-client` (`NAME-2` to `NAME-4` with `<kind>` = `client`), `js-rest` npm `@kthoms/operaton-rest-client`, `python-rest` PyPI `operaton-rest-client`, `rust-rest` crates.io `operaton-rest-client`, `dotnet-rest` NuGet `Kthoms.Operaton.RestClient`. | tool: `check-structure.sh` (Go module path), `ext.py manifest-check` (coordinate types); review |
| NAME-7 | N | J | POM `<name>` is `Operaton <Title>`; POM `<description>` is the manifest `shortDescription` (one short sentence starting with a verb: "Publishes process events to Kafka"). The aggregator and the artifact module carry the same description. | review |
| NAME-8 | N | J | The starter's classes live in the sub-package `spring` (the established choice of 55 of 60 starters; the others use `autoconfigure`). | review |

---

## Structure (STRUCT)

### Worked skeleton: Java extension (plugin or connector)

Create it with `tools/new-extension.sh` (`STRUCT-1`); the resulting tree is:

```
<kinds>/<name>/
  extension.yml                          manifest (MAN-*)
  pom.xml                                aggregator: groupId io.github.kthoms.operaton.<kind>.<name>,
                                         artifactId <name>-<kind>-parent, version 0.1.0-SNAPSHOT
  README.md                              seven required sections (DOC-*)
  mvnw, mvnw.cmd, .mvn/wrapper/maven-wrapper.properties    copy of the root wrapper (STRUCT-3)
  NOTICE, origin.yml                     only for ported code (LIC-4, LIC-5)
  docs/                                  optional further documentation (DOC-9)
  <name>-<kind>/                         the released artifact
    pom.xml
    src/main/java/io/github/kthoms/operaton/<kind>/<pkg>/        public API, package-info.java
    src/main/java/io/github/kthoms/operaton/<kind>/<pkg>/internal/   non-API types
    src/main/resources/                  e.g. META-INF/services/... (connectors, CODE-7)
    src/test/java/io/github/kthoms/operaton/<kind>/<pkg>/        *Test (Surefire), *IT (Failsafe)
    src/test/resources/                  operaton.cfg.xml, logback-test.xml, processes/*.bpmn
  <name>-<kind>-spring-boot-starter/     STRUCT-7: every connector, plugins with a plugin class
    pom.xml
    src/main/java/.../<pkg>/spring/      auto-configuration and @ConfigurationProperties
    src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports
    src/test/java/...                    ApplicationContextRunner test, engine IT
  example/                               runnable Spring Boot application (EX-*)
    pom.xml, compose.yaml, README.md
    src/main/java/.../<pkg>/example/<Name>Application.java
    src/main/resources/application.yaml, bpmn/<process>.bpmn, bpmn/<process>.png
    src/test/java/.../<pkg>/example/*IT.java
```

`CHANGELOG.md` does not exist in a new extension: the release generates it (`STRUCT-2`).

### Worked skeleton: client

`tools/new-extension.sh client <language>` writes only `extension.yml`, `README.md` and `example/`;
the native project is written by hand ([Clients](#clients-k)). The tree per language is in
[repository-design.md](repository-design.md#one-client-external-task-client).

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| STRUCT-1 | B | A | The extension was created with `tools/new-extension.sh` and keeps the shape it produces. A hand-built layout that merely resembles it is a violation. | review: compare with `tools/extension-template/` |
| STRUCT-2 | B | A | A new extension has no `CHANGELOG.md`, no coordinate `version` in the manifest and no version other than `0.1.0-SNAPSHOT` (Java) or the language's initial version (clients) in the build file. | review |
| STRUCT-3 | B | J | The extension root has its own Maven Wrapper (`mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`), identical to the repository's and executable: `tools/sync-maven-wrapper.sh <kinds>/<name>`. | tool: `check-structure.sh` |
| STRUCT-4 | B | J | The extension is registered once as `<module><name></module>` in `plugins/pom.xml`, `connectors/pom.xml` or (`java-rest`) `clients/pom.xml`, between the `<!-- extensions:begin -->` and `<!-- extensions:end -->` markers (the script inserts it). | review: `grep -n "<module><name></module>" <kinds>/pom.xml` |
| STRUCT-5 | B | J | The aggregator POM: parent `io.github.kthoms.operaton.extensions:operaton-extensions-parent:1-SNAPSHOT` with `relativePath` `../../parent/pom.xml`; version `0.1.0-SNAPSHOT`; packaging `pom`; modules in the order artifact, starter (if any), `example`; `maven-deploy-plugin` `skip` with `inherited=false`. | review: compare with `tools/extension-template/java/pom.xml` |
| STRUCT-6 | B | J | The artifact module has `pom.xml`, `src/main/java/io/github/kthoms/operaton/<kind>/<pkg>/` and `src/test/java`. | tool: `check-structure.sh` |
| STRUCT-7 | B | J | Every connector, and every plugin that registers a plugin class in an application's engine, has a starter module (all 45 connectors and 16 of 21 plugins do). Exempt are libraries called from code and test helpers: `process-migration`, `typed-variables`, `mockito-helpers`, `scenario-testing` and `process-test-coverage` (its plugin runs only in test engines). `clients/java-rest` is a library called from code and has none either. An extension without a starter states why in the README's `## Development`. The starter contains auto-configuration and property binding only (no logic), depends on the artifact, and the artifact never depends on Spring Boot. | review: `ls -d <kinds>/<name>/*-spring-boot-starter`, or the reason in the README's `## Development`; starter classes; artifact `pom.xml` has no `org.springframework` dependency |
| STRUCT-8 | B | A | `example/` exists with `README.md` (Java: `pom.xml` and `compose.yaml` too). It is never released: `maven.deploy.skip`, `maven.install.skip`, `maven.javadoc.skip`, `maven.source.skip` set to `true` as in the template. | tool: `check-structure.sh` checks `example/README.md` and, for Java, `example/pom.xml` only; review for `compose.yaml` and the skip properties |
| STRUCT-9 | B | A | `bash .github/scripts/check-structure.sh <kinds>/<name>` exits 0. | tool |
| STRUCT-10 | N | A | The extension's `docs/` folder holds only the documents named in `DOC-9`; build output (`target/`, `node_modules/`, `dist/`, `.venv/`) is not committed. | review: `git ls-files <kinds>/<name>` |

---

## Manifest (MAN)

`extension.yml` is the single source of truth for the catalog, CI and the release scripts. Schema:
[repository-design.md](repository-design.md#the-manifest-extensionyml). Example for a connector
(values from `connectors/mongodb/extension.yml`, minus the released versions):

```yaml
id: mongodb
kind: connector
title: "MongoDB connector"
shortDescription: "Run find, insert, update, delete, aggregate and count operations against MongoDB from BPMN processes."
icon: "🔌"
buildSystem: maven
compatibility: [2.0, 2.1, 2.2]
since: 2.2
status: incubating
operatonVersion: "2.2"
technologies:
  - { name: "MongoDB" }
  - { name: "MongoDB Java Driver", version: "5.16", property: mongodb-driver.version }
tags:
  - { label: "Java", category: runtime }
  - { label: "Incubating", category: concept }
coordinates:
  - { type: maven, groupId: "io.github.kthoms.operaton.connector.mongodb", artifactId: mongodb-connector }
  - { type: maven, groupId: "io.github.kthoms.operaton.connector.mongodb", artifactId: mongodb-connector-spring-boot-starter, label: "Spring Boot starter" }
authors:
  - { name: "Karsten Thoms", url: "https://github.com/kthoms" }
license: "Apache-2.0"
documentationUrl: "https://github.com/kthoms/operaton-extensions/blob/HEAD/connectors/mongodb/README.md"
```

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| MAN-1 | B | A | All fifteen required keys are present and non-empty: `id`, `kind`, `title`, `shortDescription`, `icon`, `buildSystem`, `compatibility`, `since`, `status`, `operatonVersion`, `tags`, `coordinates`, `authors`, `license`, `documentationUrl`; a connector also has `technologies` (`MAN-12`). `requires` is not a key: the Operaton versions come from `compatibility`. No `TODO` text remains in any value. | tool: `check-structure.sh` (runs `ext.py manifest-check`) |
| MAN-2 | B | A | `kind` is `plugin`, `connector` or `client-sdk` and matches the folder (`plugins/`, `connectors/`, `clients/`). | tool |
| MAN-3 | B | A | `buildSystem` is `maven` for a plugin or connector; for a client `npm` (js), `python`, `go`, `cargo` (rust), `dotnet`, `bash`, `composer` (php), `ruby` or `maven` (java-rest), matching the folder. | tool |
| MAN-4 | B | A | `compatibility` is a list of unique Operaton minors `x.y`; each has a folder `compatibility/operaton-<x.y>/pom.xml`; `since` is a minor `x.y` (the first Operaton minor the extension was built for). | tool |
| MAN-5 | B | A | `operatonVersion` is the newest minor in `compatibility`. | tool |
| MAN-6 | B | A | `status` is `incubating` for a new extension; the tag `Incubating` (category `concept`) is present exactly when the status is `incubating`. Tags are `{ label, category }`; the runtime tag is the language (`Java`, `TypeScript`, ...), category `runtime`. | tool (tag/status consistency); review (labels) |
| MAN-7 | B | A | `coordinates` has one entry per published module (artifact, and the starter with `label: "Spring Boot starter"`); the example is not published and has none. `java-rest` has its Maven artifact; any other client has one entry of its registry type (`npm`, `pypi`, `go`, `crates`, `nuget`, `rubygems`, `download` for bash) with a `name`. No `version` key (the release writes it). | tool |
| MAN-8 | B | A | `documentationUrl` is `https://github.com/kthoms/operaton-extensions/blob/HEAD/<kinds>/<name>/README.md`. | tool |
| MAN-9 | B | A | `icon` is `🧩` (plugin), `🔌` (connector) or `📦` (client); `license` is `"Apache-2.0"`; `authors` entries are `{ name, url }` as in the template. | review |
| MAN-10 | B | A | `shortDescription` is one sentence starting with a verb; it is the sentence under the README title and, for Java, the `<description>` of the aggregator and artifact POM (`NAME-7`). | review |
| MAN-11 | B | A | The manifest declares exactly the minors that `COMPAT-1` to `COMPAT-4` verified, no more. | review: [COMPAT](#compatibility-compat) |
| MAN-12 | B | A | `technologies` (required for a connector, optional for a plugin or client) lists what the extension adapts as one-line entries `{ name, version, property }`. `name` is required. `version` (major.minor) and `property` go together: `version` equals the major.minor of the Maven property `property` in the extension's own and its modules' POMs (never `example/pom.xml`; all must agree), so a Dependabot minor bump fails the check until the manifest follows. An entry without `version` names a system or protocol. When the client library's version is not the system's own (Lettuce vs Redis, MongoDB driver, AWS SDK), list the system without `version` and the library with it; when both are released under one version (Apache Kafka, Pulsar, Camel, Elasticsearch, PDFBox, POI, Jakarta APIs), one entry with `version`. `property` is a key of this repository only. | tool |

---

## Build and POMs (BUILD)

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| BUILD-1 | B | J | Java 17 source and bytecode (`maven.compiler.release=17`, set by the parent; never overridden). No API newer than Java 17 and no preview features. CI builds on JDK 21. | tool: `./mvnw verify` |
| BUILD-2 | B | J | Operaton artifacts (`org.operaton.bpm:operaton-engine`, `org.operaton.connect:operaton-connect-core`, `org.operaton.spin:*`, ...) have scope `provided` and no `<version>`: versions come from `org.operaton.bpm:operaton-bom:${operaton.version}` imported by the parent. No Operaton version is written anywhere else, except the pinned OpenAPI document of `java-rest` (`CLI-9`; a property of its own, not `operaton.version`: every matrix run tests the same generated code); the extension must build with `-Doperaton.version=<x.y.z>` for each declared minor. | review: artifact `pom.xml`; tool: the per-minor builds of `COMPAT-3` |
| BUILD-3 | B | J | `org.slf4j:slf4j-api` is `provided`. Test dependencies (scope `test`) follow the template: `operaton-bpm-junit5`, `junit-jupiter`, `assertj-core`, `h2`, `logback-classic`; add `testcontainers-junit-jupiter` plus the container module of the external system and `awaitility` where used. Operaton plugin modules the tests need (for example `operaton-engine-plugin-connect`, `operaton-engine-plugin-spin`) are `test` scope. | review: compare with `tools/extension-template/java/__NAME__-__KIND__/pom.xml` |
| BUILD-4 | B | J | Third-party library versions are `${property}` references defined in the aggregator POM's `<properties>` (as `mongodb-driver.version`), or are managed by the parent. No version ranges, no `SNAPSHOT` dependencies, no `<repositories>` or `<pluginRepositories>` (Maven Central only). | review: `grep -n "<repositor\|SNAPSHOT" <kinds>/<name>/*/pom.xml` |
| BUILD-5 | B | J | `maven-failsafe-plugin` (version managed by the parent) is declared in every module that contains `*IT` classes (artifact, starter, example). A build that ran zero integration tests where `*IT` classes exist is broken. | review; tool: `Tests run:` in the Failsafe summary |
| BUILD-6 | B | J | Formatting is Palantir Java Format through Spotless: `./mvnw spotless:apply` was run and `verify` passes without `-Dspotless.check.skip=true`. POM files are sorted (Spotless `sortPom`). | tool: `./mvnw -B -pl <kinds>/<name> -amd verify` |
| BUILD-7 | B | J | The released modules are flattened by the parent (`flatten-maven-plugin`, `oss`); an extension POM does not configure `flatten`, `deploy` or `install` for the artifact modules and never deploys the aggregator or the example (`STRUCT-5`, `STRUCT-8`). | review |
| BUILD-8 | B | J | Versions: the aggregator and all modules reference `0.1.0-SNAPSHOT` for a new extension. A feature PR never changes a version afterwards ([versioning-and-release.md](versioning-and-release.md#versions)). | review: `git diff` of POMs |
| BUILD-9 | B | J | `./mvnw -B -pl <kinds>/<name> -amd verify` (from the repository root) and `./mvnw -B verify` (from the extension root) both exit 0, with Docker available. | tool |

---

## Code (CODE)

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| CODE-1 | B | J | No wildcard imports, no unused code, no commented-out code, no `TODO`/`FIXME` left in code, docs or the manifest. | tool: `grep -rnE "TODO\|FIXME" <kinds>/<name> --exclude-dir=target`; review |
| CODE-2 | B | A | Every source file (Java, and every format that allows comments) starts with the Apache-2.0 header: the full header of [coding.md](coding.md#license-header), or the short form of the template (`Copyright 2026 the Operaton Extensions contributors` and `SPDX-License-Identifier: Apache-2.0`). Ported files keep their original header (`LIC-4`). | review (no tool checks it: the parent POM has no Spotless `licenseHeader` step) |
| CODE-3 | B | J | Logging uses SLF4J only: one `private static final Logger LOG` per class, parameterised messages, no concatenation. No `System.out`/`System.err` and no `printStackTrace()` in `src/main` (a command-line entry point that writes to the console is the exception and says so). `ERROR` only for conditions that are also thrown or need an operator; `WARN` for recoverable misconfiguration; `INFO` sparingly (startup, shutdown); `DEBUG` for diagnostics. Secrets and complete payloads are never logged (`SEC-2`). | review; tool: `grep -rnE 'System\.(out\|err)\b\|printStackTrace\(\)' <kinds>/<name> --include='*.java' \| grep /src/main/`; each hit is justified or removed (existing extensions: one hit, the `dmn-xlsx` CLI) |
| CODE-4 | B | J | No static mutable state and no singleton holding state outside the plugin or bean instance. Code called by the job executor, listeners and delegates runs concurrently: shared instances are immutable or thread-safe, and the guarantee is documented on the class. | review |
| CODE-5 | B | J | Resources (clients, pools, threads, schedulers) are released in the plugin's lifecycle hook or the bean's destroy method. A `close()` is idempotent. A plugin that creates resources documents who calls `close()`. | review; test (`TEST-10`) |
| CODE-6 | B | P | The plugin class extends `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` (as 21 of the 26 plugins do; a plugin that is only a library or test helper has no plugin class) and is configured through setters. It is registered through `processEnginePlugins` of the engine configuration (plain engine), as a `ProcessEnginePlugin` bean by the starter (Spring Boot), or in `bpm-platform.xml` (shared engine). Types under `org.operaton.bpm.engine.impl` are not public API: every use of one is covered by engine tests on all declared minors (`TEST-2`). | review |
| CODE-7 | N | C | The connector offers its operations as Operaton Connect connectors with ids `<name>-<operation>` (`ConnectorProvider` implementations listed in `src/main/resources/META-INF/services/org.operaton.connect.spi.ConnectorProvider`; 42 of the 44 connectors do) and, where the operation maps to one step, as `JavaDelegate`s in a `delegate` package (28 of 44). A different surface (external task worker, listener) is stated and justified in the README `## Development`. Reference implementation: `connectors/mongodb`. | review |
| CODE-8 | N | J | Each package has a `package-info.java` with a Javadoc and every public type has Javadoc (the release attaches Javadoc jars: broken Javadoc breaks the release). The public surface is minimal; helpers are package-private or in `internal`. | review |
| CODE-9 | B | J | A starter consists of a `@AutoConfiguration` class (conditions such as `@ConditionalOnClass(<Plugin>.class)`, `@ConditionalOnMissingBean` for beans a user may replace), a `@ConfigurationProperties` class (`CFG-2`) and `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` naming the auto-configuration. | review |
| CODE-10 | B | J | Behaviour that depends on the engine's concrete type or on Operaton internals is isolated in one class so a failing minor has one place to fix; no version-specific branches scattered through the code ([compatibility.md](compatibility.md#when-a-minor-fails)). | review |
| CODE-11 | B | A | Names from Camunda (packages, namespaces, endpoints, property names) are changed to Operaton's. BPMN uses `xmlns:operaton="http://operaton.org/schema/1.0/bpmn"`, never `camunda`. | tool: `grep -rniE "camunda" <kinds>/<name> --exclude-dir=target` shows only attribution text |
| CODE-12 | N | J | Spring Boot dependencies in the starter are `provided` or `optional`, and `spring-boot-configuration-processor` is `optional`, so the starter does not impose a Spring Boot version (20 of 61 starters do this; the others declare `spring-boot-autoconfigure` with compile scope, which `coding.md` does not forbid). | review |
| CODE-13 | B | P | The plugin's production code (`src/main`) avoids Operaton internal API (`impl` packages): public API is used wherever it does the job. A new or touched use of an internal type that is not on the whitelist of [internal-api.md](internal-api.md#whitelist) was approved by the maintainer first (the author asks, with the public alternatives considered); the approved type is added to the whitelist in the same PR. A declined type is not used. A pre-existing, untouched use the PR did not introduce is grandfathered ([internal-api.md](internal-api.md#rules)), not a new blocker. | review: `grep -rnE "import (static )?org\.operaton\.[a-z.]*\.impl\." <plugin>/*/src/main --include='*.java'`; every hit the PR adds or touches is whitelisted or approved in the PR |

---

## Errors (ERR)

The #1 rule of this repository: **fail loudly**. A crash is better than silent wrong behaviour.

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| ERR-1 | B | A | Errors are thrown or returned with context (what was attempted, with which identifiers, why it failed) and the cause is chained. | review |
| ERR-2 | B | J | Inside a delegate, listener, connector or job handler the exception reaches the engine, so the job fails visibly, retries and creates an incident. `BpmnError` is thrown only for modelled business errors and its error code is documented. | review; test (`TEST-4`) |
| ERR-3 | B | A | Forbidden: empty `catch` blocks; `printStackTrace()` as the only handling; swallowing an exception after logging it; `catch (Exception e) { return null; }`; returning `null`, an empty string or an empty collection as a fallback for a failure (`Optional.orElse(null)`, `Collections.emptyList()`); silently ignoring unknown or missing required input (the exceptions are `ERR-9`, after a confirmed effect, and `CFG-12`, local variables that are not parameters). Other languages: TypeScript no empty `catch {}`, no `.catch(() => {})`, no `?? {}`/`\|\| []` masking a missing value; Python no bare `except:` or `except Exception: pass`; Go never `_ =` an error and no `return nil` for an unhandled error (wrap with `fmt.Errorf("...: %w", err)`); Rust no `unwrap()`/`expect()` in library code and no `let _ =` on a `Result`. | review; tool: `grep -rnE "catch *\([^)]*\) *\{ *\}" <kinds>/<name> --include='*.java'` finds one-line empty catches |
| ERR-4 | B | A | A stub or unfinished path throws `new UnsupportedOperationException("not implemented: <what>")` (TypeScript `new Error('Not implemented: <what>')`, Python `NotImplementedError("not implemented: <what>")`, Go and Rust an error value with that text). It never returns a placeholder value. The PR does not ship a stub for a feature listed in the issue (`SCOPE-8`). | review; tool: `grep -rn "not implemented" <kinds>/<name>` |
| ERR-5 | B | J | Configuration is validated at startup and the engine or application refuses to start on an invalid value; the message names the property and the expected form. | review; test (`TEST-4`) |
| ERR-6 | B | J | A missing value is an error, not an empty default. An empty result is returned as empty only where the operation's documented semantics define it (for example a query with no match), and the README says so. Lossy behaviour (truncation, coercion) is an explicit opt-in. | review |
| ERR-7 | N | J | An extension may define its own exception type `<Name><Kind>Exception extends RuntimeException` for its own failures (as `MongoConnectorException`, `OpenSearchConnectorException`); one without it throws standard exceptions with the context of `ERR-1`. Messages never contain secrets, connection strings with credentials or document contents (`SEC-2`). | review |
| ERR-8 | B | K | A handler that throws or returns an error leads to `handleFailure` with context; the client never drops a locked task silently ([clients.md](clients.md#common-api-shape)). | test (`TEST-14`) |
| ERR-9 | B | C | Once the external system has confirmed an effect that a retry would repeat (a message sent, an event or a record created), no later step of the same call fails the job: a confirmation the connector cannot fully read (an unexpected body, a missing or non-scalar field) is logged at `WARN` with the context of `ERR-1`, and the result variables it would have filled are left unset. The README names those variables and says they can be unset after a confirmed call (`DOC-2`). This is the one exception to `ERR-2`, `ERR-3` (logging instead of rethrowing) and `ERR-6`, and it applies only after a confirmed effect: everything before the confirmation fails loudly. | review; test: a confirmed call whose confirmation cannot be read completes the step and leaves the named variables unset |

---

## Configuration (CFG)

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| CFG-1 | B | J | Engine-side configuration is properties (setters) of the `ProcessEnginePlugin` class, or constructor arguments for required collaborators. Every property is documented (`CFG-4`). | review |
| CFG-2 | B | J | The starter binds `@ConfigurationProperties(prefix = "operaton.extensions.<kind>.<name>")` and only maps the values onto the plugin's properties. | review: `NAME-5` prefix in the starter; test (`TEST-11`) |
| CFG-3 | B | A | Secrets (passwords, tokens, keys) are never defaulted, never in BPMN models, never in the repository. They come from the engine or environment configuration (environment variables, a secret store). The example and the tests use throwaway values that the README states as such (`SEC-1`). | review |
| CFG-4 | B | A | Every plugin property, starter property and per-call BPMN input is documented in the README: name, type, default, meaning, in a table; required inputs are marked; unknown inputs are rejected, not ignored. A delegate that reads its inputs from local variables follows `CFG-12` instead. | review: grep each property name in the README |
| CFG-5 | N | J | Defaults are secure; an option that weakens security or safety is an explicit opt-in whose name says so (`allow-insecure-http`, `allow-server-side-javascript`, `allow-write-stages` in the existing connectors) and whose README entry states the risk. | review |
| CFG-6 | N | C | Several targets are modelled as named connections (`connections.<name>.*`, a call selects one by name, default `default`) when a deployment can reasonably talk to more than one instance of the system. | review |
| CFG-7 | B | J | Time values, sizes and limits have documented units and bounds; a value outside the bounds fails at startup (`ERR-5`). | review; test (`TEST-4`) |
| CFG-8 | N | J | The starter offers an `enabled` property to switch the auto-configuration off (`@ConditionalOnProperty(..., name = "enabled", matchIfMissing = true)`, on by default). An extension whose auto-configuration must be opted into (as `cloudevents` and `webhook`) defaults to off and says why in the README. 54 of 61 starters have the switch. | review |
| CFG-9 | B | C | Text a connector stores in a process variable (an answer of the external system, a value it builds) goes through `LongText`, a per-connector copy of the helper ported from CIB seven (30 connectors carry it; copy it from `connectors/notion` with its header and attribution, `LIC-4`, `LIC-5`): text up to `string-variable-limit` characters is stored as a `String`, longer text as a JSON object value that reads back as the same `String`. `string-variable-limit` defaults to `2000` (the column width on Oracle), accepts 1 to 4000 (4000 is the width on the other databases), and any other value stops the engine (`ERR-5`); a hard-coded limit is forbidden. Text that cannot be stored (Spin JSON missing) fails before the call to the external system, not after it. Values the process passed in and the connector only hands through are not converted. | review; test with values of `string-variable-limit` and `string-variable-limit + 1` characters |
| CFG-10 | B | J | Every call of a connector, or of a plugin that calls an external system, has an explicit deadline that also covers reading the answer (`CFG-7`). An HTTP API connector names it `request-timeout` (one attempt; 22 connectors) and, when it retries, bounds the whole operation including the waits between attempts with `max-call-duration`, at least `request-timeout` or the engine refuses to start (`chat`, `github`, `google-workspace`, `hubspot`, `jira`, `msgraph`, `notion`, `odata`, `pagerduty`, `salesforce`, `servicenow`, `stripe`, `telegram`, `twilio`). The setting covers the whole connector call, every request of it (a token request included), and its default is not below the worst case the retry settings allowed before the setting existed. `jira` and `odata` keep the former name `operation-timeout` as a deprecated alias that logs a warning. With `java.net.http.HttpClient` an attempt is `sendAsync(...)` followed by a `get` bounded by the remaining time (18 connectors); `HttpRequest.timeout` alone does not bound the body read. Other clients use their own deadline settings, documented per `CFG-4`. | review; test: a server that stalls the body fails the call within the bound |
| CFG-11 | B | J | A wait the external system asks for (`Retry-After`, a rate-limit reset header) is honoured only up to `max-retry-wait` (14 connectors); a longer requested wait fails the call at once with an exception that is not a `BpmnError` (`ERR-2`), so the job executor's retry takes over instead of the job thread sleeping. Waits never pass `max-call-duration` (`CFG-10`). | review; test with an injected sleeper (the `Sleeper` of `connectors/notion`) at `max-retry-wait` and one second above it |
| CFG-12 | N | C | A delegate reads only the parameters of its operation from its local variables and leaves other local variables alone (a scope's locals belong to the modeller); this is the one exception to the rejection of unknown inputs in `CFG-4` and `ERR-3`. A local variable whose name is on the delegate's fixed list of credential and endpoint names (at least `token`, `password`, `secret` and `url`, plus the names of the connector's own credential and endpoint settings, such as `apikey` or `base_url`; compared case-insensitively) is refused, even when the modeller set it for another purpose: those names are configuration (`CFG-3`), never call input. 7 connectors do this in a package-private `Params` class (`google-workspace`, `hubspot`, `notion`, `odata`, `pagerduty`, `salesforce`, `servicenow`). | review; test: a delegate with a `token` local variable fails with a message naming the variable, never its value |

---

## Security (SEC)

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| SEC-1 | B | A | No secret, token, private key or real credential in the repository (code, tests, fixtures, compose files, docs, issue or PR text). Test and example credentials are throwaway values stated in the README. | review; tool: `git diff origin/main...HEAD \| grep -niE "(password\|secret\|token\|api[_-]?key)\\s*[:=]"` and read each hit |
| SEC-2 | B | A | Secrets are never logged, never put into exception messages, and hidden in `toString()` of configuration classes. | review; test asserting the message of a failure with a credential configured |
| SEC-3 | B | J | TLS verification is never disabled by default. A bypass is an explicit named opt-in (`CFG-5`) and logged as a warning at startup. Non-TLS transport to a non-loopback host is refused unless opted in. | review |
| SEC-4 | B | J | Values from process variables, messages or request payloads are bound as parameters (SQL, JSON, query languages, expressions), never concatenated into the statement text. | review; test with a hostile input |
| SEC-5 | B | J | External payloads are not deserialised with Java native serialisation (`ObjectInputStream`); XML parsers disable external entities and DTDs (XXE); archive and file inputs are size-bounded and path-checked. | review |
| SEC-6 | B | C | A target host or URL that a process author or a message sender can influence is validated (scheme allow-list, no credentials, no redirect to another host) or comes from named configuration. Server-side request forgery (SSRF) is considered and the README states what a process author can reach. | review |
| SEC-7 | B | J | A plugin or connector that evaluates expressions or scripts supplied at runtime documents it, is opt-in, and states who can supply them. | review |
| SEC-8 | B | A | Dependencies have licenses compatible with Apache-2.0 distribution (`LIC-3`) and no dependency is added "just in case". | review: `./mvnw -pl <kinds>/<name> dependency:tree` output read by the reviewer |
| SEC-9 | N | A | A new connector, or a plugin that evaluates expressions or scripts, was reviewed with the `security-reviewer` agent; the PR body lists its findings and their resolution. | review: PR body |
| SEC-10 | B | J | A connector, or a plugin that calls an external system, reads answers size-bounded: the cap is a constant such as `MAX_BODY_BYTES`, `MAX_RESPONSE_BYTES` or `MAX_JSON_BYTES` (as in `pagerduty`, `stripe`, `notion`) or a documented property, and an answer over the cap fails the call with the extension's exception. Reading an unbounded answer (`BodyHandlers.ofString()`, `readAllBytes()` on a network stream) is forbidden. A hand-written JSON or XML reader has a nesting limit (`MAX_DEPTH = 64` in 16 connectors) that fails with the extension's exception, never with a `StackOverflowError`. | review; test with an answer one byte over the cap and one level over the depth limit |

---

## Compatibility (COMPAT)

The mechanism: `compatibility/operaton-<minor>/pom.xml` pins the latest patch of each minor.
CI (`build.yml`) builds one job per minor in the manifest's `compatibility` and runs
`.github/scripts/mvn-retry.sh -B -ntp -pl "$MODULES" -am verify -Doperaton.version="$OPERATON_VERSION"`
for the artifact modules; clients run their integration tests against `operaton/operaton:<version>`.
A pull request into `main` that adds a new extension builds every declared minor (a minor the
extension did not declare at the merge base counts as added: `compat-matrix.sh`); a pull request
that changes an existing extension builds only its newest declared minor and the minors it adds or
re-pins; `main`, `release` and pushes build every declared minor. **The author runs every declared
minor locally before opening the PR** (`COMPAT-3`) so that the claim is verified before review, and
so that a change to an existing extension does not rest on one CI minor.

The minors that exist are the folders of `compatibility/` (`ls compatibility`; at the time of
writing `operaton-2.0`, `operaton-2.1`, `operaton-2.2`, and `operaton-1.0` and `operaton-1.1` for the REST API
clients only, `SCOPE-4`).

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| COMPAT-1 | B | A | `compatibility` lists only minors that the author ran and that passed (`COMPAT-3`). A new extension may declare fewer minors than exist; it never declares one it did not run. | review: PR body evidence |
| COMPAT-2 | B | A | The default for an issue that says "all currently supported minors" is every 2.x folder in `compatibility/` (a REST API client: every folder), each verified. | review |
| COMPAT-3 | B | J | Before the PR is opened, every declared minor was run with its pinned patch (the pin is in `compatibility/operaton-<minor>/pom.xml`; `python3 .github/scripts/ext.py compat-version compatibility/operaton-<minor>/pom.xml` prints it): `./mvnw -B -pl <kinds>/<name>/<name>-<kind>,<kinds>/<name>/<name>-<kind>-spring-boot-starter -am verify -Doperaton.version=<pin>` (drop the starter module when there is none). The loop is in the [Definition of Done](#definition-of-done). The PR body lists each minor, its pin and the result. | review: PR body; tool: CI matrix |
| COMPAT-4 | B | A | A minor that cannot be made to work is removed from `compatibility` (and `operatonVersion` when it was the newest) in the same PR, never claimed. A fix that works across minors is preferred over version-specific branches (`CODE-10`). | review |
| COMPAT-5 | B | A | The README Compatibility table has one row per declared minor and no other (`DOC-6`). | review |
| COMPAT-6 | B | A | The extension PR does not edit `compatibility/**` or `parent/pom.xml`. If the extension needs another Operaton minor to exist, the pin is added by the `compatibility-new-minor` workflow or the `add-operaton-minor` skill in its own PR. | review: diff paths |
| COMPAT-7 | B | K | Client integration tests run against the real image `operaton/operaton:<version>` taken from `OPERATON_VERSION`/`OPERATON_URL`; locally: `.github/scripts/operaton-engine.sh start <x.y.z>` then `.github/scripts/client-build.sh clients/<language> integration`, once per declared minor at its pin (`java-rest`: the loop of `COMPAT-3`, whose `*IT` classes start the image of `operaton.version` with Testcontainers). | review; tool: CI matrix |
| COMPAT-8 | B | A | No test that is part of the claim is skipped on a declared minor (`TEST-2`). | review |

---

## Tests (TEST)

Tools: JUnit Jupiter (JUnit 6), AssertJ, Operaton `ProcessEngineExtension` with in-memory H2,
Testcontainers, Awaitility. Test classes named `*Test` run in Surefire, `*IT` in Failsafe.

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| TEST-1 | B | J | At least one engine test deploys a BPMN model that uses the extension through its real entry point (connector id, delegate class, registered plugin) on an embedded engine (`ProcessEngineExtension`, in-memory H2, `src/test/resources/operaton.cfg.xml` or `.configurator(...)`) and asserts exact outcomes: variable values, history, incidents, thrown `BpmnError` codes. "The engine starts" is not a test. | review |
| TEST-2 | B | J | The engine tests run unchanged on every declared minor (CI passes `-Doperaton.version`). A test or assertion that is conditional on the Operaton version and thereby skips a declared minor is forbidden. Where behaviour legitimately differs between minors, each branch asserts exact behaviour, the difference is in the README Compatibility section, and the test fails (not skips) on a minor it does not know. | review |
| TEST-3 | B | J | The template's `EngineSmokeTest` is replaced by real tests or removed; `ExampleApplicationIT` likewise (`EX-6`). | tool: `find <kinds>/<name> -name EngineSmokeTest.java` returns nothing |
| TEST-4 | B | J | Every documented error condition has a test that asserts the error reaches the engine (incident, failed job, `BpmnError`) with a message containing the context of `ERR-1`; invalid configuration fails at startup (`ERR-5`, `CFG-7`). | review |
| TEST-5 | B | J | Every operation, feature and property listed in the issue and the README has at least one test that exercises it. | review: issue/README vs tests |
| TEST-6 | B | C | External systems run as real systems through Testcontainers (`testcontainers-junit-jupiter` plus the module of the system, for example `testcontainers-mongodb`), in the artifact module's tests (`*Test` or `*IT`) or in the example's ITs. Never mock the extension's own client classes. Where the target is a hosted vendor API for which no emulator or image exists, a protocol-level stub (WireMock, as 15 connectors do) is allowed; the README `## Development` names the reason and the source of the fixtures (vendor documentation or recorded real responses). | review |
| TEST-7 | B | J | Tests use AssertJ for assertions and Awaitility for waiting (`Awaitility.await()...`), and are deterministic: no dependence on test order, wall-clock time or the public internet. `Thread.sleep` in a test is not used to wait for a result; a remaining use (a deliberate delay inside a test double, for example) is justified by a comment. | tool: `grep -rn "Thread.sleep" <kinds>/<name> --include='*.java' \| grep /src/test/`; each hit is justified or replaced; review |
| TEST-8 | B | J | A test does not silently skip when Docker is unavailable (`@Testcontainers(disabledWithoutDocker = true)` and assumptions on infrastructure are forbidden); a missing prerequisite fails the test. | tool: `grep -rnE "disabledWithoutDocker\|assumeTrue\|assumeFalse\|assumeThat\|assumingThat" <kinds>/<name> --include='*.java'`; each hit is read: an assumption about the platform (an OS, a JDK) is allowed, one about Docker or an external system is not |
| TEST-9 | N | J | When the fix or feature changes runtime semantics (limits, defaults, rounding, coercion, predicates), tests run against the real engine or system at boundary inputs: zero, negative, the exact boundary, positive, plus the legal case that must still pass. | review |
| TEST-10 | N | J | Lifecycle is tested: the plugin registers, a second registration or invalid state fails loudly, `close()` is idempotent and releases its resources. | review |
| TEST-11 | N | J | A starter has an `ApplicationContextRunner` test (property binding, `enabled=false`, conditional beans) and an engine-backed test that the auto-configured plugin works. | review |
| TEST-12 | B | J | `./mvnw -B -pl <kinds>/<name> -amd verify` reports `Tests run:` greater than zero in every module that has tests, for Surefire and for Failsafe (`BUILD-5`). | tool: Maven output |
| TEST-13 | N | A | Test resources (BPMN, fixtures) live beside the module under test (`src/test/resources/`). Never add a per-file entry to a shared include list or allowlist. | review |
| TEST-14 | B | K | (External task clients; REST API clients: `CLI-13`.) Unit tests need no engine. Integration tests deploy a process, run the worker end to end against the real engine (`OPERATON_URL`, `OPERATON_VERSION`) and assert the process result: complete, failure with retries, BPMN error, typed variables, lock extension. No fixed sleeps; poll with a timeout. Integration tests are selectable as the manifest's build tool does: npm `test:integration`; pytest marker `integration`; Go build tag `integration`; Cargo feature `integration`; xUnit `[Trait("Category", "Integration")]`; Minitest `rake test:integration` (see `.github/scripts/client-build.sh`). | review; tool: `.github/scripts/client-build.sh <ext> unit\|integration` |
| TEST-15 | B | K | A toolchain that is not installed locally runs from its official Docker image with the worktree mounted and a named cache volume (`golang:1.x`, `rust:1`, `mcr.microsoft.com/dotnet/sdk:8.0`, `php:8.x-cli`, `composer:2`, `ruby:3`; the declared Ruby floor runs from `ruby:3.2`); the toolchain is never installed on the machine. | review: PR body test evidence |

---

## Documentation (DOC)

Shape and rules: [documentation.md](documentation.md). The README has exactly these level-2
headings, in this order (`check-structure.sh` enforces it): `## When to use`, `## Installation`,
`## Usage`, `## Configuration`, `## Compatibility`, `## Example`, `## Development`. Extra content
goes into level-3 headings under them.

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| DOC-1 | B | A | `README.md` starts with `# <Title>` (the manifest `title`) and the one-sentence description (`MAN-10`), then the seven sections in order, no other level-2 headings. | tool: `check-structure.sh` (the seven headings exist, in order); review (no extra level-2 heading: the script does not check it) |
| DOC-2 | B | A | `## When to use` states the problem, when to choose the extension, **and when not to** (limits, alternatives). Semantics a user is surprised by are stated here: whether effects on the external system take part in the engine transaction, what a job retry does (at-least-once behaviour, how to make the step idempotent), result size limits, ordering and delivery guarantees. | review |
| DOC-3 | B | J | `## Installation` gives every applicable variant: plain engine (the artifact `<dependency>` block and how to register the plugin in `processEnginePlugins`), Spring Boot (starter dependency and properties), shared engine (jar in `lib/`, `bpm-platform.xml` entry). The `<dependency>` blocks carry the extension's own groupId and `<version>VERSION</version>` until the first release; at least one block must exist or the manifest check fails. Clients give the registry install command instead. | tool: `check-structure.sh`; review |
| DOC-4 | B | A | `## Usage` shows minimal, correct BPMN (`operaton` namespace) and Java snippets for each operation or feature. Class names, connector ids, property names and input names in the snippets exist in the code (grep each). | review |
| DOC-5 | B | A | `## Configuration` is complete and matches the code (`CFG-4`). | review |
| DOC-6 | B | A | `## Compatibility` has a table with one row per minor in `compatibility` and no other: header `Operaton \| Verified with`, rows `\| <minor> \| <minor>.x (latest patch) \|` as in the template (the older `Operaton \| Verified` with `yes` is accepted), plus one sentence on external system versions tested (for example "The tests run against MongoDB 8 and 7"). | review |
| DOC-7 | B | A | `## Example` says what `example/` demonstrates and how to run it, from the extension root with its own `./mvnw` (`EX-10`). | review |
| DOC-8 | B | A | `## Development` has the build and test commands (extension root: `./mvnw -B verify`, and `./mvnw -B -pl <name>-<kind> -am verify -Doperaton.version=<x.y.z>`; clients: their toolchain commands) and, for ported code, the sources and attribution. | review |
| DOC-9 | N | A | Further documents live in the extension's `docs/` and are linked from the README: `user-guide.md`, `developer-notes.md`, `design-decisions.md`. | review |
| DOC-10 | B | A | Plain, precise English, no marketing wording, relative links, no template text (`TODO ...`) left. | tool: `grep -rn "TODO" <kinds>/<name> --include='*.md'` |
| DOC-11 | B | A | `CHANGELOG.md`, versions and the install metadata written by the release (`<version>` of the extension's own dependency blocks after a release, coordinate versions) are not edited by hand. | review: diff |
| DOC-12 | B | A | Every known limitation the README or code names has a mitigation or a tracking issue next to it (a limit with neither is not shippable). | review |
| DOC-13 | N | A | `## Development` has "Design notes and best-guess decisions" (`SCOPE-6`). | review |
| DOC-14 | B | J | The shared-engine variant of `DOC-3` sets only properties that `bpm-platform.xml` can convert: text and the primitive types `int`, `long`, `float`, `boolean` (boxed types, `Duration`, maps and lists are not converted). Configuration it cannot express (a secret from the environment, a map, a list of objects) is documented as a small subclass of the plugin class, named in `bpm-platform.xml`, as `connectors/sftp` and `connectors/pagerduty` do. | review; test: an engine test registers the documented subclass with no properties (`SftpSharedEnginePluginTest`, pagerduty's `EngineConfigurationTest`) |
| DOC-15 | B | P | The README's last section, `## Internal API` (after `## Development` and its subsections), lists every internal type the plugin's `src/main` uses — however referenced: `import`, an inline fully-qualified name, or a class name given to `Class.forName` or matched by name (type, what it is used for, the public alternative considered, whether it is whitelisted) as in [internal-api.md](internal-api.md#documenting), or states that the plugin uses public API only. | review: compare with the `grep` of `CODE-13`, then grep the bare `org.operaton.*.impl` prefix (no `import` anchor) for an inline or by-name use the import-only grep misses |

---

## Example (EX)

Rules: [examples.md](examples.md). The reference examples are `connectors/mongodb/example` (a
connector) and `plugins/micrometer-metrics/example` (a plugin).

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| EX-1 | B | A | `example/` is one realistic scenario, not a feature tour; the example README's first sentence states it. Minimal: no code, dependency or model element that does not serve the scenario. | review |
| EX-2 | B | J | `example/pom.xml` follows the template (artifactId `<name>-<kind>-example`, Spring Boot dependency management, `operaton-bpm-spring-boot-starter-webapp`, PostgreSQL runtime, Testcontainers and Awaitility test dependencies, `spring-boot-maven-plugin`, `maven-failsafe-plugin`); it depends on the extension's own artifact or starter at `${project.version}` and on nothing else from this repository (`SCOPE-5`). | review |
| EX-3 | B | J | The `@SpringBootApplication` class is named `<Name>Application` (the template's placeholder `ExampleApplication` is accepted, as 14 extensions keep it), in package `...<pkg>.example`; `application.yaml` sets `operaton.bpm.admin-user` to `demo/demo`; seed users have names (`alice`, `bob`); no stub code (`ERR-4`). | review |
| EX-4 | B | A | BPMN/DMN models are in `src/main/resources` (by convention in `bpmn/`; Java), beside the example's code (clients: next to the worker): `xmlns:operaton="http://operaton.org/schema/1.0/bpmn"`, `isExecutable="true"`, `operaton:historyTimeToLive` set, process id in kebab-case equal to the file name, verb-object task names, named gateway flows, complete BPMN DI so the model opens in Cockpit and bpmn.io. | review |
| EX-5 | B | A | `compose.yaml` has exactly the services the scenario needs (PostgreSQL and the extension's external systems), each with a `healthcheck`, dependents with `depends_on: condition: service_healthy`, image tags pinned (no `latest`), ports published on loopback only (`"127.0.0.1:5432:5432"`), throwaway credentials stated in the README. | review |
| EX-6 | B | J | The example's `*IT` (Failsafe) runs the process end to end: deploy, start, drive through wait states, assert the end event, variable values and the effect on the external system; PostgreSQL via Testcontainers (not H2); the external system as a real Testcontainer (`TEST-6` exception applies); the happy path and at least one error path; Awaitility, no `Thread.sleep`; `Tests run:` greater than zero. | review; tool: Failsafe output |
| EX-7 | N | A | The example README has, in order: title with the one-sentence scenario; what it shows; process model; prerequisites (JDK 21, Docker); run it; walkthrough (happy and error path); how it works (links from model elements to code); run the tests. | review |
| EX-8 | B | J | Every `.bpmn` file of the example has a PNG of the same name next to it, rendered with `tools/render-bpmn.sh <kinds>/<name>` and committed with each change of the model; the README embeds it right after `## Process model`. No Mermaid or hand-drawn diagrams. | tool: every `.bpmn` under `<kinds>/<name>/example` has a `.png` beside it; review |
| EX-9 | B | J | The run commands of the README work as written from the extension root: `cd <kinds>/<name>`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify`. | review; tool: run them |
| EX-10 | B | K | A client example is a near-real-world worker with a `compose.yaml` starting `operaton/operaton:<version>` (pinned, loopback port, `healthcheck`), deploying its BPMN, so `docker compose up -d` and one command start a working scenario. | review |
| EX-11 | B | C | A connector whose target is a hosted vendor API (the `TEST-6` exception) has an example that runs offline: `compose.yaml` adds a pinned WireMock service (`wiremock/wiremock:<version>`, loopback port, `healthcheck`, `EX-5`) with mappings in `example/wiremock/mappings/` in the shapes of the vendor's documentation, covering the happy path and the error paths the example's IT and README walk through (15 connectors do this). The README says which property to change to use the real service. | review; test: the example's `*IT` runs against the WireMock mappings |

---

## Catalog (CAT)

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| CAT-1 | B | A | `python3 tools/generate-catalog.py` was run and its result committed (the catalog tables in `README.md` between the `<!-- catalog:...:begin -->` markers, and `.operaton-starter.yml`). | tool: `python3 tools/generate-catalog.py --check` exits 0 |
| CAT-2 | B | A | The catalog tables and the Status column are never edited by hand (the release scripts maintain the status). | review: diff of `README.md` |
| CAT-3 | B | A | If the idea was in [docs/backlog.md](../backlog.md), its row is removed in the same PR; the issue is linked with `Closes #<n>`. | review |

---

## Licensing and attribution (LIC)

Rules: [licensing-and-attribution.md](licensing-and-attribution.md).

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| LIC-1 | B | A | The PR body states the source and license of everything not written for this repository. Code whose origin or license is unknown is not included. | review: PR body |
| LIC-2 | B | A | Source may be ported only from Apache-2.0, MIT, BSD-2-Clause or BSD-3-Clause projects. EPL-2.0 and MPL-2.0 only as unmodified binary dependencies. Never copied, ported or translated: GPL, AGPL or LGPL source; SSPL or other source-available licenses; Camunda Enterprise or other commercial code; n8n source (its behaviour and ideas may inspire a design). Other permissive licenses: ask in the PR first. | review; tool: `gh api repos/<owner>/<repo> -q .license.spdx_id` |
| LIC-3 | B | A | Dependencies in released artifacts are compatible with Apache-2.0 distribution: no GPL, AGPL, LGPL, SSPL or BUSL. When unsure, do not add it; ask. | review |
| LIC-4 | B | A | A port or direct copy keeps the original copyright and license header, adds under it `Ported from <url> (<license>)`, is listed in the extension's `NOTICE` and in the root `NOTICE` under "Third-party code" (project, URL, license, files; "Used in:"), and is recorded in the README `## Development`. | tool: `check-structure.sh` (NOTICE exists when a file says `Ported from`/`Derived from`); review |
| LIC-5 | B | A | A port also has `origin.yml` at the extension root with the keys `repo`, `license`, `track`, `ported`, `reviewed`, `archived` (and optional `path`), as specified in licensing-and-attribution.md. An extension written from scratch has none. | review |
| LIC-6 | B | A | Camunda-branded names are changed to Operaton's when porting (`CODE-11`). | review |
| LIC-7 | N | A | A substantial inspiration that is not a copy is named in the README. | review |
| LIC-8 | B | A | New files carry the project header (`CODE-2`); `extension.yml` `license` is `"Apache-2.0"`. Large ports or a dependency with an unusual license were checked with the `license-reviewer` agent. | review |

---

## Clients (K)

Rules: [clients.md](clients.md). The requirement IDs for clients are `CLI-*`; the general areas
(`NAME`, `MAN`, `COMPAT`, `TEST-14`, `TEST-15`, `DOC`, `EX`, `CAT`, `LIC`, `PR`) apply with
`Applies` = `A` or `K`.

| Language | Version | Project | Format | Lint | Tests |
|---|---|---|---|---|---|
| `js` | Node 22+ | `package.json`, ESM and CJS build | prettier | eslint | vitest |
| `python` | Python 3.10+ | `pyproject.toml`, hatchling, `src/` | `ruff format` | `ruff check` | pytest |
| `go` | Go 1.23+ | `go.mod` | `gofmt` | `go vet` | `testing` |
| `rust` | stable, edition 2021 | `Cargo.toml` | `rustfmt` | `clippy -D warnings` | `cargo test` |
| `dotnet` | .NET 8 | `*.sln`, `src/<Package>/*.csproj`, `Directory.Build.props` | `dotnet format --verify-no-changes` | build with warnings as errors, nullable | xUnit |
| `bash` | Bash 4.3+, curl, jq | `operaton-etc.sh` (sourced library) | none (shellcheck) | `shellcheck -x` | bats-core 1.11.1 |
| `php` | PHP 8.2+, ext-curl, ext-mbstring | `composer.json`, `src/`, PSR-4 | `php-cs-fixer` | `phpstan` level max, `composer validate --strict` | PHPUnit 11 |
| `ruby` | Ruby 3.2+ (CI: 3.4) | `*.gemspec`, `Gemfile`, `Rakefile`, `lib/operaton/external_task_client/version.rb` | RuboCop | RuboCop | Minitest (`test/unit`, `test/integration`) |

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| CLI-1 | B | K | The native project file exists at the extension root (`package.json`, `pyproject.toml`, `go.mod`, `Cargo.toml`, `*.sln`, `operaton-etc.sh`, `*.gemspec`), tests exist in the language's usual place, and for Go the module path is `github.com/kthoms/operaton-extensions/clients/go` (tag `clients/go/v<version>`). | tool: `check-structure.sh` |
| CLI-2 | B | K | The CI stages pass locally: `.github/scripts/client-build.sh clients/<language> install`, `lint`, `unit`, then (engine running) `integration`. Formatting is fixed with the formatter, not by hand. | tool |
| CLI-3 | B | K | (External task clients.) The client implements the full feature set: fetch-and-lock with long polling, complete, handle failure (retries, retry timeout), handle BPMN error, extend lock, unlock, typed variables including JSON, topic subscriptions with variable filters, business key and process definition filters, basic and bearer authentication, configurable max tasks, back-off on errors, graceful shutdown. A feature missing in one language is listed in the README `## Usage` limitations. | review |
| CLI-4 | B | K | (External task clients.) The API shape is the common one (names follow the language's conventions): `Client(config)` with base URL, authentication, worker id, max tasks, lock duration, long-polling timeout and back-off; `subscribe(topic, handler, options)`; a handler that receives the task and a task service with `complete`, `handleFailure`, `handleBpmnError`, `extendLock`, `unlock`; typed variables with no implicit lossy conversion; `start()` and `stop()` where `stop` finishes tasks in flight. | review |
| CLI-5 | B | K | Every source file carries the license header in the language's comment style (`CODE-2`). | review |
| CLI-6 | B | K | The version lives in the language's project file (Go: the tag; Bash: the `ETC_VERSION` line of `operaton-etc.sh`; Ruby: the `VERSION` line of `lib/operaton/external_task_client/version.rb`) and is never changed by the PR; registries are published only by the release workflow. | review |
| CLI-7 | B | K | A port of an existing client (camunda-external-task-client-js, camunda-external-task-client-python3, citilinkru/camunda-client-go) follows `LIC-4`/`LIC-5`; the MIT copyright and permission notice is kept in ported files and the NOTICE entry. | review |
| CLI-8 | B | K | `README.md` `## Installation` gives the registry command (`npm install`, `pip install`, `go get`, `cargo add`, `dotnet add package`, `composer require`, `gem install operaton-external-task-client` or the `Gemfile` line; Bash: the `curl` that fetches `operaton-etc.sh` from the release tag); `## Configuration` lists the client options. | review |
| CLI-9 | B | K | (REST API clients.) The code is generated from the official OpenAPI document, version and generator pinned (`openapi/spec.properties` with checksums; `java-rest`: in its POM); it is changed only through `openapi/` and is up to date. Build files are written by hand; generated names are pinned. | tool: `tools/rest-client/generate.sh <ext> --check` (`lint` stage; `java-rest` generates in every build); review |
| CLI-10 | B | K | (REST API clients.) Public constants declare the REST API version and the verified Operaton minors; a unit test compares them with the pinned document version and `extension.yml`; README and package description name them (`shortDescription` in the form "… for the Operaton REST API, 1.0 to 2.2"). | review |
| CLI-11 | B | K | (REST API clients.) Dates are sent in the engine's one form in body, query and form fields, a value without a time zone is refused, and variable values keep type and precision ([clients.md](clients.md#contract)). | review |
| CLI-12 | B | K | (REST API clients.) Path parameters, redirects, errors, authentication, secrets, unknown properties and enum values, timeouts, binary answers and uploads behave as in the contract ([clients.md](clients.md#contract)). | review |
| CLI-13 | B | K | (REST API clients.) The unit and integration tests of [clients.md](clients.md#tests-1) exist, the sweep over the `GET` operations included, and the integration tests pass unchanged on every declared minor. Integration tests are selectable as in `TEST-14` (`java-rest`: `*IT`, Failsafe, `BUILD-5`). | review; tool: `.github/scripts/client-build.sh <ext> unit\|integration` (`java-rest`: `./mvnw verify`, `COMPAT-3`) |

---

## Pull request (PR)

| ID | Sev | Applies | Requirement | Verify |
|---|---|---|---|---|
| PR-1 | B | A | The work is on a branch `feature/<slug>` or `<issue>-<slug>` created from `origin/main`, in its own worktree folder, and the PR targets `main`. Never push to `main` or `release` directly. | review: `gh pr view --json baseRefName,headRefName` |
| PR-2 | B | A | The PR title is a Conventional Commit naming the extension: `feat(connector-<name>): ...`, `feat(plugin-<name>): ...`, `feat(client-<language>): ...`, or, for a new extension, `feat(connector): <name>` as in the history of `main`. An approved class sweep across several extensions (`SCOPE-1`) uses the kind as its scope: `fix(connectors): ...`, `fix(plugins): ...`, `fix(clients): ...`. The `plugin`/`connector`/`client` labels come from the title scope and from the changed paths (`.github/labels/`). | review |
| PR-3 | B | A | The PR body contains: summary; `Closes #<issue>`; the verified minors with their pins and results (`COMPAT-3`); the sources and licenses (`LIC-1`); the best-guess decisions (`SCOPE-6`); test evidence (commands and results, Docker toolchain images used); the verdict line and finding titles of the last `/review-extension --branch` round, or the self-review list (`PR-7`); out-of-scope fixes folded in, each with one line. `.github/pull_request_template.md` has these sections. A claim without its evidence ("all tests pass" with no command and result, "fixed" with no commit) does not count. | review |
| PR-4 | B | A | The diff touches only: the extension folder (the extension folders of an approved class sweep, `SCOPE-1`); the module registration in `plugins/pom.xml`, `connectors/pom.xml` or `clients/pom.xml` (`STRUCT-4`); the generated catalog (`README.md`, `.operaton-starter.yml`); the root `NOTICE` for a port; the removal of the backlog row in `docs/backlog.md`. Anything else is justified in the PR body or split into its own PR. | review: `git diff --name-only origin/main...HEAD` |
| PR-5 | B | A | No version number, `CHANGELOG.md`, tag, release workflow, release secret, `.github/workflows/**`, `.claude/settings.json`, `.claude/hooks/**` or `.claude/protected-files.txt` is changed. | review: diff |
| PR-6 | B | A | The `build-result` check is green and every gate of the [Definition of Done](#definition-of-done) passed locally. A red required check is fixed, never stepped around (no `--no-verify`, no disabled check). | tool: `gh pr checks <n>` |
| PR-7 | B | A | The code review (`review-code`) ran on the change and its findings were fixed. Then the author runs [`/review-extension --branch <branch> --round <r>`](../../.claude/skills/review-extension/SKILL.md#branch-mode-before-a-pr-exists) in a fresh context (a new session, or a subagent that has not seen the authoring work, so the review is not anchored on the author's reasoning), fixes and commits every finding, and runs the next round in a new fresh context, until a round reports no blocking finding; then each non-blocking finding of that round is fixed or justified in the README's `## Development`. At most 3 rounds: a blocking finding still open after round 3 goes to the maintainer, named in the PR body. The last round's verdict line and finding titles go into the PR body (`PR-3`). A contributor without Claude Code instead walks every requirement ID and the Definition of Done and lists in the PR body's `## Requirement review` each ID that does not pass, with its reason; the maintainer's review is then the first fresh-context round. Either way, a maintainer runs `/review-extension <PR>` before the merge: the verdict line is a record of the author's rounds, not a proof. If a round's fixes changed code, tests or build files, `review-code` runs again on the result. | review: the PR body's verdict line names a commit; the changes after it (`git range-diff` after a rebase) touch only what the round's listed findings named, anything else is reviewed as an unreviewed change. Without Claude Code: the PR body's `## Requirement review` lists each ID that does not pass with its reason, and the maintainer's `/review-extension <PR>` is the round |
| PR-8 | B | A | Reuse of existing patterns was verified: before writing a new helper, the author searched the repository for an existing sibling pattern (the two closest extensions of the same kind) and followed it (homogeneity). Deviations are justified in `## Development`. | review: `/review-extension` step 4 |

---

## Definition of Done

An extension is done when every box is true. Run the commands from the repository's root with
`<ext>` = `<kinds>/<name>`; Docker must be running (on Colima set
`TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`).

| ID | Check | Command or evidence | Covers |
|---|---|---|---|
| DOD-1 | Structure and manifest are valid | `bash .github/scripts/check-structure.sh <ext>` exits 0 (it does not check extra README headings, `compose.yaml` or code; see the end of this document) | STRUCT-*, MAN-*, DOC-1 (headings present), DOC-3, LIC-4 |
| DOD-2 | Catalog is current | `python3 tools/generate-catalog.py --check` exits 0 | CAT-1 |
| DOD-3 | Formatting is applied | Java: `./mvnw spotless:apply` (extension root or repository root); clients: the language's formatter | BUILD-6, CLI-2 |
| DOD-4 | Whole extension builds and tests pass | Java: `./mvnw -B -pl <ext> -amd verify` (artifact, starter, example ITs; `Tests run:` > 0 everywhere); clients: `.github/scripts/client-build.sh <ext> install`, `lint`, `unit` | BUILD-9, TEST-12, EX-6 |
| DOD-5 | Every declared minor verified (Java) | see the loop below; each exits 0 | COMPAT-1..4, TEST-2 |
| DOD-6 | Every declared minor verified (client) | for each minor: `.github/scripts/operaton-engine.sh start <pin>`, then `.github/scripts/client-build.sh <ext> integration` | COMPAT-7, TEST-14 |
| DOD-7 | No leftovers | `grep -rnE '(^\|[^A-Za-z_])(TODO\|FIXME)([^A-Za-z_]\|$)' <ext> -I --exclude-dir=target --exclude-dir=node_modules --exclude=package-lock.json` empty; `grep -rnE 'System\.(out\|err)\b\|printStackTrace\(\)' <ext> --include='*.java' \| grep /src/main/` empty or each hit justified; `grep -rn 'Thread.sleep' <ext> --include='*.java' \| grep /src/test/` empty or each hit justified; `find <ext> -name EngineSmokeTest.java` empty | CODE-1, CODE-3, TEST-3, TEST-7 |
| DOD-8 | Process models have PNGs (Java extensions) | `tools/render-bpmn.sh <ext>` leaves no uncommitted change; each `.bpmn` under `<ext>/example` has a `.png` | EX-8 |
| DOD-9 | Example runs as documented | the run commands of the example README, executed once | EX-9 |
| DOD-10 | README claims are true | each class, property, connector id and input name in the README exists in the code | DOC-4, DOC-5 |
| DOD-11 | Diff scope | `git diff --name-only origin/main...HEAD` matches `PR-4`; no version, changelog or protected file | PR-4, PR-5, BUILD-8 |
| DOD-12 | Reviews ran | `review-code` run and fixed; security review for connectors and expression/script plugins; the fresh-context `/review-extension --branch` loop ended with no blocking finding and the last round's non-blocking findings fixed or justified in `## Development` (or, after round 3, the open findings named; or the self-review list without Claude Code) | PR-7, SEC-9 |
| DOD-13 | PR body complete | `PR-3` items present | PR-3 |

Per-minor loop for DOD-5 (Java; run from the repository root, `<ext>` = `connectors/<name>` or
`plugins/<name>`; modules are the artifact and, if present, the starter):

```bash
EXT=connectors/<name>            # or plugins/<name>
# the modules CI builds: <name>-<kind> and every <name>-<kind>-* folder with a pom.xml (lib.sh artifact_modules)
NAME=${EXT#*/}; KIND=${EXT%%/*}; KIND=${KIND%s}; MODULES=""
for d in "$EXT/$NAME-$KIND" "$EXT/$NAME-$KIND"-*; do [ -f "$d/pom.xml" ] && MODULES="${MODULES:+$MODULES,}$d"; done
(
  for minor in $(python3 .github/scripts/ext.py manifest "$EXT" compatibility | tr ',' ' '); do
    pin=$(python3 .github/scripts/ext.py compat-version "compatibility/operaton-$minor/pom.xml") || exit 1
    echo "== Operaton $minor ($pin)"
    ./mvnw -B -ntp -pl "$MODULES" -am verify -Doperaton.version="$pin" || { echo "FAILED on $minor" >&2; exit 1; }
  done
); echo "exit $?"          # 0 only when every declared minor passed
```

---

## What the tooling does not check

These requirements have no mechanical gate; they depend on the reviewer. Known gaps, so that nobody
assumes a green build proves them:

- The Apache-2.0 header (`CODE-2`): the parent POM has no Spotless `licenseHeader` step, so the
  header is a manual check ([coding.md](coding.md#license-header)).
- The README content (`DOC-2`, `DOC-4`, `DOC-5`): `check-structure.sh` checks headings and the
  presence of a `<dependency>` block only.
- That each declared minor really ran the engine tests (`TEST-1`, `TEST-2`): CI runs the matrix, but
  a test suite without engine tests passes on every minor. `/review-extension` checks it.
- On a pull request into `main` that changes an existing extension, CI builds only the newest
  declared minor and the ones the PR adds or re-pins (`COMPAT-3`); a new extension builds all.
- `check-structure.sh` does not reject extra level-2 README headings, does not read `compose.yaml`
  or the example's POM properties, and `ext.py` accepts a leading digit in `id` where
  `tools/new-extension.sh` requires a letter (`NAME-1`).
- The PNG next to each Java example `.bpmn` (`EX-8`) and the content of `compose.yaml` (`EX-5`).
- Class-level homogeneity with sibling extensions (`PR-8`).
- The rules taken from the sibling connectors (`STRUCT-7`, `CFG-9` to `CFG-12`, `ERR-9`, `SEC-10`,
  `DOC-14`, `EX-11`): no tool checks them; review does, with the test their Verify column names.
  Extensions merged before these rules are not all compliant yet (for example 15 connectors without
  `LongText`); a PR that changes such an extension brings the parts it touches in line.
