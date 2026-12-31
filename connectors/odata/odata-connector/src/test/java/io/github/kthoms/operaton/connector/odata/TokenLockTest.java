/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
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
import com.github.tomakehurst.wiremock.stubbing.Scenario;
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

    /** The 400 ms deadline of the waiter: not given up early, not held up to the end of the 2.5 s request. */
    private static void assertWaitedAboutTheDeadline(long startedNanos) {
        Duration waited = Duration.ofNanos(System.nanoTime() - startedNanos);
        assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(300)).isLessThan(Duration.ofSeconds(2));
    }

    private int createBody(ODataHttp http, String body, long deadlineNanos) {
        return http.call("POST", URI.create(base + ORDERS), "create SalesOrders", body, Map.of(), false, deadlineNanos)
                .status();
    }

    private static void awaitWaiting(Thread thread) throws InterruptedException {
        long deadline = in(Duration.ofSeconds(5));
        while (thread.getState() != Thread.State.TIMED_WAITING && thread.getState() != Thread.State.WAITING) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("the waiter did not block on the lock within five seconds");
            }
            Thread.sleep(10);
        }
    }

    /** What an interrupted waiter saw: the failure message and whether its interrupt flag was set again. */
    private record Interrupted(String message, boolean flagRestored) {}

    private Interrupted interruptedWaiter(
            RequestPatternBuilder inFlight,
            Callable<Integer> holderCall,
            Callable<Integer> waiterCall,
            int holderStatus)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> holder = pool.submit(holderCall);
            awaitInFlight(inFlight);
            Thread[] waiterThread = new Thread[1];
            Future<Interrupted> waiter = pool.submit(() -> {
                waiterThread[0] = Thread.currentThread();
                try {
                    waiterCall.call();
                    throw new AssertionError("the waiter was not interrupted");
                } catch (ODataException e) {
                    // read and clear the flag, so the pool thread is not left interrupted
                    return new Interrupted(e.getMessage(), Thread.interrupted());
                }
            });
            while (waiterThread[0] == null) {
                Thread.sleep(10);
            }
            awaitWaiting(waiterThread[0]);
            waiterThread[0].interrupt();
            Interrupted result = waiter.get(30, TimeUnit.SECONDS);
            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(holderStatus);
            return result;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void anInterruptedWaiterForTheOAuthTokenFailsLoudlyAndKeepsTheInterruptFlag() throws Exception {
        stubSlowOAuthToken(1500);
        ODataHttp http = new ODataHttp("erp", Fixture.oauth(base), new Fixture.RecordingSleeper(), Clock.systemUTC());

        Interrupted result = interruptedWaiter(
                oauthRequests(),
                () -> read(http, in(Duration.ofSeconds(30))),
                () -> read(http, in(Duration.ofSeconds(30))),
                200);

        assertThat(result.message())
                .isEqualTo("Interrupted while waiting for the token request of OData service 'erp'");
        assertThat(result.flagRestored()).isTrue();
        SERVER.verify(1, oauthRequests());
    }

    @Test
    void anInterruptedWaiterForTheCsrfTokenFailsLoudlyAndKeepsTheInterruptFlag() throws Exception {
        stubSlowCsrfToken(1500);
        ODataServiceConfig config = Fixture.basic(base);
        config.setCsrfProtection(true);
        ODataHttp http = new ODataHttp("erp", config, new Fixture.RecordingSleeper(), Clock.systemUTC());

        Interrupted result = interruptedWaiter(
                csrfRequests(),
                () -> create(http, in(Duration.ofSeconds(30))),
                () -> create(http, in(Duration.ofSeconds(30))),
                201);

        assertThat(result.message())
                .isEqualTo("Interrupted while waiting for the CSRF token request of OData service 'erp'");
        assertThat(result.flagRestored()).isTrue();
        SERVER.verify(1, csrfRequests());
    }

    @Test
    void theOAuthLockIsReleasedAfterAFailedTokenRequest() throws Exception {
        SERVER.stubFor(post("/oauth/token")
                .inScenario("token")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(400, "{\"error\":\"invalid_request\"}"))
                .willSetStateTo("recovered"));
        SERVER.stubFor(post("/oauth/token")
                .inScenario("token")
                .whenScenarioStateIs("recovered")
                .willReturn(json(
                        200,
                        "{\"access_token\":\"" + Fixture.ACCESS_TOKEN
                                + "\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
        SERVER.stubFor(get(urlEqualTo(ORDER))
                .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN))
                .willReturn(json(200, "{\"Id\":1}")));
        ODataHttp http = new ODataHttp("erp", Fixture.oauth(base), new Fixture.RecordingSleeper(), Clock.systemUTC());

        assertThatThrownBy(() -> read(http, in(Duration.ofSeconds(30))))
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("Cannot obtain an access token")
                .hasMessageContaining("HTTP 400");

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            // another thread: a lock the failed call kept would make it wait out this deadline
            assertThat(pool.submit(() -> read(http, in(Duration.ofSeconds(5)))).get(30, TimeUnit.SECONDS))
                    .isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }
        SERVER.verify(2, oauthRequests());
    }

    @Test
    void theCsrfLockIsReleasedAfterAFailedCsrfTokenRequest() throws Exception {
        SERVER.stubFor(get(urlEqualTo(ROOT_PATH))
                .withHeader("X-CSRF-Token", equalTo("Fetch"))
                .inScenario("csrf")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(500, "{}"))
                .willSetStateTo("recovered"));
        SERVER.stubFor(get(urlEqualTo(ROOT_PATH))
                .withHeader("X-CSRF-Token", equalTo("Fetch"))
                .inScenario("csrf")
                .whenScenarioStateIs("recovered")
                .willReturn(json(200, "{\"value\":[]}").withHeader("x-csrf-token", "csrf-1")));
        SERVER.stubFor(post(urlEqualTo(ORDERS))
                .withHeader("X-CSRF-Token", equalTo("csrf-1"))
                .willReturn(json(201, "{\"Id\":1}")));
        ODataServiceConfig config = Fixture.basic(base);
        config.setCsrfProtection(true);
        ODataHttp http = new ODataHttp("erp", config, new Fixture.RecordingSleeper(), Clock.systemUTC());

        assertThatThrownBy(() -> create(http, in(Duration.ofSeconds(30))))
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("Cannot fetch a CSRF token");

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            assertThat(pool.submit(() -> create(http, in(Duration.ofSeconds(5))))
                            .get(30, TimeUnit.SECONDS))
                    .isEqualTo(201);
        } finally {
            pool.shutdownNow();
        }
        SERVER.verify(2, csrfRequests());
    }

    @Test
    void aCsrfRefusalOfAnOlderTokenDoesNotClearANewerOne() throws Exception {
        // the CSRF fetches answer csrf-1, then csrf-2
        SERVER.stubFor(get(urlEqualTo(ROOT_PATH))
                .withHeader("X-CSRF-Token", equalTo("Fetch"))
                .inScenario("csrf")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(200, "{\"value\":[]}").withHeader("x-csrf-token", "csrf-1"))
                .willSetStateTo("second"));
        SERVER.stubFor(get(urlEqualTo(ROOT_PATH))
                .withHeader("X-CSRF-Token", equalTo("Fetch"))
                .inScenario("csrf")
                .whenScenarioStateIs("second")
                .willReturn(json(200, "{\"value\":[]}").withHeader("x-csrf-token", "csrf-2")));
        // order 0 warms the cache with csrf-1; order 2 is refused on csrf-1, slowly; order 1 is refused on csrf-1
        // at once and renews the token to csrf-2 while order 2's refusal is still on the way
        SERVER.stubFor(post(urlEqualTo(ORDERS))
                .withHeader("X-CSRF-Token", equalTo("csrf-1"))
                .withRequestBody(equalToJson("{\"Id\":0}"))
                .willReturn(json(201, "{\"Id\":0}")));
        SERVER.stubFor(post(urlEqualTo(ORDERS))
                .withHeader("X-CSRF-Token", equalTo("csrf-1"))
                .withRequestBody(equalToJson("{\"Id\":1}"))
                .willReturn(json(403, "{}").withHeader("x-csrf-token", "required")));
        SERVER.stubFor(post(urlEqualTo(ORDERS))
                .withHeader("X-CSRF-Token", equalTo("csrf-1"))
                .withRequestBody(equalToJson("{\"Id\":2}"))
                .willReturn(
                        json(403, "{}").withHeader("x-csrf-token", "required").withFixedDelay(1500)));
        SERVER.stubFor(post(urlEqualTo(ORDERS))
                .withHeader("X-CSRF-Token", equalTo("csrf-2"))
                .willReturn(json(201, "{\"Id\":1}")));
        ODataServiceConfig config = Fixture.basic(base);
        config.setCsrfProtection(true);
        ODataHttp http = new ODataHttp("erp", config, new Fixture.RecordingSleeper(), Clock.systemUTC());
        assertThat(createBody(http, "{\"Id\":0}", in(Duration.ofSeconds(30)))).isEqualTo(201);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> slow = pool.submit(() -> createBody(http, "{\"Id\":2}", in(Duration.ofSeconds(30))));
            awaitInFlight(postRequestedFor(urlEqualTo(ORDERS)).withRequestBody(equalToJson("{\"Id\":2}")));

            assertThat(createBody(http, "{\"Id\":1}", in(Duration.ofSeconds(30))))
                    .isEqualTo(201);
            assertThat(slow.get(30, TimeUnit.SECONDS)).isEqualTo(201);
        } finally {
            pool.shutdownNow();
        }
        // csrf-1 and csrf-2: the late refusal of csrf-1 kept csrf-2, so order 2 needed no third token
        SERVER.verify(2, csrfRequests());
    }

    @Test
    void theAccessTokenRecordDoesNotPrintTheToken() {
        String printed = new ODataHttp.AccessToken("t0ps3cret-value", java.time.Instant.EPOCH).toString();

        assertThat(printed).doesNotContain("t0ps3cret-value").contains("***");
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
            // a forget while the token request is in flight does not wait for it
            long forgetStarted = System.nanoTime();
            http.forgetToken();
            assertThat(Duration.ofNanos(System.nanoTime() - forgetStarted)).isLessThan(Duration.ofSeconds(1));
            long started = System.nanoTime();

            assertThatThrownBy(() -> read(http, in(Duration.ofMillis(400))))
                    .isInstanceOf(ODataException.class)
                    .hasMessageContaining(
                            "waiting for the token request of another call would exceed max-call-duration")
                    .hasMessageNotContaining("client-s3cr3t")
                    .hasMessageNotContaining(Fixture.ACCESS_TOKEN);
            assertWaitedAboutTheDeadline(started);

            // the holder still uses the token it fetched, but the forget kept it out of the cache
            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            SERVER.verify(1, oauthRequests());
            assertThat(read(http, in(Duration.ofSeconds(30)))).isEqualTo(200);
            SERVER.verify(2, oauthRequests());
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
            assertWaitedAboutTheDeadline(started);

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(201);
            assertThat(create(http, in(Duration.ofSeconds(30)))).isEqualTo(201);
            SERVER.verify(1, csrfRequests());
        } finally {
            pool.shutdownNow();
        }
    }
}
