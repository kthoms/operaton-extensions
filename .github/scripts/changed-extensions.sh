#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Usage: changed-extensions.sh [--skip-build-marker] [--cap <threshold> <sample>] <base-ref> <head-ref>
#
# Prints a JSON array of the extension paths (<kinds>/<name>) whose tree changed between the
# merge base of <base-ref> and <head-ref>, and <head-ref>; e.g. ["connectors/kafka"].
#
# All extensions (that exist at <head-ref>) are selected when
#   - <base-ref> is empty, all zeros (a new branch) or not known to the repository,
#   - a shared build input changed: parent/, compatibility/, the root pom.xml (except a change that
#     only adds or removes <module>tools/<name></module> lines, which selects nothing), the Maven wrapper
#     (mvnw, mvnw.cmd, .mvn/), .github/workflows/build.yml or a script every build or the matrix
#     computation runs (BUILD_SCRIPTS_RE below). A script only the client builds or only the Maven
#     builds run selects those. The other scripts (release, manifest and catalog tooling) are
#     covered by the changes job itself: their tests and the structure check of every extension.
# A change to plugins/pom.xml, connectors/pom.xml or clients/pom.xml selects every extension of
# that kind (every Maven client, for clients/pom.xml) — unless every added or removed line of the
# diff is a whole <module>...</module> entry (what tools/new-extension.sh does for every new
# extension, anywhere in the file): that selects nothing beyond the registered extensions themselves
# (whose own files select them anyway; for a removal there is nothing left to build). An added
# <module> line that names no extension (no <kinds>/<name>/extension.yml at <head-ref>) fails the
# selection: such a module breaks every Maven build. Any other change to those files (a property, a
# comment, a module line split across several lines) still selects every extension of that kind. A
# change to tools/rest-client/ selects the REST API clients whose code it generates (clients/*-rest,
# except the ones built with Maven). A change to tools/bridge-generator/ (not Markdown-only; Markdown
# under src/ counts) selects every bridge plugin (plugins/*-bridge).
# A change inside an extension selects it, unless every changed file of it is documentation or
# metadata that no build reads: Markdown files and its docs/ folder (outside any src/ folder; a
# client's own README.md and CHANGELOG.md excepted, which its package carries), origin.yml (the
# record of the upstream a port follows) and extension.yml
# when the keys
# the build reads (id, kind, buildSystem, compatibility) are unchanged. Those changes are checked
# by the structure check of the changes job, not by a build.
# Deleted extensions are not listed. See docs/conventions/repository-design.md#ci-buildyml.
#
# --skip-build-marker (build.yml passes it when the pull request title or the pushed head commit
# message carries [skip-build]): when every changed file that would select a build changes only
# its leading comment block (comment_only.py: a license header), nothing is selected. When one
# of them changes anything else, or the check itself fails, the marker is ignored with a warning
# and the selection is the one without it. comment_only.py is not a build input either (like
# ext.py): its tests run in the changes job of every build.
#
# --cap <threshold> <sample> (build.yml passes --cap 10 3): when more than <threshold> extensions are
# selected, only <sample> of them are printed, spread evenly over the sorted selection and starting at
# an offset taken from <head-ref>'s commit id, so that successive wide changes build different ones.
# A deliberate gap, accepted to stay below GitHub's 256 jobs per matrix (every selected extension
# runs once per declared minor): the extensions left out are listed in a warning and not built, nor
# later unless a change selects them again.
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

SKIP_MARKER=false
CAP_THRESHOLD=""
CAP_SAMPLE=""
while [ $# -gt 0 ]; do
  case "$1" in
    --skip-build-marker) SKIP_MARKER=true; shift ;;
    --cap)
      [ $# -ge 3 ] || die "--cap needs <threshold> <sample>"
      [[ "$2" =~ ^(0|[1-9][0-9]*)$ && "$3" =~ ^[1-9][0-9]*$ ]] ||
        die "--cap needs two whole numbers without leading zeros, the sample at least 1: got '$2' '$3'"
      [ "$3" -le "$2" ] || die "--cap: the sample ($3) must not exceed the threshold ($2)"
      CAP_THRESHOLD="$2"; CAP_SAMPLE="$3"; shift 3 ;;
    --*) die "unknown option '$1'" ;;
    *) break ;;
  esac
done
[ $# -eq 2 ] || die "usage: $0 [--skip-build-marker] [--cap <threshold> <sample>] <base-ref> <head-ref>"
BASE="$1"
HEAD="$2"
cd_repo_root

git rev-parse --verify --quiet "$HEAD^{commit}" >/dev/null || die "unknown head ref '$HEAD'"

ALL_EXTENSIONS="$(list_extensions "$HEAD")"

emit() { # prints the given newline-separated list as JSON (sampled under --cap)
  local list count
  list="$(printf '%s\n' "$1" | sed '/^$/d' | LC_ALL=C sort -u)"
  if [ -z "$list" ]; then echo '[]'; return; fi
  count="$(printf '%s\n' "$list" | wc -l | tr -d ' ')"
  if [ -n "$CAP_THRESHOLD" ] && [ "$count" -gt "$CAP_THRESHOLD" ]; then
    list="$(cap_sample "$list" "$count")"
  fi
  printf '%s\n' "$list" | jq -R . | jq -cs .
}

cap_sample() { # <sorted list> <count>: CAP_SAMPLE entries spread over the list, offset by the head commit
  local list="$1" count="$2" sha offset i idx picked="" skipped
  sha="$(git rev-parse --verify "$HEAD^{commit}")" || die "cannot resolve '$HEAD' for the --cap offset"
  offset=$(( 16#${sha:0:7} % count ))
  for (( i = 0; i < CAP_SAMPLE; i++ )); do
    idx=$(( (offset + i * count / CAP_SAMPLE) % count + 1 ))
    picked="$picked
$(printf '%s\n' "$list" | sed -n "${idx}p")"
  done
  picked="$(printf '%s\n' "$picked" | sed '/^$/d' | LC_ALL=C sort -u)"
  skipped="$(LC_ALL=C comm -23 <(printf '%s\n' "$list") <(printf '%s\n' "$picked") | tr '\n' ' ')"
  warn "--cap: $count extensions selected, more than $CAP_THRESHOLD: building only $(printf '%s\n' "$picked" | tr '\n' ' ')(not built: ${skipped% })"
  printf '%s\n' "$picked"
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

# aggregator_modules <file> [<line-regex> [<prefix>]]: the modules whose <module> line the change to the
# aggregator <file> adds or removes, one per line, as +<prefix><name> or -<prefix><name> (default prefix:
# the kind folder of <file>)
# (exit 0); exit 1 when it changes anything but such lines and blank lines; exit 2 when its diff cannot
# be read
# in a variable: a backslash before < in a literal [[ =~ ]] pattern is a word boundary on some platforms
MODULE_LINE_RE='^[[:space:]]*<module>([A-Za-z0-9][A-Za-z0-9._-]*)</module>[[:space:]]*$'
# a tool registered in the root reactor (tools/<name>): its own path rules below select what it builds
TOOL_MODULE_LINE_RE='^[[:space:]]*<module>(tools/[A-Za-z0-9][A-Za-z0-9._-]*)</module>[[:space:]]*$'
aggregator_modules() { # <file>
  local file="$1" re="${2:-$MODULE_LINE_RE}" prefix="${3-${1%%/*}/}" diff line sign in_hunk=false
  diff="$(git -c core.quotePath=false diff -U0 --no-renames "$FROM" "$HEAD" -- "$file")" || return 2
  while IFS= read -r line; do
    case "$line" in
      @@*) in_hunk=true; continue ;;
    esac
    # before the first hunk: the diff header (its ---/+++ lines included); in a hunk (-U0, no context lines)
    # every line is an added or removed one, whatever its text starts with
    [ "$in_hunk" = true ] || continue
    case "$line" in
      [+-]*) sign="${line:0:1}" line="${line:1}" ;;
      *) continue ;; # "\ No newline at end of file"
    esac
    [[ "$line" =~ ^[[:space:]]*$ ]] && continue
    [[ "$line" =~ $re ]] || return 1
    echo "$sign$prefix${BASH_REMATCH[1]}"
  done <<<"$diff"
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
ALL_REASON=""  # set when a shared build input changed: every extension is selected
BUILD_FILES=() # the changed files that select a build (what --skip-build-marker checks)
all_for() { # <reason>: without the marker, select every extension now (nothing can add to that)
  [ -n "$ALL_REASON" ] || ALL_REASON="$1"
  [ "$SKIP_MARKER" = true ] || select_all "$1"
}
while IFS= read -r f; do
  [ -n "$f" ] || continue
  case "$f" in
    pom.xml)
      rc=0
      tools="$(aggregator_modules "$f" "$TOOL_MODULE_LINE_RE" "")" || rc=$?
      if [ "$rc" -eq 0 ]; then
        while IFS= read -r m; do # a registered tool must exist: a module path to nowhere breaks every build
          case "$m" in
            +*) git cat-file -e "$HEAD:${m:1}/pom.xml" 2>/dev/null ||
                  die "$f registers <module>${m:1}</module>, but ${m:1}/pom.xml does not exist at $HEAD" ;;
          esac
        done <<<"$tools"
        echo "$f: only <module> lines of tools/ changed; the tools' own changes select what they build" >&2
      elif [ "$rc" -eq 1 ]; then
        BUILD_FILES+=("$f")
        all_for "shared build input '$f' changed"
      else
        die "$f: cannot read its diff between $FROM and $HEAD"
      fi ;;
    parent/* | compatibility/* | mvnw | mvnw.cmd | .mvn/* | .github/workflows/build.yml)
      BUILD_FILES+=("$f")
      all_for "shared build input '$f' changed" ;;
    .github/scripts/*)
      if [[ "$f" =~ $BUILD_SCRIPTS_RE ]]; then
        BUILD_FILES+=("$f")
        all_for "build script '$f' changed"
      elif [[ "$f" =~ $CLIENT_SCRIPTS_RE ]]; then
        BUILD_FILES+=("$f")
        SELECTED="$SELECTED
$(clients_built_with other)"
      elif [[ "$f" =~ $MAVEN_SCRIPTS_RE ]]; then
        BUILD_FILES+=("$f")
        SELECTED="$SELECTED
$(printf '%s\n' "$ALL_EXTENSIONS" | grep -E '^(plugins|connectors)/' || true)
$(clients_built_with maven)"
      fi ;;
    tools/rest-client/*)
      case "$f" in */src/*) ;; *.md) continue ;; esac # Markdown under src/ may be read by the build
      BUILD_FILES+=("$f")
      clients="$(clients_built_with other)" # on its own: a failure must not end in the filter's || true
      SELECTED="$SELECTED
$(grep -E -- '-rest$' <<<"$clients" || true)" ;;
    tools/bridge-generator/*)
      case "$f" in */src/*) ;; *.md) continue ;; esac # Markdown under src/ may be read by the build
      BUILD_FILES+=("$f")
      SELECTED="$SELECTED
$(printf '%s\n' "$ALL_EXTENSIONS" | grep -E '^plugins/[^/]+-bridge$' || true)" ;;
    plugins/pom.xml | connectors/pom.xml | clients/pom.xml)
      rc=0
      modules="$(aggregator_modules "$f")" || rc=$?
      if [ "$rc" -eq 0 ]; then
        echo "$f: only <module> lines changed: selecting the registered extensions among them (none for a deleted one)" >&2
        counted=false
        while IFS= read -r m; do
          [ -n "$m" ] || continue
          if grep -qxF -- "${m:1}" <<<"$ALL_EXTENSIONS"; then
            # it selects a build, so [skip-build] must see it (re-registering an existing extension changes no file of it)
            [ "$counted" = true ] || { BUILD_FILES+=("$f"); counted=true; }
            SELECTED="$SELECTED
${m:1}"
          elif [ "${m:0:1}" = + ]; then # a module path to nowhere, or to a folder that is no extension
            die "$f registers <module>${m#*/}</module>, but ${m:1}/extension.yml does not exist at $HEAD"
          fi # a removed module of a deleted extension: nothing to build
        done <<<"$modules"
      elif [ "$rc" -eq 1 ] && [ "$f" = clients/pom.xml ]; then
        BUILD_FILES+=("$f")
        SELECTED="$SELECTED
$(clients_built_with maven)"
      elif [ "$rc" -eq 1 ]; then
        BUILD_FILES+=("$f")
        kinds="${f%%/*}"
        SELECTED="$SELECTED
$(printf '%s\n' "$ALL_EXTENSIONS" | grep "^$kinds/" || true)"
      else
        die "$f: cannot read its diff between $FROM and $HEAD"
      fi ;;
    plugins/*/* | connectors/*/* | clients/*/*)
      ext="$(echo "$f" | cut -d/ -f1-2)"
      if no_build_needed "$ext" "$f"; then
        echo "$f: documentation or metadata only, no build needed" >&2
      elif grep -qxF "$ext" <<<"$ALL_EXTENSIONS"; then
        BUILD_FILES+=("$f")
        SELECTED="$SELECTED
$ext"
      fi ;;
  esac
done <<EOF
$CHANGED
EOF

# [skip-build]: honoured only when every file that selects a build changes comments only. Fails
# closed: a non-comment change (exit 1, each file reported) or a failing check (any other exit)
# keeps the selection made above.
if [ "$SKIP_MARKER" = true ] && [ ${#BUILD_FILES[@]} -gt 0 ]; then
  if python3 "$SCRIPTS_DIR/comment_only.py" "$FROM" "$HEAD" "${BUILD_FILES[@]}"; then
    msg="[skip-build] honoured: the ${#BUILD_FILES[@]} changed build inputs change their leading comment block only; no extension is built"
    if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::notice::$msg" >&2; else echo "$msg" >&2; fi
    echo '[]'
    exit 0
  else
    rc=$?
    [ "$rc" -eq 1 ] || warn "[skip-build] ignored: the comment-only check failed (exit $rc)"
    warn "[skip-build] ignored: building as without the marker"
  fi
fi
[ -z "$ALL_REASON" ] || select_all "$ALL_REASON"
emit "$SELECTED"
