#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Usage: release-metadata.sh <ext-path> <version> [--if-newer]
#
# Records <version> as the released version of one extension in the files that tell users what to
# install, and prints the files that changed (for `git add`):
#   <ext>/extension.yml      `version` of every entry in `coordinates` (read by operaton-starter)
#   <ext>/**/*.md            Maven: <version> of the extension's own <dependency> blocks and the
#                            <artifactId>-<version>.jar names (CHANGELOG.md excluded)
#   README.md                the catalog's Status column ("<version> - Incubating" below 1.0)
#   .operaton-starter.yml    regenerated (includes only; unchanged unless an extension was added)
#
# With --if-newer nothing is changed when the manifest already records <version> or a newer one
# (develop after a patch release of an older line). Fails when the manifest is invalid or a Maven
# extension's documentation has no <dependency> block of its own to update.
set -euo pipefail
. "$(dirname "$0")/lib.sh"

[ $# -eq 2 ] || { [ $# -eq 3 ] && [ "$3" = --if-newer ]; } || die "usage: $0 <ext-path> <version> [--if-newer]"
EXT="${1%/}"
VERSION="$2"
cd_repo_root

if [ "${3:-}" = --if-newer ]; then
  CURRENT="$(ext_py released-version "$EXT")" && STATUS=0 || STATUS=$?
  case "$STATUS" in
    0) if [ "$(printf '%s\n%s\n' "$CURRENT" "$VERSION" | sort -V | tail -1)" = "$CURRENT" ]; then
         echo "$EXT: records $CURRENT already, $VERSION is not newer; left as is" >&2
         exit 0
       fi ;;
    3) ;; # not released yet
    *) die "$EXT: cannot read the released version from extension.yml" ;;
  esac
fi

ext_py set-release-version "$EXT" "$VERSION"
python3 tools/generate-catalog.py >&2
git ls-files --modified -- README.md .operaton-starter.yml
echo "$EXT: released version $VERSION recorded" >&2
