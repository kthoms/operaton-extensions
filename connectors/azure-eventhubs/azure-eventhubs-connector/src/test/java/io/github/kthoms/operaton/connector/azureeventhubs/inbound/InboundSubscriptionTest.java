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
}
