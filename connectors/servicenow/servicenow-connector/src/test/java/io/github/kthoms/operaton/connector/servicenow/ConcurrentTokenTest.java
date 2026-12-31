/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.INCIDENT;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.TABLE;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.incident;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.json;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Many job executor threads share one client: the OAuth token is fetched once, not once per thread, and a call that
 * waits for the token request of another call waits no longer than its own deadline.
 */
class ConcurrentTokenTest {

    private static final int THREADS = 8;
    private static WireMockServer server;

    @BeforeAll
    static void start() {
        server = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        server.start();
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
    }

    private void callConcurrently(ServiceNowClient client) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Map<String, Object>>> results = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return client.execute(params("operation", "get", "table", "incident", "sysId", INCIDENT), true);
                }));
            }
            go.countDown();
            for (Future<Map<String, Object>> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).containsEntry("status", 200);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentFirstCallsFetchExactlyOneTokenWhileItIsInFlight() throws Exception {
        // the token answer is delayed, so that every thread arrives while the first token request runs
        server.stubFor(Fixture.tokenStub(Fixture.ACCESS_TOKEN)
                .willReturn(json(
                                200,
                                "{\"access_token\":\"" + Fixture.ACCESS_TOKEN
                                        + "\",\"token_type\":\"Bearer\",\"expires_in\":1799}")
                        .withFixedDelay(300)));
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(200, "{\"result\":" + incident(INCIDENT, "INC1", "x") + "}")));

        callConcurrently(Fixture.client(Fixture.clientCredentials("http://localhost:" + server.port())));

        assertThat(server.findAll(postRequestedFor(urlPathEqualTo("/oauth_token.do"))))
                .hasSize(1);
    }

    @Test
    void aCallWaitingForAnotherCallsTokenRequestIsBoundedByItsOwnDeadline() throws Exception {
        server.stubFor(post(urlPathEqualTo("/oauth_token.do"))
                .willReturn(json(200, "{\"access_token\":\"slow-token\",\"token_type\":\"Bearer\",\"expires_in\":1799}")
                        .withFixedDelay(2500)));
        String path = TABLE + "/incident/" + INCIDENT;
        server.stubFor(get(urlPathEqualTo(path))
                .withHeader("Authorization", equalTo("Bearer slow-token"))
                .willReturn(json(200, "{\"result\":" + incident(INCIDENT, "INC1", "x") + "}")));
        ServiceNowInstanceConfig config = Fixture.clientCredentials("http://localhost:" + server.port());
        ServiceNowHttp http = new ServiceNowHttp("itsm", config, new Fixture.RecordingSleeper(), Clock.systemUTC());
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> holder = pool.submit(() -> http.call(
                            "GET",
                            path,
                            "get incident",
                            null,
                            true,
                            Instant.now().plusSeconds(30))
                    .status());
            long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (server.findAll(postRequestedFor(urlPathEqualTo("/oauth_token.do")))
                    .isEmpty()) {
                assertThat(System.nanoTime() - until)
                        .as("token request in flight")
                        .isNegative();
                Thread.sleep(10);
            }
            long started = System.nanoTime();

            assertThatThrownBy(() -> http.call(
                            "GET",
                            path,
                            "get incident",
                            null,
                            true,
                            Instant.now().plusMillis(400)))
                    .isInstanceOf(ServiceNowException.class)
                    .hasMessageContaining(
                            "waiting for the token request of another call would exceed max-call-duration")
                    .hasMessageNotContaining(Fixture.CLIENT_SECRET)
                    .hasMessageNotContaining("slow-token");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(http.call(
                                    "GET",
                                    path,
                                    "get incident",
                                    null,
                                    true,
                                    Instant.now().plusSeconds(30))
                            .status())
                    .isEqualTo(200);
            assertThat(server.findAll(postRequestedFor(urlPathEqualTo("/oauth_token.do"))))
                    .hasSize(1);
            // forgetting the token does not wait for a token request either
            long forgetStarted = System.nanoTime();
            http.forgetToken();
            assertThat(Duration.ofNanos(System.nanoTime() - forgetStarted)).isLessThan(Duration.ofSeconds(1));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentFirstCallsFetchExactlyOneToken() throws Exception {
        Fixture.stubToken(server);
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(200, "{\"result\":" + incident(INCIDENT, "INC1", "x") + "}")));

        callConcurrently(Fixture.client(Fixture.clientCredentials("http://localhost:" + server.port())));

        assertThat(server.findAll(postRequestedFor(urlPathEqualTo("/oauth_token.do"))))
                .hasSize(1);
    }

    @Test
    void concurrentCallsThatAllGet401OnTheSameStaleTokenRefreshItExactlyOnce() throws Exception {
        server.stubFor(post(urlPathEqualTo("/oauth_token.do"))
                .inScenario("token")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(json(200, "{\"access_token\":\"old-token\",\"token_type\":\"Bearer\",\"expires_in\":1799}"))
                .willSetStateTo("rotated"));
        server.stubFor(post(urlPathEqualTo("/oauth_token.do"))
                .inScenario("token")
                .whenScenarioStateIs("rotated")
                .willReturn(
                        json(200, "{\"access_token\":\"new-token\",\"token_type\":\"Bearer\",\"expires_in\":1799}")));
        String ok = "{\"result\":" + incident(INCIDENT, "INC1", "x") + "}";
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT)).willReturn(json(200, ok)));
        ServiceNowClient client = Fixture.client(Fixture.clientCredentials("http://localhost:" + server.port()));
        // the first call caches old-token
        client.execute(params("operation", "get", "table", "incident", "sysId", INCIDENT), true);

        // ServiceNow now rejects the old token (revoked or expired early) and accepts the new one
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .withHeader("Authorization", equalTo("Bearer old-token"))
                .willReturn(
                        json(401, Fixture.error("User Not Authenticated", "Required to provide Auth information"))));
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .withHeader("Authorization", equalTo("Bearer new-token"))
                .willReturn(json(200, ok)));

        callConcurrently(client);

        // one token for the first call, one refresh for all eight threads that got the 401
        assertThat(server.findAll(postRequestedFor(urlPathEqualTo("/oauth_token.do"))))
                .hasSize(2);
    }
}
