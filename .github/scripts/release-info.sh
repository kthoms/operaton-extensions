#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Release arithmetic and release detection. See docs/conventions/repository-design.md#release.
#
# Usage: release-info.sh <command> [args]
#
#   version <ext>                       version held by the extension's build file
#                                       (pom.xml, package.json, pyproject.toml, Cargo.toml, Directory.Build.props, operaton-etc.sh, src/Version.php, version.rb; empty for go)
#   release-version <version> [<build>] drop the development suffix: 1.3.0-SNAPSHOT -> 1.3.0, 1.3.0.dev0 -> 1.3.0,
#                                       and, for build ruby only, 1.3.0.pre -> 1.3.0 (any other build refuses .pre)
#   next-patch <version>                1.3.0 -> 1.3.1
#   next-minor <version>                1.3.2 -> 1.4.0
#   dev-version <ext> <version>         development form for the extension's build:
#                                       maven/npm/cargo/dotnet/bash/composer 1.4.0-SNAPSHOT, python 1.4.0.dev0, ruby 1.4.0.pre, go (none)
#   tag <ext> <version>                 connectors/kafka/v1.3.0
#   line <ext> [<ref>]                  the patch line (major.minor) of <ext> at <ref> (default HEAD):
#                                       that of the version in its build file; Go: that of its
#                                       highest tag (empty when untagged)
#   last-tag <ext> [<major.minor>]      highest tag of the extension (of that minor line); empty if none
#   needs-release <ext> [<ref>] [<major.minor>]
#                                       prints true when <ext> at <ref> (default HEAD) differs from its
#                                       last x.y.0 tag (with <major.minor>: the last tag of that line);
#                                       untagged: true. Release version bumps and CHANGELOG.md are
#                                       ignored
#   extensions-to-release [<ref>]       JSON array of the extensions at <ref> that need a release
#   patch-candidates [<ref>]            JSON array of {extension, branch: "release"} for every
#                                       extension at <ref> (default origin/release) that has a tag
#                                       of its line, is in the state the update of `release` left
#                                       after that tag (see patch_line_state; others are skipped
#                                       with a warning) and changed since that tag; [] when <ref>
#                                       does not exist. Untagged extensions are never candidates
#   check-patch-line <ext> <ref>        prints the last tag of <ext>'s line at <ref>; dies when there
#                                       is none or <ext> is not in the state the update of `release`
#                                       left after it (its update failed: re-run that job)
#   patch-line-state <ext> <ref> <tag>  exit 0 when <ext> at <ref> is in the state the update of
#                                       `release` leaves after <tag>, 2 (reason on stdout) if not
#   plan <ext> <branch>                 key=value lines (for $GITHUB_OUTPUT) describing the release of
#                                       <ext> from the checked-out <branch> (main: minor, release:
#                                       patch): mode (minor|patch), build, version, tag, previous_tag,
#                                       release_branch (always "release"), next_branch_version,
#                                       next_version
#   plans <branch> [<ext>...]           JSON array of the plans of <ext>... on <branch>, each with
#                                       {extension}; fails when any plan fails
#
# Go clients have no version file: their release version is computed from the tags (the next
# minor of the last tag on main, the next patch of the line on the release branch, $GO_INITIAL_VERSION
# (default 0.1.0, like the extension template) for the first release).
set -euo pipefail
. "$(dirname "$0")/lib.sh"

GO_INITIAL_VERSION="${GO_INITIAL_VERSION:-0.1.0}"
VERSION_FILES_RE='(^|/)(pom\.xml|package\.json|package-lock\.json|pyproject\.toml|Cargo\.toml|Cargo\.lock|Directory\.Build\.props|operaton-etc\.sh|clients/php/src/Version\.php)$|(^|/)clients/ruby/(lib/operaton/external_task_client/version\.rb|Gemfile\.lock|example/Gemfile\.lock)$'

# release_version <version> [<build>]: the .pre suffix is the development form of the ruby build only
release_version() {
  local v="$1" build="${2:-}"
  v="${v%-SNAPSHOT}"
  v="$(echo "$v" | sed -E 's/\.dev[0-9]*$//')"
  if [ "$build" = ruby ]; then v="$(echo "$v" | sed -E 's/\.pre$//')"; fi
  [[ "$v" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "'$1' is not a SemVer version (x.y.z with an optional -SNAPSHOT/.devN suffix, .pre for the ruby build)"
  echo "$v"
}

split_version() { # <version> [<build>]; sets MAJOR MINOR PATCH
  local v
  v="$(release_version "$1" "${2:-}")"
  MAJOR="${v%%.*}"
  v="${v#*.}"
  MINOR="${v%%.*}"
  PATCH="${v#*.}"
}

next_patch() { split_version "$1" "${2:-}"; echo "$MAJOR.$MINOR.$((PATCH + 1))"; }
next_minor() { split_version "$1" "${2:-}"; echo "$MAJOR.$((MINOR + 1)).0"; }

dev_version() {
  local ext="$1" v build
  build="$(manifest_get "$ext" buildSystem)" || die "$ext: extension.yml has no 'buildSystem'"
  v="$(release_version "$2" "$build")"
  case "$build" in
    maven | npm | cargo | dotnet | bash | composer) echo "$v-SNAPSHOT" ;;
    python) echo "$v.dev0" ;;
    ruby) echo "$v.pre" ;;
    go) echo "" ;;
    *) die "$ext: unknown build '$build'" ;;
  esac
}

tag_name() { echo "$1/v$(release_version "$2")"; }

last_tag() {
  local ext="$1" line="${2:-}" pattern
  if [ -n "$line" ]; then pattern="$ext/v$line.*"; else pattern="$ext/v*"; fi
  git tag -l "$pattern" --sort=-v:refname | grep -E "^$ext/v[0-9]+\.[0-9]+\.[0-9]+$" | head -1 || true
}

# The released version recorded in the coordinates of <ext>/extension.yml at <ref> (empty when
# none is recorded): release-metadata.sh writes the same version into every coordinate.
released_version_at() {
  local v status
  v="$(ext_py released-version "$1" "$2" 2>/dev/null)" && status=0 || status=$?
  case "$status" in
    0) echo "$v" ;;
    3) ;; # not released yet, or a manifest from before the coordinates existed
    *) git cat-file -e "$2:$1/extension.yml" 2>/dev/null && die "$1: cannot read the released version at $2" ;;
  esac
}

# true when anything in <ext> differs between <tag> and <ref>, ignoring CHANGELOG.md, origin.yml
# (the record of the upstream a port follows), the extension's Maven Wrapper (mvnw, mvnw.cmd, .mvn/: a
# copy of the root wrapper that builds nothing into the released artifacts), the extension's own version in its build files
# (the release commit and the -SNAPSHOT bumps) and the released version recorded in its install
# metadata (extension.yml coordinates and the Markdown documentation, which main and the
# release branch advance after a later patch release) and the schema-only manifest keys (ext.py
# SCHEMA_ONLY_KEYS: a schema migration of the manifest alone releases nothing).
differs_from_tag() {
  local ext="$1" tag="$2" ref="$3" tag_version ref_version ref_released f from to
  tag_version="${tag##*/v}"
  ref_version="$(ext_py version-at "$ext" "$ref")" || die "$ext: cannot read its version at $ref"
  ref_released="$(released_version_at "$ext" "$ref")"
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    [ "$f" = "$ext/CHANGELOG.md" ] && continue
    [ "$f" = "$ext/origin.yml" ] && continue
    case "$f" in "$ext/mvnw" | "$ext/mvnw.cmd" | "$ext/.mvn/"*) continue ;; esac
    if [[ "$f" =~ $VERSION_FILES_RE ]]; then
      if git cat-file -e "$tag:$f" 2>/dev/null && git cat-file -e "$ref:$f" 2>/dev/null &&
        [ "$(git show "$tag:$f" | ext_py normalize "$tag_version")" = "$(git show "$ref:$f" | ext_py normalize "$ref_version")" ]; then
        continue
      fi
    elif [ "$f" = "$ext/extension.yml" ]; then
      # the schema-only keys (ext.py SCHEMA_ONLY_KEYS) always, the released version only when recorded
      if [ -n "$ref_released" ]; then from="$tag_version" to="$ref_released"; else from="" to=""; fi
      if git cat-file -e "$tag:$f" 2>/dev/null && git cat-file -e "$ref:$f" 2>/dev/null &&
        [ "$(git show "$tag:$f" | ext_py normalize-manifest "$from")" = "$(git show "$ref:$f" | ext_py normalize-manifest "$to")" ]; then
        continue
      fi
    elif [ -n "$ref_released" ] && [[ "$f" == *.md ]]; then
      if git cat-file -e "$tag:$f" 2>/dev/null && git cat-file -e "$ref:$f" 2>/dev/null &&
        [ "$(git show "$tag:$f" | ext_py normalize "$tag_version")" = "$(git show "$ref:$f" | ext_py normalize "$ref_released")" ]; then
        continue
      fi
    fi
    echo "  $f changed since $tag" >&2
    return 0
  done <<EOF
$(git diff --name-only "$tag" "$ref" -- "$ext")
EOF
  return 1
}

needs_release() {
  local ext="$1" ref="${2:-HEAD}" line="${3:-}" tag
  if ! git cat-file -e "$ref:$ext/extension.yml" 2>/dev/null; then
    warn "$ext has no extension.yml at $ref: not released"
    echo false
    return
  fi
  if [ -n "$line" ]; then
    tag="$(last_tag "$ext" "$line")"
  else
    # main: compare with the last minor release (x.y.0), the last tag made from main; patch tags
    # are made on the release branch and may contain fixes that reached main differently
    tag="$(git tag -l "$ext/v*.0" --sort=-v:refname | grep -E "^$ext/v[0-9]+\.[0-9]+\.0$" | head -1 || true)"
    [ -n "$tag" ] || tag="$(last_tag "$ext")"
  fi
  if [ -z "$tag" ]; then
    echo "$ext: no tag${line:+ for $line.x} yet" >&2
    echo true
  elif differs_from_tag "$ext" "$tag" "$ref"; then
    echo true
  else
    echo "$ext: unchanged since $tag" >&2
    echo false
  fi
}

# The patch line (major.minor) of <ext> at <ref>: from the version in its build file; Go clients
# have none, so the line of their highest tag (empty when untagged).
line_of() {
  local ext="$1" ref="${2:-HEAD}" v tag
  v="$(ext_py version-at "$ext" "$ref")" || die "$ext: cannot read its version at $ref"
  if [ -z "$v" ]; then
    git cat-file -e "$ref:$ext/go.mod" 2>/dev/null || die "$ext: no version in its build file at $ref"
    tag="$(last_tag "$ext")"
    [ -n "$tag" ] || return 0
    v="${tag##*/v}"
  fi
  split_version "$v" "$(manifest_get "$ext" buildSystem)" || die "$ext: cannot read its build system"
  echo "$MAJOR.$MINOR"
}

extensions_to_release() {
  local ref="${1:-HEAD}" ext exts out=""
  exts="$(list_extensions "$ref")" || die "cannot list the extensions at $ref"
  for ext in $exts; do
    if [ "$(needs_release "$ext" "$ref")" = true ]; then out="$out $ext"; fi
  done
  # shellcheck disable=SC2086
  json_array $out
}

# Whether <ext> at <ref> (the release branch) is in the state the update of `release` leaves after
# the release of <tag> (release-branch.sh: `sync` after a minor release, `bump` after a patch
# release). A release whose update of `release` failed or has not run leaves the extension as it
# was before (for example carried from main at the pre-release version), and a patch "of <tag>"
# built from that state would release other code than the tag's line. The check:
#   maven, npm, cargo, dotnet, bash, composer, ruby, python: the build file holds the next patch development version of <tag>
#     (connectors/s3/v0.1.0 -> 0.1.1-SNAPSHOT, python 0.1.1.dev0, ruby 0.1.1.pre);
#   go (no version file): its CHANGELOG.md is the one of <tag> (sync takes the folder from the
#     tag, bump takes the changelog from it, and every release commit adds a section to it).
# Exit 0 when it is, 2 with the reason on stdout when it is not; dies when it cannot tell.
patch_line_state() { # <ext> <ref> <tag>
  # runs in a command substitution, where errexit does not apply: every failure is handled here
  local ext="$1" ref="$2" tag="$3" have have_release want tag_log ref_log
  have="$(ext_py version-at "$ext" "$ref")" || die "$ext: cannot read its version at $ref"
  if [ -z "$have" ]; then
    git cat-file -e "$ref:$ext/go.mod" 2>/dev/null || die "$ext: no version in its build file at $ref"
    tag_log="$(git rev-parse -q --verify "$tag:$ext/CHANGELOG.md")" ||
      { echo "$tag has no $ext/CHANGELOG.md to compare with"; return 2; }
    ref_log="$(git rev-parse -q --verify "$ref:$ext/CHANGELOG.md")" ||
      { echo "it has no CHANGELOG.md at $ref (that of $tag expected)"; return 2; }
    [ "$tag_log" = "$ref_log" ] || { echo "its CHANGELOG.md at $ref is not the one of $tag"; return 2; }
    return 0
  fi
  want="$(next_patch "${tag##*/v}")" || die "$ext: cannot compute the next patch of $tag"
  have_release="$(release_version "$have" "$(manifest_get "$ext" buildSystem)")" || die "$ext: '$have' at $ref is not a SemVer version"
  if [ "$have_release" != "$want" ] || [ "$have" = "$want" ]; then
    echo "it holds $have at $ref, not the development version of $want (the next patch after $tag)"
    return 2
  fi
}

# Dies unless <ext> at <ref> has a tag of its line and is in the state the update of `release`
# leaves after that tag (patch_line_state). Prints the tag.
check_patch_line() { # <ext> <ref>
  local ext="$1" ref="$2" line tag reason status
  line="$(line_of "$ext" "$ref")" || die "$ext: cannot read its line on $ref"
  [ -n "$line" ] || die "$ext: never released, nothing to patch on $ref (release it from main first)"
  tag="$(last_tag "$ext" "$line")"
  [ -n "$tag" ] || die "$ext: no tag of its line $line.x, nothing to patch on $ref (release it from main first)"
  reason="$(patch_line_state "$ext" "$ref" "$tag")" && status=0 || status=$?
  case "$status" in
    0) echo "$tag" ;;
    2) die "$ext: $reason. The update of $RELEASE_BRANCH_NAME after the release of $tag failed or has not run: re-run the failed job 'Update release' of that Release run (Re-run failed jobs), then patch" ;;
    *) die "$ext: cannot check its state on $ref" ;;
  esac
}

# Every extension on the release branch (<ref>, default origin/release) that has a tag of its line,
# is in the state the update of `release` left after that tag (patch_line_state) and changed since:
# the extensions a patch release from the release branch releases. An extension with a tag of its
# line in any other state is skipped with a warning (its release's update of `release` failed).
patch_candidates() {
  local ref="${1:-origin/$RELEASE_BRANCH_NAME}" ext exts line tag reason status entries=""
  if ! git rev-parse -q --verify "$ref^{commit}" >/dev/null; then
    warn "$ref does not exist: no patch candidates"
    echo '[]'
    return
  fi
  exts="$(list_extensions "$ref")" || die "cannot list the extensions at $ref"
  for ext in $exts; do
    git cat-file -e "$ref:$ext/extension.yml" 2>/dev/null || continue
    [ -n "$(last_tag "$ext")" ] || continue # never released: carried on the branch, never patched
    line="$(line_of "$ext" "$ref")" || die "$ext: cannot read its line on $ref"
    tag="$(last_tag "$ext" "$line")"
    if [ -z "$tag" ]; then
      warn "ignoring $ext on $ref: it has no tag of its line $line.x"
      continue
    fi
    reason="$(patch_line_state "$ext" "$ref" "$tag")" && status=0 || status=$?
    case "$status" in
      0) ;;
      2)
        warn "skipping $ext on $ref: $reason. The update of $RELEASE_BRANCH_NAME after the release of $tag failed or has not run: re-run the failed job 'Update release' of that Release run"
        continue ;;
      *) die "$ext: cannot check its state on $ref" ;;
    esac
    if [ "$(needs_release "$ext" "$ref" "$line")" = true ]; then
      entries="$entries$(jq -cn --arg extension "$ext" --arg branch "$RELEASE_BRANCH_NAME" '{extension: $extension, branch: $branch}')
"
    fi
  done
  printf '%s' "$entries" | jq -cs .
}

plan() {
  local ext="$1" branch="$2" build mode line="" current version prev tag rbranch next_branch next_version=""
  [ -f "$ext/extension.yml" ] || die "$ext: extension.yml not found"
  build="$(manifest_get "$ext" buildSystem)" || die "$ext: extension.yml has no 'buildSystem'"
  case "$branch" in
    main) mode=minor ;;
    "$RELEASE_BRANCH_NAME")
      mode='patch'
      line="$(line_of "$ext" HEAD)" || die "$ext: cannot read its line on $branch"
      [ -n "$line" ] || die "$ext: never released, nothing to patch on $branch (release it from main first)"
      check_patch_line "$ext" HEAD >/dev/null ;;
    *) die "releases are planned only for main or $RELEASE_BRANCH_NAME, not '$branch'" ;;
  esac
  prev="$(last_tag "$ext" "$line")"
  [ "$mode" = minor ] || [ -n "$prev" ] ||
    die "$ext: no tag of its line $line.x, nothing to patch on $branch (release it from main first)"
  if [ "$build" = go ]; then
    if [ "$mode" = patch ]; then
      [ -n "$prev" ] || die "$ext: no tag for $line.x, cannot compute the next patch"
      version="$(next_patch "${prev##*/v}")"
    elif [ -n "$prev" ]; then
      version="$(next_minor "${prev##*/v}")"
    else
      version="$GO_INITIAL_VERSION"
    fi
  else
    current="$(ext_py version "$ext")" || die "$ext: cannot read the version"
    version="$(release_version "$current" "$build")"
    if [ "$mode" = patch ]; then
      split_version "$version" "$build"
      [ "$MAJOR.$MINOR" = "$line" ] || die "$ext: version $current on $branch is not in the $line line"
    fi
  fi
  tag="$(tag_name "$ext" "$version")"
  if git rev-parse --verify --quiet "refs/tags/$tag" >/dev/null; then
    die "$ext: tag $tag already exists; set the next version on $branch first"
  fi
  rbranch="$RELEASE_BRANCH_NAME"
  next_branch="$(dev_version "$ext" "$(next_patch "$version")")"
  [ "$mode" = patch ] || next_version="$(dev_version "$ext" "$(next_minor "$version")")"
  echo "mode=$mode"
  echo "build=$build"
  echo "version=$version"
  echo "tag=$tag"
  echo "previous_tag=$prev"
  echo "release_branch=$rbranch"
  echo "next_branch_version=$next_branch"
  echo "next_version=$next_version"
}

# JSON array of the plans of <ext>... on <branch>, each with {extension}. Fails when any plan fails:
# a plan computed inside a loop in a command substitution would otherwise drop out silently.
plans() {
  local branch="$1" ext out json all='[]'
  shift
  for ext in "$@"; do
    out="$(plan "$ext" "$branch")" || die "$ext: no release plan on $branch"
    json="$(printf '%s\n' "$out" | jq -R 'capture("^(?<k>[a-z_]+)=(?<v>.*)$") | {(.k): .v}' |
      jq -cs --arg extension "$ext" 'add + {extension: $extension}')" || die "$ext: cannot read the release plan"
    all="$(jq -c --argjson p "$json" '. + [$p]' <<<"$all")" || die "$ext: cannot collect the release plan"
  done
  echo "$all"
}

[ $# -ge 1 ] || die "usage: $0 <command> [args] (see the header of this script)"
CMD="$1"
shift
case "$CMD" in
  release-version | next-patch | next-minor) ;;
  *) cd_repo_root ;;
esac
case "$CMD:$#" in
  version:1) ext_py version "$1" ;;
  release-version:1 | release-version:2) release_version "$@" ;;
  next-patch:1) next_patch "$1" ;;
  next-minor:1) next_minor "$1" ;;
  dev-version:2) dev_version "$1" "$2" ;;
  tag:2) tag_name "$1" "$2" ;;
  line:1 | line:2) line_of "$@" ;;
  last-tag:1 | last-tag:2) last_tag "$@" ;;
  needs-release:1 | needs-release:2 | needs-release:3) needs_release "$@" ;;
  extensions-to-release:0 | extensions-to-release:1) extensions_to_release "$@" ;;
  patch-candidates:0 | patch-candidates:1) patch_candidates "$@" ;;
  check-patch-line:2) check_patch_line "$1" "$2" ;;
  patch-line-state:3) patch_line_state "$1" "$2" "$3" ;;
  plan:2) plan "$1" "$2" ;;
  plans:*) [ $# -ge 1 ] || die "usage: $0 plans <branch> [<ext>...]"; plans "$@" ;;
  *) die "unknown command or wrong number of arguments: $CMD $*" ;;
esac
