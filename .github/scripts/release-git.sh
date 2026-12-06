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
#
# The commit author is github-actions[bot] unless git user.name / user.email are configured.
set -euo pipefail
. "$(dirname "$0")/lib.sh"

cd_repo_root
SCRIPTS=.github/scripts

git config user.name >/dev/null 2>&1 || git config user.name "github-actions[bot]"
git config user.email >/dev/null 2>&1 || git config user.email "41898282+github-actions[bot]@users.noreply.github.com"

stage_extension() { # stage the version files, the install metadata and the changelog of <ext>
  git add -u -- "$1" README.md .operaton-starter.yml
  [ ! -f "$1/CHANGELOG.md" ] || git add -- "$1/CHANGELOG.md"
}

# The index entries (git ls-tree format) of the synced release tree, see `sync` above.
sync_entries() { # <ext> <tag>
  local ext="$1" tag="$2" head_tree tag_tree branch_exts entry path rest folder
  head_tree="$(git ls-tree -r HEAD)" || die "cannot list the tree of HEAD"
  tag_tree="$(git ls-tree -r "$tag")" || die "cannot list the tree of $tag"
  [ -n "$tag_tree" ] || die "$tag has an empty tree"
  branch_exts=" $(list_extensions HEAD | tr '\n' ' ') "
  # extension folders on the branch, except <ext>
  while IFS= read -r entry; do
    [ -n "$entry" ] || continue
    path="${entry#*$'\t'}"
    case "$path" in \"*) die "cannot sync the path $path (quoted by git)" ;; esac
    is_extension_path "$path" || continue
    case "$path" in "$ext"/*) continue ;; esac
    printf '%s\n' "$entry"
  done <<<"$head_tree"
  # from the tag: the shared tree, <ext>, and the extension folders the branch does not have
  while IFS= read -r entry; do
    path="${entry#*$'\t'}"
    case "$path" in \"*) die "cannot sync the path $path (quoted by git)" ;; esac
    if is_extension_path "$path"; then
      rest="${path#*/}"
      folder="${path%%/*}/${rest%%/*}"
      [ "$folder" = "$ext" ] || [[ "$branch_exts" != *" $folder "* ]] || continue
    fi
    printf '%s\n' "$entry"
  done <<<"$tag_tree"
}

is_extension_path() { [[ "$1" =~ ^(plugins|connectors|clients)/[^/]+/ ]]; }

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
    INDEX="$(mktemp)"
    rm -f "$INDEX" # git creates the index file; an empty file is not a valid index
    ENTRIES="$(sync_entries "$EXT" "$TAG")" || die "cannot compute the tree of $RELEASE_BRANCH_NAME"
    printf '%s\n' "$ENTRIES" | GIT_INDEX_FILE="$INDEX" git update-index --index-info ||
      { rm -f "$INDEX"; die "cannot build the tree of $RELEASE_BRANCH_NAME"; }
    TREE="$(GIT_INDEX_FILE="$INDEX" git write-tree)" || { rm -f "$INDEX"; die "cannot write the tree of $RELEASE_BRANCH_NAME"; }
    rm -f "$INDEX"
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
