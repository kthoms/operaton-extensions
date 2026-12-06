/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class InboundSubscriptionTest {

    @Test
    void defaults() {
        InboundSubscription s = InboundSubscription.builder("orders")
                .topics("order-placed")
                .startProcess("order-process")
                .build();

        assertThat(s.subscriptionName()).isEqualTo("operaton-orders");
        assertThat(s.kind()).isEqualTo(SubscriptionKind.SHARED);
        assertThat(s.initialPosition()).isEqualTo(InitialPosition.EARLIEST);
        assertThat(s.deadLetterTopic()).isEqualTo("orders.dlt");
        assertThat(s.variables()).containsOnlyKeys("payload");
        assertThat(s.maxAttempts()).isEqualTo(10);
        assertThat(s.valueFormat()).isEqualTo(ValueFormat.JSON);
        assertThat(s.retryBackoff()).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void skipHasNoDeadLetterTopic() {
        InboundSubscription s = InboundSubscription.builder("orders")
                .topics("t")
                .startProcess("p")
                .onPoison(PoisonHandling.SKIP)
                .build();

        assertThat(s.deadLetterTopic()).isNull();
    }

    @Test
    void invalidConfigurationsFailLoudly() {
        assertThatThrownBy(
                        () -> InboundSubscription.builder("a").startProcess("p").build())
                .hasMessageContaining("at least one topic");
        assertThatThrownBy(() -> InboundSubscription.builder("a").topics("t").build())
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> InboundSubscription.builder("a")
                        .topics("t")
                        .startProcess(null)
                        .build())
                .hasMessageContaining("requires processDefinitionKey");
        assertThatThrownBy(() -> InboundSubscription.builder("a")
                        .topics("t")
                        .startProcess("p")
                        .correlationKey("x", "key")
                        .build())
                .hasMessageContaining("does not take correlation keys");
        assertThatThrownBy(() -> InboundSubscription.builder("a")
                        .topics("t")
                        .correlateMessage("m")
                        .variable("v", "$.bad[")
                        .build())
                .hasMessageContaining("variable 'v'");
        assertThatThrownBy(() -> InboundSubscription.builder("a")
                        .topics("t")
                        .startProcess("p")
                        .valueFormat(ValueFormat.TEXT)
                        .businessKey("$.id")
                        .build())
                .hasMessageContaining("needs JSON");
        assertThatThrownBy(() -> InboundSubscription.builder("a")
                        .topics("t")
                        .startProcess("p")
                        .consumerProperty("subscriptionName", "mine")
                        .build())
                .hasMessageContaining("cannot be overridden");
        assertThatThrownBy(() -> InboundSubscription.builder("a")
                        .topics("t")
                        .startProcess("p")
                        .concurrency(0)
                        .build())
                .hasMessageContaining("concurrency");
        assertThatThrownBy(() -> InboundSubscription.builder("a")
                        .topics("t")
                        .startProcess("p")
                        .kind(SubscriptionKind.EXCLUSIVE)
                        .concurrency(2)
                        .build())
                .hasMessageContaining("EXCLUSIVE");
        assertThatThrownBy(() -> InboundSubscription.builder("a")
                        .topics("t")
                        .startProcess("p")
                        .maxAttempts(-1)
                        .build())
                .hasMessageContaining("maxAttempts");
    }
}
