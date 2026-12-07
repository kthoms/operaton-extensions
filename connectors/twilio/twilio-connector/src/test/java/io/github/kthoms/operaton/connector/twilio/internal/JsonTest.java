/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.twilio.TwilioException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonTest {

    @Test
    void readsEveryValueKind() {
        Map<String, Object> m = Json.readObject(
                " {\"s\":\"a\\nb\\u00e4\\ud83d\\ude00\",\"l\":-12,\"d\":1.5e2,\"t\":true,\"f\":false,\"n\":null,\"a\":[1,[2],{}],\"o\":{\"k\":\"v\"}} ");
        assertThat(m)
                .containsEntry("s", "a\nb\u00e4\ud83d\ude00")
                .containsEntry("l", -12L)
                .containsEntry("d", 150.0)
                .containsEntry("t", true)
                .containsEntry("f", false)
                .containsEntry("n", null)
                .containsEntry("a", List.of(1L, List.of(2L), Map.of()))
                .containsEntry("o", Map.of("k", "v"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "{",
                "[1,",
                "{\"a\"}",
                "{\"a\":1,}",
                "[1 2]",
                "\"unterminated",
                "\"bad \\q escape\"",
                "\"short \\u12\"",
                "\"bad \\uZZZZ\"",
                "\"tab\there\"",
                "{1:2}",
                "tru",
                "nul",
                "-",
                "1.2.3",
                "{} x",
                "[]]",
                "\"\\"
            })
    void rejectsMalformedDocuments(String json) {
        assertThatThrownBy(() -> Json.read(json))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("Invalid JSON");
    }

    @Test
    void rejectsNestingBeyondTheLimit() {
        String deep = "[".repeat(100) + "]".repeat(100);
        assertThatThrownBy(() -> Json.read(deep))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("nesting");
        assertThat(Json.read("[".repeat(60) + "]".repeat(60))).isInstanceOf(List.class);
    }

    @Test
    void readObjectRefusesOtherTopLevelValues() {
        assertThatThrownBy(() -> Json.readObject("[1]")).hasMessageContaining("an array");
        assertThatThrownBy(() -> Json.readObject("\"x\"")).hasMessageContaining("String");
        assertThatThrownBy(() -> Json.readObject("null")).hasMessageContaining("null");
        assertThatThrownBy(() -> Json.read(null)).isInstanceOf(TwilioException.class);
    }

    @Test
    void writesCompactDeterministicJsonWithEscapes() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("b", "q\"\\\n\t\u0001\u2028");
        m.put("a", List.of(1, 2.5, true, "x"));
        m.put("n", null);
        m.put("m", Map.of("k", List.of()));
        assertThat(Json.write(m))
                .isEqualTo(
                        "{\"b\":\"q\\\"\\\\\\n\\t\\u0001\\u2028\",\"a\":[1,2.5,true,\"x\"],\"n\":null,\"m\":{\"k\":[]}}");
    }

    @Test
    void refusesToWriteAnUnsupportedType() {
        assertThatThrownBy(() -> Json.write(Map.of("k", new Object())))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("Cannot write");
    }

    @Test
    void writtenJsonReadsBackEqual() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("x", "Ünï\"code");
        m.put("y", List.of(1L, 2L));
        assertThat(Json.readObject(Json.write(m))).isEqualTo(m);
    }
}
