/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Every bound of a subscription: the value at the bound passes, one beyond fails and names the setting. */
class InboundSubscriptionTest {

    private static InboundSubscription.Builder valid() {
        return InboundSubscription.builder("s").queue("work-items").startProcess("p");
    }

    private static void bounds(
            String setting,
            Function<InboundSubscription.Builder, InboundSubscription.Builder> low,
            Function<InboundSubscription.Builder, InboundSubscription.Builder> high,
            Function<InboundSubscription.Builder, InboundSubscription.Builder> belowLow,
            Function<InboundSubscription.Builder, InboundSubscription.Builder> aboveHigh) {
        low.apply(valid()).build();
        high.apply(valid()).build();
        assertThatThrownBy(() -> belowLow.apply(valid()).build()).hasMessageContaining(setting);
        assertThatThrownBy(() -> aboveHigh.apply(valid()).build()).hasMessageContaining(setting);
    }

    @Test
    void defaults() {
        InboundSubscription s = valid().build();
        assertThat(s.concurrency()).isEqualTo(1);
        assertThat(s.batchSize()).isEqualTo(10);
        assertThat(s.visibilityTimeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(s.maxDequeueCount()).isEqualTo(5);
        assertThat(s.onPoison()).isEqualTo(PoisonHandling.POISON_QUEUE);
        assertThat(s.poisonQueue()).isEqualTo("work-items-poison");
        assertThat(s.maxJsonDepth()).isEqualTo(64);
    }

    @Test
    void numericBounds() {
        bounds(
                "concurrency",
                b -> b.concurrency(1),
                b -> b.concurrency(64),
                b -> b.concurrency(0),
                b -> b.concurrency(65));
        bounds("batch-size", b -> b.batchSize(1), b -> b.batchSize(32), b -> b.batchSize(0), b -> b.batchSize(33));
        bounds(
                "max-dequeue-count",
                b -> b.maxDequeueCount(1),
                b -> b.maxDequeueCount(1000),
                b -> b.maxDequeueCount(0),
                b -> b.maxDequeueCount(1001));
        bounds(
                "max-json-depth",
                b -> b.maxJsonDepth(1),
                b -> b.maxJsonDepth(1000),
                b -> b.maxJsonDepth(0),
                b -> b.maxJsonDepth(1001));
    }

    @Test
    void durationBounds() {
        bounds(
                "visibility-timeout",
                b -> b.visibilityTimeout(Duration.ofSeconds(1)),
                b -> b.visibilityTimeout(Duration.ofDays(7)),
                b -> b.visibilityTimeout(Duration.ofMillis(999)),
                b -> b.visibilityTimeout(Duration.ofDays(7).plusMillis(1)));
        bounds(
                "poll-interval",
                b -> b.pollInterval(Duration.ofMillis(10)),
                b -> b.pollInterval(Duration.ofMinutes(5)),
                b -> b.pollInterval(Duration.ofMillis(9)),
                b -> b.pollInterval(Duration.ofMinutes(5).plusMillis(1)));
        bounds(
                "retry-backoff",
                b -> b.retryBackoff(Duration.ZERO),
                b -> b.retryBackoff(Duration.ofDays(7)),
                b -> b.retryBackoff(Duration.ofMillis(-1)),
                b -> b.retryBackoff(Duration.ofDays(7).plusMillis(1)));
    }

    @Test
    void structuralRules() {
        assertThatThrownBy(() -> InboundSubscription.builder("s").queue("q-abc").build())
                .hasMessageContaining("action");
        assertThatThrownBy(
                        () -> InboundSubscription.builder("s").startProcess("p").build())
                .hasMessageContaining("queue");
        assertThatThrownBy(() -> valid().queue("BAD NAME").build())
                .hasMessageContaining("queue name")
                .hasMessageNotContaining("BAD NAME");
        assertThatThrownBy(() -> valid().poisonQueue("work-items").build()).hasMessageContaining("must differ");
        assertThatThrownBy(() -> valid().poisonQueue("BAD NAME").build()).hasMessageNotContaining("BAD NAME");
        assertThatThrownBy(() -> valid().correlationKey("k", "$.k").build()).hasMessageContaining("correlation");
        valid().onPoison(PoisonHandling.DROP).build();
    }

    @Test
    void sourcesAreParsedAtBuildTime() {
        assertThatThrownBy(() -> valid().variable("v", "$.[broken").build()).hasMessageContaining("v");
        valid().variable("v", "const:x").variable("w", "$.a.b[0]?").build();
    }
}
