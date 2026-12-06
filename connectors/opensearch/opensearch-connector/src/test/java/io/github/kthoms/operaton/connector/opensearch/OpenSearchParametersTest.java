/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OpenSearchParametersTest {

    @Test
    void placeholderValuesAreTheParametersMapPlusUnknownInputs() {
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("index", "orders");
        inputs.put("parameters", Map.of("a", 1));
        inputs.put("customer", "C-1");

        assertThat(OpenSearchParameters.placeholderValues(inputs))
                .containsOnly(Map.entry("a", 1), Map.entry("customer", "C-1"));
    }

    @Test
    void aPlaceholderGivenTwiceFails() {
        assertThatThrownBy(() -> OpenSearchParameters.placeholderValues(
                        Map.of("parameters", Map.of("customer", 1), "customer", 2)))
                .hasMessageContaining("both");
    }

    @Test
    void everyOperationInputIsKnown() {
        for (OpenSearchOperation operation : OpenSearchOperation.values()) {
            for (String input : operation.inputs()) {
                assertThat(OpenSearchParameters.isKnownInput(input)).as(input).isTrue();
            }
        }
    }

    @Test
    void parsesBooleansAndIntegersStrictly() {
        assertThat(OpenSearchParameters.bool("x", "TRUE", false)).isTrue();
        assertThat(OpenSearchParameters.bool("x", null, true)).isTrue();
        assertThatThrownBy(() -> OpenSearchParameters.bool("x", "yes", false)).hasMessageContaining("true or false");
        assertThat(OpenSearchParameters.integer("x", " 12 ")).isEqualTo(12);
        assertThat(OpenSearchParameters.integer("x", 3L)).isEqualTo(3);
        assertThat(OpenSearchParameters.integer("x", null)).isNull();
        assertThatThrownBy(() -> OpenSearchParameters.integer("x", -1)).hasMessageContaining("non-negative");
        assertThatThrownBy(() -> OpenSearchParameters.integer("x", 1.5)).hasMessageContaining("non-negative integer");
        assertThatThrownBy(() -> OpenSearchParameters.integer("x", "ten")).hasMessageContaining("integer");
    }

    @Test
    void namesComeFromTextOrCollections() {
        assertThat(OpenSearchParameters.names("x", "a, b,,c")).containsExactly("a", "b", "c");
        assertThat(OpenSearchParameters.names("x", List.of("a", "b"))).containsExactly("a", "b");
        assertThat(OpenSearchParameters.names("x", null)).isNull();
        assertThatThrownBy(() -> OpenSearchParameters.names("x", 5)).hasMessageContaining("comma separated");
    }

    @Test
    void blankTextIsAbsent() {
        assertThat(OpenSearchParameters.text("  ")).isNull();
        assertThat(OpenSearchParameters.text(null)).isNull();
        assertThat(OpenSearchParameters.text("a")).isEqualTo("a");
    }

    @Test
    void resultFormatParsesCaseAndDashInsensitively() {
        assertThat(ResultFormat.parse("single-document")).isEqualTo(ResultFormat.SINGLE_DOCUMENT);
        assertThat(ResultFormat.parse("hits")).isEqualTo(ResultFormat.HITS);
        assertThatThrownBy(() -> ResultFormat.parse("rows")).hasMessageContaining("Unknown resultFormat");
    }
}
