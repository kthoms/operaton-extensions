## 2026-12-06 — fix/gcp-pubsub-publisher-shutdown — double Publisher shutdown on close, diagnosable ordered-publish stall

- Mode: mediated (two rounds) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 3/3 (connector-engineer R1+R2, test-engineer+security-reviewer hybrid R1+R2, zero-context R1)
- CRITICAL: 0 | WARNING: 3 | SUGGESTION: 9 | NOTE: 11 — Fixed: 2 | Tracking proposed: 1 | Accepted as note: 1
- Per reviewer: connector: 1 RC (fixed), 7 SUGGEST, 7 NOTE; test+security: 1 RC (tracked), 1 WARNING, 2 SUGGEST, 4 NOTE, security 0; zero-context: 1 RC (already covered), 7 SUGGEST, 4 NOTE
- Per source (actionable/total): fidelity (inline, lead): Mostly addressed — the shutdown bug is fixed, the stall is only made diagnosable; second-opinion-intent: NOT_RUN (reason: not configured); external tools: NOT_RUN (reason: none configured); second-opinion-gate: NOT_RUN (reason: not configured); quality gate: not configured (all ship slots empty); unit tests: NONE configured in review (UNIT_TESTS_IN_REVIEW=none), the reviewers ran the changed test classes by hand

### Findings and outcome
- WARNING (connector RC1, confirmed by test-engineer R2): the concurrent-close test could not fail with the remove-guard reverted, since the new catch logs every second shutdown. Fixed: the test asserts no "Cannot shut down a publisher" WARN after every close thread finished; a mutation (remove → get in close()) made 2 of 9 tests fail, restored, 3 green runs.
- WARNING (zero-context RC9): no assertion that the shutdown failure is logged. Already covered by `aFailedPublisherShutdownIsLoggedWithTheConnectionAndTheReasonNotLost` (exact text, level, exception class, thread).
- WARNING (test-engineer RC1, connector R2 concurs): OrderedPublishFailureTest's CI stall ("no answer within 15000 ms") has no root cause; the change only makes it diagnosable. Connector R2: the 10 s total publish timeout bounds retries, so the client never completed the publish future; a key whose in-flight publish never answers stays busy, so every later message of that key times out until restart. Fixing it means recreating the publisher (the library itself holds the stuck message for the key) — a design change, proposed as a tracking issue.
- WARNING (test-engineer R2, connector #12): the guard in `publisher()`'s closed branch is reached only probabilistically by the 20-round race test; a deterministic test needs a pause point in production code. Left as is; the branch is the same remove-decides shape as close(), which is mutation-tested.
- SUGGEST (both domains, independently): two overlapping close() calls — the second returns at once and shuts the channels down while the first still flushes. Not a regression; callers close one at a time.

### Class
- Class: "a shared client resource shut down twice from a detached close thread"; sites: 2 in GcpConnection (close(), publisher() closed branch), both fixed through one chokepoint (`shutdownPublisher`, remove decides the owner). Sibling sweep: other connectors' `new Thread(` sites do not shut down a shared client from a detached thread (one example worker in plugins/grpc-external-tasks/example uses `new Thread(x::shutdown)` as a JVM shutdown hook on its own client, not shared).
- Repeat count: 1st fix of this shape (git log: no earlier fix) — below the guard threshold of 7, no mechanical guard; the class-level tests are the guard.

### Root cause + prevention
`Publisher.shutdown()` (google-cloud-pubsub 1.161.0) throws on a second call; `close()` iterated the map without claiming entries and its stopper threads had no handler, so a caller-shut-down or concurrently-closed publisher raised an uncaught exception. Prevention: whoever removes the publisher from the map shuts it down, and the stopper thread logs any failure at WARN with the cause.
