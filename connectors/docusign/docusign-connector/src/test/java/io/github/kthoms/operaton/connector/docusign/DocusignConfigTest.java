/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The bounds of the settings (CFG-7, CFG-10, CFG-11) are checked when the configuration is validated. */
class DocusignConfigTest {

    private WireMockServer server;

    @BeforeEach
    void start() {
        server = TestSupport.startServer();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    @Test
    void theDefaultsAreValidAndMaxCallDurationStaysBelowTheDefaultJobLockTime() {
        DocusignConfig config = TestSupport.config(server);
        config.setMaxCallDuration(new DocusignConfig().getMaxCallDuration());
        config.setRequestTimeout(new DocusignConfig().getRequestTimeout());

        assertThat(config.validate()).isSameAs(config);
        assertThat(config.getMaxCallDuration()).isLessThan(Duration.ofMinutes(5));
        assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void maxCallDurationBelowRequestTimeoutRefusesTheStartup() {
        DocusignConfig config = TestSupport.config(server);
        config.setRequestTimeout(Duration.ofSeconds(30));
        config.setMaxCallDuration(Duration.ofSeconds(29));

        assertThatThrownBy(config::validate).hasMessageContaining("max-call-duration must be at least request-timeout");
        config.setMaxCallDuration(Duration.ofSeconds(30));
        assertThat(config.validate()).isSameAs(config);
    }

    @Test
    void maxCallDurationOverOneHourIsRefused() {
        DocusignConfig config = TestSupport.config(server);
        config.setMaxCallDuration(Duration.ofHours(1).plusSeconds(1));

        assertThatThrownBy(config::validate).hasMessageContaining("max-call-duration must be at most PT1H");
    }

    @Test
    void theStatusVariableMustNotBeTheOneTheDelegatesWrite() {
        DocusignConfig config = TestSupport.config(server);
        config.setStatusVariable("docusignStatus");
        assertThatThrownBy(config::validate)
                .hasMessageContaining("connect.status-variable must not be 'docusignStatus'");
        config.setStatusVariable("docusignEnvelopeStatus");
        assertThat(config.validate()).isSameAs(config);
    }

    @Test
    void maxRetryWaitMustBePositive() {
        DocusignConfig config = TestSupport.config(server);
        config.setMaxRetryWait(Duration.ZERO);
        assertThatThrownBy(config::validate).hasMessageContaining("max-retry-wait must be a positive duration");
        config.setMaxRetryWait(null);
        assertThatThrownBy(config::validate).hasMessageContaining("max-retry-wait");
    }

    @Test
    void connectMaxBodyBytesIsBoundedBetweenOneAndSixteenMiB() {
        int sixteenMiB = 16 * 1024 * 1024;
        DocusignConfig config = TestSupport.config(server);

        config.setConnectMaxBodyBytes(sixteenMiB);
        assertThat(config.validate()).isSameAs(config);
        config.setConnectMaxBodyBytes(1);
        assertThat(config.validate()).isSameAs(config);

        config.setConnectMaxBodyBytes(sixteenMiB + 1);
        assertThatThrownBy(config::validate).hasMessageContaining("connect.max-body-bytes must be 1 to " + sixteenMiB);
        config.setConnectMaxBodyBytes(0);
        assertThatThrownBy(config::validate).hasMessageContaining("connect.max-body-bytes must be 1 to " + sixteenMiB);
        config.setConnectMaxBodyBytes(Integer.MAX_VALUE);
        assertThatThrownBy(config::validate).hasMessageContaining("connect.max-body-bytes");
    }

    @Test
    void aToleranceOfZeroNeedsTheExplicitAllowReplayOptIn() {
        DocusignConfig config = TestSupport.config(server);
        config.setConnectTolerance(Duration.ZERO);
        assertThatThrownBy(config::validate)
                .hasMessageContaining("connect.tolerance PT0S turns the replay check off")
                .hasMessageContaining("set connect.allow-replay=true");

        config.setConnectAllowReplay(true);
        assertThat(config.validate()).isSameAs(config);

        // the opt-in with a window is contradictory: refused, never silently ignored
        config.setConnectTolerance(Duration.ofHours(1));
        assertThatThrownBy(config::validate)
                .hasMessageContaining("connect.allow-replay=true needs connect.tolerance=PT0S");
    }

    @Test
    void theDocumentCapIsBoundedBy100MiBExactToTheByte() {
        DocusignConfig config = TestSupport.config(server);
        long max = 100L * 1024 * 1024;
        assertThat(DocusignConfig.MAX_MAX_DOCUMENT_BYTES).isEqualTo(max);
        config.setMaxDocumentBytes(max);
        assertThat(config.validate()).isSameAs(config);
        config.setMaxDocumentBytes(max + 1);
        assertThatThrownBy(config::validate).hasMessageContaining("max-document-bytes must be 1 to " + max);
        config.setMaxDocumentBytes(1);
        assertThat(config.validate()).isSameAs(config);
        config.setMaxDocumentBytes(0);
        assertThatThrownBy(config::validate).hasMessageContaining("max-document-bytes must be 1 to " + max);
    }

    @Test
    void theToleranceIsBoundedByThreeDays() {
        DocusignConfig config = TestSupport.config(server);
        config.setConnectTolerance(DocusignConfig.MAX_CONNECT_TOLERANCE);
        assertThat(config.validate()).isSameAs(config);
        config.setConnectTolerance(DocusignConfig.MAX_CONNECT_TOLERANCE.plusSeconds(1));
        assertThatThrownBy(config::validate).hasMessageContaining("connect.tolerance must be at most PT72H");
        config.setConnectTolerance(Duration.ofSeconds(-1));
        assertThatThrownBy(config::validate).hasMessageContaining("connect.tolerance must be a positive duration");
        config.setConnectTolerance(null);
        assertThatThrownBy(config::validate).hasMessageContaining("connect.tolerance must be a positive duration");
    }

    @Test
    void theStringVariableLimitIsTwoThousandByDefaultAndOneToFourThousand() {
        assertThat(new DocusignConfig().getStringVariableLimit()).isEqualTo(2000);
        DocusignConfig config = TestSupport.config(server);
        for (int legal : new int[] {1, 2000, 4000}) {
            config.setStringVariableLimit(legal);
            assertThat(config.validate()).isSameAs(config);
        }
        for (int illegal : new int[] {0, -1, 4001}) {
            config.setStringVariableLimit(illegal);
            assertThatThrownBy(config::validate)
                    .hasMessageContaining("string-variable-limit must be between 1 and 4000")
                    .hasMessageContaining("was " + illegal);
        }
    }
}
