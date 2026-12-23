/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.stripebilling.StripeException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FormEncoderTest {

    private static List<String> flat(String name, Object value) {
        List<Map.Entry<String, String>> out = new ArrayList<>();
        FormEncoder.flatten("test", name, value, out);
        return out.stream().map(e -> e.getKey() + "=" + e.getValue()).toList();
    }

    @Test
    void aNumberThatWouldExpandPastTheLimitIsRefusedWithoutExpandingIt() {
        for (String text : new String[] {"1e500000000", "-1e500000000", "1e-500000000"}) {
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    java.time.Duration.ofSeconds(1),
                    () -> assertThatThrownBy(() -> flat("amount", new BigDecimal(text)))
                            .as(text)
                            .isInstanceOf(StripeException.class)
                            .hasMessageContaining("'amount'")
                            .hasMessageContaining("1000 digits")
                            .hasMessageNotContaining("500000000"));
        }
    }

    @Test
    void aNumberOfExactlyTheLimitIsEncodedExactly() {
        assertThat(flat("amount", new BigDecimal("1E+999"))).containsExactly("amount=1" + "0".repeat(999));
    }

    @Test
    void flattensMapsListsAndScalarsInBracketNotation() {
        Map<String, Object> price = new LinkedHashMap<>();
        price.put("currency", "eur");
        price.put("unit_amount", 1999L);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("price_data", price);
        item.put("quantity", 2);
        assertThat(flat("line_items", List.of(item, Map.of("price", "price_1"))))
                .containsExactly(
                        "line_items[0][price_data][currency]=eur",
                        "line_items[0][price_data][unit_amount]=1999",
                        "line_items[0][quantity]=2",
                        "line_items[1][price]=price_1");
        assertThat(flat("metadata", Map.of("ok", true))).containsExactly("metadata[ok]=true");
    }

    @Test
    void aWholeDoubleIsSentWithoutADecimalPoint() {
        assertThat(flat("amount", 2000.0)).containsExactly("amount=2000");
        assertThat(flat("rate", 2.5)).containsExactly("rate=2.5");
        assertThat(flat("amount", new BigDecimal("1E+3"))).containsExactly("amount=1000");
    }

    @Test
    void anEmptyStringIsKeptBecauseStripeUsesItToUnsetAField() {
        assertThat(flat("metadata", Map.of("old", ""))).containsExactly("metadata[old]=");
    }

    @Test
    void refusesNullsForeignTypesBadKeysAndHugeNesting() {
        Map<String, Object> withNull = new LinkedHashMap<>();
        withNull.put("a", null);
        assertThatThrownBy(() -> flat("metadata", withNull))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("'metadata[a]' is null")
                .hasMessageContaining("empty string");
        assertThatThrownBy(() -> flat("metadata", Map.of("a", new Object())))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("holds a Object");
        assertThatThrownBy(() -> flat("metadata", Map.of("a[b]", "x")))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("without brackets");
        assertThatThrownBy(() -> flat("metadata", Map.of(" ", "x"))).isInstanceOf(StripeException.class);
        Object deep = "x";
        for (int i = 0; i < 12; i++) {
            deep = Map.of("k", deep);
        }
        Object tooDeep = deep;
        assertThatThrownBy(() -> flat("m", tooDeep))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("deeper than");
    }

    @Test
    void convertsBetweenCamelAndSnakeCase() {
        assertThat(FormEncoder.snake("paymentMethodTypes")).isEqualTo("payment_method_types");
        assertThat(FormEncoder.snake("amount")).isEqualTo("amount");
        assertThat(FormEncoder.camel("client_secret")).isEqualTo("clientSecret");
        assertThat(FormEncoder.camel("id")).isEqualTo("id");
    }
}
