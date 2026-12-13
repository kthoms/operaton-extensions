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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 10})
    void maxRetriesAtOrInsideTheBoundsIsAccepted(int value) {
        PagerDutyConfig config = valid();
        config.setMaxRetries(value);
        assertThatCode(() -> new PagerDutyRegistry(config)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 11})
    void maxRetriesOutsideTheBoundsIsRejected(int value) {
        PagerDutyConfig config = valid();
        config.setMaxRetries(value);
        assertThatThrownBy(() -> new PagerDutyRegistry(config))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("max-retries must be between 0 and 10, was " + value);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2000, 4000})
    void stringVariableLimitInsideTheBoundsIsAccepted(int value) {
        PagerDutyConfig config = valid();
        config.setStringVariableLimit(value);
        assertThat(new PagerDutyRegistry(config).stringVariableLimit()).isEqualTo(value);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 4001})
    void stringVariableLimitOutsideTheBoundsIsRejected(int value) {
        PagerDutyConfig config = valid();
        config.setStringVariableLimit(value);
        assertThatThrownBy(() -> new PagerDutyRegistry(config))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000")
                .hasMessageContaining(", was " + value);
    }

    @Test
    void theDefaultsOfTheNewSettingsMatchTheContract() {
        PagerDutyConfig config = valid();
        assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(60));
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(240));
        assertThat(config.getStringVariableLimit()).isEqualTo(2000);
    }

    @Test
    void zeroAndNegativeMaxRetryWaitAreRejected() {
        for (Duration value : new Duration[] {Duration.ZERO, Duration.ofSeconds(-1), null}) {
            PagerDutyConfig config = valid();
            config.setMaxRetryWait(value);
            assertThatThrownBy(() -> new PagerDutyRegistry(config))
                    .isInstanceOf(PagerDutyException.class)
                    .hasMessageContaining("max-retry-wait must be a positive duration");
        }
    }

    @Test
    void zeroAndNegativeMaxCallDurationAreRejected() {
        for (Duration value : new Duration[] {Duration.ZERO, Duration.ofSeconds(-1), null}) {
            PagerDutyConfig config = valid();
            config.setMaxCallDuration(value);
            assertThatThrownBy(() -> new PagerDutyRegistry(config))
                    .isInstanceOf(PagerDutyException.class)
                    .hasMessageContaining("max-call-duration must be a positive duration");
        }
    }

    @Test
    void maxCallDurationEqualToTheRequestTimeoutIsAcceptedAndBelowItIsRejected() {
        PagerDutyConfig config = valid();
        config.setRequestTimeout(Duration.ofSeconds(20));
        config.setMaxCallDuration(Duration.ofSeconds(20));
        assertThatCode(() -> new PagerDutyRegistry(config)).doesNotThrowAnyException();

        config.setMaxCallDuration(Duration.ofSeconds(19));
        assertThatThrownBy(() -> new PagerDutyRegistry(config))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("max-call-duration must be at least request-timeout");
    }

    @Test
    void theNewSettingsSurviveTheCopyAndShowInToString() {
        PagerDutyConfig config = valid();
        config.setMaxRetryWait(Duration.ofSeconds(7));
        config.setMaxCallDuration(Duration.ofSeconds(33));
        config.setStringVariableLimit(1234);

        PagerDutyConfig copy = config.copy();

        assertThat(copy.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(7));
        assertThat(copy.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(33));
        assertThat(copy.getStringVariableLimit()).isEqualTo(1234);
        assertThat(copy.toString())
                .contains("maxRetryWait=PT7S", "maxCallDuration=PT33S", "stringVariableLimit=1234")
                .doesNotContain("abc123def456ghi789jkl012mno345pq");
    }
}
