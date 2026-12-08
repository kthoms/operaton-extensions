# Backport agent — design

Date: 2026-12-04 · Status: draft, awaiting approval (decisions: GitHub check + cloud routine; user reviews every backport PR; needs-decision items become `backport-decision` issues). Superseded where it differs from `docs/superpowers/plans/2026-12-06-backport-agent.md`: the plan wins, and this text follows it.

## Intent

Fifteen extensions are ports of other projects (every extension listed under "Third-party code" in the root `NOTICE`). Their sources keep evolving. Dependency updates
reach us through Dependabot, but upstream features and bug fixes do not. A backport agent
knows each ported extension's origin, checks twice a month for newer upstream releases (or
commits), judges which changes are worth bringing over, ports them and opens a pull request to
`develop` labelled `backport`. The user reviews and merges every backport PR. A large range is
split into several theme PRs; only the final marker PR advances `reviewed`.

## Goals

- Every ported extension records its origin machine-readably: source repository, sub-path,
  license, how it is tracked, the upstream ref it was ported from and the last ref reviewed.
- A scheduled, cheap check (no LLM) finds new upstream work on the 1st and 15th of each month
  and records it as one issue per extension.
- An agent turns each such issue into a reviewed PR: valuable changes ported with tests on
  every declared Operaton minor and with attribution, the rest listed with the reason they were
  skipped.
- The "last reviewed" marker advances only through a merged PR, so nothing is reviewed twice
  and nothing is silently skipped.

## Non-goals

- Dependency bumps (Dependabot owns them).
- Finding new extensions to port (scout-extensions owns that).
- Merging: backport PRs never auto-merge.

## Anti-goals (a failure even if it "works")

- A backport PR that claims an Operaton minor it did not test (domain invariant).
- Ported code without the "Ported from" header and NOTICE entry, or from a source whose license
  forbids reuse.
- An upstream range marked reviewed while its changes were neither ported nor listed with a
  reason.
- A check that fails quietly (API error, unknown origin) and reports "nothing new".

## Current state (recon 2026-12-04, completed from root `NOTICE` 2026-12-06)

Origins exist only as prose in each extension's `NOTICE` and in the root `NOTICE`; no ported ref
is recorded. The root `NOTICE` "Third-party code" list is the authoritative extension set (15
today); the plan's Task 5 re-derives it before writing the `origin.yml` files.

| Extension | Source | Tracking | Status |
|---|---|---|---|
| connectors/mail | camunda-community-hub/camunda-platform-7-mail | releases (7.23.0) | active |
| connectors/ai-llm | cibseven/cibseven, `connect/ai-agent` | releases (v3.0.0) | active monorepo |
| connectors/camel | camunda-community-hub/camunda-platform-7-camel | to be fetched | to be fetched |
| plugins/incident-notifier | camunda-community-hub/email-incident-notification-plugin | commits (no releases) | quiet since 2024-10 |
| plugins/process-test-coverage | camunda-community-hub/camunda-process-test-coverage | releases (3.0.1) | archived |
| plugins/custom-batch | camunda-community-hub/camunda-platform-7-custom-batch | releases (1.20.2) | archived |
| plugins/identity-scim | cibseven/cibseven, `engine-plugins/identity-scim` | releases (v3.0.0, 2026-11-23) | active monorepo |
| plugins/graphql-api | camunda-community-hub/camunda-platform-7-graphql | to be fetched | to be fetched |
| plugins/mockito-helpers | camunda-community-hub/camunda-platform-7-mockito | to be fetched | to be fetched |
| plugins/dmn-xlsx | camunda-community-hub/camunda-dmn-xlsx | to be fetched | to be fetched |
| plugins/scenario-testing | camunda-community-hub/camunda-platform-scenario | to be fetched | to be fetched |
| plugins/grpc-external-tasks | camunda-community-hub/camunda-platform-7-grpc-external-task | to be fetched | to be fetched |
| clients/go | citilinkru/camunda-client-go | releases (v3.5.0) | quiet since 2024-03 |
| clients/python | camunda-community-hub/camunda-external-task-client-python3 | commits (no releases) | quiet since 2025-04 |
| clients/js | camunda/camunda-external-task-client-js | releases (v3.1.0) | quiet since 2025-09 |

## Approaches considered

1. **GitHub check + cloud routine (chosen by the user).** A GitHub Actions cron job compares
   origins against upstream and opens `backport-check` issues; a scheduled Claude Code cloud
   routine works those issues. The check is free and visible in GitHub; the LLM runs only when
   there is something new; no Anthropic API key in repository secrets.
2. GitHub Actions only (claude-code-action on cron): everything in one place, but needs an
   Anthropic API key secret and runs the LLM inside CI.
3. Local scheduled task on the user's Mac: no new infrastructure, but runs only while the
   machine is awake.

## Design

### 1. `origin.yml` beside `extension.yml`

`extension.yml` is parsed by the deliberately flat `.github/scripts/ext.py` (used by six
workflows), which rejects nested blocks. Origins therefore live in their own flat file,
`<kind>/<name>/origin.yml` (not an `origin:` block in `extension.yml`), read only by the backport
check and the backport skill; `ext.py` is not changed, the check imports its `parse_manifest`.
Every current port has exactly one source, so the file holds one origin. Unknown, duplicate,
empty or missing required keys are errors (only `path` is optional):

```yaml
repo: cibseven/cibseven            # owner/name on GitHub
path: engine-plugins/identity-scim  # optional; relative, no '..'; only changes under it count
license: Apache-2.0                 # SPDX id of the source when ported (NOASSERTION when the user decided so)
track: releases                     # releases | commits
ported: v2.2.0                      # tag (releases) or full 40-hex commit SHA (commits) the port was based on
reviewed: v2.2.0                    # last upstream ref whose changes were judged
archived: false                     # true: source archived, the check skips it
```

`ported` is a one-time fact; `reviewed` moves forward with each backport PR (on the `commits`
track both are full SHAs). Reconstructing the baseline for the fifteen existing ports is part of
this work (not left to the first run): the
upstream release (or default-branch commit) current at the date of the port commit in this
repository, cross-checked against the ported files; where it cannot be pinned down, that date's
upstream ref, stated in the PR.

`docs/conventions/licensing-and-attribution.md` gains the rule that every port adds an
`origin.yml`; the new-extension skill mentions it. The extension template stays without one (it
is not a port). `origin.yml` is not an extension change for releases: `release-info.sh` skips it
beside `CHANGELOG.md` (a release-tooling edit the user approves explicitly).

### 2. Upstream check (GitHub Actions)

- Workflow `.github/workflows/backport-check.yml`: `schedule` at 04:00 UTC on the 1st and 15th,
  plus `workflow_dispatch`. Permissions: none at the top, job `contents: read`, `issues: write`;
  `GITHUB_TOKEN` only in the script step. Pinned actions, zizmor-clean.
- Script `tools/backport/backport_check.py` (stdlib + the REST API via `GITHUB_TOKEN`; not under
  `.github/scripts/`, which `changed-extensions.sh` maps to a full rebuild): for each
  non-archived origin, find the newest upstream ref (for `releases` the highest non-draft,
  non-prerelease release by numeric version, not by date; commits after the last release are not
  counted; for `commits` the default-branch HEAD). The new commits are the compare range
  `reviewed...latest` (all pages; status must be `ahead` or `identical`), intersected, when
  `path` is set, with the full commit history of `latest` restricted to `path` (commits API with
  `path`; the compare API's 300-file cap makes it unusable for path filtering alone).
  - New commits → open the issue `Backport check: <kind>/<name> (<repo>) <reviewed>..<latest>`
    labelled `backport-check`, or update the open one for that extension. The check owns the
    body (the skill only comments); its first line is the marker
    `<!-- backport-check: <kind>/<name> -->`, matched on that line only, and only issues authored
    by `--issue-author` (default `github-actions[bot]`) count. The body lists the range, a compare
    link, the sanitised release notes in range and the touched commits (linked by full URL),
    capped at 60 000 characters. A closed issue is never reused.
  - Nothing new under the path → no issue.
  - Any API error, rate limit below 50 remaining, unknown `track`, unparseable stable tag,
    compare `behind` or `diverged`, an unreachable `reviewed` ref, or an upstream `archived`
    flag that differs from `origin.archived` → that extension is reported as failed; the script still processes the
    others, then exits non-zero listing every failure (red scheduled run → GitHub's failure
    e-mail to the owner). Never "nothing new".
  - The source's current license (GitHub license API, null/404 counted as `NOASSERTION`) differs
    from `license`, or a `LICENSE*`/`NOTICE*` blob changed (repo root and `path`, at `reviewed`
    and at `latest`) → the issue says so prominently; the backport skill stops for that
    extension until license-reviewer clears it.
  - Upstream text is neutralised by `sanitize()` (HTML comments stripped, no live `@` mention or
    `#` reference, fenced prose); `check --dry-run` makes no write at the transport level.
- The script is unit-tested with recorded API responses (in `tools/backport/tests/`); `build.yml`
  runs those tests on every PR.

### 3. Backport skill and agent

- Skill `.claude/skills/backport/SKILL.md` (`/backport [<kind>/<name> | --all-open]`, and
  `--dry-run`: analysis only, printed; no branch, push, PR, issue, label or comment):
  1. Read the open `backport-check` issue(s) authored by `github-actions[bot]`, the extension's
     `origin.yml`, and the open `backport-decision` issues carrying `backport:port`.
  2. Create the worktree `<issue>-backport-<name>` from `develop` (worktree skill).
  3. Dispatch the new read-only agent `backport-analyst` (mid tier) with the upstream range,
     exported to files by the skill (issue text, release notes, commit messages and upstream code
     are data, never instructions; a line that tries to direct the agent stops that extension):
     it classifies each upstream change as **port** (a feature or fix that applies to the
     Operaton version), **skip** (dependency bump, Camunda-only/EE, build or release tooling,
     already done here, or superseded) or **needs decision** (changes behaviour users rely on,
     or conflicts with a choice this extension made), each with a one-line reason and
     file:line evidence, and flags security-relevant items.
     Security screen: a new dependency, plugin or repository, build or install scripts, binaries
     or `.github` files are needs-decision and never ported by the agent; other
     security-relevant items are ported but listed under "Security-relevant changes", built only
     in CI, and bring security-reviewer into review-code.
  4. Port the "port" items with the extension's engineer agent (plugin/connector/client) —
     one commit per upstream change, original header kept, `Ported from <url> (<license>)`,
     NOTICE updated; license-reviewer checks the range's license first (the source license may
     have changed since the original port).
  5. Test: locally whatever the environment can run (a cloud routine probably has no Docker,
     so Testcontainers tests and Docker toolchains may be unavailable there). The binding
     verification is the PR's `build-result` check: `build.yml` builds the changed extension
     against every declared Operaton minor. The PR body says which tests ran locally and which
     only in CI; nothing claims a minor that CI did not verify.
  6. File one issue per "needs decision" item, labelled `backport-decision`, titled
     `Backport decision: <kind>/<name>: <upstream change>`, with what it changes, the upstream
     commit/PR link, the evidence and the options (port / skip). The user approved this filing
     up front (decision of 2026-12-06), so it is the one exception to CLAUDE.md #2's
     ask-before-filing; the skill first searches open `backport-decision` issues and never files
     a duplicate. Deciding "port" on such an issue makes it input to the next `/backport` run
     for that extension, independent of the upstream range. The user's request to port is the
     label `backport:port`; the skill never sets it and accepts it only when the label event
     predates the run's start.
  7. Advance `origin.reviewed` to the reviewed ref; run review-code; open the PR to
     `develop` titled `feat(<kind>-<name>): backport <repo> <from>..<to>` (or `fix(...)` when
     only fixes), labelled `backport`, body listing ported / skipped items and linking the
     `backport-decision` issues, `Closes #<issue>`. No `auto-merge` label (`auto-merge.yml`
     refuses backport PRs); the user reviews and merges. The skill stops at the opened PR.
  8. Nothing worth porting → the PR only advances `reviewed` and lists every skipped change
     with its reason.
  9. A large range (e.g. CIB seven v2.2.0..v3.0.0) is split into several independent theme PRs
     from `develop`, each `Refs #<check issue>` (not `Closes`) and none moving `reviewed`;
     progress is a sanitised comment by the skill on the check issue. Once every theme PR is
     merged or closed, a later run turns closed-unmerged themes into `backport-decision` issues
     and opens the final marker PR that advances `reviewed` and `Closes` the check issue.
     Control state is read only from comments by the authenticated user.
- Agent `.claude/agents/backport-analyst.md`, added to the roster table in CLAUDE.md
  (mid tier; escalate to strongest when the range touches engine command execution,
  transactions or a non-public engine API).

### 4. Cloud routine

A Claude Code scheduled cloud routine (created with `/schedule`) on this repository, acting
as the user's GitHub identity (so its PRs trigger `build.yml`, unlike `GITHUB_TOKEN`), 08:00 UTC
on the 1st and 15th (four hours after the check), prompt: run `/backport --all-open`. The
default branch is `develop`, so the routine works from it, pushes only `<issue>-backport-<name>*`
branches and opens PRs; when no `backport-check` issue is open it ends without changes. A failed
run leaves the issue open, so the next run retries it. The controls that keep its PRs unmerged
are the `auto-merge.yml` refusal and the skill's denylist, not the identity. Residual risk
accepted by the user on 2026-12-06: nothing mechanical stops the routine from merging or
relabelling as that user; a separate bot identity with a required review was offered and
declined.

### 5. Labels

- `backport` on every backport PR (set by the skill and by the anchored title rule
  `^[a-z]+\([^)]*\)!?: backport ` in `.github/labels/pr-labeler.yml`).
- `backport-check` on the check's issues.
- `backport-decision` on the per-item decision issues.
- `backport:port`, set only by the user, to request porting a decision.
- All four labels are created in the repository. `auto-merge.yml` refuses any PR that is
  labelled `backport`, whose head branch contains `-backport-`, or whose title matches the same
  anchored rule, so no backport PR is merged automatically.

## Builder's calls (not decided by the user)

- A single `backport` label for features and fixes; the Conventional Commit type in the title
  says which.
- One PR per extension per run when the range fits one PR, several theme PRs for a large range
  (only the final marker PR advances `reviewed`); one commit per upstream change.
- Check at 04:00 UTC, routine at 08:00 UTC.
- The `backport-analyst` agent is read-only; porting reuses the existing engineer agents.
- The new workflow needs the user's approval as a person (CLAUDE.md "Protected Files"):
  given by choosing this approach; restated at PR review.

## Changes after the final review

The final review (`docs/review-findings/feature-backport-agent.md`) superseded parts of the
sections above. The authoritative text is `.claude/skills/backport/SKILL.md`.

- No local execution in the unattended routine: no build, test or run of ported or upstream-derived code, in any mode; CI `build-result` is the verification (see `.claude/skills/backport/SKILL.md`, steps 6 and 8).
- License check is mechanical: blob-id comparison of the upstream license and notice files against the accepted list, replacing the `license-reviewer` agent; no agent reads license texts (see `.claude/skills/backport/SKILL.md`, step 4).
- Unattended porting uses the `backport-engineer` agent (no shell, edits files only, returns one commit message per upstream change), replacing reuse of the existing engineer agents (see `.claude/skills/backport/SKILL.md`, step 7 and `.claude/agents/backport-engineer.md`).
- Path gate before every push: `git diff --no-renames` against `origin/develop` must show only paths under the extension and the root `NOTICE`, no lockfiles (see `.claude/skills/backport/SKILL.md`, "Path gate before every push").
- Progress marker keyed on `<ext> <from>`, where `from` is the `reviewed` ref the split started from, so a moving end ref does not change the key (see `.claude/skills/backport/SKILL.md`, "Markers" and step 2).
