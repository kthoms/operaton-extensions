/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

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
 * SEC-3: the emulator channel is plain text, so a non-loopback {@code emulator-host} is refused unless
 * {@code allow-insecure-http} is set, which logs a warning.
 */
class EmulatorTransportTest {

    private static GcpConnectionConfig config(String emulatorHost, boolean allowInsecure) {
        GcpConnectionConfig config = new GcpConnectionConfig();
        config.setEmulatorHost(emulatorHost);
        config.setAllowInsecureHttp(allowInsecure);
        return config;
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost:8085", "LOCALHOST:8085", "127.0.0.1:8085", "127.1.2.3:8085", "[::1]:8085"})
    void loopbackHostsAreAccepted(String host) {
        assertThatCode(() -> config(host, false).validate("x")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "pubsub:8085",
                "10.1.2.3:8085",
                "127.0.0.1.example.org:8085",
                "localhost.example.org:8085",
                "stack.localhost:8085",
                "127.999.1.1:8085",
                "[2001:db8::1]:8085"
            })
    void anotherHostIsRefusedWithoutTheOptIn(String host) {
        assertThatThrownBy(() -> config(host, false).validate("x"))
                .isInstanceOf(GcpPubSubException.class)
                .hasMessageContaining("'x': ")
                .hasMessageContaining("plain text")
                .hasMessageContaining("allow-insecure-http");
    }

    @Test
    void theOptInAllowsAnotherHostAndLogsAWarning() {
        Logger logger = (Logger) LoggerFactory.getLogger(GcpConnectionConfig.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThatCode(() -> config("pubsub:8085", true).validate("x")).doesNotThrowAnyException();
            config("localhost:8085", true).validate("x");
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("pubsub").contains("clear text");
        });
    }

    @Test
    void theOptInIsOffByDefaultAndCopied() {
        assertThat(new GcpConnectionConfig().isAllowInsecureHttp()).isFalse();
        assertThat(config("localhost:1", true).copy().isAllowInsecureHttp()).isTrue();
    }
}
