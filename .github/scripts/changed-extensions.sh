#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Usage: changed-extensions.sh <base-ref> <head-ref>
#
# Prints a JSON array of the extension paths (<kinds>/<name>) whose tree changed between the
# merge base of <base-ref> and <head-ref>, and <head-ref>; e.g. ["connectors/kafka"].
#
# All extensions (that exist at <head-ref>) are selected when
#   - <base-ref> is empty, all zeros (a new branch) or not known to the repository,
#   - a shared build input changed: parent/, compatibility/, the root pom.xml, the Maven wrapper
#     (mvnw, mvnw.cmd, .mvn/), .github/workflows/build.yml or a script every build or the matrix
#     computation runs (BUILD_SCRIPTS_RE below). A script only the client builds or only the Maven
#     builds run selects those. The other scripts (release, manifest and catalog tooling) are
#     covered by the changes job itself: their tests and the structure check of every extension.
# A change to plugins/pom.xml or connectors/pom.xml selects every extension of that kind, a change
# to clients/pom.xml the clients built with Maven. A change to tools/rest-client/ selects the REST
# API clients whose code it generates (clients/*-rest, except the ones built with Maven). A change to
# tools/bridge-generator/ (not Markdown-only) selects every bridge plugin (plugins/*-bridge).
# A change inside an extension selects it, unless every changed file of it is documentation or
# metadata that no build reads: Markdown files and its docs/ folder (outside any src/ folder; a
# client's own README.md and CHANGELOG.md excepted, which its package carries), origin.yml (the
# record of the upstream a port follows) and extension.yml
# when the keys
# the build reads (id, kind, buildSystem, compatibility) are unchanged. Those changes are checked
# by the structure check of the changes job, not by a build.
# Deleted extensions are not listed. See docs/conventions/repository-design.md#ci-buildyml.
set -euo pipefail
. "$(dirname "$0")/lib.sh"

# the scripts every build job runs, or that compute the build matrices; a change selects all
BUILD_SCRIPTS_RE='^\.github/scripts/(lib\.sh|changed-extensions\.sh|compat-matrix\.sh|extension-matrix\.sh)$'
# scripts only the client builds run, and only the Maven builds run; a change selects those
CLIENT_SCRIPTS_RE='^\.github/scripts/(client-build\.sh|operaton-engine\.sh)$'
MAVEN_SCRIPTS_RE='^\.github/scripts/mvn-retry\.sh$'
# ext.py is not listed: what the build takes from it (the manifest keys, the pinned Operaton patch
# of each compatibility folder) is computed in the changes job and pinned by its tests
# (.github/scripts/test_ext.py), which run on every build.
# extension.yml keys a build reads; a change to any other key needs no build
BUILD_KEYS="id kind buildSystem compatibility"

[ $# -eq 2 ] || die "usage: $0 <base-ref> <head-ref>"
BASE="$1"
HEAD="$2"
cd_repo_root

git rev-parse --verify --quiet "$HEAD^{commit}" >/dev/null || die "unknown head ref '$HEAD'"

ALL_EXTENSIONS="$(list_extensions "$HEAD")"

emit() { # prints the given newline-separated list as JSON
  local list
  list="$(printf '%s\n' "$1" | sed '/^$/d' | sort -u)"
  if [ -z "$list" ]; then echo '[]'; else printf '%s\n' "$list" | jq -R . | jq -cs .; fi
}

select_all() {
  echo "Selecting all extensions: $1" >&2
  emit "$ALL_EXTENSIONS"
  exit 0
}

case "$BASE" in
  "" | 0000000000000000000000000000000000000000) select_all "no base revision" ;;
esac
git rev-parse --verify --quiet "$BASE^{commit}" >/dev/null || select_all "base '$BASE' is not available"

if MERGE_BASE="$(git merge-base "$BASE" "$HEAD" 2>/dev/null)"; then
  FROM="$MERGE_BASE"
else
  FROM="$BASE"
fi
# --no-renames: a rename lists its source too (moving a file out of src/ is a build change)
CHANGED="$(git -c core.quotePath=false diff --name-only --no-renames "$FROM" "$HEAD")"

# true when <ext>/extension.yml differs in a key the build reads between FROM and HEAD (or is new)
build_keys_changed() {
  local ext="$1" key old new
  git cat-file -e "$FROM:$ext/extension.yml" 2>/dev/null || return 0
  for key in $BUILD_KEYS; do
    old="$(ext_py manifest-at "$ext" "$FROM" "$key")" || return 0
    new="$(ext_py manifest-at "$ext" "$HEAD" "$key")" || return 0
    [ "$old" = "$new" ] || return 0
  done
  return 1
}

# the clients whose buildSystem is maven, or is another one, one per line
clients_built_with() { # maven | other
  local ext build
  while IFS= read -r ext; do
    case "$ext" in clients/*) ;; *) continue ;; esac
    build="$(ext_py manifest-at "$ext" "$HEAD" buildSystem)" || die "$ext: cannot read its buildSystem at $HEAD"
    [ -n "$build" ] || die "$ext: extension.yml has no buildSystem at $HEAD"
    if [ "$build" = maven ]; then build=maven; else build=other; fi
    [ "$build" != "$1" ] || echo "$ext"
  done <<<"$ALL_EXTENSIONS"
}

# true when the change to <file> of <ext> needs no build
no_build_needed() {
  local ext="$1" file="$2" rel="${2#"$1"/}"
  case "$rel" in
    src/* | */src/*) return 1 ;; # a resource a build or test may read, whatever its type
    README.md | CHANGELOG.md)
      # a client packages them (pyproject readme, npm files, Cargo readme): a build input there
      [ "$(ext_py manifest-at "$ext" "$HEAD" buildSystem)" = maven ] ;;
    *.md | docs/*) return 0 ;;
    origin.yml) return 0 ;; # the record of the upstream a port follows: read by no build (as release-info.sh)
    extension.yml) ! build_keys_changed "$ext" ;;
    *) return 1 ;;
  esac
}

SELECTED=""
while IFS= read -r f; do
  [ -n "$f" ] || continue
  case "$f" in
    parent/* | compatibility/* | pom.xml | mvnw | mvnw.cmd | .mvn/* | .github/workflows/build.yml)
      select_all "shared build input '$f' changed" ;;
    .github/scripts/*)
      if [[ "$f" =~ $BUILD_SCRIPTS_RE ]]; then
        select_all "build script '$f' changed"
      elif [[ "$f" =~ $CLIENT_SCRIPTS_RE ]]; then
        SELECTED="$SELECTED
$(clients_built_with other)"
      elif [[ "$f" =~ $MAVEN_SCRIPTS_RE ]]; then
        SELECTED="$SELECTED
$(printf '%s\n' "$ALL_EXTENSIONS" | grep -E '^(plugins|connectors)/' || true)
$(clients_built_with maven)"
      fi ;;
    tools/rest-client/*)
      case "$f" in *.md) continue ;; esac
      clients="$(clients_built_with other)" # on its own: a failure must not end in the filter's || true
      SELECTED="$SELECTED
$(grep -E -- '-rest$' <<<"$clients" || true)" ;;
    tools/bridge-generator/*)
      case "$f" in *.md) continue ;; esac
      SELECTED="$SELECTED
$(printf '%s\n' "$ALL_EXTENSIONS" | grep -E '^plugins/[^/]+-bridge$' || true)" ;;
    clients/pom.xml)
      SELECTED="$SELECTED
$(clients_built_with maven)" ;;
    plugins/pom.xml | connectors/pom.xml)
      kinds="${f%%/*}"
      SELECTED="$SELECTED
$(printf '%s\n' "$ALL_EXTENSIONS" | grep "^$kinds/" || true)" ;;
    plugins/*/* | connectors/*/* | clients/*/*)
      ext="$(echo "$f" | cut -d/ -f1-2)"
      if no_build_needed "$ext" "$f"; then
        echo "$f: documentation or metadata only, no build needed" >&2
      elif grep -qxF "$ext" <<<"$ALL_EXTENSIONS"; then
        SELECTED="$SELECTED
$ext"
      fi ;;
  esac
done <<EOF
$CHANGED
EOF

emit "$SELECTED"
