# Contributing an extension

The authoritative specification is [extension-guidelines.md](extension-guidelines.md): every
requirement has an ID (`STRUCT-3`, `TEST-2`, ...) and the Definition of Done at its end is the
checklist for a finished extension. This page is the short path through it. A new extension starts
as an issue created with the form [`new-extension.yml`](../../.github/ISSUE_TEMPLATE/new-extension.yml)
(Issues, New issue, "Extension request"). Before opening the PR you review your branch with
[`/review-extension --branch`](../../.claude/skills/review-extension/SKILL.md) in a fresh session
(step 10), and a maintainer checks the PR with `/review-extension <PR>`; both report one result per
requirement ID.

1. **Check the catalog.** Look in [the catalog](../../README.md#extension-catalog) and the [backlog](../backlog.md), and
   open issues. Extend an existing extension rather than duplicating it. For a new one, open an
   issue first (or comment on the backlog entry) to agree on name and scope.
2. **Check the sources' licenses** if you intend to reuse or port anything
   ([licensing-and-attribution.md](licensing-and-attribution.md)).
3. **Create it:**
   ```bash
   tools/new-extension.sh <plugin|connector> <name>
   tools/new-extension.sh client <language>      # js | python | go | rust | dotnet | bash | php | ruby
   tools/new-extension.sh client <language>-rest # REST API client: java | js | python | rust | dotnet
   ```
   This creates `<kinds>/<name>/` (or `clients/<language>/`) from `tools/extension-template/` ([module-structure.md](module-structure.md)):
   for a plugin or connector the artifact with a plugin class `<Name>Plugin`, the Spring Boot starter
   `<name>-<kind>-spring-boot-starter` and the example.
4. **Fill the manifest** `extension.yml` ([schema](repository-design.md#the-manifest-extensionyml)):
   `title`, `shortDescription`, `since`, `compatibility` (start with the minors you can verify) and
   `operatonVersion` derived from it, `technologies` (a connector's adapted systems), `status` (with the `Incubating` tag while it is
   incubating), `coordinates` (Maven groupId and artifactIds, or the registry package name), `tags`
   and `authors`. Leave the coordinates' `version` out: the release adds it. `check-structure.sh`
   rejects an inconsistent manifest and any `TODO` left in it. Keep the POM `<name>` and
   `<description>` in line.
   **A port also adds `origin.yml`** (upstream repository, path, license, track, `ported` and
   `reviewed` refs; [schema](licensing-and-attribution.md#ports-and-direct-copies)), so the
   twice-monthly backport check can watch the upstream. Extensions written from scratch have none.
5. **Implement** following [coding.md](coding.md) (clients: [clients.md](clients.md)). Unimplemented parts fail loudly (Java: `UnsupportedOperationException("not implemented: …")`).
6. **Test**: unit and engine tests, Testcontainers for external systems. Make sure every declared
   minor passes ([compatibility.md](compatibility.md)). Format and verify with the extension's own tooling (Java: `./mvnw spotless:apply`,
   `./mvnw -B -pl <kinds>/<name> -amd verify`; clients: [clients.md](clients.md)).
7. **Document**: the README with all required sections ([documentation.md](documentation.md)), plus
   `docs/` where useful.
8. **Example**: a runnable `example/` with Testcontainers ITs ([examples.md](examples.md)).
9. **Catalog entry**: run `tools/generate-catalog.py` (the catalog tables of the [README](../../README.md#extension-catalog) are
   generated from `extension.yml`) and remove the backlog entry, if any.
10. **Review it yourself first** (`PR-7`): with Claude Code, start a new session in your worktree
    and run `/review-extension --branch --round 1`; fix and commit every finding, then run
    `/review-extension --branch --round 2` in another new session, and so on, until a round reports
    no blocking finding. Fix or justify (in the README's `## Development`) that round's non-blocking
    findings. After round 3 with a blocking finding still open, open the PR anyway and name it. A new
    session matters: a review in the session that wrote the code tends to confirm its own reasoning.
    Without Claude Code, walk every requirement ID of the guidelines and the Definition of Done
    yourself and list each ID that does not pass, with its reason, in the PR body; the maintainer's
    review is then your first round.
11. **Open the PR** against `main` from a `feature/<slug>` or `<issue>-<slug>` branch (`PR-1`). Title in Conventional Commit form,
    for example `feat(connector-kafka): add Kafka connector` or `feat(client-go): add extendLock`.
    Fill in every section of the PR template with evidence: the verified minors with their results,
    the commands you ran and their output, sources and licenses, best-guess decisions and the last
    review round's verdict line. Wait for the `build-result` check; answer each review comment with
    the commit that addresses it.

Releasing happens after merge, by maintainers ([versioning-and-release.md](versioning-and-release.md)).
