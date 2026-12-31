# GitHub workflows

The CI and release automation of this repository. The design they implement is
[docs/conventions/repository-design.md](../../docs/conventions/repository-design.md); change it
first, then the workflows. The logic lives in [`.github/scripts/`](../scripts) so it can be run and
tested locally; the workflows mostly wire the scripts together.

All workflows pin actions by commit SHA, start with `permissions: {}` and grant each job only what
it needs, check out with `persist-credentials: false` (pushes go through
`.github/scripts/git-remote.sh` with the token passed per command), and pass every `${{ }}` value
into `run:` blocks through `env:`.

## Workflows

### Build (`build.yml`)

- **Triggers**: pull requests to and pushes on `main`, `release`; manual dispatch
  (builds every extension). A newer run for the same PR cancels the older one; pushes are never
  cancelled (each builds the changes since the commit before it).
- **Jobs**:
  - `changes`: the catalog check, the script tests (`test_ext.py`) and `check-structure.sh` for
    every extension (on `release`: `--since <base>`, failing only for deviations the change
    introduces, since the extension folders there predate later rules); `changed-extensions.sh <base> HEAD` lists the changed extensions (all of them
    when `parent/`, `compatibility/`, the root `pom.xml`, the Maven wrapper, `build.yml` or a
    build script changed; none for a change of documentation or metadata only: Markdown, `docs/`,
    `extension.yml` keys other than `id`, `kind`, `buildSystem`, `compatibility`, the release and
    catalog tooling); `compat-matrix.sh` and `extension-matrix.sh` turn the list into the two
    matrices below. The step summary shows both. `[skip-build]` in the pull request title (or in
    the pushed head commit's message) passes `--skip-build-marker`: no extension is built when
    every changed build input changes only its leading comment block (`comment_only.py`, tested by
    `test_comment_only.py`; what qualifies: `docs/conventions/repository-design.md#ci-buildyml`);
    otherwise it is ignored with a warning per offending file (one error line when the check fails).
    More than 10 selected extensions are capped to 3 (`--cap 10 3`, spread over the sorted list from
    an offset of the head commit id; the others are named in a warning and not built, nor later unless
    a change selects them again), to stay below
    GitHub's 256 jobs per matrix: an accepted gap, see `docs/conventions/repository-design.md#ci-buildyml`.
  - `compat` (one job per extension and Operaton minor of its `extension.yml` `compatibility`;
    on pull requests into `main` the newest minor plus the minors the change adds or whose pin
    it moves, `compat-matrix.sh --newest-only --since <base>`; every minor on pull requests into
    `release`, on every push and on manual runs):
    - Java: `./mvnw -pl <artifact modules> -am verify -Doperaton.version=<pinned patch>`.
    - Clients: integration tests only, against the Docker image `operaton/operaton:<pinned patch>`
      (`operaton-engine.sh`, env `OPERATON_VERSION`, `OPERATON_URL`).
  - `full` (one job per changed extension, default Operaton version):
    - Java: `./mvnw -pl <kinds>/<name> -am -amd verify` (incl. `example/` and its
      Testcontainers ITs);
    - clients (`client-build.sh`): install, lint, unit tests, integration tests against the
      newest declared minor, package. Toolchains: Node.js 22 (npm), Python 3.12 (python), Go
      stable (go), Rust stable via the preinstalled `rustup` (cargo), .NET 8 via `actions/setup-dotnet` (dotnet), PHP and Composer preinstalled on `ubuntu-latest` (composer; `ext-pcntl` and `ext-posix` are part of its PHP); bash, curl, jq and shellcheck are preinstalled on `ubuntu-latest` and `client-build.sh install` checks them and unpacks the pinned bats-core into `clients/bash/.bats/` (bash); Ruby 3.4 via `ruby/setup-ruby` (ruby; `client-build.sh install` checks `ruby` and `bundle`, and the unit stage repeats the unit tests on Ruby 3.2 in a pinned container).
  - `build-result`: **the single required status check**. Green when every job succeeded or was
    skipped (nothing changed), red when any failed or was cancelled.

### Apply PR labels (`pr-labels.yml`)

- **Trigger**: `pull_request` (opened, synchronize, reopened, edited), for pull requests from
  branches of this repository only (fork and Dependabot PRs have a read-only token and are
  skipped; Dependabot sets its labels in `dependabot.yml`). Formerly `label-pr.yml`, renamed when
  that workflow identity began to fail at startup on every run.
- Adds labels by path ([`labels/gh-labeler.yml`](../labels/gh-labeler.yml): `plugin`, `connector`,
  `client`, `compatibility`, `build`, `ci`, `docs`; synced) and by Conventional Commits title
  ([`labels/pr-labeler.yml`](../labels/pr-labeler.yml): the same plus `dependencies` and
  `breaking`; only added).

### Check GitHub Workflow Security (`zizmor-check.yml`)

- **Triggers**: pushes on and PRs to `main`, `release` that change a workflow or
  `dependabot.yml`. Runs [zizmor](https://docs.zizmor.sh) (persona `regular`).

### Auto-Merge Eligible PRs (`auto-merge.yml`)

- **Triggers**: every three hours; manual dispatch.
- Squash-merges open PRs that match a rule of [`auto-merge.config.yml`](../auto-merge.config.yml)
  once every check is green (and `build-result` has run), the merge state is clean and no review
  thread is open; approves them first. Asks Dependabot to recreate conflicting PRs. Only PRs to
  `main` or `release` are ever merged. Accepted trade-off: an agent/Dependabot PR auto-merged into
  `main` reaches the branch the monthly release schedule runs from unattended with real publishing
  secrets, with no human promotion step in between (see
  [repository-design.md](../../docs/conventions/repository-design.md)). Current rules: Dependabot
  Maven and GitHub Actions patch/minor updates on `main`, Dependabot Maven patch/minor updates on
  `release` (the client ecosystems and `compatibility/*` need a human look on both branches: the
  monthly Patch Release All publishes what lands on `release`), and PRs by `kthoms` labelled
  `auto-merge` on `main`.

### Release (`release.yml`)

- **Triggers**: manual dispatch and monthly (`0 4 1 * *`). Pushing to `main` releases nothing by
  itself. Inputs: `extension` (one or more paths separated by spaces or commas, e.g.
  `connectors/jdbc plugins/history-cleanup-metrics`; duplicates dropped, anything that is not an
  extension path refused; empty for all), `kinds` (`all`, `java` = plugins and connectors,
  `clients`; filters the selection made when `extension` is empty, ignored otherwise),
  `patch_release_all` and `dry_run` (default `true`). Release several extensions in one run, not in
  separate dispatches: those would queue in the one concurrency group, where GitHub keeps a single
  pending run. What is released depends on the branch the run is started on ("Use workflow from"):
  - `main`: minor release of `extension`, or of every extension of `kinds` changed since its last tag
    when empty.
  - `release` (the single release branch): patch release of `extension`, or of every patch candidate
    of `kinds` when `extension` is empty. The branch's own copy of `release.yml` and
    `.github/scripts` run (taken from `main` at every minor release).
  - `main` with `patch_release_all` (`extension` empty): patch release of every patch candidate of
    `kinds` on `release`.
  - The monthly schedule is a real "Patch Release All" release on `main` directly (GitHub runs
    schedules from the default branch, which `main` now is, and the environment `release` admits
    `main`, so no dispatch indirection is needed): `release-targets.sh` requires
    `patch_release_all=true`, `main` and an empty `extension` for a `schedule` event and fails
    loudly otherwise.
  - A patch candidate is an extension on `release` that has a tag of its line (the `major.minor` of the
    version in its build file; Go: of its highest tag), is in the state the last update of `release`
    left after that tag (the build file holds the tag's next patch development version, e.g.
    `0.1.1-SNAPSHOT` / `0.1.1.dev0` after `0.1.0`; Go: its `CHANGELOG.md` is the tag's) and changed
    since that tag. Extensions that `release` carries without ever having been released are never
    candidates; one in another state (its update of `release` failed) is skipped with a warning, and
    refused when named, with the hint to re-run that update.
  - Any other branch is refused.
  - A run whose selected extension (minor, from `main`; patch, from `release`) has no changes since
    its last tag (of that line) is refused with an error, and so is a patch of an extension that has no
    tag of its line; on `main` an extension without a tag always counts as changed. "Patch Release
    All" and an empty-`extension` run release only what changed.
  - Concurrency: real releases (a dispatch with `dry_run=false`, and every schedule run) share one
    group (`release`); dry runs get their own group per run, so they never displace a pending real
    release. GitHub keeps one running and
    one pending run per group: when a third real run is queued, the older pending one is cancelled
    (shown as "cancelled" in the Actions list); start it again.
  - Environments: the jobs that use publishing secrets (`release-extension.yml`'s `release`,
    `publish-cargo`, `publish-nuget`, `publish-rubygems` and `publish-pypi`, `publish-npm.yml`) and the jobs that push
    with the deploy key ("Update release", "Record on main") run in the `release` environment,
    which holds those secrets and may be used only by `main` and `release` (its deployment branch
    rule, matched against the run's ref; a run from any other branch cannot read them, even with
    an edited `release.yml`). Dry runs use it too, so they validate the real signing key and
    credentials. A manual release-check dispatch (`check: true`) uses the unrestricted,
    secret-less `release-check` environment. The branch rule in
    `release-targets.sh` is the friendly error in front of it. `main` and `release` are both protected
    by the "Protect branches" ruleset (no deletion, no force push, pull requests and `build-result`
    required), and the environment admits no other branch.
  - `release-extension.yml` (from the dispatched commit) refuses a plan that is not a minor release on
    `main` or a patch release on `release`, both updating `release`: a `release` whose
    `.github/scripts` predate the single release branch fails before anything is tagged.
- **Jobs**:
  - `detect`: `release-targets.sh` decides mode (`minor`, `patch`, `patch-all`), targets and plans.
    Minor: `release-info.sh extensions-to-release` (every extension whose folder differs from its last
    `x.y.0` tag, ignoring `CHANGELOG.md` and the release/`-SNAPSHOT` version bumps; an extension
    without a tag is released) and `release-info.sh plans` (version, tag, next versions of each; fails
    when any plan fails). Patch (empty `extension`) and patch-all: `release-info.sh patch-candidates`.
  - `release`: one `release-extension.yml` call per extension (matrix; `ref` is `main` or
    `release`); the calls run in parallel and none of them pushes a branch.
  - `release-branch` (**Update release**, environment `release`): after all release jobs, also when
    some failed; for every extension whose release finished (its tag and its GitHub release exist; lib.sh release_finished),
    `release-branch.sh` checks out `release` (from the first released tag when the remote has none)
    and applies one commit per extension: minor `release-git.sh sync`, patch `release-git.sh bump`.
    One push over SSH with the deploy key `DEVELOP_DEPLOY_KEY` (name historical: the same key also
    serves `main`) and GitHub's pinned host keys (`gh api
    meta`), as `main` is pushed. A rejected push because `release` moved (non-fast-forward or
    "fetch first") refetches `release` and applies everything again from scratch (idempotent), up to
    5 attempts with jitter; any other push failure (authentication, ruleset, network) fails at once
    with git's error. The push starts `build.yml` on `release`, which builds the synced tree against
    every declared Operaton minor. **Recovery**: fix the cause and use "Re-run failed jobs" on the
    run; this job (like `main-metadata`) works from the tags, so it applies exactly what is missing.
  - `main-metadata` (**Record on main**): for every extension whose release finished (its tag and its GitHub release exist, so also after partial failures): record
    its newest released version in the install metadata (`release-metadata.sh --if-newer`:
    `extension.yml` coordinates, the README's `<dependency>` snippets, the catalog's Status column);
    for minor releases also set the next minor development version and take `CHANGELOG.md` from the
    tag.
    Pushes one commit `chore(release): prepare next development versions` to `main`. Not run in
    a dry run.

### Release check (`release-check.yml`): a release dry run, run by hand to check readiness

Run by hand before a real release from `main` to check that it would succeed. The check performs
the whole minor release a run from `main` would do from the dispatched commit, and stops only
before the remote writes (pushing tags and branches, publishing, creating GitHub releases, pushing
to `main`).

- **Trigger**: manual dispatch only (any branch), with an optional `extensions` override.
- **Jobs**:
  - `detect`: checks out the dispatched commit, lists the extensions it would release
    (`release-info.sh extensions-to-release`) and their plans, as `release.yml` does.
  - `release` (**Dry run**): one `release-extension.yml` call per extension with `dry_run: true`,
    `check: true` and `source_ref` set to the dispatched commit. Check mode signs with a throwaway GPG key
    and uses placeholder Maven Central credentials, so JReleaser validates the whole Java release
    (changelog, checksums, signing, Maven Central POM and file rules, GitHub release) without any
    secret; clients run their install, lint, unit and package stages, `npm publish --dry-run` and
    `cargo publish --dry-run`. Version, tag and the update of `release` are made locally.
  - `prepare-main`: the commit the real release makes on `main` (released versions in the
    install metadata, next versions, changelogs), made
    locally with `prepare-main.sh`.
  - `release-check` (**Release check**): the one result, for a human to read; not a required
    check (there is no merge gate this workflow runs on).

### Release extension (`release-extension.yml`): reusable

- **Trigger**: `workflow_call` with `extension`, `ref` (`main` or `release`), `dry_run`, `check`
  (release check: throwaway signing key, placeholder Maven Central credentials, implies a dry run)
  and `source_ref`; the publishing secrets are passed explicitly (GitHub requires it; the `release`
  environment's secrets take precedence).
- **Environments**: `release` and `publish-cargo` run in `release`, or in `release-check` when
  `check` is set; `publish-pypi` in `pypi`; `publish-npm` (a dry run) reads no secret and needs none.
- **Outputs**: none (`release.yml` recognises the released extensions by their tags and GitHub releases).
- **Jobs**:
  - `release`: plan, dry-run decision, set the release version and write the changelog
    (`release-git.sh prepare`, `changelog.sh`), build and test (Java: `-Prelease deploy` into
    `<ext>/target/staging-deploy`; clients: `client-build.sh`), commit on a detached HEAD and tag
    (`release-git.sh commit-tag`), make and check the CycloneDX SBOM (`sbom.sh` into `target/sbom/`;
    clients: also into the release files), push the tag. Java: JReleaser `full-release` (GitHub
    release with the SBOM + Maven Central, signed) with [`jreleaser/jreleaser.yml`](../jreleaser/jreleaser.yml).
  - `publish-npm` (dry run only: `npm publish --dry-run`; the real publish is `publish-npm.yml`),
    `publish-pypi` (trusted publishing, environment `pypi`), `publish-cargo` (`cargo publish`), `pack-nuget` (`dotnet pack`, without `id-token`, also in dry runs) and `publish-nuget` (real releases only: `dotnet nuget push` with a short-lived key from NuGet trusted publishing, `NUGET_USER`), `publish-composer` (the PHP client: the release commit's tree as one commit and the tag `v<version>` in the split repository `kthoms/operaton-external-task-client-php`, which Packagist follows; `COMPOSER_SPLIT_TOKEN`; a dry run commits and tags locally), `pack-rubygems` (`gem build`, without `id-token`, also in dry runs) and `publish-rubygems` (real releases only: `gem push` with a short-lived key from RubyGems trusted publishing, environment `release`, no secret); Go and Bash
    need only the tag.
  - `github-release` (clients): JReleaser `release` with
    [`jreleaser/jreleaser-client.yml`](../jreleaser/jreleaser-client.yml), the SBOM attached.
  - `released` (**Released `<ext>`**, real releases only): marks the release as finished, which
    `publish-npm.yml` checks; for npm it names the values for Publish npm. It pushes nothing.
  - `release` is updated by `release.yml`'s job "Update release", not here. A dry run (and the
    release check) runs the same `release-branch.sh` for its one extension locally: minor,
    `release-git.sh sync` (start from `origin/release`, or from the tag when it does not exist; take
    from the tag the extension's folder at the next patch development version, everything outside
    the extension folders (`parent/`, `compatibility/`, the root and aggregator POMs, `.github/`,
    `docs/`, ...; deletions included) and every extension folder `release` does not have yet; leave
    the other extensions' folders as they are; regenerate the catalog; commit `chore(release): <ext>
    <version> on release (next <next>)`; a warning names unreleased commits of the older line that
    the sync discards); patch, `release-git.sh bump` (the next patch development version).
- **Versions**: Maven/npm/cargo/dotnet (`Directory.Build.props`)/bash (`ETC_VERSION` in `operaton-etc.sh`)/composer (`VERSION` in `src/Version.php`; `composer.json` has no version)/ruby (`VERSION` in `lib/operaton/external_task_client/version.rb`) hold `x.y.z-SNAPSHOT` (ruby: `x.y.z.pre`, the gem prerelease form, also in `Gemfile.lock`), Python `x.y.z.dev0` (PEP 440) between
  releases; the release version drops the suffix. Go has no version file: on `main` it is the next
  minor of the last tag (`0.1.0` for the first release, like the template), on `release` the next patch.
- **Tags**: `<kinds>/<name>/v<version>`; one release branch, `release`.

### Publish npm (`publish-npm.yml`): the npm package of a released client, with a one-time code

- **Trigger**: manual dispatch only, from `main` or `release`. Inputs: `extension`
  (a list of the extensions built with npm, nothing preselected: a new one is added to the workflow's `options`), `version` (the released `x.y.z`), `release_run` (the run id of the `Release` run that
  released it, the number in that run's URL; its step summary names `extension`, `version` and `release_run`), `otp` (a fresh code from
  the authenticator app of the npm account; not needed for a dry run) and `dry_run` (default `true`).
- Why it is separate: a code lives about 30 seconds, and `release.yml` builds, tests and tags before it
  would publish, so a code typed at its start has expired by then. Start this workflow after the release
  has finished, and type the code right before you click "Run workflow".
- Why it builds nothing: it downloads the package the release run built, tested and tagged (the artifact
  `release-<ext>`, kept 30 days) and publishes that. No dependency install script and no build script
  runs in the job that holds `NPM_TOKEN` and the code, and only seconds pass between the dispatch and the
  publish. The provenance names this workflow run and the commit of the branch it was started from; the
  package itself comes from the release run.
- **Job** `publish` (environment `release`, which holds `NPM_TOKEN` and admits `main` and
  `release`): checks the inputs, the dispatched branch, the shape of the code, that `NPM_TOKEN` is
  available, that the tag has a GitHub release (so the release finished and was not a dry run), and that
  `release_run` is a completed run of `release.yml` of this repository (started by hand, or by the
  monthly schedule, a direct real release) on `main` or `release` that released that tag: its head commit is the
  parent of the tag's release commit or, for a patch release made from another commit (a "Patch
  Release All" run on `main` releases from `release`; `release` may move between the dispatch and a
  job's checkout), it holds the successful jobs `Release (<extension>, release) / Release
  <extension>` and `… / Released <extension>` (which only a real release runs, so a dry run never
  matches), the
  tag's parent is on `release`, and the release commit was made while the run ran;
  downloads the artifact; checks that it holds one package with the requested version; then
  `npm publish --access public --ignore-scripts --provenance` with the code (`NPM_CONFIG_OTP`), or
  `npm publish --dry-run`. The dry run does everything except the code and the publish, so it is the
  rehearsal; it does not prove that the code is accepted or that provenance can be signed.
- The code is a dispatch input: it shows in the run's inputs and in the step logs, and is valid for about
  30 seconds once. npm rejects a version that is already published and a code that expired or was used: the
  job fails with npm's error; start it again with a new code.
- The first time: move `NPM_TOKEN` from the repository secrets to the secrets of the environment `release`
  (release workflows no longer pass it) and delete the repository secret.

### Compatibility - new Operaton minor (`compatibility-new-minor.yml`)

- **Triggers**: weekly (Monday 05:00 UTC); manual dispatch.
- Reads `org/operaton/bpm/operaton-bom/maven-metadata.xml` from Maven Central; for every minor
  newer than the newest `compatibility/operaton-<minor>/` folder, `compat-new-minor.sh --create`
  copies that folder with the latest final patch, and a PR to `main` is opened with `gh`.

### Backport check (`backport-check.yml`)

- **Triggers**: the 1st and 15th of each month (04:00 UTC); manual dispatch.
- Runs the unit tests of `tools/backport/`, then `backport_check.py check` with the `GITHUB_TOKEN`
  in that step only: for every extension with an `origin.yml` it looks for new upstream commits or a
  license change since the reviewed state and opens or updates one `backport-check` issue per
  extension, and closes an open issue with a comment when nothing new is left. Only open issues
  are matched: an issue closed by hand while upstream is still ahead is replaced by a new one on
  the next run (closing does not dismiss the work; advancing `reviewed` by PR does).
- `archived: true` origins get one metadata read; an upstream that is no longer archived, an
  archived upstream with `archived: false`, and an upstream `path` that no longer exists all fail
  that extension. No issue is opened for the archived state. Releases whose tag is not a version
  are skipped with a log line. A compare of more than 250 commits fails the extension; advance
  `reviewed` by PR to an intermediate upstream ref and repeat.
- Failures are collected per extension and fail the run. Backport PRs are never auto-merged
  (`auto-merge.yml` skips them).
- `reviewed` advances only through a merged PR (a backport PR, or a maintainer PR recording a
  reviewed stop or rejection). A license stop is cleared by merging a PR that updates `origin.yml`
  (`license` and/or `reviewed`); an injection stop by advancing `reviewed` past the range or by
  deleting the stop comment.
- **Labels (one-time setup)**: create them once, the workflow and the `/backport` skill do not:

  ```bash
  gh label create backport --description "Backport of upstream changes"
  gh label create backport-check --description "Upstream change check issue"
  gh label create backport-decision --description "Upstream change needing a decision"
  gh label create backport:port --description "Maintainer approval to port (applied only by the maintainer)"
  ```

  `backport:port` is applied only by the maintainer.

## Dry runs

Every release workflow has a `dry_run` input. A real release whose publishing secrets are missing
from the `release` environment fails with an error naming them (Java: the GPG and Maven Central
secrets; cargo: `CARGO_REGISTRY_TOKEN`; dotnet: `NUGET_USER` (the nuget.org user that owns the trusted publishing policy); composer: `COMPOSER_SPLIT_TOKEN` (push access to the split repository); RubyGems uses trusted publishing and needs none; npm, Python, Go and Bash need none here: npm is published by
`publish-npm.yml`); it never turns into a dry run that looks green. A dry run builds, tests, writes the changelog and
makes the release commit, tag and the update of `release` locally, runs `npm publish --dry-run` /
`cargo publish --dry-run` / JReleaser with `JRELEASER_DRY_RUN=true` (Java only when the secrets
are present), and pushes and publishes nothing.

## Secrets and settings

The publishing secrets below are **environment secrets of `release`** (Settings → Environments →
`release`), never repository secrets: a repository secret is readable by a workflow run on any branch.
Environments: `release` (deployment branches `main` and `release`; publishing secrets, the deploy key),
`pypi` (same branch rule; PyPI trusted publishing), `release-check` (no rule, no secrets; a manual
release-check dispatch).

| Secret | Used for |
|---|---|
| `GPG_PUBLIC_KEY`, `GPG_PRIVATE_KEY`, `GPG_PASSPHRASE` | signing the Maven Central deployment (armored keys) |
| `MAVENCENTRAL_USERNAME`, `MAVENCENTRAL_PASSWORD` | Maven Central Portal user token |
| `NPM_TOKEN` (secret of the environment `release`) | `publish-npm.yml`: publishing the JS clients (`@kthoms/operaton-external-task-client`, `@kthoms/operaton-rest-client`) to the npm organization `kthoms`; the token's user needs publish rights there and keeps 2FA on (the code is typed at the run) |
| `CARGO_REGISTRY_TOKEN` | publishing the Rust clients to crates.io (the token must be allowed to publish new crates for the first release of one) |
| `NUGET_USER` (secret of the environment `release`) | publishing the .NET clients to NuGet: the nuget.org user name (not the email) passed to `NuGet/login`; no API key is stored |
| `COMPOSER_SPLIT_TOKEN` (secret of the environment `release`) | publishing the PHP client: a fine-grained token with `contents: write` on the one repository `kthoms/operaton-external-task-client-php` (the split repository: create it empty once, then register it at packagist.org with its GitHub webhook) |
| — | NuGet uses trusted publishing: register this repository, workflow `release-extension.yml` and environment `release` as trusted publishing policy of `Kthoms.Operaton.ExternalTaskClient*` and `Kthoms.Operaton.RestClient*` on nuget.org |
| — | RubyGems uses trusted publishing: register this repository, workflow `release-extension.yml` and environment `release` as trusted publisher of `operaton-external-task-client` on rubygems.org (a pending trusted publisher before the first release; that run also needs the repository variable `RUBYGEMS_OWNER`, the id of the rubygems.org account that will own the gem) |
| — | PyPI uses trusted publishing: register this repository, workflow `release-extension.yml` and environment `pypi` as trusted publisher of `operaton-external-task-client` and of `operaton-rest-client` (each project once; a pending publisher before its first release) |

Repository settings the workflows rely on:

- Branch protection on `main`, `release`: require the `build-result` check and pull requests (no
  direct push).
- The release workflows push tags with the `GITHUB_TOKEN`. The pushes to `main` and `release`
  cannot use it: both branches require pull requests and `build-result`, and GitHub Actions is not
  offered as a bypass actor of a ruleset on a personal repository. `release.yml` pushes both with one
  deploy key instead (jobs "Record on main" and "Update release"): create an SSH key pair, add the
  public key as a deploy key with write access (Settings > Deploy keys), add `Deploy keys` to the
  bypass list of the "Protect branches" ruleset (mode Always) and store the private key as the secret
  `DEVELOP_DEPLOY_KEY` of the environment `release` (deployment branches `main` and `release`). The
  name is historical: the same key serves `release`. A push by a deploy key starts workflows, so
  `build.yml` runs on every update of `release`.
- Migration to the single `release` branch (once, 2026-12-06): `refs/heads/release` cannot exist
  next to `refs/heads/release/...`, so `release/connectors/s3/0.1.x` was deleted and `release` created
  from its tip by the maintainer; every clone then needs `git fetch --prune` (see
  [repository-design.md](../../docs/conventions/repository-design.md#migration-to-the-single-release-branch-once-2026-12-06)).
- "Allow GitHub Actions to create and approve pull requests" (auto-merge approvals,
  compatibility PRs).
- Events caused by the `GITHUB_TOKEN` do not start workflows: the compatibility PR needs a
  close/reopen to build, and commits merged by `auto-merge.yml` do not trigger a push build.
- npm provenance requires `repository` in the `package.json` of `clients/js` and `clients/js-rest` to point at this repository.

## Scripts

| Script | Purpose |
|---|---|
| `changed-extensions.sh [--skip-build-marker] [--cap <threshold> <sample>] <base> <head>` | JSON array of changed extension paths (at most `<sample>` of them when more than `<threshold>` are selected) |
| `compat-matrix.sh '<json>'` | compatibility matrix (`extension`, `build`, `minor`, `operaton_version`, `modules`) |
| `extension-matrix.sh '<json>'` | full-build matrix (`extension`, `build`, `operaton_version`) |
| `check-structure.sh <ext>` | layout, manifest, README headings, example, NOTICE, tests |
| `release-info.sh <command>` | version arithmetic, tags, patch lines, release detection, patch candidates, release plan |
| `release-targets.sh <event> <ref> <exts> <patch-all> [<remote> [<kinds>]]` | what a run of `release.yml` releases (mode, targets, plans); refuses other branches, and a schedule event that isn't a real Patch Release All on `main` |
| `release-branch.sh <mode> '<plans>' '<targets>' <start>` | the update of `release` after a run, made locally (sync or bump per released extension; used by the job "Update release" and by dry runs) |
| `changelog.sh <ext> <prev-tag> <version> [<notes>]` | Conventional-Commits changelog |
| `set-version.sh <ext> <version>` | set the version in the extension's build file(s) |
| `release-git.sh prepare\|commit-tag\|bump\|sync` | the local git steps of a release (`sync`/`bump`: the update of `release`) |
| `prepare-main.sh '<plans>' ['<targets>']` | the commit a release makes on main: released versions in the install metadata; for minor releases also next versions and changelogs (used by `release.yml` and the release check) |
| `release-metadata.sh <ext> <version> [--if-newer]` | records a released version in the install metadata: `extension.yml` coordinates, the extension's Maven `<dependency>` snippets, the README catalog (used by `release-git.sh` and `prepare-main.sh`) |
| `mvn-retry.sh <maven args>` | the Maven wrapper, run again only when dependencies could not be downloaded |
| `compat-new-minor.sh <maven-metadata.xml> [--create]` | new Operaton minors and their folders |
| `client-build.sh <ext> <stage>` | install / lint / unit / integration / package of a client |
| `operaton-engine.sh start <version>\|stop` | Operaton Docker container for client integration tests |
| `jreleaser-config.sh <template> <ext> <out>` | render a JReleaser configuration for one extension |
| `git-remote.sh push\|fetch <args>` | authenticated push/fetch with `GH_TOKEN` |
| `ext.py` | shared helpers: manifest, POM and version file reading and writing |

The scripts need `bash`, `git`, `jq` and `python3` (standard library only) and run on macOS as
well, e.g. `./.github/scripts/check-structure.sh connectors/kafka` or
`./.github/scripts/release-info.sh extensions-to-release`.
