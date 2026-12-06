# Session: npm publish for "Patch Release All" runs — 2026-12-06

## Session Overview
Fix of a bug found while rebasing #147 onto #148: `publish-npm.yml` refused npm packages released by a "Patch Release All" run.

## Completed Work
- New run/tag binding for patch-all runs on `main` (release job + finalize job of that extension and branch, tag parent on the branch, release commit within the run window); old binding unchanged for minor and single-branch releases.
- `schedule` dropped from the accepted run events.
- Docs: `.github/workflows/README.md` (Publish npm), `docs/conventions/repository-design.md` (npm packages).

## Key Decisions
- Finalize job required as well (security review): the release job also succeeds in a dry run and uploads a package; the finalize job runs only for real releases.
- Time window via ISO-8601 UTC string comparison (GitHub returns `…Z` for both commit and run timestamps, verified live).
- Rejected: writing the tag SHA into the artifact (stronger, also for the old path, but changes release-extension.yml's artifact contract; left for a separate change if wanted).

## Pending Tasks
- Merge after #147 (the "scheduled run only dispatches" statement holds once #147 is on develop).
- Pre-existing, not addressed: two release lines of one npm client in one patch-all run would collide on the artifact name `release-<ext>`.

## Files Changed
`.github/workflows/publish-npm.yml`, `.github/workflows/README.md`, `docs/conventions/repository-design.md`, `docs/review-findings/fix-npm-publish-patch-release-all.md`, this file.

## To Resume
Branch `fix/npm-publish-patch-release-all`; the hand-test harness extracted the "Check the release" step and stubbed `gh` (cases listed in the review-findings file).
