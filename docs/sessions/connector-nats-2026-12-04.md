# Session: NATS connector (connectors/nats) — 2026-12-04

Branch: `feature/connector-nats`. Sibling session files: `connector-mqtt-2026-12-04.md` and the other extension sessions of the same day (same layout).

## Session Overview

Built the new `nats` connector end to end: scaffold from the template, implementation, tests against every declared Operaton minor, documentation, example, catalog entry, and a mediated code review with two rounds and two second passes. The connector was built in parallel with other extensions in the same session. Nothing is committed yet: the work sits uncommitted in the worktree, pending the checkpoint commit.

## Completed Work

- Connector `nats` (kind connector, Maven): publishes to NATS subjects and JetStream streams after the engine transaction committed (`nats-publish` connector and `natsPublish` delegate), requests and awaits replies (`nats-request`, `natsRequest`), and starts processes or correlates messages from JetStream durable pull consumers, acknowledging only after the engine call succeeded; dead-lettering of poison messages, TLS with a CA or trust store, mutual TLS, user/password, token, `.creds` file.
  - Modules: `nats-connector`, `nats-connector-spring-boot-starter`, `example` (order intake on streams `ORDERS` and `ORDER_STATUS`), parent `pom.xml`, `extension.yml`, README.
- Review (review-code, mediated, round 1, round 2 and two second passes; reviewers connector-engineer with license-reviewer, security-reviewer, test-engineer, zero-context): 2 BLOCK (non-ASCII header values) and the REQUEST_CHANGES, all fixed. Details: `docs/review-findings/feature-connector-nats.md`.
- Verification of the final tree: 213 connector + 21 starter tests; per-minor results in the PR.
- Catalog: `README.md` and `connectors/pom.xml` (module added) updated.

## Pending Tasks

- Checkpoint commit, push, PR to `develop` and ship (review and docs steps are done; commit not made).
- Server setups other than a single `nats:2.12` with JetStream (clusters, Synadia Cloud) are not part of the test matrix; the README names them as usable but the tests run against one container (README Compatibility and Development).
- Release is the user's decision (never from this flow).

## Key Decisions

| What | Why | Alternatives rejected | How validated |
|---|---|---|---|
| Official client `io.nats:jnats` 2.27.0 (Apache-2.0) as compile dependency; no code ported | Official client with JetStream, pull consumers and `ackSync`; license-reviewer confirmed Apache-2.0 and no new dependency or adopted code in the fixes (review notes 12, 20, 26) | A hand-written protocol client | Every test runs against a real `nats:2.12.15-alpine` started with `-js` (Testcontainers): `PublishTest`, `RequestTest`, `InboundTest` |
| Inbound is JetStream pull consumers only; core NATS subscriptions are not offered | A core subscription is at-most-once: a message arriving while the engine is down or failing is gone and there is no acknowledgement to hold back, so the at-least-once guarantee cannot be given (README "Why no core subscriptions inbound") | Core subscriptions as an inbound source; push consumers | `InboundTest` (acknowledge only after the engine call, retries, dead-lettering, redelivery) |
| After-commit publish stays inline in the `COMMITTED` listener, bounded: one attempt, no retry loop, `timeoutMs` capped at 60000 (default 5000), first connection waits up to `connection-timeout` (5 s); failures go to the `DeliveryFailureHandler` (`LOG` default, `THROW`) | Review note 9 judged it compliant with "bound timeouts and attempts tightly"; the trade-off is stated in the README: the publish holds the job thread and a database connection while it waits, and commit and publish are not atomic (a crash in between loses the message) | Handing the publish to an executor (adds a lost-message window on shutdown and an unbounded queue); a retry loop inside the commit | `PublishTest`, `PublishFailureTest`, `AfterCommitFailureTest`, `FailureModeThrowTest` (failure thrown as `NatsDeliveryException`, commit stays) |
| Header values: the client library accepts printable ASCII only, so the values the connector writes itself (four `Operaton-*` headers, every `Dlt-*` header) are percent-encoded (RFC 3986; `%`, `+`, leading and trailing spaces and all non-printable-ASCII bytes); public `NatsHeaderCodec.decode(String)` for Java consumers; user-supplied header values that are not printable ASCII fail as a parameter error naming the header, never the value | Review BLOCK 1 and 2: a non-ASCII business key (`Müller-1`) broke every publish and bypassed the failure handler after commit; a non-ASCII `Dlt-Reason` made the dead-letter publish fail on every cycle, so the message looped | Checking CR/LF only; silently dropping non-ASCII values; encoding user-supplied headers behind the user's back | `HeaderEncodingTest`, `HeaderValuesTest`, `HeaderWritersTest`, `OutboundMessageTest` (`Müller-1` sent as `M%C3%BCller-1`, reproduced on a real server by the test-engineer) |
| Inbound sources `header:<name>` (percent-decodes names starting with `Operaton-` or `Dlt-`), `header-decoded:<name>` (decodes any name), `header-raw:<name>` (exactly as sent) | Second-pass #15: the connector's own producer and consumer did not round-trip a business key; the prefix auto-decode is a documented interop trade-off (a foreign `Operaton-*` header holding `%20` is read decoded), so `header-raw:` is the escape | Plain `header:` with no decoding (no round trip); decoding every header | `ValueSourceTest`, `InboundTest`, `HeaderValuesTest` |
| System subjects are rejected on publish and request: everything starting with `$` (`$JS.API.*`, `$KV.*`, `$SYS.*`) and `_INBOX.*`; no opt-in; also rejected as dead-letter subject | Security RC1: a subject taken from process data could administer JetStream, write a key-value bucket or spoof a reply | A deny-list of selected subjects; an opt-in switch | `OutboundMessageTest`, `NatsSubscriptionTest`, `NoValueLeakTest` |
| `processHeaders` defaults to off | Security finding 5: the business key (often an order or customer identifier) and process ids went to every subscriber of the subject unasked, and no sibling connector sends them by default | Default on | `PublishOptionsTest` (processHeaders false and true, `traceparent`/`tracestate` defaults), `HeaderWritersTest` |
| Dead letter size handling: the copy is checked against the connection's `max_payload` (the `Nats-Msg-Id` is part of the check); when too large, the copied original headers are dropped, then `Dlt-*` values are shortened to 128 characters; when even that does not fit, or the dead-letter stream refuses with its `max_msg_size` after the same steps, the message is terminated (TERM) with an ERROR log (stream and sequence, no payload); every shrinking is marked with `Dlt-Truncated` (`headers` or `values`) and logged at WARN | Second-pass #16, #22-#24: a dead letter without a size check was refused on every cycle and the message stayed stranded (NAK forever); shrinking was silent | Negative acknowledgement forever; failing silently | `DeadLetterSizeTest` (max_payload and dead-letter stream `max_msg_size` cases, `Dlt-Truncated`, TERM), `InboundTest` |
| `max-deliver` must not be lower than `max-attempts` (unless `-1`, `on-poison: reject`, or `bind: true`); the subscription is rejected at start naming both settings; unexpected errors NAK and become poison when the server's delivery count reaches `max-attempts` | Zero-context R1 (confirmed): the server stops redelivering before the message is judged poison, so it is neither acknowledged nor dead-lettered | Accepting the combination and documenting it | `NatsSubscriptionTest`, `InboundTest` |
| TLS: server certificate and host name verified; `ca-certificate` (PEM) or trust store, client key store for mutual TLS; `opentls://` URLs (trust-all) are rejected unless `allow-insecure-tls` is set (documented as man-in-the-middle exposure, for a throw-away test server only) | Security finding 4: jnats turns `opentls://` into a trust-all context, so a URL typo or an environment value could disable verification | Passing URLs through unchecked | `TlsTest`, `ServerConfigTest`, `NatsConnectorAutoConfigurationTest` |
| Message hygiene: incident texts name the parameter and the limit, never a parameter value, a message body or the library's parse text (cause stays chained); `Dlt-Reason` capped at 1024 characters, encoded header values at 4096; `deliveryCount` failures are logged instead of defaulting silently; log lines carry never the payload | Class "process values in messages": the dead-letter copy goes to a subject others may read, and incidents are stored in the engine database; below the guard threshold of 7, so class-level tests and no mechanical guard | Library text in the incident; an unbounded reason | `NoValueLeakTest` (a marker value through every message-building site, cause chain checked), `DeadLetterSizeTest`, `HeaderValuesTest` |

## Files Changed

- Modified: `README.md`, `connectors/pom.xml`.
- New: `connectors/nats/` (`target/` folders and verify logs must not be committed), `docs/review-findings/feature-connector-nats.md`, this file.

## Docs Updated

- Extension docs: `connectors/nats/README.md` (when to use, delivery semantics, installation, usage, header encoding, failure handling, configuration, compatibility, development and design notes), `connectors/nats/example/README.md`.
- Catalog: `README.md`.
- Review record: `docs/review-findings/feature-connector-nats.md`.
- No changelog (CHANGELOG_DIR not configured); no plan to archive.

## Session Stats

The transcript is shared by several extensions built in parallel, so these numbers cover all of them.

- Wall time: 3 h 39 min 18 s (transcript timestamps 17:51:04 to 21:30:22 UTC).
- Working time (gaps under 5 min summed): about 75 min.
- Turns: 121 user prompts, 240 distinct assistant messages.

## Token Usage

Whole session, summed over distinct assistant messages:

| Input | Output | Cache create | Cache read | Total |
|---|---|---|---|---|
| 638 | 188,050 | 1,285,387 | 102,656,167 | 104,130,242 |

## To Resume

1. `cd` into the worktree `operaton-extensions-worktrees/feature-connector-nats` (branch `feature/connector-nats`).
2. Make sure `target/` folders and `*.log` files are not staged.
3. Run the checkpoint commit and ship (PR to `develop`); the review findings file is present.
