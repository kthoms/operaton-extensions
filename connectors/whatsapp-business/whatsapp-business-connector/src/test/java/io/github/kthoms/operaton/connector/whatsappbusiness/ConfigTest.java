/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Startup validation of every setting (ERR-5, CFG-7), at the boundaries. */
class ConfigTest {

    private static WhatsappBusinessConfig valid() {
        WhatsappBusinessConfig c = new WhatsappBusinessConfig();
        c.setAccessToken("t");
        c.setPhoneNumberId("123");
        return c;
    }

    private static void rejects(Consumer<WhatsappBusinessConfig> change, String setting) {
        WhatsappBusinessConfig c = valid();
        change.accept(c);
        assertThatThrownBy(c::validate)
                .isInstanceOf(WhatsappBusinessException.class)
                .hasMessageContaining("setting '" + setting + "'");
    }

    private static void accepts(Consumer<WhatsappBusinessConfig> change) {
        WhatsappBusinessConfig c = valid();
        change.accept(c);
        assertThatCode(c::validate).doesNotThrowAnyException();
    }

    @Test
    void defaultsAreValidWithTheTwoRequiredSettings() {
        accepts(c -> {});
        rejects(c -> c.setAccessToken(null), "access-token");
        rejects(c -> c.setAccessToken(" "), "access-token");
        rejects(c -> c.setPhoneNumberId(null), "phone-number-id");
        rejects(c -> c.setPhoneNumberId("12a"), "phone-number-id");
        rejects(c -> c.setBusinessAccountId("abc"), "business-account-id");
        accepts(c -> c.setBusinessAccountId("102290129340398"));
    }

    /** SEC R1: a secret with surrounding whitespace or a control character is refused, naming the setting only. */
    @Test
    void secretsWithWhitespaceOrControlCharactersAreRefused() {
        String leaked = "s3cr3t-value";
        java.util.Map<String, Consumer<WhatsappBusinessConfig>> valid = java.util.Map.of(
                "access-token", c -> c.setAccessToken(leaked),
                "app-secret", c -> c.setAppSecret(leaked),
                "webhook-verify-token", c -> c.setWebhookVerifyToken(leaked));
        for (String setting : valid.keySet()) {
            java.util.function.Function<String, Consumer<WhatsappBusinessConfig>> with = value -> c -> {
                c.setAccessToken("t");
                c.setAppSecret("a");
                c.setWebhookVerifyToken("v");
                switch (setting) {
                    case "access-token" -> c.setAccessToken(value);
                    case "app-secret" -> c.setAppSecret(value);
                    default -> c.setWebhookVerifyToken(value);
                }
            };
            rejects(with.apply(leaked + "\n"), setting);
            rejects(with.apply(" " + leaked), setting);
            rejects(with.apply(leaked.substring(0, 3) + "\t" + leaked.substring(3)), setting);
            rejects(with.apply(leaked.substring(0, 3) + "\0" + leaked.substring(3)), setting);
            accepts(with.apply(leaked));
            WhatsappBusinessConfig c = valid();
            with.apply(leaked + "\n").accept(c);
            assertThatThrownBy(c::validate).hasMessageNotContaining(leaked);
        }
    }

    @Test
    void apiVersionBaseUrlAndTransport() {
        accepts(c -> c.setApiVersion("v99.9"));
        rejects(c -> c.setApiVersion("21.0"), "api-version");
        rejects(c -> c.setApiVersion("v21"), "api-version");
        rejects(c -> c.setBaseUrl("ftp://graph.facebook.com"), "base-url");
        rejects(c -> c.setBaseUrl("https://user:pw@graph.facebook.com"), "base-url");
        rejects(c -> c.setBaseUrl("https://graph.facebook.com?x=1"), "base-url");
        rejects(c -> c.setBaseUrl(" "), "base-url");
        rejects(c -> c.setBaseUrl("http://graph.example.com"), "base-url");
        accepts(c -> c.setBaseUrl("http://localhost:8080"));
        accepts(c -> c.setBaseUrl("http://127.0.0.1:8080"));
        accepts(c -> {
            c.setBaseUrl("http://proxy.internal");
            c.setAllowInsecureHttp(true);
        });
    }

    /** SEC-3: the client warns at startup when plain http to a remote host is allowed on purpose. */
    @Test
    void plainHttpToARemoteHostAllowedOnPurposeIsWarnedAtStartup() {
        assertThat(warningsOfClientWith("http://proxy.internal:8080", true))
                .singleElement()
                .satisfies(m -> assertThat(m)
                        .contains("allow-insecure-http")
                        .contains("http://proxy.internal")
                        .doesNotContain("secret-token"));
        assertThat(warningsOfClientWith("https://graph.facebook.com", true)).isEmpty();
        assertThat(warningsOfClientWith("http://localhost:8080", true)).isEmpty();
        assertThat(warningsOfClientWith("http://127.0.0.1:8080", false)).isEmpty();
    }

    private static java.util.List<String> warningsOfClientWith(String baseUrl, boolean allowInsecureHttp) {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(WhatsappClient.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            WhatsappBusinessConfig c = valid();
            c.setAccessToken("secret-token");
            c.setBaseUrl(baseUrl);
            c.setAllowInsecureHttp(allowInsecureHttp);
            new WhatsappClient(c);
            return appender.list.stream()
                    .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                    .toList();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void durationsAndCountsAtTheirBoundaries() {
        accepts(c -> c.setConnectTimeout(Duration.ofMillis(1)));
        rejects(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout");
        rejects(c -> c.setConnectTimeout(Duration.ofMinutes(10).plusMillis(1)), "connect-timeout");
        accepts(c -> {
            c.setRequestTimeout(Duration.ofMinutes(10));
            c.setMaxCallDuration(Duration.ofMinutes(10));
        });
        rejects(c -> c.setRequestTimeout(Duration.ofSeconds(-1)), "request-timeout");
        rejects(c -> c.setMaxCallDuration(c.getRequestTimeout().minusMillis(1)), "max-call-duration");
        accepts(c -> c.setMaxCallDuration(c.getRequestTimeout()));
        accepts(c -> c.setRetryDelay(Duration.ZERO));
        rejects(c -> c.setRetryDelay(Duration.ofSeconds(-1)), "retry-delay");
        accepts(c -> c.setMaxRetryWait(Duration.ZERO));
        rejects(c -> c.setMaxRetryWait(null), "max-retry-wait");
        accepts(c -> c.setMaxRetries(0));
        accepts(c -> c.setMaxRetries(10));
        rejects(c -> c.setMaxRetries(-1), "max-retries");
        rejects(c -> c.setMaxRetries(11), "max-retries");
        accepts(c -> c.setStringVariableLimit(1));
        accepts(c -> c.setStringVariableLimit(4000));
        assertThatThrownBy(() -> {
                    WhatsappBusinessConfig c = valid();
                    c.setStringVariableLimit(4001);
                    c.validate();
                })
                .isInstanceOf(WhatsappBusinessException.class)
                .hasMessageContaining("string-variable-limit");
    }

    @Test
    void inboundSettings() {
        accepts(c -> {
            c.setAppSecret("s");
            c.setWebhookVerifyToken("v");
        });
        rejects(c -> c.setAppSecret("s"), "webhook-verify-token");
        rejects(c -> c.setWebhookVerifyToken("v"), "app-secret");
        WhatsappBusinessConfig c = valid();
        c.setAppSecret("s");
        c.setWebhookVerifyToken("v");
        c.setReplyMessageName("two words");
        assertThatThrownBy(c::validate).hasMessageContaining("reply-message-name");
        c.setReplyMessageName("ok");
        c.setStatusMessageName("");
        assertThatThrownBy(c::validate).hasMessageContaining("status-message-name");
        c.setStatusMessageName("ok");
        c.setContactVariable("1bad");
        assertThatThrownBy(c::validate).hasMessageContaining("contact-variable");
        c.setContactVariable("ok");
        c.setMessageIdVariable("a b");
        assertThatThrownBy(c::validate).hasMessageContaining("message-id-variable");
        c.setMessageIdVariable("ok");
        c.setMaxEventAge(Duration.ofSeconds(-1));
        assertThatThrownBy(c::validate).hasMessageContaining("max-event-age");
        c.setMaxEventAge(Duration.ofDays(30));
        c.setRememberedEvents(0);
        assertThatThrownBy(c::validate).hasMessageContaining("remembered-events");
        c.setRememberedEvents(1_000_001);
        assertThatThrownBy(c::validate).hasMessageContaining("remembered-events");
        c.setRememberedEvents(1_000_000);
        assertThatCode(c::validate).doesNotThrowAnyException();
    }

    @Test
    void messageErrorKindsAndTheMessagesNeverCarrySecrets() {
        WhatsappBusinessConfig c = valid();
        c.setAccessToken("very-secret-token");
        c.setPhoneNumberId("nope");
        assertThatThrownBy(c::validate)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("very-secret-token"));
        assertThat(c.toString()).doesNotContain("very-secret-token").contains("accessToken=***");
        assertThat(WhatsappErrorKind.RATE_LIMITED.bpmnErrorCode()).isEqualTo("WHATSAPP_RATE_LIMITED");
        assertThat(WhatsappErrorKind.RECIPIENT.retryable()).isFalse();
        assertThat(WhatsappErrorKind.TEMPORARY.retryable()).isTrue();
    }

    @Test
    void thePluginRefusesToStartTheEngineWithAnInvalidConfigurationAndNamesTheSetting() {
        WhatsappBusinessPlugin plugin = new WhatsappBusinessPlugin();
        assertThatThrownBy(() -> plugin.preInit(null))
                .isInstanceOf(WhatsappBusinessException.class)
                .hasMessageContaining("setting 'access-token' is required");
        assertThatThrownBy(plugin::getAccount)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not initialised");
    }
}
