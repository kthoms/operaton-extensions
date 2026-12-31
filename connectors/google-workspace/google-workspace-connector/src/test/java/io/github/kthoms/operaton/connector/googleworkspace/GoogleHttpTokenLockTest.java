/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * The token request under concurrency, against WireMock with a delayed token answer: concurrent calls share one
 * request, and a call that waits for another call's token request waits no longer than its own
 * {@code max-call-duration}.
 */
class GoogleHttpTokenLockTest {

    private static final String VALUES = "/v4/spreadsheets/SHEET1/values/Sheet1!A1:B2";

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private final Fixture.RecordingSleeper sleeper = new Fixture.RecordingSleeper();
    private final Fixture.MovableClock clock = new Fixture.MovableClock();

    private void stubSlowToken(int delayMillis) {
        wm.stubFor(post("/token")
                .willReturn(aResponse()
                        .withFixedDelay(delayMillis)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"access_token\":\"" + Fixture.ACCESS_TOKEN
                                + "\",\"expires_in\":3599,\"token_type\":\"Bearer\"}")));
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{}")));
    }

    private GoogleHttp http(GoogleAccountConfig config) {
        return new GoogleHttp(
                "main", config, ServiceAccountKey.parse(config.getServiceAccountKeyJson(), null), sleeper, clock);
    }

    private static int read(GoogleHttp http) {
        return http.json("GET", URI.create(wm.baseUrl() + VALUES), null, true).status();
    }

    @Test
    void concurrentCallsShareOneTokenRequest() throws Exception {
        stubSlowToken(300); // every thread arrives while the first token request is in flight
        GoogleHttp http = http(Fixture.account(wm.baseUrl()));
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return read(http);
                }));
            }
            start.countDown();
            for (Future<Integer> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        wm.verify(1, postRequestedFor(urlPathEqualTo("/token")));
    }

    @Test
    void aCallWaitingForAnotherCallsTokenRequestIsBoundedByItsOwnMaxCallDuration() throws Exception {
        stubSlowToken(2500);
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setMaxCallDuration(Duration.ofSeconds(60));
        GoogleHttp http = http(config);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> holder = pool.submit(() -> read(http));
            awaitTokenRequestInFlight();
            // the budget of a call is taken from the configuration when the call starts: the holder keeps 60 s
            config.setMaxCallDuration(Duration.ofMillis(400));
            long started = System.nanoTime();

            assertThatThrownBy(() -> read(http))
                    .isInstanceOf(GoogleWorkspaceException.class)
                    .hasMessageContaining(
                            "waiting for the token request of another call would exceed max-call-duration PT0.4S")
                    .hasMessageNotContaining(Fixture.ACCESS_TOKEN)
                    .hasMessageNotContaining("PRIVATE KEY");
            assertThat(Duration.ofNanos(System.nanoTime() - started))
                    .isGreaterThanOrEqualTo(Duration.ofMillis(300))
                    .isLessThan(Duration.ofSeconds(2));

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            config.setMaxCallDuration(Duration.ofSeconds(60));
            assertThat(read(http)).isEqualTo(200);
            wm.verify(1, postRequestedFor(urlPathEqualTo("/token")));
        } finally {
            pool.shutdownNow();
        }
    }

    private static GoogleHttp.AccessToken cachedToken(GoogleHttp http) throws ReflectiveOperationException {
        java.lang.reflect.Field field = GoogleHttp.class.getDeclaredField("accessToken");
        field.setAccessible(true);
        return (GoogleHttp.AccessToken) field.get(http);
    }

    @Test
    void anInvalidationDoesNotWaitForATokenRequestInFlightAndKeepsANewerToken() throws Exception {
        stubSlowToken(300);
        GoogleHttp http = http(Fixture.account(wm.baseUrl()));
        assertThat(read(http)).isEqualTo(200);
        GoogleHttp.AccessToken rejected = cachedToken(http);
        assertThat(rejected).isNotNull();
        clock.advance(Duration.ofHours(2)); // the cached token expires
        stubSlowToken(2500);
        wm.resetRequests();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> holder = pool.submit(() -> read(http));
            awaitTokenRequestInFlight();

            long started = System.nanoTime();
            http.invalidateToken(rejected);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
            assertThat(cachedToken(http)).isNull();

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            GoogleHttp.AccessToken newer = cachedToken(http);
            assertThat(newer).isNotNull().isNotSameAs(rejected);
            http.invalidateToken(rejected); // a late 401 of the old token
            assertThat(cachedToken(http)).isSameAs(newer);
            assertThat(read(http)).isEqualTo(200);
            wm.verify(1, postRequestedFor(urlPathEqualTo("/token")));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theTokenRecordDoesNotPrintTheToken() {
        String printed = new GoogleHttp.AccessToken("t0ps3cret-value", java.time.Instant.EPOCH).toString();

        assertThat(printed).doesNotContain("t0ps3cret-value").contains("***");
    }

    @Test
    void anInterruptedWaiterFailsLoudlyAndKeepsTheInterruptFlag() throws Exception {
        stubSlowToken(1500);
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setMaxCallDuration(Duration.ofSeconds(60));
        GoogleHttp http = http(config);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> holder = pool.submit(() -> read(http));
            awaitTokenRequestInFlight();
            Thread[] waiterThread = new Thread[1];
            Future<Object[]> waiter = pool.submit(() -> {
                waiterThread[0] = Thread.currentThread();
                try {
                    read(http);
                    throw new AssertionError("the waiter was not interrupted");
                } catch (GoogleWorkspaceException e) {
                    // read and clear the flag, so the pool thread is not left interrupted
                    return new Object[] {e.getMessage(), Thread.interrupted()};
                }
            });
            long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (waiterThread[0] == null
                    || (waiterThread[0].getState() != Thread.State.TIMED_WAITING
                            && waiterThread[0].getState() != Thread.State.WAITING)) {
                assertThat(System.nanoTime() - until).as("waiter blocked").isNegative();
                Thread.sleep(10);
            }
            waiterThread[0].interrupt();

            Object[] result = waiter.get(30, TimeUnit.SECONDS);
            assertThat(result[0]).isEqualTo("Interrupted while waiting for the token request of Google account 'main'");
            assertThat(result[1]).isEqualTo(true);
            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            wm.verify(1, postRequestedFor(urlPathEqualTo("/token")));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theLockIsReleasedAfterAFailedTokenRequest() throws Exception {
        wm.stubFor(post("/token")
                .inScenario("token")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"invalid_grant\"}"))
                .willSetStateTo("recovered"));
        wm.stubFor(post("/token")
                .inScenario("token")
                .whenScenarioStateIs("recovered")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"access_token\":\"" + Fixture.ACCESS_TOKEN
                                + "\",\"expires_in\":3599,\"token_type\":\"Bearer\"}")));
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{}")));
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setRequestTimeout(Duration.ofSeconds(2));
        config.setMaxCallDuration(Duration.ofSeconds(60));
        GoogleHttp http = http(config);

        assertThatThrownBy(() -> read(http))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("Cannot obtain an access token")
                .hasMessageContaining("HTTP 400");

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            config.setMaxCallDuration(Duration.ofSeconds(5));
            // another thread: a lock the failed call kept would make it wait out this budget
            assertThat(pool.submit(() -> read(http)).get(30, TimeUnit.SECONDS)).isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }
        wm.verify(2, postRequestedFor(urlPathEqualTo("/token")));
    }

    private static void awaitTokenRequestInFlight() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (wm.findAll(postRequestedFor(urlPathEqualTo("/token"))).isEmpty()) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("the token request did not reach the stub within five seconds");
            }
            Thread.sleep(10);
        }
    }
}
