#!/usr/bin/env bash
# Creates a new extension from tools/extension-template/ so every module starts with the same shape.
#
#   tools/new-extension.sh plugin <name> ["Title"]
#   tools/new-extension.sh connector <name> ["Title"]
#   tools/new-extension.sh client <js|python|go|rust|dotnet|bash|php|ruby> ["Title"]
#   tools/new-extension.sh client <java-rest|js-rest|python-rest|rust-rest|dotnet-rest> ["Title"]
#
# Java extensions (plugin, connector, client java-rest) get the full template (artifact with a plugin class, Spring
# Boot starter, example) and are registered in plugins/pom.xml, connectors/pom.xml or clients/pom.xml. Any other client gets
# the manifest, README and example skeleton; its native project (package.json, pyproject.toml,
# go.mod, Cargo.toml) is written by hand, following docs/conventions/clients.md.
# See docs/conventions/contributing-an-extension.md.
set -euo pipefail

usage() {
  sed -n '2,7p' "$0" | sed 's/^# \{0,1\}//' >&2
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
    [[ "$NAME" =~ ^(js|python|go|rust|dotnet|bash|php|ruby|java-rest|js-rest|python-rest|rust-rest|dotnet-rest)$ ]] ||
      { echo "error: a client is js, python, go, rust, dotnet, bash, php or ruby (external task client), or java-rest, js-rest, python-rest, rust-rest or dotnet-rest (REST API client)" >&2; exit 2; }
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
# the Java REST API client is a Maven extension like a plugin or connector, all other clients are not
if [[ "$KIND" != client || "$NAME" == java-rest ]]; then JAVA=true; else JAVA=false; fi
# Java class prefix and bean name prefix ("history-metrics" -> "HistoryMetrics", "historyMetrics")
CLASS=$(echo "$NAME" | awk -F- '{for (i = 1; i <= NF; i++) $i = toupper(substr($i, 1, 1)) substr($i, 2)} 1' OFS='')
VAR=$(echo "$CLASS" | awk '{print tolower(substr($0, 1, 1)) substr($0, 2)}')
# operaton-starter gallery icon per kind (as in the other manifests)
case "$KIND" in plugin) ICON="🧩" ;; connector) ICON="🔌" ;; *) ICON="📦" ;; esac

# the title is a sed replacement: escape the characters sed treats specially there ("EDI (EDIFACT / X12)")
TITLE_SED=$(printf '%s' "$TITLE" | sed -e 's/[\/&|]/\\&/g')

substitute() { # file
  sed -i.bak \
    -e "s/__KINDS__/$KINDS/g" -e "s/__KIND__/$KIND/g" -e "s/__NAME__/$NAME/g" \
    -e "s/__PKG__/$PKG/g" -e "s/__CLASS__/$CLASS/g" -e "s/__VAR__/$VAR/g" \
    -e "s/__TITLE__/$TITLE_SED/g" -e "s/__ICON__/$ICON/g" "$1"
  rm -f "$1.bak"
}

if [[ "$JAVA" == false ]]; then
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

if [[ "$JAVA" == false ]]; then
  case "${NAME%-rest}" in js) BUILD=npm ;; python) BUILD=python ;; go) BUILD=go ;; rust) BUILD=cargo ;; dotnet) BUILD=dotnet ;; bash) BUILD=bash ;; php) BUILD=composer ;; ruby) BUILD=ruby ;; esac
  sed -i.bak "s/^buildSystem: .*/buildSystem: $BUILD/" "$TARGET/extension.yml" && rm -f "$TARGET/extension.yml.bak"
fi

if [[ "$JAVA" == false && "$NAME" == *-rest ]]; then
  # the template's texts are about an external task client
  sed -i.bak 's/an Operaton external task client for this language/a client for the Operaton REST API in this language/' "$TARGET/extension.yml"
  sed -i.bak -e 's/an external task client for Operaton in this language/a client for the Operaton REST API in this language, generated from its OpenAPI document/' \
    -e 's/workers written in this language that process Operaton external tasks over the REST API/programs written in this language that call the Operaton REST API/' \
    -e 's/subscribe to a topic, complete a task, report a failure and a BPMN error/deploy, start a process, query and complete a task, pass dates, handle an error/' "$TARGET/README.md"
  rm -f "$TARGET/extension.yml.bak" "$TARGET/README.md.bak"
fi

if [[ "$JAVA" == true && "$KIND" == client ]]; then
  sed -i.bak 's/^kind: client$/kind: client-sdk/' "$TARGET/extension.yml" && rm -f "$TARGET/extension.yml.bak"
fi

if [[ "$JAVA" == true && "$KIND" != connector ]]; then
  # technologies (what a connector adapts) is a connector key: drop the template's entry for the others
  sed -i.bak -e '/^technologies:$/d' -e '/^  - { name: "TODO the system or protocol/d' "$TARGET/extension.yml" \
    && rm -f "$TARGET/extension.yml.bak"
fi

if [[ "$JAVA" == true ]]; then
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
[[ "$JAVA" == false ]] && echo "  2. add the native project for '$NAME' (docs/conventions/clients.md)"
[[ "$JAVA" == true ]] && echo "  2. implement under $KINDS/$NAME/$NAME-$KIND/ (${CLASS}Plugin) and map its settings in $NAME-$KIND-spring-boot-starter/ (${CLASS}Properties), then: ./mvnw -B -pl $KINDS/$NAME -amd verify"
[[ "$JAVA" == true && "$KIND" != connector ]] && echo "     a library, test helper or client registers no plugin: delete the starter module, its <module> and coordinate, point example/pom.xml at $NAME-$KIND, and say why in the README's ## Development (STRUCT-7)"
[[ "$JAVA" == false && "$NAME" == *-rest ]] && echo "     its code: write openapi/spec.properties and openapi/config.yaml, then tools/rest-client/generate.sh $KINDS/$NAME (clients.md#rest-api-clients)"
[[ "$NAME" == java-rest ]] && echo "     its code: write openapi/config.yaml and configure openapi-generator-maven-plugin (clients.md#rest-api-clients)"
echo "  3. run tools/generate-catalog.py (catalog in README.md)"
