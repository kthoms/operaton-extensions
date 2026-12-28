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
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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

/** FCM HTTP v1 against a protocol-level stub (WireMock): the OAuth2 grant, the send and every documented answer. */
class FcmProviderTest {

    static final String SEND = "/v1/projects/" + TestSupport.PROJECT + "/messages:send";
    static final String TOKEN = "fcm-token-1";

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
        tokenEndpointAnswers("ya29.first", 3600);
        wireMock.stubFor(post(urlEqualTo(SEND))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"name\":\"projects/" + TestSupport.PROJECT + "/messages/0:1\"}")));
    }

    void tokenEndpointAnswers(String accessToken, int expiresIn) {
        wireMock.stubFor(post(urlEqualTo("/token"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"access_token\":\"" + accessToken + "\",\"expires_in\":" + expiresIn
                                + ",\"token_type\":\"Bearer\"}")));
    }

    PushProvider provider(Consumer<PushProviderConfig> tweak) {
        PushProviderConfig config = TestSupport.fcm(TestSupport.base(wireMock));
        tweak.accept(config);
        config.validate("fcm");
        return PushProviders.create("fcm", config, clock, sleeper);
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

    static PushMessage messageWithCollapseKey(String collapseKey, String... tokens) {
        return new PushMessage(
                null, null, "Shipped", "Your order 4711 is on its way", Map.of(), List.of(tokens), collapseKey);
    }

    static CallBudget budget() {
        return CallBudget.starting(Duration.ofSeconds(120));
    }

    @Test
    void sendsTheNotificationWithABearerTokenFromTheJwtGrant() {
        TokenResult result = provider().send(message(TOKEN), TOKEN, budget());

        assertThat(result.status()).isEqualTo(TokenResult.Status.SENT);
        assertThat(result.messageId()).isEqualTo("projects/test-project/messages/0:1");
        LoggedRequest send =
                wireMock.findAll(postRequestedFor(urlEqualTo(SEND))).get(0);
        assertThat(send.getHeader("Authorization")).isEqualTo("Bearer ya29.first");
        Map<String, Object> message =
                (Map<String, Object>) Json.readObject(send.getBodyAsString()).get("message");
        assertThat(message.get("token")).isEqualTo(TOKEN);
        assertThat((Map<String, Object>) message.get("notification"))
                .containsEntry("title", "Shipped")
                .containsEntry("body", "Your order 4711 is on its way");
        assertThat((Map<String, Object>) message.get("data")).containsEntry("orderId", "4711");
        assertThat(message).doesNotContainKeys("android", "apns");

        // the grant: an RS256 JWT of the service account for the firebase.messaging scope, aud = the endpoint the
        // assertion is posted to
        LoggedRequest grant =
                wireMock.findAll(postRequestedFor(urlEqualTo("/token"))).get(0);
        Map<String, String> form = form(grant.getBodyAsString());
        assertThat(form).containsEntry("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer");
        Map<String, Map<String, Object>> jwt =
                TestSupport.verifiedJwt(form.get("assertion"), TestSupport.RSA.getPublic(), "RS256");
        assertThat(jwt.get("header")).containsEntry("alg", "RS256");
        assertThat(jwt.get("claims"))
                .containsEntry("iss", "push@test-project.iam.gserviceaccount.com")
                .containsEntry("scope", "https://www.googleapis.com/auth/firebase.messaging")
                .containsEntry("aud", TestSupport.base(wireMock) + "/token")
                .doesNotContainValue("https://oauth2.googleapis.com/token")
                .containsEntry("iat", clock.instant().getEpochSecond());
        assertThat(((Number) jwt.get("claims").get("exp")).longValue())
                .isEqualTo(clock.instant().getEpochSecond() + 3600);
    }

    @Test
    @SuppressWarnings("unchecked")
    void anExplicitCollapseKeyGoesToFcmForAndroidAndForApns() {
        provider().send(messageWithCollapseKey("order-4711", TOKEN), TOKEN, budget());

        LoggedRequest send =
                wireMock.findAll(postRequestedFor(urlEqualTo(SEND))).get(0);
        Map<String, Object> message =
                (Map<String, Object>) Json.readObject(send.getBodyAsString()).get("message");
        assertThat((Map<String, Object>) message.get("android")).containsOnly(Map.entry("collapse_key", "order-4711"));
        assertThat((Map<String, Object>) message.get("apns"))
                .isEqualTo(Map.of("headers", Map.of("apns-collapse-id", "order-4711")));
    }

    @Test
    void reusesTheAccessTokenUntilAMinuteBeforeItExpires() {
        PushProvider provider = provider();
        provider.send(message(TOKEN), TOKEN, budget());
        clock.advance(Duration.ofSeconds(3600 - 61));
        provider.send(message(TOKEN), TOKEN, budget());
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/token")))).hasSize(1);

        tokenEndpointAnswers("ya29.second", 3600);
        clock.advance(Duration.ofSeconds(2));
        provider.send(message(TOKEN), TOKEN, budget());

        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/token")))).hasSize(2);
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND))).get(2).getHeader("Authorization"))
                .isEqualTo("Bearer ya29.second");
    }

    @Test
    void anUnregisteredTokenIsAnInvalidTokenResult() {
        stubSendError(
                404,
                "{\"error\":{\"code\":404,\"message\":\"Requested entity was not found.\","
                        + "\"status\":\"NOT_FOUND\",\"details\":[{\"@type\":\"type.googleapis.com/google.firebase.fcm.v1.FcmError\","
                        + "\"errorCode\":\"UNREGISTERED\"}]}}");

        TokenResult result = provider().send(message(TOKEN), TOKEN, budget());

        assertThat(result.status()).isEqualTo(TokenResult.Status.INVALID_TOKEN);
        assertThat(result.errorCode()).isEqualTo("UNREGISTERED");
        assertThat(result.token()).isEqualTo(TOKEN);
    }

    @Test
    void invalidArgumentForTheTokenFieldIsAnInvalidTokenResult() {
        stubSendError(
                400,
                "{\"error\":{\"code\":400,\"message\":\"The registration token is not a valid FCM registration"
                        + " token\",\"status\":\"INVALID_ARGUMENT\",\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.BadRequest\","
                        + "\"fieldViolations\":[{\"field\":\"message.token\",\"description\":\"Invalid registration token\"}]},"
                        + "{\"@type\":\"type.googleapis.com/google.firebase.fcm.v1.FcmError\",\"errorCode\":\"INVALID_ARGUMENT\"}]}}");

        TokenResult result = provider().send(message(TOKEN), TOKEN, budget());

        assertThat(result.status()).isEqualTo(TokenResult.Status.INVALID_TOKEN);
        assertThat(result.errorCode()).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void invalidArgumentForThePayloadFailsTheCall() {
        stubSendError(
                400,
                "{\"error\":{\"code\":400,\"message\":\"Invalid value at 'message.data'\","
                        + "\"status\":\"INVALID_ARGUMENT\",\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.BadRequest\","
                        + "\"fieldViolations\":[{\"field\":\"message.data[0].value\",\"description\":\"bad\"}]}]}}");

        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(PushSendException.class, e -> {
                    assertThat(e.isRetryable()).isFalse();
                    assertThat(e.getHttpStatus()).isEqualTo(400);
                    assertThat(e.getMessage())
                            .contains("INVALID_ARGUMENT")
                            .doesNotContain(TOKEN)
                            .doesNotContain("Invalid value at")
                            .doesNotContain("message.data");
                });
    }

    @Test
    void anAccessTokenRejectedWith401IsRenewedOnce() {
        wireMock.stubFor(post(urlEqualTo(SEND))
                .withHeader("Authorization", equalTo("Bearer ya29.first"))
                .willReturn(aResponse().withStatus(401).withBody("{\"error\":{\"status\":\"UNAUTHENTICATED\"}}")));
        tokenEndpointAnswers("ya29.first", 3600);
        PushProvider provider = provider();
        // the second grant yields another token, which the send endpoint accepts
        wireMock.stubFor(post(urlEqualTo("/token"))
                .inScenario("grants")
                .whenScenarioStateIs("Started")
                .willSetStateTo("renewed")
                .willReturn(
                        aResponse().withStatus(200).withBody("{\"access_token\":\"ya29.first\",\"expires_in\":3600}")));
        wireMock.stubFor(post(urlEqualTo("/token"))
                .inScenario("grants")
                .whenScenarioStateIs("renewed")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"access_token\":\"ya29.renewed\",\"expires_in\":3600}")));
        wireMock.stubFor(post(urlEqualTo(SEND))
                .withHeader("Authorization", equalTo("Bearer ya29.renewed"))
                .willReturn(aResponse().withStatus(200).withBody("{\"name\":\"projects/p/messages/9\"}")));

        TokenResult result = provider.send(message(TOKEN), TOKEN, budget());

        assertThat(result.status()).isEqualTo(TokenResult.Status.SENT);
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/token")))).hasSize(2);
    }

    @Test
    void a401AfterTheRenewalFailsWithoutRetryingForever() {
        stubSendError(401, "{\"error\":{\"status\":\"UNAUTHENTICATED\",\"message\":\"expired\"}}");

        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(PushSendException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(401);
                    assertThat(e.isRetryable()).isFalse();
                });
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND)))).hasSize(2);
    }

    @Test
    void aRateLimitIsWaitedForWithinMaxRetryWaitAndThenSucceeds() {
        wireMock.stubFor(post(urlEqualTo(SEND))
                .inScenario("limit")
                .whenScenarioStateIs("Started")
                .willSetStateTo("open")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "30")
                        .withBody("{}")));
        wireMock.stubFor(post(urlEqualTo(SEND))
                .inScenario("limit")
                .whenScenarioStateIs("open")
                .willReturn(aResponse().withStatus(200).withBody("{\"name\":\"projects/p/messages/1\"}")));

        TokenResult result = provider().send(message(TOKEN), TOKEN, budget());

        assertThat(result.status()).isEqualTo(TokenResult.Status.SENT);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(30));
    }

    @Test
    void aRetryAfterOneSecondAboveMaxRetryWaitFailsAtOnceWithoutWaiting() {
        wireMock.stubFor(post(urlEqualTo(SEND))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "31")
                        .withBody("{}")));

        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(PushSendException.class, e -> {
                    assertThat(e.isRetryable()).isTrue();
                    assertThat(e.getHttpStatus()).isEqualTo(429);
                    assertThat(e.getMessage()).contains("31 s").contains("max-retry-wait of 30 s");
                });
        assertThat(sleeper.waits()).isEmpty();
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND)))).hasSize(1);
    }

    @Test
    void aHugeRetryAfterIsCappedAndRefused() {
        wireMock.stubFor(post(urlEqualTo(SEND))
                .willReturn(aResponse()
                        .withStatus(503)
                        .withHeader("Retry-After", "99999999999")
                        .withBody("{}")));

        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(
                        PushSendException.class, e -> assertThat(e.getMessage()).contains("86400 s"));
    }

    @Test
    void serverErrorsAreRetriedWithBackoffUpToMaxAttemptsThenFailRetryable() {
        wireMock.stubFor(
                post(urlEqualTo(SEND)).willReturn(aResponse().withStatus(503).withBody("{}")));

        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(PushSendException.class, e -> {
                    assertThat(e.isRetryable()).isTrue();
                    assertThat(e.getHttpStatus()).isEqualTo(503);
                    assertThat(e.getMessage()).contains("after 3 attempt(s)");
                });
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND)))).hasSize(3);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2));
    }

    @Test
    void aWaitThatWouldOutlastMaxCallDurationFailsTheCall() {
        wireMock.stubFor(post(urlEqualTo(SEND))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "5")
                        .withBody("{}")));
        PushProvider provider = provider(config -> {
            config.setRequestTimeout(Duration.ofSeconds(1));
            config.setMaxCallDuration(Duration.ofSeconds(2));
        });

        assertThatThrownBy(() -> provider.send(message(TOKEN), TOKEN, CallBudget.starting(Duration.ofSeconds(2))))
                .isInstanceOfSatisfying(
                        PushSendException.class, e -> assertThat(e.getMessage()).contains("max-call-duration"));
    }

    @Test
    void aStalledAnswerFailsWithinTheRequestTimeout() {
        wireMock.stubFor(post(urlEqualTo(SEND))
                .willReturn(aResponse().withStatus(200).withFixedDelay(6000).withBody("{}")));
        PushProvider provider = provider(config -> config.setRequestTimeout(Duration.ofMillis(500)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> provider.send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(
                        PushSendException.class,
                        e -> assertThat(e.isRetryable()).isTrue());
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void aBodyThatStallsAfterTheHeadersFailsWithinTheRequestTimeout() {
        wireMock.stubFor(post(urlEqualTo(SEND))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"name\":\"projects/p/messages/1\"}")
                        .withChunkedDribbleDelay(5, 8000)));
        PushProvider provider = provider(config -> config.setRequestTimeout(Duration.ofMillis(500)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> provider.send(message(TOKEN), TOKEN, budget())).isInstanceOf(PushSendException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void anAnswerOneByteOverTheCapFailsAndOneAtTheCapIsRead() {
        String padded = "{\"name\":\"projects/p/messages/1\"}";
        String atCap = padded + " ".repeat(Http.MAX_BODY_BYTES - padded.length());
        wireMock.stubFor(
                post(urlEqualTo(SEND)).willReturn(aResponse().withStatus(200).withBody(atCap)));
        assertThat(provider().send(message(TOKEN), TOKEN, budget()).messageId()).isEqualTo("projects/p/messages/1");

        wireMock.stubFor(
                post(urlEqualTo(SEND)).willReturn(aResponse().withStatus(200).withBody(atCap + " ")));
        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(PushSendException.class, e -> {
                    assertThat(e.isRetryable()).isFalse();
                    assertThat(e.getMessage()).contains("larger than " + Http.MAX_BODY_BYTES);
                });
    }

    @Test
    void aConfirmedSendWhoseAnswerCannotBeReadStillCountsAsSentWithoutAMessageId() {
        wireMock.stubFor(
                post(urlEqualTo(SEND)).willReturn(aResponse().withStatus(200).withBody("accepted")));

        TokenResult result = provider().send(message(TOKEN), TOKEN, budget());

        assertThat(result.status()).isEqualTo(TokenResult.Status.SENT);
        assertThat(result.messageId()).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"access_token\":\"ya29.secret-token\"}",
                "{\"access_token\":\"ya29.secret-token\",\"expires_in\":0}",
                "{\"access_token\":\"ya29.secret-token\",\"expires_in\":-5}",
                "{\"access_token\":\"ya29.secret-token\",\"expires_in\":\"3600\"}"
            })
    void anOAuthAnswerWithoutAPositiveExpiresInFailsWithoutTheToken(String answer) {
        wireMock.stubFor(post(urlEqualTo("/token"))
                .willReturn(aResponse().withStatus(200).withBody(answer)));

        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(PushSendException.class, e -> {
                    assertThat(e.isRetryable()).isFalse();
                    assertThat(e.getMessage())
                            .isEqualTo("The OAuth2 token answer for push provider configuration 'fcm'"
                                    + " has no positive expires_in")
                            .doesNotContain("ya29");
                });
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND)))).isEmpty();
    }

    @Test
    void aRejectedOAuthRequestFailsWithoutKeyMaterial() {
        wireMock.stubFor(post(urlEqualTo("/token"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withBody("{\"error\":\"invalid_grant\",\"error_description\":\"Invalid JWT Signature.\"}")));

        assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                .isInstanceOfSatisfying(PushSendException.class, e -> {
                    assertThat(e.isRetryable()).isFalse();
                    assertThat(e.getMessage())
                            .contains("OAuth2 token request")
                            .contains("invalid_grant")
                            .doesNotContain("BEGIN PRIVATE KEY")
                            .doesNotContain("assertion");
                });
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND)))).isEmpty();
    }

    @Test
    void theTokenUriOfTheKeyFileMustBeOnTheGoogleOauthHost() {
        for (String uri : List.of(
                "https://evil.example.com/token",
                "http://oauth2.googleapis.com/token",
                "https://oauth2.googleapis.com@evil.example.com/token",
                "https://oauth2.googleapis.com.evil.example.com/token",
                "https://oauth2.googleapis.com:8443/token")) {
            PushProviderConfig config = TestSupport.fcm(null);
            config.setServiceAccountJson(TestSupport.serviceAccountJson(uri));
            assertThatThrownBy(() -> PushProviders.create("fcm", config, clock, sleeper))
                    .as(uri)
                    .isInstanceOf(PushNotificationsException.class)
                    .hasMessageContaining("token_uri")
                    .hasMessageContaining("oauth2.googleapis.com");
        }
    }

    @Test
    void withoutATestBaseUrlTheHostsAreGoogles() {
        PushProviderConfig config = TestSupport.fcm(null);
        FcmProvider provider = new FcmProvider("fcm", config, clock, sleeper);

        assertThat(provider.sendEndpoint())
                .isEqualTo("https://fcm.googleapis.com/v1/projects/test-project/messages:send");
        assertThat(provider.tokenEndpoint()).isEqualTo("https://oauth2.googleapis.com/token");
    }

    @Test
    void aServiceAccountThatIsNotUsableStopsTheStartupWithoutQuotingIt() {
        PushProviderConfig config = TestSupport.fcm(null);
        config.setServiceAccountJson("{\"type\":\"service_account\",\"private_key\":\"super-secret-material\"}");

        assertThatThrownBy(() -> PushProviders.create("fcm", config, clock, sleeper))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("'fcm'")
                .hasMessageContaining("client_email")
                .hasMessageNotContaining("super-secret-material");

        config.setServiceAccountJson("not json {super-secret-material");
        assertThatThrownBy(() -> PushProviders.create("fcm", config, clock, sleeper))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("not a JSON object")
                .hasMessageNotContaining("super-secret-material");

        config.setServiceAccountJson(
                TestSupport.serviceAccountJson(null).replace("BEGIN PRIVATE KEY", "BEGIN RSA PRIVATE KEY"));
        assertThatThrownBy(() -> PushProviders.create("fcm", config, clock, sleeper))
                .hasMessageContaining("PKCS #8");
    }

    @Test
    void reservedDataKeysAndOversizedPayloadsAreRefusedBeforeAnyRequest() {
        PushProvider provider = provider();
        for (String key : List.of("from", "notification", "message_type", "google.foo", "gcm.bar")) {
            PushMessage reserved = new PushMessage(null, null, null, "b", Map.of(key, "v"), List.of(TOKEN), null);
            assertThatThrownBy(() -> provider.validate(reserved))
                    .isInstanceOf(PushNotificationsException.class)
                    .hasMessageContaining("'" + key + "'");
        }
        PushMessage big = new PushMessage(null, null, null, "b", Map.of("k", "x".repeat(4100)), List.of(TOKEN), null);
        assertThatThrownBy(() -> provider.validate(big)).hasMessageContaining("FCM limit of 4096");
        assertThat(wireMock.getAllServeEvents()).isEmpty();
    }

    @Test
    void aRedirectFromTheSendEndpointIsNeverFollowed() {
        WireMockServer elsewhere = TestSupport.wireMock();
        try {
            elsewhere.stubFor(
                    any(anyUrl()).willReturn(aResponse().withStatus(200).withBody("{\"name\":\"x\"}")));
            wireMock.stubFor(post(urlEqualTo(SEND))
                    .willReturn(
                            aResponse().withStatus(302).withHeader("Location", TestSupport.base(elsewhere) + SEND)));

            assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                    .isInstanceOfSatisfying(PushSendException.class, e -> {
                        assertThat(e.getHttpStatus()).isEqualTo(302);
                        assertThat(e.isRetryable()).isFalse();
                    });
            assertThat(elsewhere.getAllServeEvents())
                    .as("the Location host is never contacted")
                    .isEmpty();
        } finally {
            elsewhere.stop();
        }
    }

    @Test
    void aRedirectFromTheTokenEndpointIsNeverFollowedSoTheAssertionStaysWhereItWasSent() {
        WireMockServer elsewhere = TestSupport.wireMock();
        try {
            elsewhere.stubFor(
                    any(anyUrl()).willReturn(aResponse().withStatus(200).withBody("{}")));
            wireMock.stubFor(post(urlEqualTo("/token"))
                    .willReturn(aResponse()
                            .withStatus(307)
                            .withHeader("Location", TestSupport.base(elsewhere) + "/token")));

            assertThatThrownBy(() -> provider().send(message(TOKEN), TOKEN, budget()))
                    .isInstanceOfSatisfying(PushSendException.class, e -> {
                        assertThat(e.getHttpStatus()).isEqualTo(307);
                        assertThat(e.getMessage()).doesNotContain("assertion");
                    });
            assertThat(elsewhere.getAllServeEvents()).isEmpty();
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND)))).isEmpty();
        } finally {
            elsewhere.stop();
        }
    }

    @Test
    void severalThreadsSendingThroughOneProviderFetchTheAccessTokenOnce() throws Exception {
        wireMock.stubFor(post(urlEqualTo("/token"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withFixedDelay(300)
                        .withBody("{\"access_token\":\"ya29.shared\",\"expires_in\":3600}")));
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

        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/token")))).hasSize(1);
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND)))).hasSize(threads);
    }

    @Test
    void aCallWaitingForAStalledTokenRefreshFailsWithinItsOwnBudget() throws Exception {
        wireMock.stubFor(post(urlEqualTo("/token"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withFixedDelay(3000)
                        .withBody("{\"access_token\":\"ya29.slow\",\"expires_in\":3600}")));
        PushProvider provider = provider();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<TokenResult> refreshing = pool.submit(() -> provider.send(message(TOKEN), TOKEN, budget()));
            awaitTokenRequest();

            long start = System.nanoTime();
            assertThatThrownBy(() -> provider.send(message(TOKEN), TOKEN, CallBudget.starting(Duration.ofMillis(600))))
                    .isInstanceOfSatisfying(PushSendException.class, e -> {
                        assertThat(e.isRetryable()).isTrue();
                        assertThat(e.getMessage()).contains("Timed out waiting").contains("OAuth2 access token");
                    });
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));

            assertThat(refreshing.get(30, TimeUnit.SECONDS).status()).isEqualTo(TokenResult.Status.SENT);
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/token")))).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void secretsAreCleanedFromQuotedTextEvenWhenTheyHoldLineBreaks() {
        PushProviderConfig config = TestSupport.fcm(null);
        Http http = new Http("fcm", "fcm", config, clock, sleeper, java.net.http.HttpClient.Version.HTTP_1_1);
        String pem = TestSupport.pem(TestSupport.RSA.getPrivate());

        assertThat(http.quote("bad key " + pem + " given"))
                .isEqualTo("bad key *** given")
                .doesNotContain("MII");
        assertThat(http.quote("quoted " + Json.write(pem))).doesNotContain("MII");
    }

    /** Waits until the stub has the OAuth2 request in hand (it answers it only after its fixed delay). */
    private static void awaitTokenRequest() {
        org.awaitility.Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .pollInterval(Duration.ofMillis(20))
                .alias("the token request reaches the stub")
                .until(() -> !wireMock.getAllServeEvents().isEmpty());
    }

    private void stubSendError(int status, String body) {
        wireMock.stubFor(
                post(urlEqualTo(SEND)).willReturn(aResponse().withStatus(status).withBody(body)));
    }

    private static Map<String, String> form(String body) {
        Map<String, String> fields = new java.util.LinkedHashMap<>();
        for (String pair : body.split("&")) {
            int equals = pair.indexOf('=');
            fields.put(
                    URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
        }
        return fields;
    }

    private void rateLimitedOnceWith(String retryAfter) {
        wireMock.resetAll();
        tokenEndpointAnswers("ya29.first", 3600);
        wireMock.stubFor(post(urlEqualTo(SEND))
                .inScenario("date")
                .whenScenarioStateIs("Started")
                .willSetStateTo("open")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", retryAfter)
                        .withBody("{}")));
        wireMock.stubFor(post(urlEqualTo(SEND))
                .inScenario("date")
                .whenScenarioStateIs("open")
                .willReturn(aResponse().withStatus(200).withBody("{\"name\":\"projects/p/messages/1\"}")));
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
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND)))).hasSize(1);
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
