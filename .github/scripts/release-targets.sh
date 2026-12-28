#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# What a run of release.yml releases. See docs/conventions/repository-design.md#release.
#
# Usage: release-targets.sh <event> <ref> <extensions> <patch-release-all> [<remote> [<kinds>]]
#
#   <event>              workflow_dispatch, or schedule (the monthly run: always a real Patch
#                        Release All from main, with empty extensions; any other combination is
#                        refused)
#   <ref>                the ref the run was started on (github.ref, e.g. refs/heads/main)
#   <extensions>         one or more extension paths separated by spaces or commas
#                        ("connectors/jdbc plugins/history-cleanup-metrics"), or empty for all;
#                        duplicates are dropped, anything that is not an extension path is refused
#   <patch-release-all>  true or false
#   <remote>             remote holding the release branch (default origin)
#   <kinds>              all (default), java (plugins/ and connectors/) or clients (clients/, java-rest included): filters
#                        the selection made when <extensions> is empty; ignored otherwise
#
# Run from a checkout of <ref> with all branches and tags fetched. Prints key=value lines for
# $GITHUB_OUTPUT:
#
#   mode=minor      on main: <extensions> (each refused when unchanged since its last tag), or every
#                   extension of <kinds> changed since its last tag
#   mode=patch      on release: <extensions> (each refused when it has no tag of its line, is not in
#                   the state the update of release left after that tag, or has no changes since
#                   it), or every patch candidate of <kinds> on release when <extensions> is empty
#   mode=patch-all  "Patch Release All" (on main by dispatch, or the monthly schedule, always real):
#                   every patch candidate of <kinds> on <remote>/release; <extensions> must be empty
#   targets=<JSON array of {extension, branch}>
#   plans=<JSON array of release-info.sh plans with {extension}> (minor only, else [])
#
# A patch candidate is an extension on release that has a tag of its line (the major.minor of the
# version in its build file; Go: of its highest tag), is in the state the update of release left
# after that tag, and changed since that tag (release-info.sh patch-candidates). Any other
# combination is refused: releases run only from main or release.
set -euo pipefail
. "$(dirname "$0")/lib.sh"

[ $# -ge 4 ] && [ $# -le 6 ] || die "usage: $0 <event> <ref> <extensions> <patch-release-all> [<remote> [<kinds>]]"
EVENT="$1"
REF="$2"
EXT_INPUT="$3"
PATCH_ALL="$4"
REMOTE="${5:-origin}"
KINDS="${6:-all}"
INFO="$(cd "$(dirname "$0")" && pwd)/release-info.sh"
EXT_RE='^(plugins|connectors|clients)/[a-z0-9]+(-[a-z0-9]+)*$'
cd_repo_root

case "$PATCH_ALL" in true | false) ;; *) die "patch-release-all must be true or false, got '$PATCH_ALL'" ;; esac
case "$KINDS" in all | java | clients) ;; *) die "kinds must be all, java or clients, got '$KINDS'" ;; esac

# The extensions: only lowercase letters, digits, '-', '/', ',' and spaces are accepted ([[ =~ ]]
# matches the whole value, so a newline, a tab or any other character refuses the input), then each
# item must be an extension path. Only items that passed the character check are echoed back.
[[ "$EXT_INPUT" =~ ^[a-z0-9/,\ -]*$ ]] ||
  die "the extension input holds characters other than extension paths separated by spaces or commas"
EXTS=()
for item in ${EXT_INPUT//,/ }; do # word splitting on spaces only; no glob character can be present
  item="${item%/}"
  [[ "$item" =~ $EXT_RE ]] || die "the extension input holds '$item', which is not an extension path (<kinds>/<name>, e.g. connectors/kafka)"
  dup=false
  for seen in ${EXTS[@]+"${EXTS[@]}"}; do [ "$seen" != "$item" ] || dup=true; done
  [ "$dup" = true ] || EXTS+=("$item")
done
[ "${#EXTS[@]}" -eq 0 ] || [ "$KINDS" = all ] ||
  warn "kinds=$KINDS is ignored: the extensions are given (${EXTS[*]})"

# Keeps the extensions of <kinds> in a JSON array of extension paths or of {extension, ...}.
filter_kinds() {
  case "$KINDS" in
    all) cat ;;
    java) jq -c 'map(select((if type == "object" then .extension else . end) | test("^(plugins|connectors)/")))' ;;
    clients) jq -c 'map(select((if type == "object" then .extension else . end) | test("^clients/")))' ;;
  esac
}

BRANCH="${REF#refs/heads/}"
[ "$BRANCH" != "$REF" ] || die "releases run from a branch, got '$REF'"

if [ "$EVENT" = schedule ]; then
  # the monthly schedule is always a real Patch Release All on main; fail loudly rather than
  # silently reinterpret a caller that got any of these wrong
  [ "$PATCH_ALL" = true ] || die "a schedule run must be called with patch-release-all=true, got '$PATCH_ALL'"
  [ "$BRANCH" = main ] || die "a schedule run must be on main, got '$BRANCH'"
  [ "${#EXTS[@]}" -eq 0 ] || die "a schedule run releases every patch candidate: leave the extension empty (got ${EXTS[*]})"
  MODE='patch-all'
elif [ "$EVENT" != workflow_dispatch ]; then
  die "release.yml releases only on workflow_dispatch or schedule, got '$EVENT'"
elif [ "$PATCH_ALL" = true ]; then
  [ "$BRANCH" = main ] || die "Patch Release All runs from main, got '$BRANCH'"
  [ "${#EXTS[@]}" -eq 0 ] || die "Patch Release All releases every patch candidate on $RELEASE_BRANCH_NAME: leave the extension empty (got ${EXTS[*]})"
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
    if [ "${#EXTS[@]}" -gt 0 ]; then
      for ext in "${EXTS[@]}"; do
        [ -f "$ext/extension.yml" ] || die "'$ext' is not an extension on main"
        CHANGED="$("$INFO" needs-release "$ext" HEAD)" || die "$ext: cannot tell whether it changed since its last release"
        [ "$CHANGED" = true ] || die "$ext: nothing to release, unchanged since its last release"
      done
      EXTENSIONS="$(json_array "${EXTS[@]}")"
    else
      EXTENSIONS="$("$INFO" extensions-to-release HEAD | filter_kinds)" || die "cannot list the extensions to release"
    fi
    TARGETS="$(echo "$EXTENSIONS" | jq -c '[.[] | {extension: ., branch: "main"}]')"
    PLAN_EXTS=(); while IFS= read -r ext; do PLAN_EXTS+=("$ext"); done < <(echo "$EXTENSIONS" | jq -r '.[]')
    PLANS="$("$INFO" plans main ${PLAN_EXTS[@]+"${PLAN_EXTS[@]}"})"
    ;;
  patch)
    if [ "${#EXTS[@]}" -gt 0 ]; then
      for ext in "${EXTS[@]}"; do
        [ -f "$ext/extension.yml" ] || die "'$ext' is not an extension on $BRANCH"
        # dies without a tag of its line, or when the update of release after that tag failed
        TAG="$("$INFO" check-patch-line "$ext" HEAD)" || exit 1
        LINE="$(echo "${TAG##*/v}" | cut -d. -f1-2)"
        CHANGED="$("$INFO" needs-release "$ext" HEAD "$LINE")" || die "$ext: cannot tell whether it changed on $BRANCH since $TAG"
        [ "$CHANGED" = true ] || die "$ext: nothing to release on $BRANCH, unchanged since $TAG"
      done
      TARGETS="$(json_array "${EXTS[@]}" | jq -c --arg branch "$BRANCH" '[.[] | {extension: ., branch: $branch}]')"
    else
      TARGETS="$("$INFO" patch-candidates HEAD | filter_kinds)" || die "cannot list the patch candidates on $BRANCH"
    fi
    ;;
  patch-all)
    TARGETS="$("$INFO" patch-candidates "$REMOTE/$RELEASE_BRANCH_NAME" | filter_kinds)" ||
      die "cannot list the patch candidates on $REMOTE/$RELEASE_BRANCH_NAME"
    ;;
esac

echo "mode=$MODE"
echo "targets=$TARGETS"
echo "plans=$PLANS"
