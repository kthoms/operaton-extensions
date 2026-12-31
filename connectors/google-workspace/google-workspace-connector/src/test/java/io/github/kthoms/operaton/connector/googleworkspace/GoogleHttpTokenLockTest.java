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
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            config.setMaxCallDuration(Duration.ofSeconds(60));
            assertThat(read(http)).isEqualTo(200);
            wm.verify(1, postRequestedFor(urlPathEqualTo("/token")));
        } finally {
            pool.shutdownNow();
        }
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
