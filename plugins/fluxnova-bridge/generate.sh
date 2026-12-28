#!/usr/bin/env bash
# Regenerates the Fluxnova 3.1.1 engine API of the bridge with tools/bridge-generator.
#
#   plugins/fluxnova-bridge/generate.sh
#
# Inputs (pinned, independent of operaton.version): fluxnova-engine 3.1.1 and operaton-engine 2.0.0 plus the foreign
# standalone libraries, copied by the generator-input execution of fluxnova-bridge-plugin-verification/pom.xml.
# Outputs:
#   fluxnova-bridge-plugin/src/main/generated   the generated tree (never edited, never formatted)
#   fluxnova-bridge-plugin/src/main/java        skeletons of the types in bridge-handwritten.txt, written once
#   bridge-name-map.txt, foreign-public-types.txt, bridge-skeleton-closure.txt, bridge-ignored-references.txt
#
# The drift test generatedSourcesAreUpToDate runs this script with GEN_CLASSPATH, GEN_JAVA, GEN_INPUT, GEN_OUT,
# GEN_SKELETON_OUT and GEN_META_OUT set (no Maven call), so both use the same generator arguments.
#
# --ignore-references skips what other modules cover or what the bridge cannot back; the skipped owners are listed in
# bridge-ignored-references.txt:
#   engine.spring.**, bpm.spring.boot.**   engine-spring and the Spring Boot starter (Task 3)
#   engine.test.**                         the test support (Task 3), ported by hand like fluxnova-bpm-junit5/-assert
#   bpm.application.**                     process-application support (deployment-container integration), reached
#                                          only through engine-spring/the starter's own class hierarchy, never
#                                          through fluxnova-engine's own public API; the bridge does not back it
# fluxnova-connect-core, fluxnova-bpmn-model/cmmn-model/xml-model/dmn-model, fluxnova-juel, fluxnova-engine-plugin-connect
# and the spin core/jackson jars are --library: standalone libraries on the class path as released; the engine API's
# references to them are checked, not skipped. fluxnova-engine-dmn/-feel-api are --foreign like fluxnova-engine itself:
# DecisionService's return types must exist on the generated facade (NotImplemented-backed); DMN itself stays out of
# this bridge's scope (fluxnova-dmn-junit5 is a named exception, Global Constraints).
set -euo pipefail

BRIDGE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$BRIDGE/../.." && pwd)"
VERIFICATION="$BRIDGE/fluxnova-bridge-plugin-verification"

INPUT="${GEN_INPUT:-$VERIFICATION/target/generator-input}"
OUT="${GEN_OUT:-$BRIDGE/fluxnova-bridge-plugin/src/main/generated}"
SKELETON_OUT="${GEN_SKELETON_OUT:-$BRIDGE/fluxnova-bridge-plugin/src/main/java}"
META_OUT="${GEN_META_OUT:-$BRIDGE}"
JAVA="${GEN_JAVA:-java}"

if [[ -z "${GEN_CLASSPATH:-}" ]]; then
    "$ROOT/mvnw" -B -q -f "$ROOT/tools/bridge-generator/pom.xml" package -DskipTests
    "$ROOT/mvnw" -B -q -f "$VERIFICATION/pom.xml" dependency:copy@generator-input
    GEN_CLASSPATH="$ROOT/tools/bridge-generator/target/bridge-generator.jar"
fi

for jar in fluxnova-engine fluxnova-engine-dmn fluxnova-engine-feel-api fluxnova-bpm-junit5 fluxnova-bpm-assert \
    fluxnova-commons-typed-values fluxnova-commons-logging fluxnova-connect-core fluxnova-engine-plugin-connect \
    fluxnova-juel fluxnova-xml-model fluxnova-bpmn-model fluxnova-cmmn-model fluxnova-dmn-model fluxnova-spin-core \
    fluxnova-spin-dataformat-json-jackson operaton-engine operaton-commons-typed-values; do
    [[ -f "$INPUT/$jar.jar" ]] || { echo "generate.sh: missing input $INPUT/$jar.jar" >&2; exit 1; }
done

"$JAVA" -cp "$GEN_CLASSPATH" io.github.kthoms.operaton.tools.bridgegen.Main \
    --foreign "$INPUT/fluxnova-engine.jar" "$INPUT/fluxnova-engine-dmn.jar" "$INPUT/fluxnova-engine-feel-api.jar" \
    --library "$INPUT/fluxnova-commons-typed-values.jar" "$INPUT/fluxnova-commons-logging.jar" \
        "$INPUT/fluxnova-xml-model.jar" "$INPUT/fluxnova-bpmn-model.jar" "$INPUT/fluxnova-cmmn-model.jar" \
        "$INPUT/fluxnova-dmn-model.jar" "$INPUT/fluxnova-connect-core.jar" "$INPUT/fluxnova-engine-plugin-connect.jar" \
        "$INPUT/fluxnova-juel.jar" "$INPUT/fluxnova-spin-core.jar" "$INPUT/fluxnova-spin-dataformat-json-jackson.jar" \
    --foreign-prefix org.finos.fluxnova --foreign-label Fluxnova \
    --operaton "$INPUT/operaton-engine.jar" "$INPUT/operaton-commons-typed-values.jar" \
    --operaton-prefix org.operaton \
    --include 'org.finos.fluxnova.bpm.engine.**' \
    --exclude '**.impl.**' 'org.finos.fluxnova.bpm.engine.variable.**' 'org.finos.fluxnova.bpm.engine.test.**' \
        'org.finos.fluxnova.bpm.engine.spring.**' \
    --callbacks "$BRIDGE/bridge-callbacks.txt" \
    --handwritten "$BRIDGE/bridge-handwritten.txt" \
    --references "$BRIDGE/foreign-references.txt" \
    --ignore-references 'org.finos.fluxnova.bpm.engine.spring.**' 'org.finos.fluxnova.bpm.engine.test.**' \
        'org.finos.fluxnova.bpm.spring.boot.**' 'org.finos.fluxnova.bpm.application.**' \
    --header "$BRIDGE/bridge-header.txt" \
    --core-package io.github.kthoms.operaton.plugin.fluxnovabridge.core \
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
