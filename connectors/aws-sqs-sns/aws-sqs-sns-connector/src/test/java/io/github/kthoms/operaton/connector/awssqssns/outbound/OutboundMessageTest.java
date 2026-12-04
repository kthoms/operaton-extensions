/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OutboundMessageTest {

    private static final String Q = "http://localhost:4566/000000000000/q";
    private static final String FIFO = "http://localhost:4566/000000000000/q.fifo";
    private static final String TOPIC = "arn:aws:sns:us-east-1:000000000000:t";

    @Test
    void sqsParametersBecomeAMessage() {
        OutboundMessage m = SqsSendAction.buildMessage(
                Q,
                Map.of(
                        "body",
                        Map.of("a", 1),
                        "attributes",
                        Map.of("n", 5, "s", "x", "b", new byte[] {1}),
                        "delaySeconds",
                        "7"),
                null);
        assertThat(m.body()).isEqualTo("{\"a\":1}");
        assertThat(m.delaySeconds()).isEqualTo(7);
        assertThat(m.attributes().get("n").type()).isEqualTo("Number");
        assertThat(m.attributes().get("s").type()).isEqualTo("String");
        assertThat(m.attributes().get("b").isBinary()).isTrue();
    }

    @Test
    void limitsAreCheckedBeforeAnythingIsSent() {
        assertThatThrownBy(() -> SqsSendAction.buildMessage(Q, Map.of(), null))
                .hasMessageContaining("'body' is required");
        assertThatThrownBy(() -> SqsSendAction.buildMessage(Q, Map.of("body", "x", "delaySeconds", 901), null))
                .hasMessageContaining("delaySeconds");
        assertThatThrownBy(() -> SqsSendAction.buildMessage(FIFO, Map.of("body", "x"), null))
                .hasMessageContaining("messageGroupId is required");
        assertThatThrownBy(() -> SqsSendAction.buildMessage(
                        FIFO, Map.of("body", "x", "messageGroupId", "g", "delaySeconds", 5), null))
                .hasMessageContaining("FIFO");
        assertThatThrownBy(
                        () -> SqsSendAction.buildMessage(Q, Map.of("body", "x", "messageDeduplicationId", "d"), null))
                .hasMessageContaining("only for FIFO");
        Map<String, Object> many = new LinkedHashMap<>();
        for (int i = 0; i < 11; i++) {
            many.put("a" + i, "v");
        }
        assertThatThrownBy(() -> SqsSendAction.buildMessage(Q, Map.of("body", "x", "attributes", many), null))
                .hasMessageContaining("limit is 10");
        assertThatThrownBy(() ->
                        SqsSendAction.buildMessage(Q, Map.of("body", "x", "attributes", Map.of("AWS.x", "v")), null))
                .hasMessageContaining("AWS.");
        assertThatThrownBy(() ->
                        SqsSendAction.buildMessage(Q, Map.of("body", "x", "attributes", Map.of("bad name", "v")), null))
                .hasMessageContaining("invalid message attribute name");
        assertThatThrownBy(() -> SqsSendAction.buildMessage(Q, Map.of("body", "x", "attributes", "nomap"), null))
                .hasMessageContaining("must be a map");
    }

    @Test
    void snsMessage() {
        OutboundMessage m = SnsPublishAction.buildMessage(
                Map.of("topicArn", TOPIC, "message", "hi", "subject", "s", "deliveryMode", "x"), null);
        assertThat(m.subject()).isEqualTo("s");
        assertThat(m.service()).isEqualTo(OutboundMessage.Service.SNS);
        assertThatThrownBy(() -> SnsPublishAction.buildMessage(Map.of("topicArn", "nope", "message", "hi"), null))
                .hasMessageContaining("topic ARN");
        assertThatThrownBy(() -> SnsPublishAction.buildMessage(
                        Map.of("topicArn", TOPIC, "message", "hi", "subject", "x".repeat(101)), null))
                .hasMessageContaining("subject");
        assertThatThrownBy(
                        () -> SnsPublishAction.buildMessage(Map.of("topicArn", TOPIC + ".fifo", "message", "hi"), null))
                .hasMessageContaining("messageGroupId is required");
    }

    @Test
    void deliveryModeIsValidated() {
        assertThatThrownBy(() -> new io.github.kthoms.operaton.connector.awssqssns.internal.Params(
                                "sqs-send", Map.of("deliveryMode", "LATER"))
                        .enumValue("deliveryMode", DeliveryMode.class, DeliveryMode.AFTER_COMMIT))
                .hasMessageContaining("AFTER_COMMIT");
    }
}
