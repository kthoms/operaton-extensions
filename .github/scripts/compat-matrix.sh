#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Usage: compat-matrix.sh [--newest-only [--since <base-ref>]] '<json array of extension paths>'
#
# Prints the compatibility matrix as a JSON list for `strategy.matrix.include`: one entry per
# (extension, Operaton minor in its extension.yml `compatibility`), e.g.
#   [{"extension":"connectors/kafka","build":"maven","minor":"2.1","operaton_version":"2.1.6",
#     "modules":"connectors/kafka/kafka-connector"}]
# operaton_version is the patch pinned in compatibility/operaton-<minor>/pom.xml. `modules` is
# the Maven -pl list of the artifact modules (empty for clients).
#
# --newest-only keeps one entry per extension, its newest declared minor (pull requests; pushes to
# develop and release branches verify every declared minor), plus, with --since <base-ref>, every
# minor the extension did not declare at the merge base with <base-ref>, and every minor whose
# compatibility/operaton-<minor>/ pin changed since then (a pull request that adds a minor or moves
# its pin verifies it before it merges). Every declared minor is validated either way.
#
# Fails when an extension has no manifest, declares no or a malformed minor, or declares a minor
# without a compatibility/operaton-<minor>/ folder.
set -euo pipefail
. "$(dirname "$0")/lib.sh"

NEWEST_ONLY=false
SINCE=""
if [ "${1:-}" = --newest-only ]; then NEWEST_ONLY=true; shift; fi
if [ "$NEWEST_ONLY" = true ] && [ "${1:-}" = --since ]; then SINCE="${2:-}"; shift 2 || true; fi
[ $# -eq 1 ] || die "usage: $0 [--newest-only [--since <base-ref>]] '<json array of extension paths>'"
cd_repo_root
FROM=""
if [ -n "$SINCE" ]; then
  FROM="$(git merge-base "$SINCE" HEAD 2>/dev/null)" || FROM="$SINCE"
  if ! git rev-parse --verify --quiet "$FROM^{commit}" >/dev/null; then
    # as changed-extensions.sh does for an unknown base: the safe side, every minor
    warn "--since: base '$SINCE' is not available: every declared minor is built"
    NEWEST_ONLY=false
    FROM=""
  fi
fi

# the minors <ext> declared at FROM, one per line (none when it did not exist there)
minors_at_base() {
  [ -n "$FROM" ] || return 0
  git cat-file -e "$FROM:$1/extension.yml" 2>/dev/null || return 0
  local minors
  minors="$(ext_py manifest-at "$1" "$FROM" compatibility)" || return 1
  printf '%s\n' "$minors" | tr -d ' \t' | tr ',' '\n'
}

EXTENSIONS="$(printf '%s' "$1" | jq -r 'if type == "array" then .[] else error("expected a JSON array") end')" \
  || die "argument is not a JSON array of extension paths: $1"

ENTRIES=""
ERRORS=0
while IFS= read -r ext; do
  [ -n "$ext" ] || continue
  [ -f "$ext/extension.yml" ] || { warn "$ext: no extension.yml"; ERRORS=$((ERRORS + 1)); continue; }
  build="$(manifest_get "$ext" buildSystem)" || { warn "$ext: extension.yml has no 'buildSystem'"; ERRORS=$((ERRORS + 1)); continue; }
  minors="$(manifest_get "$ext" compatibility)" || minors=""
  if [ -z "$minors" ]; then
    warn "$ext: extension.yml declares no 'compatibility'"
    ERRORS=$((ERRORS + 1))
    continue
  fi
  modules=""
  [ "$build" = maven ] && modules="$(artifact_modules "$ext")"
  base_minors="$(minors_at_base "$ext")" || { warn "$ext: cannot read its compatibility at $FROM"; ERRORS=$((ERRORS + 1)); continue; }
  IFS=',' read -r -a list <<<"$minors"
  for minor in "${list[@]}"; do
    minor="$(echo "$minor" | tr -d '[:space:]')"
    if ! [[ "$minor" =~ ^[0-9]+\.[0-9]+$ ]]; then
      warn "$ext: compatibility entry '$minor' is not a minor version (x.y)"
      ERRORS=$((ERRORS + 1))
      continue
    fi
    pom="compatibility/operaton-$minor/pom.xml"
    if [ ! -f "$pom" ]; then
      warn "$ext: declares Operaton $minor, but $pom does not exist (add the compatibility folder or remove the minor)"
      ERRORS=$((ERRORS + 1))
      continue
    fi
    version="$(ext_py compat-version "$pom")" || { ERRORS=$((ERRORS + 1)); continue; }
    added=false # kept by --newest-only: a minor this change adds, or whose pin it changes
    if [ -n "$FROM" ]; then
      if ! printf '%s\n' "$base_minors" | grep -qxF "$minor"; then
        added=true
      elif [ -n "$(git diff --name-only "$FROM" HEAD -- "compatibility/operaton-$minor/")" ]; then
        added=true
      fi
    fi
    ENTRIES="$ENTRIES$(jq -cn --arg extension "$ext" --arg build "$build" --arg minor "$minor" \
      --arg operaton_version "$version" --arg modules "$modules" --argjson added "$added" \
      '{extension: $extension, build: $build, minor: $minor, operaton_version: $operaton_version, modules: $modules, added: $added}')
"
  done
done <<EOF
$EXTENSIONS
EOF

[ "$ERRORS" -eq 0 ] || die "compatibility matrix: $ERRORS error(s), see above"
if [ "$NEWEST_ONLY" = true ]; then
  printf '%s' "$ENTRIES" | jq -cs '[group_by(.extension)[]
    | (max_by(.minor | split(".") | map(tonumber))) as $newest
    | .[] | select(.minor == $newest.minor or .added)] | map(del(.added))'
else
  printf '%s' "$ENTRIES" | jq -cs 'map(del(.added))'
fi
