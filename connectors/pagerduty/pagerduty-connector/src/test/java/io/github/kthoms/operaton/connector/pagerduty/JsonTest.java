/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonTest {

    @Test
    void writesNestedValues() {
        Map<String, Object> value = new java.util.LinkedHashMap<>();
        value.put("text", "a \"quoted\" line\nbreak");
        value.put("list", List.of(1, true));
        value.put("details", Map.of("count", 2));
        assertThat(Json.write(value))
                .isEqualTo("{\"text\":\"a \\\"quoted\\\" line\\nbreak\",\"list\":[1,true],\"details\":{\"count\":2}}");
    }

    @Test
    void readsTheEventsApiAnswer() {
        Map<String, Object> answer =
                Json.readObject("{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"k-1\"}");
        assertThat(answer).containsEntry("status", "success").containsEntry("dedup_key", "k-1");
    }

    @Test
    void readsArraysAndEscapes() {
        assertThat(Json.read("[\"a\\u00e4\",null,false,1.5]"))
                .isEqualTo(java.util.Arrays.asList("aä", null, false, new java.math.BigDecimal("1.5")));
    }

    @Test
    void rejectsTrailingCharacters() {
        assertThatThrownBy(() -> Json.read("{} x")).isInstanceOf(PagerDutyException.class);
    }

    @Test
    void rejectsTruncatedText() {
        assertThatThrownBy(() -> Json.read("{\"a\":")).isInstanceOf(PagerDutyException.class);
    }
}
