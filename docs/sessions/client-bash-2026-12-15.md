# Session: Bash external task client — 2026-12-15

Branch: `feature/client-bash`. Worktree: `operaton-extensions-worktrees/feature-client-bash`.

## Session Overview

The user asked whether a Bash client SDK for Operaton external tasks is possible and how an external task would look in Bash. They then asked to create and release it. The work built `clients/bash`: a sourced Bash library `operaton-etc.sh` with `etc_subscribe` and `etc_run`, handlers that are executables or Bash functions, exit status deciding complete or failure, `etc_bpmn_error`, `etc_fail` and `etc_unlock`, typed variables through `etc_var` and `etc_set`, lock renewal, and graceful shutdown. Tests are bats: 61 unit tests run on Bash 5.2 and in a pinned `bash:4.3` container, and 22 integration tests run against `operaton/operaton` 2.0.0, 2.1.6 and 2.2.2. The client also has a credit-check example, a README, and a wired `bash` build system in `.github/scripts` (`ext.py`, `client-build.sh`, `release-info.sh`, `set-version.sh`, `check-structure.sh`, `test_ext.py`), plus tools, and `docs/conventions`.

Nothing is committed or pushed yet. The review ran and its findings were fixed. The PR to `develop`, the merge, and the release are still pending.

## Completed Work

- `clients/bash/operaton-etc.sh`: the library (subscribe, long poll, run handlers, complete, failure, BPMN error, unlock, typed variables, lock renewal, graceful stop).
- Tests: `clients/bash/tests/unit/library.bats` (61 unit tests, Bash 5.2 and `bash:4.3` container) and `clients/bash/tests/integration/*.bats` (22 integration tests against Operaton 2.0.0, 2.1.6 and 2.2.2), with `tests/helpers.bash` and the fixture `tests/fixtures/etc-task.bpmn`.
- Example: `clients/bash/example/` (credit-check BPMN, handler, bureau CSV, compose file, run and worker scripts, README).
- Package files: `clients/bash/README.md`, `LICENSE`, `extension.yml`, `.shellcheckrc`.
- Tooling: `buildSystem` `bash` wired into `.github/scripts/ext.py`, `client-build.sh`, `release-info.sh`, `set-version.sh`, `check-structure.sh` and `test_ext.py`; `.github/jreleaser/jreleaser-client.yml`, `.github/auto-merge.config.yml`, `.github/dependabot.yml`, `.github/ISSUE_TEMPLATE/new-extension.yml`, `.operaton-starter.yml`, `.gitignore`, `README.md`, `.github/workflows/README.md`.
- Templates and generators: `tools/extension-template/client/extension.yml`, `tools/generate-catalog.py`, `tools/new-extension.sh`, `tools/render-bpmn.sh`.
- Conventions: `docs/conventions/clients.md`, `contributing-an-extension.md`, `documentation.md`, `extension-guidelines.md`, `module-structure.md`, `repository-design.md`, `versioning-and-release.md`.
- `review-code` ran in mediated mode with four reviewers plus a fidelity check, over two rounds and a focused second pass. The findings log is `docs/review-findings/feature-client-bash.md`.

Bugs the review found and the work fixed:

- Payloads were passed in argv. They now go through files and stdin.
- Task folders were never removed.
- Task ids were not escaped.
- curl and handler child processes were orphaned on stop.
- `wait -n` lost the exit status.
- `set -e` was suppressed inside handlers by a `||` call. A unit test caught the regression.
- A signal race in the lock renewer on Bash 4.3.
- Tasks fetched during stop were not unlocked.

## Pending Tasks

For the session:

1. Open the PR to `develop` (the tooling and the client in one PR, following the dotnet precedent #189; the user's request counts as maintainer approval, SCOPE-7).
2. Merge after CI is green (`build-result`).
3. Promote to `main` and run the release workflow for `clients/bash`, as the user asked for the release.

Known limitation, documented: a failed task that becomes available again does not wake a waiting long poll in the engine. The client waits for the next poll interval.

## Key Decisions

| What | Why | Alternatives rejected | How validated |
|---|---|---|---|
| Distribute by the tag `clients/bash/v<version>` with coordinate type `download` | There is no Bash package registry. `operaton-starter` drops unknown coordinate types, as it does for nuget | Publishing to a registry | Starter behaviour checked; release tooling tests in `test_ext.py` |
| Version line `ETC_VERSION` in the library | The version has to be readable from the sourced file itself, and `set-version.sh` sets it | A separate version file | Unit tests; `set-version.sh` check |
| No type inference in `etc_set`; values default to String | `clients.md` forbids implicit conversion | Inferring number or boolean from the value | Unit tests of typed variables |
| One fetch for all subscribed topics | Fewer engine round trips and one long poll | One poll per topic | Integration tests against 2.0.0, 2.1.6 and 2.2.2 |
| stderr captured to a file and replayed | Keeps handler errors visible without interleaving them with the log | Letting stderr pass through directly | Unit and integration tests |
| Credentials passed to curl on stdin and not exported to handlers | A handler must not read the engine credentials by default | Exporting them to the environment | Security review; `ETC_HANDLER_CREDENTIALS` opt-in is tested |
| Bodies and values through files and stdin | argv is limited to about 128 KiB, and payloads can be larger | Passing payloads as arguments | Review finding, fixed; large-payload test |
| jq 1.7 or newer required | jq 1.6 loses the digits of Long values | Supporting jq 1.6 with a warning | Integration test of a Long value |
| One PR for tooling and client, following the dotnet precedent (#189) | The tooling exists only for this client, and the user's request is the maintainer approval | Separate tooling PR first | SCOPE-7 check |

## Files Changed

From `git status --short`:

- Added (staged): `clients/bash/.shellcheckrc`, `clients/bash/LICENSE`, `clients/bash/README.md`, `clients/bash/example/README.md`, `clients/bash/example/bureau.csv`, `clients/bash/example/compose.yaml`, `clients/bash/example/credit-check.bpmn`, `clients/bash/example/credit-check.png`, `clients/bash/example/handlers/credit-check.sh`, `clients/bash/example/run.sh`, `clients/bash/example/worker.sh`, `clients/bash/extension.yml`, `clients/bash/operaton-etc.sh`, `clients/bash/tests/fixtures/etc-task.bpmn`, `clients/bash/tests/helpers.bash`, `clients/bash/tests/integration/example.bats`, `clients/bash/tests/integration/worker.bats`, `clients/bash/tests/unit/library.bats`.
- Modified (unstaged): `.github/ISSUE_TEMPLATE/new-extension.yml`, `.github/auto-merge.config.yml`, `.github/dependabot.yml`, `.github/jreleaser/jreleaser-client.yml`, `.github/scripts/check-structure.sh`, `.github/scripts/client-build.sh`, `.github/scripts/ext.py`, `.github/scripts/release-info.sh`, `.github/scripts/set-version.sh`, `.github/scripts/test_ext.py`, `.github/workflows/README.md`, `.gitignore`, `.operaton-starter.yml`, `README.md`, `docs/conventions/clients.md`, `docs/conventions/contributing-an-extension.md`, `docs/conventions/documentation.md`, `docs/conventions/extension-guidelines.md`, `docs/conventions/module-structure.md`, `docs/conventions/repository-design.md`, `docs/conventions/versioning-and-release.md`, `tools/extension-template/client/extension.yml`, `tools/generate-catalog.py`, `tools/new-extension.sh`, `tools/render-bpmn.sh`.
- Untracked: `docs/review-findings/feature-client-bash.md`, and this file.

## Docs Updated

- `clients/bash/README.md` and `clients/bash/example/README.md`.
- `docs/conventions/clients.md`, `contributing-an-extension.md`, `documentation.md`, `extension-guidelines.md`, `module-structure.md`, `repository-design.md`, `versioning-and-release.md`.
- `.github/workflows/README.md` and the root `README.md`.
- Review record: `docs/review-findings/feature-client-bash.md`.

## Session Stats

not recorded (summary written from the orchestrator's notes)

## Token Usage

not recorded (summary written from the orchestrator's notes)

## To Resume

1. `cd` into the worktree `operaton-extensions-worktrees/feature-client-bash` (branch `feature/client-bash`).
2. Run the checkpoint commit and ship: PR to `develop`, with the tooling and the client in one PR body and the dotnet precedent (#189) named.
3. After CI is green on `develop`, promote to `main` and run the release workflow for `clients/bash`.
