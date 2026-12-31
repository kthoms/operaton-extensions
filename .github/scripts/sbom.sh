#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Usage: sbom.sh <ext-path> <version> <out-dir>
#
# Writes the CycloneDX SBOM (JSON) of one extension release to <out-dir>/<kinds>-<name>-<version>.cdx.json
# and prints its path. Run by release-extension.yml after the release version is set, the extension
# is built (dependencies resolved) and the release commit is tagged; modeled on operaton/operaton's
# .devenv/scripts/build/build-sbom.sh. The SBOM is an inventory of what the released artifacts need
# at runtime: test and development dependencies are left out, and it has no vulnerabilities section
# (vulnerability analysis is the job of the consumer, e.g. OWASP Dependency-Track).
#
#   build     generator                                            leaves out tests/dev by
#   maven     cyclonedx-maven-plugin makeAggregateBom (parent/pom.xml)  includeTestScope=false; only the staged modules
#   npm       npm sbom (npm's own)                                 --omit dev
#   python    cyclonedx-py environment (tools/sbom/requirements.txt)   a venv with the package's runtime dependencies only
#   cargo     cargo-cyclonedx (CARGO_CYCLONEDX_VERSION below)       run on a consumer crate, pruned to what `cargo tree` resolves for it
#   go        cyclonedx-gomod mod (tools/sbom/go.mod)              test imports are left out (no -test)
#   dotnet    CycloneDX .NET tool (tools/sbom/.config/dotnet-tools.json)  the src/ project only, --exclude-dev
#   composer  trivy fs on composer.json + composer.lock (tools/sbom/Dockerfile)  require-dev is never included
#   ruby      trivy fs on a Gemfile.lock resolved from the gemspec alone   the Gemfile's groups are never resolved
#   bash      the component alone (curl and jq come from the machine, nothing is bundled)
#
# Every SBOM is then checked (sbom_check.py check), and the release fails on any problem:
# - its root component carries the release version and the extension's own purl (Maven: the
#   extension's groupId and reactor root; the others: the package name in the package's manifest);
# - it has no vulnerabilities section, and every component has a purl;
# - none of its components is a test/dev-only dependency, as the build tool itself reports them
#   (Maven: reached only through test-scoped paths of a deployed module, npm and composer dev
#   packages, the Python dev extras, Cargo dev-dependencies, Go test imports, the .NET test
#   projects, the Ruby Gemfile groups);
# - every runtime dependency the build tool resolves is in it (not Maven: every staged module is
#   checked to be in it instead), so an empty or truncated inventory fails;
# - for Maven, the per-module SBOMs the release build staged for Maven Central pass the same checks.
# Last, the CycloneDX CLI validates it against the schema (cyclonedx validate --fail-on-errors), and the
# working tree must be as it was before (no generator may change a file the release commit holds).
# Every list the checks compare is written to a file by a plain command first, so a failing tool
# fails this script (set -e), never yields an empty list.
#
# Needs the extension's toolchain (as the release job sets it up), python3, jq and docker (trivy and
# the CycloneDX CLI run as the images pinned in tools/sbom/Dockerfile).
set -euo pipefail
. "$(dirname "$0")/lib.sh"

[ $# -eq 3 ] || die "usage: $0 <ext-path> <version> <out-dir>"
EXT="${1%/}"
VERSION="$2"
OUT_DIR="$3"
cd_repo_root
REPO="$(pwd)"
[[ "$EXT" =~ ^(plugins|connectors|clients)/[a-z0-9]+(-[a-z0-9]+)*$ ]] || die "'$EXT' is not an extension path"
[ -f "$EXT/extension.yml" ] || die "$EXT has no extension.yml"
BUILD="$(manifest_get "$EXT" buildSystem)" || die "$EXT: extension.yml has no 'buildSystem'"
case "$OUT_DIR" in /*) ;; *) OUT_DIR="$REPO/$OUT_DIR" ;; esac
# the version the build files carry (set by release-git.sh prepare) is the release version; go has
# none (its version is the tag, checked below)
if [ "$BUILD" != go ]; then
  BUILD_VERSION="$(ext_py version "$EXT")" || die "$EXT: cannot read the version of its build files"
  [ "$BUILD_VERSION" = "$VERSION" ] || die "$EXT: the build files carry version '$BUILD_VERSION', not the release version '$VERSION'"
fi

# cargo-cyclonedx has no manifest Dependabot can follow: update this pin by hand (like bats-core in client-build.sh)
CARGO_CYCLONEDX_VERSION=0.5.10

# under the repository, not /tmp: trivy's container mounts a folder of it (Colima shares $HOME only)
WORK="$REPO/target/sbom-work/${EXT//\//-}"
rm -rf "$WORK"
mkdir -p "$WORK" "$OUT_DIR"
git status --porcelain --untracked-files=all > "$WORK/status-before.txt"
RAW="$WORK/raw.cdx.json"
DEV_ONLY="$WORK/dev-only.txt"
RUNTIME="$WORK/runtime.txt"
: > "$DEV_ONLY"
IDENTITY=""
ROOT_PURL=""
KEEP=()

run() { echo "+ $*" >&2; "$@"; }

image_of() { # <stage name in tools/sbom/Dockerfile>
  local image
  image="$(awk -v stage="$1" 'toupper($1) == "FROM" && toupper($3) == "AS" && $4 == stage { print $2 }' "$REPO/tools/sbom/Dockerfile")"
  [ -n "$image" ] || die "tools/sbom/Dockerfile has no stage '$1'"
  echo "$image"
}

# CycloneDX CLI: reads stdin, writes stdout (no shared folder)
cdx_cli() { run docker run --rm -i "$(image_of cyclonedx-cli)" "$@"; }

# converts a generator's CycloneDX JSON to schema 1.6, the version every SBOM here has
to_spec_1_6() { # <in file> <out file>
  cdx_cli convert --input-format json --output-format json --output-version v1_6 < "$1" > "$2"
}

# trivy without the vulnerability scanner (the SBOM is an inventory; see operaton/operaton#3855).
# It reads a folder holding only copies of the lockfiles, mounted read-only, and writes the newest
# CycloneDX schema, converted to 1.6
trivy_sbom() { # <dir holding the lockfile> <out file>
  run docker run --rm -v "$1":/src:ro "$(image_of trivy)" fs --quiet --scanners license --format cyclonedx /src > "$WORK/trivy.cdx.json"
  to_spec_1_6 "$WORK/trivy.cdx.json" "$2"
}

# minus <a> <b> <out>: the lines of file a that are not in file b (both sorted, unique)
minus() { comm -23 "$1" "$2" > "$3"; }

# a name that goes into generated TOML or Ruby source unquoted by any library
plain_name() { [[ "$1" =~ ^[A-Za-z0-9_.-]+$ ]] || die "$EXT: unexpected package name '$1'"; }

python_names() { # <python> : the installed distributions as pypi keys
  "$1" - <<'PY'
import importlib.metadata as md, re
for dist in md.distributions():
    print("pypi:/" + re.sub(r"[-_.]+", "-", dist.metadata["Name"]).lower())
PY
}

case "$BUILD" in
  maven)
    # the published modules: what the release build staged (`deploy -DaltDeploymentRepository=...`
    # into <ext>/target/staging-deploy), never the examples
    STAGING="$EXT/target/staging-deploy"
    [ -d "$STAGING" ] || die "$EXT: no $STAGING (the SBOM is made after the release build has staged the artifacts)"
    find "$STAGING" -name '*.pom' > "$WORK/staged-poms.txt"
    while IFS= read -r pom; do basename "$(dirname "$(dirname "$pom")")"; done < "$WORK/staged-poms.txt" |
      sort -u > "$WORK/deployed.txt"
    [ -s "$WORK/deployed.txt" ] || die "$EXT: $STAGING holds no POM"
    pom_field() { python3 -c 'import sys, xml.etree.ElementTree as ET
ns = {"m": "http://maven.apache.org/POM/4.0.0"}
root = ET.parse(sys.argv[1]).getroot()
value = root.findtext("m:" + sys.argv[2], namespaces=ns) or root.findtext("m:parent/m:" + sys.argv[2], namespaces=ns)
if not value:
    sys.exit(sys.argv[1] + " has no " + sys.argv[2])
print(value)' "$1" "$2"; }
    ROOT_ID="$(pom_field "$EXT/pom.xml" artifactId)"
    GROUP_ID="$(pom_field "$EXT/pom.xml" groupId)"
    # the extension's reactor root names the SBOM (it is not deployed itself)
    ROOT_PURL="pkg:maven/$GROUP_ID/$ROOT_ID@"
    find "$EXT" -name pom.xml -not -path '*/target/*' -not -path '*/node_modules/*' > "$WORK/poms.txt"
    excludes=""
    while IFS= read -r pom; do
      id="$(pom_field "$pom" artifactId)"
      [ "$id" = "$ROOT_ID" ] && continue
      grep -qxF "$id" "$WORK/deployed.txt" || excludes="${excludes:+$excludes,}$id"
    done < "$WORK/poms.txt"
    # skipNotDeployed is off here (the root is not deployed): every module that is not staged is excluded by name
    MVN=("$REPO/.github/scripts/mvn-retry.sh" -B -ntp -q -f "$EXT/pom.xml")
    run "${MVN[@]}" org.cyclonedx:cyclonedx-maven-plugin:makeAggregateBom -Dcyclonedx.skipNotDeployed=false \
      -DexcludeArtifactId="$excludes" -DoutputReactorProjects=false -Dcyclonedx.skipAttach=true \
      -DoutputDirectory="$WORK" -DoutputName=raw.cdx
    [ -f "$WORK/raw.cdx.json" ] || die "$EXT: makeAggregateBom wrote no $WORK/raw.cdx.json"
    # test-only = reached only through test-scoped paths, in every deployed module (the verbose tree
    # keeps the paths Maven's mediation drops: a test-scoped declaration does not hide a runtime path)
    run "${MVN[@]}" org.apache.maven.plugins:maven-dependency-plugin:tree -Dverbose -DoutputType=json \
      -DoutputFile=target/sbom-dependency-tree.json -DappendOutput=false
    find "$EXT" -path '*/target/sbom-dependency-tree.json' -not -path '*/node_modules/*' > "$WORK/trees.txt"
    : > "$WORK/modules.txt"
    while IFS= read -r deps; do
      printf '%s\t%s\n' "$(pom_field "$(dirname "$(dirname "$deps")")/pom.xml" artifactId)" "$deps" >> "$WORK/modules.txt"
    done < "$WORK/trees.txt"
    # every deployed module has its tree (maven-test-only also refuses a deployed module without one)
    cut -f1 "$WORK/modules.txt" > "$WORK/tree-modules.txt"
    while IFS= read -r id; do
      grep -qxF "$id" "$WORK/tree-modules.txt" || die "$EXT: dependency:tree wrote no tree for the staged module $id"
    done < "$WORK/deployed.txt"
    python3 "$REPO/.github/scripts/sbom_check.py" maven-test-only "$WORK/modules.txt" --deployed "$WORK/deployed.txt" > "$DEV_ONLY"
    # every staged module is in the SBOM
    while IFS= read -r id; do
      jq -e --arg p "pkg:maven/$GROUP_ID/$id@" '[.components[]?.purl // empty] | any(startswith($p))' "$RAW" >/dev/null ||
        die "$EXT: the staged module $id is not in the SBOM"
    done < "$WORK/deployed.txt"
    # the staged modules are the runtime reference (checked above): no further list
    RUNTIME=""
    ;;

  npm)
    [ -f "$EXT/package-lock.json" ] || die "$EXT has no package-lock.json"
    # npm writes schema 1.5: converted to 1.6 like the other generators' output
    (cd "$EXT" && run npm sbom --sbom-format cyclonedx --omit dev --package-lock-only) > "$WORK/npm.cdx.json"
    to_spec_1_6 "$WORK/npm.cdx.json" "$RAW"
    # npm sbom names the root after the folder: the identity names the package (the version npm read is checked)
    NAME="$(jq -r .name "$EXT/package.json")"
    IDENTITY="$(jq -cn --arg n "$NAME" --arg v "$VERSION" '{type: "library", name: ($n | sub("^@[^/]+/"; "")),
      purl: ("pkg:npm/" + ($n | sub("^@"; "%40")) + "@" + $v)} + (if ($n | startswith("@")) then {group: ($n | split("/")[0])} else {} end)')"
    ROOT_PURL="pkg:npm/${NAME/#@/%40}@"
    # the lockfile's packages by their real name (an alias installs a package under another folder
    # name), split into the ones only devDependencies pull in (npm marks them dev) and the rest
    npm_keys() { # <jq select on .value>
      jq -r ".packages | to_entries[] | select(.key != \"\" and ($1)) | (.value.name // (.key | sub(\".*node_modules/\"; \"\")))
        | \"npm:\" + (if startswith(\"@\") then ascii_downcase else \"/\" + ascii_downcase end)" "$EXT/package-lock.json" | sort -u
    }
    npm_keys '.value.dev == true' > "$DEV_ONLY"
    npm_keys '(.value.dev // false) == false and (.value.optional // false) == false and (.value.link // false) == false' > "$RUNTIME"
    ;;

  python)
    [ -x "$EXT/.venv/bin/python" ] || die "$EXT: no .venv (run client-build.sh $EXT install first: its dev environment is the reference for the dev-only check)"
    NAME="$(python3 -c 'import sys, tomllib; print(tomllib.load(open(sys.argv[1], "rb"))["project"]["name"])' "$EXT/pyproject.toml")"
    run python3 -m venv "$WORK/tool"
    # every distribution pinned with its hashes (tools/sbom/requirements.txt is compiled from requirements.in)
    run "$WORK/tool/bin/python" -m pip install -q --require-hashes --only-binary :all: -r "$REPO/tools/sbom/requirements.txt"
    # the runtime environment: the package with its runtime dependencies (no extras), then the
    # package itself removed again: it is the root component, from pyproject.toml
    run python3 -m venv --without-pip "$WORK/runtime"
    # pinned to the versions the release build installed and tested (its dev environment)
    "$EXT/.venv/bin/python" -m pip freeze --exclude-editable > "$WORK/constraints.txt"
    # built from a copy: building in the extension folder would leave build/ and *.egg-info there
    mkdir "$WORK/src"
    git archive HEAD "$EXT" | tar -x -C "$WORK/src"
    run "$WORK/tool/bin/python" -m pip --python "$WORK/runtime/bin/python" install -q -c "$WORK/constraints.txt" "$WORK/src/$EXT"
    run "$WORK/tool/bin/python" -m pip --python "$WORK/runtime/bin/python" uninstall -q -y "$NAME"
    run "$WORK/tool/bin/cyclonedx-py" environment --of JSON --sv 1.6 --pyproject "$EXT/pyproject.toml" \
      -o "$RAW" "$WORK/runtime/bin/python"
    # cyclonedx-py gives the root no purl: the identity adds it (the version from pyproject.toml is checked)
    PURL_NAME="$(python3 -c 'import re, sys; print(re.sub(r"[-_.]+", "-", sys.argv[1]).lower())' "$NAME")"
    IDENTITY="$(jq -cn --arg n "$NAME" --arg p "$PURL_NAME" --arg v "$VERSION" '{type: "library", name: $n, purl: ("pkg:pypi/" + $p + "@" + $v)}')"
    ROOT_PURL="pkg:pypi/$PURL_NAME@"
    # dev-only: installed in the dev environment (.[dev]) and not in the runtime one
    python_names "$EXT/.venv/bin/python" | sort -u > "$WORK/dev-env.txt"
    python_names "$WORK/runtime/bin/python" | sort -u > "$RUNTIME"
    minus "$WORK/dev-env.txt" "$RUNTIME" "$DEV_ONLY"
    ;;

  cargo)
    NAME="$(python3 -c 'import sys, tomllib; print(tomllib.load(open(sys.argv[1], "rb"))["package"]["name"])' "$EXT/Cargo.toml")"
    plain_name "$NAME"
    run cargo install -q --locked cargo-cyclonedx --version "$CARGO_CYCLONEDX_VERSION" --root "$WORK/cargo"
    # a consumer of the crate: cargo-cyclonedx resolves features with the dev-dependencies of the crate
    # it runs in, so in the client itself a feature only its tests enable (reqwest's multipart) would
    # bring crates into the SBOM that no consumer gets. A path dependency's dev-dependencies are never
    # resolved; the client's lockfile (from the release build) pins the same versions
    mkdir -p "$WORK/consumer/src"
    : > "$WORK/consumer/src/lib.rs"
    printf '[package]\nname = "sbom-consumer"\nversion = "%s"\nedition = "2021"\npublish = false\n\n[dependencies]\n%s = { path = "%s" }\n\n[workspace]\n' \
      "$VERSION" "$NAME" "$REPO/$EXT" > "$WORK/consumer/Cargo.toml"
    [ -f "$EXT/Cargo.lock" ] || die "$EXT has no Cargo.lock (the release build writes it)"
    cp "$EXT/Cargo.lock" "$WORK/consumer/Cargo.lock"
    # cargo-cyclonedx writes schema 1.5 at most: converted to 1.6 like trivy's output
    (cd "$WORK/consumer" && run "$WORK/cargo/bin/cargo-cyclonedx" cyclonedx --format json --spec-version 1.5 --target all \
      --override-filename sbom-raw)
    to_spec_1_6 "$WORK/consumer/sbom-raw.json" "$RAW"
    # cargo-cyclonedx reads `cargo metadata`, whose resolve over-reports features (h2 and indexmap
    # through reqwest's http2 in rust-rest, which cargo does not build): keep exactly what cargo's
    # own resolver builds for the consumer, on every target
    (cd "$WORK/consumer" && cargo tree -q --target all --prefix none --edges normal,build --format '{p}') > "$WORK/consumer-tree.txt"
    awk '$1 != "sbom-consumer" { sub(/^v/, "", $2); print "cargo:/" $1 "@" $2 }' "$WORK/consumer-tree.txt" | sort -u > "$WORK/keep.txt"
    KEEP=(--keep "$WORK/keep.txt")
    awk '$1 != "sbom-consumer" { print "cargo:/" $1 }' "$WORK/consumer-tree.txt" | sort -u > "$RUNTIME"
    IDENTITY="$(jq -cn --arg n "$NAME" --arg v "$VERSION" '{type: "library", name: $n, purl: ("pkg:cargo/" + $n + "@" + $v)}')"
    ROOT_PURL="pkg:cargo/$NAME@"
    # dev-only: in the client's graph with dev-dependencies and not in the one without (every target)
    crates() { # <edges> <out>
      (cd "$EXT" && cargo tree -q --target all --prefix none --edges "$1" --format '{p}') > "$WORK/tree-$1.txt"
      awk '{ print "cargo:/" $1 }' "$WORK/tree-$1.txt" | sort -u > "$2"
    }
    crates normal,build,dev "$WORK/with-dev.txt"
    crates normal,build "$WORK/without-dev.txt"
    minus "$WORK/with-dev.txt" "$WORK/without-dev.txt" "$DEV_ONLY"
    ;;

  go)
    # the version of a Go module is its tag (release-extension.yml tags the release commit before
    # this runs); the generator does not read tags of a module in a sub-folder, the identity sets it
    MODULE="$(cd "$EXT" && go list -m)"
    git tag --points-at HEAD > "$WORK/tags.txt"
    grep -qxF "$EXT/v$VERSION" "$WORK/tags.txt" || die "$EXT: HEAD is not tagged $EXT/v$VERSION"
    (cd "$REPO/tools/sbom" && run go tool cyclonedx-gomod mod -json -licenses -output "$RAW" "$REPO/$EXT")
    IDENTITY="$(jq -cn --arg m "$MODULE" --arg v "$VERSION" '{type: "library", name: $m, purl: ("pkg:golang/" + $m + "@v" + $v + "?type=module")}')"
    ROOT_PURL="pkg:golang/$MODULE@v"
    gomods() { # <out> [-test]
      local out="$1"; shift
      (cd "$EXT" && go list -deps "$@" -f '{{with .Module}}{{.Path}}{{end}}' ./...) > "$out.raw"
      awk 'NF { print "golang:" tolower($0) }' "$out.raw" | sort -u > "$out"
    }
    gomods "$WORK/with-tests.txt" -test
    gomods "$RUNTIME"
    minus "$WORK/with-tests.txt" "$RUNTIME" "$DEV_ONLY"
    ;;

  dotnet)
    shopt -s nullglob
    projects=("$EXT"/src/*/*.csproj)
    tests=("$EXT"/tests/*/*.csproj)
    shopt -u nullglob
    [ "${#projects[@]}" -eq 1 ] || die "$EXT: expected exactly one src/*/*.csproj, found ${#projects[@]}"
    (cd "$REPO/tools/sbom" && run dotnet tool restore >&2)
    (cd "$REPO/tools/sbom" && run dotnet tool run dotnet-CycloneDX "$REPO/${projects[0]}" --exclude-dev \
      --spec-version 1.6 --output-format Json --set-type Library --set-version "$VERSION" -o "$WORK" -fn raw.cdx.json >&2)
    # the tool does not read <Version> from Directory.Build.props (checked above to be the release
    # version, so --set-version only states it) and gives the root no purl: the identity adds it
    PACKAGE_ID="$(python3 -c 'import sys, xml.etree.ElementTree as ET
print(ET.parse(sys.argv[1]).getroot().findtext(".//PackageId") or "")' "${projects[0]}")"
    [ -n "$PACKAGE_ID" ] || die "${projects[0]} has no <PackageId>"
    IDENTITY="$(jq -cn --arg n "$PACKAGE_ID" --arg v "$VERSION" '{type: "library", name: $n, purl: ("pkg:nuget/" + $n + "@" + $v)}')"
    ROOT_PURL="pkg:nuget/$PACKAGE_ID@"
    packages() { # <out> <project>...
      local out="$1" p; shift
      : > "$out.raw"
      for p in "$@"; do (cd "$REPO" && dotnet list "$p" package --include-transitive --format json) >> "$out.raw"; done
      jq -r '.projects[].frameworks[]? | (.topLevelPackages // []) + (.transitivePackages // []) | .[].id
        | "nuget:/" + ascii_downcase' "$out.raw" | sort -u > "$out"
    }
    packages "$RUNTIME" "${projects[0]}"
    if [ "${#tests[@]}" -gt 0 ]; then
      packages "$WORK/tests.txt" "${tests[@]}"
      minus "$WORK/tests.txt" "$RUNTIME" "$DEV_ONLY"
    fi
    ;;

  composer)
    [ -f "$EXT/composer.lock" ] || die "$EXT has no composer.lock"
    NAME="$(jq -r .name "$EXT/composer.json")"
    mkdir "$WORK/lock"
    cp "$EXT/composer.json" "$EXT/composer.lock" "$WORK/lock/"
    trivy_sbom "$WORK/lock" "$RAW"
    IDENTITY="$(jq -cn --arg n "$NAME" --arg v "$VERSION" '{type: "library", group: ($n | split("/")[0]),
      name: ($n | split("/")[1]), purl: ("pkg:composer/" + $n + "@" + $v)}')"
    ROOT_PURL="pkg:composer/$NAME@"
    jq -r '."packages-dev"[]?.name | "composer:" + ascii_downcase' "$EXT/composer.lock" | sort -u > "$DEV_ONLY"
    jq -r '.packages[]?.name | "composer:" + ascii_downcase' "$EXT/composer.lock" | sort -u > "$RUNTIME"
    ;;

  ruby)
    shopt -s nullglob
    gemspecs=("$EXT"/*.gemspec)
    shopt -u nullglob
    [ "${#gemspecs[@]}" -eq 1 ] || die "$EXT: expected exactly one *.gemspec, found ${#gemspecs[@]}"
    NAME="$(cd "$EXT" && ruby -e 'print Gem::Specification.load(ARGV[0]).name' "$(basename "${gemspecs[0]}")")"
    plain_name "$NAME"
    # a consumer of the gem: resolves the gemspec's runtime dependencies only (the Gemfile's
    # development, test and lint groups are the client's own and are never resolved here)
    mkdir "$WORK/gem"
    printf 'source "https://rubygems.org"\ngem "%s", path: "%s"\n' "$NAME" "$REPO/$EXT" > "$WORK/gem/Gemfile"
    # the client's lockfile keeps the versions the release build tested; bundler drops what the consumer does not need
    [ -f "$EXT/Gemfile.lock" ] || die "$EXT has no Gemfile.lock"
    cp "$EXT/Gemfile.lock" "$WORK/gem/Gemfile.lock"
    (cd "$WORK/gem" && BUNDLE_GEMFILE="$WORK/gem/Gemfile" run bundle lock >&2)
    rm "$WORK/gem/Gemfile" # trivy reads the lockfile; the path in the Gemfile is not inside the container
    trivy_sbom "$WORK/gem" "$RAW"
    IDENTITY="$(jq -cn --arg n "$NAME" --arg v "$VERSION" '{type: "library", name: $n, purl: ("pkg:gem/" + $n + "@" + $v)}')"
    ROOT_PURL="pkg:gem/$NAME@"
    # dev-only: in the client's own Gemfile.lock (every group) and not in the consumer's (the gem
    # itself is under PATH, not GEM, in both)
    gems() { awk '/^GEM$/ { g = 1; next } /^[A-Z]/ { g = 0 } g && /^    [^ ]/ { print "gem:/" $1 }' "$1" | sort -u > "$2"; }
    gems "$EXT/Gemfile.lock" "$WORK/client-gems.txt"
    gems "$WORK/gem/Gemfile.lock" "$RUNTIME"
    minus "$WORK/client-gems.txt" "$RUNTIME" "$DEV_ONLY"
    ;;

  bash)
    shopt -s nullglob
    scripts=("$EXT"/*.sh)
    shopt -u nullglob
    [ "${#scripts[@]}" -eq 1 ] || die "$EXT: expected exactly one *.sh library, found ${#scripts[@]}"
    SCRIPT="$(basename "${scripts[0]}")"
    LICENSE="$(manifest_get "$EXT" license)" || die "$EXT: extension.yml has no 'license'"
    ROOT_PURL="pkg:generic/kthoms/$SCRIPT@"
    # nothing is bundled and there is no package manager: the SBOM is the script itself
    jq -n --arg n "$SCRIPT" --arg v "$VERSION" --arg l "$LICENSE" --arg u "urn:uuid:$(python3 -c 'import uuid; print(uuid.uuid4())')" \
      --arg t "$(date -u +%Y-%m-%dT%H:%M:%SZ)" '{bomFormat: "CycloneDX", specVersion: "1.6", serialNumber: $u, version: 1,
        metadata: {timestamp: $t, component: {type: "library", "bom-ref": ("pkg:generic/kthoms/" + $n + "@" + $v),
          name: $n, version: $v, purl: ("pkg:generic/kthoms/" + $n + "@" + $v),
          licenses: [{license: {id: $l}}]}},
        components: [], dependencies: [{ref: ("pkg:generic/kthoms/" + $n + "@" + $v), dependsOn: []}]}' > "$RAW"
    : > "$RUNTIME"
    ;;

  *) die "$EXT: no SBOM generator for buildSystem '$BUILD'" ;;
esac

[ -s "$RAW" ] || die "$EXT: the $BUILD generator wrote no SBOM"
[ -n "$ROOT_PURL" ] || die "$EXT: no root purl for buildSystem '$BUILD'"
OUT="$OUT_DIR/${EXT//\//-}-$VERSION.cdx.json"
NORMALIZE=(--version "$VERSION")
[ -z "$IDENTITY" ] || NORMALIZE+=(--identity "$IDENTITY")
# bash 3.2 (macOS) treats an empty array as unset under set -u: test its length first
[ "${#KEEP[@]}" -eq 0 ] || NORMALIZE+=("${KEEP[@]}")
python3 "$REPO/.github/scripts/sbom_check.py" normalize "$RAW" "$OUT" "${NORMALIZE[@]}" ||
  die "$EXT: the SBOM could not be normalized"
echo "dev-only dependencies of $EXT ($(wc -l < "$DEV_ONLY" | tr -d ' ')), none of which may be in the SBOM:" >&2
sed 's/^/  /' "$DEV_ONLY" >&2
CHECK=(--version "$VERSION" --dev-only "$DEV_ONLY" --root-purl "$ROOT_PURL")
if [ -n "$RUNTIME" ]; then
  echo "runtime dependencies of $EXT ($(wc -l < "$RUNTIME" | tr -d ' ')), each of which must be in the SBOM" >&2
  CHECK+=(--expect-runtime "$RUNTIME")
fi
python3 "$REPO/.github/scripts/sbom_check.py" check "$OUT" "${CHECK[@]}" ||
  die "$EXT: the SBOM failed its checks (see above)"
cdx_cli validate --input-format json --fail-on-errors < "$OUT" >&2 ||
  die "$EXT: $(basename "$OUT") is not a valid CycloneDX document"

# Maven: the per-module SBOMs the release build staged for Maven Central pass the same checks
if [ "$BUILD" = maven ]; then
  while IFS= read -r id; do
    find "$STAGING" -path "*/$id/*" -name "$id-*-cyclonedx.json" > "$WORK/module-sboms.txt"
    [ "$(wc -l < "$WORK/module-sboms.txt")" -eq 1 ] || die "$EXT: expected one staged $id-*-cyclonedx.json, found $(wc -l < "$WORK/module-sboms.txt")"
    module_sbom="$(cat "$WORK/module-sboms.txt")"
    python3 "$REPO/.github/scripts/sbom_check.py" check "$module_sbom" --version "$VERSION" --dev-only "$DEV_ONLY" \
      --root-purl "pkg:maven/$GROUP_ID/$id@" || die "$EXT: the staged SBOM of $id failed its checks (see above)"
    cdx_cli validate --input-format json --fail-on-errors < "$module_sbom" >&2 ||
      die "$EXT: the staged SBOM of $id is not a valid CycloneDX document"
  done < "$WORK/deployed.txt"
fi

# no generator may change a file of the release commit (a later step could publish it)
git status --porcelain --untracked-files=all > "$WORK/status-after.txt"
diff "$WORK/status-before.txt" "$WORK/status-after.txt" >&2 || die "$EXT: making the SBOM changed the working tree (see above)"
echo "$OUT"
