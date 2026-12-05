# Session: Vector Store connector (connectors/vector-store) — 2026-12-04

Branch: `feature/connector-vector-store`. Sibling session files: the other extension sessions of the same day (same layout).

## Session Overview

Built the new `vector-store` connector end to end: scaffold from the template, implementation, tests against every declared Operaton minor, documentation, example, catalog entry, and a mediated code review with two rounds and a second pass. The connector was built in parallel with other extensions in the same session. Nothing is committed yet: the work sits uncommitted in the worktree, pending the checkpoint commit.

## Completed Work

- Connector `vector-store` (kind connector, Maven): ingests documents into a vector store and retrieves the closest chunks from BPMN service tasks (chunking, embedding, similarity search with metadata filter, delete by document), as three Connect connectors (`vector-store-ingest`, `vector-store-search`, `vector-store-delete`) and their JavaDelegate counterparts. Stores: pgvector and in-memory. Embedding models: OpenAI and OpenAI-compatible servers, and Azure OpenAI.
  - Modules: `vector-store-connector`, `vector-store-connector-spring-boot-starter`, `example` (a support desk with pgvector and Ollama embeddings), parent `pom.xml`, `extension.yml`, README.
- Review (review-code, mediated, round 1, round 2 and a second pass; reviewers connector-engineer with license-reviewer, security-reviewer with release-engineer, test-engineer with docs-writer, zero-context): no BLOCK; REQUEST_CHANGES fixed (duplicate chunks across engines, chunk split before the limit check, untested Azure path, filter semantics per store, prompt-injection note); second pass clean. Details: `docs/review-findings/feature-connector-vector-store.md`.
- Verification of the final tree: 125 connector + 6 starter tests on 2.0.0, 2.1.6 and 2.2.2; 6 example ITs on 2.2.2.
- Catalog: `README.md`, `connectors/pom.xml` (module added), `docs/backlog.md`.

## Pending Tasks

- Checkpoint commit, push, PR to `develop` and ship (review and docs steps are done; commit not made).
- Limits stated in the README and not worked around: two different texts ingested for one `documentId` at the same moment on different engines can interleave their chunks (engines share no lock; give concurrent writers the same text or serialize them in the process); a crash between the write and the tail removal leaves the surplus chunks until the next ingest; search results are not isolated from concurrent ingests; the early chunk-limit estimate is conservative with a large overlap; plain text only (no PDF or Office extraction), no hybrid search, re-ranking or other vector databases, no connection pool for pgvector.
- The pgvector `ssl-mode` default is the driver's `prefer` (no certificate verification); the README tells to set `verify-full` with `ssl-root-cert` for a remote database. The review's SUGGEST items (refuse `http://` with an API key to a non-loopback host, in this connector and `ai-llm` together; a safer `ssl-mode` default) are the user's decision.
- The stack trace of a failed job chains the cause, which can carry a provider's error body (README, "Errors").
- Release is the user's decision (never from this flow).

## Key Decisions

| What | Why | Alternatives rejected | How validated |
|---|---|---|---|
| Built on LangChain4j (Apache-2.0, 1.24): the OpenAI-compatible `EmbeddingModel`, the recursive document splitter, `PgVectorEmbeddingStore` and `InMemoryEmbeddingStore`; consistent with `connectors/ai-llm`. LangChain4j's other stores are not exposed | Same library as the sibling connector, no own chunker, embedder or SQL; the connector keeps to chunk, embed, store, search, delete | Own HTTP client and own SQL; a deterministic in-process model (an ONNX model would add about 100 MB of native libraries) | README "Development" (design notes); `ServiceContractTest` runs the same contract on both stores; `PgVectorServiceTest` against `pgvector/pgvector:pg17` (Testcontainers); a real local HTTP embedding server with a deterministic word-hash model |
| Two stores, chosen per task by name: pgvector (PostgreSQL) and an in-memory store; a store is bound to one embedding model in its configuration | Ingest and search must use the same model or vectors are not comparable; in-memory serves development and tests (lost on stop, per engine) | A model chosen per task; further vector databases (stated as not done) | `ServiceContractTest` and `PgVectorServiceTest` (`servicesThatShareATableAndIngestTheSameDocumentsConcurrentlyLeaveOneCopy`), `InMemoryServiceTest`, `PluginTest` |
| Embeddings: OpenAI and every OpenAI-compatible server (Ollama, vLLM, LM Studio), and Azure OpenAI (key sent as `api-key` header, never `Authorization`; base URL and key required) | Local servers need no key; Azure differs in endpoint and header. Review REQUEST_CHANGES: the Azure path was never exercised against a server | Only OpenAI; trusting the validation tests alone | `EmbeddingAuthHeaderTest` (`azureOpenAiSendsTheApiKeyHeaderAndNoAuthorization`), `ConfigTest` (`azureNeedsAKeyButOpenAiCompatibleEndpointsDoNot`) |
| The idea comes from CIB seven's `KnowledgeIngestor` (`connect/ai-agent`, Apache-2.0); the extension is a reimplementation on Operaton's connector shape, no code ported, so no NOTICE entry | The original ingests into pgvector with a fixed local embedding model; the connector shape, configuration and operations here are different | Porting its files (would need NOTICE and file headers) | README "Development" (Source); license-reviewer lens of the review found no copied file |
| Idempotency across engines: a chunk id is a name-based UUID of the store's place (database and table, or the store name), the `documentId` and the chunk index; chunks are written with an upsert (pgvector `ON CONFLICT DO UPDATE`); with `replace` true the chunks beyond the new count are removed after the write (tail removal); nothing is deleted before the write. Different texts for one document written at once on different engines can still interleave (stated) | Review REQUEST_CHANGES (reproduced: 185 rows instead of 128): random chunk ids plus remove-then-add under a JVM-local lock left two copies when engines share a table, and `replace=false` retries added copies. Deterministic ids are a runtime chokepoint, not a guard; a search never sees the document missing | A JVM-local lock only; delete-then-insert; a database-wide advisory lock | `ServiceContractTest` (`chunkIdsAreStableAcrossIngests`, `replaceFalseRetryDoesNotAddCopiesAndKeepsChunksBeyondTheNewText`, `replaceTrueRemovesOnlyTheChunksBeyondTheNewCountAndOverwritesTheRest`, `shrinkingFromTenOrMoreChunksToFewKeepsExactlyTheNewChunks`, `concurrentIngestsOfOneDocumentLeaveExactlyOneCopy`), `PgVectorServiceTest` (`servicesThatShareATableAndIngestTheSameDocumentsConcurrentlyLeaveOneCopy`) |
| Early chunk-limit estimate and minimum chunk size: before the text is split, `ceil(length / (chunkSize - chunkOverlap))` must not exceed `max-chunks-per-document`; then the real chunks are counted. `chunkSize` is 50 to 20000 and `chunkOverlap` below `chunkSize`; larger input fails the task, never truncated | Review REQUEST_CHANGES: the text was split before the limit was checked, so a tiny chunk size on a huge text allocated every chunk first (memory). The estimate is conservative with a large overlap, which the README states | Checking only after the split; truncating | `ServiceContractTest` (`theChunkLimitIsCheckedBeforeSplittingFromLengthOverSizeMinusOverlap`, `aHugeTextWithATinyChunkSizeFailsBeforeSplitting`, `chunkSizeAndOverlapAreValidated`, `aTextThatFitsOneChunkIsOneChunkAndOneCharacterMoreIsTwo`), `VectorStoreEngineTest` (`anIncidentMessageNamesTheLimitAndNeverTheDocumentText`) |
| Metadata and filters are compared as strings in both stores (a number is stored as its decimal text; `2`, `2L` and `"2"` match `2`, `2.0` does not); only `chunkIndex` and `chunkCount` are compared as integers | Review REQUEST_CHANGES: LangChain4j's in-memory store raised a type mismatch for a filter of another type, pgvector did not, so the same filter behaved differently per store | Typed comparison per store | `ServiceContractTest` (`filtersCompareMetadataAsStringsInEveryStore`, `filtersMatchEqualityListsAndCombinations`), `PgVectorServiceTest` (`aNumericFilterOverAKeyThatAlsoHoldsTextComparesAsText`) |
| Score is the cosine similarity mapped from -1..1 to 0..1, `(cosine + 1) / 2`, and `minScore` uses the same scale: an identical text scores 1, an orthogonal one 0.5 | Review (zero-context) found the documented scale pinned by no test for an unrelated text | Passing the store's score through | `ServiceContractTest` (`anIdenticalTextScoresOne`, `anOrthogonalVectorScoresHalf`, `minScoreKeepsOnlyCloseChunksAndAnEmptyResultIsNotAnError`), `OperationInputsTest` (`minScoreBoundariesAndNonFiniteValues`) |
| Table-creation race: several engines opening the same pgvector table at once can fail for the loser of `CREATE ... IF NOT EXISTS` (a unique violation in PostgreSQL), so the opening is retried once after such a violation | A clustered job executor starts several engines against one fresh database | Failing the first task; an own lock | `PgVectorServiceTest` (`servicesThatOpenAFreshDatabaseConcurrentlyAllCreateTheTableOnce`) |
| TLS for both outbound paths: the embedding endpoint (`tls.ca-certificate` or `tls.trust-store`, client certificate for mutual TLS; server certificate and host name always verified) and the pgvector connection (`ssl-mode` up to `verify-full`, `ssl-root-cert`, client certificate and key); invalid TLS material fails the engine start | The two calls carry document text and credentials; the pgvector driver does not use the JVM trust store. The `prefer` driver default does not verify the server, so the README says to set `verify-full` for a remote database | Only the JVM default trust; defaulting `ssl-mode` (left as the user's decision) | `EmbeddingTlsTest`, `PgVectorTlsTest` (`verifyFullWithTheConfiguredCaConnectsOverTls`, `aPlaintextConnectionIsRefusedByATlsOnlyServer`, `aClientCertificateIsPresentedForMutualTls`, `withoutAClientCertificateAMutualTlsServerRefuses`), `ConfigTest` (`anInvalidTlsFileFailsAtStartNotAtTheFirstCall`) |
| Security note on indirect prompt injection: ingested text is untrusted input to a language model; the README "Security" section says to ingest only trusted documents, minimize the model's tools and reachable variables, treat the output as untrusted and delimit the retrieved text in the prompt. The connector cannot detect such text | Review REQUEST_CHANGES (security-reviewer): the README recommended handing matches to the AI LLM connector without a word on it | Detecting or sanitizing instruction-like text | README "Security" and "When to use"; documentation only, no test applies |
| Message hygiene: errors name the operation, store, model and input, never the text, query, id, metadata or a provider's error body; credentials are configuration only and refused as process data (any input name containing `apikey`, `password` or `secret`); LangChain4j request and response logging stays off | Incident messages are stored in the engine database and shown in Cockpit; the cause chain (and its text in a stack trace) is stated in the README | Passing provider messages into incidents | `MessageHygieneTest` (`noInputValueReachesAnExceptionMessageInMemory`, `noInputValueReachesAnExceptionMessageWithPgvector`), `OperationInputsTest` (credential-lookalike names), `VectorStoreEngineTest` (`anIncidentMessageNamesTheLimitAndNeverTheDocumentText`) |
| Example loader is opt-in: `KnowledgeBaseLoader` imports the help articles at startup only with `example.knowledge-base.load-on-startup=true` (default `false`) | Review (zero-context): a loader that ran on every start raced on the same articles when several nodes started together | Importing on every start | `SupportTicketIT` (`importingAgainReplacesTheArticlesInsteadOfDuplicatingThem`), `example/src/main/resources/application.yaml` |

## Files Changed

- Modified: `README.md`, `connectors/pom.xml`, `docs/backlog.md`.
- New: `connectors/vector-store/` (`target/` folders and verify logs must not be committed), `docs/review-findings/feature-connector-vector-store.md`, this file.

## Docs Updated

- Extension docs: `connectors/vector-store/README.md` (when to use and when not, installation for Spring Boot, a plain engine and a shared engine, usage of ingest, search, delete and delegates, errors, configuration, security, compatibility, example, development and design notes), `connectors/vector-store/example/README.md`.
- Catalog and backlog: `README.md`, `docs/backlog.md`.
- Review record: `docs/review-findings/feature-connector-vector-store.md`.
- No changelog (CHANGELOG_DIR not configured); no plan to archive. No NOTICE entry: nothing is ported.

## Session Stats

The transcript is shared by several extensions built in parallel, so these numbers cover all of them.

- Wall time: 4 h 10 min 29 s (transcript timestamps 17:51:04 to 22:01:34 UTC).
- Working time (gaps under 5 min summed): about 133 min.
- Turns: 149 user prompts, 290 distinct assistant messages.

## Token Usage

Whole session, summed over distinct assistant messages:

| Input | Output | Cache create | Cache read | Total |
|---|---|---|---|---|
| 784 | 220,333 | 1,391,740 | 143,755,757 | 145,368,614 |

## To Resume

1. `cd` into the worktree `operaton-extensions-worktrees/feature-connector-vector-store` (branch `feature/connector-vector-store`).
2. Make sure `target/` folders and `*.log` files are not staged.
3. Run the checkpoint commit and ship (PR to `develop`); the review findings file is present.
