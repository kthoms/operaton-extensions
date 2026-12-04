/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class StreamSubscriptionTest {

    private static StreamSubscription.Builder valid() {
        return StreamSubscription.builder("orders").stream("orders").startProcess("order-process");
    }

    @Test
    void defaults() {
        StreamSubscription sub = valid().build();

        assertThat(sub.group()).isEqualTo("operaton-orders");
        assertThat(sub.deadLetterStream()).isEqualTo("orders.dlq");
        assertThat(sub.groupStartId()).isEqualTo("0");
        assertThat(sub.createGroup()).isTrue();
        assertThat(sub.onPoison()).isEqualTo(PoisonHandling.DEAD_LETTER);
        assertThat(sub.variables()).containsOnlyKeys("payload");
        assertThat(sub.maxAttempts()).isEqualTo(5);
        assertThat(sub.claimIdle()).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void backoffGrowsAndIsCapped() {
        StreamSubscription sub = valid().build();

        assertThat(sub.backoffAfter(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(sub.backoffAfter(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(sub.backoffAfter(3)).isEqualTo(Duration.ofSeconds(4));
        assertThat(sub.backoffAfter(10)).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void invalidSubscriptionsAreRejectedWithTheReason() {
        assertThatThrownBy(
                        () -> StreamSubscription.builder("x").startProcess("p").build())
                .hasMessageContaining("stream is required");
        assertThatThrownBy(() ->
                        valid().correlateMessage("m").processDefinitionKey("p").build())
                .hasMessageContaining("does not take a processDefinitionKey");
        assertThatThrownBy(() -> StreamSubscription.builder("x").stream("s")
                        .correlateMessage(null)
                        .build())
                .hasMessageContaining("requires messageName");
        assertThatThrownBy(() -> valid().correlationKey("k", "$.k").build())
                .hasMessageContaining("does not take correlation keys");
        assertThatThrownBy(() -> valid().groupStartId("latest").build()).hasMessageContaining("groupStartId must be");
        assertThatThrownBy(() -> valid().variable("v", "nonsense").build()).hasMessageContaining("variable 'v'");
        assertThatThrownBy(() -> valid().concurrency(0).build()).hasMessageContaining("concurrency");
        assertThatThrownBy(() -> valid().maxAttempts(0).build()).hasMessageContaining("maxAttempts");
        assertThatThrownBy(() -> valid().deadLetterStream("orders").build())
                .hasMessageContaining("must differ from the stream");
        assertThatThrownBy(() -> valid().maxBackoff(Duration.ofMillis(1)).build())
                .hasMessageContaining("maxBackoff must not be shorter");
    }

    @Test
    void claimIdleMustExceedTheWorstCaseHandlingTime() {
        // 5 attempts with 1+2+4+8 s of back-off: 15 s
        assertThatThrownBy(() -> valid().claimIdle(Duration.ofSeconds(10)).build())
                .hasMessageContaining("claimIdle")
                .hasMessageContaining("handled twice");
        assertThat(valid().claimIdle(Duration.ofSeconds(16)).build().claimIdle())
                .isEqualTo(Duration.ofSeconds(16));
        // zero would strand every entry that stays pending: consumer names are random per start
        assertThatThrownBy(() -> valid().claimIdle(Duration.ZERO).build())
                .hasMessageContaining("claimIdle must be positive")
                .hasMessageContaining("only read again by a claim");
        assertThatThrownBy(() -> valid().claimIdle(Duration.ofSeconds(-1)).build())
                .hasMessageContaining("claimIdle must be positive");
    }
}
