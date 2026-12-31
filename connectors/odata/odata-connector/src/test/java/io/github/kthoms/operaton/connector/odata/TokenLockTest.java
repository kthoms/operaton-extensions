/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.github.kthoms.operaton.connector.odata.Fixture.ROOT_PATH;
import static io.github.kthoms.operaton.connector.odata.Fixture.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The OAuth token request and the CSRF token request under concurrency, against WireMock with a delayed answer:
 * concurrent calls share one request, and a call that waits for another call's request waits no longer than its own
 * deadline.
 */
class TokenLockTest {

    static final WireMockServer SERVER = new WireMockServer(wireMockConfig().dynamicPort());
    static final String ORDERS = ROOT_PATH + "/SalesOrders";
    static final String ORDER = ORDERS + "(1)";

    static {
        SERVER.start();
    }

    private String base;

    @AfterAll
    static void stop() {
        SERVER.stop();
    }

    @BeforeEach
    void reset() {
        SERVER.resetAll();
        base = "http://localhost:" + SERVER.port();
    }

    private static long in(Duration duration) {
        return System.nanoTime() + duration.toNanos();
    }

    private int read(ODataHttp http, long deadlineNanos) {
        return http.call("GET", URI.create(base + ORDER), "read SalesOrders", null, Map.of(), true, deadlineNanos)
                .status();
    }

    private int create(ODataHttp http, long deadlineNanos) {
        return http.call(
                        "POST",
                        URI.create(base + ORDERS),
                        "create SalesOrders",
                        "{\"Id\":1}",
                        Map.of(),
                        false,
                        deadlineNanos)
                .status();
    }

    private void stubSlowOAuthToken(int delayMillis) {
        SERVER.stubFor(post("/oauth/token")
                .willReturn(aResponse()
                        .withFixedDelay(delayMillis)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"access_token\":\"" + Fixture.ACCESS_TOKEN
                                + "\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
        SERVER.stubFor(get(urlEqualTo(ORDER))
                .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN))
                .willReturn(json(200, "{\"Id\":1}")));
    }

    private void stubSlowCsrfToken(int delayMillis) {
        SERVER.stubFor(get(urlEqualTo(ROOT_PATH))
                .withHeader("X-CSRF-Token", equalTo("Fetch"))
                .willReturn(
                        json(200, "{\"value\":[]}").withFixedDelay(delayMillis).withHeader("x-csrf-token", "csrf-1")));
        SERVER.stubFor(post(urlEqualTo(ORDERS))
                .withHeader("X-CSRF-Token", equalTo("csrf-1"))
                .willReturn(json(201, "{\"Id\":1}")));
    }

    private static RequestPatternBuilder oauthRequests() {
        return postRequestedFor(urlEqualTo("/oauth/token"));
    }

    private static RequestPatternBuilder csrfRequests() {
        return getRequestedFor(urlEqualTo(ROOT_PATH)).withHeader("X-CSRF-Token", equalTo("Fetch"));
    }

    private static void concurrently(int threads, Callable<Integer> call) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            for (Future<Integer> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isBetween(200, 201);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static void awaitInFlight(RequestPatternBuilder request) throws InterruptedException {
        long deadline = in(Duration.ofSeconds(5));
        while (SERVER.findAll(request).isEmpty()) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("the token request did not reach the stub within five seconds");
            }
            Thread.sleep(10);
        }
    }

    @Test
    void concurrentCallsShareOneOAuthTokenRequest() throws Exception {
        stubSlowOAuthToken(300); // every thread arrives while the first token request is in flight
        ODataHttp http = new ODataHttp("erp", Fixture.oauth(base), new Fixture.RecordingSleeper(), Clock.systemUTC());

        concurrently(8, () -> read(http, in(Duration.ofSeconds(30))));

        SERVER.verify(1, oauthRequests());
    }

    @Test
    void aCallWaitingForAnotherCallsOAuthTokenRequestIsBoundedByItsOwnDeadline() throws Exception {
        stubSlowOAuthToken(2500);
        ODataHttp http = new ODataHttp("erp", Fixture.oauth(base), new Fixture.RecordingSleeper(), Clock.systemUTC());
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> holder = pool.submit(() -> read(http, in(Duration.ofSeconds(30))));
            awaitInFlight(oauthRequests());
            long started = System.nanoTime();

            assertThatThrownBy(() -> read(http, in(Duration.ofMillis(400))))
                    .isInstanceOf(ODataException.class)
                    .hasMessageContaining(
                            "waiting for the token request of another call would exceed max-call-duration")
                    .hasMessageNotContaining("client-s3cr3t")
                    .hasMessageNotContaining(Fixture.ACCESS_TOKEN);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(read(http, in(Duration.ofSeconds(30)))).isEqualTo(200);
            SERVER.verify(1, oauthRequests());
            long forgetStarted = System.nanoTime();
            http.forgetToken();
            assertThat(Duration.ofNanos(System.nanoTime() - forgetStarted)).isLessThan(Duration.ofSeconds(1));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentChangesShareOneCsrfTokenRequest() throws Exception {
        stubSlowCsrfToken(300);
        ODataServiceConfig config = Fixture.basic(base);
        config.setCsrfProtection(true);
        ODataHttp http = new ODataHttp("erp", config, new Fixture.RecordingSleeper(), Clock.systemUTC());

        concurrently(8, () -> create(http, in(Duration.ofSeconds(30))));

        SERVER.verify(1, csrfRequests());
    }

    @Test
    void aChangeWaitingForAnotherCallsCsrfTokenRequestIsBoundedByItsOwnDeadline() throws Exception {
        stubSlowCsrfToken(2500);
        ODataServiceConfig config = Fixture.basic(base);
        config.setCsrfProtection(true);
        ODataHttp http = new ODataHttp("erp", config, new Fixture.RecordingSleeper(), Clock.systemUTC());
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> holder = pool.submit(() -> create(http, in(Duration.ofSeconds(30))));
            awaitInFlight(csrfRequests());
            long started = System.nanoTime();

            assertThatThrownBy(() -> create(http, in(Duration.ofMillis(400))))
                    .isInstanceOf(ODataException.class)
                    .hasMessageContaining(
                            "waiting for the CSRF token request of another call would exceed max-call-duration")
                    .hasMessageNotContaining("s3cr3t-password")
                    .hasMessageNotContaining("csrf-1");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(201);
            assertThat(create(http, in(Duration.ofSeconds(30)))).isEqualTo(201);
            SERVER.verify(1, csrfRequests());
        } finally {
            pool.shutdownNow();
        }
    }
}
