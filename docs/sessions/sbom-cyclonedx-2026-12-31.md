# Session Overview

Issue #508: every extension release now ships a CycloneDX SBOM (JSON, schema 1.6), made the way
operaton/operaton makes its own, without test and development dependencies. The user decided it is
made at release time only (no update on every POM change, nothing committed). Every extension kind
was verified locally, and an import into Dependency-Track 4.14.8 was tested.

## Completed Work

- Opened the issue, then implemented `.github/scripts/sbom.sh` (one generator per build kind) and
  `.github/scripts/sbom_check.py` (checks every SBOM, fails the release on any problem), with
  `test_sbom_check.py` and `test_sbom_sh.py`.
- Wired it into `release-extension.yml` (after build and tag, before the tag is pushed), the two
  JReleaser configs (SBOM attached to the GitHub release, signed and checksummed for Java), and the
  `release` profile of `parent/pom.xml` (one `<artifactId>-<version>-cyclonedx.json` per module to
  Maven Central).
- Tooling pins in `tools/sbom/` (hashed Python requirements, `go.mod`/`go.sum`, dotnet tool
  manifest, Dockerfile pinning the trivy and CycloneDX CLI images by digest), kept current by
  `dependabot.yml`, never auto-merged (`auto-merge.config.yml`).
- Verified every extension kind locally; imported one SBOM per build kind into Dependency-Track
  4.14.8 (every component listed).
- Review ran in mediated mode with 4 reviewers. Critical finding F1: patch releases check out
  `release`, which lacks the SBOM tooling. Fixed with an explicit error in the workflow step
  (`::error::` when `.github/scripts/sbom.sh` is missing) plus a docs note.

## Pending Tasks

Open user decisions:

- Bring the SBOM tooling to `release` before the 2027-01-01 04:00 UTC monthly Patch Release All
  (until then that run fails at the SBOM step, before its tag is pushed).
- Whether Maven `provided` dependencies stay in the SBOM (currently they do: the engine and Spring
  Boot appear at the build version, so Dependency-Track reports against that version).
- The labels `dependencies:nuget` and `dependencies:docker` are missing (the new Dependabot entries
  use them).
- Then checkpoint/ship the branch as a PR to `main`.

## Key Decisions

1. **Release time only.** Why: the user said updating on every POM change is not needed.
   Rejected: a committed SBOM refreshed per POM change. Validated: the workflow runs only in
   `release-extension.yml`; the check requires the working tree unchanged.
2. **Native generator per ecosystem, trivy only for composer and ruby.** Why: measured in the
   session (transcript): native tools resolve the real runtime graph and respect build-tool scope;
   trivy alone over-reported or mis-scoped in the ecosystems that have native tools. Rejected:
   trivy for everything (one tool, simpler). Validated: local runs per kind, `sbom_check.py`
   cross-checks against what each build tool reports.
3. **Dev-only exclusion by build-tool scope data, never by names.** Why: a test library an
   extension needs at runtime (`plugins/mockito-helpers`: Mockito, JUnit) is a runtime dependency.
   Rejected: a name denylist. Validated: unit tests in `test_sbom_check.py`.
4. **No `vulnerabilities` section.** Why: findings frozen at release go stale, and trivy's rating
   methods make Dependency-Track reject the document (operaton/operaton#3855). Validated: the
   Dependency-Track 4.14.8 import.
5. **Explicit error instead of silent skip when `release` lacks the tooling (F1).** Why: a patch
   release without an SBOM would violate "every release ships one". Rejected: skipping the step.
   Validated: review; the step greps for the script before running.

## Files Changed

`.github/auto-merge.config.yml`, `.github/dependabot.yml`, `.github/jreleaser/jreleaser.yml`,
`.github/jreleaser/jreleaser-client.yml`, `.github/scripts/jreleaser-config.sh`,
`.github/scripts/sbom.sh`, `.github/scripts/sbom_check.py`, `.github/scripts/test_sbom_check.py`,
`.github/scripts/test_sbom_sh.py`, `.github/workflows/release-extension.yml`,
`.github/workflows/README.md`, `docs/conventions/repository-design.md`,
`docs/conventions/versioning-and-release.md`, `parent/pom.xml`, `tools/sbom/` (7 files).
20 files, +2372/-8 against 6808c1875 (uncommitted).

## Docs Updated

`docs/conventions/repository-design.md#sbom-cyclonedx`, `docs/conventions/versioning-and-release.md`,
`.github/workflows/README.md`, this session summary. No plan to archive (no `docs/plans/` file for
this branch). No changelog (CHANGELOG_DIR unset).

## Session Stats

- Wall time: 63.9 min (2026-12-31 08:36:56Z to 09:40:52Z, this transcript only)
- Working time: about 28.7 min (assistant turns with a gap under 5 min)
- Turns: 392 assistant messages, 14 string user messages (includes injected agent messages and a
  continuation summary)
- Response latency after a user message: avg 42 s, max 389 s (10 samples)

## Token Usage

| input | output | cache create | cache read | total |
|---|---|---|---|---|
| 808 | 495,974 | 1,436,324 | 99,934,469 | 101,867,575 |

## To Resume

Decide the three open questions, then run `/ship`. After the merge, the SBOM tooling must be on
`release` before the 2027-01-01 04:00 UTC Patch Release All, or that run fails at the SBOM step.
