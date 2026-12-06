/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobConnectorException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Coercion of call parameters: valid forms convert, everything else fails loudly with the parameter name. */
class AzureBlobParamsTest {

    private static AzureBlobParams params(Object value) {
        Map<String, Object> map = new HashMap<>();
        map.put("p", value);
        return new AzureBlobParams("azure-blob-test", map);
    }

    @Test
    void stringsAreTextAndBlankCountsAsAbsent() {
        assertThat(params("x").string("p")).isEqualTo("x");
        assertThat(params(12).string("p")).isEqualTo("12");
        assertThat(params("  ").string("p")).isNull();
        assertThat(params(null).string("p")).isNull();
        assertThat(params("x").string("other")).isNull();
        assertThatThrownBy(() -> params(" ").requiredString("p"))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessage("azure-blob-test: parameter 'p' is required");
    }

    @Test
    void numbersAcceptNumbersAndNumericTextAndRefuseTheRest() {
        assertThat(params(5).longValue("p")).isEqualTo(5L);
        assertThat(params(" 7 ").longValue("p")).isEqualTo(7L);
        assertThat(params("").longValue("p")).isNull();
        assertThat(params(null).intValue("p")).isNull();
        assertThat(params(9L).intValue("p")).isEqualTo(9);
        for (Function<AzureBlobParams, Object> convert :
                java.util.List.<Function<AzureBlobParams, Object>>of(p -> p.longValue("p"), p -> p.intValue("p"))) {
            assertThatThrownBy(() -> convert.apply(params("abc")))
                    .isInstanceOf(AzureBlobConnectorException.class)
                    .hasMessageContaining("parameter 'p'")
                    .hasMessageContaining("whole number");
        }
        assertThatThrownBy(() -> params(Integer.MAX_VALUE + 1L).intValue("p"))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("an int");
        assertThatThrownBy(() -> params(Long.MIN_VALUE).intValue("p")).hasMessageContaining("an int");
    }

    @Test
    void booleansAcceptTrueAndFalseOnly() {
        assertThat(params(true).bool("p", false)).isTrue();
        assertThat(params(" FALSE ").bool("p", true)).isFalse();
        assertThat(params("true").bool("p", false)).isTrue();
        assertThat(params(null).bool("p", true)).isTrue();
        assertThatThrownBy(() -> params("maybe").bool("p", false))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("parameter 'p' must be a boolean");
    }

    @Test
    void durationsAcceptDurationsSecondsAndIsoText() {
        assertThat(params(Duration.ofMinutes(2)).duration("p")).isEqualTo(Duration.ofMinutes(2));
        assertThat(params(90).duration("p")).isEqualTo(Duration.ofSeconds(90));
        assertThat(params("45").duration("p")).isEqualTo(Duration.ofSeconds(45));
        assertThat(params("PT15M").duration("p")).isEqualTo(Duration.ofMinutes(15));
        assertThat(params("p1d").duration("p")).isEqualTo(Duration.ofDays(1));
        assertThat(params(" ").duration("p")).isNull();
        assertThatThrownBy(() -> params("PT-x").duration("p"))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("parameter 'p'")
                .hasMessageContaining("ISO-8601");
        assertThatThrownBy(() -> params("soon").duration("p")).hasMessageContaining("parameter 'p'");
    }

    @Test
    void mapsConvertValuesToTextAndRefuseNonMapsAndNulls() {
        assertThat(params(Map.of("a", 1)).stringMap("p")).containsExactly(Map.entry("a", "1"));
        assertThat(params(null).stringMap("p")).isNull();
        assertThatThrownBy(() -> params("a=b").stringMap("p"))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("parameter 'p' must be a map");
        Map<String, Object> nullValue = new HashMap<>();
        nullValue.put("a", null);
        assertThatThrownBy(() -> params(nullValue).stringMap("p"))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("null keys or values");
        Map<String, Object> nullKey = new HashMap<>();
        nullKey.put(null, "v");
        assertThatThrownBy(() -> params(nullKey).stringMap("p")).hasMessageContaining("null keys or values");
    }

    @Test
    void everyActionRefusesAnUnknownConnectorId() {
        assertThatThrownBy(() -> AzureBlobAction.byId("azure-blob-nope"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("azure-blob-nope");
        for (AzureBlobAction action : AzureBlobAction.values()) {
            assertThat(AzureBlobAction.byId(action.id())).isSameAs(action);
        }
    }
}
