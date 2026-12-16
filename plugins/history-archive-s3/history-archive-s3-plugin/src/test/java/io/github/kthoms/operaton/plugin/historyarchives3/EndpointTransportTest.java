/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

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

    private static void validated(String endpoint, boolean allowInsecure) {
        HistoryArchiveS3Plugin plugin = new HistoryArchiveS3Plugin();
        plugin.setBucket("b");
        plugin.setEndpoint(endpoint);
        plugin.setAllowInsecureHttp(allowInsecure);
        plugin.validate();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://svc.example.org", "https://10.1.2.3:9000"})
    void httpsIsAcceptedForAnyHost(String url) {
        assertThatCode(() -> validated(url, false)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://localhost:4566",
                "http://LOCALHOST:4566",
                "http://127.0.0.1:4566",
                "http://127.1.2.3:4566",
                "http://[::1]:4566"
            })
    void plainHttpIsAcceptedForLoopbackHosts(String url) {
        assertThatCode(() -> validated(url, false)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://example.org",
                "http://10.1.2.3:4566",
                "http://127.0.0.1.example.org",
                "http://localhost.example.org",
                "http://stack.localhost:4566",
                "http://[2001:db8::1]:4566",
                "http://localhost@evil.example",
                "http://localhost:4566@evil.example"
            })
    void plainHttpToAnotherHostIsRefusedWithoutTheOptIn(String url) {
        assertThatThrownBy(() -> validated(url, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("plain http")
                .hasMessageContaining("allow-insecure-http");
    }

    @Test
    void anInvalidIpLiteralIsNotLoopbackAndIsRefused() {
        assertThatThrownBy(() -> validated("http://127.999.1.1:4566", false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"ftp://example.org/x", "file://localhost/tmp/x", "ws://localhost:4566", "gopher://localhost"})
    void otherSchemesAreRefusedEvenWithTheOptIn(String url) {
        assertThatThrownBy(() -> validated(url, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("http");
        assertThatThrownBy(() -> validated(url, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("http");
    }

    @Test
    void theOptInAllowsPlainHttpToAnotherHostAndLogsAWarning() {
        Logger logger = (Logger) LoggerFactory.getLogger(HistoryArchiveS3Plugin.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThatCode(() -> validated("http://10.1.2.3:4566", true)).doesNotThrowAnyException();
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
        Logger logger = (Logger) LoggerFactory.getLogger(HistoryArchiveS3Plugin.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            validated("http://localhost:4566", true);
            validated("https://example.org", true);
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).isEmpty();
    }
}
