/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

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
}
