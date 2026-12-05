# Session: MQTT connector (connectors/mqtt) — 2026-12-04

Branch: `feature/connector-mqtt`. Sibling session files: `connector-msgraph-2026-12-04.md` and the other extension sessions of the same day (same layout).

## Session Overview

Built the new `mqtt` connector end to end: scaffold from the template, implementation, tests against every declared Operaton minor, documentation, example, catalog entry, and a mediated code review with two rounds and a second pass. The connector was built in parallel with other extensions in the same session. Nothing is committed yet: the work sits uncommitted in the worktree, pending the checkpoint commit.

## Completed Work

- Connector `mqtt` (kind connector, Maven): publishes MQTT messages (3.1.1 and 5, QoS 0, 1 and 2) from BPMN service tasks after the engine transaction committed (`mqtt-publish` connector and delegate), and starts processes or correlates messages from subscribed topics, acknowledging a message only after the engine call succeeded; dead-lettering of poison messages, TLS with a private CA or a client certificate, MQTT 5 properties.
  - Modules: `mqtt-connector`, `mqtt-connector-spring-boot-starter`, `example` (cold-chain monitor on Spring Boot, PostgreSQL and Eclipse Mosquitto), parent `pom.xml`, `extension.yml`, README.
- Review (review-code, mediated, round 1, round 2 and second passes; reviewers connector-engineer with license-reviewer, security-reviewer, test-engineer, zero-context): 5 BLOCK in rounds 1 and 2 and 1 BLOCK in the second pass, all fixed, followed by the REQUEST_CHANGES. Details: `docs/review-findings/feature-connector-mqtt.md`.
- Verification of the final tree: 97 connector + 12 starter tests on 2.0.0, 2.1.6 and 2.2.2; 3 example ITs on 2.2.2.
- Catalog: `README.md`, `connectors/pom.xml` (module added), `docs/backlog.md` updated.

## Pending Tasks

- **Open user decision: oversized inbound payloads.** `max-body-bytes` is checked after the payload is in the heap (security review RC-3; no MQTT 5 maximum packet size is announced). Option A: send `max-body-bytes` (plus headroom) as the MQTT 5 maximum packet size, so the broker drops an oversize message and it is not dead-lettered (MQTT 3.1.1 has no such negotiation and still relies on the broker's limit). Option B: keep dead-lettering (an oversize payload is dead-lettered with an empty payload, today's behavior, tested by `InboundTest`) and document that the broker's message-size limit (for Mosquitto `message_size_limit`) is required. Path A loses the dead letter of oversize messages, path B keeps the memory exposure up to the broker limit.
- Checkpoint commit, push, PR to `develop` and ship (review and docs steps are done; commit not made).
- Brokers other than Eclipse Mosquitto (HiveMQ, EMQX, VerneMQ, AWS IoT Core, Azure IoT Hub) are not part of the test matrix (README says so).
- Release is the user's decision (never from this flow).

## Key Decisions

| What | Why | Alternatives rejected | How validated |
|---|---|---|---|
| HiveMQ MQTT client (`com.hivemq:hivemq-mqtt-client`, Apache-2.0) as a compile dependency; the public types never expose it | It speaks MQTT 3.1.1 and 5 and supports manual acknowledgement of received QoS 1 and 2 messages, which the inbound guarantee needs; license checked with `gh api repos/hivemq/hivemq-mqtt-client`; no third-party code copied | Eclipse Paho (EPL 2.0 / EDL 1.0): weaker manual-acknowledgement support, and the weak-copyleft EPL adds a license for no gain | Both protocol versions against a real Mosquitto: `PublishTest`, `PublishV3Test`, `InboundTest`, `InboundV3Test` |
| Outbound publish after commit (`AFTER_COMMIT`, default) from a transaction listener on `COMMITTED`, with a `DeliveryFailureHandler`; `failure-mode` `LOG` (default) or `THROW`; `IMMEDIATE` publishes inside the transaction | Nothing is published when the transaction rolls back; commit and publish are not atomic, so a failed publish is logged at ERROR and handed to the handler instead of vanishing | Publish inside the transaction only (a rollback cannot recall the message); an outbox (stated as out of scope in the README) | `AfterCommitFailureTest` (process committed and handler called; any exception from the send reaches the handler instead of escaping the commit), `ThrowModeTest` |
| Manual acknowledgement after the engine call: PUBACK/PUBREC only after the engine call succeeded, or after dead-lettering or skipping; engine failures retried in place with back-off up to `max-attempts`, then poison; one worker thread per subscription handling messages in order | At-least-once: a message must not be acknowledged before the process state exists; MQTT requires acknowledgements in delivery order, so concurrent handling of one connection is unsafe | Auto-acknowledge; a `concurrency` property | `InboundTest` (ack after success, retries, exhausted retries dead-lettered), `InboundOrderingTest` (25 QoS 1 messages, order preserved), `BrokerRestartTest` |
| Per-subscription callback executor (a single-thread executor per subscription session, shut down in `close()`): a full `prefetch` queue parks that executor, never the client library's shared application scheduler | Review BLOCK 1: the callback blocked a thread of the shared scheduler that also completes every publish acknowledgement of every client in the JVM, so a burst of poison messages with a full queue could stall the dead-letter publish itself | Blocking in the library's default callback thread | `ConsumerRobustnessTest` (`aFullPrefetchQueueDoesNotStallThePublishesOfTheSameBroker`) |
| The dead-letter topic must not be matched by any subscription filter: `TopicFilters.matches` (wildcards, `#` parent level, `$` topics, `$share/<group>/` and `$queue/` stripped) is checked per subscription and across subscriptions of one broker by `DeadLetterLoops` (cycle search; `on-poison: discard` ends a chain) | Review BLOCK 3: the default dead-letter topic `deadletter/<name>` under the filter `#` made the consumer read its own dead letters forever; cycles between two subscriptions (A `x/#` to `y/dl`, B `y/#` to `x/dl`) fail the same way | Equality check only; check per subscription only | `DeadLetterLoopTest` (reproduced with a real broker: 8463 dead letters in about 3 s before the fix), `TopicFiltersTest`, `DeadLetterLoopsTest`, `MqttSubscriptionTest` |
| One failure classifier `Mqtt5Failures.isFatal` with one `TRANSIENT_REASONS` set for CONNACK, SUBACK, PUBACK and PUBREC; a server DISCONNECT is never fatal; transient failures of the dead-letter publish are retried every `recovery-interval` with the original unacknowledged; only a refusal (not authorized, bad credentials, invalid topic, packet-level refusals) stops the consumer with an error | Review BLOCK 2 and the second-pass BLOCK: a transient dead-letter failure stopped the consumer for good, and a server DISCONNECT (graceful broker restart) or a transient PUBACK code (quota exceeded) was classed as refused | Classify per call site; treat every `Mqtt5MessageException` as a refusal | `Mqtt5FailuresTest` (table over the reason codes), `AclRefusalTest`, `RefusedSubscriptionTest`, `DeadLetterRetryTest`, `BrokerRestartTest` |
| Fresh client for every reconnect, and the epoch is fixed per client when it is built (`newClient(epoch, ...)`, the message carries the epoch of the connection it arrived on, not the one current when the callback runs) | An unacknowledged message of a dead connection must never be processed (its acknowledgement goes to the dead client and the broker redelivers it, so the engine call would run twice); the client library ends its message flow with the session, so a client cannot be reused | One long-lived client with automatic reconnect | `ConsumerRobustnessTest` (`aMessageOfAnOldConnectionIsNeverProcessedUnderTheNewConnectionsEpoch`), `BrokerRestartTest`, `SessionCloseRaceTest`, `CloseTest` |
| MQTT 3.1.1 limitations stated, not hidden: a 3.1.1 PUBACK has no reason code, so a QoS 1 publish or a dead-letter copy refused by ACL cannot be detected; every 3.1.1 subscription with `on-poison: dead-letter` logs a WARN at start; MQTT 5 only parameters are rejected (not dropped) for a 3.1.1 broker | Review escalation to BLOCK (documented behavior contradicted the protocol): with 3.1.1 a refused poison message is acknowledged and lost, so the operator must know to allow the publish on the broker or use MQTT 5 | Claim the refusal handling for both versions; silently drop MQTT 5 parameters | `PublishV3Test`, `InboundV3Test`, `AclRefusalTest` (MQTT 5 refusal against a Mosquitto with an ACL file; the 3.1.1 silence was shown with a probe against the same ACL) |
| TLS settings: server certificate and host name always verified (no switch), CA certificate (PEM) or trust store, client key store for mutual TLS, one `store-type` for both stores, a store password without its store fails at startup, passwords never logged | Review security RC-1 and RC-2: default-trust-only TLS forced operators of a private CA to change the whole JVM's trust store or to run without TLS | Default trust store only; a switch to skip verification | `TlsTest` (CA certificate and trust store trusted for both versions, JVM default does not trust the test CA, certificate for another host name refused, client certificate required, unreadable store never shows a password), `BrokerConfigTlsTest` |
| A business key never widens a correlation: for `correlate-message` a business key source without a value is poison even when the source is optional; a business key does not de-duplicate redelivered start messages (README says so) | A correlation without the key matches any waiting instance of the message name; the engine schema has only a non-unique index on the business key, so a redelivered start message starts a second instance | Correlate without the key; claim idempotency through the business key | `ConsumerRobustnessTest` (`aMissingOptionalBusinessKeyDeadLettersTheMessageInsteadOfCorrelatingAnyWaitingInstance`), `InboundTest` (`messageCorrelatesWithBusinessKeyAndCorrelationKeys`) |
| Message hygiene: `dltReason` is capped at 1 KiB and for an engine failure carries the exception class and the first line of its message only (cut at 120 characters, never splitting a surrogate pair); failure messages carry no credentials; the log shows topic and reason, never the payload | The dead-letter copy goes to a topic other clients may read and starts from the attacker-controlled user properties; engine exception text can echo business data. Class "process values in messages", below the guard threshold of 7: class-level tests, no mechanical guard | Pass the full engine text into the dead letter | `ConsumerRobustnessTest` (`theDeadLetterReasonIsCappedAndCarriesNoMoreThanTheStartOfTheEngineMessage`, `truncateKeepsTheLimitAndNeverSplitsASurrogatePair`), `AfterCommitFailureTest` (`publishNowReportsTheFailureWithoutCredentials`), `OutboundMessageTest` |

## Files Changed

- Modified: `README.md`, `connectors/pom.xml`, `docs/backlog.md`.
- New: `connectors/mqtt/` (`target/` folders and verify logs must not be committed), `docs/review-findings/feature-connector-mqtt.md`, this file.

## Docs Updated

- Extension docs: `connectors/mqtt/README.md` (when to use, delivery semantics, installation, usage, failure handling, configuration, compatibility, development and design notes), `connectors/mqtt/example/README.md`.
- Catalog and backlog: `README.md`, `docs/backlog.md`.
- Review record: `docs/review-findings/feature-connector-mqtt.md`.
- No changelog (CHANGELOG_DIR not configured); no plan to archive.

## Session Stats

The transcript is shared by several extensions built in parallel, so these numbers cover all of them.

- Wall time: 3 h 36 min 50 s (transcript timestamps 17:51:04 to 21:27:54 UTC).
- Working time (gaps under 5 min summed): about 73 min.
- Turns: 112 user prompts, 227 distinct assistant messages.

## Token Usage

Whole session, summed over distinct assistant messages:

| Input | Output | Cache create | Cache read | Total |
|---|---|---|---|---|
| 600 | 175,840 | 1,240,016 | 93,012,385 | 94,428,841 |

## To Resume

1. `cd` into the worktree `operaton-extensions-worktrees/feature-connector-mqtt` (branch `feature/connector-mqtt`).
2. Make sure `target/` folders and `*.log` files are not staged.
3. Answer the oversize-payload decision (A or B above), then run the checkpoint commit and ship (PR to `develop`); the review findings file is present.
