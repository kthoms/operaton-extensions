# Versioning and release

The mechanics are specified in [repository-design.md](repository-design.md#release); this document
covers what contributors need to know.

## Versions

- Each extension has its own [SemVer](https://semver.org) version, held by its aggregator POM
  (shared by its modules) or, for clients, by `package.json`, `pyproject.toml`, `Cargo.toml`, `Directory.Build.props`, the `ETC_VERSION` line of `operaton-etc.sh` or the `VERSION` line of `lib/operaton/external_task_client/version.rb` (Ruby).
  A Go client has no version file: its version is the tag.
- `main` always holds the next minor as `-SNAPSHOT`; the `release` branch holds the next patch of
  each released extension's latest minor.
  Contributors never change versions by hand.
- The latest released version is also recorded in the install metadata: the `version` of each entry in
  `coordinates` of `extension.yml` (absent until the first release), the `<version>` of the extension's
  own `<dependency>` blocks and its `<artifactId>-<version>.jar` names in its Markdown files, and the
  Status column of the README catalog. `.github/scripts/release-metadata.sh` writes them during a
  release and on `main` after it; do not edit them.
- Breaking changes (public API, configuration properties, dropping a supported Operaton minor)
  need a major version: mark them `!` in the commit and PR title.
- Tags: `<kinds>/<name>/v<version>`, for example `plugins/history-cleanup-metrics/v1.0.0` or `clients/go/v1.0.0` (the form Go requires
  for a module in a subfolder).

## Branches

| Branch | Use |
|---|---|
| `main` | default and integration branch (every feature PR targets it); minor releases are started from it; pushing to it releases nothing by itself |
| `feature/*` | one piece of work |
| `release` | patches: every released extension at its latest released minor line |

A fix for a released version goes to `main` first, then is cherry-picked to `release` with
`git cherry-pick -x`. Only the latest released minor of an extension gets patches: its next minor
release replaces the extension's folder on `release`, discarding any patch commit or Dependabot
update of the older line that was never released (the release prints a warning naming them), so
release a pending patch first.

## Releasing

- **Minor and major**: the `Release` workflow run from `main` releases the given extensions (one or
  more, separated by spaces or commas), or every extension changed since its last tag when none is
  given (`kinds`: all, java or clients); an unchanged extension is refused or skipped.
  Pushing to `main` releases nothing by itself.
- **Registries**: Java artifacts go to Maven Central; clients to their registry (npm with
  provenance, PyPI trusted publishing, crates.io, NuGet, Packagist through a split repository, RubyGems trusted publishing; Go and Bash need only the tag). The npm package is
  published after the release by the `Publish npm` workflow, started by a maintainer with a
  one-time code from the npm account. Secrets and details:
  [repository-design.md](repository-design.md#release).
- **SBOM**: every release attaches a CycloneDX SBOM (`<kinds>-<name>-<version>.cdx.json`, without
  test and development dependencies, checked and schema-validated) to its GitHub release, for
  OWASP Dependency-Track; Java modules also deploy `<artifactId>-<version>-cyclonedx.json` to Maven
  Central. Made at release time only; patch releases need the SBOM tooling on `release`
  ([repository-design.md](repository-design.md#sbom-cyclonedx)).
- **Patch**: the `Release` workflow run from `release` releases the given extension (refused without
  a tag of its line or without changes since that tag), or every released extension on `release` with
  changes when none is given; "Patch Release All" (from `main`) does the same, and the monthly
  schedule runs it directly, as a real release.
- **Dependabot**: updates on `main` (minor and patch), on `compatibility/*` (patch) and on
  `release` (minor and patch, no major). `auto-merge.yml` merges green Dependabot Maven and GitHub
  Actions PRs on `main`, Dependabot Maven PRs on `release` and eligible agent PRs; client and
  `compatibility/*` PRs need a human look. Accepted trade-off: an auto-merged PR reaches `main`,
  the branch the monthly schedule releases from unattended with real secrets, with no human
  promotion step in between.
- The changelog is generated from Conventional Commits that touch the extension's folder; write
  commit subjects for readers of the changelog.

## Contributor and agent rules

Must:

- branch from `main`, open the PR against `main`, use a Conventional Commit title with the
  extension as scope (`feat(connector-kafka): add SASL support`, `fix(client-python): …`);
- keep each PR to one extension unless it changes shared build files;
- leave the version and `CHANGELOG.md` alone.

Must not:

- push to `main` or `release` directly;
- tag, create releases, edit release workflows' inputs, or touch release secrets;
- trigger release workflows (`Release`, `Publish npm`).

Agents never release on their own: a release starts only when a maintainer dispatches the
`Release` workflow by hand, or the monthly schedule runs it directly as a real Patch Release
All.
