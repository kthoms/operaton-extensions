/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class PagerDutyConfigTest {

    private static PagerDutyConfig valid() {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey("abc123def456ghi789jkl012mno345pq");
        return config;
    }

    @Test
    void defaultsAreValid() {
        assertThatCode(() -> new PagerDutyRegistry(valid())).doesNotThrowAnyException();
        assertThat(valid().getBaseUrl()).isEqualTo("https://events.pagerduty.com");
    }

    @Test
    void routingKeyIsRequired() {
        assertThatThrownBy(() -> new PagerDutyRegistry(new PagerDutyConfig()))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("routing-key is required");
    }

    @Test
    void routingKeyWithSpacesIsRejected() {
        PagerDutyConfig config = valid();
        config.setRoutingKey("key with spaces");
        assertThatThrownBy(() -> new PagerDutyRegistry(config))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("routing-key");
    }

    @Test
    void plainHttpIsRejectedForARemoteHost() {
        PagerDutyConfig config = valid();
        config.setBaseUrl("http://events.example.com");
        assertThatThrownBy(() -> new PagerDutyRegistry(config))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("base-url");
    }

    @Test
    void loopbackHttpIsAccepted() {
        PagerDutyConfig config = valid();
        config.setBaseUrl("http://localhost:8089");
        assertThatCode(() -> new PagerDutyRegistry(config)).doesNotThrowAnyException();
    }

    @Test
    void negativeMaxRetriesIsRejected() {
        PagerDutyConfig config = valid();
        config.setMaxRetries(-1);
        assertThatThrownBy(() -> new PagerDutyRegistry(config))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("max-retries");
    }

    @Test
    void zeroTimeoutIsRejected() {
        PagerDutyConfig config = valid();
        config.setRequestTimeout(Duration.ZERO);
        assertThatThrownBy(() -> new PagerDutyRegistry(config))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("request-timeout");
    }

    @Test
    void toStringHidesTheRoutingKey() {
        assertThat(valid().toString()).doesNotContain("abc123def456ghi789jkl012mno345pq");
    }
}
