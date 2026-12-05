/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OutboundMessageTest {

    private static final String TOPIC = "projects/p/topics/t";

    @Test
    void validMessageKeepsItsParts() {
        OutboundMessage m = new OutboundMessage(TOPIC, "body", Map.of("a", "b"), "key");
        assertThat(m.attributes()).containsEntry("a", "b");
        assertThat(m.orderingKey()).isEqualTo("key");
        assertThat(m.toString()).doesNotContain("body");
    }

    @Test
    void blankOrderingKeyMeansUnordered() {
        assertThat(new OutboundMessage(TOPIC, "b", null, " ").orderingKey()).isNull();
    }

    @Test
    void violationsOfTheServiceLimitsFailWhenTheMessageIsBuilt() {
        assertThatThrownBy(() -> new OutboundMessage("t", "b", Map.of(), null)).hasMessageContaining("full name");
        assertThatThrownBy(() -> new OutboundMessage(TOPIC, "", Map.of(), null)).hasMessageContaining("body");
        assertThatThrownBy(() -> new OutboundMessage(TOPIC, "b", Map.of("goog-x", "v"), null))
                .hasMessageContaining("goog");
        assertThatThrownBy(() -> new OutboundMessage(TOPIC, "b", Map.of("", "v"), null))
                .hasMessageContaining("empty");
        assertThatThrownBy(() -> new OutboundMessage(TOPIC, "b", Map.of("k", "v".repeat(1025)), null))
                .hasMessageContaining("1024");
        assertThatThrownBy(() -> new OutboundMessage(TOPIC, "b", Map.of("k".repeat(257), "v"), null))
                .hasMessageContaining("256");
        assertThatThrownBy(() -> new OutboundMessage(TOPIC, "b", Map.of(), "k".repeat(1025)))
                .hasMessageContaining("ordering key");
        assertThatThrownBy(() -> new OutboundMessage(TOPIC, "x".repeat(9_000_001), Map.of(), null))
                .hasMessageContaining("limit");
        Map<String, String> many = new LinkedHashMap<>();
        for (int i = 0; i < 101; i++) {
            many.put("a" + i, "v");
        }
        assertThatThrownBy(() -> new OutboundMessage(TOPIC, "b", many, null)).hasMessageContaining("limit is 100");
    }

    @Test
    void theLimitsThemselvesAreAccepted() {
        Map<String, String> hundred = new LinkedHashMap<>();
        for (int i = 0; i < 100; i++) {
            hundred.put("a" + i, "v");
        }
        hundred.put("a0", "v".repeat(1024));
        assertThat(new OutboundMessage(TOPIC, "x".repeat(9_000_000), hundred, "k".repeat(1024)).attributes())
                .hasSize(100);
    }
}
