#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# What a run of release.yml releases. See docs/conventions/repository-design.md#release.
#
# Usage: release-targets.sh <event> <ref> <extension> <patch-release-all> [<remote>]
#
#   <event>              workflow_dispatch or schedule
#   <ref>                the ref the run was started on (github.ref, e.g. refs/heads/main)
#   <extension>          extension path (connectors/kafka) or empty for all
#   <patch-release-all>  true or false
#   <remote>             remote holding the release branch (default origin)
#
# Run from a checkout of <ref> with all branches and tags fetched. Prints key=value lines for
# $GITHUB_OUTPUT:
#
#   mode=minor      on main: <extension>, or every extension changed since its last tag
#   mode=patch      on release: <extension> (refused when it has no tag of its line or no changes
#                   since that tag), or every patch candidate on release when <extension> is empty
#   mode=patch-all  "Patch Release All" (on main) or the monthly schedule: every patch candidate on
#                   <remote>/release; <extension> must be empty
#   targets=<JSON array of {extension, branch}>
#   plans=<JSON array of release-info.sh plans with {extension}> (minor only, else [])
#
# A patch candidate is an extension on release that has a tag of its line (the major.minor of the
# version in its build file; Go: of its highest tag) and changed since that tag
# (release-info.sh patch-candidates). Any other combination is refused: releases run only from
# main or release.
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
cd_repo_root

case "$PATCH_ALL" in true | false) ;; *) die "patch-release-all must be true or false, got '$PATCH_ALL'" ;; esac
# [[ =~ ]] matches the whole value: a grep would accept a value whose second line is an extension path
[ -z "$EXT" ] || [[ "$EXT" =~ $EXT_RE ]] || die "the extension input is not an extension path (<kinds>/<name>, e.g. connectors/kafka)"

BRANCH="${REF#refs/heads/}"
[ "$BRANCH" != "$REF" ] || die "releases run from a branch, got '$REF'"

if [ "$EVENT" = schedule ]; then
  MODE='patch-all'
elif [ "$EVENT" != workflow_dispatch ]; then
  die "release.yml runs only on workflow_dispatch or schedule, got '$EVENT'"
elif [ "$PATCH_ALL" = true ]; then
  [ "$BRANCH" = main ] || die "Patch Release All runs from main, got '$BRANCH'"
  [ -z "$EXT" ] || die "Patch Release All releases every patch candidate on $RELEASE_BRANCH_NAME: leave the extension empty (got '$EXT')"
  MODE='patch-all'
elif [ "$BRANCH" = main ]; then
  MODE='minor'
elif [ "$BRANCH" = "$RELEASE_BRANCH_NAME" ]; then
  MODE='patch'
else
  die "releases run only from main or $RELEASE_BRANCH_NAME, got '$BRANCH'"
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
    if [ -n "$EXT" ]; then
      [ -f "$EXT/extension.yml" ] || die "'$EXT' is not an extension on $BRANCH"
      LINE="$("$INFO" line "$EXT" HEAD)" || die "$EXT: cannot read its patch line on $BRANCH"
      [ -n "$LINE" ] && [ -n "$("$INFO" last-tag "$EXT" "$LINE")" ] ||
        die "$EXT: never released in its line${LINE:+ $LINE.x}, nothing to patch on $BRANCH (release it from main first)"
      CHANGED="$("$INFO" needs-release "$EXT" HEAD "$LINE")" || die "$EXT: cannot tell whether it changed on $BRANCH since its last release"
      [ "$CHANGED" = true ] || die "$EXT: nothing to release on $BRANCH, unchanged since the last tag of $LINE"
      TARGETS="$(jq -cn --arg extension "$EXT" --arg branch "$BRANCH" '[{extension: $extension, branch: $branch}]')"
    else
      TARGETS="$("$INFO" patch-candidates HEAD)"
    fi
    ;;
  patch-all)
    TARGETS="$("$INFO" patch-candidates "$REMOTE/$RELEASE_BRANCH_NAME")"
    ;;
esac

echo "mode=$MODE"
echo "targets=$TARGETS"
echo "plans=$PLANS"
