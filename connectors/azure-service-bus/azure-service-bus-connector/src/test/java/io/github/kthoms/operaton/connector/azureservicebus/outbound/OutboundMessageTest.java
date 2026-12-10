/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnection.Destination;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OutboundMessageTest {

    private static final Destination QUEUE = Destination.queue("orders");

    private static OutboundMessage message(String body, Map<String, String> properties) {
        return new OutboundMessage(QUEUE, "id-1", body, properties, null, null, null, null, null);
    }

    @Test
    void aValidMessageKeepsItsPartsAndBlankOptionsBecomeNull() {
        OutboundMessage m = new OutboundMessage(
                Destination.topic("events"),
                "id-1",
                "{}",
                Map.of("a", "b"),
                " ",
                "",
                "c-1",
                "s-1",
                Duration.ofMinutes(5));
        assertThat(m.subject()).isNull();
        assertThat(m.contentType()).isNull();
        assertThat(m.correlationId()).isEqualTo("c-1");
        assertThat(m.sessionId()).isEqualTo("s-1");
        assertThat(m.destination().topic()).isTrue();
        assertThat(m.bodyBytes()).isEqualTo(2);
    }

    @Test
    void bodyAndIdsAreRequired() {
        assertThatThrownBy(() -> message("", Map.of())).hasMessageContaining("the body is required");
        assertThatThrownBy(() -> message(null, Map.of())).hasMessageContaining("the body is required");
        assertThatThrownBy(() -> new OutboundMessage(QUEUE, " ", "x", Map.of(), null, null, null, null, null))
                .hasMessageContaining("the message id is required");
        assertThatThrownBy(() -> Destination.queue(" ")).hasMessageContaining("name is required");
    }

    @Test
    void limitsOfTheServiceAreChecked() {
        String tooLong = "x".repeat(129);
        assertThatThrownBy(() -> new OutboundMessage(QUEUE, tooLong, "x", Map.of(), null, null, null, null, null))
                .hasMessageContaining("messageId is longer than 128");
        assertThatThrownBy(() -> new OutboundMessage(QUEUE, "i", "x", Map.of(), null, null, null, tooLong, null))
                .hasMessageContaining("sessionId is longer than 128");
        assertThatThrownBy(() -> new OutboundMessage(QUEUE, "i", "x", Map.of(), null, null, tooLong, null, null))
                .hasMessageContaining("correlationId is longer than 128");
        assertThatThrownBy(() -> new OutboundMessage(QUEUE, "i", "x", Map.of(), tooLong, null, null, null, null))
                .hasMessageContaining("subject is longer than 128");
        assertThatThrownBy(() -> new OutboundMessage(QUEUE, "i", "x", Map.of(), null, tooLong, null, null, null))
                .hasMessageContaining("content type is longer than 128");
        assertThatThrownBy(() -> new OutboundMessage(QUEUE, "i", "x", Map.of(), null, null, null, null, Duration.ZERO))
                .hasMessageContaining("time to live must be positive");
        assertThatThrownBy(() -> message("x", Map.of(" ", "v"))).hasMessageContaining("property names");
    }

    @Test
    void toStringNeverContainsThePayloadOrPropertyValues() {
        OutboundMessage m = message("TOP-SECRET-BODY", Map.of("k", "SECRET-VALUE"));
        assertThat(m.toString()).doesNotContain("SECRET").contains("orders", "id-1");
    }
}
