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

- **Triggers**: pull requests to and pushes on `develop`, `main`, `release/**`; manual dispatch
  (builds every extension). A newer run for the same PR cancels the older one; pushes are never
  cancelled (each builds the changes since the commit before it).
- **Jobs**:
  - `changes`: the catalog check, the script tests (`test_ext.py`) and `check-structure.sh` for
    every extension; `changed-extensions.sh <base> HEAD` lists the changed extensions (all of them
    when `parent/`, `compatibility/`, the root `pom.xml`, the Maven wrapper, `build.yml` or a
    build script changed; none for a change of documentation or metadata only: Markdown, `docs/`,
    `extension.yml` keys other than `id`, `kind`, `buildSystem`, `compatibility`, the release and
    catalog tooling); `compat-matrix.sh` and `extension-matrix.sh` turn the list into the two
    matrices below. The step summary shows both.
  - `compat` (one job per extension and Operaton minor of its `extension.yml` `compatibility`;
    on pull requests into `develop` the newest minor plus the minors the change adds or whose pin
    it moves, `compat-matrix.sh --newest-only --since <base>`; every minor on pull requests into
    `main` and `release/**`, on every push and on manual runs):
    - Java: `./mvnw -pl <artifact modules> -am verify -Doperaton.version=<pinned patch>`.
    - Clients: integration tests only, against the Docker image `operaton/operaton:<pinned patch>`
      (`operaton-engine.sh`, env `OPERATON_VERSION`, `OPERATON_URL`).
  - `full` (one job per changed extension, default Operaton version):
    - Java: `./mvnw -pl <kinds>/<name> -am -amd verify` (incl. `example/` and its
      Testcontainers ITs);
    - clients (`client-build.sh`): install, lint, unit tests, integration tests against the
      newest declared minor, package. Toolchains: Node.js 22 (npm), Python 3.12 (python), Go
      stable (go), Rust stable via the preinstalled `rustup` (cargo).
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

- **Triggers**: pushes on and PRs to `develop`, `main`, `release/**` that change a workflow or
  `dependabot.yml`. Runs [zizmor](https://docs.zizmor.sh) (persona `regular`).

### Auto-Merge Eligible PRs (`auto-merge.yml`)

- **Triggers**: every three hours; manual dispatch.
- Squash-merges open PRs that match a rule of [`auto-merge.config.yml`](../auto-merge.config.yml)
  once every check is green (and `build-result` has run), the merge state is clean and no review
  thread is open; approves them first. Asks Dependabot to recreate conflicting PRs. Only PRs to
  `develop` or `release/**` are ever merged, never `main`. Current rules: Dependabot Maven and
  GitHub Actions patch/minor updates on `develop`, Dependabot minor and patch updates on `release/**`, and
  PRs by `kthoms` labelled `auto-merge` on `develop`.

### Release (`release.yml`)

- **Triggers**: manual dispatch and monthly (`0 4 1 * *`, Patch Release All). Merging or pushing
  `develop` into `main` releases nothing. Inputs: `extension` (path, empty for all), `patch_release_all`
  and `dry_run` (default `true`). What is released depends on the branch the run is started on
  ("Use workflow from"):
  - `main`: minor release of `extension`, or of every extension changed since its last tag when empty.
  - `release/<kinds>/<name>/<major>.<minor>.x`: patch release of that extension (`extension` empty or
    the same). The branch's own copy of `release.yml` and `.github/scripts` run.
  - `main` with `patch_release_all` (`extension` empty): patch release of every release branch with
    changes since the last tag of its line. The monthly schedule runs on the default branch (`develop`),
    which may not use the `release` environment, so its only job dispatches this run on `main`
    (`gh workflow run`, `actions: write`). Until `main` carries this `release.yml`, that dispatch fails
    loudly (`main`'s old file has no `patch_release_all` input).
  - Any other branch, or an `extension` that does not match the release branch, is refused.
  - A run whose selected extension (minor, from `main`) or release branch (patch) has no changes since
    its last tag (of that line) is refused with an error; an extension without a tag always counts as
    changed. "Patch Release All" and an empty-`extension` run from `main` release only what changed.
  - Concurrency: real releases share one group (`release`); dry runs and the schedule's dispatch get
    their own group per run, so they never displace a pending real release. GitHub keeps one running and
    one pending run per group: when a third real run is queued, the older pending one is cancelled
    (shown as "cancelled" in the Actions list); start it again.
  - Environments: the jobs that use publishing secrets (`release-extension.yml`'s `release` and
    `publish-cargo`, and `publish-npm.yml`) run in the `release` environment, which holds those secrets and
    may be used only by `main` and `release/*/*/*` (its deployment branch rule, matched against the
    run's ref; a run from any other branch cannot read them, even with an edited `release.yml`). Dry
    runs use it too, so they validate the real signing key and credentials. The release check on pull
    requests (`check: true`) uses the unrestricted, secret-less `release-check` environment. The
    branch rule in `release-targets.sh` is the friendly error in front of it.
  - Accepted risk (maintainer decision): the branch ruleset blocks pushes to `main` and `release/**`
    but not the *creation* of a new `release/*/*/*` branch, so someone with write access could create
    one carrying an edited `release.yml` and dispatch from it. A required reviewer on `release` would
    close this at the cost of an approval click per release; it is not configured.
  - Release branches created before this change carry the `release.yml` they were cut with, so
    dispatching from them runs that old file (none exist at the time of writing; Patch Release All from
    `main` covers them).
- **Jobs**:
  - `schedule` (scheduled runs only): dispatch Patch Release All on `main`.
  - `detect`: `release-targets.sh` decides mode (`minor`, `patch`, `patch-all`), targets and plans.
    Minor: `release-info.sh extensions-to-release` (every extension whose folder differs from its last
    `x.y.0` tag, ignoring `CHANGELOG.md` and the release/`-SNAPSHOT` version bumps; an extension
    without a tag is released) and `release-info.sh plans` (version, tag, branches of each; fails when any plan fails). Patch-all:
    `release-info.sh patch-candidates`.
  - `release`: one `release-extension.yml` call per extension and branch (matrix; `ref` is `main` or
    the release branch).
  - `develop`: for every extension whose tag now exists (so also after partial failures): record
    its newest released version in the install metadata (`release-metadata.sh --if-newer`:
    `extension.yml` coordinates, the README's `<dependency>` snippets, the catalog's Status column);
    for minor releases also set the next minor development version, take `CHANGELOG.md` from the
    tag and append the Dependabot entry of the new release branch (`dependabot-release-entry.sh`).
    Pushes one commit `chore(release): prepare next development versions` to `develop`. Not run in
    a dry run.

### Release check (`release-check.yml`): the release as a dry run on every pull request to `main`

A release is started by hand from `main`, so the pull request proves first that it would succeed. The
check performs the whole minor release a run from `main` would do after the merge, on the *result of
the merge*, and stops only before the remote writes (pushing tags and branches, publishing, creating GitHub releases, pushing to `develop`).

- **Triggers**: pull requests to `main` (also drafts: the check is the reason to open one early);
  manual dispatch on any branch with an optional `extensions` override.
- **Jobs**:
  - `source` (**Source branch**): the pull request must come from `develop` of this repository.
  - `detect`: checks out `refs/pull/<n>/merge`, lists the extensions the merge would release
    (`release-info.sh extensions-to-release`) and their plans, as `release.yml` does.
  - `release` (**Dry run**): one `release-extension.yml` call per extension with `dry_run: true`,
    `check: true` and `source_ref` set to the merge result. Check mode signs with a throwaway GPG key
    and uses placeholder Maven Central credentials, so JReleaser validates the whole Java release
    (changelog, checksums, signing, Maven Central POM and file rules, GitHub release) without any
    secret; clients run their install, lint, unit and package stages, `npm publish --dry-run` and
    `cargo publish --dry-run`. Version, tag and release branch are made locally.
  - `prepare-develop`: the commit the real release makes on `develop` (released versions in the
    install metadata, next versions, changelogs, Dependabot entries of the release branches), made
    locally with `prepare-develop.sh`.
  - `release-check` (**Release check**): the one result to require.
- **Required checks on `main`**: `Source branch` and `Release check` (plus `build-result`).

### Release extension (`release-extension.yml`): reusable

- **Trigger**: `workflow_call` with `extension`, `ref` (`main` or the extension's
  `release/<kinds>/<name>/<x>.<y>.x`), `dry_run`, `check` (release check: throwaway signing key,
  placeholder Maven Central credentials, implies a dry run) and `source_ref`; the publishing secrets
  are passed explicitly (GitHub requires it; the `release` environment's secrets take precedence).
- **Environments**: `release` and `publish-cargo` run in `release`, or in `release-check` when
  `check` is set; `publish-pypi` in `pypi`; `publish-npm` (a dry run) reads no secret and needs none.
- **Outputs**: `version`, `tag`, `released`, `release_branch`, `next_develop_version`.
- **Jobs**:
  - `release`: plan, dry-run decision, set the release version and write the changelog
    (`release-git.sh prepare`, `changelog.sh`), build and test (Java: `-Prelease deploy` into
    `<ext>/target/staging-deploy`; clients: `client-build.sh`), commit on a detached HEAD and tag
    (`release-git.sh commit-tag`), push the tag. Java: JReleaser `full-release` (GitHub release +
    Maven Central, signed) with [`jreleaser/jreleaser.yml`](../jreleaser/jreleaser.yml).
  - `publish-npm` (dry run only: `npm publish --dry-run`; the real publish is `publish-npm.yml`),
    `publish-pypi` (trusted publishing, environment `pypi`), `publish-cargo` (`cargo publish`); Go
    needs only the tag.
  - `github-release` (clients): JReleaser `release` with
    [`jreleaser/jreleaser-client.yml`](../jreleaser/jreleaser-client.yml).
  - `finalize`: create the release branch from the tag (minor release) or advance it (patch
    release) to the next patch development version (`release-git.sh bump`) and push it.
- **Versions**: Maven/npm/cargo hold `x.y.z-SNAPSHOT`, Python `x.y.z.dev0` (PEP 440) between
  releases; the release version drops the suffix. Go has no version file: on `main` it is the next
  minor of the last tag (`0.1.0` for the first release, like the template), on a release branch the next patch.
- **Tags**: `<kinds>/<name>/v<version>`; release branches `release/<kinds>/<name>/<x>.<y>.x`.

### Publish npm (`publish-npm.yml`): the npm package of a released client, with a one-time code

- **Trigger**: manual dispatch only, from `main` or the extension's release branch. Inputs: `extension`
  (`clients/js`), `version` (the released `x.y.z`), `release_run` (the run id of the `Release` run that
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
  `release/**`): checks the inputs, the dispatched branch, the shape of the code, that `NPM_TOKEN` is
  available, that the tag has a GitHub release (so the release finished and was not a dry run), and that
  `release_run` is a completed, dispatched run of `release.yml` of this repository (by hand, or by the
  monthly schedule's dispatch) on `main` or a release branch of the extension that released that tag:
  its head commit is the parent of the tag's release commit or, for a "Patch Release All" run on
  `main` (it releases the release branches, not its own head), it holds the successful jobs
  `Release (<extension>, release/<extension>/<x>.<y>.x) / Release <extension>` and `… / Release branch of
  <extension>` (the finalize job, which only a real release runs, so a dry run never matches), the
  tag's parent is on that branch, and the release commit was made while the run ran;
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
  copies that folder with the latest final patch, and a PR to `develop` is opened with `gh`.

## Dry runs

Every release workflow has a `dry_run` input. A real release whose publishing secrets are missing
from the `release` environment fails with an error naming them (Java: the GPG and Maven Central
secrets; cargo: `CARGO_REGISTRY_TOKEN`; npm, Python and Go need none here: npm is published by
`publish-npm.yml`); it never turns into a dry run that looks green. A dry run builds, tests, writes the changelog and
makes the release commit, tag and branch locally, runs `npm publish --dry-run` /
`cargo publish --dry-run` / JReleaser with `JRELEASER_DRY_RUN=true` (Java only when the secrets
are present), and pushes and publishes nothing.

## Secrets and settings

The publishing secrets below are **environment secrets of `release`** (Settings → Environments →
`release`), never repository secrets: a repository secret is readable by a workflow run on any branch.
Environments: `release` (deployment branches `main` and `release/*/*/*`; publishing secrets),
`pypi` (same branch rule; PyPI trusted publishing), `release-check` (no rule, no secrets; release
checks on pull requests).

| Secret | Used for |
|---|---|
| `GPG_PUBLIC_KEY`, `GPG_PRIVATE_KEY`, `GPG_PASSPHRASE` | signing the Maven Central deployment (armored keys) |
| `MAVENCENTRAL_USERNAME`, `MAVENCENTRAL_PASSWORD` | Maven Central Portal user token |
| `NPM_TOKEN` (secret of the environment `release`) | `publish-npm.yml`: publishing the JS client (`@kthoms/operaton-external-task-client`) to the npm organization `kthoms`; the token's user needs publish rights there and keeps 2FA on (the code is typed at the run) |
| `CARGO_REGISTRY_TOKEN` | publishing the Rust client to crates.io |
| — | PyPI uses trusted publishing: register this repository, workflow `release-extension.yml` and environment `pypi` as trusted publisher of `operaton-external-task-client` |

Repository settings the workflows rely on:

- Branch protection on `develop`, `main`, `release/**`: require the `build-result` check; on `main` also
  `Release check` and `Source branch`, and require that the pull request comes from `develop`.
- The release workflows push with the `GITHUB_TOKEN` to `release/**` (release branches) and push
  tags. The push of the next versions to `develop` cannot use it: GitHub Actions is not offered as a
  bypass actor of a ruleset on a personal repository. `release.yml` pushes to `develop` with a deploy
  key instead: create an SSH key pair, add the public key as a deploy key with write access (Settings >
  Deploy keys), add `Deploy keys` to the bypass list of the "Protect branches" ruleset (mode Always) and
  store the private key as the secret `DEVELOP_DEPLOY_KEY` of the environment `release` (deployment
  branches `main` and `release/*/*/*`), which the `develop` job of `release.yml` uses.
- "Allow GitHub Actions to create and approve pull requests" (auto-merge approvals,
  compatibility PRs).
- Events caused by the `GITHUB_TOKEN` do not start workflows: the compatibility PR needs a
  close/reopen to build, and commits merged by `auto-merge.yml` do not trigger a push build.
- npm provenance requires `repository` in `clients/js/package.json` to point at this repository.

## Scripts

| Script | Purpose |
|---|---|
| `changed-extensions.sh <base> <head>` | JSON array of changed extension paths |
| `compat-matrix.sh '<json>'` | compatibility matrix (`extension`, `build`, `minor`, `operaton_version`, `modules`) |
| `extension-matrix.sh '<json>'` | full-build matrix (`extension`, `build`, `operaton_version`) |
| `check-structure.sh <ext>` | layout, manifest, README headings, example, NOTICE, tests |
| `release-info.sh <command>` | version arithmetic, tags, release branches, release detection, release plan |
| `release-targets.sh <event> <ref> <ext> <patch-all> [<remote>]` | what a run of `release.yml` releases (mode, targets, plans); refuses other branches |
| `changelog.sh <ext> <prev-tag> <version> [<notes>]` | Conventional-Commits changelog |
| `set-version.sh <ext> <version>` | set the version in the extension's build file(s) |
| `release-git.sh prepare\|commit-tag\|bump` | the local git steps of a release |
| `prepare-develop.sh '<plans>' ['<targets>']` | the commit a release makes on develop: released versions in the install metadata; for minor releases also next versions, changelogs, Dependabot entries (used by `release.yml` and the release check) |
| `release-metadata.sh <ext> <version> [--if-newer]` | records a released version in the install metadata: `extension.yml` coordinates, the extension's Maven `<dependency>` snippets, the README catalog (used by `release-git.sh` and `prepare-develop.sh`) |
| `mvn-retry.sh <maven args>` | the Maven wrapper, run again only when dependencies could not be downloaded |
| `dependabot-release-entry.sh <ext> <branch>` | Dependabot entry of a release branch |
| `compat-new-minor.sh <maven-metadata.xml> [--create]` | new Operaton minors and their folders |
| `client-build.sh <ext> <stage>` | install / lint / unit / integration / package of a client |
| `operaton-engine.sh start <version>\|stop` | Operaton Docker container for client integration tests |
| `jreleaser-config.sh <template> <ext> <out>` | render a JReleaser configuration for one extension |
| `git-remote.sh push\|fetch <args>` | authenticated push/fetch with `GH_TOKEN` |
| `ext.py` | shared helpers: manifest, POM and version file reading and writing |

The scripts need `bash`, `git`, `jq` and `python3` (standard library only) and run on macOS as
well, e.g. `./.github/scripts/check-structure.sh connectors/kafka` or
`./.github/scripts/release-info.sh extensions-to-release`.
