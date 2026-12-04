# Maven Central coordinates and Java packages Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Move every groupId and Java base package of the extensions under `io.github.kthoms.operaton`, so the extensions can be published to Maven Central.

**Architecture:** Enforcement first (structure check, scaffolder, conventions), then one scripted, reviewable rewrite of the whole tree with regex rules that only touch this repository's own names, then a full build against every declared Operaton minor. The rewrite script lives in the scratchpad, not in the repository.

**Tech Stack:** Maven (`./mvnw`, Spotless with `importOrder`), bash and python3 in `.github/scripts`, Java 21.

**Spec:** `docs/superpowers/specs/2026-12-04-maven-central-coordinates-design.md`

## Preconditions (the user's, not in the repository)

- The namespace `io.github.kthoms` is verified in the Central Portal and a publishing user token exists (the user stated it is verified; releases fail after the tag is created otherwise). Releasing stays the user's.

## Global Constraints

- The new prefix is exactly `io.github.kthoms.operaton`.
- Extension groupId: `io.github.kthoms.operaton.<kind>.<name>` (dashes kept, e.g. `io.github.kthoms.operaton.plugin.history-kafka`).
- Parent, root aggregator: `io.github.kthoms.operaton.extensions`; compatibility pins: `io.github.kthoms.operaton.extensions.compatibility`.
- Java base package: `io.github.kthoms.operaton.<kind>.<name without dashes>` (the groupId with dashes removed), source path `io/github/kthoms/operaton/<kind>/<name without dashes>/`.
- artifactIds, module folders, tags, versions, `extension.yml` content: unchanged.
- Never rewrite `org.operaton.bpm`, `org.operaton.spin`, `org.operaton.connect` (the engine's namespaces), including the SPI service file name `org.operaton.connect.spi.ConnectorProvider`.
- The property prefix `operaton.extensions.<kind>.<name>.` stays unchanged.
- Work in a new worktree off `develop` (create-only exception in CLAUDE.md); never in the primary copy. A feature PR does not change a published version number.
- Do not change `docs/superpowers/**` (the spec and this plan keep the old strings on purpose) or `.claude/**`.

## Review Focus

- The release groupId is built from the kind in a script (`jreleaser-config.sh:31`), not written as a literal: a regex rewrite misses it and releases would publish to the old namespace. Test: Task 1 renders the config for a connector and a plugin and asserts the new groupId.

- A class named in `AutoConfiguration.imports` or a `ConnectorProvider` service file that no longer exists: Spring Boot or the engine's connector SPI then ignores or rejects it at startup, with no compile error. Test: every class named in these files resolves to a source file.
- A `logback` logger name or `@ComponentScan`/`scanBasePackages` string left at the old package: logging or scanning silently stops matching.
- BPMN `operaton:class` and `operaton.cfg.xml` class names left at the old package: the process fails at runtime, not at build time.
- The blind-replace trap: `org.operaton.connect` (engine) matches a loose `org.operaton.connector` pattern; the rewrite must leave every engine-namespace occurrence unchanged. Test: the engine-namespace count is identical before and after.
- Resources loaded relative to the class package (webhook `*.sql`, process-test-coverage `report.html`) left under the old path: the failure shows only at runtime. Test: the find above covers `resources`, and the webhook and process-test-coverage module tests run in Task 3.
- A stale `target/` directory or an old empty `org/` source folder left behind masks a missing move. Test: no `org/operaton/extensions` directory remains under any `src`.

---

### Task 0: Worktree

- [ ] **Step 1: Create the worktree with the worktree skill**

From the primary copy, run the `worktree` skill for a new branch `feature/maven-central-coordinates` from the tip of `develop` on the remote, in a new sibling folder under `operaton-extensions-worktrees/`; wait for `POST_CREATE_CMD` only if the skill reports one. Copy the spec and this plan (untracked in the primary copy) into the worktree's `docs/superpowers/`.
Expected: `git -C <worktree> status -sb` shows the new branch on the `develop` commit; the skill's report names branch, folder and commit (say them in the next message).

### Task 1: Enforcement, scaffolder and conventions

**Files:**
- Modify: `.github/scripts/check-structure.sh` (header comment lines 18 and 20, groupId check around line 138, package check lines 148-152)
- Modify: `.github/scripts/jreleaser-config.sh` (comment line 12 and `GROUP_ID="org.operaton.$KIND.${EXT#*/}"` at line 31: the release groupId is built from the kind, so Task 2's regex cannot match it)
- Modify: `tools/extension-template/java/**` (template poms, `README.md` line 15, and the `__KIND__/__PKG__` Java directories (example and artifact module, main and test), see Interfaces)
- Modify: `tools/new-extension.sh` only if the path substitution (line 78) cannot produce the new template path
- Modify: `docs/conventions/module-structure.md` (table lines 14-20), `docs/conventions/examples.md:30`, `docs/conventions/documentation.md:50`, `docs/conventions/repository-design.md` (any coordinate or package mention)
- Modify: `CLAUDE.md` (Project Rules: "Maven coordinates" bullet) with Edit, never Write
- Test: `.github/scripts/check-structure.sh` run against a freshly scaffolded extension; `.github/scripts/jreleaser-config.sh` rendered for one extension

**Interfaces:**
- Consumes: nothing.
- Produces: `jreleaser-config.sh` renders `groupId: io.github.kthoms.operaton.$KIND.<name>` into the JReleaser config (the groupId JReleaser publishes under). `check-structure.sh <ext>` accepts exactly `groupId == io.github.kthoms.operaton.$KIND.$NAME` and the directory `src/main/java/io/github/kthoms/operaton/$KIND/$(echo $NAME | tr -d -)`; error messages name the new values. The template's Java tree is `io/github/kthoms/operaton/__KIND__/__PKG__/**`, its groupId `io.github.kthoms.operaton.__KIND__.__NAME__`, its parent groupId `io.github.kthoms.operaton.extensions`, its package declarations `io.github.kthoms.operaton.__KIND__.__PKG__`. Task 2 relies on these exact strings.

- [ ] **Step 1: Baseline: scaffold a probe and render the release config with the old rules**

Make a scratch copy: `rsync -a --exclude .git --exclude target --exclude node_modules <worktree>/ <scratchpad>/probe-repo/` (repeat the rsync before every step below that says "scratch copy", so edits are picked up). In the scratch copy, run `tools/new-extension.sh` (read its usage first) for a `connector` named `probe-check`, then `.github/scripts/check-structure.sh connectors/probe-check` and `.github/scripts/jreleaser-config.sh .github/jreleaser/jreleaser.yml connectors/kafka <scratchpad>/jr-old.yml`.
Expected: check exits 0 on the probe; `grep groupId <scratchpad>/jr-old.yml` shows `org.operaton.connector.kafka`.

- [ ] **Step 2: Edit `check-structure.sh` to the new groupId and package rule**

Change the expected groupId, the `pkg` path and both messages, and the comment on line 20, per the Interfaces block. Keep the dash-stripping `tr -d -`. In `jreleaser-config.sh` change the `GROUP_ID` assignment and its comment.

- [ ] **Step 3: Run the check against the old template output to verify it now fails**

Run the same probe check, and the same `jreleaser-config.sh` render.
Expected: check FAILS with `groupId ... expected 'io.github.kthoms.operaton.connector.probe-check'` and the missing package path; the render still says `org.operaton...` until Step 2's script edit is rendered again in Step 5.

- [ ] **Step 4: Update the template files and the conventions**

Rename the template Java directories `org/operaton/extensions/__KIND__/__PKG__` to `io/github/kthoms/operaton/__KIND__/__PKG__` with `git mv`, and rewrite groupIds and `package`/`import` lines in the template per Interfaces. Update the four convention docs listed under Files and the CLAUDE.md bullet: the groupId row, the package rows and their example (`io.github.kthoms.operaton.plugin.historycleanupmetrics`), the Java-packages sentence. The property-prefix row stays.

- [ ] **Step 5: Scaffold the probe again from the new template and run the check**

Expected: `check-structure.sh` exit 0 on the probe (the compile of the probe waits for Task 3 Step 2b, after the parent groupId is rewritten); a fresh `jreleaser-config.sh` render for `connectors/kafka` and for `plugins/history-kafka` contains `groupId: io.github.kthoms.operaton.connector.kafka` and `groupId: io.github.kthoms.operaton.plugin.history-kafka`, and no `org.operaton`.

- [ ] **Step 6: Commit**

```bash
git add .github/scripts/check-structure.sh .github/scripts/jreleaser-config.sh tools docs/conventions CLAUDE.md
git commit -m "build: expect io.github.kthoms.operaton coordinates and packages in the structure check and template"
```

### Task 2: Scripted rewrite of the tree

**Files:**
- Create (not committed): `<scratchpad>/rewrite-coordinates.sh`
- Modify: all tracked text files that contain `org.operaton.extensions`, `org/operaton/extensions`, or `org.operaton.(connector|plugin).`; move the 124 `org/operaton/extensions/<kind>` source directories (including the `example` modules) and the 3 resource directories under `src/main/resources/org/operaton/extensions/<kind>` (webhook idempotency `.sql` files, process-test-coverage `report/report.html`; loaded relative to the class package) to `io/github/kthoms/operaton/<kind>`
- Exclude: `docs/superpowers/**`, `.claude/**`, `CLAUDE.md`, `.git`, any `target/` or `node_modules/`, and every file Task 1 already changed

**Interfaces:**
- Consumes: Task 1's template, check and docs (already on the new scheme, hence excluded).
- Produces: a tree where `.github/scripts/check-structure.sh <ext>` passes for all 20 Java extensions.

- [ ] **Step 1: Record the baseline counts the rewrite must preserve**

Run and save to the scratchpad: the number of occurrences of `org\.operaton\.(bpm|spin|connect)\b` in tracked files (engine namespaces), and of `operaton\.extensions\.(connector|plugin)\.` (property prefix), and the list of the 27 registration files (`AutoConfiguration.imports`, `ConnectorProvider`).

- [ ] **Step 2: Write `rewrite-coordinates.sh`**

Two phases, in this order, over `git ls-files` (text files only):
1. `git mv` every directory `*/src/*/(java|resources)/org/operaton/extensions/<kind>` to `*/src/*/(java|resources)/io/github/kthoms/operaton/<kind>`, then delete the emptied `org/operaton/extensions` and `org` folders.
2. Regex replacements in this order, each anchored so engine namespaces cannot match:
   - `org\.operaton\.extensions\.(connector|plugin)\.` to `io.github.kthoms.operaton.\1.` (Java package in code, imports, service and imports files, BPMN, XML, docs)
   - `org/operaton/extensions/(connector|plugin)/` to `io/github/kthoms/operaton/\1/`
   - `org\.operaton\.extensions\.compatibility` to `io.github.kthoms.operaton.extensions.compatibility`
   - `org\.operaton\.(connector|plugin)\.` to `io.github.kthoms.operaton.\1.` (groupIds in poms and docs; the `connector\.` with the trailing dot cannot match `org.operaton.connect.`)
   - `org\.operaton\.extensions\b` to `io.github.kthoms.operaton.extensions`, applied to `pom.xml` files only (parent and root groupIds)
   - the bare logger name `name="org.operaton.extensions"` in `logback-test.xml` (aws-sqs-sns-connector, line 6) to `name="io.github.kthoms.operaton"`: it names the package root, not a groupId
   The script prints each changed file and per-rule counts, and fails if the run changes a file in the exclusion list.

- [ ] **Step 3: Run it, then inspect the result**

Run the script. Then: `git diff --stat | tail -1`; `git grep -n 'io.github.kthoms.operaton.extensions' -- . ':!*pom.xml' ':!docs/superpowers'` must show only prose about the parent groupId; a logger or scan-package string that says `...operaton.extensions` where a package root is meant is fixed by hand to `io.github.kthoms.operaton.<kind>.<name>` (or `io.github.kthoms.operaton`).

- [ ] **Step 4: Verify the invariants with grep**

Expected, each a number or empty output:
- `git grep -n -E 'org[./]operaton[./]extensions|org\.operaton\.(connector|plugin|__KIND__)\.' -- . ':!docs/superpowers'` is empty (the spec and plan are excluded), and the same grep over `tools/extension-template` also finds no `__KIND__` form.
- The engine-namespace count equals the Step 1 baseline; the property-prefix count equals the Step 1 baseline.
- `find . -type d -path '*/src/*/org/operaton/extensions*' -not -path '*/target/*'` is empty (this covers `java` and `resources`).
- The three moved resource files exist at `.../resources/io/github/kthoms/operaton/<kind>/...`, and `webhook-connector` tests that read the SQL scripts pass in Task 3.
- For each file in the Step 1 list of the 27 registration files, every class it names has a source file in the repository: a small loop that maps `a.b.C` to `a/b/C.java` and, for `a.b.C$D`, checks `a/b/C.java` (the class may live in the sibling module).
- Every Java extension's `src/main/java` contains `io/github/kthoms/operaton/<kind>/<name without dashes>`.

- [ ] **Step 5: Format and run the structure check on every Java extension**

Run `./mvnw -B -ntp spotless:apply` (import order changes because `io.github` sorts before `org`), then `for e in plugins/* connectors/*; do [ -f $e/extension.yml ] && .github/scripts/check-structure.sh $e; done`.
Expected: every extension exits 0; `git status` shows only the rewrite and formatting changes.

- [ ] **Step 6: Commit**

```bash
git add -A
git commit -m "build: move groupIds and Java packages to io.github.kthoms.operaton"
```

### Task 3: Build and test against every declared Operaton minor

**Files:**
- Test: all extensions; no source changes expected. A failure points at a missed string and is fixed in the file it names, then Task 2's Step 4 invariants are re-run.

**Interfaces:**
- Consumes: the rewritten tree from Task 2 and `.github/scripts/compat-matrix.sh`.
- Produces: green `verify` for each (extension, declared minor) entry, the CI command's own form.

- [ ] **Step 0: Baseline**

Run `gh run list --branch develop --workflow build.yml --limit 1 --json conclusion` for the commit the worktree started from.
Expected: `success`. A red baseline is reported and fixed or named before the matrix run (a baseline run tells where to look, not what to skip).

- [ ] **Step 1: Compute the matrix**

Run `.github/scripts/extension-matrix.sh` then `.github/scripts/compat-matrix.sh '<its json>'` for the 20 extensions and save the output to a log with `tee`.
Expected: one entry per declared minor (2.0, 2.1, 2.2 as each extension.yml declares).

- [ ] **Step 2: Run `verify` per entry, in the background, with the CI invocation**

Loop over the entries of Step 1's JSON with `python3`/`jq`, taking `modules` and `operaton_version` from each entry; for each run, in bash, `.github/scripts/mvn-retry.sh -B -ntp -pl "$modules" -am verify -Doperaton.version="$operaton_version"` (the command of `build.yml`'s compatibility job) ; engine and Testcontainers tests run for real (Docker needed, one host port per engine container when several run at once). Tee each to its own log; in bash capture the real exit with `cmd 2>&1 | tee "$LOG"; PS=("${PIPESTATUS[@]}")`.
Expected: every entry exit 0, Spotless included.

- [ ] **Step 2b: Template probe compiles**

Re-sync the scratch copy from the worktree (now rewritten), scaffold the `probe-check` connector with `tools/new-extension.sh`, run `./mvnw -B -ntp -pl connectors/probe-check -am verify` there.
Expected: exit 0 (the template's smoke test compiles and runs under the new package and the new parent groupId).

- [ ] **Step 3: Install-and-resolve check on the new coordinates**

Run `./mvnw -B -ntp -pl connectors/kafka -am install -DskipTests` into a throwaway local repository (`-Dmaven.repo.local=<scratchpad>/m2`), then list `<scratchpad>/m2/io/github/kthoms/operaton/connector/kafka/kafka-connector/`.
Expected: the artifact exists under the new groupId path and nothing under `org/operaton/connector`.

- [ ] **Step 4: Housekeeping and PR notes**

Edit `/Users/kthoms/.claude/projects/-Users-kthoms-Development-git-github-operaton-extensions/memory/feedback-maven-coordinates.md` and its `MEMORY.md` line to the new groupId rule (`io.github.kthoms.operaton.<kind>.<name>`, package equals groupId minus dashes, property prefix unchanged).
In the PR body (opened by the ship skill, target `develop`): class and sibling count (20 extensions, 835 Java files), the earlier-fix search result (`git log --oneline --grep 'groupId\|coordinates'` and the closed issues; this is a change, not a defect fix, so say "no repeat; below the threshold of 7, no new guard" only if the search finds none), the three calls from the spec, the breaking-change note for existing users of the old coordinates (`git tag` is empty: nothing released), and that open feature branches touching Java need a rebase onto the new package paths.

### Task 4: Review gate

- [ ] **Step 1: Run the review-code skill on the branch**

Run `review-code` (the repository's test-thoroughness gate applies: the diff touches `.github/scripts/jreleaser-config.sh` and the release flow, so the `test-engineer` agent runs with the diff and no scoping prompt). Fix what it finds, re-run the checks whose inputs changed, and only then hand back for the checkpoint and ship skills.
Expected: the review and E2E sentinels written; the E2E criterion is Task 3 (real engine for every declared minor, green output captured in this session).
