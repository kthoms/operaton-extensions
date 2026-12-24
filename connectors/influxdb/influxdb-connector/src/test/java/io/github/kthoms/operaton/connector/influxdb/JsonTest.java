/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from connectors/pagerduty (JsonTest.java) of this repository; the exception type and the messages of this reader.
 */
package io.github.kthoms.operaton.connector.influxdb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonTest {

    private static String nestedArrays(int depth) {
        return "[".repeat(depth) + "]".repeat(depth);
    }

    private static Object nestedLists(int depth) {
        Object value = "leaf";
        for (int i = 0; i < depth; i++) {
            value = List.of(value);
        }
        return value;
    }

    @Test
    void theReaderAcceptsTheMaximumNestingOfArraysAndRejectsOneMore() {
        assertThat(Json.read(nestedArrays(Json.MAX_DEPTH))).isInstanceOf(List.class);
        assertThatThrownBy(() -> Json.read(nestedArrays(Json.MAX_DEPTH + 1)))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("nesting deeper than " + Json.MAX_DEPTH);
    }

    @Test
    void theReaderAcceptsTheMaximumNestingOfObjectsAndRejectsOneMore() {
        String ok = "{\"a\":".repeat(Json.MAX_DEPTH - 1) + "1" + "}".repeat(Json.MAX_DEPTH - 1);
        assertThat(Json.read(ok)).isInstanceOf(Map.class);
        String deep = "{\"a\":".repeat(Json.MAX_DEPTH) + "1" + "}".repeat(Json.MAX_DEPTH);
        assertThat(Json.read(deep)).isInstanceOf(Map.class);
        String tooDeep = "{\"a\":".repeat(Json.MAX_DEPTH + 1) + "1" + "}".repeat(Json.MAX_DEPTH + 1);
        assertThatThrownBy(() -> Json.read(tooDeep))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("nesting deeper than " + Json.MAX_DEPTH);
    }

    @Test
    void aVeryDeepTextFailsWithAnExceptionNotAStackOverflow() {
        assertThatThrownBy(() -> Json.read(nestedArrays(100_000))).isInstanceOf(InfluxdbException.class);
    }

    @Test
    void theWriterAcceptsTheMaximumNestingAndRejectsOneMore() {
        assertThat(Json.write(nestedLists(Json.MAX_DEPTH))).startsWith("[").endsWith("]");
        assertThatThrownBy(() -> Json.write(nestedLists(Json.MAX_DEPTH + 1)))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("nesting deeper than " + Json.MAX_DEPTH);
    }

    @Test
    void aStructureThatContainsItselfFailsInsteadOfOverflowingTheStack() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("self", map);
        assertThatThrownBy(() -> Json.write(map)).isInstanceOf(InfluxdbException.class);
        List<Object> list = new ArrayList<>();
        list.add(list);
        assertThatThrownBy(() -> Json.write(list)).isInstanceOf(InfluxdbException.class);
    }
}
