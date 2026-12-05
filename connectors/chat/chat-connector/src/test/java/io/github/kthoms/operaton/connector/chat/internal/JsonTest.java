/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.chat.ChatException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonTest {

    @Test
    void writesMapsInInsertionOrderWithEscapes() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("b", "quote\" back\\ nl\n tab\t ctl\u0001 sep\u2028");
        map.put("a", List.of(1, true, 2.5));
        map.put("n", null);

        assertThat(Json.write(map))
                .isEqualTo(
                        "{\"b\":\"quote\\\" back\\\\ nl\\n tab\\t ctl\\u0001 sep\\u2028\",\"a\":[1,true,2.5],\"n\":null}");
    }

    @Test
    void refusesToWriteUnknownTypes() {
        assertThatThrownBy(() -> Json.write(new Object()))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("Cannot write");
    }

    @Test
    void readsAllValueTypes() {
        Object value = Json.read(
                " {\"s\":\"a\\u00e9\\n\\\"\\/\",\"i\":-12,\"d\":1.5e2,\"t\":true,\"f\":false,\"n\":null,\"l\":[1,\"x\",[]],\"o\":{}} ");

        assertThat(value).isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) value;
        assertThat(map.get("s")).isEqualTo("a\u00e9\n\"/");
        assertThat(map.get("i")).isEqualTo(-12L);
        assertThat(map.get("d")).isEqualTo(150.0);
        assertThat(map.get("t")).isEqualTo(true);
        assertThat(map.get("f")).isEqualTo(false);
        assertThat(map).containsKey("n");
        assertThat(map.get("n")).isNull();
        assertThat(map.get("l")).isEqualTo(List.of(1L, "x", List.of()));
        assertThat(map.get("o")).isEqualTo(Map.of());
        assertThat(map.keySet()).containsExactly("s", "i", "d", "t", "f", "n", "l", "o");
    }

    @Test
    void roundTripsWhatItWrites() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("text", "line1\nline2 \"q\" \\ \u00fc \ud83d\ude00");
        map.put("list", List.of("a", "b"));

        assertThat(Json.read(Json.write(map))).isEqualTo(map);
    }

    @Test
    void rejectsInvalidDocuments() {
        for (String bad : new String[] {
            "",
            "{",
            "{\"a\"}",
            "{\"a\":1,}",
            "[1 2]",
            "tru",
            "\"abc",
            "{\"a\":1} x",
            "01x",
            "\"\\q\"",
            "\"\\u12\"",
            "nul",
            "{1:2}"
        }) {
            assertThatThrownBy(() -> Json.read(bad)).as(bad).isInstanceOf(ChatException.class);
        }
        assertThatThrownBy(() -> Json.read("[".repeat(100))).hasMessageContaining("nesting deeper");
        assertThatThrownBy(() -> Json.read(null)).isInstanceOf(ChatException.class);
    }

    @Test
    void readObjectRequiresAnObject() {
        assertThat(Json.readObject("{\"ok\":true}")).containsEntry("ok", true);
        assertThatThrownBy(() -> Json.readObject("[1]"))
                .hasMessageContaining("Expected a JSON object but found an array");
        assertThatThrownBy(() -> Json.readObject("\"s\"")).hasMessageContaining("String");
    }
}
