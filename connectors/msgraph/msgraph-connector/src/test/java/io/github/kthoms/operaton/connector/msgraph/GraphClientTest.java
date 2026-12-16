/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Retry, throttling, token renewal and error mapping of {@link GraphClient}. The 429 body is the
 * sample of https://learn.microsoft.com/en-us/graph/throttling#sample-response ; error bodies follow
 * https://learn.microsoft.com/en-us/graph/errors .
 */
class GraphClientTest {

    private static final String THROTTLED =
            "{\"error\":{\"code\":\"TooManyRequests\",\"innerError\":{\"code\":\"429\",\"date\":\"2020-08-18T12:51:51\","
                    + "\"message\":\"Please retry after\",\"request-id\":\"94fb3b52-452a-4535-a601-69e0a90e3aa2\","
                    + "\"status\":\"429\"},\"message\":\"Please retry again later.\"}}";

    private final List<Duration> slept = new ArrayList<>();
    private GraphAccountConfig config;
    private GraphClient client;

    @BeforeEach
    void setUp() {
        GraphStub.reset();
        config = GraphStub.app();
        config.setMaxRetries(3);
        client = clientFor(config);
    }

    private GraphClient clientFor(GraphAccountConfig config) {
        return new GraphAccountRegistry(Map.of("app", config), null, slept::add, Clock.systemUTC()).account("app");
    }

    @Test
    void everyCallCarriesTheBearerToken() {
        GraphStub.SERVER.stubFor(
                get(urlEqualTo("/v1.0/ping")).willReturn(aResponse().withBody("{}")));
        client.get("/ping", Map.of());
        GraphStub.SERVER.verify(getRequestedFor(urlEqualTo("/v1.0/ping"))
                .withHeader("Authorization", equalTo("Bearer " + GraphStub.TOKEN)));
    }

    @Test
    void throttlingIsRetriedAfterTheWaitTheServiceAsksFor() {
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .inScenario("throttle")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "10")
                        .withBody(THROTTLED))
                .willSetStateTo("second"));
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .inScenario("throttle")
                .whenScenarioStateIs("second")
                .willReturn(aResponse().withBody("{\"ok\":true}")));

        assertThat(client.get("/ping", Map.of()).json()).containsEntry("ok", true);
        assertThat(slept).containsExactly(Duration.ofSeconds(10));
    }

    @Test
    void withoutRetryAfterTheDelayDoublesPerRetry() {
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .willReturn(aResponse().withStatus(429).withBody(THROTTLED)));
        config.setRetryDelay(Duration.ofSeconds(2));
        GraphClient slow = clientFor(config);

        assertThatThrownBy(() -> slow.get("/ping", Map.of()))
                .isInstanceOfSatisfying(GraphApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(429);
                    assertThat(e.getGraphCode()).isEqualTo("TooManyRequests");
                    assertThat(e.getRequestId()).isEqualTo("94fb3b52-452a-4535-a601-69e0a90e3aa2");
                    assertThat(e.bpmnErrorCode()).isNull();
                })
                .hasMessageContaining("HTTP 429 TooManyRequests")
                .hasMessageNotContaining("Please retry again later");
        assertThat(slept).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(4), Duration.ofSeconds(8));
        GraphStub.SERVER.verify(4, getRequestedFor(urlEqualTo("/v1.0/ping")));
    }

    @Test
    void aWaitAboveMaxRetryWaitFailsInsteadOfWaiting() {
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "600")
                        .withBody(THROTTLED)));
        assertThatThrownBy(() -> client.get("/ping", Map.of()))
                .isInstanceOfSatisfying(
                        GraphApiException.class,
                        e -> assertThat(e.getRetryAfter()).isEqualTo(Duration.ofMinutes(10)));
        assertThat(slept).isEmpty();
        GraphStub.SERVER.verify(1, getRequestedFor(urlEqualTo("/v1.0/ping")));
    }

    @ParameterizedTest(name = "Retry-After {0}s with max-retry-wait 5s: waited out {1}")
    @CsvSource({"4, true", "5, true", "6, false", "60, false"})
    void aWaitAtMaxRetryWaitIsServedAndOneSecondAboveFailsAtOnce(int retryAfter, boolean waitedOut) {
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .inScenario("boundary")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", Integer.toString(retryAfter))
                        .withBody(THROTTLED))
                .willSetStateTo("ok"));
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .inScenario("boundary")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse().withBody("{}")));
        config.setMaxRetryWait(Duration.ofSeconds(5));
        GraphClient limited = clientFor(config);

        if (waitedOut) {
            limited.get("/ping", Map.of());
            assertThat(slept).containsExactly(Duration.ofSeconds(retryAfter));
        } else {
            assertThatThrownBy(() -> limited.get("/ping", Map.of()))
                    .isInstanceOfSatisfying(
                            GraphApiException.class,
                            e -> assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(retryAfter)));
            assertThat(slept).isEmpty();
            GraphStub.SERVER.verify(1, getRequestedFor(urlEqualTo("/v1.0/ping")));
        }
    }

    @ParameterizedTest(name = "max-call-duration {0}s, request-timeout 5s, Retry-After 6s: {1} wait(s)")
    @CsvSource({"10, 0", "13, 1", "16, 1", "19, 2"})
    void aRetryStartsOnlyWhenItCanFinishInsideMaxCallDuration(int maxCallSeconds, int expectedWaits) {
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "6")
                        .withBody(THROTTLED)));
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxRetryWait(Duration.ofSeconds(30));
        config.setMaxRetries(10);
        config.setMaxCallDuration(Duration.ofSeconds(maxCallSeconds));
        GraphClient bounded = clientFor(config);

        assertThatThrownBy(() -> bounded.get("/ping", Map.of())).isInstanceOf(GraphApiException.class);

        // each retry adds 6s of waiting and needs one more request-timeout (5s) to be able to finish; the real time of
        // the attempts (a few ms) is why the limits sit two seconds above the sums 11, 17
        assertThat(slept).hasSize(expectedWaits).allMatch(wait -> wait.equals(Duration.ofSeconds(6)));
        GraphStub.SERVER.verify(expectedWaits + 1, getRequestedFor(urlEqualTo("/v1.0/ping")));
    }

    @Test
    void theTokenRequestSharesTheMaxCallDurationOfTheCall() {
        // the token request is throttled once (Retry-After 6 s), then the Graph request is throttled as well: the call
        // has 12 s and request-timeout is 5 s, so after the 6 s spent on the token the request may not wait again
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .inScenario("token")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "6"))
                .willSetStateTo("ok"));
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .inScenario("token")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse()
                        .withBody("{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"t\"}")));
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "6")
                        .withBody(THROTTLED)));
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxRetryWait(Duration.ofSeconds(30));
        config.setMaxRetries(10);
        config.setMaxCallDuration(Duration.ofSeconds(13));
        GraphClient bounded = clientFor(config);

        assertThatThrownBy(() -> bounded.get("/ping", Map.of())).isInstanceOf(GraphApiException.class);

        assertThat(slept).containsExactly(Duration.ofSeconds(6)); // the token's wait only
        GraphStub.SERVER.verify(1, getRequestedFor(urlEqualTo("/v1.0/ping")));
    }

    @Test
    void serviceUnavailableIsRetriedForReadsButNotForPost() {
        // Graph documents 429 as "the request failed"; nothing says a 503 request was not executed
        GraphStub.SERVER.stubFor(
                post(urlEqualTo("/v1.0/things")).willReturn(aResponse().withStatus(503)));
        assertThatThrownBy(() -> client.post("/things", Map.of("a", "b")))
                .isInstanceOfSatisfying(
                        GraphApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(503));
        GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo("/v1.0/things")));

        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .inScenario("503")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("up"));
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .inScenario("503")
                .whenScenarioStateIs("up")
                .willReturn(aResponse().withBody("{\"ok\":true}")));
        assertThat(client.get("/ping", Map.of()).json()).containsEntry("ok", true);
        GraphStub.SERVER.verify(2, getRequestedFor(urlEqualTo("/v1.0/ping")));
    }

    @Test
    void throttlingIsRetriedEvenForPost() {
        GraphStub.SERVER.stubFor(post(urlEqualTo("/v1.0/things"))
                .inScenario("429")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1"))
                .willSetStateTo("up"));
        GraphStub.SERVER.stubFor(post(urlEqualTo("/v1.0/things"))
                .inScenario("429")
                .whenScenarioStateIs("up")
                .willReturn(aResponse().withStatus(201).withBody("{\"id\":\"1\"}")));

        assertThat(client.post("/things", Map.of("a", "b")).json()).containsEntry("id", "1");
        GraphStub.SERVER.verify(2, postRequestedFor(urlEqualTo("/v1.0/things")));
    }

    @Test
    void gatewayTimeoutIsNotRetriedForPostBecauseTheRequestMayHaveRun() {
        GraphStub.SERVER.stubFor(
                post(urlEqualTo("/v1.0/things")).willReturn(aResponse().withStatus(504)));
        assertThatThrownBy(() -> client.post("/things", Map.of()))
                .isInstanceOfSatisfying(
                        GraphApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(504));
        GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo("/v1.0/things")));
        assertThat(slept).isEmpty();
    }

    @Test
    void gatewayTimeoutAndConnectionResetAreRetriedForGet() {
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .inScenario("flaky")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(504))
                .willSetStateTo("reset"));
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .inScenario("flaky")
                .whenScenarioStateIs("reset")
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER))
                .willSetStateTo("ok"));
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .inScenario("flaky")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse().withBody("{\"ok\":1}")));

        assertThat(client.get("/ping", Map.of()).json()).containsEntry("ok", 1L);
        // 504, reset, ok: three requests in every case. The JDK client itself may repeat the idempotent GET
        // after the reset, so the connector waited once (after the 504) or twice (also after the reset).
        GraphStub.SERVER.verify(3, getRequestedFor(urlEqualTo("/v1.0/ping")));
        assertThat(slept).hasSizeBetween(1, 2).first().isEqualTo(Duration.ofMillis(5));
        if (slept.size() == 2) {
            assertThat(slept.get(1)).isEqualTo(Duration.ofMillis(10));
        }
    }

    @Test
    void aConnectionFailureOfAPostIsNotRetriedAndNamesTheAccount() {
        GraphStub.SERVER.stubFor(
                post(urlEqualTo("/v1.0/things")).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        assertThatThrownBy(() -> client.post("/things", Map.of()))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("Microsoft Graph account 'app'");
        GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo("/v1.0/things")));
    }

    @Test
    void anAnswerOf401RenewsTheTokenOnceAndRepeatsTheCall() {
        String body = "{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"";
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .inScenario("tokens")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withBody(body + "stale-token\"}"))
                .willSetStateTo("renewed"));
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .inScenario("tokens")
                .whenScenarioStateIs("renewed")
                .willReturn(aResponse().withBody(body + "fresh-token\"}")));
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .withHeader("Authorization", equalTo("Bearer stale-token"))
                .willReturn(aResponse()
                        .withStatus(401)
                        .withBody("{\"error\":{\"code\":\"InvalidAuthenticationToken\",\"message\":\"Access token has"
                                + " expired.\"}}")));
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .withHeader("Authorization", equalTo("Bearer fresh-token"))
                .willReturn(aResponse().withBody("{\"ok\":true}")));

        assertThat(client.get("/ping", Map.of()).json()).containsEntry("ok", true);
        GraphStub.SERVER.verify(2, postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)));
        GraphStub.SERVER.verify(2, getRequestedFor(urlEqualTo("/v1.0/ping")));
    }

    @Test
    void aPersistent401IsNotRepeatedMoreThanOnce() {
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .willReturn(aResponse()
                        .withStatus(401)
                        .withBody("{\"error\":{\"code\":\"InvalidAuthenticationToken\",\"message\":\"bad\"}}")));
        assertThatThrownBy(() -> client.get("/ping", Map.of())).isInstanceOfSatisfying(GraphApiException.class, e -> {
            assertThat(e.getHttpStatus()).isEqualTo(401);
            assertThat(e.bpmnErrorCode()).isNull();
        });
        GraphStub.SERVER.verify(2, getRequestedFor(urlEqualTo("/v1.0/ping")));
    }

    @Test
    void anAnswerOf404CarriesStatusCodeAndRequestIdAndMapsToTheBpmnErrorKind() {
        // https://learn.microsoft.com/en-us/graph/errors#error-resource-type
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/drive/items/x"))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withHeader("request-id", "req-1")
                        .withBody("{\"error\":{\"code\":\"itemNotFound\",\"message\":\"The resource could not be"
                                + " found.\"}}")));
        assertThatThrownBy(() -> client.get("/drive/items/x", Map.of()))
                .isInstanceOfSatisfying(GraphApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(404);
                    assertThat(e.getGraphCode()).isEqualTo("itemNotFound");
                    assertThat(e.getRequestId()).isEqualTo("req-1");
                    assertThat(e.errorKind()).isEqualTo("NOT_FOUND");
                    assertThat(e.bpmnErrorCode()).isEqualTo("MSGRAPH_NOT_FOUND");
                })
                .hasMessageContaining("GET (other) failed with HTTP 404 itemNotFound")
                .hasMessageContaining("request-id req-1");
    }

    @Test
    void aNonGraphErrorBodyStillProducesTheStatus() {
        GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                .willReturn(aResponse().withStatus(500).withBody("<html>proxy error</html>")));
        assertThatThrownBy(() -> client.get("/ping", Map.of()))
                .isInstanceOfSatisfying(GraphApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(500);
                    assertThat(e.getGraphCode()).isNull();
                })
                .hasMessageContaining("HTTP 500");
    }

    @Test
    void theStatusToErrorKindMapping() {
        assertThat(java.util.stream.IntStream.of(400, 403, 404, 409, 401, 412, 429, 500, 503)
                        .mapToObj(status -> new GraphApiException("m", status, null, null, null).errorKind())
                        .map(String::valueOf))
                .containsExactly(
                        "BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "CONFLICT", "null", "null", "null", "null", "null");
    }

    @Test
    void aNextLinkToAnotherHostIsRefusedBecauseItWouldReceiveTheToken() {
        assertThatThrownBy(() -> client.getNextLink("https://evil.example.com/v1.0/next?x=1"))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("Refusing to follow @odata.nextLink");
        GraphStub.SERVER.verify(0, getRequestedFor(urlPathEqualTo("/v1.0/next")));
    }

    @Test
    void anInvalidRetryAfterIsIgnoredInsteadOfBreakingTheWait() {
        for (String bad : new String[] {"-5", "NaN", "Infinity", "soon"}) {
            slept.clear();
            GraphStub.SERVER.resetMappings();
            GraphStub.stubToken(GraphStub.TOKEN, 3599);
            GraphStub.SERVER.stubFor(get(urlEqualTo("/v1.0/ping"))
                    .willReturn(aResponse()
                            .withStatus(429)
                            .withHeader("Retry-After", bad)
                            .withBody(THROTTLED)));
            assertThatThrownBy(() -> client.get("/ping", Map.of())).isInstanceOf(GraphApiException.class);
            // falls back to the doubling retry delay: 5 ms, 10 ms, 20 ms
            assertThat(slept)
                    .as(bad)
                    .containsExactly(Duration.ofMillis(5), Duration.ofMillis(10), Duration.ofMillis(20));
        }
    }

    @Test
    void aResponseBodyAboveTheCapFailsInsteadOfTruncating() {
        GraphStub.SERVER.stubFor(
                get(urlEqualTo("/v1.0/big")).willReturn(aResponse().withBody("x".repeat(9 * 1024 * 1024))));
        assertThatThrownBy(() -> client.get("/big", Map.of())).hasMessageContaining("is larger than the allowed");
    }
}
