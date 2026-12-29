#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Usage: prepare-main.sh <plans-json> [<targets-json>]
#
# After a release, on the checked-out main, as one commit (nothing is pushed):
#   - every released extension's install metadata records its newest released version
#     (release-metadata.sh --if-newer: extension.yml coordinates, its documentation, the README.md
#     catalog), for minor and patch releases alike;
#   - minor releases (<plans-json>): the extension moves to its next minor development version and
#     its CHANGELOG.md is copied from the release tag. (Dependabot covers the single release branch
#     with static entries in .github/dependabot.yml: nothing to add per release.)
# Used by release.yml and, with local tags, by the manual release check (release-check.yml).
#
# <plans-json> is the `plans` output of the release detection: one object per extension with
# extension, tag, version and next_version ([] for patch releases).
# <targets-json> is its `targets` output ({extension, branch}); for a patch release the newest tag
# of the extension is its released version. An extension whose tag does not exist is skipped with
# a warning. Sets `commit=true` in $GITHUB_OUTPUT when a commit was made. Needs git's user.name and
# user.email.
set -euo pipefail
. "$(dirname "$0")/lib.sh"

[ $# -eq 1 ] || [ $# -eq 2 ] || die "usage: $0 <plans-json> [<targets-json>]"
PLANS="$1"
TARGETS="${2:-[]}"
cd_repo_root

record_released() { # <ext> <version>: the install metadata on main, only forward
  .github/scripts/release-metadata.sh "$1" "$2" --if-newer >/dev/null
  git add -u -- "$1" README.md .operaton-starter.yml
}

PREPARED=""
for row in $(echo "$PLANS" | jq -r '.[] | [.extension, .tag, .version, .next_version] | join("|")'); do
  IFS='|' read -r EXT TAG VERSION NEXT <<< "$row"
  if ! release_finished "$TAG"; then
    echo "::warning::$TAG has no finished release (no tag, or no GitHub release): $EXT was not released, main is left unchanged for it"
    continue
  fi
  if [ ! -f "$EXT/extension.yml" ]; then
    echo "::warning::$EXT no longer exists on main"
    continue
  fi
  if [ -n "$NEXT" ]; then
    CURRENT="$(.github/scripts/release-info.sh version "$EXT")"
    BUILD="$(python3 .github/scripts/ext.py manifest "$EXT" buildSystem)" || { echo "::error::$EXT: cannot read its build system"; exit 1; }
    CURRENT_RELEASE="$(.github/scripts/release-info.sh release-version "$CURRENT" "$BUILD")"
    # only move forward: main may already hold a higher (e.g. major) version
    if [ "$(printf '%s\n%s\n' "$CURRENT_RELEASE" "$VERSION" | sort -V | tail -1)" = "$VERSION" ]; then
      .github/scripts/set-version.sh "$EXT" "$NEXT" >/dev/null
    else
      echo "$EXT: main holds $CURRENT, newer than $VERSION; version left as is"
    fi
  fi
  if git cat-file -e "$TAG:$EXT/CHANGELOG.md" 2>/dev/null; then
    git checkout -q "$TAG" -- "$EXT/CHANGELOG.md"
  fi
  record_released "$EXT" "$VERSION"
  git add -u -- "$EXT"
  [ ! -f "$EXT/CHANGELOG.md" ] || git add -- "$EXT/CHANGELOG.md"
  PREPARED="$PREPARED $EXT@$VERSION"
done

# patch releases: the newest tag of each released extension (the release jobs pushed them)
for row in $(echo "$TARGETS" | jq -r '.[] | select(.branch != "main") | .extension'); do
  EXT="$row"
  if [ ! -f "$EXT/extension.yml" ]; then
    echo "::warning::$EXT no longer exists on main"
    continue
  fi
  TAG="$(git tag --list "$EXT/v*" | sort -V | tail -1)"
  if [ -z "$TAG" ]; then
    echo "::warning::$EXT has no release tag: main is left unchanged for it"
    continue
  fi
  record_released "$EXT" "${TAG##*/v}"
  PREPARED="$PREPARED $EXT@${TAG##*/v}"
done

if git diff --cached --quiet; then
  echo "Nothing to commit on main"
  exit 0
fi
git commit -q -m "chore(release): prepare next development versions" -m "Released:$PREPARED"
[ -z "${GITHUB_OUTPUT:-}" ] || echo "commit=true" >> "$GITHUB_OUTPUT"
git show --stat HEAD
