# Session: Microsoft Graph connector (connectors/msgraph) — 2026-12-04

Branch: `feature/connector-msgraph`. Sibling session files: `connector-google-workspace-2026-12-04.md`, `connector-cloudevents-2026-12-04.md` (same layout).

## Session Overview

Built the new `msgraph` connector end to end: scaffold from the template, implementation, tests against every declared Operaton minor, documentation, example, catalog entry, and a mediated code review with a second pass. The connector was built in parallel with other extensions in the same session. Nothing is committed yet: the work sits uncommitted in the worktree, pending the checkpoint commit.

## Completed Work

- Connector `msgraph` (kind connector, Maven): Outlook mail send (with attachments), SharePoint/OneDrive upload, download and list, Teams channel messages, Planner and To Do task creation through Microsoft Graph from BPMN service tasks, with client-secret, certificate and refresh-token authentication, a retry policy and optional BPMN error mapping.
  - Modules: `msgraph-connector`, `msgraph-connector-spring-boot-starter`, `example` (contract approval process, WireMock stub of the token endpoint and Graph), parent `pom.xml`, `extension.yml`, README.
- Review (review-code, mediated, round 1, round 2 and second pass; reviewers connector-engineer, security-reviewer, test-engineer, zero-context): 1 BLOCK (size-limit int-cast overflow) and the REQUEST_CHANGES fixed; second passes done. Details: `docs/review-findings/feature-connector-msgraph.md`.
- The BLOCK has the same shape in the `s3` and `sftp` connectors; that is fixed separately on `fix/sibling-defects-from-extension-batch`, not in this change.
- Verification of the final tree: 118 connector + 6 starter tests; per-minor results in the PR.
- Catalog: `README.md`, `connectors/pom.xml` (module added), `docs/backlog.md` updated.

## Pending Tasks

- Checkpoint commit, push, PR to `develop` and ship (review and docs steps are done; commit not made).
- The connector was never run against a real Microsoft 365 tenant (README says so): the permissions and requests follow the Graph reference pages and are tested against WireMock stubs of the Graph and Entra protocols.
- Release is the user's decision (never from this flow).

## Key Decisions

| What | Why | Alternatives rejected | How validated |
|---|---|---|---|
| No Microsoft Graph SDK and no Azure Identity/MSAL: plain OAuth2 and REST over the JDK `HttpClient`, with a small JSON reader copied from the sibling `chat` connector | The SDK pulls in dozens of jars (Kiota, OkHttp, Jackson) for seven requests, and each is a version conflict in another team's engine. The price (no managed identity, device-code flow, workload identity federation or persistent token cache) is stated in the README | Graph SDK for Java, Azure Identity | WireMock stubs of the token endpoint and Graph (`GraphClientTest`, `TokenProviderTest`); engine tests in `GraphEngineTest` |
| Three auth modes: client secret, certificate (RS256 JWT assertion, JDK `SHA256withRSA`, 10 minutes) and refresh token (delegated). Teams post and To Do create need the delegated mode | Graph offers no application permission for sending a channel message or creating To Do tasks, so those two operations cannot run as the application | Application permissions only (would leave Teams and To Do unusable) | `TokenProviderTest`, `TokenRotationTest`; README documents the delegated-only operations |
| BPMN errors are opt-in via `bpmnErrorOn` (400, 403, 404, 409 only); anything else stays an incident | An unhandled BPMN error would end the execution silently; the default is the incident | Always map errors to BPMN errors | `GraphLimitsTest` (list form, lower case, dashes, unlisted kind stays `GraphApiException`), `GraphEngineTest` |
| Retry rules: 429 retried for every operation; 502/503/504 and I/O failures only for repeatable requests (reads, token request, uploads with `conflictBehavior=replace`); uploads with `fail` or `rename` and all POST operations are never retried, and a POST 503 is not retried | Nothing documents that a 5xx POST was not executed, so a repeat could send a second mail or create a second task or file; 429 is documented as "request failed" | Retry everything; retry nothing; retry POST 503 when `Retry-After` is present (trade-off recorded in the review, user may decide) | `GraphUploadRetryTest` (rename/fail not retried, replace retried), `GraphLimitsTest` (upload retried after 502) |
| `Limits.readCapped` is the single read path, `Limits.MAX_BYTES = Integer.MAX_VALUE - 9`; all size limits are validated to 1..MAX_BYTES; a call's `maxSize` can only lower `max-download-bytes` | Review BLOCK: `(int) Math.min(maxBytes + 1, ...)` overflowed with a huge limit, read zero bytes and let an empty file overwrite a document; `maxSize` from process data also raised the operator's guard | Clamp at each call site; let `maxSize` raise the limit | `GraphHugeLimitTest` (huge values through every limit source fail loudly), `GraphAccountConfigTest`, `GraphActionTest` |
| `RefreshTokenStore` SPI (default in memory; Spring bean replaces it) holding the rotated refresh token with a SHA-256 fingerprint of the configured token the chain started from; a changed configured token wins; a stored token that Entra rejects is replaced once by the configured one | Entra rotates refresh tokens and a token lives a bounded time; memory only forgot the rotation at restart, and a valid stored token of an old user would otherwise beat a newly configured one silently | Memory only without a documented mitigation; stored token always wins | `TokenRotationTest` (rotation, restart, changed configured token, rejected stored token); README section "Refresh token lifetime and rotation" |
| `authority` and `base-url` must be https (http only for localhost, 127.0.0.1, [::1]); the download redirect and `@odata.nextLink` are checked the same way, and the token is never sent to the redirect target | An http endpoint would send the secret, assertion or refresh token in clear text; a redirect must not move file content over http or the token to another host | Trust the configuration | `GraphUrlSecurityTest`, `GraphClientTest` (nextLink confined to the base host) |
| Bounded token lock and defaults: a job waits at most `request-timeout` for another job's token request; token request retried once, at most 10 s; defaults 30 s request timeout / 2 retries / 20 s max retry wait give a worst case of 230 s, below the 300 s default job lock; a startup WARN per account whose worst case exceeds `lockTimeInMillis` | A call that outlives the job lock is picked up by another node and sends a second mail or creates a second task | Unbounded lock wait; 60 s / 3 retries / 60 s defaults (610 s) | `TokenProviderTest` (lock wait and token retry bounds); README formula and worked numbers |
| Message hygiene: exception and incident messages carry operation, account, HTTP status, a short-identifier Graph code and the request-id, never Graph's free-text message, token descriptions, paths, file names, addresses or parameter values; tokens and secrets never logged | Incident messages are stored in the engine database and shown in Cockpit. Class "process values in incident messages", below the guard threshold of 7: class-level test, no mechanical guard | Pass Graph's error message through | `GraphMessagesTest` (class-level over the failure paths) |
| Empty 2xx bodies on create and upload fail with a `GraphException` naming the operation instead of producing null outputs | A null `itemId` or `webUrl` would flow into later tasks without any error | Return an empty result | `GraphEmptyBodyTest` |

## Files Changed

- Modified: `README.md`, `connectors/pom.xml`, `docs/backlog.md`.
- New: `connectors/msgraph/` (`target/` folders and verify logs must not be committed), `docs/review-findings/feature-connector-msgraph.md`, this file.

## Docs Updated

- Extension docs: `connectors/msgraph/README.md` (usage, errors and retries, configuration, refresh token lifetime, call duration and job lock time, development and design notes), `connectors/msgraph/example/README.md`.
- Catalog and backlog: `README.md`, `docs/backlog.md`.
- Review record: `docs/review-findings/feature-connector-msgraph.md`.
- No changelog (CHANGELOG_DIR not configured); no plan to archive.

## Session Stats

The transcript is shared by several extensions built in parallel, so these numbers cover all of them.

- Wall time: 1 h 15 min 13 s (transcript timestamps 17:51:04 to 19:06:17 UTC).
- Working time (gaps under 5 min summed): about 58 min.
- Turns: 81 user prompts, 179 distinct assistant messages.

## Token Usage

Whole session, summed over distinct assistant messages:

| Input | Output | Cache create | Cache read | Total |
|---|---|---|---|---|
| 472 | 141,699 | 530,249 | 63,238,149 | 63,910,569 |

## To Resume

1. `cd` into the worktree `operaton-extensions-worktrees/feature-connector-msgraph` (branch `feature/connector-msgraph`).
2. Make sure `target/` folders and `*.log` files are not staged.
3. Run the checkpoint commit and ship (PR to `develop`); the review findings file is present.
