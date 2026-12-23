/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Round 2: a route that cannot work stops the application at startup, not at the first event. */
class InboundSubscriptionTest {

    private static InboundSubscription.Builder start() {
        return InboundSubscription.builder("s").eventHub("h").startProcess("p");
    }

    @Test
    void defaults() {
        InboundSubscription s = start().build();
        assertThat(s.consumerGroup()).isEqualTo("$Default");
        assertThat(s.bodyFormat()).isEqualTo(BodyFormat.JSON);
        assertThat(s.startPosition()).isEqualTo(StartPosition.LATEST);
        assertThat(s.onFailure()).isEqualTo(FailureHandling.BLOCK);
        assertThat(s.deduplicate()).isTrue();
        assertThat(s.maxBatchSize()).isEqualTo(10);
        assertThat(s.variables()).containsOnlyKeys("payload");
        assertThat(s.connection()).isNull();
    }

    @Test
    void theEventHubAndTheNameAreRequired() {
        assertThatThrownBy(
                        () -> InboundSubscription.builder("s").startProcess("p").build())
                .hasMessageContaining("eventHub is required");
        assertThatThrownBy(() -> InboundSubscription.builder(" ")
                        .eventHub("h")
                        .startProcess("p")
                        .build())
                .hasMessageContaining("name must not be blank");
        assertThatThrownBy(() -> InboundSubscription.builder("s").eventHub("h").build())
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void actionsNeedTheirOwnTarget() {
        assertThatThrownBy(() -> InboundSubscription.builder("s")
                        .eventHub("h")
                        .startProcess(" ")
                        .build())
                .hasMessageContaining("requires processDefinitionKey");
        assertThatThrownBy(() -> InboundSubscription.builder("s")
                        .eventHub("h")
                        .correlateMessage(" ")
                        .businessKey("$.id")
                        .build())
                .hasMessageContaining("requires messageName");
        assertThatThrownBy(() -> start().messageName("m").build()).hasMessageContaining("does not take a messageName");
        assertThatThrownBy(() -> start().correlationKey("k", "$.id").build())
                .hasMessageContaining("does not take correlation keys");
        assertThatThrownBy(() -> InboundSubscription.builder("s")
                        .eventHub("h")
                        .startByMessage("m")
                        .processDefinitionKey("p")
                        .build())
                .hasMessageContaining("does not take a processDefinitionKey");
        assertThatThrownBy(() -> InboundSubscription.builder("s")
                        .eventHub("h")
                        .startByMessage("m")
                        .correlationKey("k", "$.id")
                        .build())
                .hasMessageContaining("does not take correlation keys");
    }

    @Test
    void aCorrelatingRouteNeedsASelector() {
        assertThatThrownBy(() -> InboundSubscription.builder("s")
                        .eventHub("h")
                        .correlateMessage("m")
                        .build())
                .hasMessageContaining("requires a businessKey or at least one correlation key");
        InboundSubscription.builder("s")
                .eventHub("h")
                .correlateMessage("m")
                .correlationKey("k", "$.id")
                .build();
    }

    @Test
    void aBadSourceNamesTheMapping() {
        assertThatThrownBy(() -> start().businessKey("nonsense").build()).hasMessageContaining("businessKey");
        assertThatThrownBy(() -> start().variable("v", "$.a[").build()).hasMessageContaining("variable 'v'");
    }

    @Test
    void aJsonSourceNeedsAJsonBody() {
        assertThatThrownBy(() ->
                        start().bodyFormat(BodyFormat.TEXT).variable("v", "$.a").build())
                .hasMessageContaining("needs JSON");
        start().bodyFormat(BodyFormat.TEXT).variable("v", "body").build();
    }

    @Test
    void theEventIdVariableIsReserved() {
        assertThatThrownBy(() -> start().variable(InboundSubscription.EVENT_ID_VARIABLE, "body")
                        .build())
                .hasMessageContaining("reserved");
    }

    @Test
    void numbersAndDurationsAreRangeChecked() {
        assertThatThrownBy(() -> start().maxBatchSize(0).build()).hasMessageContaining("maxBatchSize");
        assertThatThrownBy(() -> start().maxBatchSize(1001).build()).hasMessageContaining("maxBatchSize");
        assertThatThrownBy(() -> start().maxWaitTime(Duration.ZERO).build()).hasMessageContaining("maxWaitTime");
        assertThatThrownBy(() -> start().prefetchCount(-1).build()).hasMessageContaining("prefetchCount");
        assertThatThrownBy(() -> start().retryBackoff(Duration.ZERO).build()).hasMessageContaining("retryBackoff");
        assertThatThrownBy(() -> start().retryBackoff(Duration.ofSeconds(10))
                        .maxRetryBackoff(Duration.ofSeconds(1))
                        .build())
                .hasMessageContaining("maxRetryBackoff");
        assertThatThrownBy(() -> start().maxAttempts(0).build()).hasMessageContaining("maxAttempts");
        assertThatThrownBy(() -> start().maxBodyBytes(0).build()).hasMessageContaining("maxBodyBytes");
        assertThatThrownBy(() -> start().loadBalancingInterval(Duration.ZERO).build())
                .hasMessageContaining("loadBalancingInterval");
        assertThatThrownBy(() ->
                        start().ownershipExpiration(Duration.ofSeconds(-1)).build())
                .hasMessageContaining("ownershipExpiration");
    }

    @Test
    void prefetchCountAndMaxBodyBytesAreBoundedAtTheEventHubsMaximaAndOnePastIsRefused() {
        assertThat(start().prefetchCount(0).build().prefetchCount()).isZero();
        assertThat(start().prefetchCount(InboundSubscription.MAX_PREFETCH_COUNT)
                        .build()
                        .prefetchCount())
                .isEqualTo(8000);
        assertThatThrownBy(() -> start().prefetchCount(InboundSubscription.MAX_PREFETCH_COUNT + 1)
                        .build())
                .hasMessageContaining("prefetchCount must be between 0")
                .hasMessageContaining("8001");
        assertThat(start().build().maxBodyBytes()).isEqualTo(1024L * 1024);
        assertThat(start().maxBodyBytes(1).build().maxBodyBytes()).isEqualTo(1);
        assertThat(start().maxBodyBytes(InboundSubscription.MAX_MAX_BODY_BYTES)
                        .build()
                        .maxBodyBytes())
                .isEqualTo(1_048_576L);
        assertThatThrownBy(() -> start().maxBodyBytes(InboundSubscription.MAX_MAX_BODY_BYTES + 1)
                        .build())
                .hasMessageContaining("maxBodyBytes must be between 1 and 1048576")
                .hasMessageContaining("1048577");
    }

    @Test
    void theEventHubNameMustFollowTheNamingRule() {
        for (String bad : java.util.List.of("-hub", "hub-", "a b", "hub/x", "x".repeat(257), "hub#")) {
            assertThatThrownBy(() -> InboundSubscription.builder("s")
                            .eventHub(bad)
                            .startProcess("p")
                            .build())
                    .as(bad)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("eventHub")
                    .hasMessageContaining("not shown");
        }
        for (String good : java.util.List.of("h", "a.b-c_d", "Hub9", "x".repeat(256))) {
            assertThat(InboundSubscription.builder("s")
                            .eventHub(good)
                            .startProcess("p")
                            .build()
                            .eventHub())
                    .isEqualTo(good);
        }
    }

    @Test
    void theCheckpointTimeoutDefaultsTo30SecondsAndIsBoundedFrom1SecondTo10Minutes() {
        assertThat(start().build().checkpointTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(start().checkpointTimeout(Duration.ofSeconds(1)).build().checkpointTimeout())
                .isEqualTo(Duration.ofSeconds(1));
        assertThat(start().checkpointTimeout(Duration.ofMinutes(10)).build().checkpointTimeout())
                .isEqualTo(Duration.ofMinutes(10));
        for (Duration invalid : new Duration[] {
            Duration.ofMillis(999),
            Duration.ZERO,
            Duration.ofSeconds(-1),
            Duration.ofMinutes(10).plusMillis(1)
        }) {
            assertThatThrownBy(() -> start().checkpointTimeout(invalid).build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("checkpointTimeout must be between PT1S and PT10M, was " + invalid);
        }
        assertThatThrownBy(() -> start().checkpointTimeout(null).build())
                .hasMessageContaining("checkpointTimeout must be between PT1S and PT10M, was null");
    }

    /** A start route whose longest event id has exactly {@code length} characters. */
    private static InboundSubscription.Builder withLongestEventId(int length) {
        // (default) / name / h / $Default / partition (10) / sequence number (20): 9 + 1 + 8 + 10 + 20 + 5 = 53
        String name = "s".repeat(length - 53);
        return InboundSubscription.builder(name).eventHub("h").startProcess("p");
    }

    @Test
    void aDeduplicatingStartRouteWhoseEventIdCanExceedTheStringVariableLimitIsRefused() {
        assertThat(MessageHandler.maxEventIdLength(withLongestEventId(100).build()))
                .isEqualTo(100);
        // at the limit: accepted
        MessageHandler.checkEventIdFits(withLongestEventId(100).build(), 100);
        // one over: refused, naming the subscription and both numbers
        InboundSubscription over = withLongestEventId(101).build();
        assertThatThrownBy(() -> MessageHandler.checkEventIdFits(over, 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("subscription '" + over.name() + "'")
                .hasMessageContaining("up to 101 characters, more than the string-variable-limit 100");
        // the same for start-by-message, through the handler the consumer builds
        InboundSubscription byMessage = InboundSubscription.builder("s".repeat(48))
                .eventHub("h")
                .startByMessage("m")
                .build();
        assertThatThrownBy(() -> new MessageHandler(byMessage, null, null, 100, null))
                .hasMessageContaining("more than the string-variable-limit 100");
        // no event id is stored without deduplication, nor by a correlating route
        MessageHandler.checkEventIdFits(
                withLongestEventId(101).deduplicate(false).build(), 100);
        MessageHandler.checkEventIdFits(
                InboundSubscription.builder("s".repeat(100))
                        .eventHub("h")
                        .correlateMessage("m")
                        .correlationKey("k", "$.k")
                        .build(),
                100);
    }

    private static Arguments bound(
            String setting,
            BiFunction<InboundSubscription.Builder, Duration, InboundSubscription.Builder> set,
            Duration value,
            String failure) {
        return Arguments.of(setting, set, value, failure);
    }

    /**
     * CFG-7, the class over every bounded duration of a subscription: the bound passes, one millisecond past it (and a
     * zero or negative value) fails when the subscription is built, with a message naming the setting, the bound and
     * the value. The companions a row needs to be valid on its own (maxRetryBackoff for a long retryBackoff, an
     * ownershipExpiration longer than the load-balancing interval) are set by the row. A new duration belongs here.
     */
    static Stream<Arguments> boundedDurations() {
        BiFunction<InboundSubscription.Builder, Duration, InboundSubscription.Builder> wait =
                InboundSubscription.Builder::maxWaitTime;
        BiFunction<InboundSubscription.Builder, Duration, InboundSubscription.Builder> backoff =
                (b, d) -> b.retryBackoff(d).maxRetryBackoff(InboundSubscription.MAX_RETRY_BACKOFF);
        BiFunction<InboundSubscription.Builder, Duration, InboundSubscription.Builder> maxBackoff =
                InboundSubscription.Builder::maxRetryBackoff;
        BiFunction<InboundSubscription.Builder, Duration, InboundSubscription.Builder> balancing =
                (b, d) -> b.loadBalancingInterval(d).ownershipExpiration(InboundSubscription.MAX_OWNERSHIP_EXPIRATION);
        BiFunction<InboundSubscription.Builder, Duration, InboundSubscription.Builder> expiration =
                (b, d) -> b.ownershipExpiration(d).loadBalancingInterval(Duration.ofMillis(1));
        String waitRange = "maxWaitTime must be positive and at most PT10M, was ";
        String backoffRange = "retryBackoff must be positive and at most PT1H, was ";
        String maxBackoffRange = "maxRetryBackoff must be between retryBackoff (PT1S) and PT1H, was ";
        String balancingRange = "loadBalancingInterval must be positive and at most PT10M, was ";
        String expirationRange = "ownershipExpiration must be positive and at most PT1H, was ";
        Duration tenMinutes = Duration.ofMinutes(10);
        Duration hour = Duration.ofHours(1);
        return Stream.of(
                bound("maxWaitTime", wait, Duration.ofMillis(1), null),
                bound("maxWaitTime", wait, tenMinutes.minusMillis(1), null),
                bound("maxWaitTime", wait, tenMinutes, null),
                bound("maxWaitTime", wait, tenMinutes.plusMillis(1), waitRange + "PT10M0.001S"),
                bound("maxWaitTime", wait, Duration.ZERO, waitRange + "PT0S"),
                bound("maxWaitTime", wait, null, waitRange + "null"),
                bound("retryBackoff", backoff, Duration.ofMillis(1), null),
                bound("retryBackoff", backoff, hour.minusMillis(1), null),
                bound("retryBackoff", backoff, hour, null),
                bound("retryBackoff", backoff, hour.plusMillis(1), backoffRange + "PT1H0.001S"),
                bound("retryBackoff", backoff, Duration.ofMillis(-1), backoffRange + "PT-0.001S"),
                bound("maxRetryBackoff", maxBackoff, Duration.ofSeconds(1), null),
                bound("maxRetryBackoff", maxBackoff, hour.minusMillis(1), null),
                bound("maxRetryBackoff", maxBackoff, hour, null),
                bound("maxRetryBackoff", maxBackoff, hour.plusMillis(1), maxBackoffRange + "PT1H0.001S"),
                bound(
                        "maxRetryBackoff",
                        maxBackoff,
                        Duration.ofSeconds(1).minusMillis(1),
                        maxBackoffRange + "PT0.999S"),
                bound("maxRetryBackoff", maxBackoff, Duration.ofDays(365_000_000L), maxBackoffRange + "PT8760000000H"),
                bound("loadBalancingInterval", balancing, Duration.ofMillis(1), null),
                bound("loadBalancingInterval", balancing, tenMinutes.minusMillis(1), null),
                bound("loadBalancingInterval", balancing, tenMinutes, null),
                bound("loadBalancingInterval", balancing, tenMinutes.plusMillis(1), balancingRange + "PT10M0.001S"),
                bound("loadBalancingInterval", balancing, Duration.ZERO, balancingRange + "PT0S"),
                bound("ownershipExpiration", expiration, Duration.ofMillis(2), null),
                bound("ownershipExpiration", expiration, hour.minusMillis(1), null),
                bound("ownershipExpiration", expiration, hour, null),
                bound("ownershipExpiration", expiration, hour.plusMillis(1), expirationRange + "PT1H0.001S"),
                bound("ownershipExpiration", expiration, Duration.ofSeconds(-1), expirationRange + "PT-1S"));
    }

    @ParameterizedTest(name = "{0} = {2}")
    @MethodSource("boundedDurations")
    void everyDurationOfASubscriptionHasALowerAndAnUpperBound(
            String setting,
            BiFunction<InboundSubscription.Builder, Duration, InboundSubscription.Builder> set,
            Duration value,
            String failure) {
        InboundSubscription.Builder builder = set.apply(start(), value);
        if (failure == null) {
            builder.build();
        } else {
            assertThatThrownBy(builder::build)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Event Hubs subscription 's': " + failure);
        }
    }

    @ParameterizedTest(name = "maxAttempts = {0}")
    @MethodSource("attempts")
    void maxAttemptsIsBoundedOnBothSides(int attempts, boolean valid) {
        if (valid) {
            assertThat(start().maxAttempts(attempts).build().maxAttempts()).isEqualTo(attempts);
        } else {
            assertThatThrownBy(() -> start().maxAttempts(attempts).build())
                    .hasMessage("Event Hubs subscription 's': maxAttempts must be between 1 and 1000, was " + attempts);
        }
    }

    static Stream<Arguments> attempts() {
        return Stream.of(
                Arguments.of(1, true),
                Arguments.of(999, true),
                Arguments.of(InboundSubscription.MAX_MAX_ATTEMPTS, true),
                Arguments.of(1001, false),
                Arguments.of(0, false),
                Arguments.of(Integer.MAX_VALUE, false));
    }

    /** The retry loop's own computation (EventHubsProcessConsumer#nextBackoff, whose result goes to pause()). */
    @Test
    void theRetryDelayDoublesUpToTheCapAndTheLongestAllowedOneDoesNotOverflow() {
        Duration max = InboundSubscription.MAX_RETRY_BACKOFF;
        InboundSubscription s = start().retryBackoff(max).maxRetryBackoff(max).build();
        // 1 h doubled is 2 h, capped to the 1 h maximum; the millisecond value for pause() is exact
        Duration next = EventHubsProcessConsumer.nextBackoff(s.retryBackoff(), s.maxRetryBackoff());
        assertThat(next).isEqualTo(Duration.ofHours(1));
        assertThat(next.toMillis()).isEqualTo(3_600_000L);
        // below the cap it doubles, at the cap it stays
        assertThat(EventHubsProcessConsumer.nextBackoff(Duration.ofSeconds(1), Duration.ofSeconds(5)))
                .isEqualTo(Duration.ofSeconds(2));
        assertThat(EventHubsProcessConsumer.nextBackoff(Duration.ofSeconds(3), Duration.ofSeconds(5)))
                .isEqualTo(Duration.ofSeconds(5));
        assertThat(EventHubsProcessConsumer.nextBackoff(Duration.ofSeconds(5), Duration.ofSeconds(5)))
                .isEqualTo(Duration.ofSeconds(5));
    }

    /** The owner renews once per load-balancing interval: an ownership must outlive two of them, SDK defaults included. */
    @Test
    void theOwnershipMustOutliveTwoLoadBalancingIntervals() {
        // the SDK defaults (30 s, 2 min) pass
        start().build();
        // exactly twice passes, a millisecond less does not
        start().ownershipExpiration(Duration.ofSeconds(60)).build();
        assertThatThrownBy(
                        () -> start().ownershipExpiration(Duration.ofSeconds(60).minusMillis(1))
                                .build())
                .hasMessageContaining(
                        "ownershipExpiration (PT59.999S) must be at least twice loadBalancingInterval (PT30S");
        assertThatThrownBy(() ->
                        start().ownershipExpiration(Duration.ofSeconds(31)).build())
                .hasMessageContaining("ownershipExpiration (PT31S) must be at least twice");
        // an unset expiration is the SDK's 2 min: an interval of 1 min passes, one over it does not
        start().loadBalancingInterval(Duration.ofMinutes(1)).build();
        assertThatThrownBy(() -> start().loadBalancingInterval(
                                Duration.ofMinutes(1).plusMillis(1))
                        .build())
                .hasMessageContaining("ownershipExpiration (PT2M) must be at least twice loadBalancingInterval (PT1M");
        assertThatThrownBy(() -> start().loadBalancingInterval(Duration.ofMinutes(5))
                        .ownershipExpiration(Duration.ofMinutes(9))
                        .build())
                .hasMessageContaining("ownershipExpiration (PT9M) must be at least twice loadBalancingInterval (PT5M");
    }
}
