# Session: CloudEvents connector (connectors/cloudevents) — 2026-12-04

Branch: `feature/connector-cloudevents`. Sibling session files: `connector-pdf-2026-12-04.md` (same layout).

## Session Overview

Built the new `cloudevents` connector end to end: scaffold from the template, implementation, tests against every declared Operaton minor, documentation, example, catalog entry, and a two-round mediated code review. CloudEvents was built in parallel with nine other extensions in the same session. Nothing is committed yet: the work sits uncommitted in the worktree, pending the checkpoint commit.

## Completed Work

- Connector `cloudevents` (kind connector, Maven, status incubating, `since: 2.2`, compatibility 2.0, 2.1, 2.2): emits CloudEvents 1.0 over HTTP (binary or structured mode) from BPMN after the engine transaction commits, and receives CloudEvents over HTTP to start processes or correlate messages by event type and subject, with idempotency on the event id.
  - Outbound: `CloudEventTarget`, `CloudEventSender`, the `cloudevents` connector and `${cloudevents}` delegate, `EmitAction`, bounded `AfterCommitDispatcher`.
  - Inbound: `CloudEventRoute`, `CloudEventsHandler.handle(DeliveryRequest) -> DeliveryResponse`, in-memory and JDBC idempotency stores with claim ownership tokens, token check, origin allow list.
  - Modules: `cloudevents-connector`, `cloudevents-connector-spring-boot-starter` (servlet endpoint, `operaton.extensions.connector.cloudevents.*`), `example` (order fulfillment with ITs), parent `pom.xml`, `extension.yml`, README. A small JDK HTTP server for plain engines, off by default.
- Review (review-code, mediated, round 1 and round 2 plus second passes; reviewers connector-engineer with license lens, security-reviewer with release lens, test-engineer with docs lens, zero-context): verdict APPROVE-CONVERGENCE. All BLOCK and REQUEST_CHANGES items fixed, 0 deferred. Second-opinion gate and external tools were not configured (NOT_RUN). Details: `docs/review-findings/feature-connector-cloudevents.md`.
- Fixes after review (rounds 1-2): status decided by engine state; payload fragments removed from errors (`JsonErrors`); after-commit dispatcher; 503 for in-flight duplicates; claim ownership tokens; executions-only correlation; optional `$.x?` returns null; JDBC auto-commit restored; strict loopback literals; startup WARN without allowed origins; `maxVariableLength`; tests for `unsupported_specversion`, `engine_failure`, origin allow list and redirects; abandoned events reported on drain timeout; start-key state across tenants; `destroyMethod=""` on `cloudEventTargets`; sender executor shut down; README plain-engine close note.
- Verification of the final tree: 130 connector + 9 starter tests green on Operaton 2.0.0, 2.1.6 and 2.2.2; the full extension including the 5 example ITs green on 2.2.2 (before the last handler-only fix round, whose modules were re-run on all three minors). CI runs the matrix per declared minor again.
- Catalog: `README.md`, `connectors/pom.xml` (module added), `docs/backlog.md` updated.

## Pending Tasks

- Checkpoint commit, push, PR to `develop` and ship (review and docs steps are done; commit not made).
- Webhook sites that need the same fixes as the ones found here (the class has a sibling in `connectors/webhook`; being fixed on branch `fix/sibling-defects-from-extension-batch`, not in this branch):
  - `WebhookHandler` answers every non-acquired idempotency claim with the duplicate status, in flight or done (in-flight duplicate must be retryable, 503 with Retry-After).
  - Webhook `JdbcIdempotencyStore.release` and `InMemoryIdempotencyStore.release` delete without checking claim ownership (claim ownership tokens).
  - Webhook `JdbcIdempotencyStore.open()` sets auto-commit without restoring it.
  - The same-shape handling of status by engine message text, if the webhook handler has it, and any optional-value path that throws on absent data.
- Unfixed by decision: zero-context R5 (JVM-wide static connector wiring, a convention shared with redis, amqp, kafka, jms; five sites) is documented, not changed.
- Release is the user's decision (never from this flow).

## Key Decisions

| What | Why | Alternatives rejected | How validated |
|---|---|---|---|
| Default `AFTER_COMMIT` send runs on a bounded `AfterCommitDispatcher` (threads, queue, shutdown drain), dispatched off the engine's COMMITTED listener; the listener only submits | Retries with back-off inside the COMMITTED listener held the engine thread and its DB connection for up to 10 x maxBackoff | Sending inline in the listener; unbounded executor | `AfterCommitDispatcherTest`, abandoned-event reporting test; caps: timeouts and back-off 1 min, attempts 10; THROW only when a submission is rejected |
| Abandoned queued events are reported one by one on drain timeout (`AfterCommitSend` task carries description and handler) | A count alone hides which committed steps never announced their event | Log a count | Dispatcher test with blocked receiver and queued events, handler sees each id |
| HTTP status chosen by engine state (execution and definition queries), not by engine message text; new 500 `ambiguous_start_target` | Message text mislabelled a missing message start event as 409 `ambiguous_correlation_target` on 2.2.2 | Matching text of `CorrelateMessageCmd` | `HandlerFailureModesTest` against the real embedded engine; classification queries guarded so the original failure is still logged |
| Correlating routes use `MessageCorrelationBuilderImpl#executionsOnly()` (non-public API), failing loudly for any other builder class | Without it an unknown order started a new instance when the message name is also a start event, answering 200 `correlated` | Answer 202 honestly; document the fallback | `javap` on 2.0.0, source reading on 2.2.2; test with a BPMN that has the message on a start and an intermediate catch event; matrix run per minor in CI |
| In-flight duplicate answers 503 `delivery_in_progress` with `Retry-After`, a finished one answers the original result | A 200 for an unfinished claim made the broker stop retrying while the first delivery could still fail and release the claim | Same status for both | Test pinning the new contract; webhook has the same shape (see Pending Tasks) |
| Claim ownership tokens in both idempotency stores | A slow failing delivery deleted another delivery's live claim after the processing timeout | Delete by route and key only | Store contract test run against both stores |
| Payload fragments never reach messages, logs or stored stack traces: `JsonErrors` reports exception class plus line and column; cause dropped | Jackson's original message quotes the offending token, and messages are stored in the engine database and shown in Cockpit | Pass library message through | `PayloadFragmentsTest` (8 sites including logs and stack traces). Class of merged fix #96: this is the 2nd fix of this shape counted for cloudevents (the pdf connector counts separately), below the guard threshold of 7, so a class-level test and no mechanical guard |
| Optional `$.x?` with absent or non-JSON data yields null | The documented contract of `optional`; the code threw 422 first | Throw | Handler test with an event without data |
| `maxVariableLength` (default 4000): longer mapped value refused with 422 naming the variable; business key longer than 255 refused | Event data is attacker-sized and ends in a process variable column | Truncate silently | Handler tests at the boundary |
| JDBC store restores the connection's auto-commit on every path | A pool that does not reset it would hand the engine a committing connection | Rely on the pool | Store test |
| `isLoopback` accepts strict literals only; startup WARN when no allowed origins are configured | Hex-only host names (`cafe`) were treated as IP literals and resolved via DNS | Regex on hex characters | Target tests, handshake test |
| Compatibility 2.0, 2.1, 2.2 | Every claimed minor is built and tested | Wider claim | Embedded-engine tests per minor in the build matrix |

## Files Changed

- Modified: `README.md`, `connectors/pom.xml`, `docs/backlog.md`.
- New: `connectors/cloudevents/` (94 files excluding build output; `target/` folders and verify logs must not be committed), `docs/review-findings/feature-connector-cloudevents.md`, this file.

## Docs Updated

- Extension docs: `connectors/cloudevents/README.md`, `connectors/cloudevents/example/README.md`.
- Catalog and backlog: `README.md`, `docs/backlog.md`.
- Review record: `docs/review-findings/feature-connector-cloudevents.md`.
- No changelog (CHANGELOG_DIR not configured); no design docs outside the extension affected; no plan to archive.

## Session Stats

The transcript is shared by ten extensions built in parallel, so these numbers cover all of them.

- Wall time: 1 h 4 min 53 s (transcript timestamps 17:51:05 to 18:55:58 UTC).
- Working time (gaps under 5 min summed): about 47 min.
- Turns: 72 user prompts, 153 distinct assistant messages.

## Token Usage

Whole session (ten extensions), summed over distinct assistant messages:

| Input | Output | Cache create | Cache read | Total |
|---|---|---|---|---|
| 404 | 123,183 | 478,649 | 48,781,360 | 49,383,596 |

## To Resume

1. `cd` into the worktree `operaton-extensions-worktrees/feature-connector-cloudevents` (branch `feature/connector-cloudevents`).
2. Make sure `target/` folders and `*.log` files are not staged.
3. Run the checkpoint commit and ship (PR to `develop`); review findings file is present.
