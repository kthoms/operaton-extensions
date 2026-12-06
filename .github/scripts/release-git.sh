#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# The local git steps of an extension release (release-extension.yml). Nothing is pushed here:
# the workflow pushes the tag and the release branch only when it is not a dry run.
#
# Usage: release-git.sh <command> [args]
#
#   prepare <ext> <version> <previous-tag-or-empty> <release-notes-file>
#       Detach HEAD, set the release version, record it as the released version in the install
#       metadata (release-metadata.sh: extension.yml coordinates, the extension's documentation,
#       the README.md catalog) and write the changelog (CHANGELOG.md and the JReleaser release
#       notes).
#   commit-tag <ext> <version> <tag>
#       Commit the release version ("chore(release): release <ext> <version>") on the detached
#       HEAD and create the annotated tag.
#   bump <ext> <tag> <branch> <start-point> <next-version>
#       After a patch release: check out <branch> (release) at <start-point> (origin/release), set
#       <next-version>, record the released version of <tag> in the install metadata (the branch
#       does not have the release commit), take CHANGELOG.md from <tag> and commit
#       "chore(release): prepare <ext> <next-version>". Prints nothing to commit for Go clients
#       other than the changelog.
#   sync <ext> <tag> <start-point> <next-version>
#       After a minor release from main: check out the release branch at <start-point>
#       (origin/release, or <tag> when the branch does not exist yet) and make its tree
#         - <ext>'s folder from <tag>, set to <next-version> (the next patch development version),
#         - everything outside the extension folders (plugins/*/, connectors/*/, clients/*/) from
#           <tag>: parent/, compatibility/, the root and aggregator POMs, .github/, docs/, ...
#           (files deleted at <tag> are deleted),
#         - every extension folder that exists at <tag> but not on the branch, from <tag>
#           (carried, unreleased, until its own first release),
#         - every other extension folder as it is on the branch (their patch lines);
#       regenerate the catalog (README.md, .operaton-starter.yml) from the manifests and commit
#       "chore(release): <ext> <version> on release (next <next-version>)". Idempotent: a retry
#       after a rejected push runs it again on the refetched branch.
#       When <ext>'s folder on the branch differs from the last tag of the older line it holds
#       (patch commits or Dependabot updates never released), a warning names the extension and
#       the commits: the sync replaces them, a new minor ends the patches of the older line.
#
# The commit author is github-actions[bot] unless git user.name / user.email are configured.
# The helper scripts come from this script's own folder (release-branch.sh runs a copy taken from
# the run's commit while the work tree moves to `release`); tools/generate-catalog.py comes from
# the work tree, because the catalog belongs to the tree it is generated for.
set -euo pipefail
. "$(dirname "$0")/lib.sh"

cd_repo_root
SCRIPTS="$SCRIPTS_DIR"

git config user.name >/dev/null 2>&1 || git config user.name "github-actions[bot]"
git config user.email >/dev/null 2>&1 || git config user.email "41898282+github-actions[bot]@users.noreply.github.com"

stage_extension() { # stage the version files, the install metadata and the changelog of <ext>
  git add -u -- "$1" README.md .operaton-starter.yml
  [ ! -f "$1/CHANGELOG.md" ] || git add -- "$1/CHANGELOG.md"
}

# Writes the index entries of the synced release tree to stdout, NUL-terminated (the format of
# `git ls-tree -r -z`, read back by `git update-index -z --index-info`), see `sync` above. With -z
# git never quotes a path, so any file name (non-ASCII, spaces, tabs) is carried as it is; the
# trees go through files in <work-dir> because a command substitution drops NUL bytes.
sync_entries() { # <ext> <tag> <work-dir>
  local ext="$1" tag="$2" dir="$3" branch_exts=" " entry path folder
  git ls-tree -r -z HEAD > "$dir/head" || die "cannot list the tree of HEAD"
  git ls-tree -r -z "$tag" > "$dir/tag" || die "cannot list the tree of $tag"
  [ -s "$dir/tag" ] || die "$tag has an empty tree"
  # extension folders on the branch, except <ext>
  while IFS= read -r -d '' entry; do
    path="${entry#*$'\t'}" # "<mode> <type> <object>\t<path>": the metadata holds no tab
    is_extension_path "$path" || continue
    folder="$(extension_folder "$path")"
    [[ "$branch_exts" == *" $folder "* ]] || branch_exts="$branch_exts$folder "
    [ "$folder" != "$ext" ] || continue
    printf '%s\0' "$entry"
  done < "$dir/head"
  # from the tag: the shared tree, <ext>, and the extension folders the branch does not have
  while IFS= read -r -d '' entry; do
    path="${entry#*$'\t'}"
    if is_extension_path "$path"; then
      folder="$(extension_folder "$path")"
      [ "$folder" = "$ext" ] || [[ "$branch_exts" != *" $folder "* ]] || continue
    fi
    printf '%s\0' "$entry"
  done < "$dir/tag"
}

is_extension_path() { [[ "$1" =~ ^(plugins|connectors|clients)/[^/]+/ ]]; }

extension_folder() { # plugins/x/src/A.java -> plugins/x
  local rest="${1#*/}"
  echo "${1%%/*}/${rest%%/*}"
}

# Warns when <ext>'s folder on the checked-out release branch holds work that was never released
# and that the sync to <tag> replaces: the folder differs from the last tag of the older line it
# holds (unreleased patch commits, Dependabot updates, or an earlier failed update of `release`).
warn_discarded() { # <ext> <tag>
  local ext="$1" tag="$2" status prev line changed commits
  git cat-file -e "HEAD:$ext/extension.yml" 2>/dev/null || return 0 # not on the branch yet
  # already synced to <tag> (a re-run): nothing is replaced
  "$SCRIPTS/release-info.sh" patch-line-state "$ext" HEAD "$tag" >/dev/null && status=0 || status=$?
  [ "$status" -ne 0 ] || return 0
  [ "$status" -eq 2 ] || die "$ext: cannot check its state on $RELEASE_BRANCH_NAME"
  # the tag released before <tag> (version order): the newest of the line the branch holds
  prev="$(git tag -l "$ext/v*" --sort=v:refname | grep -E "^$ext/v[0-9]+\.[0-9]+\.[0-9]+$" |
    awk -v t="$tag" '$0 == t { print p; exit } { p = $0 }')" || die "$ext: cannot list its tags"
  [ -n "$prev" ] || return 0 # <tag> is its first release: the branch only carried it
  line="$(echo "${prev##*/v}" | cut -d. -f1-2)"
  changed="$("$SCRIPTS/release-info.sh" needs-release "$ext" HEAD "$line")" ||
    die "$ext: cannot tell whether it changed on $RELEASE_BRANCH_NAME since $prev"
  [ "$changed" = true ] || return 0
  commits="$(git log --oneline "$prev..HEAD" -- "$ext" | tr '\n' ';')" ||
    die "$ext: cannot list its commits since $prev"
  warn "$ext on $RELEASE_BRANCH_NAME differs from $prev and is replaced by $tag: unreleased work on its $line.x line is discarded (a new minor ends the patches of the older line). Commits ($prev..$RELEASE_BRANCH_NAME): ${commits:-none}"
}

tag_version() { # connectors/s3/v0.1.0 -> 0.1.0
  case "$1" in
    */v[0-9]*) echo "${1##*/v}" ;;
    *) die "'$1' is not an extension release tag (<kinds>/<name>/v<version>)" ;;
  esac
}

case "${1:-}:$#" in
  prepare:5)
    EXT="$2" VERSION="$3" PREV="$4" NOTES="$5"
    git checkout -q --detach
    "$SCRIPTS/set-version.sh" "$EXT" "$VERSION" >/dev/null
    "$SCRIPTS/release-metadata.sh" "$EXT" "$VERSION" >/dev/null
    "$SCRIPTS/changelog.sh" "$EXT" "$PREV" "$VERSION" "$NOTES"
    ;;
  commit-tag:4)
    EXT="$2" VERSION="$3" TAG="$4"
    [ -z "$(git symbolic-ref -q HEAD || true)" ] || die "HEAD is not detached; run 'prepare' first"
    stage_extension "$EXT"
    git commit -q -m "chore(release): release $EXT $VERSION"
    git tag -a "$TAG" -m "$EXT $VERSION"
    echo "tagged $TAG at $(git rev-parse --short HEAD)" >&2
    ;;
  bump:6)
    EXT="$2" TAG="$3" BRANCH="$4" START="$5" NEXT="$6"
    git checkout -q -B "$BRANCH" "$START"
    [ -z "$NEXT" ] || "$SCRIPTS/set-version.sh" "$EXT" "$NEXT" >/dev/null
    "$SCRIPTS/release-metadata.sh" "$EXT" "$(tag_version "$TAG")" --if-newer >/dev/null
    if git cat-file -e "$TAG:$EXT/CHANGELOG.md" 2>/dev/null; then
      git checkout -q "$TAG" -- "$EXT/CHANGELOG.md"
    fi
    stage_extension "$EXT"
    if git diff --cached --quiet; then
      echo "$BRANCH: nothing to commit for $EXT" >&2
    else
      git commit -q -m "chore(release): prepare $EXT ${NEXT:-after $TAG}"
      echo "$BRANCH: prepared $EXT ${NEXT:-after $TAG}" >&2
    fi
    ;;
  sync:5)
    EXT="$2" TAG="$3" START="$4" NEXT="$5"
    VERSION="$(tag_version "$TAG")"
    git rev-parse -q --verify "refs/tags/$TAG" >/dev/null || die "tag $TAG does not exist"
    git checkout -q -B "$RELEASE_BRANCH_NAME" "$START"
    warn_discarded "$EXT" "$TAG"
    WORK="$(mktemp -d)" || die "cannot create a temporary folder"
    trap 'rm -rf "$WORK"' EXIT
    sync_entries "$EXT" "$TAG" "$WORK" > "$WORK/entries"
    # $WORK/index does not exist yet: git creates it (an empty file is not a valid index)
    GIT_INDEX_FILE="$WORK/index" git update-index -z --index-info < "$WORK/entries" ||
      die "cannot build the tree of $RELEASE_BRANCH_NAME"
    TREE="$(GIT_INDEX_FILE="$WORK/index" git write-tree)" || die "cannot write the tree of $RELEASE_BRANCH_NAME"
    # move the index and the working tree from HEAD to the synced tree (fails on local changes)
    git read-tree -m -u HEAD "$TREE"
    [ -z "$NEXT" ] || "$SCRIPTS/set-version.sh" "$EXT" "$NEXT" >/dev/null
    python3 tools/generate-catalog.py >&2
    git add -u -- "$EXT" README.md .operaton-starter.yml
    if git diff --cached --quiet; then
      echo "$RELEASE_BRANCH_NAME: nothing to commit for $EXT" >&2
    else
      git commit -q -m "chore(release): $EXT $VERSION on $RELEASE_BRANCH_NAME${NEXT:+ (next $NEXT)}"
      echo "$RELEASE_BRANCH_NAME: $EXT $VERSION${NEXT:+, next $NEXT}" >&2
    fi
    ;;
  *) die "usage: $0 prepare <ext> <version> <previous-tag> <notes-file> | commit-tag <ext> <version> <tag> | bump <ext> <tag> <branch> <start-point> <next-version> | sync <ext> <tag> <start-point> <next-version>" ;;
esac
