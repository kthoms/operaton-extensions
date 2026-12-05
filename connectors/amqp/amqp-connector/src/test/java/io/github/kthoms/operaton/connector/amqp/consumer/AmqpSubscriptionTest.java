/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class AmqpSubscriptionTest {

    @Test
    void defaultsAreApplied() {
        AmqpSubscription subscription =
                AmqpSubscription.builder("orders").queue("q").startProcess("p").build();

        assertThat(subscription.broker()).isNull();
        assertThat(subscription.prefetch()).isEqualTo(10);
        assertThat(subscription.concurrency()).isEqualTo(1);
        assertThat(subscription.maxAttempts()).isEqualTo(5);
        assertThat(subscription.onPoison()).isEqualTo(PoisonHandling.DEAD_LETTER);
        assertThat(subscription.deadLetterExchange()).isEmpty();
        assertThat(subscription.deadLetterRoutingKey()).isEqualTo("q.dlq");
        assertThat(subscription.variables()).containsOnlyKeys("payload");
    }

    @Test
    void backoffGrowsExponentiallyUpToTheCap() {
        AmqpSubscription subscription = AmqpSubscription.builder("o")
                .queue("q")
                .startProcess("p")
                .initialBackoff(Duration.ofSeconds(1))
                .backoffMultiplier(2)
                .maxBackoff(Duration.ofSeconds(5))
                .build();

        assertThat(subscription.backoffAfter(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(subscription.backoffAfter(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(subscription.backoffAfter(3)).isEqualTo(Duration.ofSeconds(4));
        assertThat(subscription.backoffAfter(4)).isEqualTo(Duration.ofSeconds(5));
        assertThat(subscription.backoffAfter(40)).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void invalidSubscriptionsAreRejected() {
        assertThatThrownBy(() -> AmqpSubscription.builder("o").startProcess("p").build())
                .hasMessageContaining("queue is required");
        assertThatThrownBy(() -> AmqpSubscription.builder("o")
                        .queue("q")
                        .correlateMessage(" ")
                        .build())
                .hasMessageContaining("requires messageName");
        assertThatThrownBy(() -> AmqpSubscription.builder("o")
                        .queue("q")
                        .startProcess("p")
                        .correlationKey("k", "$.k")
                        .build())
                .hasMessageContaining("does not take correlation keys");
        assertThatThrownBy(() -> AmqpSubscription.builder("o")
                        .queue("q")
                        .startProcess("p")
                        .valueFormat(ValueFormat.TEXT)
                        .businessKey("$.id")
                        .build())
                .hasMessageContaining("needs JSON");
        assertThatThrownBy(() -> AmqpSubscription.builder("o")
                        .queue("q")
                        .startProcess("p")
                        .maxAttempts(0)
                        .build())
                .hasMessageContaining("maxAttempts");
        assertThatThrownBy(() -> AmqpSubscription.builder("o")
                        .queue("q")
                        .startProcess("p")
                        .prefetch(0)
                        .build())
                .hasMessageContaining("prefetch");
        assertThatThrownBy(() -> AmqpSubscription.builder("o")
                        .queue("q")
                        .startProcess("p")
                        .queueArgument("x-queue-type", "quorum")
                        .build())
                .hasMessageContaining("only apply when declareQueue");
        assertThatThrownBy(() -> AmqpSubscription.builder("o")
                        .queue("q")
                        .startProcess("p")
                        .variable("v", "bogus")
                        .build())
                .hasMessageContaining("variable 'v'");
    }
}
