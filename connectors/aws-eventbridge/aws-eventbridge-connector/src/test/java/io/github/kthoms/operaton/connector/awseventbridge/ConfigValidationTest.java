/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** An invalid setting stops the engine at startup and the message names the setting (ERR-5, CFG-7), never a value. */
class ConfigValidationTest {

    private static void refused(Consumer<AwsEventbridgeConfig> change, String message) {
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        change.accept(config);
        assertThatThrownBy(() -> new AwsEventbridgeRegistry(config))
                .isInstanceOf(AwsEventbridgeException.class)
                .hasMessageContaining(message);
    }

    @Test
    void theDefaultsAreValid() {
        assertThatCode(() -> new AwsEventbridgeRegistry(new AwsEventbridgeConfig()).close())
                .doesNotThrowAnyException();
    }

    @Test
    void everyNumericSettingHasBoundsThatAreEnforcedOnBothSides() {
        refused(c -> c.setMaxConnections(0), "max-connections must be between 1 and 10000");
        refused(c -> c.setMaxConnections(10_001), "max-connections must be between 1 and 10000");
        refused(c -> c.setMaxEntries(0), "max-entries must be between 1 and 10");
        refused(c -> c.setMaxRequestBytes(0), "max-request-bytes must be between 1 and 262144");
        refused(c -> c.setMaxRequestBytes(262_145), "max-request-bytes must be between 1 and 262144");
        refused(c -> c.setMaxResources(-1), "max-resources must be between 0 and 100");
        refused(c -> c.setMaxResources(101), "max-resources must be between 0 and 100");
        refused(c -> c.setMaxDetailDepth(0), "max-detail-depth must be between 1 and 1000");
        refused(c -> c.setMaxDetailDepth(1001), "max-detail-depth must be between 1 and 1000");
        refused(c -> c.setMaxScheduleInputBytes(0), "max-schedule-input-bytes must be between 1 and 262144");
        refused(c -> c.setMaxResponseBytes(0), "max-response-bytes must be between 1 and 16777216");
        refused(c -> c.setMaxResponseBytes(16_777_217), "max-response-bytes must be between 1 and 16777216");
        refused(c -> c.setMaxEntryAttempts(0), "max-entry-attempts must be between 1 and 10");
        refused(c -> c.setMaxEntryAttempts(11), "max-entry-attempts must be between 1 and 10");
        refused(c -> c.setAfterCommitThreads(0), "after-commit-threads must be between 1 and 256");
        refused(c -> c.setAfterCommitThreads(257), "after-commit-threads must be between 1 and 256");
        refused(c -> c.setAfterCommitQueueCapacity(0), "after-commit-queue-capacity must be between 1 and 1000000");
        refused(c -> c.setStringVariableLimit(0), "string-variable-limit must be between 1 and 4000");
        refused(c -> c.setStringVariableLimit(4001), "string-variable-limit must be between 1 and 4000");
    }

    @Test
    void theBoundariesThemselvesAreAccepted() {
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        config.setMaxEntries(1);
        config.setMaxRequestBytes(1);
        config.setMaxResources(0);
        config.setMaxDetailDepth(1000);
        config.setMaxEntryAttempts(10);
        config.setAfterCommitThreads(256);
        config.setStringVariableLimit(4000);

        assertThatCode(() -> new AwsEventbridgeRegistry(config).close()).doesNotThrowAnyException();
    }

    @Test
    void durationsMustBePositiveAndOrdered() {
        refused(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout must be a positive duration");
        refused(c -> c.setRequestTimeout(Duration.ofSeconds(-1)), "request-timeout must be a positive duration");
        refused(c -> c.setEntryRetryBackoff(Duration.ZERO), "entry-retry-backoff must be a positive duration");
        refused(c -> c.setEntryRetryBackoff(Duration.ofSeconds(31)), "entry-retry-backoff must be at most 30 seconds");
        refused(c -> c.setApiCallTimeout(Duration.ofSeconds(5)), "api-call-timeout must be at least request-timeout");
        refused(
                c -> c.setMaxCallDuration(Duration.ofSeconds(29)),
                "max-call-duration must be at least api-call-timeout");
        refused(
                c -> c.setAfterCommitShutdownTimeout(Duration.ofMinutes(6)),
                "after-commit-shutdown-timeout must be positive and at most 5 minutes");
    }

    @Test
    void credentialsMustBeCompleteAndFromOneSource() {
        refused(c -> c.setAccessKey("a"), "access-key and secret-key must be set together");
        refused(c -> c.setSessionToken("t"), "session-token requires access-key and secret-key");
        refused(
                c -> {
                    c.setAccessKey("a");
                    c.setSecretKey("b");
                    c.setProfile("p");
                },
                "mutually exclusive");
    }

    @Test
    void theEndpointIsCheckedAndNeverQuotedBecauseItMayCarryCredentials() {
        refused(c -> c.setEndpoint("not a url with secret-pw"), "endpoint is not a valid URL");
        refused(c -> c.setEndpoint("https://user:secret-pw@example.org"), "endpoint must not contain credentials");
        refused(c -> c.setEndpoint("ftp://example.org"), "endpoint must use http or https");
        refused(c -> c.setEndpoint("http://example.org"), "allow-insecure-http");
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        config.setEndpoint("https://user:secret-pw@example.org");
        assertThatThrownBy(() -> new AwsEventbridgeRegistry(config)).hasMessageNotContaining("secret-pw");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://localhost:4566",
                "http://127.0.0.1:4566",
                "http://[::1]:4566",
                "https://events.example.org"
            })
    void loopbackAndHttpsEndpointsAreAccepted(String endpoint) {
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        config.setEndpoint(endpoint);
        assertThatCode(() -> new AwsEventbridgeRegistry(config).close()).doesNotThrowAnyException();
    }

    @Test
    void plainHttpToAnotherHostNeedsTheNamedOptIn() {
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        config.setEndpoint("http://10.1.2.3:4566");
        config.setAllowInsecureHttp(true);
        try (LogCapture log = new LogCapture()) {
            assertThatCode(() -> new AwsEventbridgeRegistry(config).close()).doesNotThrowAnyException();
            assertThat(log.text()).contains("WARN").contains("clear text");
        }
    }

    @Test
    void theBusAndTheFailureModeAreChecked() {
        refused(c -> c.setDefaultEventBus("bad bus name"), "default-event-bus must be an event bus name or ARN");
        refused(c -> c.setDeliveryFailureMode("EXPLODE"), "delivery-failure-mode must be LOG or THROW");
    }

    @Test
    void theToStringHoldsNoSecret() {
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        config.setAccessKey("AKIA-secret-access");
        config.setSecretKey("secret-key-value");
        config.setSessionToken("secret-session");

        assertThat(config.toString()).doesNotContain("secret").doesNotContain("AKIA");
    }

    @Test
    void aChangeOfTheBeanAfterValidationCannotBypassIt() {
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(config)) {
            config.setMaxEntries(99);

            assertThat(registry.config().getMaxEntries()).isEqualTo(10);
        }
    }
}
