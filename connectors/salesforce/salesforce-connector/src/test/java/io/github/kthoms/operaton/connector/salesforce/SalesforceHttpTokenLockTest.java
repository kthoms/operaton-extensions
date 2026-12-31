/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The token request under concurrency, against WireMock with a delayed token answer: concurrent calls share one
 * request, and a call that waits for another call's token request waits no longer than its own deadline.
 */
class SalesforceHttpTokenLockTest {

    static final WireMockServer SF = new WireMockServer(wireMockConfig().dynamicPort());
    static final String TOKEN_PATH = "/services/oauth2/token";
    static final String RECORD = Fixture.DATA + "/sobjects/Task/00T5g00000AbCdEEAV";

    static {
        SF.start();
    }

    @AfterAll
    static void stop() {
        SF.stop();
    }

    @BeforeEach
    void reset() {
        SF.resetAll();
    }

    private void stubSlowToken(int delayMillis) {
        String base = "http://localhost:" + SF.port();
        SF.stubFor(post(TOKEN_PATH)
                .willReturn(aResponse()
                        .withFixedDelay(delayMillis)
                        .withHeader("Content-Type", "application/json;charset=UTF-8")
                        .withBody("{\"access_token\":\"" + Fixture.ACCESS_TOKEN + "\",\"instance_url\":\"" + base
                                + "\",\"token_type\":\"Bearer\",\"issued_at\":\"1767268800000\"}")));
        SF.stubFor(get(urlPathEqualTo(RECORD))
                .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN))
                .willReturn(Fixture.json(200, "{\"Id\":\"00T5g00000AbCdEEAV\"}")));
    }

    private static SalesforceHttp http() {
        SalesforceOrgConfig config = Fixture.clientCredentials("http://localhost:" + SF.port());
        return new SalesforceHttp("crm", config, null, new Fixture.RecordingSleeper(), Clock.systemUTC());
    }

    private static int read(SalesforceHttp http, Instant deadline) {
        return http.call("GET", RECORD, "read Task", null, true, deadline).status();
    }

    @Test
    void concurrentCallsShareOneTokenRequest() throws Exception {
        stubSlowToken(300); // every thread arrives while the first token request is in flight
        SalesforceHttp http = http();
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return read(http, Instant.now().plusSeconds(30));
                }));
            }
            start.countDown();
            for (Future<Integer> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        SF.verify(1, postRequestedFor(urlPathEqualTo(TOKEN_PATH)));
    }

    @Test
    void aCallWaitingForAnotherCallsTokenRequestIsBoundedByItsOwnDeadline() throws Exception {
        stubSlowToken(2500);
        SalesforceHttp http = http();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> holder = pool.submit(() -> read(http, Instant.now().plusSeconds(30)));
            awaitTokenRequestInFlight();
            long started = System.nanoTime();

            assertThatThrownBy(() -> read(http, Instant.now().plusMillis(400)))
                    .isInstanceOf(SalesforceException.class)
                    .hasMessageContaining(
                            "waiting for the token request of another call would exceed max-call-duration")
                    .hasMessageNotContaining(Fixture.CLIENT_SECRET)
                    .hasMessageNotContaining(Fixture.ACCESS_TOKEN);
            Duration waited = Duration.ofNanos(System.nanoTime() - started);
            assertThat(waited).isLessThan(Duration.ofSeconds(2));
            assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(300)); // it waited for its deadline

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(read(http, Instant.now().plusSeconds(30))).isEqualTo(200);
            SF.verify(1, postRequestedFor(urlPathEqualTo(TOKEN_PATH)));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void forgetTokenDoesNotWaitForATokenRequestInFlight() throws Exception {
        stubSlowToken(2500);
        SalesforceHttp http = http();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> holder = pool.submit(() -> read(http, Instant.now().plusSeconds(30)));
            awaitTokenRequestInFlight();
            long started = System.nanoTime();
            http.forgetToken();
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(200); // the call in flight still gets its token
            SF.verify(1, postRequestedFor(urlPathEqualTo(TOKEN_PATH)));
            // the forget won: the token of the request in flight was not cached, the next call requests a new one
            assertThat(read(http, Instant.now().plusSeconds(30))).isEqualTo(200);
            SF.verify(2, postRequestedFor(urlPathEqualTo(TOKEN_PATH)));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aFailedTokenRequestReleasesTheLockForTheNextThread() throws Exception {
        String base = "http://localhost:" + SF.port();
        SF.stubFor(post(TOKEN_PATH)
                .inScenario("token")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(400).withBody("{\"error\":\"invalid_grant\"}"))
                .willSetStateTo("ok"));
        SF.stubFor(post(TOKEN_PATH)
                .inScenario("token")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json;charset=UTF-8")
                        .withBody("{\"access_token\":\"" + Fixture.ACCESS_TOKEN + "\",\"instance_url\":\"" + base
                                + "\",\"token_type\":\"Bearer\",\"issued_at\":\"1767268800000\"}")));
        SF.stubFor(get(urlPathEqualTo(RECORD)).willReturn(Fixture.json(200, "{\"Id\":\"00T5g00000AbCdEEAV\"}")));
        SalesforceHttp http = http();

        assertThatThrownBy(() -> read(http, Instant.now().plusSeconds(30)))
                .isInstanceOf(SalesforceException.class)
                .hasMessageContaining("Cannot obtain an access token");

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            // another thread must get the lock at once and succeed
            assertThat(pool.submit(() -> read(http, Instant.now().plusSeconds(5)))
                            .get(30, TimeUnit.SECONDS))
                    .isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }
        SF.verify(2, postRequestedFor(urlPathEqualTo(TOKEN_PATH)));
    }

    @Test
    void anInterruptedWaiterFailsLoudlyAndKeepsTheInterruptFlag() throws Exception {
        stubSlowToken(2500);
        SalesforceHttp http = http();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> holder = pool.submit(() -> read(http, Instant.now().plusSeconds(30)));
            awaitTokenRequestInFlight();
            AtomicReference<Thread> waiterThread = new AtomicReference<>();
            AtomicBoolean flagKept = new AtomicBoolean();
            Future<String> waiter = pool.submit(() -> {
                waiterThread.set(Thread.currentThread());
                try {
                    read(http, Instant.now().plusSeconds(30));
                    return "no exception";
                } catch (SalesforceException e) {
                    flagKept.set(Thread.currentThread().isInterrupted());
                    Thread.interrupted(); // clear it for the pool thread
                    return e.getMessage();
                }
            });
            while (waiterThread.get() == null) {
                Thread.sleep(10);
            }
            Thread.sleep(200); // the waiter is blocked in tryLock
            waiterThread.get().interrupt();

            assertThat(waiter.get(30, TimeUnit.SECONDS))
                    .isEqualTo("Interrupted while waiting for the token request of Salesforce org 'crm'");
            assertThat(flagKept).isTrue();
            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            SF.verify(1, postRequestedFor(urlPathEqualTo(TOKEN_PATH)));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theSessionTextMasksTheAccessToken() {
        SalesforceHttp.Session session = new SalesforceHttp.Session(
                Fixture.ACCESS_TOKEN, "https://example.my.salesforce.com", Instant.parse("2026-01-01T00:00:00Z"));

        assertThat(session.toString()).doesNotContain(Fixture.ACCESS_TOKEN).contains("***");
    }

    private static void awaitTokenRequestInFlight() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (SF.findAll(postRequestedFor(urlPathEqualTo(TOKEN_PATH))).isEmpty()) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("the token request did not reach the stub within five seconds");
            }
            Thread.sleep(10);
        }
    }
}
