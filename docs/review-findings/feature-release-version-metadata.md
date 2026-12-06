## 2026-12-06 — feature/release-version-metadata — released versions in install metadata, starter includes, Dependabot minor on release branches
- Mode: isolated (5 agents: release-engineer, test-engineer + docs-writer lens, connector-engineer + security lens, zero-context, fidelity) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 5/5
- Fidelity: Mostly addressed (pending by plan: release/connectors/s3/0.1.x, webhook release)
- CRITICAL: 2 | WARNING: 12 | SUGGESTION: 12 | NOTE: 14 — Fixed: 14 | Deferred: 0 (rest answered/declined with reasons in the PR)
- Per reviewer: fidelity 1 CRITICAL + 3 WARNING; release-engineer 1 BLOCK (same as fidelity's) + 1 RC; test-engineer 1 BLOCK + 5 RC; connector-engineer 3 RC; zero-context 9 RC + 11 SUGGEST
- Per source: second-opinion-intent NOT_RUN (not configured); external tools NOT_RUN (none configured); quality gate commands NOT_RUN (not configured); unit tests: none existed for the scripts (this PR adds .github/scripts/test_ext.py)
- Top patterns: a renamed manifest key with a reader left behind (jreleaser-config.sh); hand-written doc placeholders in three shapes (VERSION, &lt;version&gt;, a malformed <version><version>); install coordinates that miss a published module (typed-variables-plugin-test)
- Prevention: class tests in test_ext.py (every manifest key a script reads is in the schema; every manifest passes manifest-check), manifest-check validates the documentation's <version> snippets and the coordinates against the published modules
