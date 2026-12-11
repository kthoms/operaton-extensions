/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ElasticsearchParametersTest {

    @Test
    void placeholderValuesAreTheParametersMapPlusUnknownInputs() {
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("index", "orders");
        inputs.put("parameters", Map.of("a", 1));
        inputs.put("customer", "C-1");

        assertThat(ElasticsearchParameters.placeholderValues(inputs))
                .containsOnly(Map.entry("a", 1), Map.entry("customer", "C-1"));
    }

    @Test
    void aPlaceholderGivenTwiceFails() {
        assertThatThrownBy(() -> ElasticsearchParameters.placeholderValues(
                        Map.of("parameters", Map.of("customer", 1), "customer", 2)))
                .hasMessageContaining("both");
    }

    @Test
    void everyOperationInputIsKnown() {
        for (ElasticsearchOperation operation : ElasticsearchOperation.values()) {
            for (String input : operation.inputs()) {
                assertThat(ElasticsearchParameters.isKnownInput(input))
                        .as(input)
                        .isTrue();
            }
        }
    }

    @Test
    void parsesBooleansAndIntegersStrictly() {
        assertThat(ElasticsearchParameters.bool("x", "TRUE", false)).isTrue();
        assertThat(ElasticsearchParameters.bool("x", null, true)).isTrue();
        assertThatThrownBy(() -> ElasticsearchParameters.bool("x", "yes", false))
                .hasMessageContaining("true or false");
        assertThat(ElasticsearchParameters.integer("x", " 12 ")).isEqualTo(12);
        assertThat(ElasticsearchParameters.integer("x", 3L)).isEqualTo(3);
        assertThat(ElasticsearchParameters.integer("x", null)).isNull();
        assertThatThrownBy(() -> ElasticsearchParameters.integer("x", -1)).hasMessageContaining("non-negative");
        assertThatThrownBy(() -> ElasticsearchParameters.integer("x", 1.5))
                .hasMessageContaining("non-negative integer");
        assertThatThrownBy(() -> ElasticsearchParameters.integer("x", "ten")).hasMessageContaining("integer");
    }

    @Test
    void namesComeFromTextOrCollections() {
        assertThat(ElasticsearchParameters.names("x", "a, b,,c")).containsExactly("a", "b", "c");
        assertThat(ElasticsearchParameters.names("x", List.of("a", "b"))).containsExactly("a", "b");
        assertThat(ElasticsearchParameters.names("x", null)).isNull();
        assertThatThrownBy(() -> ElasticsearchParameters.names("x", 5)).hasMessageContaining("comma separated");
    }

    @Test
    void blankTextIsAbsent() {
        assertThat(ElasticsearchParameters.text("  ")).isNull();
        assertThat(ElasticsearchParameters.text(null)).isNull();
        assertThat(ElasticsearchParameters.text("a")).isEqualTo("a");
    }

    @Test
    void resultFormatParsesCaseAndDashInsensitively() {
        assertThat(ResultFormat.parse("single-document")).isEqualTo(ResultFormat.SINGLE_DOCUMENT);
        assertThat(ResultFormat.parse("hits")).isEqualTo(ResultFormat.HITS);
        assertThatThrownBy(() -> ResultFormat.parse("rows")).hasMessageContaining("Unknown resultFormat");
    }
}
