#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# The update of `release` after a run of release.yml, made locally; nothing is pushed here. The job
# "Update release" of release.yml pushes the result, and the dry run of release-extension.yml runs
# it for its one extension. See docs/conventions/repository-design.md#release.
#
# Usage: release-branch.sh <mode> <plans-json> <targets-json> <start-point>
#
#   <mode>          minor, patch or patch-all (the `mode` output of release-targets.sh)
#   <plans-json>    minor: the plans ([{extension, tag, next_branch_version, ...}])
#   <targets-json>  patch, patch-all: the targets ([{extension, branch: "release"}])
#   <start-point>   the release branch to start from (origin/release); empty when the remote has no
#                   `release` yet: a minor release then starts it from the first released tag
#
# Checks out `release` at <start-point> and applies, one commit per extension, one after the other:
#   minor:            for every plan whose tag exists, release-git.sh sync (the extension's folder
#                     from the tag at its next patch development version, the shared tree from the
#                     tag);
#   patch, patch-all: for every target whose patch tag exists, release-git.sh bump (its next patch
#                     development version and the released version in its install metadata).
# The released extensions are recognised by their finished releases (release_finished in lib.sh:
# the tag and, in release.yml, its GitHub release), as prepare-main.sh does: an extension
# whose release failed or was skipped has no tag and is left as it is (with a notice). So the script
# is idempotent: a retry after a rejected push, and "Re-run failed jobs" of the release run, apply it
# again on the refetched branch and produce the same tree.
#
# Prints key=value lines on stdout: push=true|false (whether there is anything to push to
# `release`) and released=<ext@version ...>.
set -euo pipefail
. "$(dirname "$0")/lib.sh"

[ $# -eq 4 ] || die "usage: $0 <mode> <plans-json> <targets-json> <start-point>"
MODE="$1"
PLANS="$2"
TARGETS="$3"
START="$4"
GIT_STEPS="$SCRIPTS_DIR/release-git.sh"
INFO="$SCRIPTS_DIR/release-info.sh"
cd_repo_root


no_duplicates() { # <json array of objects with .extension>
  local dups
  dups="$(jq -r '[.[].extension] | group_by(.) | map(select(length > 1) | .[0]) | join(" ")' <<<"$1")" ||
    die "cannot read the extensions of the run"
  # one run releases an extension once (minor and patch releases are separate modes): two
  # updates of one extension in one run would make the second replace the first
  [ -z "$dups" ] || die "the run lists these extensions more than once: $dups"
}

RELEASED=""
APPLIED=0
case "$MODE" in
  minor)
    no_duplicates "$PLANS"
    ROWS="$(jq -r '.[] | [.extension, .tag, .next_branch_version] | join("|")' <<<"$PLANS")" ||
      die "cannot read the release plans"
    if [ -n "$START" ]; then
      git rev-parse -q --verify "$START^{commit}" >/dev/null || die "$START does not exist"
      git checkout -q -B "$RELEASE_BRANCH_NAME" "$START"
    fi
    # fd 3: the steps below must not read the rows from stdin
    while IFS='|' read -r -u 3 EXT TAG NEXT; do
      [ -n "$EXT" ] || continue
      if ! release_finished "$TAG"; then
        echo "::notice::$TAG has no finished release (no tag, or no GitHub release yet): $EXT was not released, $RELEASE_BRANCH_NAME is left unchanged for it" >&2
        continue
      fi
      # the first released extension starts `release` from its tag when the remote has none
      if [ -z "$START" ] && [ "$APPLIED" -eq 0 ]; then FROM="$TAG"; else FROM=HEAD; fi
      "$GIT_STEPS" sync "$EXT" "$TAG" "$FROM" "$NEXT"
      APPLIED=$((APPLIED + 1))
      RELEASED="$RELEASED $EXT@${TAG##*/v}"
    done 3<<<"$ROWS"
    ;;
  patch | patch-all)
    no_duplicates "$TARGETS"
    [ -n "$START" ] || die "$RELEASE_BRANCH_NAME does not exist on the remote: there is nothing to patch"
    git rev-parse -q --verify "$START^{commit}" >/dev/null || die "$START does not exist"
    ROWS="$(jq -r '.[] | [.extension, .branch] | join("|")' <<<"$TARGETS")" || die "cannot read the release targets"
    git checkout -q -B "$RELEASE_BRANCH_NAME" "$START"
    while IFS='|' read -r -u 3 EXT BRANCH; do
      [ -n "$EXT" ] || continue
      [ "$BRANCH" = "$RELEASE_BRANCH_NAME" ] || die "$EXT: a patch target is released from $RELEASE_BRANCH_NAME, not '$BRANCH'"
      VERSION="$("$INFO" version "$EXT")" || die "$EXT: cannot read its version on $RELEASE_BRANCH_NAME"
      if [ -n "$VERSION" ]; then
        # the patch the run released is the release form of the version on the branch (its plan)
        BUILD="$(ext_py manifest "$EXT" buildSystem)" || die "$EXT: cannot read its build system"
        RELEASE_VERSION="$("$INFO" release-version "$VERSION" "$BUILD")" || die "$EXT: '$VERSION' is not a SemVer version"
        TAG="$("$INFO" tag "$EXT" "$RELEASE_VERSION")" || die "$EXT: cannot compute its tag"
        if ! release_finished "$TAG"; then
          echo "::notice::$TAG has no finished release: $EXT was not released (or $RELEASE_BRANCH_NAME already holds its next version), left unchanged" >&2
          continue
        fi
        NEXT="$("$INFO" dev-version "$EXT" "$("$INFO" next-patch "$RELEASE_VERSION")")" ||
          die "$EXT: cannot compute its next patch development version"
      else
        # Go: no version file; the newest tag of its line (bump is a no-op when the branch already
        # records it, so a target the run did not release changes nothing)
        LINE="$("$INFO" line "$EXT" HEAD)" || die "$EXT: cannot read its line on $RELEASE_BRANCH_NAME"
        TAG="$("$INFO" last-tag "$EXT" "$LINE")"
        [ -n "$TAG" ] || die "$EXT: no tag of its line ${LINE:-?}.x"
        if ! release_finished "$TAG"; then
          echo "::notice::$TAG has no finished release: $EXT was not released, left unchanged" >&2
          continue
        fi
        NEXT=""
      fi
      "$GIT_STEPS" bump "$EXT" "$TAG" "$RELEASE_BRANCH_NAME" HEAD "$NEXT"
      APPLIED=$((APPLIED + 1))
      RELEASED="$RELEASED $EXT@${TAG##*/v}"
    done 3<<<"$ROWS"
    ;;
  *) die "unknown mode '$MODE' (minor, patch or patch-all)" ;;
esac

if [ "$APPLIED" -eq 0 ]; then
  PUSH=false
elif [ -z "$START" ]; then
  PUSH=true # creates `release`
elif [ "$(git rev-parse HEAD)" != "$(git rev-parse "$START^{commit}")" ]; then
  PUSH=true
else
  PUSH=false
fi
echo "push=$PUSH"
echo "released=${RELEASED# }"
