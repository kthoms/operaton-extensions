## 2026-12-11 — fix/connector-registry-config-copy — connector registries validate and keep a copy of the caller's config

- Mode: mediated (the review ran inside a subagent, so peer messaging was not possible) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 4/4 (connector-engineer R1+R2, security-reviewer R1+R2, test-engineer + docs-writer hybrid R1+R2, zero-context R1)
- CRITICAL: 1 | WARNING: 9 | SUGGESTION: 6 | NOTE: 10 — Fixed: 14 | Deferred: 0 | Dismissed or no action: 2
- Per reviewer: connectors: 1 BLOCK / 3 RC; security: 1 BLOCK / 6 RC (after R2); test: 4 WARNING; zero-context: 2 RC / 4 SUGGEST / 6 NOTE
- Per source (actionable/total): fidelity (lead, inline, synthetic intent) 0/0; second-opinion-intent NOT_RUN (reason: not configured); external tools NOT_RUN (reason: none configured); connector-engineer 6/12; security-reviewer 6/11; test-engineer 4/6; zero-context 6/12; second-opinion-gate NOT_RUN (reason: not configured)
- Top patterns: the sweep missed sibling sites of the same class (sms, mongodb, ai-llm, a2a, mcp, vector-store, and the inbound A2A/MCP servers); public accessors handed out the validated snapshot, which can still be changed; the copy tests did not check that collections are fresh objects.

### Findings and resolution

1. CRITICAL (MAIN-CONFIRMED). The sms connector had the same defect and the sweep missed it. `SmsProviderRegistry` validated the caller's `SmsProviderConfig` and kept it in both `Entry` and the providers, which read it again on every call. A later setter call could switch off Vonage signature checks, or point the Twilio status callback at a plain-http host. Fixed: added `SmsProviderConfig.copy()` (20 fields); the registry now validates and keeps only the copy; `Entry.config()` returns a copy. Test: `SmsProviderConfigCopyTest`.
2. WARNING. Validate-then-copy ordering in `LlmService` (which also built the model from the original), `A2aService`, `McpService` and `VectorStoreService`. Fixed: copy first, validate the copy, build from the copy. Snapshot tests added in each module.
3. WARNING. `A2aServer` and `McpProcessServer` kept the bound Spring bean and read it on every request. Fixed: added deep `copy()` to `A2aServerConfig` and `McpServerConfig`; the servers now validate and keep the copy. Tests added.
4. WARNING. `MongoClientRegistry` validated the caller's properties, then read them again to build the client. Fixed: added `MongoConnectionProperties.copy()`; a null entry now fails with a named error.
5. WARNING. Public accessors returned the registry's mutable snapshot: `LambdaConnection.config()`, `AwsConnection.config()`, `AzureConnection.config()`, `GraphClient.config()`, `S3Store.config()`, `JdbcDataSourceRegistry.settings()`, `LdapConnectionRegistry.settings()` and `ConnectionHandle.settings()`. For jdbc this mattered: the registry re-reads `participateInEngineTransaction` on every `open()`. Fixed: each accessor now returns `copy()`.
6. WARNING. The public `ChatClient` and `JiraClient` constructors kept the caller's config. Fixed: both constructors now copy and validate the copy.
7. WARNING. The `CopySnapshotTest` family (gcp-pubsub, github, google-workspace, jira, odata, salesforce, servicenow) never asserted `isNotSameAs` for collections, used a non-exact field count, and its mutate tests changed only Strings. Fixed: the tests now assert `isNotSameAs` for collections, use exact field counts, and mutate the collections in place (scopes, allowedTables, OData headers, chat headers).
8. WARNING. The opensearch 512-byte id bound was tested only in a Docker IT, and the exact-512 boundary only for INDEX. Fixed: added `OpenSearchInputValidationTest.anIdLongerThan512BytesIsRejectedInEveryOperationAndExactly512IsNot`, which runs without Docker and covers INDEX, GET, UPDATE, DELETE and the bulk id field, multi-byte ids included.
9. SUGGESTION. `JdbcDataSourceProperties.setDriverProperties` stored the caller's map by reference. Fixed: the setter now copies it.
10. SUGGESTION. A Javadoc in `OpenSearchOperations` was detached from its method before this change. Fixed: moved it back onto `encode(String)`. Also, `text(in.get(ID))` was evaluated twice; fixed.
11. SUGGESTION (no action). The opensearch `copy()` branch for `uris == null` cannot be reached through the API, because `setUris(null)` throws. The defensive branch was kept.
12. NOTE (dismissed). The zero-context reviewer was concerned that the other modules' `copy()` throws an NPE on null collections. Every collection setter of the affected classes maps null to an empty collection, so a null collection cannot come from binding.
14. WARNING (second pass, MAIN-CONFIRMED). `A2aServerController` in the a2a starter kept the bound `Server` properties bean and read `maxRequestBytes` and `path` on every request, although the auto-configuration validated them only once. After a refresh, the request-body cap could be lifted, or overflow at `Integer.MAX_VALUE`. Fixed: the controller now reads both values once, into final fields. Test: `A2aServerControllerSnapshotTest`.
15. WARNING (second pass, MAIN-CONFIRMED). The public `SmsProviders.create` validated the caller's config and handed that same object to the provider. Fixed: it now copies first, which needed `SmsProviderConfig.copy()` to be public. Test: `SmsProviderConfigCopyTest.aProviderCreatedDirectlyKeepsACopyOfTheCallersConfig`.
13. NOTE. Not covered by this change: the contents of trust-store, key-store and credentials files are read from disk when the client is built (security NOTE 10).

### Root cause and prevention

- Root cause: the registries treated the caller's binding bean as an immutable value.
- Prevention: every registry now goes through `copy()`, then `validate()`, then uses only the snapshot. A reflective class-level test per config class, with an exact field count and identity checks on collections, catches a field added later without updating `copy()`.
- The repeat count is below the guard threshold of 7, so no scanning guard was added.
