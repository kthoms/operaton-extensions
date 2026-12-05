# Session: Manual release trigger (release.yml) — 2026-12-05

Branch: `feature/manual-release-trigger`. Worktree: `operaton-extensions-worktrees/feature-manual-release-trigger`, created from `develop` at 289ead0.

## Session Overview

Reworked how releases are started. Before: a merge from `develop` into `main` released every changed extension, and a separate `release-patches.yml` released release branches monthly. Now: a release is the `release.yml` workflow run by hand. The user may name an extension (for example `connectors/aws-sqs-sns`) or leave it blank for all. It runs only from `main` or from that extension's release branch. The generic option "Patch Release All" releases every release branch that has changes. A merge or push to `main` releases nothing. The work was reviewed with `review-code` (mediated, 4 reviewers, 0 BLOCK) and the findings were fixed. Nothing is committed yet.

## Completed Work

- `.github/workflows/release.yml` rewritten: triggers are `workflow_dispatch` (inputs: extension, Patch Release All, dry run) and a monthly schedule (`0 4 1 * *`, runs Patch Release All). The push-to-main trigger is gone.
- `release-patches.yml` removed; its job is folded into `release.yml` (staged deletion).
- New `.github/scripts/release-targets.sh`: resolves the targets of a run (one named extension, all changed extensions from main, the single release branch's extension, or all release branches) and enforces the branch rule. A named extension or branch with no changes is refused with a message.
- `.github/scripts/release-info.sh`: new `plans` command, the fail-loud chokepoint that builds the release plans of a list of extensions. Used by `release-targets.sh` and `release-check.yml`.
- `release-check.yml` (PR-to-main dry run) and `release-extension.yml` adjusted: wording, regex match of the `extension` input, job-level concurrency group, use of `plans`.
- `jreleaser-config.sh`, `.github/auto-merge.config.yml`, `.claude/agents/release-engineer.md`: references to the old workflow updated.
- Concurrency: one workflow-wide group `release` for real runs (schedule or `dry_run == false`), a per-run group (`release-dry-run-<run_id>`) for dry runs, `cancel-in-progress: false`.
- `release-targets.sh` and `release-info.sh` were exercised by hand against a scratch clone with a fake origin and release branches: main (all / one / unchanged / unknown / multi-line input), release branch (changed / unchanged / mismatched), Patch Release All, schedule, develop, tag ref, push, and a plan failing mid-list. No unit tests for the release scripts exist in the repo.
- Code review (`review-code`, mediated): release-engineer, security-reviewer, test-engineer with docs-writer, zero-context; two rounds plus a focused second pass. Result 0 BLOCK, all WARNING fixed. Record: `docs/review-findings/feature-manual-release-trigger.md`.

## Pending Tasks

- Checkpoint commit, push, PR to `develop` and ship (review and docs steps are done).
- Decision for the user: should publishing secrets sit behind a protected GitHub environment (a repository setting only the owner can change)? Today a dispatch from any branch can reach the release secrets; this predates the change and the branch rule in `release-targets.sh` is no security boundary, which the docs state.
- Decision for the user: should the `extension` input stay single-valued or accept several extensions? The request names one extension, so the old multi-value override stays removed; the PR body must call this out.
- The same `echo | grep -q` shape remains in `compat-matrix.sh`, `operaton-engine.sh` and `changed-extensions.sh` (not release scripts; class sweep left to the user's call).
- Releases themselves stay the user's: nothing here triggers one.

## Key Decisions

| What | Why | Alternatives rejected | How validated |
|---|---|---|---|
| A release is started only by hand through `release.yml`; a merge or push to `main` releases nothing. Allowed from `main` (one extension, or all changed when blank) and from an extension's release branch (a patch of that extension) | User request. A release stays a deliberate act, not a side effect of merging | Keeping the push-to-main trigger | Hand tests of every branch/input case in a scratch clone; `release-check.yml` still dry-runs what a release from main would release |
| "Patch Release All" releases every release branch with changes, and the monthly schedule is kept (runs the same option) | The user answered the question "keep or drop the monthly schedule" with "Keep monthly schedule" | Dropping the schedule (and the "released automatically once a month" sentence in the docs) | Hand test of the schedule case; docs updated to say schedule runs use `develop`'s copy of `release.yml` (review finding, a docs fix) |
| `release-patches.yml` folded into `release.yml` | One entry point, one concurrency group, one place for the branch rule | Two workflows with separate groups (review: two runs could both detect the same branch, queue behind the per-extension lock, and the second would release an empty patch from the freshly bumped branch) | Review round 1 and 2 (release-engineer, zero-context); group definition in `release.yml` |
| New `release-targets.sh` for target resolution | Testable locally instead of inline workflow shell | Inline bash in the workflow | Scratch-clone tests; reviewers read it; it uses `cd_repo_root` so it does not depend on the cwd (zero-context finding) |
| `release-info.sh plans` as the single chokepoint for building plans | Review (release-engineer, security): errors were lost inside `$(for ... done \| jq)` command substitutions with errexit off, at 2 sites (`release-targets.sh`, `release-check.yml`), so a failing plan produced a release with a partial list. Class: 2 sites, 1st fix of this shape, below the guard threshold of 7, so a runtime chokepoint and no mechanical guard | A lint or check script (not earned below the threshold); fixing only one site | Hand test with a plan failing mid-list: the run fails loudly |
| Concurrency: one `release` group for real runs, a per-run group for dry runs; a job-level group in `release-extension.yml` | Review: a dry run in the shared group could displace a pending real run, and round 2 (security) found the job-level group in `release-extension.yml` | One shared group for all runs; letting dry runs queue behind real ones | Reviewed in two rounds; group expression in `release.yml` |
| Refuse a named extension or branch with no changes since its last release (message, non-zero exit) | Otherwise an empty version is released | Releasing anyway; silently skipping | Hand tests: main unchanged, release branch unchanged |
| Full-string `[[ =~ ]]` match for single values instead of `echo \| grep -q` | Security SUGGEST: a newline in `extension` passes a per-line grep; `grep -q` under pipefail can fail by SIGPIPE. 8 sites in the release scripts and workflows replaced | Keeping per-line grep | Hand test with multi-line input |
| Multi-extension override stays removed | The user's request names a single extension (fidelity review point 3) | Re-adding a multi-value input | Open as a pending question to the user |
| Protected environment for publishing secrets left as a pending decision | It is a repository setting only the owner can change; the dispatch-from-any-branch exposure predates this change, and the docs say the branch rule is no security boundary | Adding an environment reference to the workflow without the setting existing | Security review; docs wording |

## Files Changed

- Modified: `.claude/agents/release-engineer.md`, `.github/auto-merge.config.yml`, `.github/scripts/jreleaser-config.sh`, `.github/scripts/release-info.sh`, `.github/workflows/README.md`, `.github/workflows/release-check.yml`, `.github/workflows/release-extension.yml`, `.github/workflows/release.yml`, `CLAUDE.md`, `docs/conventions/repository-design.md`, `docs/conventions/versioning-and-release.md`.
- New: `.github/scripts/release-targets.sh`, `docs/review-findings/feature-manual-release-trigger.md`, this file.
- Deleted: `.github/workflows/release-patches.yml`.
- `.github/**` and `CLAUDE.md` are release-engineer and critical-path territory; the protected-files lists apply at ship time.

## Docs Updated

- `.github/workflows/README.md`, `docs/conventions/repository-design.md`, `docs/conventions/versioning-and-release.md`, `CLAUDE.md` (PROD-BRANCH entry and the promotion bullet of "Git Workflow").
- Review record: `docs/review-findings/feature-manual-release-trigger.md`.
- No changelog (CHANGELOG_DIR not configured); no active plan file; no schema change.

## Session Stats

- Wall time: 33 min 4 s (transcript timestamps 10:25:58 to 10:59:02 UTC).
- Working time (gaps under 5 min summed): about 21 min.
- Turns: 1 user prompt, 1 answered question (monthly schedule), 104 distinct assistant messages; the other user-typed entries are skill expansions and subagent hand-backs.
- Response latency: first assistant output 4 s after the prompt; the question on the monthly schedule was asked at 10:27:27 and answered at 10:39:18 (about 12 min waiting on the user).

## Token Usage

Summed over distinct assistant messages:

| Input | Output | Cache create | Cache read | Total |
|---|---|---|---|---|
| 236 | 83,864 | 290,817 | 23,394,608 | 23,769,525 |

## To Resume

1. `cd` into the worktree `operaton-extensions-worktrees/feature-manual-release-trigger` (branch `feature/manual-release-trigger`).
2. Make sure `target/` folders and `*.log` files are not staged.
3. Run the checkpoint commit and ship (PR to `develop`); note in the PR body: multi-extension input kept removed, and the open decision on a protected environment.
4. Answer the two pending decisions above.
