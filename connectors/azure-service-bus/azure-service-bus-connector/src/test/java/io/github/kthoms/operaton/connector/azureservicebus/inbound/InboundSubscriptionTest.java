/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class InboundSubscriptionTest {

    private static InboundSubscription.Builder valid() {
        return InboundSubscription.builder("orders").queue("q").startProcess("p");
    }

    private static void invalid(
            Function<InboundSubscription.Builder, InboundSubscription.Builder> change, String text) {
        assertThatThrownBy(() -> change.apply(valid()).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(text);
    }

    @Test
    void defaultsAreSafe() {
        InboundSubscription s = valid().build();
        assertThat(s.onPoison()).isEqualTo(PoisonHandling.DEAD_LETTER);
        assertThat(s.concurrency()).isEqualTo(1);
        assertThat(s.prefetchCount()).isZero();
        assertThat(s.maxLockRenewal()).isEqualTo(Duration.ofMinutes(5));
        assertThat(s.sessions()).isFalse();
        assertThat(s.maxVariableLength()).isEqualTo(2000);
        assertThat(s.retryBackoff()).isEqualTo(Duration.ofSeconds(5));
        assertThat(s.variables()).containsOnlyKeys("payload");
        assertThat(s.entity()).isEqualTo("q");
    }

    @Test
    void aTopicSubscriptionNamesTheEntityWithBothParts() {
        InboundSubscription s = InboundSubscription.builder("n")
                .topicSubscription("t", "s")
                .correlateMessage("m")
                .businessKey("$.id")
                .build();
        assertThat(s.entity()).isEqualTo("t/s");
        assertThat(s.queue()).isNull();
    }

    @Test
    void theEntityIsExactlyOneOfQueueOrTopicSubscription() {
        assertThatThrownBy(
                        () -> InboundSubscription.builder("n").startProcess("p").build())
                .hasMessageContaining("either queue, or topic and subscription");
        assertThatThrownBy(() -> InboundSubscription.builder("n")
                        .topic("t")
                        .startProcess("p")
                        .build())
                .hasMessageContaining("either queue, or topic and subscription");
        assertThatThrownBy(() -> InboundSubscription.builder("n")
                        .queue("q")
                        .topicSubscription("t", "s")
                        .startProcess("p")
                        .build())
                .hasMessageContaining("mutually exclusive");
    }

    @Test
    void actionsTakeOnlyTheirOwnSettings() {
        invalid(b -> b.messageName("m"), "does not take a messageName");
        invalid(b -> b.correlationKey("k", "$.k"), "does not take correlation keys");
        assertThatThrownBy(() -> InboundSubscription.builder("n")
                        .queue("q")
                        .correlateMessage("m")
                        .businessKey("$.id")
                        .processDefinitionKey("p")
                        .build())
                .hasMessageContaining("does not take a processDefinitionKey");
        assertThatThrownBy(() -> InboundSubscription.builder("n")
                        .queue("q")
                        .startByMessage("m")
                        .correlationKey("k", "$.k")
                        .build())
                .hasMessageContaining("START_BY_MESSAGE does not take correlation keys");
        assertThatThrownBy(() -> InboundSubscription.builder("n")
                        .queue("q")
                        .action(InboundAction.CORRELATE_MESSAGE)
                        .build())
                .hasMessageContaining("requires messageName");
        assertThatThrownBy(() -> InboundSubscription.builder("n")
                        .queue("q")
                        .action(InboundAction.START_PROCESS)
                        .build())
                .hasMessageContaining("requires processDefinitionKey");
    }

    /** Without a business key or a correlation key a correlation would match any instance waiting for the message. */
    @Test
    void aCorrelationNeedsAtLeastOneSelector() {
        assertThatThrownBy(() -> InboundSubscription.builder("n")
                        .queue("q")
                        .correlateMessage("m")
                        .build())
                .hasMessageContaining("CORRELATE_MESSAGE requires a businessKey or at least one correlation key");
        assertThat(InboundSubscription.builder("n")
                        .queue("q")
                        .correlateMessage("m")
                        .correlationKey("orderId", "$.orderId")
                        .build()
                        .correlationKeys())
                .containsOnlyKeys("orderId");
        // starting through a message start event selects nothing, so it needs no selector
        assertThat(InboundSubscription.builder("n")
                        .queue("q")
                        .startByMessage("m")
                        .build()
                        .action())
                .isEqualTo(InboundAction.START_BY_MESSAGE);
    }

    /** The client's concurrency is per session; more than one handler would break the order within a session. */
    @Test
    void aSessionEntityIsHandledOneMessageAtATimePerSession() {
        invalid(b -> b.sessions(true).concurrency(2), "concurrency must be 1");
        InboundSubscription s = valid().sessions(true).maxConcurrentSessions(8).build();
        assertThat(s.concurrency()).isEqualTo(1);
        assertThat(s.maxConcurrentSessions()).isEqualTo(8);
        assertThat(valid().concurrency(4).build().concurrency()).isEqualTo(4);
    }

    @Test
    void theRetryBackoffIsBoundedByTheLockRenewal() {
        invalid(b -> b.retryBackoff(Duration.ofSeconds(-1)), "retryBackoff must not be negative");
        invalid(b -> b.retryBackoff(null), "retryBackoff must not be negative");
        invalid(b -> b.maxLockRenewal(Duration.ofSeconds(10)).retryBackoff(Duration.ofSeconds(11)), "must not exceed");
        invalid(b -> b.maxLockRenewal(Duration.ZERO), "must not exceed");
        assertThat(valid().maxLockRenewal(Duration.ofSeconds(10))
                        .retryBackoff(Duration.ofSeconds(10))
                        .build()
                        .retryBackoff())
                .isEqualTo(Duration.ofSeconds(10));
        assertThat(valid().maxLockRenewal(Duration.ZERO)
                        .retryBackoff(Duration.ZERO)
                        .build()
                        .retryBackoff())
                .isZero();
    }

    @Test
    void numbersAreBounded() {
        invalid(b -> b.concurrency(0), "concurrency must be at least 1");
        invalid(b -> b.prefetchCount(-1), "prefetchCount");
        invalid(b -> b.maxLockRenewal(Duration.ofSeconds(-1)), "maxLockRenewal");
        invalid(b -> b.maxLockRenewal(Duration.ofHours(25)), "maxLockRenewal");
        invalid(b -> b.maxConcurrentSessions(2), "needs sessions=true");
        invalid(b -> b.maxConcurrentSessions(0), "maxConcurrentSessions must be at least 1");
        invalid(b -> b.maxVariableLength(0), "maxVariableLength");
        invalid(b -> b.maxVariableLength(4001), "maxVariableLength");
        assertThat(valid().maxVariableLength(4000).build().maxVariableLength()).isEqualTo(4000);
        assertThat(valid().maxLockRenewal(Duration.ZERO)
                        .retryBackoff(Duration.ZERO)
                        .build()
                        .maxLockRenewal())
                .isZero();
    }

    @Test
    void sourcesAreParsedAndJsonSourcesNeedAJsonBody() {
        invalid(b -> b.businessKey("nonsense"), "businessKey");
        invalid(b -> b.variable("x", "$.x").bodyFormat(BodyFormat.TEXT), "needs JSON");
        invalid(b -> b.businessKey("$.id").bodyFormat(BodyFormat.TEXT), "needs JSON");
        assertThat(valid().bodyFormat(BodyFormat.TEXT)
                        .businessKey("messageId")
                        .build()
                        .businessKey())
                .isNotNull();
    }

    @Test
    void aBlankNameIsRejected() {
        assertThatThrownBy(() -> InboundSubscription.builder(" ")
                        .queue("q")
                        .startProcess("p")
                        .build())
                .hasMessageContaining("name must not be blank");
    }
}
