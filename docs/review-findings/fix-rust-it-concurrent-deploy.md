## 2026-12-06 — fix/rust-it-concurrent-deploy — Rust client ITs deploy the shared process once

- Mode: isolated (one hybrid reviewer: test-engineer + client-engineer + security-reviewer, plus zero-context) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 2/2
- CRITICAL: 0 | WARNING: 3 (zero-context) | SUGGESTION: 5 | NOTE: 7 — Fixed: 2 | Dismissed: 2 | Deferred: 0
- Per source (actionable/total): fidelity (lead, synthetic intent from the PR 134 failure): 0/0; second-opinion-intent: NOT_RUN (reason: not configured); external tools: NOT_RUN (reason: none configured); test-engineer (hybrid): 1/6; zero-context: 2/9; second-opinion-gate: NOT_RUN (reason: not configured)
- Fixed: the example's deploy now uses duplicate filtering, like the main suite (zero-context 5/8); its failure message keeps the response body (test-engineer SUGGEST).
- Dismissed: zero-context 1 (a panicking first deploy retries the race): tokio's OnceCell runs one initializer at a time, and the next waiter re-runs it alone, so the retry is still serialized. Zero-context 3 (an engine per test): every test reads the single OPERATON_URL.
- Top patterns: tests that share one engine and deploy the same process key concurrently.
- Root cause + prevention: concurrent deployments of one key race in the engine (two definitions, one version), and starting by key then fails with "Query return 2 results instead of max 1". Class: 2 sites (clients/rust/tests/integration.rs, clients/rust/example/tests/example_integration.rs), both fixed. The go, python and js suites deploy a unique key per test and are not affected. First fix of this shape, below the guard threshold of 7, so no mechanical guard is added.
