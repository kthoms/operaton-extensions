/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.incidentnotifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/**
 * SEC-3: the endpoint accepts only http and https; plain http only to a loopback host unless
 * {@code allow-insecure-http} is set, which logs a warning.
 */
class EndpointTransportTest {

    private static void validated(String url, boolean allowInsecure) {
        IncidentNotifierPlugin plugin = new IncidentNotifierPlugin();
        plugin.setWebhookUrl(url);
        plugin.setAllowInsecureHttp(allowInsecure);
        plugin.preInit(new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration());
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://svc.example.org", "https://10.1.2.3:9000"})
    void httpsIsAcceptedForAnyHost(String url) {
        assertThatCode(() -> validated(url, false)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://localhost:8089",
                "http://LOCALHOST:8089",
                "http://127.0.0.1:8089",
                "http://127.1.2.3:8089",
                "http://[::1]:8089"
            })
    void plainHttpIsAcceptedForLoopbackHosts(String url) {
        assertThatCode(() -> validated(url, false)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://example.org",
                "http://10.1.2.3:8089",
                "http://127.0.0.1.example.org",
                "http://localhost.example.org",
                "http://stack.localhost:8089",
                "http://[2001:db8::1]:8089",
                "http://localhost@evil.example",
                "http://localhost:8089@evil.example"
            })
    void plainHttpToAnotherHostIsRefusedWithoutTheOptIn(String url) {
        assertThatThrownBy(() -> validated(url, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("plain http")
                .hasMessageContaining("allow-insecure-http");
    }

    @Test
    void anInvalidIpLiteralIsNotLoopbackAndIsRefused() {
        assertThatThrownBy(() -> validated("http://127.999.1.1:8089", false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"ftp://example.org/x", "file://localhost/tmp/x", "ws://localhost:8089", "gopher://localhost"})
    void otherSchemesAreRefusedEvenWithTheOptIn(String url) {
        assertThatThrownBy(() -> validated(url, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("webhookUrl");
        assertThatThrownBy(() -> validated(url, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("webhookUrl");
    }

    @Test
    void theOptInAllowsPlainHttpToAnotherHostAndLogsAWarning() {
        Logger logger = (Logger) LoggerFactory.getLogger(IncidentNotifierPlugin.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThatCode(() -> validated("http://10.1.2.3:8089", true)).doesNotThrowAnyException();
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("10.1.2.3").contains("clear text");
        });
    }

    @Test
    void loopbackAndHttpsWithTheOptInLogNothing() {
        Logger logger = (Logger) LoggerFactory.getLogger(IncidentNotifierPlugin.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            validated("http://localhost:8089", true);
            validated("https://example.org", true);
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).isEmpty();
    }
}
