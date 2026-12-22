#!/usr/bin/env bash
# Creates a new extension from tools/extension-template/ so every module starts with the same shape.
#
#   tools/new-extension.sh plugin <name> ["Title"]
#   tools/new-extension.sh connector <name> ["Title"]
#   tools/new-extension.sh client <js|python|go|rust|dotnet|bash> ["Title"]
#
# Java extensions (plugin, connector) get the full template (artifact with a plugin class, Spring
# Boot starter, example) and are registered in plugins/pom.xml or connectors/pom.xml. A client gets
# the manifest, README and example skeleton; its native project (package.json, pyproject.toml,
# go.mod, Cargo.toml) is written by hand, following docs/conventions/clients.md.
# See docs/conventions/contributing-an-extension.md.
set -euo pipefail

usage() {
  sed -n '2,6p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}

[[ $# -ge 2 && $# -le 3 ]] || usage
KIND=$1
NAME=$2
ROOT=$(cd "$(dirname "$0")/.." && pwd)
TEMPLATE="$ROOT/tools/extension-template"

case "$KIND" in
  plugin | connector) KINDS="${KIND}s" ;;
  client)
    KINDS=clients
    [[ "$NAME" =~ ^(js|python|go|rust|dotnet|bash)$ ]] || { echo "error: client language must be js, python, go, rust, dotnet or bash" >&2; exit 2; }
    ;;
  *) usage ;;
esac

if [[ ! "$NAME" =~ ^[a-z][a-z0-9]*(-[a-z0-9]+)*$ ]]; then
  echo "error: name '$NAME' must be lower-case kebab-case (e.g. kafka, history-metrics)" >&2
  exit 2
fi

TARGET="$ROOT/$KINDS/$NAME"
if [[ -e "$TARGET" ]]; then
  echo "error: $KINDS/$NAME already exists" >&2
  exit 1
fi

# Title: given, or derived from the name ("history-metrics" -> "History Metrics <Kind>")
if [[ $# -eq 3 ]]; then
  TITLE=$3
else
  TITLE=$(echo "$NAME" | awk -F- '{for (i = 1; i <= NF; i++) $i = toupper(substr($i, 1, 1)) substr($i, 2)} 1' OFS=' ')
  KIND_TITLE=$(echo "$KIND" | awk '{print toupper(substr($0, 1, 1)) substr($0, 2)}')
  TITLE="$TITLE $KIND_TITLE"
fi
PKG=${NAME//-/}
# Java class prefix and bean name prefix ("history-metrics" -> "HistoryMetrics", "historyMetrics")
CLASS=$(echo "$NAME" | awk -F- '{for (i = 1; i <= NF; i++) $i = toupper(substr($i, 1, 1)) substr($i, 2)} 1' OFS='')
VAR=$(echo "$CLASS" | awk '{print tolower(substr($0, 1, 1)) substr($0, 2)}')
# operaton-starter gallery icon per kind (as in the other manifests)
case "$KIND" in plugin) ICON="🧩" ;; connector) ICON="🔌" ;; *) ICON="📦" ;; esac

substitute() { # file
  sed -i.bak \
    -e "s/__KINDS__/$KINDS/g" -e "s/__KIND__/$KIND/g" -e "s/__NAME__/$NAME/g" \
    -e "s/__PKG__/$PKG/g" -e "s/__CLASS__/$CLASS/g" -e "s/__VAR__/$VAR/g" \
    -e "s/__TITLE__/$TITLE/g" -e "s/__ICON__/$ICON/g" "$1"
  rm -f "$1.bak"
}

if [[ "$KIND" == client ]]; then
  SRC="$TEMPLATE/client"
else
  SRC="$TEMPLATE/java"
fi

mkdir -p "$TARGET"
cp -R "$SRC/." "$TARGET/"

# Rename the placeholder paths, deepest first
find "$TARGET" -depth -name '*__*' | while read -r path; do
  dir=$(dirname "$path")
  base=$(basename "$path")
  base=${base//__KIND__/$KIND}
  base=${base//__NAME__/$NAME}
  base=${base//__PKG__/$PKG}
  base=${base//__CLASS__/$CLASS}
  mv "$path" "$dir/$base"
done
find "$TARGET" -type f | while read -r file; do substitute "$file"; done

if [[ "$KIND" == client ]]; then
  case "$NAME" in js) BUILD=npm ;; python) BUILD=python ;; go) BUILD=go ;; rust) BUILD=cargo ;; dotnet) BUILD=dotnet ;; bash) BUILD=bash ;; esac
  sed -i.bak "s/^buildSystem: .*/buildSystem: $BUILD/" "$TARGET/extension.yml" && rm -f "$TARGET/extension.yml.bak"
fi

if [[ "$KIND" == plugin ]]; then
  # technologies (what a connector adapts) is a connector key: drop the template's entry for a plugin
  sed -i.bak -e '/^technologies:$/d' -e '/^  - { name: "TODO the system or protocol/d' "$TARGET/extension.yml" \
    && rm -f "$TARGET/extension.yml.bak"
fi

if [[ "$KIND" != client ]]; then
  AGG="$ROOT/$KINDS/pom.xml"
  if ! grep -q "<module>$NAME</module>" "$AGG"; then
    # insert before the end marker, keeping the list sorted is left to the reviewer
    MODULE="$NAME" perl -0pi -e 's|(\n\s*<!-- extensions:end -->)|\n    <module>$ENV{MODULE}</module>$1|' "$AGG"
  fi
  # the extension's own Maven Wrapper (a copy of the root one), copied after the placeholder substitution
  "$ROOT/tools/sync-maven-wrapper.sh" "$KINDS/$NAME" > /dev/null
fi

echo "Created $KINDS/$NAME"
echo "Next:"
if [[ "$KIND" == connector ]]; then
  echo "  1. fill extension.yml (shortDescription, compatibility, operatonVersion, technologies, coordinates) and the TODOs in README.md and example/README.md"
else
  echo "  1. fill extension.yml (shortDescription, compatibility, operatonVersion, coordinates) and the TODOs in README.md and example/README.md"
fi
[[ "$KIND" == client ]] && echo "  2. add the native project for '$NAME' (docs/conventions/clients.md)"
[[ "$KIND" != client ]] && echo "  2. implement under $KINDS/$NAME/$NAME-$KIND/ (${CLASS}Plugin) and map its settings in $NAME-$KIND-spring-boot-starter/ (${CLASS}Properties), then: ./mvnw -B -pl $KINDS/$NAME -amd verify"
[[ "$KIND" == plugin ]] && echo "     a library or test helper registers no plugin: delete the starter module, its <module> and coordinate, point example/pom.xml at $NAME-$KIND, and say why in the README's ## Development (STRUCT-7)"
echo "  3. run tools/generate-catalog.py (catalog in README.md)"
