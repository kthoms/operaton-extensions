#!/usr/bin/env bash
# Regenerates the CIB seven engine API of the bridge with tools/bridge-generator.
#
#   plugins/cibseven-bridge/generate.sh
#
# Inputs (pinned, independent of operaton.version): cibseven-engine 2.2.0 and operaton-engine 2.0.0 plus the foreign
# standalone libraries, copied by the generator-input execution of cibseven-bridge-plugin-verification/pom.xml.
# Outputs:
#   cibseven-bridge-plugin/src/main/generated   the generated tree (never edited, never formatted)
#   cibseven-bridge-plugin/src/main/java        skeletons of the types in bridge-handwritten.txt, written once
#   bridge-name-map.txt, foreign-public-types.txt, bridge-skeleton-closure.txt, bridge-ignored-references.txt
#
# The drift test generatedSourcesAreUpToDate runs this script with GEN_CLASSPATH, GEN_JAVA, GEN_INPUT, GEN_OUT,
# GEN_SKELETON_OUT and GEN_META_OUT set (no Maven call), so both use the same generator arguments.
#
# --ignore-references skips what other modules cover: engine-spring and the Spring Boot starter (Tasks 10, 11) and the
# test support (Task 8); the skipped owners are listed in bridge-ignored-references.txt. cibseven-connect-core (the
# connect module's library, Task 6) is a --library: the engine API's references to it are checked, not skipped.
set -euo pipefail

BRIDGE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$BRIDGE/../.." && pwd)"
VERIFICATION="$BRIDGE/cibseven-bridge-plugin-verification"

INPUT="${GEN_INPUT:-$VERIFICATION/target/generator-input}"
OUT="${GEN_OUT:-$BRIDGE/cibseven-bridge-plugin/src/main/generated}"
SKELETON_OUT="${GEN_SKELETON_OUT:-$BRIDGE/cibseven-bridge-plugin/src/main/java}"
META_OUT="${GEN_META_OUT:-$BRIDGE}"
JAVA="${GEN_JAVA:-java}"

if [[ -z "${GEN_CLASSPATH:-}" ]]; then
    "$ROOT/mvnw" -B -q -f "$ROOT/tools/bridge-generator/pom.xml" package -DskipTests
    "$ROOT/mvnw" -B -q -f "$VERIFICATION/pom.xml" dependency:copy@generator-input
    GEN_CLASSPATH="$ROOT/tools/bridge-generator/target/bridge-generator.jar"
fi

for jar in cibseven-engine cibseven-engine-dmn cibseven-engine-feel-api cibseven-commons-typed-values \
    cibseven-commons-logging cibseven-connect-core cibseven-xml-model cibseven-bpmn-model cibseven-cmmn-model cibseven-dmn-model \
    operaton-engine operaton-commons-typed-values; do
    [[ -f "$INPUT/$jar.jar" ]] || { echo "generate.sh: missing input $INPUT/$jar.jar" >&2; exit 1; }
done

"$JAVA" -cp "$GEN_CLASSPATH" io.github.kthoms.operaton.tools.bridgegen.Main \
    --foreign "$INPUT/cibseven-engine.jar" "$INPUT/cibseven-engine-dmn.jar" "$INPUT/cibseven-engine-feel-api.jar" \
    --library "$INPUT/cibseven-commons-typed-values.jar" "$INPUT/cibseven-commons-logging.jar" \
        "$INPUT/cibseven-xml-model.jar" "$INPUT/cibseven-bpmn-model.jar" "$INPUT/cibseven-cmmn-model.jar" \
        "$INPUT/cibseven-dmn-model.jar" "$INPUT/cibseven-connect-core.jar" \
    --foreign-prefix org.cibseven --foreign-label Camunda \
    --operaton "$INPUT/operaton-engine.jar" "$INPUT/operaton-commons-typed-values.jar" \
    --operaton-prefix org.operaton \
    --include 'org.cibseven.bpm.engine.**' \
    --exclude '**.impl.**' 'org.cibseven.bpm.engine.variable.**' 'org.cibseven.bpm.engine.test.**' \
        'org.cibseven.bpm.engine.spring.**' \
    --callbacks "$BRIDGE/bridge-callbacks.txt" \
    --handwritten "$BRIDGE/bridge-handwritten.txt" \
    --references "$BRIDGE/foreign-references.txt" \
    --ignore-references 'org.cibseven.bpm.engine.spring.**' 'org.cibseven.bpm.engine.test.**' \
        'org.cibseven.bpm.spring.boot.**' \
    --header "$BRIDGE/bridge-header.txt" \
    --core-package io.github.kthoms.operaton.plugin.cibsevenbridge.core \
    --out "$OUT" \
    --skeleton-out "$SKELETON_OUT"

# the generator writes its reports next to --out; they live at the top of the extension
REPORTS="$(cd "$OUT/.." && pwd)"
mkdir -p "$META_OUT"
for report in bridge-name-map.txt foreign-public-types.txt bridge-skeleton-closure.txt bridge-ignored-references.txt; do
    if [[ "$REPORTS/$report" != "$META_OUT/$report" ]]; then
        mv "$REPORTS/$report" "$META_OUT/$report"
    fi
done
