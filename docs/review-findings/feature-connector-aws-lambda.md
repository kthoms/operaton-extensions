## 2026-12-10 — feature/connector-aws-lambda — AWS Lambda connector
- Mode: isolated (forced: 7 extensions reviewed in parallel; the peer-messaging probe has not been run) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 5/5 (+ second pass by zero-context, then a second fix round)
- CRITICAL: 0 | WARNING: 13 | SUGGESTION: 36 | NOTE: 34 — Fixed: 20 | Deferred: 0 | Dismissed: 1
- Per reviewer: fidelity: PASS, 2 low (fixed); connector-engineer+license-reviewer: 3 RC (fixed); security-reviewer+release-engineer: 0 RC, 4 SUGGEST (fixed); test-engineer+docs-writer: 0 RC, LambdaInvokeProtocolTest (26 tests) added; zero-context: 5 RC (fixed); pass 2: 2 RC + 3 SUGGEST (fixed)
- Per source (actionable/total): fidelity 2/2; second-opinion-intent NOT_RUN (not configured); external tools NOT_RUN (none configured); second-opinion-gate NOT_RUN (not configured)
- Fixed: an Unhandled function failure became a BPMN error that ends an uncaught execution with no incident (default now fails the job for anything but a Handled error); socket timeout equal to the job lock (worst case now below it, enforced as the SDK apiCallTimeout, startup WARN otherwise); JSON writer stringifying unsupported values, cycles and blow-up; credential providers claimed without their SDK modules; vacuous credential-leak tests; lenient boolean parsing; no function allow-list; LocalStack published on all interfaces in the example.
- Dismissed: `since: 2.2` vs compatibility from 2.0 (majority convention).
- Class finding left for its own change: the aws-sqs-sns, s3 and history-archive-s3 example compose files (and most others) publish ports on all interfaces.
- Top patterns: failure modes that end silently in the engine, timeouts not reconciled with the job lock.
