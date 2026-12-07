## 2026-12-07 — feature/client-dotnet — .NET external task client and dotnet build/release wiring
- Mode: isolated (forced: the peer-messaging probe has not been run on this install) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 4/4 (+ second pass by client-engineer)
- CRITICAL: 0 | WARNING: 10 | SUGGESTION: 22 | NOTE: 27 — Fixed: 12 | Deferred: 0 | Dismissed: 2
- Per reviewer: client-engineer+docs-writer: 4 RC (all fixed), pass 2: 3 SUGGEST (2 fixed, 1 noted); security-reviewer+license-reviewer: 2 RC (fixed); test-engineer+release-engineer: 0 RC, 17 .NET + 2 Python tests added; zero-context: 4 RC (2 fixed, 1 duplicate of client-engineer, 1 dismissed)
- Per source (actionable/total): fidelity 1/1 (backlog row, removed in this PR); second-opinion-intent NOT_RUN (not configured); external tools NOT_RUN (none configured); second-opinion-gate NOT_RUN (not configured)
- Fixed: semaphore disposed under a running handler (unobserved ObjectDisposedException); fire-and-forget task failures now logged; task id escaped as one path segment, "." and ".." refused; Short/Xml/Bytes/Object/File variables (Go parity); fetched File without content refused on send; ClientAuth redaction tested; Dependabot nuget directories; dotnet added to docs/config language lists; README limitations.
- Dismissed: zero-context "each minor not verified" (compat-matrix.sh yields 2.0.0/2.1.6/2.2.2 dotnet entries; ITs run per minor); shutdown cancellation as unlock (kept as failure with retries counted down, matching Go and Rust).
- Out-of-scope sibling found: the Rust client did not escape task ids — fixed in its own PR (fix/rust-client-escape-task-id).
- Top patterns: fire-and-forget task errors, path segments from engine data, docs listing client languages by hand.
