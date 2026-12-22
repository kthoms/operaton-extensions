#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Usage: tools/rest-client/generate.sh <clients/<language>-rest> [--check]
#
# Generates the code of a REST API client from Operaton's OpenAPI document with OpenAPI Generator.
# The generated code is committed (registries publish from the sources); it is never edited by hand.
# With --check nothing is written: the exit status is 1, with the differences, when the committed
# code is not what the generator produces (client-build.sh runs it in the lint stage).
# clients/java-rest does not use this script: Maven generates its code at build time.
#
# Read from the extension:
#   openapi/spec.properties
#     version=<x.y.z>             the Operaton release whose REST API is generated
#     sha256=<hex>                checksum of operaton-engine-rest-openapi-<version>.jar
#     generator.version=<x.y.z>   the OpenAPI Generator release, pinned per extension: on the branch
#     generator.sha256=<hex>      `release` this script is newer than the extensions' folders
#     output=<path>...            the generated folders and files, relative to the extension,
#                                 separated by spaces; replaced as a whole. Source code only: the
#                                 build file (version, dependencies) is written by hand, because the
#                                 release and Dependabot change it
#   openapi/config.yaml       the OpenAPI Generator configuration (generatorName, library, ...)
#   openapi/templates/        optional: templates that override the generator's own
#   openapi/postprocess.sh    optional: run with the generated project's folder as its argument and
#                             the extension as its working directory, with
#                             -euo pipefail. Plain text edits
#                             only, no formatter: its output changes with the installed version
#
# The document comes from the official artifact org.operaton.bpm:operaton-engine-rest-openapi on
# Maven Central. Needs Java 11+, curl and unzip. Downloads are cached in
# ${REST_CLIENT_CACHE:-<repository>/target/rest-client} and verified by checksum on every run.
set -euo pipefail

# may be a mirror: what is downloaded is trusted because of its checksum only
MAVEN_CENTRAL="${MAVEN_CENTRAL:-https://repo1.maven.org/maven2}"
# used when MAVEN_CENTRAL fails: Central rate-limits the CI runners (HTTP 429) for minutes, and
# retrying the same host does not help (as in .github/scripts/mvn-retry.sh)
MAVEN_CENTRAL_MIRROR="${MAVEN_CENTRAL_MIRROR:-https://maven-central.storage-download.googleapis.com/maven2}"

die() {
  if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::error::$*" >&2; else echo "error: $*" >&2; fi
  exit 1
}

[ $# -eq 1 ] || { [ $# -eq 2 ] && [ "$2" = --check ]; } || die "usage: $0 <clients/<language>-rest> [--check]"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
EXT="${1%/}"
CHECK="${2:-}"
[[ "$EXT" =~ ^clients/[a-z]+-rest$ ]] || die "'$EXT' is not a REST API client (clients/<language>-rest)"
SPEC="$EXT/openapi/spec.properties"
CONFIG="$EXT/openapi/config.yaml"
[ -f "$SPEC" ] || die "$SPEC is missing"
[ -f "$CONFIG" ] || die "$CONFIG is missing"

property() { # <key>
  local value
  value="$(awk -v key="$1=" 'index($0, key) == 1 { print substr($0, length(key) + 1) }' "$SPEC")"
  [ -n "$value" ] || die "$SPEC: '$1' is missing"
  [[ "$value" != *$'\n'* ]] || die "$SPEC: '$1' is there more than once"
  printf '%s\n' "$value"
}
VERSION="$(property version)" || exit 1
SHA256="$(property sha256)" || exit 1
GENERATOR_VERSION="$(property generator.version)" || exit 1
GENERATOR_SHA256="$(property generator.sha256)" || exit 1
OUTPUT="$(property output)" || exit 1
[[ "$GENERATOR_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "$SPEC: generator.version '$GENERATOR_VERSION' is not a release (x.y.z)"
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "$SPEC: version '$VERSION' is not a release (x.y.z)"
read -r -a OUTPUTS <<<"$OUTPUT"
for path in "${OUTPUTS[@]}"; do
  # the paths are deleted and replaced: they must stay inside the extension
  [[ "$path" =~ ^[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)*$ && ! "/$path/" =~ /\.\.?/ ]] || die "$SPEC: output '$path' is not a relative path inside $EXT"
  dir="$EXT"
  while IFS= read -r part; do
    dir="$dir/$part"
    [ ! -L "$dir" ] || die "$dir is a symbolic link: the generated code must stay inside $EXT"
  done <<<"${path//\//$'\n'}"
done

for tool in java curl unzip; do command -v "$tool" >/dev/null 2>&1 || die "'$tool' is not on PATH"; done

CACHE="${REST_CLIENT_CACHE:-$ROOT/target/rest-client}"
mkdir -p "$CACHE"
sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1"; else shasum -a 256 "$1"; fi | awk '{ print $1 }'
}
fetch() { # <maven path> <sha256>: prints the path of the verified file
  local file="$CACHE/${1##*/}" part actual
  if [ ! -f "$file" ]; then
    part="$(mktemp "$file.XXXXXX")"
    # bounded: a long Retry-After or a hanging connection must not hold up the mirror
    if ! curl -fsSL --connect-timeout 20 --retry 2 --retry-all-errors --retry-max-time 60 -o "$part" "$MAVEN_CENTRAL/$1"; then
      echo "cannot download $MAVEN_CENTRAL/$1, trying $MAVEN_CENTRAL_MIRROR" >&2
      curl -fsSL --retry 5 --retry-all-errors -o "$part" "$MAVEN_CENTRAL_MIRROR/$1" ||
        { rm -f "$part"; die "cannot download $1 from $MAVEN_CENTRAL or $MAVEN_CENTRAL_MIRROR"; }
    fi
    mv "$part" "$file"
  fi
  actual="$(sha256_of "$file")"
  [ "$actual" = "$2" ] || { rm -f "$file"; die "${1##*/} has sha256 $actual, expected $2"; }
  printf '%s\n' "$file"
}
GENERATOR="$(fetch "org/openapitools/openapi-generator-cli/$GENERATOR_VERSION/openapi-generator-cli-$GENERATOR_VERSION.jar" "$GENERATOR_SHA256")" || exit 1
SPEC_JAR="$(fetch "org/operaton/bpm/operaton-engine-rest-openapi/$VERSION/operaton-engine-rest-openapi-$VERSION.jar" "$SHA256")" || exit 1

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
unzip -q "$SPEC_JAR" openapi.json -d "$WORK" || die "$SPEC_JAR has no openapi.json"

ARGS=(generate -i "$WORK/openapi.json" -c "$CONFIG" -o "$WORK/out" --additional-properties hideGenerationTimestamp=true)
[ ! -d "$EXT/openapi/templates" ] || ARGS+=(-t "$EXT/openapi/templates")
echo "Generating $EXT from the REST API of Operaton $VERSION (OpenAPI Generator $GENERATOR_VERSION)" >&2
java -jar "$GENERATOR" "${ARGS[@]}" >"$WORK/generator.log" 2>&1 || { cat "$WORK/generator.log" >&2; die "$EXT: OpenAPI Generator failed"; }

if [ -f "$EXT/openapi/postprocess.sh" ]; then
  (cd "$EXT" && bash -euo pipefail openapi/postprocess.sh "$WORK/out") >&2 || die "$EXT: openapi/postprocess.sh failed"
fi

# what a local build leaves beside the sources, ignored by git
EXCLUDE=(-x __pycache__)
[ "$EXT" != clients/dotnet-rest ] || EXCLUDE+=(-x bin -x obj)
STATUS=0
for path in "${OUTPUTS[@]}"; do
  [ -e "$WORK/out/$path" ] || die "$EXT: the generator produced no '$path' (output in $SPEC)"
done
for path in "${OUTPUTS[@]}"; do
  if [ "$CHECK" = --check ]; then
    if ! diff -r "${EXCLUDE[@]}" "$EXT/$path" "$WORK/out/$path" >"$WORK/diff" 2>&1; then
      head -100 "$WORK/diff" >&2
      STATUS=1
    fi
  else
    rm -rf "${EXT:?}/$path"
    mkdir -p "$(dirname "$EXT/$path")"
    cp -R "$WORK/out/$path" "$EXT/$path"
  fi
done
[ "$STATUS" -eq 0 ] || die "$EXT: the generated code is not up to date or was edited by hand: run tools/rest-client/generate.sh $EXT"
if [ "$CHECK" = --check ]; then echo "$EXT: the generated code is up to date" >&2; else echo "$EXT: generated ${OUTPUTS[*]}" >&2; fi
