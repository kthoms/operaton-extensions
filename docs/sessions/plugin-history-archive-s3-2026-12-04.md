# Session: History Archive S3 plugin (plugins/history-archive-s3) — 2026-12-04

Branch: `feature/plugin-history-archive-s3`. Sibling session files: `connector-mqtt-2026-12-04.md` and the other extension sessions of the same day (same layout).

## Session Overview

Built the new `history-archive-s3` plugin end to end: scaffold from the template, implementation, tests against every declared Operaton minor, documentation, example, catalog entry, and a mediated code review with two rounds and three second passes. The plugin was built in parallel with other extensions in the same session. Nothing is committed yet: the work sits uncommitted in the worktree, pending the checkpoint commit.

## Completed Work

- Plugin `history-archive-s3` (kind plugin, Maven): archives the history of finished process instances as one JSON(.gz) document per instance on S3-compatible storage (AWS S3, MinIO, Ceph, LocalStack) through an engine batch, driven by a scheduled sweep or on demand (`archive`, `archiveNow`), and reads the documents back without the engine database (`isArchived`, `read`, `readJson`). Reports history cleanup that may have run before the archive as incidents.
  - Modules: `history-archive-s3-plugin`, `history-archive-s3-plugin-spring-boot-starter`, `example` (an insurer's claim settlement on Spring Boot with LocalStack), parent `pom.xml`, `extension.yml`, README.
- Review (review-code, mediated, round 1, round 2 and three second passes; reviewers plugin-engineer, test-engineer with release-engineer, docs-writer, zero-context): 5 BLOCK, all fixed, followed by the REQUEST_CHANGES. Details: `docs/review-findings/feature-plugin-history-archive-s3.md`.
- Verification of the final tree: 69 unit + 22 IT + 7 starter tests on 2.0.0, 2.1.6 and 2.2.2.
- Catalog: `README.md`, `plugins/pom.xml` (module added), `docs/backlog.md` updated.

## Pending Tasks

- **Documented remaining gap, mitigated by the WARN:** history cleanup can still remove an instance before any sweep sees it when its time to live is shorter than the cadence, with the removal-time strategy `start`, or with a custom removal-time provider. The plugin logs a WARN for every deployed definition with a time to live shorter than twice `sweep-interval + sweep-min-age` (at engine start and on the first sweep after a deployment) and raises a `history-archive-s3-cleanup` incident when the sweep finds instances that were due already; it cannot prevent the loss without a patch of the engine (README, "Sweep and history cleanup" and "Not covered").
- Checkpoint commit, push, PR to `develop` and ship (review and docs steps are done; commit not made).
- Not done, stated in the README: multipart upload of very large documents, server-side encryption settings, object lock and versioning settings, a bulk restore into an engine, CMMN and standalone-task history, task attachments.
- Release is the user's decision (never from this flow).

## Key Decisions

| What | Why | Alternatives rejected | How validated |
|---|---|---|---|
| The archive is a custom engine batch (type `history-archive-s3`) on the engine's internal `BatchJobHandler` and `JobHandler` SPI, as the repository's `custom-batch` plugin does | Durable work with seed, execution and monitor jobs, retries, incidents, Cockpit visibility and batch history for free; the SPI is not public API, so the README states that a later engine may change it | A timer job per instance | `JobExecutorIT` (job-executor-driven sweep, batch, retry, incident, operator retry) and the engine tests on 2.0.0, 2.1.6 and 2.2.2, which exercise the registration on every supported minor |
| One JSON(.gz) document per instance under the key `<prefix><processInstanceId>.json.gz` (or `.json`), written field by field with Jackson's streaming API; SHA-256 of the stored bytes in the object metadata, verified on every read | Reading needs nothing from the engine and the idempotence check is one HEAD request; an explicit layout (not a dump of engine classes) means an engine upgrade cannot change the archive silently; `schemaVersion` is raised when a field is removed or changes meaning | A dump of engine entities; one object per engine batch | `HistoryArchiveIT` (every part and variable type, read-back after the instance was deleted, tampered object refused), `DocumentWriterPagingTest` (variables at 499, 500, 501, 1000, 1001 each appear exactly once), `ArchiveKeysTest` |
| Idempotent: an existing object under the key counts as archived and is skipped (not read, its checksum is verified when read), unless `overwrite` is on | Retries, overlapping batches, the edge overlap of sweep windows and a repeated sweep are harmless | Always rewrite; read and compare before skipping | `HistoryArchiveIT` (idempotence and `overwriteReplacesTheDocument`) |
| Sweep timer job with an end-time cursor (engine property `history-archive-s3.sweep.cursor`, moved in the transaction that creates the batch) plus a removal-time "urgent lane" taken beyond a full window (removal time before `now + 2 × sweep-interval + sweep-min-age`, most urgent first, bounded by counts) through native queries (`createNativeHistoricProcessInstanceQuery`, table from `ManagementService.getTableName`, no `ORDER BY`) | `HistoricProcessInstanceQuery` cannot filter on the removal time; the engine's cleanup deletes by `REMOVAL_TIME_ <= now` in no order, and a child's removal time is written only when its root ends, so rows can arrive below any removal-time cursor; keeping the end-time cursor and adding the lane is the sound combination (second pass, round 2) | A removal-time cursor alone; a global smallest-time-to-live horizon against the cursor (review BLOCK 3: it halted archiving for a backlog next to a `P1D` definition and for any `P0D` definition) | `SweepTest`, `SweepSafetyTest` (backlog with a long time to live next to instances cleaned soon, `P0D`, a call-activity child removed on its root's time to live, a shared definition under a tenant filter), `ScheduleTest` (self-rescheduling chain, two nodes starting at once, a failing run rolling back its next timer) on 2.0.0, 2.1.6 and 2.2.2 |
| Cleanup gaps and due instances are reported as custom incidents of type `history-archive-s3-cleanup` (configuration `sweep-gap` or `removal-due:<processDefinitionId>`), one per condition while open, and the sweep goes on; `acceptCleanupGap()` resolves them. The incidents carry no execution, no job and no process definition | A report must not stop the sweep (stopping would only let cleanup remove more); `ACT_RU_INCIDENT` has the foreign key `ACT_FK_INC_PROCDEF`, and the engine removes runtime incidents only through their execution or job, so an incident that referenced a definition would block deleting its deployment (review BLOCK 5); the definition is named in the configuration and the message instead | Pausing the sweep on a gap; a definition reference on the incident | `SweepSafetyTest` (history cleanup getting ahead of the sweep and the incidents it raises without stopping), `JobExecutorIT` (incident); the FK and the engine's incident handling were read in the 2.2.2 sources and the incident APIs checked with `javap` on 2.0.0, 2.1.6 and 2.2.2 (plugin-engineer second pass, round 2) |
| The history is read with the engine's authorization and tenant checks off (`HistoryReads.unrestricted`), behind a `CREATE` on `BATCH` permission check on `archive`, `sweep` and `archiveNow` (or `operaton-admin`); `resetSweepCursor` and `acceptCleanupGap` need `operaton-admin`; the read methods touch only S3 and check nothing (the README tells the application to authorize them) | Review BLOCK 1: a sweep by a user who may only create batches saw no instances and moved the cursor past them for good, silently; selection and documents must not depend on the caller | Reads with the caller's authorizations; checks on the read methods | `SweepSafetyTest` (a sweep by a user with only `CREATE` on `BATCH` and no tenants), `HistoryArchiveIT` (`archiveNowByAUserWhoMayOnly…`, document complete when a non-admin archives); reproduced on a real embedded engine by the test-engineer before the fix |
| The cleanup strategy `endTimeBased` is refused for the sweep: an engine with `sweep-interval` does not start and `sweep()` fails with the reason; `archive(ArchiveRequest)` and `archiveNow` work | With that strategy the rows carry no removal time, so the urgent lane and the gap reports would be blind (plugin-engineer, second pass, round 2) | Run the sweep blind and report nothing | `SweepSafetyTest` (`theEndTimeBasedCleanupStra…`) |
| Short-TTL warnings: every deployed definition with a history time to live (`P0D` included) shorter than twice `sweep-interval + sweep-min-age` is logged at WARN once per definition and node, at engine start and by the first sweep after a deployment (the definitions are listed only when the number or the latest deployment changed); the horizon is computed over all deployed definitions, never filtered by key or tenant | These instances can be cleaned before any sweep sees them, usually without a trace, so the WARN is the documented mitigation of the remaining gap; the removal time of a tree comes from the root's definition, so a key or tenant filter would hide the root (review BLOCK 4) | A start check only (misses later deployments); a horizon limited to the swept definitions; a `P0D` exclusion without a WARN | `SweepSafetyTest` (`aShortTimeToLiveIsWarnedAb…`, `aChildCarriesTheRemovalTim…`, `anOnTimeSweepTakesTheChild…`, `aTenantFilterTakesTheInsta…`, `aLongCadenceForTheTimeToLi…`) |
| Setters take strings, numbers and booleans only (lists comma-separated), one setter per name; the starter maps its typed properties to them and calls a setter only when the property is set | `bpm-platform.xml` can pass only what the engine's `PropertyHelper` converts (int, long, float, boolean, else String); a typed setter was silently unreachable there, and a second overload of one name risks the reflective setter lookup picking the wrong one | Typed setters (`Collection<ArchivePart>`, `Compression`, `Boolean`) | `HistoryArchiveS3PluginConfigurationTest` (every property set the way `bpm-platform.xml` does), `HistoryArchiveS3AutoConfigurationTest` |
| A missing bucket is a failure on every path (write, read, start), never "not archived"; `ArchiveNotFoundException` means the bucket exists and holds no archive of the instance | A 404 from a missing bucket on read reported "no archive" for an instance that may be archived (zero-context finding 3, confirmed by the plugin-engineer) | Map every S3 404 to not found | `HistoryArchiveIT` (`aMissingBucketIsAFailureO…` on write and on read, `anUnreachableBucketFailsT…`, `theEngineDoesNotStartWhen…`) |

## Files Changed

- Modified: `README.md`, `plugins/pom.xml`, `docs/backlog.md`.
- New: `plugins/history-archive-s3/` (`target/` folders and verify logs must not be committed), `docs/review-findings/feature-plugin-history-archive-s3.md`, this file.

## Docs Updated

- Extension docs: `plugins/history-archive-s3/README.md` (when to use, installation including `bpm-platform.xml`, usage, authorization, sweep semantics, sweep and history cleanup, configuration, compatibility, development and design notes), `plugins/history-archive-s3/example/README.md`.
- Catalog and backlog: `README.md`, `docs/backlog.md`.
- Review record: `docs/review-findings/feature-plugin-history-archive-s3.md`.
- No changelog (CHANGELOG_DIR not configured); no plan to archive.

## Session Stats

The transcript is shared by several extensions built in parallel, so these numbers cover all of them.

- Wall time: 3 h 40 min 6 s (transcript timestamps 17:51:04 to 21:31:10 UTC).
- Working time (gaps under 5 min summed): about 76 min.
- Turns: 123 user prompts, 243 distinct assistant messages.

## Token Usage

Whole session, summed over distinct assistant messages:

| Input | Output | Cache create | Cache read | Total |
|---|---|---|---|---|
| 648 | 191,766 | 1,293,861 | 104,956,895 | 106,443,170 |

## To Resume

1. `cd` into the worktree `operaton-extensions-worktrees/feature-plugin-history-archive-s3` (branch `feature/plugin-history-archive-s3`).
2. Make sure `target/` folders and `*.log` files are not staged.
3. Run the checkpoint commit and ship (PR to `develop`); the review findings file is present.
