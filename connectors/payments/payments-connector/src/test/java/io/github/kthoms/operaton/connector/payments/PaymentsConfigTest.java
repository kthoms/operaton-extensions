/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The configuration of a connection: every bound at, below and above its edge, and no secret in any message. */
class PaymentsConfigTest {

    private static void refused(PaymentsConfig config, String message) {
        assertThatThrownBy(() -> config.validate("c"))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining(message);
    }

    static Stream<Arguments> invalid() {
        return Stream.of(
                Arguments.of("adyen", (Consumer<PaymentsConfig>) c -> c.setProvider(null), "provider is required"),
                Arguments.of("adyen", (Consumer<PaymentsConfig>) c -> c.setApiKey(" "), "api-key is required"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>) c -> c.setMerchantAccount(null),
                        "merchant-account is required"),
                Arguments.of(
                        "adyen", (Consumer<PaymentsConfig>) c -> c.setHmacKey("xyz"), "hmac-key must be a hexadecimal"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>) c -> c.setEnvironment(PaymentsConfig.Environment.LIVE),
                        "adyen-url-prefix is required"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>) c -> c.setClientId("x"),
                        "client-id does not belong to provider adyen"),
                Arguments.of(
                        "mollie",
                        (Consumer<PaymentsConfig>) c -> c.setEnvironment(PaymentsConfig.Environment.LIVE),
                        "must start with 'live_'"),
                Arguments.of(
                        "mollie",
                        (Consumer<PaymentsConfig>) c -> c.setApiKey("live_abcdefghijklmnop"),
                        "must start with 'test_'"),
                Arguments.of(
                        "mollie",
                        (Consumer<PaymentsConfig>) c -> c.setNotificationUrl("http://x.example.com/n"),
                        "notification-url"),
                Arguments.of(
                        "paypal", (Consumer<PaymentsConfig>) c -> c.setClientSecret(null), "client-secret is required"),
                Arguments.of("paypal", (Consumer<PaymentsConfig>) c -> c.setWebhookId("a b"), "webhook-id must be"),
                Arguments.of(
                        "paypal",
                        (Consumer<PaymentsConfig>) c -> c.setApiKey("x"),
                        "api-key does not belong to provider paypal"),
                Arguments.of(
                        "adyen", (Consumer<PaymentsConfig>) c -> c.setTestBaseUrl("http://example.com"), "loopback"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>) c -> c.setTestBaseUrl("http://u:p@127.0.0.1:1"),
                        "credentials"),
                Arguments.of(
                        "adyen", (Consumer<PaymentsConfig>) c -> c.setTestBaseUrl("ftp://127.0.0.1"), "http or https"),
                Arguments.of(
                        "adyen", (Consumer<PaymentsConfig>) c -> c.setRequestTimeout(Duration.ZERO), "request-timeout"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>) c -> c.setMaxCallDuration(Duration.ofSeconds(1)),
                        "max-call-duration must be at least request-timeout"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>)
                                c -> c.setMaxCallDuration(Duration.ofHours(1).plusMillis(1)),
                        "max-call-duration must not exceed PT1H"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>) c -> c.setMaxOperationDuration(Duration.ofSeconds(1)),
                        "max-operation-duration must be at least"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>) c -> c.setMaxRetries(-1),
                        "max-retries must be between 0 and 10, was -1"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>) c -> c.setMaxRetries(11),
                        "max-retries must be between 0 and 10, was 11"),
                Arguments.of("adyen", (Consumer<PaymentsConfig>) c -> c.setMaxResponseBytes(0), "max-response-bytes"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>)
                                c -> c.setMaxResponseBytes(PaymentsConfig.MAX_RESPONSE_BYTES_LIMIT + 1),
                        "max-response-bytes"),
                Arguments.of(
                        "mollie",
                        (Consumer<PaymentsConfig>) c -> c.setNotificationMaxConcurrent(0),
                        "notification-max-concurrent must be between 1 and 64, was 0"),
                Arguments.of(
                        "mollie",
                        (Consumer<PaymentsConfig>) c -> c.setNotificationMaxConcurrent(65),
                        "notification-max-concurrent must be between 1 and 64, was 65"),
                Arguments.of(
                        "paypal",
                        (Consumer<PaymentsConfig>) c -> c.setNotificationMaxPerMinute(0),
                        "notification-max-per-minute must be between 1 and 100000, was 0"),
                Arguments.of(
                        "paypal",
                        (Consumer<PaymentsConfig>) c -> c.setNotificationMaxPerMinute(100_001),
                        "notification-max-per-minute must be between 1 and 100000, was 100001"),
                Arguments.of("adyen", (Consumer<PaymentsConfig>) c -> c.setMessageName("1bad"), "message-name"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>) c -> c.setCorrelationVariable("a b"),
                        "correlation-variable"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>) c -> c.setAllowedReturnUrls(null),
                        "allowed-return-urls must be a list"),
                Arguments.of(
                        "adyen",
                        (Consumer<PaymentsConfig>) c -> c.setAllowedReturnUrls(List.of("http://shop.example.com")),
                        "allowed-return-urls[0]"));
    }

    @ParameterizedTest
    @MethodSource("invalid")
    void anInvalidValueIsRefusedAtStartWithTheNameOfTheProperty(
            String provider, Consumer<PaymentsConfig> change, String message) {
        PaymentsConfig config = switch (provider) {
            case "adyen" -> PaymentsTestSupport.adyen();
            case "mollie" -> PaymentsTestSupport.mollie();
            default -> PaymentsTestSupport.paypal();
        };
        change.accept(config);
        refused(config, message);
    }

    @Test
    void theBoundsThemselvesAreValid() {
        PaymentsConfig config = PaymentsTestSupport.adyen();
        config.setMaxRetries(0);
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxCallDuration(Duration.ofSeconds(5));
        config.setMaxOperationDuration(Duration.ofSeconds(5));
        config.setMaxResponseBytes(1);
        config.setNotificationMaxConcurrent(1);
        config.setNotificationMaxPerMinute(1);
        assertThatCode(() -> config.validate("c")).doesNotThrowAnyException();
        config.setMaxRetries(10);
        config.setMaxCallDuration(Duration.ofHours(1));
        config.setMaxOperationDuration(Duration.ofHours(1));
        config.setMaxResponseBytes(PaymentsConfig.MAX_RESPONSE_BYTES_LIMIT);
        config.setNotificationMaxConcurrent(64);
        config.setNotificationMaxPerMinute(100_000);
        assertThatCode(() -> config.validate("c")).doesNotThrowAnyException();
    }

    @Test
    void notificationsAreConfiguredOnlyWhenTheProviderSpecificSecretOrWebhookIsSet() {
        assertThat(PaymentsTestSupport.adyen().notificationsConfigured()).isTrue();
        assertThat(PaymentsTestSupport.paypal().notificationsConfigured()).isTrue();
        assertThat(PaymentsTestSupport.mollie().notificationsConfigured()).isTrue();
        PaymentsConfig adyen = PaymentsTestSupport.adyen();
        adyen.setHmacKey(null);
        PaymentsConfig paypal = PaymentsTestSupport.paypal();
        paypal.setWebhookId(" ");
        PaymentsConfig mollie = PaymentsTestSupport.mollie();
        mollie.setNotificationUrl(null);
        assertThat(adyen.notificationsConfigured()).isFalse();
        assertThat(paypal.notificationsConfigured()).isFalse();
        assertThat(mollie.notificationsConfigured())
                .as("Mollie calls nobody without a webhookUrl, so there is nothing to verify")
                .isFalse();
    }

    @Test
    void theNotificationLimitsHaveDefaultsAndSurviveTheCopyOfTheRegistry() {
        PaymentsConfig mollie = PaymentsTestSupport.mollie();
        assertThat(mollie.getNotificationMaxConcurrent()).isEqualTo(4);
        assertThat(mollie.getNotificationMaxPerMinute()).isEqualTo(120);
        mollie.setNotificationMaxConcurrent(7);
        mollie.setNotificationMaxPerMinute(9);
        PaymentsRegistry registry = new PaymentsRegistry(Map.of("m", mollie), null);
        assertThat(registry.connection("m").config().getNotificationMaxConcurrent())
                .isEqualTo(7);
        assertThat(registry.connection("m").config().getNotificationMaxPerMinute())
                .isEqualTo(9);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"", "a b", "a/b", "a..b", "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"})
    void aConnectionNameIsAShortSafeIdentifier(String name) {
        assertThatThrownBy(() -> new PaymentsRegistry(Map.of(name, PaymentsTestSupport.adyen()), null))
                .isInstanceOf(PaymentsException.class);
    }

    @Test
    void theStringVariableLimitHasTheBounds1And4000() {
        Map<String, PaymentsConfig> one = Map.of("a", PaymentsTestSupport.adyen());
        assertThatCode(() -> new PaymentsRegistry(one, null, 1)).doesNotThrowAnyException();
        assertThatCode(() -> new PaymentsRegistry(one, null, 4000)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new PaymentsRegistry(one, null, 0)).hasMessageContaining("between 1 and 4000");
        assertThatThrownBy(() -> new PaymentsRegistry(one, null, 4001)).hasMessageContaining("between 1 and 4000");
        assertThat(new PaymentsRegistry(one, null).stringVariableLimit()).isEqualTo(2000);
    }

    @Test
    void severalConnectionsNeedADefaultOnlyWhenACallNamesNone() {
        Map<String, PaymentsConfig> two = PaymentsTestSupport.connections();
        PaymentsRegistry registry = new PaymentsRegistry(two, "mollie");
        assertThat(registry.connection(null).name()).isEqualTo("mollie");
        PaymentsRegistry none = new PaymentsRegistry(two, null);
        assertThatThrownBy(() -> none.connection(null)).hasMessageContaining("no default");
        assertThatThrownBy(() -> new PaymentsRegistry(two, "nope")).isInstanceOf(PaymentsException.class);
        assertThatThrownBy(() -> new PaymentsRegistry(Map.of(), null)).isInstanceOf(PaymentsException.class);
    }

    @Test
    void noSecretAppearsInToStringOrInAnyValidationMessage() {
        for (PaymentsConfig config : PaymentsTestSupport.connections().values()) {
            assertThat(config.toString())
                    .doesNotContain(
                            PaymentsTestSupport.ADYEN_KEY,
                            PaymentsTestSupport.ADYEN_HMAC,
                            PaymentsTestSupport.MOLLIE_KEY,
                            PaymentsTestSupport.PAYPAL_SECRET);
        }
        PaymentsConfig mollie = PaymentsTestSupport.mollie();
        mollie.setApiKey("live_" + "z".repeat(20));
        assertThatThrownBy(() -> mollie.validate("c"))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("zzzz"));
        PaymentsConfig adyen = PaymentsTestSupport.adyen();
        adyen.setHmacKey("not-hex-SECRETVALUE");
        assertThatThrownBy(() -> adyen.validate("c"))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SECRETVALUE"));
    }

    @Test
    void everyConnectionWithATestBaseUrlLogsOneWarnAtStartThatNamesItAndHoldsNoSecret() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(PaymentsRegistry.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            PaymentsConfig production = PaymentsTestSupport.mollie();
            production.setTestBaseUrl(null);
            Map<String, PaymentsConfig> connections = new java.util.LinkedHashMap<>();
            connections.put("adyen", PaymentsTestSupport.adyen());
            connections.put("mollie", production);
            connections.put("paypal", PaymentsTestSupport.paypal());

            new PaymentsRegistry(connections, null);

            assertThat(appender.list)
                    .extracting(e -> e.getLevel() + " " + e.getFormattedMessage())
                    .hasSize(2)
                    .allSatisfy(line -> assertThat(line)
                            .startsWith("WARN Payments connection '")
                            .contains("test-base-url is set")
                            .doesNotContain(PaymentsTestSupport.base())
                            .doesNotContain(PaymentsTestSupport.ADYEN_KEY)
                            .doesNotContain(PaymentsTestSupport.ADYEN_HMAC)
                            .doesNotContain(PaymentsTestSupport.PAYPAL_SECRET));
            assertThat(appender.list)
                    .extracting(e -> e.getFormattedMessage().split("'")[1])
                    .containsExactly("adyen", "paypal");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void connectTimeoutRetryDelayAndMaxRetryWaitHaveUpperBoundsAcceptedAtTheBoundAndRefusedOneMillisecondAbove() {
        for (Object[] row : new Object[][] {
            {"connect-timeout", PaymentsConfig.MAX_CONNECT_TIMEOUT, (Consumer<PaymentsConfig>) c -> {}},
            {
                "retry-delay",
                PaymentsConfig.MAX_RETRY_DELAY,
                (Consumer<PaymentsConfig>) c -> c.setMaxRetryWait(Duration.ofMinutes(5))
            },
            {"max-retry-wait", PaymentsConfig.MAX_RETRY_WAIT, (Consumer<PaymentsConfig>) c -> {}},
        }) {
            String property = (String) row[0];
            Duration bound = (Duration) row[1];
            @SuppressWarnings("unchecked")
            Consumer<PaymentsConfig> prepare = (Consumer<PaymentsConfig>) row[2];
            for (Duration value : new Duration[] {bound, bound.plusMillis(1)}) {
                PaymentsConfig config = PaymentsTestSupport.mollie();
                prepare.accept(config);
                switch (property) {
                    case "connect-timeout" -> config.setConnectTimeout(value);
                    case "retry-delay" -> config.setRetryDelay(value);
                    default -> config.setMaxRetryWait(value);
                }
                if (value.equals(bound)) {
                    assertThatCode(() -> config.validate("c")).doesNotThrowAnyException();
                } else {
                    refused(config, property + " must not exceed " + bound);
                }
            }
        }
    }

    @Test
    void aRetryDelayAboveMaxRetryWaitIsRefusedAndEqualIsAccepted() {
        PaymentsConfig config = PaymentsTestSupport.mollie();
        config.setMaxRetryWait(Duration.ofSeconds(5));
        config.setRetryDelay(Duration.ofSeconds(5));
        assertThatCode(() -> config.validate("c")).doesNotThrowAnyException();

        config.setRetryDelay(Duration.ofSeconds(5).plusMillis(1));

        refused(config, "retry-delay must not exceed max-retry-wait");
    }

    @Test
    void anAdyenUrlPrefixInTheTestEnvironmentIsRefusedAndInLiveAccepted() {
        PaymentsConfig test = PaymentsTestSupport.adyen();
        test.setTestBaseUrl(null);
        test.setAdyenUrlPrefix("1797a841fbb37ca7");
        refused(test, "adyen-url-prefix is only used in the LIVE environment");

        PaymentsConfig live = PaymentsTestSupport.adyen();
        live.setTestBaseUrl(null);
        live.setEnvironment(PaymentsConfig.Environment.LIVE);
        live.setAdyenUrlPrefix("1797a841fbb37ca7");
        assertThatCode(() -> live.validate("c")).doesNotThrowAnyException();
    }

    static Stream<Arguments> hosts() {
        return Stream.of(
                Arguments.of("adyen", PaymentsConfig.Environment.TEST, "https://checkout-test.adyen.com/v71"),
                Arguments.of(
                        "adyen",
                        PaymentsConfig.Environment.LIVE,
                        "https://1797a841fbb37ca7-checkout-live.adyenpayments.com/checkout/v71"),
                Arguments.of("mollie", PaymentsConfig.Environment.TEST, "https://api.mollie.com/v2"),
                Arguments.of("mollie", PaymentsConfig.Environment.LIVE, "https://api.mollie.com/v2"),
                Arguments.of("paypal", PaymentsConfig.Environment.TEST, "https://api-m.sandbox.paypal.com"),
                Arguments.of("paypal", PaymentsConfig.Environment.LIVE, "https://api-m.paypal.com"));
    }

    @ParameterizedTest
    @MethodSource("hosts")
    void theBaseUriIsTheProvidersFixedHostForEveryEnvironment(
            String provider, PaymentsConfig.Environment environment, String expected) {
        PaymentsConfig config = switch (provider) {
            case "adyen" -> PaymentsTestSupport.adyen();
            case "mollie" -> PaymentsTestSupport.mollie();
            default -> PaymentsTestSupport.paypal();
        };
        config.setTestBaseUrl(null);
        config.setEnvironment(environment);
        if (provider.equals("adyen") && environment == PaymentsConfig.Environment.LIVE) {
            config.setAdyenUrlPrefix("1797a841fbb37ca7");
        }
        if (provider.equals("mollie") && environment == PaymentsConfig.Environment.LIVE) {
            config.setApiKey("live_throwawaymolliekey0123456789");
        }

        config.validate("c");

        assertThat(config.baseUri("c: ")).hasToString(expected);
    }

    @Test
    void theConfigOfAClientIsACopyAndChangingItChangesNothing() {
        PaymentsRegistry registry = new PaymentsRegistry(Map.of("mollie", PaymentsTestSupport.mollie()), null);
        PaymentsClient client = registry.connection("mollie");

        PaymentsConfig copy = client.config();
        copy.setApiKey("test_changed0123456789");
        copy.setMaxRetries(9);

        assertThat(client.config().getApiKey()).isEqualTo(PaymentsTestSupport.MOLLIE_KEY);
        assertThat(client.config().getMaxRetries()).isEqualTo(1);
        assertThat(client.config()).isNotSameAs(client.config());
    }
}
