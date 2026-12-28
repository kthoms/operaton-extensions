---
name: scout-extensions
description: Identify and propose new Operaton extensions (plugins, connectors, clients) worth building next, from Camunda 7 community extensions, CIB seven, n8n integration categories, Operaton issues and user questions — with license check and a ranked proposal written to the catalog backlog. Use when asked "what should we build next", "is there an extension for X" (and there is none), or periodically to grow the catalog.
---

# scout-extensions

Goal over time: "Is there an extension for …?" is answered with yes.

## Steps

1. **Read the current state:** the catalog in `README.md` (built) and `docs/backlog.md` (ideas) and the open
   issues labelled `extension-proposal` (`gh issue list --label extension-proposal`).
2. **Collect signals** (read-only, parallel subagents where useful):
   - Operaton issues and discussions asking for integrations (`gh search issues --repo operaton/operaton <term>`).
   - camunda-community-hub and camunda org repositories for Camunda 7 (stars, last push, license).
   - cibseven/cibseven modules (`connect/`, `engine-plugins/`).
   - n8n integration categories and usage ranking (n8n.io/integrations) — ideas only, the
     Sustainable Use License forbids code reuse.
   - What Operaton core already ships (never duplicate it).
   - **Keep the CIB seven bridge's "all" true:** list the repositories of github.com/cibseven-community-hub
     (`gh repo list cibseven-community-hub --limit 200 --json name,isArchived,pushedAt`), find those with a Maven
     release (a `v*` release or tag, then the groupId on Maven Central under `org/cibseven/community/` or the
     repository's POM groupId), and compare their artifacts with `plugins/cibseven-bridge/verified-extensions.txt`
     (its `except` lines and the "Outside the claim" blocks of the README's Compatibility section count as covered). A
     released extension that is neither listed, excepted nor outside the claim is proposed as bridge work (extend
     `cibseven-bridge`'s verification, or an `except` line with a reason), never dropped. A newer released version of
     a listed artifact (Maven Central metadata of its groupId:artifactId) is proposed for re-verification.
   - **Keep the Camunda 7 bridge's list true:** list the repositories of github.com/camunda-community-hub
     (`gh repo list camunda-community-hub --limit 1000 --json name,isArchived,pushedAt`; the Hub holds several hundred
     repositories, so the limit must not cut the list) that have a Camunda 7 release in 2025 or later (a release dated
     2025-01-01 or later, read with `gh release list --repo camunda-community-hub/<repo>` or, for a repository without
     GitHub releases, the `lastUpdated` of the artifact's Maven Central `maven-metadata.xml`; the Maven artifact must
     target Camunda 7: groupIds
     `org.camunda.bpm.extension`, `org.camunda.community*` or `io.holunda.*`, read from the release's POM on Maven
     Central; Camunda 8 artifacts are outside the claim). Compare their released artifacts with
     `plugins/camunda-bridge/verified-extensions.txt` (its `except` lines and the "Outside the claim" blocks of the
     README's Compatibility section count as covered). A repository that is not covered is proposed as bridge work
     (extend `camunda-bridge`'s verification, or an `except` line with a reason), never dropped; the claim stays
     "Verified with the listed Camunda 7 Community Hub extensions", never "all". A newer released version of a listed
     artifact (Maven Central metadata of its groupId:artifactId) is proposed for re-verification.
   - **Keep the Fluxnova bridge's list true:** Fluxnova has no separate community-hub registry: its test-library
     ecosystem is the `finos/fluxnova-plugins` and `finos/fluxnova-bpm-platform` repositories themselves
     (`gh release list --repo finos/fluxnova-plugins` and `--repo finos/fluxnova-bpm-platform`, or the Maven Central
     `maven-metadata.xml` of `org/finos/fluxnova/bpm/test` and `org/finos/fluxnova/plugins` for the test-library
     artifacts: `fluxnova-bpm-testing*`, `fluxnova-dmn-junit5`, `fluxnova-backward-compatibility-plugin`, the
     `fluxnova-engine-plugin-connect`/`-spin` wiring plugins — never the mirrored platform's own generator inputs,
     `fluxnova-engine`/`fluxnova-bpm-junit5`/`fluxnova-bpm-assert` and the model/commons/connect/spin standalone
     libraries). Compare their released artifacts and versions with
     `plugins/fluxnova-bridge/verified-extensions.txt` (its `except` lines, including a version-pinned one such as
     `fluxnova-bpm-testing:1.0.1`, and the README Compatibility section's outside-the-claim block count as covered).
     A released test-library artifact that is neither listed, excepted nor outside the claim is proposed as bridge
     work (extend `fluxnova-bridge`'s verification, or an `except` line with a falsifying test proving the reason,
     per Review Focus #5 of `docs/superpowers/plans/2026-12-24-fluxnova-bridge.md`), never dropped; the claim stays
     "Verified with the listed FINOS Fluxnova extensions", never "all". A newer released version of a listed artifact
     (Maven Central metadata of its groupId:artifactId) is proposed for re-verification.
3. **Judge each candidate:** demand, fit for a BPMN engine (server-side, transactional or
   async), self-contained (one module, few dependencies), testable (embedded engine,
   Testcontainers), example feasible, license (port vs. fresh).
4. **Propose:** a ranked list of the top candidates with one line each (what, why now, source
   and license, port or fresh, test approach). Add them to the backlog table in
   `docs/backlog.md` in a PR to main. When the user asked for autonomy, continue with the
   `new-extension` skill for the top candidates; otherwise open one issue per candidate
   (label `extension-proposal`) after the user approves.
