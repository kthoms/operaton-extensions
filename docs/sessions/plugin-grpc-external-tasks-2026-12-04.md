# Session: gRPC External Tasks plugin (plugins/grpc-external-tasks) — 2026-12-04

Branch: `feature/plugin-grpc-external-tasks`. Sibling session files: the other extension sessions of the same day (same layout).

## Session Overview

Built the new `grpc-external-tasks` plugin end to end: scaffold from the template, implementation, tests against every declared Operaton minor, documentation, example, catalog entry, and a mediated code review with two rounds and a second pass. The plugin was built in parallel with other extensions in the same session. Nothing is committed yet: the work sits uncommitted in the worktree, pending the checkpoint commit.

## Completed Work

- Plugin `grpc-external-tasks` (kind plugin, Maven): serves the external task API over gRPC from the engine's JVM (fetch-and-lock with long polling over a bidirectional stream, complete, unlock, handle failure, handle BPMN error, extend lock, binary variable content), with typed variables, TLS and mutual TLS, bearer-token / client-certificate / SPI authentication and the engine's authorization and tenant checks. A small Java client is included.
  - Modules: `grpc-external-tasks-plugin`, `grpc-external-tasks-plugin-spring-boot-starter`, `example` (an order process with a Java gRPC worker against PostgreSQL with authorization on), parent `pom.xml`, `extension.yml`, README, NOTICE.
- Review (review-code, mediated, round 1, round 2 and a second pass; reviewers plugin-engineer, test-engineer with release-engineer, docs-writer, zero-context): 3 BLOCK confirmed and fixed, 1 BLOCK disputed, REQUEST_CHANGES fixed, then a second pass that found a wake storm, also fixed. Details: `docs/review-findings/feature-plugin-grpc-external-tasks.md`.
- Verification of the final tree: 93 plugin + 6 starter tests on 2.0.0, 2.1.6 and 2.2.2; 6 example ITs on 2.2.2.
- Catalog: `README.md`, `plugins/pom.xml` (module added), `docs/backlog.md`, root `NOTICE`.

## Pending Tasks

- Checkpoint commit, push, PR to `develop` and ship (review and docs steps are done; commit not made).
- Limits stated in the README and not worked around: a task created on another cluster node is found only at the poll interval; a result the Java client cannot report (`Complete` or `HandleFailure` fails) is logged and not retried, the task runs again when its lock expires; not supported are `deserialize_values`, OBJECT variables in Java serialization, a failure with variables and `processInstanceVariableEquals` filters.
- Process data quoted by an engine or library exception can appear in the engine's own logs (README, "Limits").
- Release is the user's decision (never from this flow).

## Key Decisions

| What | Why | Alternatives rejected | How validated |
|---|---|---|---|
| Partial port of camunda-platform-7-grpc-external-task (Apache-2.0, commit 5577280) limited to three files: the `.proto` (adapted), `WireValues` and `VariableConverter`, each with the original header, the commit and its changes, listed in NOTICE (with the original's NOTICE text); server, dispatcher, authentication, client and starter are written new. The wire format is renamed (package, service, messages) and deliberately incompatible, with a fetch that answers with a list of tasks | The original is a Spring starter on a third-party gRPC starter, answers with a reduced task, handles one task per request, ignores the variables of a BPMN error and has no authentication, TLS or limits; direct copies must be attributed. The review found `VariableConverter` ported without attribution (BLOCK) | Reusing the original contract; copying its server | NOTICE and file headers (README "Development", NOTICE "Ported from" and "Reimplemented"); `WireValuesTest`, `VariableConverterTest`; the missing attribution was found by the docs-writer and fixed |
| Long polling parks one dispatcher thread on the engine's `ProcessEngineImpl.EXT_TASK_CONDITIONS` signal (an external task was created), a wake-up after this server unlocked or failed a task, or the poll interval; a bounded pool tries waiting requests oldest first as their stream's user. A waiting request holds no database connection and no thread | The engine offers no public hook for "a task was created"; the REST long polling uses the same in-JVM signal. The signal is not public API, so the README states it; it is identical in 2.0.0, 2.1.6 and 2.2.2 (checked by the plugin-engineer with `javap` on all three). Tasks no signal announces (expired lock, elapsed retry timeout, other node) are found at `poll-interval-millis` | A thread or a connection per waiting request; polling only | `AuthenticationAuthorizationTest` (`waitingForTasksNeverNeedsAThreadOrAConnectionPerRequest`), `FetchAndLockTest`, `FetchDispatcherTest`; all tests run on 2.0.0, 2.1.6 and 2.2.2 |
| Authentication maps a credential to an engine user: bearer token (SHA-256 digests compared in constant time, never logged), client certificate (CN is the user id, verified chain), or a `GrpcAuthenticator` SPI asked first; every engine call runs as that user (`IdentityService.setAuthentication`, cleared after the call), groups and tenants read from the identity service without any authentication set. Wrong credentials fail with UNAUTHENTICATED and never fall through to anonymous | The engine has no notion of a gRPC credential; running as the user makes the engine's authorization and tenant checks decide what a worker may fetch and complete | Running every call as an admin; a plugin-own permission model | `AuthenticationAuthorizationTest` (`aWrongTokenIsRefusedAndNeverFallsThroughToAnonymousAccess`, `theEngineAuthorizationOfTheAuthenticatedUserApplies`, `theEnginesTenantCheckApplies`, `theAuthenticationOfOneCallNeverLeaksIntoTheNextOneOnTheSameThread`, `customAuthenticatorsAreAskedFirstAndCanRefuse`, `groupsAndTenantsOfTheUserComeFromTheEngineIdentityService`), `NettyTransportTest` (`theClientCertificateAuthenticatesTheUserNamedByItsCommonName`, `theEngineAuthorizationAppliesToTheUserOfTheCertificate`) |
| The plugin refuses to start without any way to authenticate callers (opt-in `allow-anonymous`), with engine authorization disabled (opt-in `allow-without-authorization`), and in plaintext on a non-loopback address (opt-in `allow-insecure-transport`); invalid limits, short or shared tokens and inconsistent TLS settings have no opt-in | A silent open server in front of an engine is an incident; the default must be safe and every relaxation must be a named, visible choice | Warn and start; one global "insecure" switch | `PluginConfigurationTest` (`theEngineIsRefusedWithoutAnyWayToAuthenticateCallers`, `theEngineIsRefusedWithoutAuthorizationUnlessTheOptInIsSet`, `plaintextOnAnotherThanALoopbackAddressNeedsTheExplicitOptIn`, `bearerTokensMustBeLongDistinctAndBelongToANamedUser`, `everyNumericLimitRefusesInvalidValues`) |
| TLS and mutual TLS in the built-in Netty server: key store switches TLS on, `tls.client-auth` `none`, `optional` or `require`, client trust only from a configured trust store or CA (the JVM default trust is never used for clients); unusable material fails the start naming file and property | Workers connect across a network; certificates are the way to authenticate without a shared secret | TLS only in front of the server; JVM default trust for clients | `NettyTransportTest` (`tlsWithTheCaCertificateOrATrustStoreOfTheClient`, `aClientThatDoesNotTrustTheServerCertificateOrSpeaksPlaintextCannotConnect`, `mutualTlsRequiresAClientCertificateOfTheTrustedCa`, `unusableTlsMaterialFailsTheEngineStartWithTheFileAndTheProperty`), `PluginConfigurationTest` (`tlsSettingsAreConsistent`) |
| Errors are gRPC statuses chosen by exception type with a fixed description: `BadUserRequestException` (also what the engine raises for a task not locked by the worker) maps to FAILED_PRECONDITION after the plugin has validated arguments itself (INVALID_ARGUMENT); a `GetBinaryVariable` on an Object or Json variable is FAILED_PRECONDITION, not INTERNAL (review REQUEST_CHANGES) | The status is a contract for clients and must not depend on message text, which the engine may change or which may carry data | Mapping by message text; INTERNAL for everything unexpected | `FetchAndLockTest` (NOT_FOUND and FAILED_PRECONDITION assertions, the Object-variable case at `GetBinaryVariable`), `AuthenticationAuthorizationTest` (`everyUnaryCallIsRefusedByTheEngineForAUserWithoutPermissions`) |
| Session registry cleanup: every stream the server ends (invalid request, limit, PERMISSION_DENIED, fetch failure, half-close completion) goes through one `markDone`, which removes the session; ending a stream releases its waiting requests from the pending count by dropping them directly, with no wake-up and no sweep | Review BLOCK 1: the registry was cleaned only on cancel and on `onError`, so every server-ended stream leaked for the life of the engine. The first fix woke the dispatcher on every stream end, which let an authenticated caller trigger a full sweep with an invalid request (second pass, wake storm) | A periodic reaper; the wake-up of the first fix | `StreamSessionRegistryTest` (`streamsEndedByTheServerAreNotKeptForever`, `streamsCompletedAfterAHalfCloseAndCancelledStreamsAreRemoved`, `streamsFailedByALimitAreRemoved`, `theWaitingRequestsOfACancelledStreamStopCountingAtOnce`, `endingStreamsCostsNoEngineCommandAndNeverTriggersASweep`) |
| RESOURCE_EXHAUSTED from the server-wide limit of waiting requests (`max-pending-requests`) carries the trailer `operaton-retry-later: later`; the Java client retries a RESOURCE_EXHAUSTED only with the trailer, any other is a limit of the request itself and ends the subscription. The trailer is built only for the server-wide limit and only honoured on RESOURCE_EXHAUSTED | Review BLOCK 2: every capacity refusal ended a subscription permanently, against the README ("a refusal that waiting does not fix"). The status code alone cannot tell the two cases apart | Retrying every RESOURCE_EXHAUSTED; retrying none | `ExternalTaskClientTest` (`aResourceExhaustedWithTheRetryLaterTrailerIsRetriedAndOneWithoutItIsFinal`, `aWorkerRefusedByTheServerWideLimitGetsItsTasksOnceCapacityIsFree`, `theRetryLaterTrailerIsHonouredOnResourceExhaustedOnly`, `everyStatusTheClientTreatsAsFinalEndsTheSubscriptionAndOthersAreRetried`); no server-side spoof path read by the plugin-engineer in the second pass |
| `Unlock` takes no worker id: any user with `UPDATE_INSTANCE` on the task's process can unlock any worker's lock, as `ExternalTaskService.unlock(String)` and the REST API | Parity with the engine and REST (plugin-engineer ruling on the test-engineer's warning); the README states it in the Calls table so nobody assumes more | A worker id on the request that the engine would not check | `FetchAndLockTest` (`unlockMakesTheTaskAvailableToTheOtherWorker`); the engine's behaviour read by the plugin-engineer |
| Message hygiene: statuses, plugin messages and logs never contain a variable value; exception classes are logged, never messages; failed authentication is logged at WARN with the peer address, at most once a minute per peer, never the credential | Process data and credentials must not reach logs or clients; the engine's own logs may still quote process data, which the README states | Passing engine messages into status descriptions | `MessageHygieneTest` (`noValueOfARequestReachesAStatusDescriptionOrTheLog`, `anEngineFailureNeverPutsItsMessageIntoTheStatusOrTheLog`), `NettyTransportTest` (`aFailedAuthenticationIsLoggedAtWarnWithThePeerAddressOncePerMinuteAndNeverWithTheCredential`, `aCallWithoutAnyCredentialIsLoggedAtWarnOnceAsWell`), `PluginConfigurationTest` (`theSettingsNeverPrintTheirSecrets`) |

## Files Changed

- Modified: `README.md`, `NOTICE`, `plugins/pom.xml`, `docs/backlog.md`.
- New: `plugins/grpc-external-tasks/` (`target/` folders and verify logs must not be committed), `docs/review-findings/feature-plugin-grpc-external-tasks.md`, this file.

## Docs Updated

- Extension docs: `plugins/grpc-external-tasks/README.md` (when to use and limits, installation for a plain engine, Spring Boot and a shared engine, security model, calls, variables, Java client, configuration, compatibility, example, development and design notes), `plugins/grpc-external-tasks/NOTICE`, `plugins/grpc-external-tasks/example/README.md`.
- Catalog and backlog: `README.md`, `docs/backlog.md`, root `NOTICE`.
- Review record: `docs/review-findings/feature-plugin-grpc-external-tasks.md`.
- No changelog (CHANGELOG_DIR not configured); no plan to archive.

## Session Stats

The transcript is shared by several extensions built in parallel, so these numbers cover all of them.

- Wall time: 4 h 4 min 20 s (transcript timestamps 17:51:04 to 21:55:25 UTC).
- Working time (gaps under 5 min summed): about 93 min.
- Turns: 146 user prompts, 283 distinct assistant messages.

## Token Usage

Whole session, summed over distinct assistant messages:

| Input | Output | Cache create | Cache read | Total |
|---|---|---|---|---|
| 764 | 214,864 | 1,379,963 | 137,693,585 | 139,289,176 |

## To Resume

1. `cd` into the worktree `operaton-extensions-worktrees/feature-plugin-grpc-external-tasks` (branch `feature/plugin-grpc-external-tasks`).
2. Make sure `target/` folders and `*.log` files are not staged.
3. Run the checkpoint commit and ship (PR to `develop`); the review findings file is present.
