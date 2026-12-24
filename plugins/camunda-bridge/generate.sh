#!/usr/bin/env bash
# Regenerates the Camunda 7.24 engine API of the bridge with tools/bridge-generator.
#
#   plugins/camunda-bridge/generate.sh
#
# Inputs (pinned, independent of operaton.version): camunda-engine 7.24.0 and operaton-engine 2.0.0 plus the foreign
# standalone libraries, copied by the generator-input execution of camunda-bridge-plugin-verification/pom.xml.
# Outputs:
#   camunda-bridge-plugin/src/main/generated   the generated tree (never edited, never formatted)
#   camunda-bridge-plugin/src/main/java        skeletons of the types in bridge-handwritten.txt, written once
#   bridge-name-map.txt, foreign-public-types.txt, bridge-skeleton-closure.txt, bridge-ignored-references.txt
#
# The drift test generatedSourcesAreUpToDate runs this script with GEN_CLASSPATH, GEN_JAVA, GEN_INPUT, GEN_OUT,
# GEN_SKELETON_OUT and GEN_META_OUT set (no Maven call), so both use the same generator arguments.
#
# --ignore-references skips what other modules cover: engine-spring and the Spring Boot starter (Tasks 10, 11) and the
# test support (Task 8); the skipped owners are listed in bridge-ignored-references.txt. camunda-connect-core (the
# connect module's library, Task 6) is a --library: the engine API's references to it are checked, not skipped.
set -euo pipefail

BRIDGE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$BRIDGE/../.." && pwd)"
VERIFICATION="$BRIDGE/camunda-bridge-plugin-verification"

INPUT="${GEN_INPUT:-$VERIFICATION/target/generator-input}"
OUT="${GEN_OUT:-$BRIDGE/camunda-bridge-plugin/src/main/generated}"
SKELETON_OUT="${GEN_SKELETON_OUT:-$BRIDGE/camunda-bridge-plugin/src/main/java}"
META_OUT="${GEN_META_OUT:-$BRIDGE}"
JAVA="${GEN_JAVA:-java}"

if [[ -z "${GEN_CLASSPATH:-}" ]]; then
    "$ROOT/mvnw" -B -q -f "$ROOT/tools/bridge-generator/pom.xml" package -DskipTests
    "$ROOT/mvnw" -B -q -f "$VERIFICATION/pom.xml" dependency:copy@generator-input
    GEN_CLASSPATH="$ROOT/tools/bridge-generator/target/bridge-generator.jar"
fi

for jar in camunda-engine camunda-engine-dmn camunda-engine-feel-api camunda-commons-typed-values \
    camunda-commons-logging camunda-connect-core camunda-xml-model camunda-bpmn-model camunda-cmmn-model camunda-dmn-model \
    camunda-external-task-client camunda-spin-core camunda-spin-dataformat-json-jackson \
    operaton-engine operaton-commons-typed-values; do
    [[ -f "$INPUT/$jar.jar" ]] || { echo "generate.sh: missing input $INPUT/$jar.jar" >&2; exit 1; }
done

"$JAVA" -cp "$GEN_CLASSPATH" io.github.kthoms.operaton.tools.bridgegen.Main \
    --foreign "$INPUT/camunda-engine.jar" "$INPUT/camunda-engine-dmn.jar" "$INPUT/camunda-engine-feel-api.jar" \
    --library "$INPUT/camunda-commons-typed-values.jar" "$INPUT/camunda-commons-logging.jar" \
        "$INPUT/camunda-xml-model.jar" "$INPUT/camunda-bpmn-model.jar" "$INPUT/camunda-cmmn-model.jar" \
        "$INPUT/camunda-dmn-model.jar" "$INPUT/camunda-connect-core.jar" \
        "$INPUT/camunda-external-task-client.jar" "$INPUT/camunda-spin-core.jar" \
        "$INPUT/camunda-spin-dataformat-json-jackson.jar" \
    --foreign-prefix org.camunda --foreign-label Camunda \
    --operaton "$INPUT/operaton-engine.jar" "$INPUT/operaton-commons-typed-values.jar" \
    --operaton-prefix org.operaton \
    --include 'org.camunda.bpm.engine.**' \
    --exclude '**.impl.**' 'org.camunda.bpm.engine.variable.**' 'org.camunda.bpm.engine.test.**' \
        'org.camunda.bpm.engine.spring.**' \
    --callbacks "$BRIDGE/bridge-callbacks.txt" \
    --handwritten "$BRIDGE/bridge-handwritten.txt" \
    --references "$BRIDGE/foreign-references.txt" \
    --ignore-references 'org.camunda.bpm.engine.spring.**' 'org.camunda.bpm.engine.test.**' \
        'org.camunda.bpm.spring.boot.**' 'org.camunda.bpm.engine.rest.**' 'org.camunda.bpm.webapp.**' \
        'org.camunda.spin.plugin.**' 'org.camunda.bpm.engine.impl.event.CompensationEventHandler' \
    --header "$BRIDGE/bridge-header.txt" \
    --core-package io.github.kthoms.operaton.plugin.camundabridge.core \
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
