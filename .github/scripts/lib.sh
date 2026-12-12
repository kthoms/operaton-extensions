# shellcheck shell=bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Shared helpers, sourced by the scripts in .github/scripts. Not executable on its own.
# Written for bash 3.2+ so the scripts run unchanged on macOS and on the Ubuntu runners.

SCRIPTS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# Folders that hold extensions: <kinds>/<name>/
EXTENSION_KINDS="plugins connectors clients"

# The one long-lived branch that carries the patch releases of every released extension, each at
# its latest released minor line. See docs/conventions/repository-design.md#release.
RELEASE_BRANCH_NAME="release"

# Prints an error (as a GitHub annotation when running in Actions) and exits.
die() {
  if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::error::$*" >&2; else echo "ERROR: $*" >&2; fi
  exit 1
}

# A release is finished when the GitHub release of its tag exists: the tag is pushed before the
# registries are published, and JReleaser creates the GitHub release only after the Maven Central
# deploy (clients: after the publish jobs). With REQUIRE_GITHUB_RELEASE=true (the jobs of release.yml
# that run after the releases) a tag without its GitHub release counts as not released; otherwise
# (dry runs, local use) the tag alone counts. Any error other than "not found" fails loudly.
release_finished() { # <tag>
  git rev-parse -q --verify "refs/tags/$1" >/dev/null || return 1
  [ "${REQUIRE_GITHUB_RELEASE:-false}" = true ] || return 0
  [ -n "${GITHUB_REPOSITORY:-}" ] || die "REQUIRE_GITHUB_RELEASE=true needs GITHUB_REPOSITORY"
  local out
  if out="$(gh api "repos/$GITHUB_REPOSITORY/releases/tags/$1" --jq .tag_name 2>&1)"; then return 0; fi
  case "$out" in
    *"HTTP 404"*) return 1 ;;
    *) die "cannot read the GitHub release of $1: $out" ;;
  esac
}

warn() {
  if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::warning::$*" >&2; else echo "WARNING: $*" >&2; fi
}

ext_py() { python3 "$SCRIPTS_DIR/ext.py" "$@"; }

# cd to the repository root (all paths in the scripts are relative to it).
cd_repo_root() {
  local root
  root="$(git rev-parse --show-toplevel 2>/dev/null)" || die "not inside a git repository"
  cd "$root" || die "cannot cd to $root"
}

# Lists every extension path (<kinds>/<name>) that exists at <ref> (default: the working tree).
# An extension is any folder directly below plugins/, connectors/ or clients/; check-structure.sh
# rejects one without a manifest, so a forgotten extension.yml cannot hide an extension from CI.
# An unreadable <ref> fails (with git's error) under `set -o pipefail`: callers that loop over the
# result capture it first (`exts="$(list_extensions "$ref")" || die ...`).
list_extensions() {
  local ref="${1:-}" kinds_re
  kinds_re="$(echo "$EXTENSION_KINDS" | tr ' ' '|')"
  if [ -n "$ref" ]; then
    git -c core.quotePath=false ls-tree -r --name-only "$ref" -- $EXTENSION_KINDS
  else
    git -c core.quotePath=false ls-files --cached --others --exclude-standard -- $EXTENSION_KINDS 2>/dev/null
  fi | { grep -E "^($kinds_re)/[^/]+/" || true; } | cut -d/ -f1-2 | sort -u
}

# The base build.yml passes to check-structure.sh --since: empty (every deviation fails) except on
# `release`. A pull request into `release`: the first parent of the checked-out merge commit, the
# tip of `release` it merges into (never pull_request.base.sha, which can be older than the tip: a
# deviation fixed on `release` since then and re-introduced by the pull request would pass). A push
# to `release`: the commit before the push.
structure_since() { # <event> <pr-base-ref> <ref-name> <push-before>
  case "$1" in
    pull_request)
      [ "$2" = "$RELEASE_BRANCH_NAME" ] || return 0
      git rev-parse --verify --quiet "HEAD^2^{commit}" >/dev/null ||
        die "HEAD is not the merge commit of a pull request into $RELEASE_BRANCH_NAME: no base to compare the structure with"
      git rev-parse --verify "HEAD^1^{commit}" ;;
    push) [ "$3" != "$RELEASE_BRANCH_NAME" ] || echo "$4" ;;
  esac
}

# Reads a manifest key; lists come back comma-joined. Empty output and status 3 when missing.
manifest_get() { ext_py manifest "$1" "$2"; }

# "plugins" -> "plugin", "connectors" -> "connector", "clients" -> "client"
kind_of_path() { echo "${1%%/*}" | sed 's/s$//'; }

# Prints a JSON array of the arguments.
json_array() { if [ $# -eq 0 ]; then echo '[]'; else jq -cn '$ARGS.positional' --args "$@"; fi; }

# The Maven artifact modules of a Java extension, as a comma-separated -pl list:
# sub-folders named <name>-<kind>* that contain a pom.xml (never example/).
artifact_modules() {
  local ext="$1" kind name d out=""
  kind="$(kind_of_path "$ext")"
  name="${ext#*/}"
  for d in "$ext"/"$name"-"$kind" "$ext"/"$name"-"$kind"-*; do
    [ -f "$d/pom.xml" ] || continue
    out="${out:+$out,}$d"
  done
  echo "$out"
}
