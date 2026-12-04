/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class InboundSubscriptionTest {

    private static InboundSubscription.Builder start() {
        return InboundSubscription.builder("s").subscription("sub").startProcess("p");
    }

    @Test
    void defaults() {
        InboundSubscription s = start().build();
        assertThat(s.action()).isEqualTo(InboundAction.START_PROCESS);
        assertThat(s.variables()).containsOnlyKeys("payload");
        assertThat(s.onPoison()).isEqualTo(PoisonHandling.DROP);
        assertThat(s.concurrency()).isEqualTo(1);
        assertThat(s.maxOutstandingMessages()).isEqualTo(100);
        assertThat(s.maxAckExtension()).isEqualTo(Duration.ofMinutes(10));
        assertThat(s.bodyFormat()).isEqualTo(BodyFormat.JSON);
    }

    @Test
    void deadLetterTopicImpliesDeadLetterHandling() {
        assertThat(start().deadLetterTopic("dlq").build().onPoison()).isEqualTo(PoisonHandling.DEAD_LETTER);
    }

    @Test
    void invalidSubscriptionsNeverBuild() {
        assertThatThrownBy(
                        () -> InboundSubscription.builder("s").startProcess("p").build())
                .hasMessageContaining("subscription");
        assertThatThrownBy(() -> InboundSubscription.builder("s")
                        .subscription("q")
                        .startProcess(" ")
                        .build())
                .hasMessageContaining("processDefinitionKey");
        assertThatThrownBy(() -> start().correlationKey("a", "$.a").build()).hasMessageContaining("correlation keys");
        assertThatThrownBy(() -> InboundSubscription.builder("s")
                        .subscription("q")
                        .correlateMessage("m")
                        .processDefinitionKey("p")
                        .build())
                .hasMessageContaining("processDefinitionKey");
        assertThatThrownBy(() ->
                        start().bodyFormat(BodyFormat.TEXT).businessKey("$.id").build())
                .hasMessageContaining("needs JSON");
        assertThatThrownBy(() -> start().onPoison(PoisonHandling.DEAD_LETTER).build())
                .hasMessageContaining("deadLetterTopic");
        assertThatThrownBy(() -> start().onPoison(PoisonHandling.DROP)
                        .deadLetterTopic("d")
                        .build())
                .hasMessageContaining("DROP");
        assertThatThrownBy(() -> start().concurrency(0).build()).hasMessageContaining("concurrency");
        assertThatThrownBy(
                        () -> start().concurrency(5).maxOutstandingMessages(4).build())
                .hasMessageContaining("maxOutstandingMessages");
        assertThatThrownBy(() -> start().maxAckExtension(Duration.ofSeconds(5)).build())
                .hasMessageContaining("maxAckExtension");
        assertThatThrownBy(() -> start().maxAckExtension(Duration.ofHours(2)).build())
                .hasMessageContaining("maxAckExtension");
        assertThatThrownBy(() -> start().variable("v", "bogus").build()).hasMessageContaining("not valid");
    }
}
