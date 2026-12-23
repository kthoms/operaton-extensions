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
        invalid(b -> b.retryBackoff(Duration.ofSeconds(-1)), "retry-backoff must not be negative");
        invalid(b -> b.retryBackoff(null), "retry-backoff must not be negative");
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
        invalid(b -> b.concurrency(0), "concurrency must be between 1 and 1000");
        invalid(b -> b.prefetchCount(-1), "prefetch-count must be");
        invalid(b -> b.maxLockRenewal(Duration.ofSeconds(-1)), "max-lock-renewal must be");
        invalid(b -> b.maxLockRenewal(Duration.ofHours(25)), "max-lock-renewal must be");
        invalid(b -> b.maxConcurrentSessions(2), "needs sessions=true");
        invalid(b -> b.maxConcurrentSessions(0), "max-concurrent-sessions must be between 1 and 1000");
        invalid(b -> b.maxBodyBytes(0), "max-body-bytes must be between 1 and 100000000");
        assertThat(valid().build().maxBodyBytes()).isEqualTo(10L * 1024 * 1024);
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

    /** Every bounded setting: the lower edge and the bound are accepted, one outside either edge is refused by name. */
    @Test
    void everyBoundedSettingIsCheckedAtBothEdges() {
        record Bound(
                String name,
                long min,
                long max,
                java.util.function.BiConsumer<InboundSubscription.Builder, Long> set,
                java.util.function.Function<InboundSubscription, Long> get,
                boolean sessions) {}
        java.util.List<Bound> bounds = java.util.List.of(
                new Bound(
                        "concurrency",
                        1,
                        InboundSubscription.MAX_CONCURRENCY,
                        (b, v) -> b.concurrency(v.intValue()),
                        s -> (long) s.concurrency(),
                        false),
                new Bound(
                        "prefetch-count",
                        0,
                        InboundSubscription.MAX_PREFETCH_COUNT,
                        (b, v) -> b.prefetchCount(v.intValue()),
                        s -> (long) s.prefetchCount(),
                        false),
                new Bound(
                        "max-concurrent-sessions",
                        1,
                        InboundSubscription.MAX_CONCURRENCY,
                        (b, v) -> b.maxConcurrentSessions(v.intValue()),
                        s -> (long) s.maxConcurrentSessions(),
                        true),
                new Bound(
                        "max-body-bytes",
                        1,
                        InboundSubscription.MAX_MAX_BODY_BYTES,
                        (b, v) -> b.maxBodyBytes(v),
                        InboundSubscription::maxBodyBytes,
                        false));
        for (Bound bound : bounds) {
            for (long ok : new long[] {bound.min(), bound.max()}) {
                InboundSubscription.Builder b = valid();
                if (bound.sessions()) {
                    b.sessions(true);
                }
                bound.set().accept(b, ok);
                assertThat(bound.get().apply(b.build()))
                        .as(bound.name() + " at " + ok)
                        .isEqualTo(ok);
            }
            for (long bad : new long[] {bound.min() - 1, bound.max() + 1}) {
                InboundSubscription.Builder b = valid();
                if (bound.sessions()) {
                    b.sessions(true);
                }
                bound.set().accept(b, bad);
                assertThatThrownBy(b::build)
                        .as(bound.name() + " at " + bad)
                        .hasMessageContaining(bound.name() + " must be between")
                        .hasMessageContaining(String.valueOf(bound.max()))
                        .hasMessageContaining(String.valueOf(bad));
            }
        }
    }

    /**
     * The class guard: every int, long or Duration setting of the builder must have a bound case, in the table of
     * {@link #everyBoundedSettingIsCheckedAtBothEdges()} or among the Duration settings checked below. A new setting
     * without a bound fails here.
     */
    @Test
    void everyNumericBuilderSettingHasABoundCase() {
        java.util.Set<String> covered = new java.util.TreeSet<>(java.util.List.of(
                "concurrency",
                "prefetch-count",
                "max-concurrent-sessions",
                "max-body-bytes",
                // Durations, bounded in durationSettingsAreBounded
                "max-lock-renewal",
                "retry-backoff"));
        java.util.Set<String> numeric = new java.util.TreeSet<>();
        for (java.lang.reflect.Method m : InboundSubscription.Builder.class.getDeclaredMethods()) {
            if (!java.lang.reflect.Modifier.isPublic(m.getModifiers()) || m.getParameterCount() != 1) {
                continue;
            }
            Class<?> type = m.getParameterTypes()[0];
            if (type == int.class || type == long.class || type == Duration.class) {
                numeric.add(m.getName().replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(java.util.Locale.ROOT));
            }
        }
        assertThat(numeric).isNotEmpty().isEqualTo(covered);
    }

    @Test
    void durationSettingsAreBounded() {
        invalid(b -> b.maxLockRenewal(Duration.ofHours(24).plusMillis(1)), "max-lock-renewal must be between");
        invalid(b -> b.maxLockRenewal(Duration.ofMillis(-1)), "max-lock-renewal must be between");
        invalid(b -> b.maxLockRenewal(null), "max-lock-renewal must be between");
        assertThat(valid().maxLockRenewal(Duration.ofHours(24))
                        .retryBackoff(Duration.ofHours(24))
                        .build()
                        .maxLockRenewal())
                .isEqualTo(Duration.ofHours(24));
        invalid(b -> b.retryBackoff(Duration.ofMinutes(6)), "retry-backoff (PT6M) must not exceed max-lock-renewal");
        invalid(b -> b.retryBackoff(Duration.ofMillis(-1)), "retry-backoff must not be negative");
    }
}
