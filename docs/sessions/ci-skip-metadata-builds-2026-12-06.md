# Session: CI skips builds for documentation and metadata changes — 2026-12-06

Branch: `feature/ci-skip-metadata-builds`. Worktree: `operaton-extensions-worktrees/ci-skip-metadata-builds`. Uncommitted changes in the working tree; nothing is committed or pushed yet.

## Session Overview

PR #142 changed only `extension.yml` files, scripts and docs, and CI still built every extension against every Operaton minor. This part of the session (from the user's message "PR#142 only changes extension.yml, scripts and docs...") makes `build.yml` skip builds for changes that no build reads, keeps the structure check running for every extension, and narrows pull requests into `develop` to the newest Operaton minor plus any minor the pull request adds or re-pins. Pushes to `develop`, `main` and `release/**`, and manual runs, still build every declared minor. Maven distribution downloads are retried on the mirror. The change was reviewed by five reviewers and a second pass; the blocking findings were fixed and 25 tests pass in `test_ext.py`.

## Completed Work

- `.github/scripts/changed-extensions.sh`: a change inside an extension selects a build unless every changed file is documentation or metadata that no build reads. Markdown files and the `docs/` folder outside any `src/` folder select nothing. A client's own `README.md` and `CHANGELOG.md` still select it, because the client package carries them. `extension.yml` selects nothing when `id`, `kind`, `buildSystem` and `compatibility` are unchanged.
- `changed-extensions.sh` reads with `--no-renames` and `core.quotePath=false`, so a file moved out of `src/` selects its extension and paths with non-ASCII characters are listed correctly.
- Scripts that every build runs, or that compute the matrices (`lib.sh`, `changed-extensions.sh`, `compat-matrix.sh`, `extension-matrix.sh`), select all extensions. `client-build.sh` and `operaton-engine.sh` select the clients. `mvn-retry.sh` selects the Maven extensions. Other scripts (release, manifest and catalog tooling) select nothing; the changes job covers them with its tests and the structure check.
- `ext.py` selects nothing. What the build takes from it (the manifest keys, the pinned Operaton patch of each compatibility folder) is pinned by `BuildInputsTest` in `test_ext.py`, which runs on every build.
- `ext.py manifest-at` reads the keys of the manifest at a git object, also under their earlier names (`name`, `description`, `build`), so a manifest from before the schema change compares equal.
- `.github/scripts/compat-matrix.sh --newest-only --since <base>`: pull requests into `develop` build the newest declared minor, plus every minor the pull request adds or whose `compatibility/operaton-<minor>/` pin it changes. An unknown base builds every minor.
- `build.yml`: the changes job runs `check-structure.sh` for every extension on every run, and the unit tests of the release and manifest scripts. Pull requests into `develop` use `--newest-only`; every push, every pull request into `main` or `release/**`, and manual runs build every declared minor.
- `build.yml` concurrency: a newer commit cancels the older run of the same pull request; pushes are never cancelled, because each push builds the changes since the commit before it.
- Maven download fix in `build.yml` (`compat` and `full` jobs): the Download Maven steps persist `MVNW_REPOURL` to `GITHUB_ENV`. `mvn-retry.sh` retries a failed download of the wrapper's Maven distribution (matched by `Failed to fetch .*apache-maven`) and, from the third attempt on, points the wrapper at Google's mirror. Found as a failed `connectors/jdbc` dry run in the release check of PR #144.
- Tests: `test_ext.py` has 25 tests. The selection tests (`BuildSelectionTest`) run `changed-extensions.sh` and `compat-matrix.sh` in a throwaway clone; the mirror-retry test (`MvnRetryTest`) runs `mvn-retry.sh` against a fake `mvn`.
- Review: five reviewers and a second pass. Blocking findings fixed: push-run cancellation, renames out of `src/`, and Dependabot pull requests merging without the older minors (pull requests into `main` and `release/**` now build every minor). The docs reviewer's four statements were corrected.

## Pending Tasks

- Commit, push and open a pull request of this branch into `develop` (ship); the pull request is the first one whose build runs on the new selection rules.
- Re-run the release check of PR #144 (develop into main), then merge #144 once it is green.
- Release `connectors/webhook` by hand through `release.yml` after #144 is on `main`.
- Operaton-starter side: operaton/operaton-starter PRs #61 and #62 await merge. Reported by the orchestrator; not verifiable from this repository.

## Key Decisions

| What | Why | Alternatives rejected | How validated |
|---|---|---|---|
| A change to documentation or metadata that no build reads selects no build; the structure check of every extension still runs | PR #142 changed only manifests, scripts and docs and rebuilt every extension for it | Building every extension on any change (the earlier rule for `.github/scripts/*`) | `BuildSelectionTest.test_selection`; reviewed |
| Only the scripts a build or the matrix computation runs select all extensions; the client and Maven scripts select their own kind; other scripts select nothing | A release-tooling change should not start every build | Any `.github/scripts/*` change selects all (the earlier rule) | `test_selection` cases for `lib.sh`, `client-build.sh`, `operaton-engine.sh`, `mvn-retry.sh` |
| `ext.py` is not a build-selecting script; `BuildInputsTest` pins what the build reads from it | The build reads only the manifest keys and the pinned patch from it, and the changes job already runs its tests | Selecting all extensions on any `ext.py` change | `BuildInputsTest` (pinned patch per compatibility folder; build keys of every manifest) |
| `extension.yml` selects a build only when `id`, `kind`, `buildSystem` or `compatibility` changes, compared with the merge base | These are the keys a build reads; a description or coordinate edit needs no build | Selecting every manifest change | `test_selection` ("metadata keys" case); `ext.py manifest-at` reads old-schema keys too |
| Renames are listed with their source (`--no-renames`) | A file moved out of `src/` is a build change that a rename listing would hide | Rename detection on (default) | `test_a_rename_out_of_src_selects_a_build` |
| Pull requests into `develop` build the newest minor, plus the minors they add or re-pin (`--since <base>`) | The user asked for older-version builds only on push to develop; a pull request that adds an older minor would otherwise merge with no build against it | Newest minor only on every pull request (leaves an added older minor unbuilt before merge); every minor on every pull request (the cost the user asked to avoid) | `test_pull_requests_build_the_newest_and_the_added_minors`; `test_unknown_base_builds_every_minor` |
| Pull requests into `main` and `release/**`, every push and manual runs build every declared minor | Promotions and releases must verify every minor; a push must cover what it changed | Newest minor on promotions (Dependabot pull requests could merge without the older minors) | `build.yml` scope selection; review blocker resolved |
| A newer commit cancels the older run of the same pull request; pushes are never cancelled | A cancelled push would skip the commit range that push was to build | Cancelling superseded push runs too | `build.yml` concurrency group; review blocker resolved |
| `mvn-retry.sh` retries a failed distribution download, and the mirror is used for the wrapper's own download from the third attempt on; the Download Maven steps persist `MVNW_REPOURL` | The wrapper's Maven distribution fetch is rate-limited the same way as dependencies; the release check of #144 failed on it | Retrying only the dependency downloads (the distribution fetch failed the build without retry) | `MvnRetryTest.test_distribution_download_is_retried_on_the_mirror`; `test_other_failures_are_not_retried` |

Repeat count (per the checkpoint brief): the Maven download fix is the 5th fix of this class of defect. Sibling sites: the two Download Maven steps in `build.yml` (`compat` and `full` jobs) and the `mvn-retry.sh` chokepoint.

## Files Changed

- Modified (14 files, 438 insertions, 58 deletions): `.github/scripts/{changed-extensions.sh, compat-matrix.sh, ext.py, lib.sh, mvn-retry.sh, test_ext.py}`, `.github/workflows/{build.yml, release-extension.yml, README.md}`, `CLAUDE.md`, `compatibility/README.md`, `docs/conventions/{clients.md, compatibility.md, repository-design.md}`.
- New (untracked): `docs/review-findings/feature-ci-skip-metadata-builds.md` (review record), this file.
- Not in this change: `docs/superpowers/specs/2026-12-04-backport-agent-design.md` (untracked before this session).

## Docs Updated

- `docs/conventions/repository-design.md` (the CI section of `build.yml`: the selection rules and the matrix per event), `docs/conventions/compatibility.md` and `docs/conventions/clients.md` (which minors a pull request builds, and the client builds).
- `.github/workflows/README.md` (the build workflow and its concurrency), `compatibility/README.md`, `CLAUDE.md` (the CI description).
- Review record: `docs/review-findings/feature-ci-skip-metadata-builds.md`.

## Session Stats

Source: the main session transcript only, from the user's message "PR#142 only changes extension.yml..." to the last entry of the session. Subagent transcripts are separate files and are not counted. Earlier parts of the session are not included.

- Wall time: 11 min 31 s (transcript timestamps 11:44:42 to 11:56:13 UTC).
- Working time: 11 min 31 s. No gap between transcript events reaches 5 minutes (the longest is about 49 s).
- Turns: 1 human prompt; about 10 agent hand-back and background-task notification entries; 120 streamed assistant entries (53 distinct assistant messages).

## Token Usage

Summed over the 53 distinct assistant messages of this part (by message id):

| Input | Output | Cache create | Cache read | Total |
|---|---|---|---|---|
| 114 | 54,604 | 94,355 | 24,611,015 | 24,760,088 |

## To Resume

1. `cd` into `operaton-extensions-worktrees/ci-skip-metadata-builds` (branch `feature/ci-skip-metadata-builds`).
2. Run the tests: `python3 -m unittest discover -s .github/scripts -p 'test_*.py'` (25 tests). Read the review record `docs/review-findings/feature-ci-skip-metadata-builds.md`.
3. Checkpoint commit and ship: PR to `develop`. Make sure `target/` folders and `*.log` files are not staged.
4. After the merge: re-run the release check of PR #144 (develop into main), merge #144 by hand, then release `connectors/webhook` by hand through `release.yml`.
