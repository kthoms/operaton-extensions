/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.payments.PaymentsTestSupport.WIREMOCK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.payments.internal.Deadline;
import io.github.kthoms.operaton.connector.payments.internal.Http;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The hardened transport against a stub server of the real protocol: retries, limits, redirects and timeouts. */
class HttpTransportTest {

    private final List<Duration> sleeps = new ArrayList<>();
    private PaymentsConfig config;
    private Http http;

    @BeforeEach
    void setUp() {
        WIREMOCK.resetAll();
        config = PaymentsTestSupport.mollie();
        config.setMaxRetries(2);
        config.setMaxRetryWait(Duration.ofSeconds(5));
        http = new Http("c", config, sleeps::add);
    }

    private Http.Request request(String method, String path) {
        return new Http.Request(
                method,
                URI.create(PaymentsTestSupport.base() + path),
                Map.of(),
                method.equals("GET") ? null : "{}",
                "application/json",
                Set.of(),
                false);
    }

    private Http.Reply send(Http.Request request) {
        return http.send("test-op", request, Deadline.after(config.getMaxOperationDuration()));
    }

    @Test
    void aRequestIsRetriedOnA503AfterTheWaitTheProviderAsksFor() {
        WIREMOCK.stubFor(post(urlEqualTo("/x"))
                .inScenario("s")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(503).withHeader("Retry-After", "2"))
                .willSetStateTo("ok"));
        WIREMOCK.stubFor(post(urlEqualTo("/x"))
                .inScenario("s")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse().withStatus(200).withBody("{\"a\":1}")));

        Http.Reply reply = send(request("POST", "/x"));

        assertThat(reply.status()).isEqualTo(200);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2));
        WIREMOCK.verify(2, postRequestedFor(urlEqualTo("/x")));
    }

    @Test
    void aTransportWithoutRetriesFailsAtOnceAfterAServerFailureAndAfterThrottling() {
        WIREMOCK.stubFor(post(urlEqualTo("/x")).willReturn(aResponse().withStatus(503)));
        WIREMOCK.stubFor(
                get(urlEqualTo("/y")).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")));
        Http single = http.withoutRetries();
        Deadline deadline = Deadline.after(config.getMaxOperationDuration());

        assertThatThrownBy(() -> single.send("test-op", request("POST", "/x"), deadline))
                .isInstanceOfSatisfying(
                        PaymentsApiException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(503));
        assertThatThrownBy(() -> single.send("test-op", request("GET", "/y"), deadline))
                .isInstanceOfSatisfying(
                        PaymentsApiException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(429));

        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/x")));
        WIREMOCK.verify(1, getRequestedFor(urlEqualTo("/y")));
        assertThat(sleeps).isEmpty();
    }

    @Test
    void theRetriesAreBoundedAndTheFinalStatusIsReported() {
        WIREMOCK.stubFor(get(urlEqualTo("/x")).willReturn(aResponse().withStatus(429)));

        assertThatThrownBy(() -> send(request("GET", "/x")))
                .isInstanceOfSatisfying(
                        PaymentsApiException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(429));

        WIREMOCK.verify(3, getRequestedFor(urlEqualTo("/x")));
    }

    @Test
    void aRetryAfterOfExactlyMaxRetryWaitIsSleptOnceAndRetried() {
        config.setMaxRetryWait(Duration.ofSeconds(1));
        http = new Http("c", config, sleeps::add);
        WIREMOCK.stubFor(get(urlEqualTo("/x"))
                .inScenario("edge")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1"))
                .willSetStateTo("open"));
        WIREMOCK.stubFor(get(urlEqualTo("/x"))
                .inScenario("edge")
                .whenScenarioStateIs("open")
                .willReturn(aResponse().withStatus(200).withBody("{\"a\":1}")));

        Http.Reply reply = send(request("GET", "/x"));

        assertThat(reply.status()).isEqualTo(200);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(1));
        WIREMOCK.verify(2, getRequestedFor(urlEqualTo("/x")));
    }

    @Test
    void aRetryAfterOneSecondBeyondMaxRetryWaitFailsAtOnceWithoutSleepingOrRetryingAndIsNoBpmnError() {
        config.setMaxRetryWait(Duration.ofSeconds(1));
        http = new Http("c", config, sleeps::add);
        WIREMOCK.stubFor(
                get(urlEqualTo("/x")).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "2")));

        assertThatThrownBy(() -> send(request("GET", "/x")))
                .isInstanceOfSatisfying(
                        PaymentsApiException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(429))
                .isNotInstanceOf(org.operaton.bpm.engine.delegate.BpmnError.class);

        assertThat(sleeps).isEmpty();
        WIREMOCK.verify(1, getRequestedFor(urlEqualTo("/x")));
    }

    @Test
    void aRetryAfterOfAnHourIsNotWaitedForAndDoesNotRetry() {
        config.setMaxRetryWait(Duration.ofSeconds(1));
        http = new Http("c", config, sleeps::add);
        WIREMOCK.stubFor(
                get(urlEqualTo("/x")).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "3600")));

        assertThatThrownBy(() -> send(request("GET", "/x"))).isInstanceOf(PaymentsApiException.class);

        assertThat(sleeps).isEmpty();
        WIREMOCK.verify(1, getRequestedFor(urlEqualTo("/x")));
    }

    @Test
    void aBodyThatDribblesInAfterTheHeadersEndsWithinTheRequestTimeoutPlusOneSecond() {
        config.setRequestTimeout(Duration.ofMillis(500));
        config.setMaxRetries(0);
        http = new Http("c", config, sleeps::add);
        // the headers arrive at once, the body is spread over 20 s: only a timeout of the whole exchange ends it
        WIREMOCK.stubFor(get(urlEqualTo("/x"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"a\":\"" + "y".repeat(200) + "\"}")
                        .withChunkedDribbleDelay(10, 20_000)));
        long start = System.nanoTime();

        assertThatThrownBy(() -> send(request("GET", "/x"))).isInstanceOf(PaymentsException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start))
                .isLessThan(config.getRequestTimeout().plusSeconds(1));
    }

    @Test
    void anAnswerOfExactlyMaxResponseBytesIsReadAndOneByteMoreIsRefused() {
        String exact = "{\"a\":\"" + "y".repeat(100 - 8) + "\"}";
        assertThat(exact.length()).isEqualTo(100);
        config.setMaxResponseBytes(100);
        http = new Http("c", config, sleeps::add);
        WIREMOCK.stubFor(
                get(urlEqualTo("/ok")).willReturn(aResponse().withStatus(200).withBody(exact)));
        WIREMOCK.stubFor(
                get(urlEqualTo("/big")).willReturn(aResponse().withStatus(200).withBody(exact + " ")));

        assertThat(send(request("GET", "/ok")).body()).containsKey("a");
        assertThatThrownBy(() -> send(request("GET", "/big")))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("larger than the allowed 100 bytes");
    }

    @Test
    void aRedirectIsNeverFollowed() {
        WIREMOCK.stubFor(get(urlEqualTo("/x"))
                .willReturn(aResponse().withStatus(302).withHeader("Location", "http://127.0.0.1:1/steal")));

        assertThatThrownBy(() -> send(request("GET", "/x")))
                .isInstanceOfSatisfying(
                        PaymentsApiException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(302));
        WIREMOCK.verify(1, getRequestedFor(urlEqualTo("/x")));
    }

    @Test
    void aStalledAnswerEndsWithinTheRequestTimeoutAndAnError() {
        config.setRequestTimeout(Duration.ofMillis(300));
        config.setMaxRetries(0);
        http = new Http("c", config, sleeps::add);
        WIREMOCK.stubFor(get(urlEqualTo("/x"))
                .willReturn(aResponse().withStatus(200).withBody("{}").withFixedDelay(5000)));
        long start = System.nanoTime();

        assertThatThrownBy(() -> send(request("GET", "/x"))).isInstanceOf(PaymentsException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void theErrorMessageOfAFailureNeverCarriesTheProvidersBody() {
        WIREMOCK.stubFor(get(urlEqualTo("/x"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withBody("{\"detail\":\"jane.doe@example.com\",\"type\":\"bad_thing\"}")));

        assertThatThrownBy(() -> send(request("GET", "/x")))
                .isInstanceOf(PaymentsApiException.class)
                .satisfies(e -> assertThat(e.getMessage()).contains("HTTP 400").doesNotContain("jane.doe"));
    }

    @Test
    void anOperationDeadlineThatIsUsedUpStopsBeforeTheCall() {
        assertThatThrownBy(() -> http.send("test-op", request("GET", "/x"), Deadline.after(Duration.ZERO)))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("max-operation-duration");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }
}
