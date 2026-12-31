# Module structure

The tree is defined in [repository-design.md](repository-design.md#layout). This document fixes
names and the rules that go with it.

## Naming

`<kind>` is `plugin` or `connector`; `<kinds>` is its plural (`plugins`, `connectors`); `<name>` is
lower-case kebab-case, starting with a letter (`kafka`, `history-cleanup-metrics`).

| Item | Pattern | Example (`connector`, `kafka`) |
|---|---|---|
| Folder | `<kinds>/<name>/` | `connectors/kafka/` |
| groupId (all modules of the extension) | `io.github.kthoms.operaton.<kind>.<name>` | `io.github.kthoms.operaton.connector.kafka` |
| groupId of the shared parent, the root aggregator and the compatibility pins | `io.github.kthoms.operaton.extensions` (pins: `.compatibility`) | `io.github.kthoms.operaton.extensions:operaton-extensions-parent` |
| Aggregator artifactId | `<name>-<kind>-parent` | `kafka-connector-parent` |
| Artifact (released) | `<name>-<kind>` | `kafka-connector` |
| Starter (released, `STRUCT-7`) | `<name>-<kind>-spring-boot-starter` | `kafka-connector-spring-boot-starter` |
| Module folder | the artifactId | `connectors/kafka/kafka-connector/` |
| Java package | `io.github.kthoms.operaton.<kind>.<name without dashes>` | `io.github.kthoms.operaton.connector.kafka` |
| Package for `history-cleanup-metrics` | | `io.github.kthoms.operaton.plugin.historycleanupmetrics` |
| Tag | `<kinds>/<name>/v<version>` | `connectors/kafka/v1.3.0` |
| Property prefix | `operaton.extensions.<kind>.<name>.` | `operaton.extensions.connector.kafka.` |

Sub-packages (`...kafka.internal`, `...kafka.config`) are free. Types in a package named
`internal` are not API and may change in any release.

**Exception, `*-bridge` plugins** (`plugins/cibseven-bridge` and its siblings): a bridge may have a
second package root, the mirrored platform's own packages (for example `org.cibseven.bpm.engine`), for
facade types only: the declarations of the foreign API that the bridge jars contain so that unchanged
foreign extensions link against them. Everything else (wiring, adapters, conversions) stays in the
extension's own package `io.github.kthoms.operaton.plugin.<name without dashes>`. Every file in a
foreign package says in its header where it is derived from, and the extension's `NOTICE` carries the
attribution.

## Clients

A client lives in `clients/<language>/` (`js`, `python`, `go`, `rust`, `dotnet`, `bash`, `php`, `ruby`), is not part of the Maven
reactor, and has the manifest `kind: client-sdk`. Its native project and package names:

| Language | Project | Published as |
|---|---|---|
| `js` | `package.json`, TypeScript | npm `@kthoms/operaton-external-task-client` |
| `python` | `pyproject.toml` | PyPI `operaton-external-task-client` |
| `go` | `go.mod` | module `github.com/kthoms/operaton-extensions/clients/go` |
| `rust` | `Cargo.toml` | crates.io `operaton-external-task-client` |
| `dotnet` | `Kthoms.Operaton.ExternalTaskClient.sln`, C# | NuGet `Kthoms.Operaton.ExternalTaskClient` (namespace `Kthoms.Operaton.ExternalTaskClient`) |
| `bash` | `operaton-etc.sh` (a sourced library), Bash | no registry: the file `operaton-etc.sh` of the tag `clients/bash/v<version>` |
| `ruby` | `operaton-external-task-client.gemspec`, `Gemfile`, `Rakefile`, Ruby | RubyGems `operaton-external-task-client` (module `Operaton::ExternalTaskClient`) |
| `php` | `composer.json`, PHP (PSR-4 namespace `Kthoms\Operaton\ExternalTaskClient`) | Packagist `kthoms/operaton-external-task-client` |

The clients of the whole REST API, generated from Operaton's OpenAPI document, live in `clients/<language>-rest/`:

| Client | Project | Published as |
|---|---|---|
| `java-rest` | Maven, in the reactor (`clients/pom.xml`), laid out like a Java extension with `<kind>` = `client`: `java-rest-client/`, package `io.github.kthoms.operaton.client.javarest` | Maven Central `io.github.kthoms.operaton.client.java-rest:java-rest-client` |
| `js-rest` | `package.json`, TypeScript | npm `@kthoms/operaton-rest-client` |
| `dotnet-rest` | `Kthoms.Operaton.RestClient.sln`, C# | NuGet `Kthoms.Operaton.RestClient` (namespace `Kthoms.Operaton.RestClient`) |
| `python-rest` | `pyproject.toml` | PyPI `operaton-rest-client` (module `operaton_rest_client`) |
| `rust-rest` | `Cargo.toml` | crates.io `operaton-rest-client` |

Per-language rules: [clients.md](clients.md). Self-containment, `example/` and the README shape
apply as for Java extensions; the version lives in the language's project file (Go: the tag; Bash: the line `ETC_VERSION="<version>"` of `operaton-etc.sh`; Ruby: the line `VERSION = "<version>"` of `lib/operaton/external_task_client/version.rb`).

## Modules of a Java extension

| Module | Released | Contains |
|---|---|---|
| `<kinds>/<name>/` (aggregator) | no | version, compatibility, metadata, module list |
| `<name>-<kind>` | yes | the plugin or connector, usable with a plain engine |
| `<name>-<kind>-spring-boot-starter` | yes | auto-configuration and property binding only; no logic |
| `example/` | no | runnable Spring Boot application, see [examples.md](examples.md) |

Every connector, and every plugin that registers a plugin class in an application's engine, has a
starter (`STRUCT-7` in [extension-guidelines.md](extension-guidelines.md#structure-struct)); a library
called from code (`clients/java-rest` too) or a test helper has none, and its README says why. The starter depends on the artifact; the artifact never depends on
Spring Boot.

## Maven Wrapper

Every Java extension has its own Maven Wrapper at its root: `mvnw`, `mvnw.cmd` and
`.mvn/wrapper/maven-wrapper.properties`, identical copies of the repository's wrapper. The extension
and its example are built and run from the extension's folder with `./mvnw` (`cd connectors/kafka`,
`./mvnw verify`), so no command needs a relative path such as `../../../mvnw`. Commands that span
the repository keep using the root wrapper from the repository's root
(`./mvnw -B -pl connectors/kafka -amd verify`).

`tools/new-extension.sh` adds the wrapper to a new extension. After the root wrapper changes,
`tools/sync-maven-wrapper.sh` copies it into every Java extension;
`.github/scripts/check-structure.sh` fails for a copy that is missing, differs from the root
wrapper or is not executable. On `release`, extensions released before this rule have no wrapper;
the check there fails only for what a change breaks (see
[CI](repository-design.md#ci-buildyml)), so an extension released with a wrapper keeps it. Clients use their language's own tooling and have no Maven Wrapper.

## Manifest and metadata

Every extension, of every kind, has an `extension.yml` at its root with `id`, `kind`, `title`,
`shortDescription`, `icon`, `buildSystem`, `compatibility`, `since`, `status`, `operatonVersion`,
`tags`, `coordinates`, `authors`, `license` and `documentationUrl`, plus `technologies` for a connector (schema and meaning:
[repository-design.md](repository-design.md#the-manifest-extensionyml)). The catalog, CI and
release scripts read it. The aggregator POM keeps only the version, `<name>` and `<description>`,
which mirror the manifest (`title`, `shortDescription`). The description is one short sentence starting with a verb
("Publishes process events to Kafka").

## Self-containment

An extension depends on Operaton, its own third-party libraries and the parent POM; never on
another extension. Shared code is copied, not shared. The same holds for `example/`: it depends
on the extension's own artifact and nothing else from this repository.

## What is released

Released: the artifact modules (the artifact and its starter), flattened, with sources and
Javadoc jars; for a client, its package on its registry. Not released: the root and parent POMs, aggregators, `compatibility/`,
`example/`, `docs/`, `tools/`. These carry `maven.deploy.skip` where they are Maven modules.
`CHANGELOG.md` is generated at release time and never edited by hand.
