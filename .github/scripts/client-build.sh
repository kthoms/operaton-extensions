#!/usr/bin/env bash
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Usage: client-build.sh <ext-path> <install|lint|unit|integration|package>
#
# Runs one build stage of a client (clients/<language>, clients/<language>-rest) with its language's own tooling, so CI
# and release workflows build clients the same way:
#
#   build   install                lint                                unit                         integration                    package
#   npm     npm ci                 npm run lint                        npm test                     npm run test:integration       npm run build --if-present
#   python  venv + pip -e .[dev]   ruff check .                        pytest -m "not integration"  pytest -m integration          python -m build
#   go      go mod download        go vet ./... + gofmt -l             go test ./...                go test -tags=integration ./...  (nothing)
#   cargo   cargo fetch            cargo fmt --check + clippy -D warn  cargo test                   cargo test --features integration  cargo package
#   dotnet  dotnet restore         dotnet format --verify + build -warnaserror  dotnet test (not Integration)  dotnet test (Integration)  dotnet pack
#   bash    check tools + bats 1.11.1      shellcheck -x (library, tests, example)  bats tests/unit (+ bash 4.3 container)  bats tests/integration  (nothing)
#   ruby    bundle install         rubocop                             rake test:unit (+ ruby 3.2 container)  rake test:integration  gem build
#   composer php/ext check + composer install  composer lint (validate --strict, php-cs-fixer, phpstan)  composer test:unit (+ php 8.2 container)  composer test:integration  composer archive
#
# The lint stage of a REST API client (an openapi/ folder) first checks that its committed code is
# what OpenAPI Generator produces (tools/rest-client/generate.sh --check; needs Java 11+).
#
# integration expects a running engine: OPERATON_URL (default http://localhost:8080/engine-rest)
# and OPERATON_VERSION (see operaton-engine.sh).
set -euo pipefail
. "$(dirname "$0")/lib.sh"

[ $# -eq 2 ] || die "usage: $0 <ext-path> <install|lint|unit|integration|package>"
EXT="${1%/}"
STAGE="$2"
cd_repo_root
BUILD="$(manifest_get "$EXT" buildSystem)" || die "$EXT: extension.yml has no 'buildSystem'"
export OPERATON_URL="${OPERATON_URL:-http://localhost:8080/engine-rest}"

run() { echo "+ $*" >&2; "$@"; }

if [ "$STAGE" = lint ] && [ -d "$EXT/openapi" ]; then run tools/rest-client/generate.sh "$EXT" --check; fi
cd "$EXT"

# bash client: the oldest supported bash (library floor 4.3), pinned by digest
BASH_FLOOR_IMAGE='bash:4.3@sha256:615f6dc422af8140102d4edda74ecc368b0bbde800abd83acbbc20d18f650205'
# ruby client: the oldest supported Ruby (gem floor 3.2), pinned by digest
RUBY_FLOOR_IMAGE='ruby:3.2-slim@sha256:84184c9e2c368885a1d0c93ad1953c33d81081058d274b87b4aa6f3e209e5d16'
# php client: the oldest supported PHP (composer.json floor 8.2), pinned by digest
PHP_FLOOR_IMAGE='php:8.2-cli@sha256:c920cf7866c427c21c203fb0e7b1b7996554761bd1c34e5ea646054723df2abb'

case "$BUILD:$STAGE" in
  npm:install) run npm ci ;;
  npm:lint) run npm run lint ;;
  npm:unit) run npm test ;;
  npm:integration) run npm run test:integration ;;
  npm:package) run npm run build --if-present ;;

  python:install)
    run python3 -m venv .venv
    run .venv/bin/python -m pip install --upgrade pip
    run .venv/bin/python -m pip install -e '.[dev]' ;;
  python:lint) run .venv/bin/python -m ruff check . ;;
  python:unit) run .venv/bin/python -m pytest -m "not integration" ;;
  python:integration) run .venv/bin/python -m pytest -m integration ;;
  python:package)
    run .venv/bin/python -m pip install build
    run .venv/bin/python -m build ;;

  go:install) run go mod download ;;
  go:lint)
    run go vet ./...
    unformatted="$(gofmt -l .)"
    [ -z "$unformatted" ] || die "gofmt: not formatted: $unformatted" ;;
  go:unit) run go test ./... ;;
  go:integration) run go test -tags=integration ./... ;;
  go:package) echo "go: nothing to package, the tag is the release" >&2 ;;

  cargo:install) run cargo fetch ;;
  cargo:lint)
    run cargo fmt --all --check
    run cargo clippy --all-targets -- -D warnings ;;
  cargo:unit) run cargo test ;;
  cargo:integration) run cargo test --features integration ;;
  # --allow-dirty: the release version is committed after this stage (release-extension.yml), so the
  # working tree holds the bumped Cargo.toml when the crate is packaged
  cargo:package) run cargo package --allow-dirty ;;

  dotnet:install) run dotnet restore ;;
  dotnet:lint)
    run dotnet format --verify-no-changes --no-restore
    run dotnet build -c Release --no-restore -warnaserror ;;
  dotnet:unit) run dotnet test -c Release --filter "Category!=Integration" ;;
  dotnet:integration) run dotnet test -c Release --filter "Category=Integration" ;;
  dotnet:package) run dotnet pack -c Release -o artifacts/nupkg ;;

  # bash: the tools come from the runner (bash 4.3+, curl, jq, shellcheck); bats-core is pinned here
  # and unpacked into .bats/ (not a package manager: update BATS_VERSION and BATS_SHA256 by hand,
  # Dependabot has no ecosystem for it)
  bash:install)
    for tool in curl jq pgrep shellcheck; do
      command -v "$tool" >/dev/null 2>&1 || die "$EXT: '$tool' is not on PATH (bash client: bash 4.3+, curl, jq 1.7+, pgrep and shellcheck are required)"
    done
    jq_version="$(jq --version)"
    [[ "$jq_version" =~ ^jq-(1\.([7-9]|[1-9][0-9])|[2-9])([.-]|$) ]] || die "$EXT: $jq_version is too old, the bash client needs jq 1.7+"
    if [ "${BASH_VERSINFO[0]}" -lt 4 ] || { [ "${BASH_VERSINFO[0]}" -eq 4 ] && [ "${BASH_VERSINFO[1]}" -lt 3 ]; }; then
      die "$EXT: bash ${BASH_VERSION} is too old, the client needs bash 4.3+ (macOS: brew install bash)"
    fi
    BATS_VERSION=1.11.1
    BATS_SHA256=5c57ed9616b78f7fd8c553b9bae3c7c9870119edd727ec17dbd1185c599f79d9
    if [ -x .bats/bin/bats ] && [ "$(.bats/bin/bats --version 2>/dev/null)" = "Bats $BATS_VERSION" ]; then
      echo "bats-core $BATS_VERSION already installed in .bats/" >&2
    else
      bats_tmp="$(mktemp -d)"
      trap 'rm -rf "$bats_tmp"' EXIT
      run curl -fsSL --retry 3 -o "$bats_tmp/bats.tar.gz" "https://github.com/bats-core/bats-core/archive/refs/tags/v$BATS_VERSION.tar.gz"
      if command -v sha256sum >/dev/null 2>&1; then
        actual="$(sha256sum "$bats_tmp/bats.tar.gz" | awk '{print $1}')"
      else
        actual="$(shasum -a 256 "$bats_tmp/bats.tar.gz" | awk '{print $1}')"
      fi
      [ "$actual" = "$BATS_SHA256" ] || die "$EXT: bats-core $BATS_VERSION tarball has sha256 $actual, expected $BATS_SHA256"
      rm -rf .bats
      mkdir .bats
      run tar -xzf "$bats_tmp/bats.tar.gz" -C .bats --strip-components=1
      [ -x .bats/bin/bats ] || die "$EXT: .bats/bin/bats is missing after unpacking bats-core $BATS_VERSION"
    fi ;;
  bash:lint)
    lint_files=(operaton-etc.sh)
    while IFS= read -r f; do lint_files+=("$f"); done < <(find tests example -type f \( -name '*.sh' -o -name '*.bash' -o -name '*.bats' \) 2>/dev/null | sort)
    run shellcheck -x "${lint_files[@]}" ;;
  # unit tests on this machine's bash, then on the oldest supported bash (4.3, the floor the
  # library checks) in a pinned container, so that the declared floor is verified, not assumed
  bash:unit)
    run .bats/bin/bats tests/unit
    command -v docker >/dev/null 2>&1 || die "$EXT: docker is needed to verify the unit tests on bash 4.3"
    run docker run --rm -v "$PWD:/code" -w /code "$BASH_FLOOR_IMAGE" \
      bash -c 'apk add -q --no-cache jq curl procps >/dev/null && bash --version | head -n 1 && .bats/bin/bats tests/unit' ;;
  bash:integration) run .bats/bin/bats tests/integration ;;
  bash:package) echo "bash: nothing to package, the tag is the release (the file operaton-etc.sh is fetched from it)" >&2 ;;

  # ruby: ruby and bundler come from the runner (CI: ruby/setup-ruby, Ruby 3.4)
  ruby:install)
    for tool in ruby bundle; do
      command -v "$tool" >/dev/null 2>&1 || die "$EXT: '$tool' is not on PATH (ruby client: Ruby 3.2+ and bundler are required)"
    done
    # frozen: a Gemfile that disagrees with Gemfile.lock fails here instead of re-resolving and rewriting the lock
    run env BUNDLE_FROZEN=true bundle install ;;
  ruby:lint) run bundle exec rubocop ;;
  # unit tests on this machine's Ruby, then on the oldest supported Ruby (3.2, the floor the gemspec
  # declares) in a pinned container, so that the declared floor is verified, not assumed. The
  # container installs the gems into /tmp (BUNDLE_PATH), without the lint group (rubocop needs a compiler the slim image lacks), and must leave the mounted tree, including
  # Gemfile.lock, unchanged (bundle install runs frozen: it fails on a lock mismatch)
  ruby:unit)
    run bundle exec rake test:unit
    command -v docker >/dev/null 2>&1 || die "$EXT: docker is needed to verify the unit tests on Ruby 3.2"
    run docker run --rm -v "$PWD:/code" -w /code -e BUNDLE_PATH=/tmp/floor-bundle -e BUNDLE_APP_CONFIG=/tmp/floor-bundle-config -e BUNDLE_WITHOUT=lint -e BUNDLE_FROZEN=true "$RUBY_FLOOR_IMAGE" \
      bash -c 'ruby --version && bundle install --quiet && bundle exec rake test:unit' ;;
  ruby:integration) run bundle exec rake test:integration ;;
  ruby:package)
    mkdir -p pkg
    run gem build operaton-external-task-client.gemspec --output pkg/operaton-external-task-client.gem ;;
  # composer: PHP 8.2+ (ext-curl, ext-json, ext-mbstring; ext-pcntl and ext-posix for the signal tests) and Composer come
  # from the runner (preinstalled on ubuntu-latest); the scripts are those of composer.json. The install stage
  # checks every extension the client needs and fails naming the first one that is missing
  composer:install)
    for tool in php composer; do
      command -v "$tool" >/dev/null 2>&1 || die "$EXT: '$tool' is not on PATH (php client: PHP 8.2+ and Composer 2 are required)"
    done
    php -r 'exit(PHP_VERSION_ID >= 80200 ? 0 : 1);' || die "$EXT: PHP $(php -r 'echo PHP_VERSION;') is too old, the client needs PHP 8.2+"
    php_modules="$(php -m)"
    required_extensions="$(grep -oE '"ext-[a-z0-9_]+"' composer.json | tr -d '"' | sed 's/^ext-//') pcntl posix"
    for ext in $required_extensions; do
      printf '%s\n' "$php_modules" | grep -qix "$ext" || die "$EXT: the PHP extension '$ext' is not loaded (php -m); the php client needs $required_extensions"
    done
    run composer install --no-interaction --prefer-dist ;;
  composer:lint) run composer lint ;;
  # unit tests on the runner's PHP, then on the oldest supported PHP (8.2, the floor composer.json declares) in the
  # pinned official container, so that the declared floor is verified, not assumed. The container builds ext-pcntl,
  # reuses the vendor/ directory of the install stage (resolved for platform php 8.2.0) and must leave the mounted
  # tree unchanged (no result or cache files)
  composer:unit)
    run composer test:unit
    command -v docker >/dev/null 2>&1 || die "$EXT: docker is needed to verify the unit tests on PHP 8.2"
    run docker run --rm -v "$PWD:/code" -w /code "$PHP_FLOOR_IMAGE" \
      bash -c 'docker-php-ext-install -j"$(nproc)" pcntl >/dev/null && php --version | head -n 1 && vendor/bin/phpunit --testsuite unit --do-not-cache-result --cache-directory /tmp/phpunit-cache' ;;
  composer:integration) run composer test:integration ;;
  composer:package)
    run composer validate --strict
    run composer archive --format=zip --dir=artifacts ;;

  *) die "$EXT: no stage '$STAGE' for build '$BUILD'" ;;
esac
