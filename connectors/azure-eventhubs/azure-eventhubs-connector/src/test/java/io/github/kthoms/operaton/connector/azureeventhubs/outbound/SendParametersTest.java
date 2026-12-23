/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Round 2, bad input: what a send call may carry, checked before anything is sent. */
class SendParametersTest {

    private static Map<String, Object> params(Object... keyValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    @Test
    void oneEventWithEverything() {
        List<OutboundMessage> messages = EventHubsSendAction.buildMessages(
                params(
                        "eventHub",
                        " telemetry ",
                        "message",
                        Map.of("temp", 21),
                        "messageId",
                        "m-1",
                        "partitionKey",
                        "device-7",
                        "contentType",
                        "application/json",
                        "correlationId",
                        "c-1",
                        "properties",
                        Map.of("unit", "C", "n", 3)),
                null);

        assertThat(messages).singleElement().satisfies(m -> {
            assertThat(m.eventHub()).isEqualTo("telemetry");
            assertThat(m.body()).isEqualTo("{\"temp\":21}");
            assertThat(m.messageId()).isEqualTo("m-1");
            assertThat(m.partitionKey()).isEqualTo("device-7");
            assertThat(m.contentType()).isEqualTo("application/json");
            assertThat(m.correlationId()).isEqualTo("c-1");
            assertThat(m.properties()).containsEntry("unit", "C").containsEntry("n", "3");
        });
    }

    @Test
    void aBatchGetsOneEventPerItemWithRandomIdsAndSharedSettings() {
        List<OutboundMessage> messages = EventHubsSendAction.buildMessages(
                params("eventHub", "h", "messages", List.of("a", Map.of("b", 1), "c"), "partitionKey", "k"), null);

        assertThat(messages).extracting(OutboundMessage::body).containsExactly("a", "{\"b\":1}", "c");
        assertThat(messages).extracting(OutboundMessage::messageId).doesNotHaveDuplicates();
        assertThat(messages).extracting(OutboundMessage::partitionKey).containsOnly("k");
    }

    @Test
    void theEventHubIsRequired() {
        assertThatThrownBy(() -> EventHubsSendAction.buildMessages(params("message", "x"), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'eventHub' is required");
    }

    @Test
    void exactlyOneOfMessageAndMessages() {
        assertThatThrownBy(() -> EventHubsSendAction.buildMessages(params("eventHub", "h"), null))
                .hasMessageContaining("exactly one of");
        assertThatThrownBy(() -> EventHubsSendAction.buildMessages(
                        params("eventHub", "h", "message", "x", "messages", List.of("y")), null))
                .hasMessageContaining("exactly one of");
    }

    @Test
    void anEmptyEventIsRefused() {
        assertThatThrownBy(() -> EventHubsSendAction.buildMessages(params("eventHub", "h", "message", ""), null))
                .hasMessageContaining("is empty");
        assertThatThrownBy(() ->
                        EventHubsSendAction.buildMessages(params("eventHub", "h", "messages", List.of("a", "")), null))
                .hasMessageContaining("is empty");
    }

    @Test
    void messagesMustBeANonEmptyList() {
        assertThatThrownBy(() ->
                        EventHubsSendAction.buildMessages(params("eventHub", "h", "messages", "not a list"), null))
                .hasMessageContaining("must be a list");
        assertThatThrownBy(
                        () -> EventHubsSendAction.buildMessages(params("eventHub", "h", "messages", List.of()), null))
                .hasMessageContaining("must not be empty");
    }

    @Test
    void aBatchTakesNoSingleMessageId() {
        assertThatThrownBy(() -> EventHubsSendAction.buildMessages(
                        params("eventHub", "h", "messages", List.of("a"), "messageId", "m"), null))
                .hasMessageContaining("messageId");
    }

    @Test
    void tooManyEventsInOneCallAreRefused() {
        List<String> many = java.util.Collections.nCopies(MessageSender.MAX_EVENTS_PER_CALL + 1, "x");
        assertThatThrownBy(() -> EventHubsSendAction.buildMessages(params("eventHub", "h", "messages", many), null))
                .hasMessageContaining("the limit is");
    }

    @Test
    void aTooLongKeyIsRefused() {
        String tooLong = "k".repeat(OutboundMessage.MAX_KEY_LENGTH + 1);
        assertThatThrownBy(() -> EventHubsSendAction.buildMessages(
                        params("eventHub", "h", "message", "x", "partitionKey", tooLong), null))
                .hasMessageContaining("partitionKey is longer");
        assertThatThrownBy(() -> EventHubsSendAction.buildMessages(
                        params("eventHub", "h", "message", "x", "messageId", tooLong), null))
                .hasMessageContaining("messageId is longer");
    }

    @Test
    void propertiesMustBeAMapWithNamedValues() {
        assertThatThrownBy(() -> EventHubsSendAction.buildMessages(
                        params("eventHub", "h", "message", "x", "properties", "nope"), null))
                .hasMessageContaining("must be a map");
        Map<String, Object> nullName = new HashMap<>();
        nullName.put(" ", "v");
        assertThatThrownBy(() -> EventHubsSendAction.buildMessages(
                        params("eventHub", "h", "message", "x", "properties", nullName), null))
                .hasMessageContaining("names must not be blank");
        Map<String, Object> noValue = new HashMap<>();
        noValue.put("n", null);
        assertThatThrownBy(() -> EventHubsSendAction.buildMessages(
                        params("eventHub", "h", "message", "x", "properties", noValue), null))
                .hasMessageContaining("no value");
    }

    @Test
    void aDeliveryModeThatDoesNotExistIsRefused() {
        assertThatThrownBy(() -> new io.github.kthoms.operaton.connector.azureeventhubs.internal.Params(
                                "eventhubs-send", params("deliveryMode", "SOMETIME"))
                        .enumValue("deliveryMode", DeliveryMode.class, DeliveryMode.AFTER_COMMIT))
                .hasMessageContaining("must be one of");
    }

    @Test
    void anOutboundMessageNeverShowsItsPayloadOrPropertyValues() {
        OutboundMessage message =
                new OutboundMessage("h", "id-1", "PAYLOAD-SECRET", Map.of("k", "VALUE-SECRET"), "pk", null, null);
        assertThat(message.toString()).doesNotContain("PAYLOAD-SECRET").doesNotContain("VALUE-SECRET");
    }

    @Test
    void anEventBlankOrWithoutBodyOrIdIsRefused() {
        assertThatThrownBy(() -> new OutboundMessage(" ", "id", "b", Map.of(), null, null, null))
                .hasMessageContaining("event hub name");
        assertThatThrownBy(() -> new OutboundMessage("h", " ", "b", Map.of(), null, null, null))
                .hasMessageContaining("message id");
        assertThatThrownBy(() -> new OutboundMessage("h", "id", "", Map.of(), null, null, null))
                .hasMessageContaining("body is required");
    }
}
