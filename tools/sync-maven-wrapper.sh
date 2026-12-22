#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Usage: tools/sync-maven-wrapper.sh [<extension-path> ...]
#
# Copies the repository's Maven Wrapper (mvnw, mvnw.cmd, .mvn/wrapper/maven-wrapper.properties) into
# the root of every Java extension (plugins/*, connectors/*, clients/* with a pom.xml), or of the given ones, so
# each extension and its example build with ./mvnw from the extension's own folder
# (docs/conventions/module-structure.md). The copies are identical to the root wrapper; run this after
# the root wrapper changes. .github/scripts/check-structure.sh fails for a missing or differing copy
# (on `release`, only for one the change breaks: extensions released before this rule have none).
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
FILES=(mvnw mvnw.cmd .mvn/wrapper/maven-wrapper.properties)
for f in "${FILES[@]}"; do [ -f "$f" ] || { echo "error: the root wrapper file $f is missing" >&2; exit 1; }; done

if [ $# -gt 0 ]; then
  EXTS=("$@")
else
  EXTS=()
  for pom in plugins/*/pom.xml connectors/*/pom.xml clients/*/pom.xml; do
    [ -f "$pom" ] || continue
    EXTS+=("$(dirname "$pom")")
  done
fi

[ "${#EXTS[@]}" -gt 0 ] || { echo "error: no Java extension found (plugins/*/pom.xml, connectors/*/pom.xml, clients/*/pom.xml)" >&2; exit 1; }
for ext in "${EXTS[@]}"; do
  ext=${ext%/}
  case "$ext" in plugins/* | connectors/* | clients/*) ;; *) echo "error: $ext is not a Java extension (plugins/<name>, connectors/<name> or clients/<name>)" >&2; exit 1 ;; esac
  [ -f "$ext/pom.xml" ] || { echo "error: $ext has no pom.xml" >&2; exit 1; }
  mkdir -p "$ext/.mvn/wrapper"
  for f in "${FILES[@]}"; do cp -p "$f" "$ext/$f"; done
  chmod +x "$ext/mvnw"
  echo "synced $ext"
done
