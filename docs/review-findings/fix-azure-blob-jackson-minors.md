## 2026-12-11 — fix/azure-blob-jackson-minors — azure-blob on Operaton 2.0 and 2.1
- Mode: isolated — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 3/3
- CRITICAL: 0 | WARNING: 4 | SUGGESTION: 3 | NOTE: 8 — Fixed: 2 | Deferred: 0 | Dismissed: 2
- Per reviewer: fidelity: PASS; connector-engineer+security+license: 1 RC (fixed: README listed Jackson as a jar to install); zero-context: 3 RC (comment without a floor — fixed; "connector lacks Jackson at runtime" — dismissed: Jackson is the engine's, provided, as in azure-service-bus; other Azure Jackson artifacts — only jackson-datatype-jsr310 2.18.11 remains, tested on every minor)
- Per source (actionable/total): fidelity 0/0; second-opinion-intent NOT_RUN (not configured); external tools NOT_RUN (none configured); second-opinion-gate NOT_RUN (not configured)
- Root cause: the module imported jackson-bom 2.23.0 (a Dependabot bump of jackson.test.version), forcing databind 2.23 through azure-core; the FEEL engine of Operaton 2.0/2.1 bundles jackson-module-scala 2.21.1, which refuses databind ≥ 2.22. PRs into develop build only the newest minor, so the 2.0/2.1 legs were red unseen until the promotion PR.
- Sweep: 24 more modules carry databind 2.23 on 2.0/2.1 through the parent's jackson-bom without the module-scala conflict (kafka verified green); an audit of their 2.0/2.1 legs is proposed separately.
