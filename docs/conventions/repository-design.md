# Repository design

This document is the single source of truth for how the repository is organised, built, verified
and released. Every other convention document and every workflow implements it. Change it first,
then the implementation.

## Goals

- A growing catalog of **extensions** for [Operaton](https://operaton.org) in three kinds:
  **plugins** (engine-side extensions, Java), **connectors** (integrations with external systems
  used from BPMN, Java) and **clients** (external task clients for other languages: JS/TS, Python,
  Go, Rust, C#, Bash, Ruby, talking to the engine's REST API; and REST API clients for Java, JS/TS, C#, Python and Rust,
  generated from its OpenAPI document).
- "Is there an extension for …?" should, over time, be answered with yes: see
  [the catalog](../../README.md#extension-catalog).
- Every extension has **its own lifecycle**: its own version, its own releases, its own release
  branches. Releases are frequent and touch only what changed.
- Every extension **declares and verifies** the Operaton versions it supports.
- All modules look the same: same layout, same build, same documentation shape.

## Layout

```
pom.xml                          root aggregator (never released)
parent/pom.xml                   operaton-extensions-parent: the only shared build file (never released)
plugins/pom.xml                  aggregator of all plugins
plugins/<name>/                  one plugin
connectors/pom.xml               aggregator of all connectors
connectors/<name>/               one connector
clients/pom.xml                  aggregator of the Java clients
clients/<language>/              one external task client (not part of the Maven reactor)
clients/<language>-rest/         one REST API client (only java-rest is part of the Maven reactor)
compatibility/operaton-<minor>/  one tiny POM per supported Operaton minor (Dependabot keeps the patch current)
docs/backlog.md                  extension ideas not built yet (the catalog is in README.md)
docs/conventions/                central rules (this file, structure, code, docs, licensing, release)
tools/extension-template/        the skeleton a new extension is created from
tools/new-extension.sh           creates a new extension from the template
tools/rest-client/generate.sh    generates the code of the REST API clients
.github/                         workflows, scripts, labeler, Dependabot, JReleaser
```

### The manifest: `extension.yml`

Every extension, whatever its kind and language, has an `extension.yml` at its root. It is the
single source of truth the catalog, CI and release scripts read. Its keys follow the entry schema of
[operaton/operaton-starter](https://github.com/operaton/operaton-starter), so the starter can list
every extension from this repository:

```yaml
id: kafka                  # the folder name, lower-case kebab-case
kind: connector            # plugin | connector | client-sdk
title: "Kafka Connector"
shortDescription: "Produce to and consume from Apache Kafka in BPMN processes."
icon: "🔌"                 # gallery icon, one per kind
buildSystem: maven         # maven | npm | python | go | cargo
compatibility: [2.0, 2.1, 2.2]   # Operaton minors, each verified in CI
since: 2.2                 # first Operaton minor it was built for
status: incubating         # incubating | stable | deprecated
operatonVersion: "2.2"     # the newest minor in compatibility
technologies:              # connectors (required) and optionally others: what it adapts
  - { name: "Apache Kafka", version: "4.4", property: kafka-clients.version }   # version = major.minor of the POM property
tags:                      # { label, category }; "Incubating" (concept) exactly when status is incubating
  - { label: "Java", category: runtime }
  - { label: "Incubating", category: concept }
coordinates:               # what to install
  - { type: maven, groupId: "io.github.kthoms.operaton.connector.kafka", artifactId: kafka-connector }
  - { type: maven, groupId: "io.github.kthoms.operaton.connector.kafka", artifactId: kafka-connector-spring-boot-starter, label: "Spring Boot starter" }
authors:
  - { name: "Karsten Thoms", url: "https://github.com/kthoms" }
license: "Apache-2.0"
documentationUrl: "https://github.com/kthoms/operaton-extensions/blob/HEAD/connectors/kafka/README.md"
```

Required keys: `id`, `kind`, `title`, `shortDescription`, `icon`, `buildSystem`, `compatibility`,
`since`, `status`, `operatonVersion`, `tags`, `coordinates`, `authors`, `license` and
`documentationUrl`, plus `technologies` for a connector. `ext.py manifest-check` (run by `check-structure.sh`) validates all of it:
`operatonVersion` must follow from `compatibility`, each `technologies` version from its POM property (`MAN-12`), the `Incubating` tag from
`status`, `documentationUrl` from the folder, and the coordinates from the build system. A Maven
coordinate has the groupId `io.github.kthoms.operaton.<kind>.<id>` and the
artifactId `<id>-<kind>` or `<id>-<kind>-<suffix>` (`<kind>` is `client` for `java-rest`); any other client has one coordinate of the registry's
type (`npm`, `pypi`, `go`, `crates`, `nuget`, `composer`, `rubygems` or `download`, the last for a file fetched from the release tag, as with `bash`) with a `name`: `{ type: npm, name: "@kthoms/operaton-external-task-client" }`.

The `version` of a coordinate is the latest released version and is absent until the first release.
The release scripts write it, never a contributor
([versioning-and-release.md](versioning-and-release.md#versions)). The version of the build itself is
not in the manifest: it lives where the build tool keeps it (`pom.xml`, `package.json`,
`pyproject.toml`, `Cargo.toml`; Go has none, its version is the tag).

The root `.operaton-starter.yml` is generated by `tools/generate-catalog.py`; it only lists
`include: <ext>/extension.yml` lines, which operaton-starter resolves.

### One Java extension (plugin or connector)

Every Java extension has the same shape. `<kind>` is `plugin` or `connector`, `<name>` is lower-case
kebab-case (`kafka`, `history-cleanup-metrics`).

```
<kinds>/<name>/
  extension.yml                            the manifest
  pom.xml                                  extension aggregator (groupId io.github.kthoms.operaton.<kind>.<name>, artifactId <name>-<kind>-parent): version
  README.md                                user documentation (required sections: conventions/documentation.md)
  CHANGELOG.md                             generated at release time; do not edit by hand
  NOTICE                                   only when code was ported from another project (attribution)
  docs/                                    further user and developer documentation, as needed
  <name>-<kind>/                           the released artifact (jar)
    pom.xml
    src/main/java/io/github/kthoms/operaton/<kind>/<name-without-dashes>/
    src/main/resources/
    src/test/java/...                      unit and engine tests (embedded engine, H2)
  <name>-<kind>-spring-boot-starter/       Spring Boot auto-configuration (STRUCT-7)
  example/                                 a runnable, near-real-world Spring Boot application (never released)
    pom.xml, compose.yaml, README.md, src/main/..., src/test/... (Testcontainers ITs)
```

Rules:

- **Self-contained.** An extension depends on Operaton, on its own third-party libraries and on
  the parent POM, never on another extension in this repository.
- The extension aggregator's parent is `parent/pom.xml`; its modules inherit from the aggregator.
  The aggregator carries the extension's **version**; all its modules share it.
- Released artifacts are **flattened** (`flatten-maven-plugin`, `oss` mode): the published POM has
  no parent, so the parent POM is never released.
- `example/` and the aggregator itself are never deployed (`maven.deploy.skip`).

### One client (external task client)

```
clients/<language>/                 language: js | python | go | rust | dotnet | bash | php | ruby
  extension.yml                     kind: client-sdk, buildSystem: npm | python | go | cargo | dotnet | bash | composer | ruby
  README.md, CHANGELOG.md, NOTICE (when ported), docs/
  <the language's native project>   package.json + src/ (TypeScript, published as @kthoms/operaton-external-task-client),
                                    pyproject.toml + src/ (PyPI operaton-external-task-client),
                                    go.mod (module github.com/kthoms/operaton-extensions/clients/go),
                                    Cargo.toml + src/ (crates.io operaton-external-task-client),
                                    Kthoms.Operaton.ExternalTaskClient.sln + src/ (C#, NuGet Kthoms.Operaton.ExternalTaskClient),
                                    operaton-etc.sh (Bash, a sourced library; no registry, the file of the release tag),
                                    operaton-external-task-client.gemspec + Gemfile + Rakefile + lib/ (Ruby, RubyGems operaton-external-task-client)
                                    composer.json + src/ (PHP, Packagist kthoms/operaton-external-task-client)
  tests/ or the language's test folder   unit tests + integration tests against a real engine
  example/                          a near-real-world worker with compose.yaml starting operaton/operaton
```

A client follows the conventions of its language (formatter, linter, test runner: see
`conventions/clients.md`), the same documentation shape as every extension, and the same
feature set: fetch-and-lock with long polling, complete, handle failure (retries, retry timeout),
handle BPMN error, extend lock, unlock, typed variables (incl. JSON), topic subscriptions with
variable filters, business key / process definition filters, basic and bearer authentication,
configurable max tasks, back-off on errors, graceful shutdown.

### One REST API client

`clients/<language>-rest/` covers the whole REST API, generated with
[OpenAPI Generator](https://openapi-generator.tech) from the `openapi.json` in the official artifact
`org.operaton.bpm:operaton-engine-rest-openapi`. It has the layout of an external task client plus

```
clients/<language>-rest/
  openapi/spec.properties   the pinned document and generator (versions, checksums) and the generated paths
  openapi/config.yaml       the generator's configuration
  openapi/templates/        template overrides (optional)
  openapi/postprocess.sh    text edits after generation (optional)
```

`tools/rest-client/generate.sh <extension>` writes the code, which is committed because the registries
publish from the sources; the `lint` stage of `client-build.sh` fails when it differs from what the
generator produces. `clients/java-rest` is laid out and built like a plugin or connector instead
(`<kind>` = `client`, no starter) and generates its code during the Maven build. The common contract is in
[clients.md](clients.md#rest-api-clients).

The extension aggregator's `<name>` and `<description>` mirror the manifest.

## Build

- Maven, through the wrapper (`./mvnw`: the repository's at its root, and an identical copy at the
  root of every Java extension, see [module-structure.md](module-structure.md#maven-wrapper)). Java 17 bytecode (`maven.compiler.release=17`), built
  and tested on JDK 21 in CI.
- `operaton.version` (parent POM) is the Operaton version an extension builds against by
  default: the latest patch of the newest supported minor. Every extension imports
  `org.operaton.bpm:operaton-bom:${operaton.version}`.
- Build one extension: `./mvnw -B -pl <kinds>/<name> -amd verify` (the aggregator and its modules).
- Build one extension against another Operaton version:
  `./mvnw -B -pl <kinds>/<name>/<name>-<kind> -am verify -Doperaton.version=2.1.6`.
- Formatting: Spotless (Palantir Java Format) checks on `verify`; `./mvnw spotless:apply` fixes.
- `.github/scripts/check-structure.sh` refuses an extension whose manifest or layout deviates.

## Compatibility verification

- `compatibility/operaton-<minor>/pom.xml` pins the **latest patch** of one Operaton minor
  (`x.y.0` included as soon as it exists). Dependabot updates these POMs with **patch updates
  only**, so each one always names the newest patch of its minor.
- A weekly workflow (`compatibility-new-minor.yml`) checks Maven Central and opens a PR adding the
  folder for a new minor. Adding a minor to an extension's manifest `compatibility` is a
  deliberate change in that extension's PR.
- CI builds a matrix per changed extension: one entry per minor in its manifest's
  `compatibility` (on pull requests into `main` only the newest minor and the minors the pull
  request adds or re-pins, see [CI](#ci-buildyml)), each at the version pinned in `compatibility/operaton-<minor>/pom.xml`. The script
  `.github/scripts/compat-matrix.sh` produces it. Java extensions run their tests with
  `-Doperaton.version=<v>`; clients run their integration tests against the Docker image
  `operaton/operaton:<v>` (env `OPERATON_VERSION`, `OPERATON_URL`).
- A minor that fails is either fixed or removed from the manifest's `compatibility` in the same PR. A
  version that is not verified is never claimed.

## Branches

| Branch | Purpose |
|---|---|
| `main` | integration and the line minor releases are started from (every feature PR targets it, it is the default branch, and the workflow `Release` runs from it); a merge into it releases nothing by itself |
| `feature/*` | one piece of work |
| `release` | the one patch branch: every released extension at its latest released minor line, at the next patch `-SNAPSHOT` (e.g. `connectors/kafka` at `1.3.1-SNAPSHOT` after `1.3.0`); the shared tree as of the latest minor release |

**Trade-off accepted when `develop` was removed (2026-12):** there is no longer a human-merged
promotion PR between a feature/Dependabot PR and `main`. Previously such a PR got (a) the full
Operaton-minor compatibility matrix as a pre-merge gate and (b) a full release dry run
(`release-check.yml`: JReleaser validation, signing, npm/cargo/nuget dry-run publishes, the gem built by `pack-rubygems`) before code
reached the release-start branch. Now the full matrix runs only **after** a PR merges (on push to
`main`, see [CI](#ci-buildyml)), and nothing in `release.yml` checks that push's build status
before a release runs from that commit — a release can start from a `main` whose own push build is
still running or red. This is an accepted gap, not an oversight: PRs into `main` stay
newest-minor-only even when they touch the release pipeline itself.

Auto-merge (Dependabot) and agent PRs (ship) now also merge straight into `main`, the branch the
monthly schedule releases from unattended with the `release` environment's real publishing
secrets — previously every such change crossed the same human-merged `develop`→`main` promotion PR.
This is accepted as-is (it matches the existing autonomy model: agents already build and release
extensions autonomously) and written down here so it's on the record. See also the Secrets section
below.

## CI (`build.yml`)

- Runs on pull requests to `main` and `release`, and on pushes to both.
- `.github/scripts/changed-extensions.sh [--skip-build-marker] [--cap <threshold> <sample>] <base> <head>` lists the extensions whose tree changed.
  A change to `parent/`, `compatibility/`, the root `pom.xml`, the Maven wrapper, the build
  workflow or a script the build runs (`lib.sh`, `mvn-retry.sh`, `client-build.sh`,
  `operaton-engine.sh` and the three matrix scripts) selects **all** extensions. A change to an
  aggregator (`plugins/pom.xml`, `connectors/pom.xml`, `clients/pom.xml`) that only adds or removes
  `<module>` lines, as registering a new extension does, selects just those extensions; any other
  change to one selects every extension it builds. A change to the root `pom.xml` that only adds or
  removes `<module>tools/<name></module>` lines (a shared tool joining the reactor) selects nothing by
  itself (a tool that no extension depends on is then built by no job). A registered module whose folder
  (or, for an extension, its `extension.yml`) does not exist fails the selection. A change to
  `tools/bridge-generator/` selects the bridge plugins (`plugins/*-bridge`), a
  change to `tools/rest-client/` the REST API clients it generates (Markdown there selects nothing,
  except under `src/`). The bridges' shared generator is registered once in the root `pom.xml`; a
  bridge's build job builds, tests and installs it first (`-pl tools/bridge-generator -am install`), then
  builds the bridge alone, so no job builds another bridge. A change of
  documentation or metadata only selects none: Markdown files and an extension's `docs/` folder
  (outside `src/`), `extension.yml` when `id`, `kind`, `buildSystem` and `compatibility` are
  unchanged, and the release, manifest and catalog tooling.
- Every run: the catalog check, the tests of the scripts (`.github/scripts/test_ext.py`) and the
  structure check (`.github/scripts/check-structure.sh`) of **every** extension, a few seconds.
  On pull requests into and pushes to `release`, the structure check runs with `--since <base>`
  (`lib.sh structure_since`: for a pull request the current tip of `release` it merges into, the
  first parent of the checked-out merge commit, not the possibly older `pull_request.base.sha`; for
  a push the commit before it): a deviation the extension already had at the base is a warning, and only the
  deviations the change introduces fail, because the extension folders there stay at their
  released states, which predate rules added later (such as the per-extension
  [Maven Wrapper](module-structure.md#maven-wrapper)). Everywhere else (and on `release` when the
  base is unknown or empty, or for an extension the change adds) every deviation fails. A baseline
  run that does not complete (a crash of the check or of a helper) fails the check.
- One job per (extension, Operaton minor): unit and engine tests of the extension's artifact
  modules. **On pull requests into `main`: the newest declared minor plus every minor the pull
  request adds to `compatibility` or whose `compatibility/operaton-<minor>/` pin it changes. Every
  declared minor on pull requests into `release`, on every push to `main` or `release`, and on
  manual runs** (see the accepted CI-depth trade-off under [Branches](#branches): a release is not
  itself gated on a green push build). One job per changed extension at
  the default version: the full extension including `example/` (Testcontainers ITs, Docker
  available on the runner).
- A final `build-result` job is the single required check.
- **Wide changes build a sample (an accepted gap).** When a change selects more than 10 extensions
  (a change to `parent/`, `compatibility/`, `build.yml`, a build script, or many extensions at once),
  `changed-extensions.sh --cap 10 3` keeps 3 of them, spread evenly over the sorted list from an
  offset taken from the head commit id, so that successive wide changes build different ones. Every
  selected extension runs once per declared minor, and GitHub refuses a matrix of more than 256 jobs:
  every extension at its declared minors (310 jobs, December 2026) once left the `compat` job
  unstarted and `build-result` red. The extensions left out are named in a `::warning::` of the
  changes job and are not built by that run, nor later unless a change selects them again: an
  extension that does not change stays unverified against that shared change. A release still runs the tests of what it
  releases, but only at the default Operaton version (`release-extension.yml`: `deploy`), not at
  every declared minor.
- **`[skip-build]`** in a pull request's title (or in a pushed head commit's message, so the squash
  commit of such a pull request skips too) asks to skip the extension builds (`compat`, `full`) of a
  license-header change. It is honoured only when every changed file that would select a build
  qualifies under `.github/scripts/comment_only.py`, an allowlist: the file is modified (not added,
  deleted, renamed, a mode change, binary, non-UTF-8, a symlink or generated REST client code), of
  an allowlisted type (Java, Kotlin, Groovy, C#, Go, Rust, JS/TS: `//` and `/* */`; XML, BPMN, DMN,
  POMs, `.csproj`, XSL, SVG: `<!-- -->`; YAML, TOML, GraphQL, properties,
  shell, Python, ServiceLoader and Spring `.imports` files: `#`; any other type does not qualify),
  its prologue (byte order mark, shebang or XML declaration line) is unchanged, every line of its
  leading comment block holds only printable ASCII and tabs (no hidden line terminator, no Unicode
  whitespace), and everything from
  its first line that is neither blank nor a whole-line comment to the end of the file is
  byte-identical, so only the leading comment block changed. Comment-like code ends that block and
  so cannot change: doc comments (`/**`; Rust `///` `//!` `/*!`; C# `///`), Go `//go:` and
  `// +build`, TypeScript `/// <reference>` and `// @ts-`, MySQL `/*!` and Oracle `/*+`. The block
  itself must have no line ending in a backslash, no nested block comment or XML comment holding
  `--`, no `\u` escape (Java, Kotlin, Groovy), the same tool directives (`eslint`, `noqa`,
  `shellcheck`, `Code generated`, an encoding cookie, …: a denylist) in the same order, a Python
  encoding declaration on the same line, in Go a blank line before the package clause, and no added
  line with trailing whitespace. Any other file, or a failure of the check itself, makes the marker
  be ignored (a `::warning::[skip-build] ignored: <file> <reason>` per file, or one error line when
  the check fails) and the run builds as without it. What the check does not guarantee: that no
  tool reads the header text. An HTML template copies a leading comment into its rendered output, a
  test that compares a resource byte for byte sees the new header, and the linters and formatters
  the skipped build would run (Spotless, gofmt, ruff, clippy, a header-format or line-length check)
  are not run, so a header one of them rejects surfaces in the next build of that extension, after
  the merge. Manual runs build everything regardless. The `changes` job (catalog, script tests,
  structure check) always runs and `build-result` stays the required check: it is green with the
  builds skipped and red when detecting the changes fails. Set the marker before the run starts:
  editing the title does not start a run, and a re-run sees the title it started with.

## Release

Tags: `<kinds>/<name>/v<version>` (e.g. `connectors/kafka/v1.3.0`, `clients/go/v1.0.0` — which
is also the tag form Go requires for a module in a subfolder). Versions follow SemVer; a
`main` POM always holds the **next minor** as `-SNAPSHOT`, the `release` branch the next patch.

`release.yml` (workflow `Release`) is the only release entry point: a manual dispatch, or the
monthly schedule (`0 4 1 * *`), which runs a real "Patch Release All" release directly (`main` is
the default branch, already admitted into the `release` environment, so no dispatch indirection is
needed). Pushing to `main` releases nothing by itself. Inputs: `extension` (one or more paths
such as `connectors/jdbc plugins/history-cleanup-metrics`, separated by spaces or commas,
duplicates dropped, anything else refused; empty for all), `kinds` (`all`, `java` = plugins and
connectors, `clients` = `clients/`, `java-rest` included: filters the selection made when `extension` is empty, ignored otherwise),
`patch_release_all` and `dry_run` (default `true`). Several extensions go in one run: separate
dispatches would queue in the one concurrency group, where GitHub keeps one pending run and cancels
the others. `.github/scripts/release-targets.sh` decides from the branch the run was started on
("Use workflow from"): `main` is a minor release, `release` a patch release of `extension` (or of
every patch candidate when `extension` is empty), `main` with "Patch Release All" a patch release of
every patch candidate on `release`. A patch candidate is an extension on `release` that has a tag of
its line (the `major.minor` of the version in its build file; Go: of its highest tag), is in the
state the last update of `release` left after that tag (its build file holds the next patch
development version of the tag, e.g. `0.1.1-SNAPSHOT` / `0.1.1.dev0` (ruby: `0.1.1.pre`) after `0.1.0`; Go, which has no
version file: its `CHANGELOG.md` is the tag's), and changed since that tag; an extension `release`
carries without ever having been released is never one. An extension with a tag of its line in any
other state (its release's update of `release` failed) is skipped with a warning, and refused when
named explicitly, with the hint to re-run that update. Any other branch is refused. A run on
`release` uses that branch's own copy of `release.yml` (taken from `main` at every minor release).
A run whose extension has no changes since its last tag (of its line) is refused, and so is a patch
of an extension without a tag of its line (on `main` an extension without a tag counts as changed).
Real releases share one concurrency group, so a run detects what to release only after the previous
one finished; dry runs and the scheduled run get their own, so they never displace a pending real
release.

The update of `release` is one job of `release.yml`, "Update release", after all release jobs of
the run (also when some failed): for every extension whose release finished (its tag and its GitHub release exist; lib.sh release_finished) it
applies, one commit per extension on one checkout, `release-git.sh sync` (minor) or `release-git.sh
bump` (patch), and pushes once (`.github/scripts/release-branch.sh`). The push goes over SSH with
the deploy key `DEVELOP_DEPLOY_KEY` (the bypass actor of the "Protect branches" ruleset, also used
for `main`, its name historical), because `release` requires pull requests and `build-result`, which the
`GITHUB_TOKEN` cannot bypass. A rejected push because `release` moved is retried from the refetched
branch, applying everything again (up to 5 attempts); any other push failure fails at once with
git's error. A push by the deploy key starts `build.yml` on `release`, so the synced tree is built
and tested against every declared Operaton minor of every extension on it. **Recovery**: when the
job fails (or the run stopped before it), fix the cause and use "Re-run failed jobs" on that run:
the update is recognised by tags and GitHub releases and idempotent.

### SBOM (CycloneDX)

Every release ships a CycloneDX SBOM (JSON, schema 1.6) of the extension, made the way
operaton/operaton makes its own (`.devenv/scripts/build/build-sbom.sh` there), at release time
only: nothing is committed and nothing runs on a POM change. `release-extension.yml` runs
`.github/scripts/sbom.sh` after the build and the release tag, before the tag is pushed; the result,
`<kinds>-<name>-<version>.cdx.json`, is attached to the extension's GitHub release by JReleaser
(signed and checksummed for Java extensions, checksummed for clients; a missing file fails the
release). Java extensions also deploy one SBOM per published module to Maven Central,
`<artifactId>-<version>-cyclonedx.json` (the `release` profile of `parent/pom.xml`). A dry run and a
release check keep the SBOM in the run's artifacts.

**Patch releases** run the `sbom.sh` of the branch they check out. `release` has it once its shared
tree has it: at the next minor release, or earlier through the same change opened as a pull
request into `release` (see "`release` is never merged with `main`" below). Until then, a patch
release started from `main` (Patch Release All, the monthly schedule) fails at the SBOM step with
an error that says so, before its tag is pushed; one started from `release` runs `release`'s own
workflow, which makes no SBOM.

The SBOM lists what a user of the released artifacts gets at runtime; test and development
dependencies are left out:

| build | generator | test/dev dependencies are left out by |
|---|---|---|
| maven | `cyclonedx-maven-plugin` `makeAggregateBom` (`parent/pom.xml`) | `includeTestScope=false`; only the modules the release staged (no example) |
| npm | `npm sbom` | `--omit dev` |
| python | `cyclonedx-py environment` | a virtual environment with the package's runtime dependencies only |
| cargo | `cargo-cyclonedx` on a consumer crate | a path dependency's dev-dependencies are never resolved; pruned to what `cargo tree` resolves |
| go | `cyclonedx-gomod mod` | test imports are not followed |
| dotnet | CycloneDX .NET tool | the `src/` project only, `--exclude-dev` |
| composer | trivy on `composer.lock` | `require-dev` is never included |
| ruby | trivy on a lockfile resolved from the gemspec alone | the Gemfile's groups are never resolved |
| bash | the script itself | nothing is bundled (curl and jq come from the machine) |

Maven's `provided` dependencies stay in the SBOM: a plugin built against the Operaton engine lists
the engine (and Spring Boot, for a starter) at the version the release was built and tested
against, although the consumer's engine supplies them at run time, at the consumer's own version
of a declared minor. Dependency-Track therefore reports their findings against the build version.

Then `sbom.sh` checks every SBOM and fails the release on any problem (`.github/scripts/sbom_check.py`,
tested by `test_sbom_check.py`):

- the build files carry the release version (Go: the release commit carries the tag
  `<ext>/v<version>`), and the SBOM's root component has it, with the extension's own purl (Maven:
  the extension's groupId and its reactor root, `<name>-<kind>-parent`, which is not deployed itself;
  the others: the package name of the package's manifest);
- no component is a test/dev-only dependency as the build tool itself reports them (Maven: reached
  only through test-scoped paths of a deployed module, from the verbose dependency tree; npm and
  composer dev packages; the Python dev extras; Cargo dev-dependencies; Go test imports; the .NET
  test projects; the Ruby Gemfile groups). A test library an extension needs at runtime
  (`plugins/mockito-helpers` needs Mockito and JUnit) is a runtime dependency and stays: only the
  scope decides, never the name;
- every runtime dependency the build tool resolves is a component (Maven: every staged module), so
  an empty or truncated inventory fails, and every component has a purl;
- there is no `vulnerabilities` section (an SBOM is an inventory: findings frozen at release time go
  stale, and trivy's rating methods make Dependency-Track reject the whole document,
  operaton/operaton#3855);
- the CycloneDX CLI validates it against the schema; for Maven, each per-module SBOM the release
  staged for Central passes the same checks;
- making it changed no file of the working tree.

Tool versions: the CycloneDX Maven plugin and `maven-dependency-plugin` in `parent/pom.xml`; the
others in `tools/sbom/` (`requirements.in`, compiled with hashes into `requirements.txt` and
installed with `--require-hashes`; `go.mod` and `go.sum`; `.config/dotnet-tools.json`; and the trivy
and CycloneDX CLI images, by digest, in `Dockerfile`, which is never built), all kept current by
Dependabot on `main` and never auto-merged (no pull request build runs them; a release check
does); `cargo-cyclonedx` is pinned in `sbom.sh` and updated by hand.

**OWASP Dependency-Track**: create a project per extension (name `<kinds>/<name>`, version the
release version) and upload the `.cdx.json` from the GitHub release (UI: *Components → Upload
BOM*, or `PUT /api/v1/bom` with `projectName`, `projectVersion`, `autoCreate` and the base64
document, with an API key whose team has `BOM_UPLOAD`, and `PROJECT_CREATION_UPLOAD` for
`autoCreate`). When the SBOM was introduced (#508), one SBOM of every build kind was imported into
Dependency-Track 4.14.8, each with every component listed.

### Minor releases (`Release` run from `main`)

1. Detect the extensions to release: the given extensions (each refused when unchanged since its
   last tag), or, when empty, every extension of `kinds` whose tree changed since its last tag (an
   extension without a tag is new and is released).
2. For each, in a matrix, call the reusable `release-extension.yml`:
   1. set the release version (the `-SNAPSHOT` dropped), build, test, deploy the artifact modules
      into `<extension>/target/staging-deploy`;
   2. write the changelog (`git log` of the extension's folder since its previous tag, Conventional
      Commits grouped) to `CHANGELOG.md` and as the JReleaser external changelog;
   3. record the version as the released version in the install metadata (`release-metadata.sh`:
      the `version` of the `coordinates` in `extension.yml`, the `<version>` of the extension's own
      `<dependency>` blocks and its `<artifactId>-<version>.jar` names in its Markdown files, and the
      README catalog); commit the release version on a detached HEAD, tag it, run JReleaser (`full-release`: GitHub
      release + Maven Central deploy, signed). Clients publish with their registry's own tooling
      instead of the Maven Central deploy (PyPI trusted publishing, `cargo publish`; Go needs only
      the tag; npm: see [npm packages](#npm-packages-publish-npmyml)), and JReleaser creates only the
      GitHub release.
3. The job "Update release" updates `release` (`release-git.sh sync`, per released extension):
   start from `origin/release` (from the first released tag when the branch does not exist yet)
   and take from the tag (a) the extension's folder, set to the next patch `-SNAPSHOT`, (b)
   everything outside the extension folders (`parent/`, `compatibility/`, the root and aggregator
   POMs, `.github/`, `docs/`, `README.md`, ...; files deleted at the tag are deleted) and (c) every
   extension folder `release` does not have yet (carried as it is, unreleased); the other
   extensions' folders on `release` stay as they are. Commit `chore(release): <ext> <version> on
   release (next <next>)`; one push for the run. The trees are read with `git ls-tree -z`, so any
   file name is carried as it is.
   - **A new minor ends the patches of the older line.** When the extension's folder on `release`
     differs from the last tag of the line it held (patch commits or Dependabot updates never
     released), `sync` replaces them and prints a warning naming the extension and the commits
     (`git log --oneline <last-tag>..release -- <ext>`). Release a pending patch before the next
     minor.
   - **Trade-off of the single branch:** the shared files on `release` (`parent/`,
     `compatibility/`, `.github/`, the aggregator POMs) are those of the latest minor release of
     any extension, so the older patch lines of the other extensions build with newer shared files
     (the push build checks it), and a fix made only to a shared file on `release` is lost at the
     next minor release. Tooling fixes on `main` reach `release` only with the next minor
     release. An extension deleted on `main` stays on `release` (and a patch candidate) until it
     is removed there by hand.
   - **`release` is never merged with `main`.** A merge would bring unreleased
     changes of every extension into its patch line. The shared tree on `release` equals that of
     the latest minor release tag, so its CI runs the tests of that tag against extension folders
     at their released states: a test in the shared tree (`.github/scripts/test_*.py`,
     `tools/**/tests`) must hold for any set of extension folders, never assert a count or a file
     that only `main` has. When a shared-file fix is needed on `release` before the next minor
     release (for example a test that fails there and blocks Dependabot pull requests), the
     maintainer opens the same change as a pull request into `release` once it is on `main`;
     the next sync takes the identical file from the tag.
4. A final job commits, on `main`, each released extension's next minor `-SNAPSHOT` and its
   released version in the install metadata (`release-metadata.sh --if-newer`).

### Patch releases (`Release` run from `release`, "Patch Release All", monthly)

Run from `release` with `extension` set (one or more), it releases those extensions (each refused
when it has no tag of its line, is not in the state the last update of `release` left, or has no
changes since that tag); with `extension` empty, and with "Patch Release All" (from `main`,
`extension` empty, also dispatched monthly), it releases every patch candidate of `kinds` on
`release`. Each calls `release-extension.yml` for `release`: release the patch version and tag it.
The job "Update release" then sets each released extension on `release` to its next patch
`-SNAPSHOT` (`release-git.sh bump`), recording the released version in the install metadata on the
branch (which lacks the release commit). A final job records the newest released version on
`main` too, only when it is newer than the one `main` already records.

### Migration to the single `release` branch (once, 2026-12-06)

Git cannot hold a branch `release` next to branches under `release/`, so the order was:

1. delete `release/connectors/s3/0.1.x` (this closes its open Dependabot pull requests);
2. create `release` from that branch's tip (done by the maintainer on 2026-12-06), so the released
   s3 0.1.x line is on it;
3. in every clone, `git fetch --prune`: a clone that still holds
   `refs/remotes/origin/release/connectors/s3/0.1.x` cannot fetch `origin/release` until it is
   pruned.

### npm packages (`publish-npm.yml`)

An npm account with two-factor authentication needs a one-time code for every publish, and a code
lives about 30 seconds: it cannot be typed when a release starts, because the build, the tests and
the tag come first. So a release of an npm client (`release.yml`) builds, tests, tags and creates the
GitHub release, and publishes nothing to npm (its `publish-npm` job is a dry run). The package is
published afterwards by `publish-npm.yml`, started by hand from `main` (or `release`) with the extension (chosen from a list with nothing preselected: a new npm client is added to the workflow's `options`), the released version, the id of the release run and a fresh code from the
authenticator app. It builds nothing: it downloads the package the release run built, tested and tagged
(its artifact, kept 30 days), checks it against the tag's GitHub release, and runs
`npm publish --access public --ignore-scripts --provenance` with the code, so no repository code runs
where `NPM_TOKEN` and the code are present and the code is used seconds after the dispatch. Its `dry_run`
input (default `true`) needs no code. The release run's summary names the values to enter. Patch releases
of an npm client (including "Patch Release All") are published the same way: the release run is tied to
the tag by its head commit being the tag's parent, or, for a patch released from another commit (a
"Patch Release All" run on `main`, or a run on `release` that moved between the dispatch and the
job's checkout), by its successful jobs `Release <extension>` and `Released <extension>` for that
extension (only a real release has the latter), the tag's parent being on `release` and the release
commit being made during the run.

### Secrets

`GPG_PUBLIC_KEY`, `GPG_PRIVATE_KEY`, `GPG_PASSPHRASE`, `MAVENCENTRAL_USERNAME`,
`MAVENCENTRAL_PASSWORD`, `CARGO_REGISTRY_TOKEN`; PyPI uses trusted publishing (no secret). They are
secrets of the `release` environment, which only `main` and `release` may use, so no run from
another branch can read them; releases and dry runs run in it, a manual release-check dispatch in the
secret-less `release-check` environment with a throwaway signing key. A real release whose secrets
are missing fails. `DEVELOP_DEPLOY_KEY` (environment `release`, its name historical) is the private key of a deploy key
with write access in the bypass list of the "Protect branches" ruleset: the jobs "Update release"
and "Record on main" of `release.yml` push `release` and `main` with it. `NPM_TOKEN` is a secret
of the same environment, read by `publish-npm.yml` only; the token belongs to the npm account that
publishes and needs no 2FA bypass, because the code is typed at the run. Every release workflow has
a `dry_run` input. `main` and `release` are protected by the "Protect branches" ruleset (no
deletion, no force push, pull requests and `build-result` required), and the environment admits no
other branch, so no other branch can run an edited `release.yml` with the secrets. **This no longer
describes the whole threat model on its own** (see the accepted trade-off under
[Branches](#branches)): a PR that edits `release.yml` or `.github/scripts/release*` itself can now
merge into `main` through ordinary autonomous ship/auto-merge, with no release dry run and no human
promotion step in between, and runs with these secrets at the very next dispatch or monthly
schedule.

## Dependency updates (Dependabot)

- `main`: Maven updates (minor and patch) for `parent/`, every Java extension and its example, as
  **one pull request per library** across all of them (`group-by: dependency-name`); npm, pip, gomod,
  cargo, nuget and bundler updates for each client; GitHub Actions updates.
- `compatibility/*`: patch updates only (keeps each minor on its latest patch).
- `release`: static entries (Maven for `parent/`, the Java extensions and their examples, grouped
  per library; npm, pip, gomod, cargo, nuget and bundler for the clients and their examples), minor and patch
  updates only (major excluded); `compatibility/*` patch updates only. No GitHub Actions entry:
  `.github/` on `release` is replaced from the tag at every minor release. Nothing is added per
  release. Only the Maven updates are auto-merged on `release` (as on `main`); the client and
  `compatibility/*` pull requests need a human look, because the monthly "Patch Release All"
  publishes what lands on `release`. Updates to the shared files (`parent/`, `compatibility/*`)
  merged only into `release` are replaced at the next minor release (see the trade-off above).
- `auto-merge.yml` merges Dependabot PRs and agent PRs that match `.github/auto-merge.config.yml`
  once every check is green and no review thread is open.

## Workflow security

All workflows pin actions by commit SHA, use least-privilege `permissions`, never check out PR
heads in `pull_request_target`, and pass `${{ }}` values through `env:`; `zizmor-check.yml` audits
every workflow change.
