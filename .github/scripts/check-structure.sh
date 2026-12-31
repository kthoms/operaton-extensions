#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Usage: check-structure.sh [--since <ref>] <extension-path>      e.g. check-structure.sh connectors/kafka
#
# Verifies that an extension follows the homogeneous layout of
# docs/conventions/repository-design.md and exits non-zero, listing every deviation, if not.
#
# --since <ref> (build.yml passes it on the branch `release` only, with the base of the change from
# lib.sh structure_since: a pull request's tip of `release`, a push's commit before it): a
# deviation the extension already had at <ref>, found by these same rules on its tree at <ref>, is
# reported as a warning; only the deviations the change introduces fail. Extension folders on
# `release` stay at their released states, which predate the rules added since (e.g. the
# per-extension Maven Wrapper), while the shared tree with this script is that of the latest minor
# release. Without --since, with an empty <ref>, when <ref> is not a commit, or when the extension
# does not exist at <ref>, every deviation fails (main, release, manual runs). A run on the tree at
# <ref> that does not end with its own verdict (a crash) fails loudly.
#
# Every extension:
#   - extension.yml: valid manifest (kind matches the folder, name equals the folder, build,
#     compatibility of well-formed minors each with a compatibility/operaton-<minor>/ folder, ...)
#   - README.md with the headings "## When to use", "## Installation", "## Usage",
#     "## Configuration", "## Compatibility", "## Example", "## Development" in that order
#   - example/README.md
#   - NOTICE when a source file says "Ported from" or "Derived from"
# Java extensions (plugins, connectors; build: maven):
#   - pom.xml (groupId io.github.kthoms.operaton.<kind>.<name>, artifactId <name>-<kind>-parent), example/pom.xml,
#     mvnw, mvnw.cmd and .mvn/wrapper/ identical to the root Maven Wrapper
#   - <name>-<kind>/pom.xml with src/test/java and the package folder
#     src/main/java/io/github/kthoms/operaton/<kind>/<name-without-dashes>/
#   clients/java-rest, the Java client of the REST API, follows these rules with <kind> = client
# Other clients (external task clients clients/<language>, REST API clients clients/<language>-rest;
# build: npm | python | go | cargo | dotnet | bash | composer | ruby):
#   - the native project file (package.json | pyproject.toml | go.mod | Cargo.toml | *.sln | operaton-etc.sh | composer.json | *.gemspec)
#   - tests (the language's usual test location)
#   - a REST API client: openapi/spec.properties and openapi/config.yaml (tools/rest-client/generate.sh)
set -uo pipefail
. "$(dirname "$0")/lib.sh"

SINCE=""
if [ "${1:-}" = --since ]; then
  [ $# -eq 3 ] || die "usage: $0 [--since <ref>] <extension-path>"
  SINCE="$2"
  shift 2
fi
[ $# -eq 1 ] || die "usage: $0 [--since <ref>] <extension-path>"
EXT="${1%/}"
SELF="$(cd "$(dirname "$0")" && pwd)/$(basename "$0")"
cd_repo_root

# --since: the deviations of the extension at $SINCE, one per line, computed on the first error
BASELINE=""
BASELINE_DONE=0
baseline() {
  BASELINE_DONE=1
  [ -n "$SINCE" ] || return 0
  if ! git rev-parse --verify --quiet "$SINCE^{commit}" >/dev/null; then
    warn "$EXT: base '$SINCE' is not available: every structure error counts"
    return 0
  fi
  [ -n "$(git ls-tree --name-only "$SINCE" -- "$EXT/")" ] || return 0 # new since $SINCE: no baseline
  local tmp path out status count paths=()
  tmp="$(mktemp -d)" || die "cannot create a temporary directory"
  # the extension and the shared files these rules read (the root wrapper, compatibility/)
  while IFS= read -r path; do
    [ -z "$path" ] || paths+=("$path")
  done <<EOF
$(git -c core.quotePath=false ls-tree --name-only "$SINCE" -- "$EXT" compatibility mvnw mvnw.cmd .mvn)
EOF
  if ! git archive --format=tar "$SINCE" -- "${paths[@]}" | tar -x -C "$tmp"; then
    rm -rf "$tmp"
    die "$EXT: cannot extract its tree at $SINCE"
  fi
  git -C "$tmp" init -q || { rm -rf "$tmp"; die "cannot initialise $tmp"; }
  # the same rules on that tree; its output counts only when it ends with its own verdict matching
  # its error lines, so a crash (die, a failing helper) fails loudly instead of a partial baseline
  out="$(cd "$tmp" && env -u GITHUB_ACTIONS bash "$SELF" "$EXT" 2>&1)" && status=0 || status=$?
  rm -rf "$tmp"
  BASELINE="$(printf '%s\n' "$out" | sed -n 's/^  ✗ //p')"
  count="$(printf '%s\n' "$BASELINE" | sed '/^$/d' | wc -l | tr -d ' ')"
  case "$status" in
    0) [ "$count" -eq 0 ] && printf '%s\n' "$out" | tail -1 | grep -qxF "$EXT: structure OK" && return 0 ;;
    1) [ "$count" -gt 0 ] && printf '%s\n' "$out" | tail -1 |
      grep -qxF "$EXT: $count structure error(s). See docs/conventions/repository-design.md" && return 0 ;;
  esac
  die "$EXT: the structure check of its tree at $SINCE did not complete (status $status): $out"
}

ERRORS=0
KNOWN=0
err() {
  [ "$BASELINE_DONE" -eq 1 ] || baseline
  if [ -n "$BASELINE" ] && printf '%s\n' "$BASELINE" | grep -qxF -- "$*"; then
    KNOWN=$((KNOWN + 1))
    if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::warning::$EXT: $* (already at $SINCE)"; else echo "  ! $* (already at $SINCE)"; fi
    return 0
  fi
  ERRORS=$((ERRORS + 1))
  if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::error::$EXT: $*"; else echo "  ✗ $*"; fi
}
ok() { [ -n "${GITHUB_ACTIONS:-}" ] || echo "  ✓ $*"; }

echo "Checking the structure of $EXT"
[ -d "$EXT" ] || die "$EXT is not a directory"
case "$EXT" in
  plugins/* | connectors/* | clients/*) ;;
  *) die "$EXT is not below plugins/, connectors/ or clients/" ;;
esac
NAME="${EXT#*/}"
KIND="$(kind_of_path "$EXT")"

# ---------------------------------------------------------------- manifest
# status 1 comes with one line per error; anything else (a crash: a traceback, no line) fails loudly
MANIFEST_ERRORS="$(ext_py manifest-check "$EXT")" && MANIFEST_STATUS=0 || MANIFEST_STATUS=$?
case "$MANIFEST_STATUS:$MANIFEST_ERRORS" in
  0: | 1:?*) ;;
  *) die "$EXT: ext.py manifest-check failed (status $MANIFEST_STATUS) without reporting a manifest error" ;;
esac
if [ -n "$MANIFEST_ERRORS" ]; then
  while IFS= read -r line; do err "$line"; done <<EOF
$MANIFEST_ERRORS
EOF
else
  ok "extension.yml"
fi
BUILD="$(manifest_get "$EXT" buildSystem 2>/dev/null)" || BUILD=""
MINORS="$(manifest_get "$EXT" compatibility 2>/dev/null)" || MINORS=""
IFS=',' read -r -a MINOR_LIST <<<"$MINORS"
for minor in ${MINOR_LIST[@]+"${MINOR_LIST[@]}"}; do
  minor="$(echo "$minor" | tr -d '[:space:]')"
  [ -n "$minor" ] || continue
  if [ -f "compatibility/operaton-$minor/pom.xml" ]; then
    ok "compatibility $minor -> compatibility/operaton-$minor"
  else
    err "extension.yml declares Operaton $minor, but compatibility/operaton-$minor/pom.xml does not exist"
  fi
done

# ---------------------------------------------------------------- README
REQUIRED_HEADINGS="When to use|Installation|Usage|Configuration|Compatibility|Example|Development"
if [ ! -f "$EXT/README.md" ]; then
  err "README.md is missing"
else
  # level-2 headings outside fenced code blocks, in document order
  HEADINGS="$(awk '/^(```|~~~)/ { fence = !fence; next } !fence && /^## / { sub(/^## +/, ""); sub(/[ \t]+$/, ""); print }' "$EXT/README.md")"
  last=0
  readme_ok=1
  IFS='|' read -r -a REQ <<<"$REQUIRED_HEADINGS"
  for h in "${REQ[@]}"; do
    pos="$(printf '%s\n' "$HEADINGS" | { grep -nxF "$h" || true; } | head -1 | cut -d: -f1)"
    if [ -z "$pos" ]; then
      err "README.md: heading '## $h' is missing"
      readme_ok=0
    elif [ "$pos" -lt "$last" ]; then
      err "README.md: heading '## $h' is out of order (required order: ${REQUIRED_HEADINGS//|/, })"
      readme_ok=0
    else
      last="$pos"
    fi
  done
  [ "$readme_ok" -eq 0 ] || ok "README.md headings"
fi

# ---------------------------------------------------------------- example
if [ -d "$EXT/example" ]; then
  if [ -f "$EXT/example/README.md" ]; then ok "example/README.md"; else err "example/README.md is missing"; fi
else
  err "example/ is missing"
fi

# ---------------------------------------------------------------- NOTICE for ports
PORTED="$(grep -rlE 'Ported from|Derived from' "$EXT" \
  --exclude=NOTICE --exclude='*.md' \
  --exclude-dir=target --exclude-dir=node_modules --exclude-dir=dist --exclude-dir=build \
  --exclude-dir=.venv --exclude-dir=venv --exclude-dir=__pycache__ --exclude-dir=.git 2>/dev/null || true)"
if [ -n "$PORTED" ]; then
  if [ -f "$EXT/NOTICE" ]; then
    ok "NOTICE present for ported code"
  else
    err "NOTICE is missing, but these files contain 'Ported from'/'Derived from': $(echo "$PORTED" | tr '\n' ' ')"
  fi
fi

# ---------------------------------------------------------------- Java extension
check_java() {
  local artifact="$NAME-$KIND" pkg
  if [ ! -f "$EXT/pom.xml" ]; then
    err "pom.xml (the extension aggregator) is missing"
  else
    local aid gid
    aid="$(python3 - "$EXT/pom.xml" artifactId <<'PY'
import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
for c in root:
    if c.tag.rsplit('}', 1)[-1] == sys.argv[2]:
        print((c.text or '').strip())
PY
)"
    gid="$(python3 - "$EXT/pom.xml" groupId <<'PY'
import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
for c in root:
    if c.tag.rsplit('}', 1)[-1] == sys.argv[2]:
        print((c.text or '').strip())
PY
)"
    if [ "$aid" = "$artifact-parent" ]; then ok "pom.xml artifactId $aid"; else err "pom.xml: artifactId is '$aid', expected '$artifact-parent'"; fi
    if [ "$gid" = "io.github.kthoms.operaton.$KIND.$NAME" ]; then ok "pom.xml groupId $gid"; else err "pom.xml: groupId is '${gid:-(inherited)}', expected 'io.github.kthoms.operaton.$KIND.$NAME'"; fi
  fi
  [ ! -d "$EXT/example" ] || [ -f "$EXT/example/pom.xml" ] || err "example/pom.xml is missing"
  # the extension's own Maven Wrapper, an identical copy of the root one (docs/conventions/module-structure.md)
  for wrapper in mvnw mvnw.cmd .mvn/wrapper/maven-wrapper.properties; do
    if [ ! -f "$EXT/$wrapper" ]; then
      err "$wrapper is missing (the Maven Wrapper of the extension; run tools/sync-maven-wrapper.sh $EXT)"
    elif ! cmp -s "$wrapper" "$EXT/$wrapper"; then
      err "$wrapper differs from the repository's $wrapper (run tools/sync-maven-wrapper.sh $EXT)"
    fi
  done
  [ ! -f "$EXT/mvnw" ] || [ -x "$EXT/mvnw" ] || err "mvnw is not executable (run tools/sync-maven-wrapper.sh $EXT)"
  if [ ! -f "$EXT/$artifact/pom.xml" ]; then
    err "the artifact module $artifact/ (with pom.xml) is missing"
    return
  fi
  ok "artifact module $artifact"
  if [ -d "$EXT/$artifact/src/test/java" ]; then ok "$artifact/src/test/java"; else err "$artifact/src/test/java is missing (unit and engine tests)"; fi
  pkg="io/github/kthoms/operaton/$KIND/$(echo "$NAME" | tr -d -)"
  if [ -d "$EXT/$artifact/src/main/java/$pkg" ]; then
    ok "package $pkg"
  else
    err "$artifact/src/main/java/$pkg/ is missing (package io.github.kthoms.operaton.$KIND.$(echo "$NAME" | tr -d -))"
  fi
}

# ---------------------------------------------------------------- client
check_client() {
  local expected_build="" native="" tests=0
  case "$NAME" in
    js | js-rest) expected_build=npm ;;
    python | python-rest) expected_build=python ;;
    go) expected_build=go ;;
    rust | rust-rest) expected_build=cargo ;;
    dotnet | dotnet-rest) expected_build=dotnet ;;
    bash) expected_build=bash ;;
    php) expected_build=composer ;;
    ruby) expected_build=ruby ;;
    *) err "clients/$NAME: the folder must be named after the language (js, python, go, rust, dotnet, bash, php, ruby; a REST API client: java-rest, js-rest, python-rest, rust-rest, dotnet-rest)" ;;
  esac
  [ -z "$expected_build" ] || [ "$BUILD" = "$expected_build" ] || err "extension.yml: build '$BUILD', expected '$expected_build' for clients/$NAME"
  case "$BUILD" in
    npm) native=package.json ;;
    python) native=pyproject.toml ;;
    go) native=go.mod ;;
    cargo) native=Cargo.toml ;;
    dotnet) native='*.sln' ;;
    bash) native=operaton-etc.sh ;;
    ruby) native='*.gemspec' ;;
    composer) native=composer.json ;;
    *) return ;;
  esac
  if [ -n "$(find "$EXT" -maxdepth 1 -name "$native" -print | head -1)" ]; then ok "$native"; else err "$native is missing (build: $BUILD)"; fi
  case "$BUILD" in
    npm)
      { [ -d "$EXT/test" ] || [ -d "$EXT/tests" ] || [ -d "$EXT/src/__tests__" ] ||
        [ -n "$(find "$EXT" -path "$EXT/node_modules" -prune -o -path "$EXT/example" -prune -o -type f \( -name '*.test.*' -o -name '*.spec.*' \) -print | head -1)" ]; } && tests=1 ;;
    python)
      { [ -d "$EXT/tests" ] || [ -n "$(find "$EXT" -path "$EXT/example" -prune -o -type f -name 'test_*.py' -print | head -1)" ]; } && tests=1 ;;
    go)
      [ -n "$(find "$EXT" -path "$EXT/example" -prune -o -type f -name '*_test.go' -print | head -1)" ] && tests=1
      if [ -f "$EXT/go.mod" ]; then
        module="$(awk '$1 == "module" { print $2; exit }' "$EXT/go.mod")"
        case "$module" in
          "github.com/kthoms/operaton-extensions/$EXT" | "github.com/kthoms/operaton-extensions/$EXT/v"[0-9]*) ok "go.mod module $module" ;;
          *) err "go.mod: module is '$module', expected 'github.com/kthoms/operaton-extensions/$EXT' (the tag $EXT/v<version> only works for that path)" ;;
        esac
      fi ;;
    cargo)
      { [ -d "$EXT/tests" ] || grep -rqs '#\[cfg(test)\]' "$EXT/src"; } && tests=1 ;;
    dotnet)
      [ -n "$(find "$EXT" -path "$EXT/example" -prune -o -type f -name '*Tests.cs' -print | head -1)" ] && tests=1 ;;
    bash)
      [ -n "$(find "$EXT/tests" -type f -name '*.bats' -print 2>/dev/null | head -1)" ] && tests=1 ;;
    ruby)
      [ -n "$(find "$EXT/test" -type f -name '*_test.rb' -print 2>/dev/null | head -1)" ] && tests=1 ;;
    composer)
      [ -n "$(find "$EXT/tests" -type f -name '*Test.php' -print 2>/dev/null | head -1)" ] && tests=1 ;;
  esac
  if [ "$tests" -eq 1 ]; then ok "tests"; else err "no tests found (the language's usual test location)"; fi
  case "$NAME" in
    *-rest)
      for f in openapi/spec.properties openapi/config.yaml; do
        if [ -f "$EXT/$f" ]; then ok "$f"; else err "$f is missing (the input of tools/rest-client/generate.sh)"; fi
      done ;;
  esac
}

case "$EXT" in
  plugins/* | connectors/*) check_java ;;
  clients/java-rest)
    [ "$BUILD" = maven ] || err "extension.yml: build '$BUILD', expected 'maven' for $EXT"
    check_java
    if [ -f "$EXT/openapi/config.yaml" ]; then ok "openapi/config.yaml"; else err "openapi/config.yaml is missing (the configuration of openapi-generator-maven-plugin)"; fi ;;
  clients/*) check_client ;;
esac

if [ "$ERRORS" -gt 0 ]; then
  echo "$EXT: $ERRORS structure error(s). See docs/conventions/repository-design.md" >&2
  exit 1
fi
if [ "$KNOWN" -gt 0 ]; then
  echo "$EXT: structure OK, except $KNOWN deviation(s) it already had at $SINCE"
else
  echo "$EXT: structure OK"
fi
