/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Every bound of a subscription: the limit passes, one beyond fails. */
class InboundSubscriptionTest {

    private static InboundSubscription.Builder base() {
        return InboundSubscription.builder("orders").stream("orders-stream").startProcess("order-process");
    }

    private static void rejects(UnaryOperator<InboundSubscription.Builder> change, String fragment) {
        assertThatThrownBy(() -> change.apply(base()).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(fragment);
    }

    @Test
    void theDefaultsAreValid() {
        InboundSubscription subscription = base().build();
        assertThat(subscription.maxRecords()).isEqualTo(InboundSubscription.DEFAULT_MAX_RECORDS);
        assertThat(subscription.onFailure()).isEqualTo(FailureHandling.BLOCK);
        assertThat(subscription.deduplicate()).isTrue();
    }

    @Test
    void maxRecordsPassesAtTenThousandAndFailsAbove() {
        assertThat(base().maxRecords(10_000).build().maxRecords()).isEqualTo(10_000);
        rejects(b -> b.maxRecords(10_001), "maxRecords");
        rejects(b -> b.maxRecords(0), "maxRecords");
    }

    @Test
    void bodyAndDepthLimitsAreBounded() {
        long ten = 10L * 1024 * 1024;
        assertThat(base().maxBodyBytes(ten).build().maxBodyBytes()).isEqualTo(ten);
        rejects(b -> b.maxBodyBytes(ten + 1), "maxBodyBytes");
        assertThat(base().maxJsonDepth(1000).build().maxJsonDepth()).isEqualTo(1000);
        rejects(b -> b.maxJsonDepth(1001), "maxJsonDepth");
        rejects(b -> b.maxJsonDepth(0), "maxJsonDepth");
    }

    @Test
    void shardLimitIsBounded() {
        assertThat(base().maxShards(1000).build().maxShards()).isEqualTo(1000);
        rejects(b -> b.maxShards(1001), "maxShards");
    }

    @Test
    void clockSkewMarginIsBoundedAndDefaultsToFiveMinutes() {
        assertThat(base().build().clockSkewMargin()).isEqualTo(Duration.ofMinutes(5));
        assertThat(base().clockSkewMargin(Duration.ZERO).build().clockSkewMargin())
                .isEqualTo(Duration.ZERO);
        assertThat(base().clockSkewMargin(Duration.ofHours(1)).build().clockSkewMargin())
                .isEqualTo(Duration.ofHours(1));
        rejects(b -> b.clockSkewMargin(Duration.ofMillis(-1)), "clockSkewMargin");
        rejects(b -> b.clockSkewMargin(Duration.ofHours(1).plusMillis(1)), "clockSkewMargin");
        rejects(b -> b.clockSkewMargin(null), "clockSkewMargin");
    }

    @Test
    void leaseMustCoverThreePollIntervals() {
        assertThat(base().pollInterval(Duration.ofSeconds(2))
                        .leaseDuration(Duration.ofSeconds(6))
                        .build()
                        .leaseDuration())
                .isEqualTo(Duration.ofSeconds(6));
        rejects(b -> b.pollInterval(Duration.ofSeconds(2)).leaseDuration(Duration.ofSeconds(5)), "leaseDuration");
        rejects(b -> b.leaseDuration(Duration.ofSeconds(4)), "leaseDuration");
    }

    @Test
    void streamNameAndActionAreChecked() {
        assertThatThrownBy(() -> InboundSubscription.builder("x").stream("bad name; drop")
                        .startProcess("p")
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("drop"));
        assertThatThrownBy(() -> InboundSubscription.builder("x").stream("s").build())
                .isInstanceOf(IllegalArgumentException.class);
    }
}
