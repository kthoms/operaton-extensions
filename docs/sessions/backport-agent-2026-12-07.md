# Session: Backport agent (origin.yml, upstream check, /backport skill) — 2026-12-07

Branch: `feature/backport-agent`. Sibling session files: the other extension sessions of the same days (same layout).

## Session Overview

Built the backport agent: a way to keep the ported extensions (15 of them, each ported from an upstream project) in step with their upstream. The work has four parts: an `origin.yml` per ported extension that records the upstream repository, the license, the tracking mode and the `reviewed` ref; a scheduled upstream check (`backport-check.yml`) that opens and updates one issue per extension with a new upstream range; a `/backport` skill that turns those issues into backport pull requests (license check, commit classification, security screen, porting, path gate, PR); and a Claude Code cloud routine that runs `/backport --all-open` on the 1st and 15th. The branch is at 17 commits on top of `develop` plus uncommitted changes from the final review fix pass and this docs step. This docs step makes no commit, push or PR, and the cloud routine is not yet created.

The final review (4 reviewers, zero-context included) returned APPROVE-CONVERGENCE with no CRITICAL left open after the fix pass. One item was deferred to the user (NOTICE in Java jars, see Pending Tasks).

## Completed Work

- `origin.yml` for each of the 15 ported extensions (`clients/go`, `clients/js`, `clients/python`, `connectors/ai-llm`, `connectors/camel`, `connectors/mail`, `plugins/custom-batch`, `plugins/dmn-xlsx`, `plugins/graphql-api`, `plugins/grpc-external-tasks`, `plugins/identity-scim`, `plugins/incident-notifier`, `plugins/mockito-helpers`, `plugins/process-test-coverage`, `plugins/scenario-testing`), with the tracking mode (`releases` or `commits`), `ported` and `reviewed` refs, and the upstream license.
- `tools/backport/backport_check.py`: the upstream check CLI (`check`, `sanitize`, the `--dry-run`, `--issue-file` and `--upstream` test options) and its test suite (`tools/backport/tests/test_backport_check.py`, with fixtures).
- `.github/workflows/backport-check.yml`: scheduled at 04:00 UTC on the 1st and 15th, opens, updates and closes `backport-check` issues; `auto-merge.yml` refuses any PR labelled `backport`, whose head branch contains `-backport-`, or whose title matches the backport rule.
- `.claude/skills/backport/SKILL.md` (the `/backport` skill, with fixtures for the injection and clean-issue dry runs), `.claude/agents/backport-analyst.md` (read-only classifier) and `.claude/agents/backport-engineer.md` (no shell, edits files only; used by the unattended routine). `CLAUDE.md` roster updated.
- Attribution: root `NOTICE` and per-extension `NOTICE` files updated for the ported sources; the source headers of the five `plugins/process-test-coverage` Java files adjusted per the holder rulings. The `scenario-testing` holder line is kept (ledger ruling).
- `.github/scripts`: changes for the metadata file `origin.yml` in `changed-extensions.sh`, `changelog.sh` and `release-info.sh` (the sibling-consumer finding of the review); `test_ext.py` tests added.
- Final review fix pass (see Key Decisions): path gate before every push, mechanical license blob check (no agent reads license texts), `sanitize --line` defuses `<`, `>` and Markdown links, commit messages scanned as prose, `since` bound from the oldest compare-set committer date, `backport-engineer` for the unattended routine, `--no-renames` in the path gate.

## Pending Tasks

- Checkpoint commit, push, PR to `develop` and ship. The review and docs steps are done; the commit is not made. The uncommitted set is the 14 modified files and 2 new files listed under Files Changed.
- Post-merge (after the PR lands in `develop`):
  1. Run the check workflow by hand (`backport-check.yml`, workflow_dispatch) and read the issues it opens.
  2. Create the cloud routine on this repository: schedule `0 8 1,15 * *` UTC, prompt `/backport --all-open`, acting as the user's GitHub identity (created with `/schedule`).
  3. Watch the routine's first run end to end: it must leave issues open on failure, open PRs labelled `backport` only, and never merge.
  4. Live auto-merge refusal test: a PR labelled `backport` (or with a `-backport-` head branch) must be refused by `auto-merge.yml`; confirm on a real PR.
  5. Confirm `develop` branch protection requires `build-result`, so a backport PR cannot merge without CI.
- User decision: NOTICE inside Java jars. The review found Java jars ship no NOTICE (`parent/pom.xml`). This is a pre-existing class across all Java extensions on a critical path, so it was kept out of this branch and is raised as a separate change. The attribution gap for the ported Java extensions stays until that change lands.
- User decision (from the review, not blocking): the routine acts as the user's GitHub identity, so nothing mechanical stops it from merging or relabelling as that user. Accepted by the user on 2026-12-06; a separate bot identity with a required review was offered and declined.

## Key Decisions

Rulings are from the build ledger (`.superpowers/sdd/2026-12-06-backport-agent/progress.md`) and the final review (`docs/review-findings/feature-backport-agent.md`).

| What | Why | Alternatives rejected | How validated |
|---|---|---|---|
| Implementers never commit; the controller commits each task by explicit path, then builds the review package | CLAUDE.md "Subagents stop at the artifact" outranks the skill's implementer-commits step; same commits, one extra controller step | Implementer commits, as the skill's first draft said | Process ruling; commits inspected per task |
| Task 6 (agents, CLAUDE.md) ran in parallel with Task 2 (tools/backport) on disjoint files | Disjoint file sets; a mixed commit would be caught at `git add` | Serial tasks | Per-task `git add` by path |
| Mail extension compared over `extension/core` only (tree-derived) | The ported sources live there; build files only change upstream elsewhere | Whole upstream tree | Task 5 baseline run |
| `scenario-testing` tracks commits, `ported` = `reviewed` = `8eff19ed` (master) | The port came from a prerelease line that the releases track ignores; the latest stable 1.1.1 is behind it, so a compare would fail forever | Releases track | Ledger ruling; Task 5 baseline |
| `dmn-xlsx` tracks commits, `ported` = `reviewed` = tag `0.4.0` | Master is 15 files ahead (perf PR #74) and upstream is quiet; a releases track would hide unreleased improvements | Releases track | Ledger ruling; first dry run lists dependency bumps to skip |
| `grpc-external-tasks` tracks commits, pinned to `5577280a` (the commit recorded in its NOTICE) | Fidelity to the recorded provenance | Re-pinning to a release | Identical sources to the NOTICE record |
| Unattended routine never builds or runs ported or upstream-derived code locally; CI `build-result` is the verification | Upstream code runs with the maintainer's credentials in the context; the PR body says "Not built or tested locally; CI is the verification" | Local build before the PR | Skill steps 6 and 8; grep for `mvnw`, `npm`, `pip`, `go`, `cargo` in the skill. Cost: less signal before a PR is opened (CI still gates) |
| Unattended porting uses `backport-engineer` (no shell, edits only, returns one commit message per upstream change) | Upstream prose and code reach the porting step; a shell would allow running it | Reusing the existing engineer agents (which have a shell) | Agent file tool list; security-reviewer pass 2 |
| Path gate before every push: `git diff --no-renames --name-only origin/develop...HEAD` must show only the extension path and the root `NOTICE` | A moved file out of a protected path would otherwise go unseen; `--no-renames` shows its source path | Gate only at PR review | Security-reviewer pass 2 (REQUEST_CHANGES, fixed); pass 3 (`--no-renames` fixed) verified by tests and grep |
| License check is mechanical: blob ids of `LICENSE*`/`NOTICE*` (case-insensitive, including LICENCE and COPYING) at `reviewed` and `latest` are compared against the accepted list; no agent reads license texts | Keeps upstream license prose out of the agent context; a harmless LICENSE edit stops the extension until a person clears it by PR | `license-reviewer` agent reads the texts | Security-reviewer pass 2 (P2-2); tests in `test_backport_check.py` |
| Upstream commit messages are scanned as prose: hits stop the extension, and the analyst still runs untold; code and patch hits stay advisory | A commit message can carry instructions to the agent; code hits (30 javadoc lines in cibseven connect/ai-agent) would stop too much | All hits stop; all hits advisory | Security-reviewer pass 2 (P2-3); the narrowed P3 pattern kept the javadoc lines advisory |
| `sanitize` defuses `<`, `>` and Markdown links with `--line`; its output is fenced; only upstream and analyst text goes through it | Injection through issue bodies and PR bodies; the skill's own markers are added after sanitising, never through it | Sanitising the skill's own structure | Injection fixtures in `.claude/skills/backport/fixtures/`; review pass 3 fixes |
| `since` for the compare is the oldest committer date of the compare set, not `reviewed`'s committer date | `reviewed`'s date would silently drop old-dated merged commits (first draft bug) | `reviewed`'s committer date | Review fix D-i; tests in `test_backport_check.py` |
| Progress marker keyed on `<ext> <reviewed>` (the `from` ref the split started from), not on the moving end ref | A moving end ref would make a resumed run miss its own progress comment | Keyed on the end ref | Skill step 2 and the "Markers" rule |
| Control state read only from comments by the authenticated user, and only from the marker on the first line | A look-alike marker in an upstream-quoted comment must not steer the routine | Any comment | Skill "Markers" rule; tests |
| Stops clear as documented: license stop clears when a maintainer merges the license change; injection and error stops are listed per type in the skill | Every stop has a stated way out, so the routine is never stuck silently | Undocumented stops | Skill "Stops and how they clear" |
| `Closes` and `Refs` rules: a backport PR for a split theme uses `Refs #<check issue>`; only the final marker PR `Closes` it | Only the final marker PR may advance `reviewed` and close the check issue | Every PR closes | Skill steps 10 to 12 |
| Upstream `NOTICE` holder kept for `scenario-testing` (the upstream NOTICE names the main developer) | The holder is supported by the upstream NOTICE; removal would be a 69-file header edit | Remove the holder line | Ledger ruling |
| `process-test-coverage` keeps the pre-existing Camunda header line in two files where the port has only FlowSquad | Over-attribution cannot breach Apache-2.0; removal could under-attribute | Remove the line | Ledger ruling |
| Java jars NOTICE gap (`parent/pom.xml`) goes to the user as a separate change | Pre-existing across all Java extensions, on a critical path; not a backport concern | Fold into this branch | Review finding 7; Pending Tasks |
| Routine runs as the user's GitHub identity, so its PRs trigger `build.yml` (a `GITHUB_TOKEN` PR would not) | CI must run on backport PRs; the residual risk (no mechanical block on merge as the user) is accepted | A separate bot identity with a required review (offered, declined) | User decision 2026-12-06 |
| Review fidelity finding F7: the 8 vs 15 commit count was a miscount; issue #186 lists all 15 commits of the compare range | Fidelity check against the issue | Trusting the 8 | Ledger ruling; the issue is the evidence |

## Files Changed

Committed on the branch (17 commits, 70 files against the `develop` tip):

- Skill and agents: `.claude/skills/backport/SKILL.md` and fixtures, `.claude/agents/backport-analyst.md`, `.claude/agents/backport-engineer.md` (new), `.claude/skills/new-extension/SKILL.md`, `CLAUDE.md` (roster row).
- Check tool and tests: `tools/backport/backport_check.py`, `tools/backport/tests/test_backport_check.py`, `tools/backport/tests/fixtures/`.
- Workflows and labels: `.github/workflows/backport-check.yml` (new), `.github/workflows/auto-merge.yml`, `.github/workflows/build.yml`, `.github/workflows/README.md`, `.github/labels/pr-labeler.yml`, `.github/scripts/release-info.sh`, `.github/scripts/changed-extensions.sh`, `.github/scripts/changelog.sh`, `.github/scripts/test_ext.py`.
- Ported extensions: 15 `origin.yml` files, 13 per-extension `NOTICE` files plus the root `NOTICE`, and the source headers of `plugins/process-test-coverage` (5 Java sources).
- Conventions and design: `docs/conventions/licensing-and-attribution.md`, `docs/conventions/README.md`, `docs/conventions/contributing-an-extension.md`, `docs/superpowers/specs/2026-12-04-backport-agent-design.md`, `docs/superpowers/plans/2026-12-06-backport-agent.md`.

Uncommitted (the final review fix pass and this docs step):

- Modified: `.claude/agents/backport-analyst.md`, `.claude/skills/backport/SKILL.md`, `.github/scripts/changed-extensions.sh`, `.github/scripts/changelog.sh`, `.github/scripts/test_ext.py`, `.github/workflows/README.md`, `.github/workflows/backport-check.yml`, `CLAUDE.md`, `NOTICE`, `docs/conventions/licensing-and-attribution.md`, `plugins/process-test-coverage/NOTICE`, `tools/backport/backport_check.py`, `tools/backport/tests/test_backport_check.py`, and the spec (this docs step).
- New: `.claude/agents/backport-engineer.md`, `docs/review-findings/feature-backport-agent.md`, `docs/sessions/backport-agent-2026-12-07.md` (this file).

## Docs Updated

- Spec: `docs/superpowers/specs/2026-12-04-backport-agent-design.md` gained a "Changes after the final review" section at the end (five one-line entries pointing at `.claude/skills/backport/SKILL.md`). The rest of the spec is unchanged.
- Plan: `docs/superpowers/plans/2026-12-06-backport-agent.md` stays where it is; nothing is archived.
- Skill and conventions: `.claude/skills/backport/SKILL.md` (final review rules), `docs/conventions/licensing-and-attribution.md` (the origin and license rules for ported code), `.github/workflows/README.md` (the new workflow).
- Review record: `docs/review-findings/feature-backport-agent.md`.
- Changelog: none. `CHANGELOG_DIR` is not configured in this repository.
- Extension catalog: no change (the backport agent is not an extension).

## Session Stats

Derived from the timestamps of the transcript file `88be2b79-b736-4947-a55b-82077ec7c26f.jsonl` (2857 lines, every record with a timestamp, UTC).

- Wall time: 3 days 17 h 49 min 4 s (first record 2026-12-04 05:10:16 UTC, last 2026-12-07 22:59:21 UTC). This includes idle gaps between sessions.
- Working time: about 1 h 19 min, the sum of the gaps between consecutive records that are under 5 minutes.
- Turns: 14 user prompts (user records with text content; tool results excluded), 275 distinct assistant messages (de-duplicated by message id).

## Token Usage

Whole transcript, summed over the distinct assistant messages' `usage` blocks (de-duplicated by message id, so the streamed copies of one message are counted once), with a python3 one-liner over the jsonl.

| Input | Output | Cache create | Cache read | Total |
|---|---|---|---|---|
| 664 | 221,752 | 1,306,943 | 75,930,130 | 77,459,489 |

The total is the four columns added. Cache read dominates because every turn re-reads the prompt cache.

## To Resume

1. `cd` into the worktree `operaton-extensions-worktrees/feature-backport-agent` (branch `feature/backport-agent`).
2. Run `git status --short`. Stage by explicit path only (the 14 modified files, the 2 new files and this session file); never `git add -A`.
3. Run the checkpoint commit and ship (PR to `develop`). The review findings file is present.
4. After the merge, work through Pending Tasks in order (check workflow by hand, the cloud routine, its first run, the auto-merge refusal test, `develop` protection), and take the NOTICE-in-jars decision to the user.
