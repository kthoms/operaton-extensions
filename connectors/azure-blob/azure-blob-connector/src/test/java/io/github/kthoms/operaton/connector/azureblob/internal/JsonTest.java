/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonTest {

    @Test
    void escapesQuotesBackslashesAndControlCharacters() {
        assertThat(Json.array(List.of("a\"b", "c\\d", "e\nf\rg\th", "\u0001\u001f")))
                .isEqualTo("[\"a\\\"b\",\"c\\\\d\",\"e\\nf\\rg\\th\",\"\\u0001\\u001f\"]");
    }

    @Test
    void keepsUnicodeAndWritesEmptyContainers() {
        assertThat(Json.array(List.of("日本語 ü"))).isEqualTo("[\"日本語 ü\"]");
        assertThat(Json.array(List.of())).isEqualTo("[]");
        assertThat(Json.object(Map.of())).isEqualTo("{}");
        assertThat(Json.arrayOfObjects(List.of())).isEqualTo("[]");
    }

    @Test
    void writesNullsNumbersBooleansAndTextInObjects() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("n", null);
        map.put("i", 3);
        map.put("b", true);
        map.put("s", "x\"y");
        map.put("k\"ey", 1.5);
        assertThat(Json.object(map)).isEqualTo("{\"n\":null,\"i\":3,\"b\":true,\"s\":\"x\\\"y\",\"k\\\"ey\":1.5}");
        assertThat(Json.arrayOfObjects(List.of(Map.of("a", "b"), Map.of()))).isEqualTo("[{\"a\":\"b\"},{}]");
    }
}
