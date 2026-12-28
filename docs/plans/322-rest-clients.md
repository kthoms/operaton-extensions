# Plan: client libraries (SDKs) for Operaton's REST API

Request (maintainer, 2026-12-22): "Now build client libraries for Operaton's REST API. Use the OpenAPI
generator when possible for languages Java, Typescript, C#, Python, Rust. SDKs must declare with which
REST API version they are compatible. Since we did not change the REST API so far I'd expect
compatibility down to Operaton 1.0." Issue: #322 (client java-rest); the other four have no issue.

## Requirements

- R1 One SDK each for Java, TypeScript, C#, Python and Rust, generated with OpenAPI Generator.
- R2 Each SDK declares the REST API version it is compatible with (in code, package and README).
- R3 Compatible down to Operaton 1.0, and, by the domain invariant, verified on each declared minor.

## Facts established before planning

- `org.operaton.bpm:operaton-engine-rest-openapi:<version>` on Maven Central ships `openapi.json`
  (OpenAPI 3.0.2) for every release from 1.0.0. Compared 1.0.3, 1.1.5, 2.0.0, 2.1.0, 2.1.6, 2.2.0, 2.2.3
  and 2.3.0-M1: the same 305 paths, 399 operations and 194 schemas. The structural differences are only
  `deprecated` flags, documented 400/401/404/500 responses and documentation links. A client generated
  from 2.2.3 therefore fits 1.0 to 2.2 at specification level; R3 still needs runs on real engines.
- Images `operaton/operaton:1.0.3` and `1.1.5` exist for amd64 and arm64 and serve `/engine-rest`.
- **Dates.** The engine (1.0.3, 1.1.5, 2.2.3) reads and writes `yyyy-MM-dd'T'HH:mm:ss.SSSZ`
  (`2030-01-23T13:42:42.000+0200`). It answers 400 to `Z`, to `+02:00` and to a missing
  millisecond part. Microseconds are accepted and **silently shift the time**: `.123456` is read as
  123456 ms (+2 min 3 s). The generators' defaults produce these forms, so each SDK needs its own codec.
- OpenAPI Generator 7.28.0 generates all five languages from the unmodified document.
- `POST /deployment/create` is specified with one `data` part, so a generated call deploys one file.
- The package names below are free on npm, PyPI, crates.io and NuGet.

## Decisions (best guesses, recorded in the PRs)

| # | Decision | Reason |
|---|---|---|
| D1 | Five extensions `clients/java-rest`, `js-rest`, `dotnet-rest`, `python-rest`, `rust-rest`, kind `client-sdk` | own lifecycle each; `java-rest` is the id of the backlog row and #322 |
| D2 | npm `@kthoms/operaton-rest-client`, PyPI `operaton-rest-client` (module `operaton_rest_client`), crates.io `operaton-rest-client`, NuGet `Kthoms.Operaton.RestClient`, Maven `io.github.kthoms.operaton.client.java-rest:java-rest-client` (package `io.github.kthoms.operaton.client.javarest`) | the existing naming patterns |
| D3 | Generators: Java `native` (java.net.http, Jackson), `typescript-fetch`, C# `httpclient`, Python default (urllib3, pydantic), Rust `reqwest` (async) | few dependencies, maintained libraries |
| D4 | The source is the official Maven Central artifact, version and SHA-256 pinned per SDK; no copy of the document in this repository | provenance; one bump per SDK |
| D5 | Generated code is committed for js, dotnet, python and rust, and regenerated and compared in the `lint` stage; Java generates at build time with `openapi-generator-maven-plugin` | registries publish from the sources; Maven generates natively |
| D6 | Operaton 1.0 and 1.1 are added to `compatibility/` and may be declared by REST API clients only; plugins, connectors and external task clients stay 2.x only | R3 is the maintainer's explicit exception to SCOPE-4 |
| D7 | No Spring Boot starter for `java-rest` | a library called from code (as the STRUCT-7 exemptions) |
| D8 | `java-rest` pins document and generator in its POM instead of `spec.properties` | Maven resolves, and verifies both; Dependabot updates the generator, and patches of the document |

## Pull requests

SCOPE-1 (one extension per PR) and SCOPE-7 (shared tooling first, in its own PR) require more than one.

### PR 0: tooling and conventions (`feature/rest-clients-tooling`)

1. `compatibility/operaton-1.0/pom.xml` (1.0.3), `operaton-1.1/pom.xml` (1.1.5).
2. `clients/pom.xml` aggregator (as `plugins/pom.xml`, empty module list), a `<module>` in the root POM.
3. `tools/rest-client/generate.sh <ext> [--check]`: reads `<ext>/openapi/spec.properties` (document
   and generator version with checksums, generated paths) and `<ext>/openapi/config.yaml` (OpenAPI Generator configuration, optional `templates/`),
   downloads the pinned document and generator (both checked by SHA-256), generates into a temporary
   folder, runs the optional `<ext>/openapi/postprocess.sh <dir>` and replaces the folders named in
   `spec.properties` `output`. `--check` compares instead and fails with the diff. Deterministic
   (`hideGenerationTimestamp`).
4. `client-build.sh`: the `lint` stage runs `generate.sh --check` when `<ext>/openapi/` exists.
5. `check-structure.sh`: `clients/<lang>-rest` with the build of its language; `java-rest` runs
   `check_java`. `ext.py`: build `maven` for a client, maven coordinates and modules checked as for
   plugins and connectors. `changed-extensions.sh`: `clients/pom.xml`, and Maven scripts select Maven
   clients while client scripts do not. `sync-maven-wrapper.sh`, `new-extension.sh`: `*-rest` names.
   `generate-catalog.py`: rows for the five SDKs. `dependabot.yml` (develop and release): their folders.
   JReleaser tags: `external task client` only for external task clients. Tests in `test_ext.py`.
6. Conventions: `clients.md` gets "REST API clients" (the contract below); `extension-guidelines.md`
   (SCOPE-3/4/7, NAME-6, STRUCT-7, MAN-3, COMPAT-2, TEST-14, CLI-3/4 scoped to external task clients, new
   CLI-9..13), `compatibility.md`, `module-structure.md`, `repository-design.md`, workflows README
   (trusted publishers to register before the first release), CLAUDE.md compatibility line, skills that
   say "2.x only".

Verification: `test_ext.py`, `generate-catalog.py --check`, `check-structure.sh` for every extension,
matrix scripts on a fixture; `generate.sh` once with a scratch extension. `compatibility/` and the root
POM select every extension in CI: expected, one long run.

### PRs 1 to 5: one SDK each, after PR 0 is merged (branches `feature/client-<lang>-rest`)

Independent of each other (own folder; the generated catalog and `docs/backlog.md` are the only shared
files: merge `develop` in and regenerate). One worker per SDK, each in its own worktree.

The contract every SDK fulfils is in `docs/conventions/clients.md`, "REST API clients" (`CLI-9` to `CLI-13`).
Each PR also has a near-real-world example with `compose.yaml` and a test, the README with its seven
sections, the regenerated catalog, and, for Java, the backlog row removed and `Closes #322`.

What the generators do by default and the contract forbids (found by reading the 7.28.0 output):

| Language | To fix |
|---|---|
| all | no colon-less offset anywhere; bearer setting without effect (Python, Rust, C#, TypeScript); generated names to pin; dates also in the form field `deployment-activation-time` |
| Java | `ApiClient` query formatter and Jackson serializer, `toString()` in the form field; unknown enum value becomes null silently (`enumUnknownDefaultCase`); no timeout; `java-rest` has a hand-written package `io.github.kthoms.operaton.client.javarest` with the constants, the generated ones below it, and its own Maven wrapper; the integration test gets `operaton.version` passed through |
| TypeScript | `serializeDateTime` sends `Z`; `new Date()` on answers; a `Blob` is uploaded as `blob`; the error does not read the body; 2^53 |
| C# | `"o"` format; Newtonsoft turns date-like strings into dates (`DateParseHandling.None`); `useDateTimeOffset`; `targetFramework` net8.0; stream upload is named `no_name_provided`; unknown enum value throws |
| Python | `isoformat()` and `%f`; naive datetimes; unknown enum value fails the whole answer; `bytes` upload is named `data`; status 0 for an unexpected content type; no timeout |
| Rust | `to_rfc3339()` in the query, `to_string()` in the form field, serde default in the body; unknown enum value; no timeout; upload only from disk |

Decided against an overlay on the document: the eleven date filters of `GET /task` that are plain strings there stay
strings, with a public formatter, so that the client matches the official document.

Per SDK PR: every declared minor locally (own container and port per worker, never the shared
`operaton-engine` container), `review-code`, the fresh-context `review-extension` loop, then PR and merge.

## Out of scope

Releases (the maintainer starts them; PyPI and NuGet need trusted publishers for the new names first).
Multi-file deployment helpers. Operaton 2.3 (only a milestone exists).

## Last step of every PR

Run `review-code` after implementation; fix; then ship to `develop`.
