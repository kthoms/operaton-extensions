# Clients

Clients are external task clients for languages other than Java. They talk to the engine's REST
API (fetch-and-lock). Layout and manifest: [repository-design.md](repository-design.md#one-client-external-task-client);
naming and packages: [module-structure.md](module-structure.md#clients). Documentation shape,
example and compatibility rules are the same as for Java extensions
([documentation.md](documentation.md), [examples.md](examples.md), [compatibility.md](compatibility.md)),
with the differences below.

## Toolchains

| | JavaScript/TypeScript (`js`) | Python (`python`) | Go (`go`) | Rust (`rust`) | C# (`dotnet`) | Bash (`bash`) |
|---|---|---|---|---|---|---|
| Version | Node 22+ | Python 3.10+ | Go 1.23+ | stable, edition 2021 | .NET 8 (LTS) | Bash 4.3+, curl, jq 1.7+, procps |
| Project | `package.json`; ESM and CJS build | `pyproject.toml`, hatchling, `src/` layout | `go.mod` | `Cargo.toml` | `*.sln`, `src/<Package>/*.csproj`, version in `Directory.Build.props` | `operaton-etc.sh`, a sourced library (version line `ETC_VERSION`) |
| Format | prettier | `ruff format` | `gofmt` | `rustfmt` | `dotnet format --verify-no-changes` | none (shellcheck covers style) |
| Lint | eslint | `ruff check`; mypy optional | `go vet` | `clippy -D warnings` | build with warnings as errors, nullable enabled | `shellcheck -x` |
| Tests | vitest | pytest | standard `testing` | `cargo test` | xUnit; integration tests carry `[Trait("Category", "Integration")]` | bats-core 1.11.1 (`tests/unit`, `tests/integration`) |
| Style | strict TypeScript | type hints on the public API | `context.Context` first parameter on blocking calls | `tokio` async, `reqwest` | `async`/`await` with a `CancellationToken` on blocking calls, `System.Net.Http` | `set -euo pipefail` in scripts, library functions prefixed `etc_`, no global side effects on source except definitions |
| Registry | npm | PyPI | tag only | crates.io | NuGet | tag only (GitHub release) |

Format and lint checks must pass in CI; fix formatting with the formatter, not by hand.
Every source file carries the license header (as a comment, in the language's style) as in
[coding.md](coding.md#license-header). The fail-loudly rule applies: raise or return errors with
context, never swallow them, no placeholder results; stubs raise "not implemented: …".

## Common feature set

Every client implements the feature list in
[repository-design.md](repository-design.md#one-client-external-task-client): fetch-and-lock with
long polling, complete, handle failure, handle BPMN error, extend lock, unlock, typed variables
(including JSON), topic subscriptions with variable filters, business key and process definition
filters, basic and bearer authentication, configurable max tasks, back-off on errors, graceful
shutdown. A feature missing in one language is a bug or an entry in its README's `## Usage`
limitations, not a silent gap.

## Common API shape

Names follow each language's conventions (`snake_case`, `PascalCase`, …); the shape is the same.

| Concept | Shape |
|---|---|
| Client and configuration | `Client(config)`: base URL, authentication, worker id, max tasks, lock duration, long-polling timeout, back-off |
| Subscription | `subscribe(topic, handler, options)`; options: lock duration, variables to fetch, filters |
| Handler | receives the task and a task service |
| Task service | `complete(variables)`, `handleFailure(message, details, retries, retryTimeout)`, `handleBpmnError(code, message, variables)`, `extendLock(duration)`, `unlock()` |
| Variables | typed values (string, number, boolean, JSON, ...); no implicit conversion that loses the type |
| Lifecycle | `start()` and `stop()`; stop finishes tasks in flight |

A handler that throws or returns an error leads to `handleFailure` with context; the client never
drops a locked task silently.

## Tests

- Unit tests need no engine.
- Integration tests run against a **real engine**: they read `OPERATON_URL` (base URL of the
  engine) and `OPERATON_VERSION` (the image tag, `operaton/operaton:<version>`). Locally and in
  CI the engine is started from that image: with Testcontainers where the language has it,
  otherwise by a container the test or script starts, or `compose.yaml`. CI runs one job per minor
  in `compatibility` (pull requests into `develop`: the newest minor and the minors they add or
  re-pin).
- A toolchain that is not installed locally (Go, Rust, ...) runs from its official Docker image
  (`golang:1.x`, `rust:1`, `mcr.microsoft.com/dotnet/sdk:8.0`; bash: bats-core and shellcheck on any Linux image), with the worktree mounted and a named cache volume; CI uses the native
  `setup-*` actions.
- Integration tests deploy a process, run the worker end to end and assert the process result.
  No sleeps; poll with a timeout.

## Example

`example/` is a near-real-world worker with a `compose.yaml` starting `operaton/operaton:<version>`
([examples.md](examples.md) applies, except for the Spring Boot and Maven parts). It deploys its
BPMN, so `docker compose up -d` and one command start a working scenario.

## Publishing

Releases are done by the release workflow, never by hand
([versioning-and-release.md](versioning-and-release.md)).

| Language | Target | Mechanism |
|---|---|---|
| `js` | npm `@kthoms/operaton-external-task-client` | `publish-npm.yml` with provenance and a one-time code |
| `python` | PyPI `operaton-external-task-client` | trusted publishing |
| `go` | `github.com/kthoms/operaton-extensions/clients/go` | the tag `clients/go/v<version>` |
| `rust` | crates.io `operaton-external-task-client` | `cargo publish` |
| `dotnet` | NuGet `Kthoms.Operaton.ExternalTaskClient` | `dotnet nuget push` (job `publish-nuget`, trusted publishing through `NuGet/login`; `NUGET_USER`, a secret of the environment `release`, names the nuget.org user) |
| `bash` | no registry: the tag `clients/bash/v<version>` and its GitHub release | the file `operaton-etc.sh` is fetched from the tag; nothing is published (no secrets) |

npm packages of projects on the GitHub account `kthoms` are published to the npm organization
`kthoms`: the package scope is `@kthoms` (`@kthoms/operaton-external-task-client`), published with
`--access public`. `NPM_TOKEN` (a secret of the environment `release`) belongs to a member of that
organization with publish rights; the member's 2FA stays on, so the release does not publish to npm:
after it, `publish-npm.yml` publishes the tagged package with a one-time code typed at the run
(see [repository-design.md](repository-design.md#npm-packages-publish-npmyml)); `NPM_TOKEN` must be a secret of the environment `release`, not a repository secret.

## Ports and attribution

Clients may be informed by existing clients. Ports follow
[licensing-and-attribution.md](licensing-and-attribution.md). Known sources:

| Project | License | Note |
|---|---|---|
| camunda-external-task-client-js | Apache-2.0 | keep headers, add "Ported from" line, NOTICE entries |
| camunda-external-task-client-python3 | Apache-2.0 | same |
| citilinkru/camunda-client-go | MIT | the MIT copyright and permission notice must be kept in the ported files and in the NOTICE entry |

Camunda-branded names, namespaces and endpoints are changed to Operaton's when porting.
