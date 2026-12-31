# Clients

Two kinds of clients live in `clients/`:

- `clients/<language>/`: external task clients for languages other than Java. They talk to the engine's
  REST API (fetch-and-lock). Everything below up to [REST API clients](#rest-api-clients) is about them, except the rows for
  `*-rest` in [Publishing](#publishing).
- `clients/<language>-rest/`: clients of the whole REST API, generated from Operaton's OpenAPI document.
  Toolchains, formatting and license headers are those of the language below (Java: [coding.md](coding.md)); what differs is in
  [REST API clients](#rest-api-clients).

Layout and manifest: [repository-design.md](repository-design.md#one-client-external-task-client);
naming and packages: [module-structure.md](module-structure.md#clients). Documentation shape,
example and compatibility rules are the same as for Java extensions
([documentation.md](documentation.md), [examples.md](examples.md), [compatibility.md](compatibility.md)),
with the differences below.

## Toolchains

| | JavaScript/TypeScript (`js`) | Python (`python`) | Go (`go`) | Rust (`rust`) | C# (`dotnet`) | Bash (`bash`) | PHP (`php`) | Ruby (`ruby`) |
|---|---|---|---|---|---|---|---|---|
| Version | Node 22+ | Python 3.10+ | Go 1.23+ | stable, edition 2021 | .NET 8 (LTS) | Bash 4.3+, curl, jq 1.7+, procps | PHP 8.2+, ext-curl, ext-mbstring, Composer 2 | Ruby 3.2+ (CI: 3.4) |
| Project | `package.json`; ESM and CJS build | `pyproject.toml`, hatchling, `src/` layout | `go.mod` | `Cargo.toml` | `*.sln`, `src/<Package>/*.csproj`, version in `Directory.Build.props` | `operaton-etc.sh`, a sourced library (version line `ETC_VERSION`) | `composer.json`, PSR-4, `src/` | `*.gemspec`, `Gemfile`, `Rakefile`, version in `lib/operaton/external_task_client/version.rb` |
| Format | prettier | `ruff format` | `gofmt` | `rustfmt` | `dotnet format --verify-no-changes` | none (shellcheck covers style) | `php-cs-fixer` (PSR-12, strict types) | RuboCop (`rubocop`) |
| Lint | eslint | `ruff check`; mypy optional | `go vet` | `clippy -D warnings` | build with warnings as errors, nullable enabled | `shellcheck -x` | `composer lint`: `composer validate --strict`, `php-cs-fixer --dry-run`, `phpstan` level max on `src/` and `example/` | RuboCop |
| Tests | vitest | pytest | standard `testing` | `cargo test` | xUnit; integration tests carry `[Trait("Category", "Integration")]` | bats-core 1.11.1 (`tests/unit`, `tests/integration`) | PHPUnit 11 (`tests/Unit`, `tests/Integration`; the integration tests fail instead of skipping when no engine is set) | Minitest (`test/unit`, `test/integration`; `rake test:unit`, `rake test:integration`) |
| Style | strict TypeScript | type hints on the public API | `context.Context` first parameter on blocking calls | `tokio` async, `reqwest` | `async`/`await` with a `CancellationToken` on blocking calls, `System.Net.Http` | `set -euo pipefail` in scripts, library functions prefixed `etc_`, no global side effects on source except definitions | `declare(strict_types=1)`, readonly value classes, no dependency beyond `psr/log`; blocking calls take plain seconds | plain Ruby, standard library only at runtime (net/http, json), keyword arguments, frozen string literals |
| Registry | npm | PyPI | tag only | crates.io | NuGet | tag only (GitHub release) | Packagist (through a split repository) | RubyGems (trusted publishing) |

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
  in `compatibility` (pull requests into `main`: the newest minor and the minors they add or
  re-pin).
- A toolchain that is not installed locally (Go, Rust, ...) runs from its official Docker image
  (`golang:1.x`, `rust:1`, `mcr.microsoft.com/dotnet/sdk:8.0`, `ruby:3`; bash: bats-core and shellcheck on any Linux image; php: `php:8.x-cli` with `docker-php-ext-install pcntl` and `composer:2`), with the worktree mounted and a named cache volume; CI uses the native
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
| `ruby` | RubyGems `operaton-external-task-client` | `gem push` from job `publish-rubygems` after `pack-rubygems`; trusted publishing, no secret |
| `java-rest` | Maven Central `io.github.kthoms.operaton.client.java-rest` | as plugins and connectors |
| `js-rest`, `python-rest`, `rust-rest`, `dotnet-rest` | the names in [REST API clients](#rest-api-clients) | as the external task client of the language |
| `bash` | no registry: the tag `clients/bash/v<version>` and its GitHub release | the file `operaton-etc.sh` is fetched from the tag; nothing is published (no secrets) |
| `php` | Packagist `kthoms/operaton-external-task-client` | job `publish-composer`: Packagist needs `composer.json` at the root of a repository, so the release commit's tree is pushed as one commit with the tag `v<version>` to the split repository `kthoms/operaton-external-task-client-php`, which Packagist follows; `COMPOSER_SPLIT_TOKEN`, a secret of the environment `release`, pushes there |

npm packages of projects on the GitHub account `kthoms` are published to the npm organization
`kthoms`: the package scope is `@kthoms` (`@kthoms/operaton-external-task-client`), published with
`--access public`. `NPM_TOKEN` (a secret of the environment `release`) belongs to a member of that
organization with publish rights; the member's 2FA stays on, so the release does not publish to npm:
after it, `publish-npm.yml` publishes the tagged package with a one-time code typed at the run
(see [repository-design.md](repository-design.md#npm-packages-publish-npmyml)); `NPM_TOKEN` must be a secret of the environment `release`, not a repository secret.

## REST API clients

| Client | Generator (OpenAPI Generator) | Build | Published as |
|---|---|---|---|
| `java-rest` | `java`, library `native` (`java.net.http`, Jackson) | Maven, Java 17; generated during the build | Maven Central `io.github.kthoms.operaton.client.java-rest:java-rest-client` |
| `js-rest` | `typescript-fetch` | npm; ESM and CJS | npm `@kthoms/operaton-rest-client` |
| `dotnet-rest` | `csharp`, library `httpclient` | .NET 8 | NuGet `Kthoms.Operaton.RestClient` |
| `python-rest` | `python` (urllib3, pydantic) | hatchling | PyPI `operaton-rest-client` |
| `rust-rest` | `rust`, library `reqwest` (async) | Cargo | crates.io `operaton-rest-client` |

### Generated code

- The source is `openapi.json` in `org.operaton.bpm:operaton-engine-rest-openapi` on Maven Central, unmodified.
  Its version and the generator's version are pinned per client, with checksums in `openapi/spec.properties`
  (`java-rest`: in its POM); no copy of the document is committed.
- `openapi/config.yaml` configures the generator. Changes to the generated code are made with its options,
  `openapi/templates/` or `openapi/postprocess.sh` (plain text edits that fail when they do not find their
  text; no formatter), never by hand. A template copied from the generator is third-party code (Apache-2.0): it carries the
  `Ported from` line in a template comment and is listed in both `NOTICE` files ([LIC-4](extension-guidelines.md)); it needs
  no `origin.yml`, because the pinned generator version names its origin. `tools/rest-client/generate.sh <extension>` generates, `--check`
  compares (the `lint` stage runs it). `java-rest` has no `spec.properties`: its POM
  pins the document as a dependency to unpack and the generator as `openapi-generator-maven-plugin`, which runs
  in `generate-sources` with `openapi/config.yaml`. It commits no generated code.
- `output` in `spec.properties` names source folders only. The build file, README, license files and the
  package's entry point are written by hand: the release and Dependabot change them. Generated code does not
  contain the client's own version.
- Every type and method name is public API. Names the generator makes up (models renamed because of a
  reserved word, inline schemas) are pinned with `modelNameMappings` and `inlineSchemaNameMappings`, so
  that a generator update does not rename them.
- No tool updates `spec.properties`: `extension-health` compares it with the newest releases, and a new Operaton
  minor (`add-operaton-minor`) regenerates.
- Generated code carries the license header and is excluded from the formatter and from the linter's style
  rules (ruff `extend-exclude`, eslint and prettier ignore files, `#[rustfmt::skip]` with a clippy `allow` on
  the generated modules, `<auto-generated/>`); the compiler and the type checker still run over it.

### Contract

Every REST API client does the following, whatever its generator does by default (`CLI-9` to `CLI-13`):

- **Declares its compatibility.** Public constants name the REST API version it is generated from and the
  Operaton minors it is verified with; a unit test compares them with the pinned document version and
  `extension.yml`. The README and the package description name them too.
- **Dates.** The engine reads only `yyyy-MM-dd'T'HH:mm:ss.SSSZ` (`2030-01-23T13:42:42.000+0200`). It answers
  400 to `Z`, to `+02:00` and to missing milliseconds, and takes microseconds for milliseconds, which **silently
  shifts the time**. Every date-time in a body, a query parameter or a form field is sent in that form:
  exactly three fraction digits (finer ones cut off towards the past, not rounded), offset without a colon. A value
  without a time zone is refused, or impossible by type. Reading accepts `+0200`, `+02:00`, `Z` and zero to
  nine fraction digits. The formatter is public: the date filters of `GET /task` (`dueAfter`, `createdOn`, …)
  are plain strings in the document, as are the `dueDates` of `GET /job`, and the README shows how to pass a date to them.
  A date-time object in an untyped `value` (a variable) is sent in the same form or refused.
- **Path parameters.** An empty value, `.` and `..` raise an error before a request is sent; in every other value the
  characters that end a segment (`/`, `?`, `#`) are percent-encoded, as are `%`, spaces and non-ASCII ones. URL parsers resolve dot segments, `%2E%2E` included: deleting the variable `..`
  of a process instance would call `DELETE /process-instance/{id}/` and delete the instance.
- **Variables.** `value` keeps string, integer, 64-bit integer, double, boolean and null. A string that looks like a
  date stays a string; the text of a `Json` or `Object` variable is not parsed. A limit of the language
  (JavaScript numbers above 2^53) is documented and has a test that shows it.
- **Errors.** An answer outside 2xx raises the client's error with status, body and, when the body is the engine's
  error, its `type` and `message`. Nothing is swallowed and no status is lost. Redirects are not followed: a 3xx is such
  an error (a write redirected to a login page is not a success, and variables do not go to another host). A 2xx answer
  whose body cannot be read as the operation's type raises an error with status, URL and body.
- **Authentication.** None, basic and bearer. The document declares basic only: bearer is a default header or
  a hook, documented with an example. A generated setting without effect is removed or made to work. Incomplete
  credentials (a user without a password, an empty token) are refused, not sent as a call without authentication.
- **Secrets.** Password, token and header values never appear in an error message, a log or the text form of an object.
  A base URL with user info, a query or a fragment is refused, and so is a token with a line break, without repeating the value.
- **Robustness.** Unknown properties and unknown enum values in an answer do not break reading it. The
  client has a default timeout, configurable and documented; no retries unless configured. The README says that the
  timeout must be longer than the `asyncResponseTimeout` of a fetch-and-lock, and that the outcome of a write is unknown after a timeout.
- **Binary and text answers.** Diagrams, resources and binary variables arrive byte for byte; stack traces and forms as text.
- **Upload.** Deploying keeps the resource's file name, from a file and from memory. The document has one file per
  deployment call; the README names this limit and the ways around it. The same goes for the CSV form of the two reports.

### Tests

- Unit tests run against a local HTTP stub: the date forms (UTC, `+05:30`, a negative offset, microseconds, zero
  milliseconds, before 1970) in body, query and form; no, basic and bearer authentication; error with and
  without a JSON body; redirect; unreadable 2xx answer; unknown property and unknown enum value; timeout; secrets in
  error texts.
- A unit test over **all** generated operations with a path parameter (enumerated from the generated code or the document,
  not a hand-written list) shows that an empty value, `.` and `..` are refused and that nothing is sent.
- Integration tests run unchanged against `operaton/operaton:<version>` of **every** declared minor:
  `GET /version` equals `OPERATON_VERSION`; deploy, start with typed variables, query the task; due date set,
  read back and found by query, equal to the millisecond; complete; history variables; message
  correlation; fetch-and-lock and complete an external task; BPMN XML, diagram and a binary variable byte for
  byte; 400 and 404; delete the deployment.
- A sweep calls every `GET` operation without required parameters, taken from the generated code or
  the document (not a hand-written list), with data present, and reads the answer. An operation that
  answers with an error by design is in a short table with its exact expected status and the reason.
- A minor that fails is not declared.

## Ports and attribution

Clients may be informed by existing clients. Ports follow
[licensing-and-attribution.md](licensing-and-attribution.md). Known sources:

| Project | License | Note |
|---|---|---|
| camunda-external-task-client-js | Apache-2.0 | keep headers, add "Ported from" line, NOTICE entries |
| camunda-external-task-client-python3 | Apache-2.0 | same |
| citilinkru/camunda-client-go | MIT | the MIT copyright and permission notice must be kept in the ported files and in the NOTICE entry |

Camunda-branded names, namespaces and endpoints are changed to Operaton's when porting.
