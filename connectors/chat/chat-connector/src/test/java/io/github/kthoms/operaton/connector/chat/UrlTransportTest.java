/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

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
 * SEC-3: the webhook-url and base-url accepts only http and https; plain http only to a loopback host unless
 * {@code allow-insecure-http} is set, which logs a warning.
 */
class UrlTransportTest {

    private static ChatChannelConfig config(String url, boolean allowInsecure) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("slack-webhook");
        config.setWebhookUrl(url);
        config.setAllowInsecureHttp(allowInsecure);
        return config;
    }

    private static ChatChannelConfig apiConfig(String url, boolean allowInsecure) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("mattermost-api");
        config.setToken("t");
        config.setBaseUrl(url);
        config.setAllowInsecureHttp(allowInsecure);
        return config;
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://llm.example.org", "https://10.1.2.3:9000"})
    void httpsIsAcceptedForAnyHost(String url) {
        assertThatCode(() -> config(url, false).validate("x")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://localhost:11434/v1",
                "http://LOCALHOST:11434",
                "http://127.0.0.1:11434",
                "http://127.1.2.3:11434",
                "http://[::1]:11434"
            })
    void plainHttpIsAcceptedForLoopbackHosts(String url) {
        assertThatCode(() -> config(url, false).validate("x")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://example.org",
                "http://10.1.2.3:11434",
                "http://127.0.0.1.example.org",
                "http://localhost.example.org",
                "http://[2001:db8::1]:11434",
                "http://stack.localhost:11434",
                "http://localhost@evil.example",
                "http://localhost:11434@evil.example",
                "http://[::ffff:8.8.8.8]:11434"
            })
    void plainHttpToAnotherHostIsRefusedWithoutTheOptIn(String url) {
        assertThatThrownBy(() -> config(url, false).validate("x"))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("'x': ")
                .hasMessageContaining("plain http")
                .hasMessageContaining("allow-insecure-http");
    }

    @Test
    void anInvalidIpLiteralIsNotLoopbackAndIsRefused() {
        assertThatThrownBy(() -> config("http://127.999.1.1:11434", false).validate("x"))
                .isInstanceOf(ChatException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"ftp://example.org/x", "file://localhost/tmp/x", "ws://localhost:11434", "gopher://localhost"})
    void otherSchemesAreRefusedEvenWithTheOptIn(String url) {
        assertThatThrownBy(() -> config(url, true).validate("x"))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("http");
        assertThatThrownBy(() -> config(url, false).validate("x"))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("http");
    }

    @Test
    void theOptInAllowsPlainHttpToAnotherHostAndLogsAWarning() {
        Logger logger = (Logger) LoggerFactory.getLogger(ChatChannelConfig.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThatCode(() -> config("http://10.1.2.3:11434", true).validate("x"))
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
        Logger logger = (Logger) LoggerFactory.getLogger(ChatChannelConfig.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            config("http://localhost:11434", true).validate("x");
            config("https://example.org", true).validate("x");
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).isEmpty();
    }

    @Test
    void theOptInIsOffByDefaultAndCopied() {
        assertThat(new ChatChannelConfig().isAllowInsecureHttp()).isFalse();
        assertThat(config("http://localhost", true).copy().isAllowInsecureHttp())
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://chat.example.org", "ftp://chat.example.org"})
    void theBaseUrlOfAnApiProviderFollowsTheSameRule(String url) {
        assertThatThrownBy(() -> apiConfig(url, false).validate("x")).isInstanceOf(ChatException.class);
        assertThatCode(() -> apiConfig("https://chat.example.org", false).validate("x"))
                .doesNotThrowAnyException();
        assertThatCode(() -> apiConfig("http://localhost:8065", false).validate("x"))
                .doesNotThrowAnyException();
        if (url.startsWith("http:")) {
            assertThatCode(() -> apiConfig(url, true).validate("x")).doesNotThrowAnyException();
        } else {
            assertThatThrownBy(() -> apiConfig(url, true).validate("x")).isInstanceOf(ChatException.class);
        }
    }
}
