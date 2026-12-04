/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class InboundSubscriptionTest {

    private static InboundSubscription.Builder start() {
        return InboundSubscription.builder("s").queue("q").startProcess("p");
    }

    @Test
    void defaults() {
        InboundSubscription s = start().build();
        assertThat(s.action()).isEqualTo(InboundAction.START_PROCESS);
        assertThat(s.variables()).containsOnlyKeys("payload");
        assertThat(s.onPoison()).isEqualTo(PoisonHandling.DELETE);
        assertThat(s.waitTime()).isEqualTo(Duration.ofSeconds(20));
        assertThat(s.maxMessages()).isEqualTo(10);
        assertThat(s.envelope()).isEqualTo(MessageEnvelope.RAW);
    }

    @Test
    void deadLetterQueueImpliesDeadLetterHandling() {
        assertThat(start().deadLetterQueue("dlq").build().onPoison()).isEqualTo(PoisonHandling.DEAD_LETTER);
    }

    @Test
    void invalidSubscriptionsNeverBuild() {
        assertThatThrownBy(
                        () -> InboundSubscription.builder("s").startProcess("p").build())
                .hasMessageContaining("queue");
        assertThatThrownBy(() -> InboundSubscription.builder("s")
                        .queue("q")
                        .startProcess(" ")
                        .build())
                .hasMessageContaining("processDefinitionKey");
        assertThatThrownBy(() -> start().correlationKey("a", "$.a").build()).hasMessageContaining("correlation keys");
        assertThatThrownBy(() -> InboundSubscription.builder("s")
                        .queue("q")
                        .correlateMessage("m")
                        .processDefinitionKey("p")
                        .build())
                .hasMessageContaining("processDefinitionKey");
        assertThatThrownBy(() ->
                        start().bodyFormat(BodyFormat.TEXT).businessKey("$.id").build())
                .hasMessageContaining("needs JSON");
        assertThatThrownBy(() -> start().variable("t", "sns:topicArn").build()).hasMessageContaining("SNS envelope");
        assertThatThrownBy(() -> start().onPoison(PoisonHandling.DEAD_LETTER).build())
                .hasMessageContaining("deadLetterQueue");
        assertThatThrownBy(() -> start().onPoison(PoisonHandling.DELETE)
                        .deadLetterQueue("d")
                        .build())
                .hasMessageContaining("DELETE");
        assertThatThrownBy(() -> start().concurrency(0).build()).hasMessageContaining("concurrency");
        assertThatThrownBy(() -> start().maxMessages(11).build()).hasMessageContaining("maxMessages");
        assertThatThrownBy(() -> start().waitTime(Duration.ofSeconds(21)).build())
                .hasMessageContaining("waitTime");
        assertThatThrownBy(
                        () -> start().visibilityTimeout(Duration.ofMillis(500)).build())
                .hasMessageContaining("visibilityTimeout");
        assertThatThrownBy(() -> start().maxAttempts(-1).build()).hasMessageContaining("maxAttempts");
        assertThatThrownBy(() -> start().variable("v", "bogus").build()).hasMessageContaining("not valid");
    }
}
