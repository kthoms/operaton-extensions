/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.github.kthoms.operaton.connector.pushnotifications.TestSupport.MutableClock;
import io.github.kthoms.operaton.connector.pushnotifications.TestSupport.RecordingSleeper;
import io.github.kthoms.operaton.connector.pushnotifications.internal.Json;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The call over several tokens, with real providers against protocol-level stubs. */
class PushSenderTest {

    static final String SEND = "/v1/projects/" + TestSupport.PROJECT + "/messages:send";
    static WireMockServer wireMock;

    final RecordingSleeper sleeper = new RecordingSleeper();
    PushSender sender;

    @BeforeAll
    static void start() {
        wireMock = TestSupport.wireMock();
    }

    @AfterAll
    static void stop() {
        wireMock.stop();
    }

    @BeforeEach
    void setUp() {
        wireMock.resetAll();
        wireMock.stubFor(post(urlEqualTo("/token"))
                .willReturn(aResponse().withStatus(200).withBody("{\"access_token\":\"ya29.t\",\"expires_in\":3600}")));
        Map<String, PushProviderConfig> configs = new LinkedHashMap<>();
        configs.put("fcm", TestSupport.fcm(TestSupport.base(wireMock)));
        configs.put("apns", TestSupport.apns(TestSupport.base(wireMock)));
        sender = new PushSender(new PushRegistry(configs, null, new MutableClock(), sleeper));
    }

    static MappingBuilder sendTo(String token) {
        return post(urlEqualTo(SEND)).withRequestBody(matchingJsonPath("$.message[?(@.token == '" + token + "')]"));
    }

    static void accepted(String token) {
        wireMock.stubFor(sendTo(token)
                .willReturn(aResponse().withStatus(200).withBody("{\"name\":\"projects/p/messages/" + token + "\"}")));
    }

    static void unregistered(String token) {
        wireMock.stubFor(sendTo(token)
                .willReturn(aResponse()
                        .withStatus(404)
                        .withBody("{\"error\":{\"status\":\"NOT_FOUND\",\"details\":[{\"@type\":\"type.googleapis.com/"
                                + "google.firebase.fcm.v1.FcmError\",\"errorCode\":\"UNREGISTERED\"}]}}")));
    }

    static PushMessage message(String... tokens) {
        return new PushMessage("fcm", null, "Shipped", "On its way", Map.of(), List.of(tokens), null);
    }

    @Test
    void invalidTokensAreReturnedAsResultsAndTheRestIsSent() {
        accepted("t1");
        unregistered("t2");
        accepted("t3");

        PushSender.Dispatch dispatch = sender.send(message("t1", "t2", "t3"));

        assertThat(dispatch.config()).isEqualTo("fcm");
        assertThat(dispatch.provider()).isEqualTo("fcm");
        assertThat(dispatch.results())
                .extracting(TokenResult::token, TokenResult::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("t1", TokenResult.Status.SENT),
                        org.assertj.core.groups.Tuple.tuple("t2", TokenResult.Status.INVALID_TOKEN),
                        org.assertj.core.groups.Tuple.tuple("t3", TokenResult.Status.SENT));
        Map<String, Object> values = dispatch.toMap();
        assertThat(values)
                .containsEntry("sentCount", 2)
                .containsEntry("invalidCount", 1)
                .containsEntry("failedCount", 0)
                .containsEntry("invalidTokens", List.of("t2"))
                .containsEntry("failedTokens", List.of());
        assertThat(values.get("results")).isInstanceOf(java.util.ArrayList.class);
    }

    @Test
    void aCallWhoseTokensAreAllInvalidReturnsInsteadOfFailing() {
        unregistered("t1");
        unregistered("t2");

        PushSender.Dispatch dispatch = sender.send(message("t1", "t2"));

        assertThat(dispatch.tokens(TokenResult.Status.INVALID_TOKEN)).containsExactly("t1", "t2");
        assertThat(dispatch.tokens(TokenResult.Status.SENT)).isEmpty();
    }

    @Test
    void aFailureBeforeAnyTokenWasAcceptedFailsTheCallAndSendsNothingMore() {
        wireMock.stubFor(sendTo("t1").willReturn(aResponse().withStatus(503).withBody("{}")));
        accepted("t2");

        assertThatThrownBy(() -> sender.send(message("t1", "t2")))
                .isInstanceOfSatisfying(
                        PushSendException.class,
                        e -> assertThat(e.isRetryable()).isTrue());
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND))))
                .as("t2 is not attempted: the retry of the job sends both")
                .hasSize(3);
    }

    @Test
    void aFailureAfterATokenWasAcceptedIsReportedPerTokenInsteadOfFailingTheJob() {
        accepted("t1");
        wireMock.stubFor(sendTo("t2").willReturn(aResponse().withStatus(503).withBody("{}")));
        accepted("t3");

        PushSender.Dispatch dispatch = sender.send(message("t1", "t2", "t3"));

        assertThat(dispatch.results())
                .extracting(TokenResult::token, TokenResult::status, TokenResult::retryable)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("t1", TokenResult.Status.SENT, false),
                        org.assertj.core.groups.Tuple.tuple("t2", TokenResult.Status.FAILED, true),
                        org.assertj.core.groups.Tuple.tuple("t3", TokenResult.Status.NOT_ATTEMPTED, true));
        assertThat(dispatch.results().get(1).errorCode()).isEqualTo("HTTP_503");
        assertThat(dispatch.toMap()).containsEntry("failedCount", 2).containsEntry("failedTokens", List.of("t2", "t3"));
        // t1 once, t2 three attempts (max-attempts), t3 never
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND)))).hasSize(1 + 3);
    }

    @Test
    void noCollapseKeyIsSetUnlessTheMessageCarriesOne() {
        accepted("t1");

        sender.send(message("t1"));
        sender.send(new PushMessage("fcm", null, "x", "y", Map.of(), List.of("t1"), "order-4711"));

        List<LoggedRequest> requests = wireMock.findAll(postRequestedFor(urlEqualTo(SEND)));
        assertThat(message(requests.get(0))).doesNotContainKeys("android", "apns");
        assertThat(message(requests.get(1)))
                .containsKeys("android", "apns")
                .extractingByKey("android")
                .isEqualTo(Map.of("collapse_key", "order-4711"));
    }

    @Test
    void theSameMessageGoesToApnsWithTheProviderSelectedByName() {
        wireMock.stubFor(post(urlEqualTo("/3/device/" + TestSupport.APNS_TOKEN))
                .willReturn(aResponse().withStatus(200).withHeader("apns-id", "id-1")));

        PushSender.Dispatch dispatch = sender.send(new PushMessage(
                null, "apns", "Shipped", "On its way", Map.of(), List.of(TestSupport.APNS_TOKEN), null));

        assertThat(dispatch.provider()).isEqualTo("apns");
        assertThat(dispatch.results().get(0).messageId()).isEqualTo("id-1");
    }

    @Test
    void anInvalidTokenFollowedByAProviderFailureStillFailsTheJobBecauseNothingWasAccepted() {
        unregistered("t1");
        wireMock.stubFor(sendTo("t2").willReturn(aResponse().withStatus(503).withBody("{}")));

        assertThatThrownBy(() -> sender.send(message("t1", "t2")))
                .isInstanceOfSatisfying(
                        PushSendException.class,
                        e -> assertThat(e.isRetryable()).isTrue());
        // t1 once (nobody was notified, so the retry may ask again), t2 three attempts
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND)))).hasSize(1 + 3);
    }

    @Test
    void aRuntimeExceptionAfterAnAcceptedTokenIsReportedPerTokenNotThrown() {
        accepted("t1");
        // the failing token's 503 makes the provider wait: this sleeper fails the way a signing failure would
        RuntimeException injected = new IllegalStateException("injected failure");
        Sleeper failing = duration -> {
            throw injected;
        };
        Map<String, PushProviderConfig> configs = new LinkedHashMap<>();
        configs.put("fcm", TestSupport.fcm(TestSupport.base(wireMock)));
        PushSender failingSender = new PushSender(new PushRegistry(configs, null, new MutableClock(), failing));
        wireMock.stubFor(sendTo("t2").willReturn(aResponse().withStatus(503).withBody("{}")));

        PushSender.Dispatch dispatch = failingSender.send(message("t1", "t2", "t3"));

        assertThat(dispatch.results())
                .extracting(TokenResult::token, TokenResult::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("t1", TokenResult.Status.SENT),
                        org.assertj.core.groups.Tuple.tuple("t2", TokenResult.Status.FAILED),
                        org.assertj.core.groups.Tuple.tuple("t3", TokenResult.Status.NOT_ATTEMPTED));
        assertThat(dispatch.results().get(1).errorCode()).isEqualTo("ERROR");
        assertThat(dispatch.results().get(1).errorMessage()).contains("IllegalStateException");
        assertThat(dispatch.toMap()).containsEntry("failedCount", 2).containsEntry("sentCount", 1);
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(SEND))))
                .as("t1 once, t2 once (the failure came while waiting to retry), t3 never")
                .hasSize(2);
    }

    @Test
    void aRuntimeExceptionBeforeAnyAcceptedTokenFailsTheCall() {
        Sleeper failing = duration -> {
            throw new IllegalStateException("injected failure");
        };
        Map<String, PushProviderConfig> configs = new LinkedHashMap<>();
        configs.put("fcm", TestSupport.fcm(TestSupport.base(wireMock)));
        PushSender failingSender = new PushSender(new PushRegistry(configs, null, new MutableClock(), failing));
        wireMock.stubFor(sendTo("t1").willReturn(aResponse().withStatus(503).withBody("{}")));
        accepted("t2");

        assertThatThrownBy(() -> failingSender.send(message("t1", "t2")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("injected failure");
    }

    @Test
    void theCallBudgetRunningOutAfterAnAcceptedTokenIsReportedPerToken() {
        Map<String, PushProviderConfig> configs = new LinkedHashMap<>();
        PushProviderConfig fcm = TestSupport.fcm(TestSupport.base(wireMock));
        fcm.setRequestTimeout(Duration.ofSeconds(1));
        fcm.setMaxCallDuration(Duration.ofSeconds(1));
        configs.put("fcm", fcm);
        PushSender shortSender = new PushSender(new PushRegistry(configs, null, new MutableClock(), sleeper));
        wireMock.stubFor(sendTo("t1")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withFixedDelay(500)
                        .withBody("{\"name\":\"projects/p/messages/t1\"}")));
        wireMock.stubFor(sendTo("t2").willReturn(aResponse().withStatus(200).withFixedDelay(5000)));
        accepted("t3");

        long start = System.nanoTime();
        PushSender.Dispatch dispatch = shortSender.send(message("t1", "t2", "t3"));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
        assertThat(dispatch.results())
                .extracting(TokenResult::token, TokenResult::status, TokenResult::retryable)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("t1", TokenResult.Status.SENT, false),
                        org.assertj.core.groups.Tuple.tuple("t2", TokenResult.Status.FAILED, true),
                        org.assertj.core.groups.Tuple.tuple("t3", TokenResult.Status.NOT_ATTEMPTED, true));
        wireMock.verify(
                0,
                postRequestedFor(urlEqualTo(SEND)).withRequestBody(matchingJsonPath("$.message[?(@.token == 't3')]")));
    }

    @Test
    void aMessageOverTheProviderLimitFailsBeforeAnyRequest() {
        PushMessage big = new PushMessage("fcm", null, null, "b", Map.of("k", "x".repeat(4100)), List.of("t1"), null);

        assertThatThrownBy(() -> sender.send(big)).isInstanceOf(PushNotificationsException.class);
        assertThat(wireMock.getAllServeEvents()).isEmpty();
    }

    private static Map<String, Object> message(LoggedRequest request) {
        @SuppressWarnings("unchecked")
        Map<String, Object> message =
                (Map<String, Object>) Json.readObject(request.getBodyAsString()).get("message");
        return message;
    }
}
