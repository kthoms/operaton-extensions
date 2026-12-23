/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.provider;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.github.kthoms.operaton.connector.pushnotifications.CallBudget;
import io.github.kthoms.operaton.connector.pushnotifications.PushMessage;
import io.github.kthoms.operaton.connector.pushnotifications.PushNotificationsException;
import io.github.kthoms.operaton.connector.pushnotifications.PushProviderConfig;
import io.github.kthoms.operaton.connector.pushnotifications.PushSendException;
import io.github.kthoms.operaton.connector.pushnotifications.TestSupport;
import io.github.kthoms.operaton.connector.pushnotifications.TestSupport.MutableClock;
import io.github.kthoms.operaton.connector.pushnotifications.TestSupport.RecordingSleeper;
import io.github.kthoms.operaton.connector.pushnotifications.TokenResult;
import io.github.kthoms.operaton.connector.pushnotifications.internal.Json;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * APNs with token-based authentication against a protocol-level stub (WireMock). The stub is reached over HTTP/1.1: the
 * JDK client cannot start HTTP/2 over cleartext for a POST, and {@code test-base-url} only allows cleartext loopback.
 */
class ApnsProviderTest {

    static final String TOKEN = TestSupport.APNS_TOKEN;
    static final String PATH = "/3/device/" + TOKEN;

    static WireMockServer wireMock;

    final MutableClock clock = new MutableClock();
    final RecordingSleeper sleeper = new RecordingSleeper();

    @BeforeAll
    static void start() {
        wireMock = TestSupport.wireMock();
    }

    @AfterAll
    static void stop() {
        wireMock.stop();
    }

    @BeforeEach
    void stubs() {
        wireMock.resetAll();
        wireMock.stubFor(post(urlEqualTo(PATH))
                .willReturn(aResponse().withStatus(200).withHeader("apns-id", "apns-assigned-id")));
    }

    PushProvider provider(Consumer<PushProviderConfig> tweak) {
        PushProviderConfig config = TestSupport.apns(TestSupport.base(wireMock));
        tweak.accept(config);
        config.validate("apns");
        return PushProviders.create("apns", config, clock, sleeper);
    }

    PushProvider provider() {
        return provider(config -> {});
    }

    static PushMessage message(String... tokens) {
        return new PushMessage(
                null,
                null,
                "Shipped",
                "Your order 4711 is on its way",
                Map.of("orderId", "4711"),
                List.of(tokens),
                null);
    }

    static CallBudget budget() {
        return CallBudget.starting(Duration.ofSeconds(120));
    }

    @Test
    void sendsTheNotificationWithAnEs256Token() {
        TokenResult result = provider().send(message(TOKEN), TOKEN, budget());

        assertThat(result.status()).isEqualTo(TokenResult.Status.SENT);
        assertThat(result.messageId()).isEqualTo("apns-assigned-id");
        LoggedRequest request =
                wireMock.findAll(postRequestedFor(urlEqualTo(PATH))).get(0);
        assertThat(request.getHeader("apns-topic")).isEqualTo(TestSupport.APNS_TOPIC);
        assertThat(request.getHeader("apns-push-type")).isEqualTo("alert");
        assertThat(request.getHeader("apns-collapse-id"))
                .as("no collapse key unless given")
                .isNull();
        assertThat(request.getHeader("apns-id")).matches("[0-9a-f-]{36}");
        String authorization = request.getHeader("authorization");
        assertThat(authorization).startsWith("bearer ");
        Map<String, Map<String, Object>> jwt =
                TestSupport.verifiedJwt(authorization.substring(7), TestSupport.EC.getPublic(), "ES256");
        assertThat(jwt.get("header")).containsEntry("alg", "ES256").containsEntry("kid", "ABC123DEFG");
        assertThat(jwt.get("claims"))
                .containsEntry("iss", "TEAM123456")
                .containsEntry("iat", clock.instant().getEpochSecond());
        Map<String, Object> payload = Json.readObject(request.getBodyAsString());
        assertThat(payload).containsEntry("orderId", "4711");
        @SuppressWarnings("unchecked")
        Map<String, Object> aps = (Map<String, Object>) payload.get("aps");
        assertThat(aps.get("alert")).isEqualTo(Map.of("title", "Shipped", "body", "Your order 4711 is on its way"));
    }

    @Test
    void anExplicitCollapseKeyGoesToApnsAsTheCollapseId() {
        PushMessage keyed =
                new PushMessage(null, null, "Shipped", "On its way", Map.of(), List.of(TOKEN), "order-4711");

        provider().send(keyed, TOKEN, budget());

        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(PATH))).get(0).getHeader("apns-collapse-id"))
                .isEqualTo("order-4711");
    }

    @Test
    void everyRequestGetsItsOwnApnsId() {
        PushProvider provider = provider();
        provider.send(message(TOKEN), TOKEN, budget());
        provider.send(message(TOKEN), TOKEN, budget());

        List<LoggedRequest> requests = wireMock.findAll(postRequestedFor(urlEqualTo(PATH)));
        assertThat(requests.get(0).getHeader("apns-id"))
                .isNotEqualTo(requests.get(1).getHeader("apns-id"));
    }

    @Test
    void aRedirectIsNeverFollowed() {
        WireMockServer elsewhere = TestSupport.wireMock();
        try {
            elsewhere.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(200)));
            wireMock.stubFor(post(urlEqualTo(PATH))
                    .willReturn(
                            aResponse().withStatus(302).withHeader("Location", TestSupport.base(elsewhere) + PATH)));

            assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                    .isInstanceOfSatisfying(
                            PushSendException.class,
                            e -> assertThat(e.getHttpStatus()).isEqualTo(302));
            assertThat(elsewhere.getAllServeEvents())
                    .as("the Location host is never contacted")
                    .isEmpty();
        } finally {
            elsewhere.stop();
        }
    }

    @Test
    void severalExpiredProviderTokensAreRenewedOnceNotOnceEach() throws Exception {
        PushProvider provider = provider();
        provider.send(message(TOKEN), TOKEN, budget());
        String expired =
                wireMock.findAll(postRequestedFor(urlEqualTo(PATH))).get(0).getHeader("authorization");
        wireMock.stubFor(post(urlEqualTo(PATH))
                .atPriority(1)
                .withHeader("authorization", equalTo(expired))
                .willReturn(aResponse().withStatus(403).withBody("{\"reason\":\"ExpiredProviderToken\"}")));
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<TokenResult>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return provider.send(message(TOKEN), TOKEN, budget());
                }));
            }
            go.countDown();
            for (Future<TokenResult> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS).status()).isEqualTo(TokenResult.Status.SENT);
            }
        } finally {
            pool.shutdownNow();
        }

        Set<String> providerTokens = new HashSet<>();
        wireMock.findAll(postRequestedFor(urlEqualTo(PATH)))
                .forEach(request -> providerTokens.add(request.getHeader("authorization")));
        assertThat(providerTokens)
                .as("the expired token and exactly one renewal (ES256 signatures differ per signing)")
                .hasSize(2)
                .contains(expired);
    }

    @Test
    void severalThreadsSendingThroughOneProviderShareOneProviderToken() throws Exception {
        PushProvider provider = provider();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<TokenResult>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return provider.send(message(TOKEN), TOKEN, budget());
                }));
            }
            go.countDown();
            for (Future<TokenResult> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS).status()).isEqualTo(TokenResult.Status.SENT);
            }
        } finally {
            pool.shutdownNow();
        }

        Set<String> providerTokens = new HashSet<>();
        wireMock.findAll(postRequestedFor(urlEqualTo(PATH)))
                .forEach(request -> providerTokens.add(request.getHeader("authorization")));
        assertThat(providerTokens).hasSize(1);
    }

    @Test
    void theProviderTokenIsReusedForFortyFourMinutesAndRenewedAfterFortyFive() {
        PushProvider provider = provider();
        provider.send(message(TOKEN), TOKEN, budget());
        clock.advance(Duration.ofMinutes(44));
        provider.send(message(TOKEN), TOKEN, budget());
        clock.advance(Duration.ofMinutes(2));
        provider.send(message(TOKEN), TOKEN, budget());

        List<LoggedRequest> requests = wireMock.findAll(postRequestedFor(urlEqualTo(PATH)));
        assertThat(requests.get(1).getHeader("authorization"))
                .isEqualTo(requests.get(0).getHeader("authorization"));
        assertThat(requests.get(2).getHeader("authorization"))
                .isNotEqualTo(requests.get(0).getHeader("authorization"));
        assertThat(TestSupport.verifiedJwt(
                                requests.get(2).getHeader("authorization").substring(7),
                                TestSupport.EC.getPublic(),
                                "ES256")
                        .get("claims"))
                .containsEntry("iat", clock.instant().getEpochSecond());
    }

    @Test
    void goneIsAnInvalidTokenResult() {
        wireMock.stubFor(post(urlEqualTo(PATH))
                .willReturn(aResponse()
                        .withStatus(410)
                        .withBody("{\"reason\":\"Unregistered\",\"timestamp\":1700000000000}")));

        TokenResult result = provider().send(message(TOKEN), TOKEN, budget());

        assertThat(result.status()).isEqualTo(TokenResult.Status.INVALID_TOKEN);
        assertThat(result.errorCode()).isEqualTo("Unregistered");
    }

    @Test
    void badDeviceTokenAndATokenForAnotherTopicAreInvalidTokenResults() {
        for (String reason : List.of("BadDeviceToken", "DeviceTokenNotForTopic")) {
            wireMock.stubFor(post(urlEqualTo(PATH))
                    .willReturn(aResponse().withStatus(400).withBody("{\"reason\":\"" + reason + "\"}")));

            TokenResult result = provider().send(message(TOKEN), TOKEN, budget());

            assertThat(result.status()).as(reason).isEqualTo(TokenResult.Status.INVALID_TOKEN);
            assertThat(result.errorCode()).isEqualTo(reason);
        }
    }

    @Test
    void anUnreadableErrorBodyIsNamedInTheFailureWithoutQuotingIt() {
        wireMock.stubFor(
                post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(400).withBody("x")));

        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .hasMessageContaining("HTTP 400")
                .hasMessageEndingWith(" (the error answer is not a JSON object)");
    }

    @Test
    void aTokenThatIsNoHexStringIsInvalidWithoutARequest() {
        for (String bad : List.of("../../v1/evil", "zz".repeat(32), "ab", TOKEN + "?x=1")) {
            TokenResult result = provider().send(message(bad), bad, budget());
            assertThat(result.status()).as(bad).isEqualTo(TokenResult.Status.INVALID_TOKEN);
            assertThat(result.errorCode()).isEqualTo("BadDeviceToken");
        }
        assertThat(wireMock.getAllServeEvents()).isEmpty();
    }

    @Test
    void anExpiredProviderTokenIsRenewedOnceAndThenTheSendSucceeds() {
        wireMock.stubFor(post(urlEqualTo(PATH))
                .inScenario("expiry")
                .whenScenarioStateIs("Started")
                .willSetStateTo("renewed")
                .willReturn(aResponse().withStatus(403).withBody("{\"reason\":\"ExpiredProviderToken\"}")));
        wireMock.stubFor(post(urlEqualTo(PATH))
                .inScenario("expiry")
                .whenScenarioStateIs("renewed")
                .willReturn(aResponse().withStatus(200).withHeader("apns-id", "x")));

        assertThat(provider().send(message(TOKEN), TOKEN, budget()).status()).isEqualTo(TokenResult.Status.SENT);
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(PATH)))).hasSize(2);
    }

    @Test
    void anInvalidProviderTokenFailsTheCallWithoutKeyMaterial() {
        wireMock.stubFor(post(urlEqualTo(PATH))
                .willReturn(aResponse().withStatus(403).withBody("{\"reason\":\"InvalidProviderToken\"}")));

        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(PushSendException.class, e -> {
                    assertThat(e.isRetryable()).isFalse();
                    assertThat(e.getHttpStatus()).isEqualTo(403);
                    assertThat(e.getMessage())
                            .contains("InvalidProviderToken")
                            .doesNotContain("PRIVATE KEY")
                            .doesNotContain(TOKEN);
                });
    }

    @Test
    void aRateLimitIsWaitedForWithinMaxRetryWaitAndOneSecondAboveItFails() {
        wireMock.stubFor(post(urlEqualTo(PATH))
                .inScenario("limit")
                .whenScenarioStateIs("Started")
                .willSetStateTo("open")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "30")
                        .withBody("{\"reason\":\"TooManyRequests\"}")));
        wireMock.stubFor(post(urlEqualTo(PATH))
                .inScenario("limit")
                .whenScenarioStateIs("open")
                .willReturn(aResponse().withStatus(200)));
        assertThat(provider().send(message(TOKEN), TOKEN, budget()).status()).isEqualTo(TokenResult.Status.SENT);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(30));

        wireMock.stubFor(post(urlEqualTo(PATH))
                .willReturn(aResponse()
                        .withStatus(503)
                        .withHeader("Retry-After", "31")
                        .withBody("{\"reason\":\"ServiceUnavailable\"}")));
        wireMock.resetScenarios();
        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(PushSendException.class, e -> {
                    assertThat(e.isRetryable()).isTrue();
                    assertThat(e.getMessage()).contains("max-retry-wait of 30 s");
                });
    }

    @Test
    void aServerErrorOutlastingTheAttemptsFailsRetryable() {
        wireMock.stubFor(post(urlEqualTo(PATH))
                .willReturn(aResponse().withStatus(500).withBody("{\"reason\":\"InternalServerError\"}")));

        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(PushSendException.class, e -> {
                    assertThat(e.isRetryable()).isTrue();
                    assertThat(e.getHttpStatus()).isEqualTo(500);
                });
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(PATH)))).hasSize(3);
    }

    @Test
    void aStalledAnswerFailsWithinTheRequestTimeout() {
        wireMock.stubFor(
                post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200).withFixedDelay(6000)));
        PushProvider provider = provider(config -> config.setRequestTimeout(Duration.ofMillis(500)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> provider.send(message(TOKEN), TOKEN, budget())).isInstanceOf(PushSendException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void anAnswerOverTheCapFails() {
        wireMock.stubFor(post(urlEqualTo(PATH))
                .willReturn(aResponse().withStatus(400).withBody("x".repeat(Http.MAX_BODY_BYTES + 1))));

        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(
                        PushSendException.class, e -> assertThat(e.getMessage()).contains("larger than"));
    }

    @Test
    void theHostIsFixedByTheEnvironment() {
        PushProviderConfig production = TestSupport.apns(null);
        assertThat(new ApnsProvider("apns", production, clock, sleeper).endpoint())
                .isEqualTo("https://api.push.apple.com");
        PushProviderConfig sandbox = TestSupport.apns(null);
        sandbox.setEnvironment("sandbox");
        assertThat(new ApnsProvider("apns", sandbox, clock, sleeper).endpoint())
                .isEqualTo("https://api.sandbox.push.apple.com");
        PushProviderConfig other = TestSupport.apns(null);
        other.setEnvironment("https://evil.example.com");
        assertThatThrownBy(() -> other.validate("apns"))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("environment must be production or sandbox");
    }

    @Test
    void aFailureAnswerOverAnotherHttpVersionThanHttp2IsRefusedUnlessTheTestEndpointIsSet() {
        java.net.http.HttpHeaders none = java.net.http.HttpHeaders.of(Map.of(), (a, b) -> true);
        Http.Response http1 = new Http.Response(503, "", none, java.net.http.HttpClient.Version.HTTP_1_1);
        Http.Response http2 = new Http.Response(503, "", none, java.net.http.HttpClient.Version.HTTP_2);
        ApnsProvider production = new ApnsProvider("apns", TestSupport.apns(null), clock, sleeper);

        production.requireHttp2(http2);
        assertThatThrownBy(() -> production.requireHttp2(http1))
                .isInstanceOfSatisfying(
                        PushSendException.class, e -> assertThat(e.getMessage()).contains("HTTP/2 is required"));
        new ApnsProvider("apns", TestSupport.apns(TestSupport.base(wireMock)), clock, sleeper).requireHttp2(http1);
    }

    @Test
    void anAcceptedAnswerOverAnotherHttpVersionIsNotFailedButLoggedAtWarn() {
        java.net.http.HttpHeaders none = java.net.http.HttpHeaders.of(Map.of(), (a, b) -> true);
        Http.Response accepted = new Http.Response(200, "", none, java.net.http.HttpClient.Version.HTTP_1_1);
        ApnsProvider production = new ApnsProvider("apns", TestSupport.apns(null), clock, sleeper);
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(ApnsProvider.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            production.requireHttp2(accepted);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).hasSize(1).allSatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
            assertThat(event.getFormattedMessage())
                    .contains("HTTP/2 is expected")
                    .contains("HTTP_1_1");
        });
    }

    @Test
    void aKeyThatIsNotAnEcKeyStopsTheStartup() {
        PushProviderConfig config = TestSupport.apns(null);
        config.setPrivateKey(TestSupport.pem(TestSupport.RSA.getPrivate()));

        assertThatThrownBy(() -> PushProviders.create("apns", config, clock, sleeper))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("private-key")
                .hasMessageNotContaining("MIIE");
        config.setPrivateKey("-----BEGIN PRIVATE KEY-----\nnot base64 !!!\n-----END PRIVATE KEY-----");
        assertThatThrownBy(() -> PushProviders.create("apns", config, clock, sleeper))
                .hasMessageContaining("not a valid EC private key");
    }

    @Test
    void aPemInOneLineWithEscapedNewlinesIsRead() {
        PushProviderConfig config = TestSupport.apns(TestSupport.base(wireMock));
        config.setPrivateKey(TestSupport.pem(TestSupport.EC.getPrivate()).replace("\n", "\\n"));

        assertThat(PushProviders.create("apns", config, clock, sleeper)
                        .send(message(TOKEN), TOKEN, budget())
                        .status())
                .isEqualTo(TokenResult.Status.SENT);
    }

    @Test
    void reservedDataKeyAndOversizedPayloadAreRefusedBeforeAnyRequest() {
        PushProvider provider = provider();
        PushMessage reserved = new PushMessage(null, null, null, "b", Map.of("aps", "x"), List.of(TOKEN), null);
        assertThatThrownBy(() -> provider.validate(reserved)).hasMessageContaining("'aps'");
        PushMessage big = new PushMessage(null, null, null, "b", Map.of("k", "x".repeat(4100)), List.of(TOKEN), null);
        assertThatThrownBy(() -> provider.validate(big)).hasMessageContaining("APNs limit of 4096");
        assertThat(wireMock.getAllServeEvents()).isEmpty();
    }

    @Test
    void headersCarryNoSecretsOtherThanTheBearerToken() {
        provider().send(message(TOKEN), TOKEN, budget());

        LoggedRequest request =
                wireMock.findAll(postRequestedFor(urlEqualTo(PATH))).get(0);
        assertThat(request.getHeaders().getHeader("apns-topic").firstValue()).isEqualTo(TestSupport.APNS_TOPIC);
        assertThat(request.getBodyAsString()).doesNotContain("PRIVATE KEY").doesNotContain("ABC123DEFG");
    }

    private void rateLimitedOnceWith(String retryAfter) {
        wireMock.resetAll();

        wireMock.stubFor(post(urlEqualTo(PATH))
                .inScenario("date")
                .whenScenarioStateIs("Started")
                .willSetStateTo("open")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", retryAfter)
                        .withBody("{}")));
        wireMock.stubFor(post(urlEqualTo(PATH))
                .inScenario("date")
                .whenScenarioStateIs("open")
                .willReturn(aResponse().withStatus(200).withBody("")));
    }

    private java.util.List<ch.qos.logback.classic.spi.ILoggingEvent> sendCapturingHttpLog() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(Http.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(provider().send(message(TOKEN), TOKEN, budget()).status())
                    .isEqualTo(TokenResult.Status.SENT);
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list;
    }

    @Test
    void anHttpDateRetryAfterWithinMaxRetryWaitIsWaitedFor() {
        rateLimitedOnceWith("Mon, 01 Jun 2026 10:00:20 GMT");

        assertThat(provider().send(message(TOKEN), TOKEN, budget()).status()).isEqualTo(TokenResult.Status.SENT);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(20));
    }

    @Test
    void anHttpDateRetryAfterInThePastGivesNoWait() {
        rateLimitedOnceWith("Mon, 01 Jun 2026 09:59:00 GMT");

        assertThat(provider().send(message(TOKEN), TOKEN, budget()).status()).isEqualTo(TokenResult.Status.SENT);
        assertThat(sleeper.waits()).containsExactly(Duration.ZERO);
    }

    @Test
    void anHttpDateRetryAfterOverMaxRetryWaitFailsAtOnceWithoutSleeping() {
        rateLimitedOnceWith("Mon, 01 Jun 2026 10:01:00 GMT");

        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(PushSendException.class, e -> {
                    assertThat(e.isRetryable()).isTrue();
                    assertThat(e.getMessage()).contains("60 s").contains("max-retry-wait of 30 s");
                });
        assertThat(sleeper.waits()).isEmpty();
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(PATH)))).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"soon", "1.5", "Mon, 99 Foo 2026 10:00:20 GMT"})
    void anUnparseableRetryAfterIsLoggedAtWarnAndTheBackoffApplies(String garbage) {
        rateLimitedOnceWith(garbage);

        var events = sendCapturingHttpLog();

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(1));
        assertThat(events).hasSize(1).allSatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
            assertThat(event.getFormattedMessage()).contains("Retry-After").doesNotContain(garbage);
        });
    }

    @Test
    void aNegativeRetryAfterIsLoggedAtWarnAndTheBackoffApplies() {
        rateLimitedOnceWith("-5");

        var events = sendCapturingHttpLog();

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(1));
        assertThat(events).hasSize(1).allSatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
            assertThat(event.getFormattedMessage()).contains("negative Retry-After");
        });
    }
}
