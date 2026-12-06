## 2026-12-06 — feature/ci-skip-metadata-builds — no builds for documentation/metadata-only changes; PRs into develop build the newest Operaton minor
- Mode: isolated (5 agents: release-engineer, security-reviewer, docs-writer, zero-context, fidelity) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 5/5, plus a focused second pass (release-engineer)
- Fidelity: Mostly addressed
- CRITICAL: 3 | WARNING: 14 | SUGGESTION: 9 | NOTE: 9 — Fixed: 15 | Deferred: 0
- Per reviewer: release-engineer 2 BLOCK + 3 RC; security-reviewer 1 BLOCK + 5 RC; docs-writer 5 RC; zero-context 3 RC; fidelity 3 WARNING
- Per source: second-opinion NOT_RUN (not configured); external tools NOT_RUN (none configured); quality gate commands NOT_RUN (not configured)
- Top patterns: a run that is the only full verification must not be cancelled (concurrency per push); the PR gate before a release must verify every claimed minor (PRs into main and release/** build all); file selection must see renames and non-ASCII paths
- Root cause + prevention (the Maven download failure found in the release check of #144): the "Download Maven" step's mirror fallback (MVNW_REPOURL) was not kept for later steps, so mvn-retry.sh's ./mvnw re-downloaded from Central (the wrapper keys the distribution by URL) and failed without a retry. 5th fix of the Maven-download class (1ad9b2f, c3cc523, 3739874, 88205d8): below the guard threshold; fixed at the chokepoint (mvn-retry.sh retries the distribution download and uses the mirror for it) and the steps persist MVNW_REPOURL; MvnRetryTest pins it.
