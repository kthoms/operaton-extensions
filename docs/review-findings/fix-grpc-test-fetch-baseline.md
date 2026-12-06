## 2026-12-06 — fix/grpc-test-fetch-baseline — grpc stream test takes its fetch baseline once the count is stable

- Mode: isolated (test-engineer with the plugin lens, plus zero-context) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 2/2
- CRITICAL: 0 | WARNING: 2 (zero-context) | SUGGESTION: 5 | NOTE: 4 — Fixed: 1 | Dismissed: 1
- Per source (actionable/total): test-engineer 1/6; zero-context 1/5; second-opinion: NOT_RUN (not configured); external tools: NOT_RUN (none configured)
- Fixed: the quiet window grew from one 300 ms interval to 1 s (three equal reads 500 ms apart), against a late re-fetch round on a slow runner (both reviewers).
- Dismissed: "the stable wait could absorb the regression": the baseline is taken before any stream ends. A mutation that adds wake() to FetchDispatcher.drop failed the test (expected 6, but was 81).
- Root cause + prevention: FetchDispatcher.submit wakes the dispatcher after each enqueue, which re-fetches the pending requests asynchronously. The test read its baseline before those fetches ran and blamed them on the ended streams. Class: 1 site (the only test that counts FetchExternalTasksCmd). First fix of this shape, below the guard threshold.
