/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.s3;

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
 * SEC-3: the endpoint override accepts only http and https; plain http only to a loopback host unless
 * {@code allow-insecure-http} is set, which logs a warning.
 */
class EndpointTransportTest {

    private static S3StoreConfig config(String endpoint, boolean allowInsecure) {
        S3StoreConfig config = new S3StoreConfig();
        config.setBucket("b");
        config.setRegion("eu-central-1");
        config.setEndpoint(endpoint);
        config.setAllowInsecureHttp(allowInsecure);
        return config;
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://s3.example.org", "https://10.1.2.3:9000", "HTTPS://example.org"})
    void httpsIsAcceptedForAnyHost(String endpoint) {
        assertThatCode(() -> config(endpoint, false).validate("x")).doesNotThrowAnyException();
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
    void plainHttpIsAcceptedForLoopbackHosts(String endpoint) {
        assertThatCode(() -> config(endpoint, false).validate("x")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://example.org",
                "http://10.1.2.3:4566",
                "http://127.0.0.1.example.org",
                "http://localhost.example.org",
                "http://[2001:db8::1]:4566",
                "http://stack.localhost:4566",
                "http://localhost@evil.example",
                "http://localhost:4566@evil.example",
                "http://[::ffff:8.8.8.8]:4566"
            })
    void plainHttpToAnotherHostIsRefusedWithoutTheOptIn(String endpoint) {
        assertThatThrownBy(() -> config(endpoint, false).validate("x"))
                .isInstanceOf(S3ConnectorException.class)
                .hasMessageContaining("S3 store 'x': ")
                .hasMessageContaining("plain http")
                .hasMessageContaining("allow-insecure-http");
    }

    @Test
    void anInvalidIpLiteralIsNotLoopbackAndIsRefused() {
        assertThatThrownBy(() -> config("http://127.999.1.1:4566", false).validate("x"))
                .isInstanceOf(S3ConnectorException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"ftp://example.org/x", "file://localhost/tmp/x", "ws://localhost:4566", "gopher://localhost"})
    void otherSchemesAreRefusedEvenWithTheOptIn(String endpoint) {
        assertThatThrownBy(() -> config(endpoint, true).validate("x"))
                .isInstanceOf(S3ConnectorException.class)
                .hasMessageContaining("http or https");
        assertThatThrownBy(() -> config(endpoint, false).validate("x"))
                .isInstanceOf(S3ConnectorException.class)
                .hasMessageContaining("http or https");
    }

    @Test
    void theOptInAllowsPlainHttpToAnotherHostAndLogsAWarning() {
        Logger logger = (Logger) LoggerFactory.getLogger(S3StoreConfig.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThatCode(() -> config("http://10.1.2.3:4566", true).validate("x"))
                    .doesNotThrowAnyException();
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
        Logger logger = (Logger) LoggerFactory.getLogger(S3StoreConfig.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            config("http://localhost:4566", true).validate("x");
            config("https://example.org", true).validate("x");
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).isEmpty();
    }

    @Test
    void theOptInIsOffByDefaultAndCopied() {
        assertThat(new S3StoreConfig().isAllowInsecureHttp()).isFalse();
        assertThat(config("http://localhost", true).copy().isAllowInsecureHttp())
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://example.org", "ftp://example.org"})
    void thePublicEndpointFollowsTheSameRule(String publicEndpoint) {
        S3StoreConfig config = config("https://s3.example.org", false);
        config.setPublicEndpoint(publicEndpoint);
        assertThatThrownBy(() -> config.validate("x"))
                .isInstanceOf(S3ConnectorException.class)
                .hasMessageContaining("public-endpoint");
        config.setAllowInsecureHttp(true);
        if (publicEndpoint.startsWith("http:")) {
            assertThatCode(() -> config.validate("x")).doesNotThrowAnyException();
        } else {
            assertThatThrownBy(() -> config.validate("x")).hasMessageContaining("http or https");
        }
    }
}
