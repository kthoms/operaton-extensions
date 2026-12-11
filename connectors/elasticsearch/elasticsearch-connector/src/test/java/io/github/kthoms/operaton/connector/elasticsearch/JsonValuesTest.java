/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.elasticsearch.internal.JsonValues;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonValuesTest {

    @Test
    void acceptsJsonTextMapsListsAndScalars() {
        assertThat(JsonValues.toNode("x", "{\"a\": 1}").toString()).isEqualTo("{\"a\":1}");
        assertThat(JsonValues.toNode("x", Map.of("a", List.of(1, 2))).toString())
                .isEqualTo("{\"a\":[1,2]}");
        assertThat(JsonValues.toNode("x", new BigDecimal("1.50")).decimalValue())
                .isEqualByComparingTo("1.5");
        assertThat(JsonValues.toNode("x", null)).isNull();
    }

    @Test
    void rejectsInvalidJsonAndUnsupportedTypes() {
        assertThatThrownBy(() -> JsonValues.toNode("document", "{not json"))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("'document' is not valid JSON");
        assertThatThrownBy(() -> JsonValues.toNode("document", new Object()))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("'document' must be JSON text");
    }

    @Test
    void objectAndArrayChecksNameTheInput() {
        assertThatThrownBy(() -> JsonValues.toObject("query", "[1]", Map.of()))
                .hasMessageContaining("'query' must be a JSON object");
        assertThatThrownBy(() -> JsonValues.toArray("documents", "{}", Map.of()))
                .hasMessageContaining("'documents' must be a JSON array");
    }

    @Test
    void fillsPlaceholdersWithValuesNotText() {
        JsonNode filled = JsonValues.toObject(
                "query",
                "{\"term\": {\"customer\": {\"$param\": \"customer\"}}, \"range\": [{\"$param\": \"limits\"}]}",
                Map.of("customer", "x\"}}, \"match_all\": {\"a\": {\"", "limits", Map.of("lte", 5)));

        // the hostile value stays one string; it cannot add a clause
        assertThat(filled.get("term").get("customer").isTextual()).isTrue();
        assertThat(filled.get("term").size()).isEqualTo(1);
        assertThat(filled.has("match_all")).isFalse();
        assertThat(filled.get("range").get(0).get("lte").asInt()).isEqualTo(5);
    }

    @Test
    void aValueThatLooksLikeAPlaceholderIsNotFilledAgain() {
        JsonNode filled = JsonValues.toObject(
                "query", "{\"a\": {\"$param\": \"p\"}}", Map.of("p", Map.of("$param", "other"), "other", "boom"));

        assertThat(filled.get("a").get("$param").asText()).isEqualTo("other");
    }

    @Test
    void anUnknownPlaceholderFails() {
        assertThatThrownBy(() -> JsonValues.toObject("query", "{\"a\": {\"$param\": \"missing\"}}", Map.of()))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("placeholder")
                .hasMessageContaining("missing");
    }

    @Test
    void aNullPlaceholderValueBecomesJsonNull() {
        java.util.Map<String, Object> values = new java.util.HashMap<>();
        values.put("p", null);

        JsonNode filled = JsonValues.toObject("query", "{\"a\": {\"$param\": \"p\"}}", values);

        assertThat(filled.get("a").isNull()).isTrue();
    }

    @Test
    void convertsToPlainJavaForProcessVariables() {
        Object plain = JsonValues.toJava(JsonValues.toNode("x", "{\"a\": [1, {\"b\": null}], \"c\": 2.5}"));

        assertThat(plain)
                .isEqualTo(Map.of(
                        "a", java.util.Arrays.asList(1, java.util.Collections.singletonMap("b", null)), "c", 2.5));
        assertThat(JsonValues.toJava(null)).isNull();
    }

    @Test
    void trailingTextAndDuplicateKeysFailInsteadOfBeingDropped() {
        assertThatThrownBy(() -> JsonValues.toNode("query", "{\"term\": {\"a\": 1}}}"))
                .hasMessageContaining("'query' is not valid JSON");
        assertThatThrownBy(() -> JsonValues.toNode("query", "{\"a\": 1} {\"b\": 2}"))
                .hasMessageContaining("'query' is not valid JSON");
        assertThatThrownBy(() -> JsonValues.toNode("query", "{} x")).hasMessageContaining("not valid JSON");
        assertThatThrownBy(() -> JsonValues.toNode("query", "{\"bool\": {}, \"bool\": {\"must\": []}}"))
                .hasMessageContaining("not valid JSON")
                .hasMessageContaining("Duplicate field");
    }

    @Test
    void collectsTheNamesOfThePlaceholdersAtAnyDepth() {
        java.util.Set<String> names = new java.util.TreeSet<>();
        JsonValues.collectPlaceholders(
                JsonValues.toNode("q", "{\"a\": [{\"$param\": \"x\"}, {\"b\": {\"$param\": \"y\"}}], \"c\": 1}"),
                names);

        assertThat(names).containsExactly("x", "y");
    }
}
