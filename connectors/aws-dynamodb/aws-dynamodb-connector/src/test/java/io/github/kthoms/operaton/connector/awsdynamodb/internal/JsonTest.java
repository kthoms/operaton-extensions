/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectorException;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonTest {

    @Test
    void parsesAllValueTypes() {
        Object parsed = Json.parse(
                " {\"s\":\"a\\n\\u00e9\\\"\",\"n\":-1.50e2,\"t\":true,\"f\":false,\"z\":null,\"l\":[1,[2]],\"o\":{}} ",
                "p");

        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("s", "a\né\"");
        expected.put("n", new BigDecimal("-1.50e2"));
        expected.put("t", true);
        expected.put("f", false);
        expected.put("z", null);
        expected.put("l", List.of(new BigDecimal("1"), List.of(new BigDecimal("2"))));
        expected.put("o", Map.of());
        assertThat(parsed).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "{",
                "{\"a\"}",
                "{\"a\":1,}",
                "[1,]",
                "[1 2]",
                "{\"a\":1 \"b\":2}",
                "tru",
                "\"abc",
                "\"a\\x\"",
                "{\"a\":1}{",
                "01x",
                "+1",
                "1.",
                "01",
                "-",
                "1e",
                ".5",
                "1e99999999999",
                "{\"a\":1,\"a\":2}",
                "\"\\u12\"",
                "{1:2}",
                "nul"
            })
    void rejectsInvalidJsonWithTheParameterName(String text) {
        assertThatThrownBy(() -> Json.parse(text, "item"))
                .isInstanceOf(DynamoDbConnectorException.class)
                .hasMessageStartingWith("item is not valid JSON");
    }

    @Test
    void theNestingDepthIsBounded() {
        String ok = "[".repeat(65) + "]".repeat(65);
        String tooDeep = "[".repeat(66) + "]".repeat(66);

        assertThat(Json.parse(ok, "item")).isNotNull();
        assertThatThrownBy(() -> Json.parse(tooDeep, "item")).hasMessageContaining("nested deeper than 64 levels");
    }

    @Test
    void theTextLengthIsBounded() {
        String atLimit = "\"" + "a".repeat(Json.MAX_CHARS - 2) + "\"";

        assertThat(Json.parse(atLimit, "item")).isInstanceOf(String.class);
        assertThatThrownBy(() -> Json.parse(atLimit + " ", "item"))
                .hasMessageContaining("more than the limit of 1048576");
    }

    @Test
    void writesCompactJsonWithEscapes() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("a", "x\"\\\n\t\r\u0001");
        value.put("n", 1.5);
        value.put("big", new BigDecimal("1E+3"));
        value.put("l", Arrays.asList(1L, null, true, List.of()));

        assertThat(Json.write(value))
                .isEqualTo("{\"a\":\"x\\\"\\\\\\n\\t\\r\\u0001\",\"n\":1.5,\"big\":1000,\"l\":[1,null,true,[]]}");
    }

    @Test
    void writingIsBoundedInDepthToo() {
        Object value = "x";
        for (int i = 0; i < 70; i++) {
            value = List.of(value);
        }
        Object tooDeep = value;

        assertThatThrownBy(() -> Json.write(tooDeep)).hasMessageContaining("nested deeper than 64 levels");
    }
}
