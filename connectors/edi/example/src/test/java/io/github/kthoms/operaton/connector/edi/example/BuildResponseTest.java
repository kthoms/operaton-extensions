/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BuildResponseTest {

    private static Map<String, Object> segment(String tag, Object... elements) {
        Map<String, Object> segment = new LinkedHashMap<>();
        segment.put("tag", tag);
        segment.put("elements", List.of(elements));
        return segment;
    }

    private static Map<String, Object> order() {
        Map<String, Object> transaction = new LinkedHashMap<>();
        transaction.put("header", segment("UNH", "1", List.of("ORDERS", "D", "96A", "UN")));
        transaction.put("type", "ORDERS");
        transaction.put("version", "D96A");
        transaction.put("controlNumber", "1");
        transaction.put("segments", List.of(segment("BGM", "220", "PO-7", "9"), segment("LIN", "1")));
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("transactions", List.of(transaction));
        Map<String, Object> interchange = new LinkedHashMap<>();
        interchange.put("standard", "EDIFACT");
        interchange.put(
                "header",
                segment(
                        "UNB",
                        List.of("UNOC", "3"),
                        List.of("SELLER", "14"),
                        List.of("BUYER", "14"),
                        List.of("261224", "0830"),
                        "IC-1"));
        interchange.put("groups", List.of(group));
        return interchange;
    }

    @Test
    void thePartiesSwapSidesAndTheBgmAnswersTheOrder() {
        Map<String, Object> reply = BuildResponse.respond(order(), "ACK-9");

        @SuppressWarnings("unchecked")
        List<Object> unb = (List<Object>) ((Map<String, Object>) reply.get("header")).get("elements");
        assertThat(unb.get(1)).isEqualTo(List.of("BUYER", "14"));
        assertThat(unb.get(2)).isEqualTo(List.of("SELLER", "14"));
        assertThat(unb.get(4)).isEqualTo("ACK-9");
        @SuppressWarnings("unchecked")
        Map<String, Object> transaction = ((List<Map<String, Object>>)
                        ((List<Map<String, Object>>) reply.get("groups")).get(0).get("transactions"))
                .get(0);
        assertThat(transaction).containsEntry("type", "ORDRSP").doesNotContainKey("header");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> segments = (List<Map<String, Object>>) transaction.get("segments");
        assertThat(segments.get(0)).containsEntry("elements", List.of("231", "R-PO-7", "29"));
        assertThat(segments.get(1)).containsEntry("tag", "LIN");
    }

    @Test
    void theInputIsNotChanged() {
        Map<String, Object> order = order();
        BuildResponse.respond(order, "ACK-9");
        assertThat(order).isEqualTo(order());
    }

    @Test
    void x12OrdersAreRefused() {
        Map<String, Object> order = order();
        order.put("standard", "X12");
        assertThatThrownBy(() -> BuildResponse.respond(order, "1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The example answers EDIFACT ORDERS only, not X12");
    }
}
