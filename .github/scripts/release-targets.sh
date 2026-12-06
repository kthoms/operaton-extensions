#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# What a run of release.yml releases. See docs/conventions/repository-design.md#release.
#
# Usage: release-targets.sh <event> <ref> <extension> <patch-release-all> [<remote>]
#
#   <event>              workflow_dispatch (anything else is refused)
#   <ref>                the ref the run was started on (github.ref, e.g. refs/heads/main)
#   <extension>          extension path (connectors/kafka) or empty for all
#   <patch-release-all>  true or false
#   <remote>             remote holding the release branches (default origin)
#
# Run from a checkout of <ref> with all branches and tags fetched. Prints key=value lines for
# $GITHUB_OUTPUT:
#
#   mode=minor      on main: <extension>, or every extension changed since its last tag
#   mode=patch      on release/<kinds>/<name>/<major>.<minor>.x: that extension (<extension>
#                   empty or equal to it)
#   mode=patch-all  "Patch Release All" (on main; the monthly schedule dispatches it): every release branch
#                   with changes since the last tag of its line; <extension> must be empty
#   targets=<JSON array of {extension, branch}>
#   plans=<JSON array of release-info.sh plans with {extension}> (minor only, else [])
#
# Any other combination is refused: releases run only from main or the extension's release branch.
set -euo pipefail
. "$(dirname "$0")/lib.sh"

[ $# -ge 4 ] && [ $# -le 5 ] || die "usage: $0 <event> <ref> <extension> <patch-release-all> [<remote>]"
EVENT="$1"
REF="$2"
EXT="${3%/}"
PATCH_ALL="$4"
REMOTE="${5:-origin}"
INFO="$(cd "$(dirname "$0")" && pwd)/release-info.sh"
EXT_RE='^(plugins|connectors|clients)/[a-z0-9]+(-[a-z0-9]+)*$'
RELEASE_BRANCH_RE='^release/(plugins|connectors|clients)/[a-z0-9]+(-[a-z0-9]+)*/[0-9]+\.[0-9]+\.x$'
cd_repo_root

case "$PATCH_ALL" in true | false) ;; *) die "patch-release-all must be true or false, got '$PATCH_ALL'" ;; esac
# [[ =~ ]] matches the whole value: a grep would accept a value whose second line is an extension path
[ -z "$EXT" ] || [[ "$EXT" =~ $EXT_RE ]] || die "the extension input is not an extension path (<kinds>/<name>, e.g. connectors/kafka)"

BRANCH="${REF#refs/heads/}"
[ "$BRANCH" != "$REF" ] || die "releases run from a branch, got '$REF'"

# The schedule does not come here: it dispatches Patch Release All on main (release.yml, job schedule).
if [ "$EVENT" != workflow_dispatch ]; then
  die "release.yml detects targets only on workflow_dispatch (the schedule dispatches one on main), got '$EVENT'"
elif [ "$PATCH_ALL" = true ]; then
  [ "$BRANCH" = main ] || die "Patch Release All runs from main, got '$BRANCH'"
  [ -z "$EXT" ] || die "Patch Release All releases every release branch: leave the extension empty (got '$EXT')"
  MODE='patch-all'
elif [ "$BRANCH" = main ]; then
  MODE='minor'
elif [[ "$BRANCH" =~ $RELEASE_BRANCH_RE ]]; then
  rest="${BRANCH#release/}"
  BRANCH_EXT="${rest%/*}"
  [ -z "$EXT" ] || [ "$EXT" = "$BRANCH_EXT" ] ||
    die "'$BRANCH' is the release branch of $BRANCH_EXT, not of $EXT: run from release/$EXT/<major>.<minor>.x or main"
  EXT="$BRANCH_EXT"
  MODE='patch'
else
  die "releases run only from main or an extension's release branch (release/<kinds>/<name>/<major>.<minor>.x), got '$BRANCH'"
fi

PLANS='[]'
case "$MODE" in
  minor)
    if [ -n "$EXT" ]; then
      [ -f "$EXT/extension.yml" ] || die "'$EXT' is not an extension on main"
      CHANGED="$("$INFO" needs-release "$EXT" HEAD)" || die "$EXT: cannot tell whether it changed since its last release"
      [ "$CHANGED" = true ] || die "$EXT: nothing to release, unchanged since its last release"
      EXTENSIONS="$(json_array "$EXT")"
    else
      EXTENSIONS="$("$INFO" extensions-to-release HEAD)"
    fi
    TARGETS="$(echo "$EXTENSIONS" | jq -c '[.[] | {extension: ., branch: "main"}]')"
    PLAN_EXTS=(); while IFS= read -r ext; do PLAN_EXTS+=("$ext"); done < <(echo "$EXTENSIONS" | jq -r '.[]')
    PLANS="$("$INFO" plans main ${PLAN_EXTS[@]+"${PLAN_EXTS[@]}"})"
    ;;
  patch)
    [ -f "$EXT/extension.yml" ] || die "'$EXT' has no extension.yml on $BRANCH"
    LINE="${BRANCH##*/}"
    CHANGED="$("$INFO" needs-release "$EXT" HEAD "${LINE%.x}")" || die "$EXT: cannot tell whether $BRANCH changed since its last release"
    [ "$CHANGED" = true ] || die "$EXT: nothing to release on $BRANCH, unchanged since the last tag of ${LINE%.x}"
    TARGETS="$(jq -cn --arg extension "$EXT" --arg branch "$BRANCH" '[{extension: $extension, branch: $branch}]')"
    ;;
  patch-all)
    TARGETS="$("$INFO" patch-candidates "$REMOTE")"
    ;;
esac

echo "mode=$MODE"
echo "targets=$TARGETS"
echo "plans=$PLANS"
