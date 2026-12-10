/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.github.kthoms.operaton.connector.odata.Fixture.ROOT_PATH;
import static io.github.kthoms.operaton.connector.odata.Fixture.json;
import static io.github.kthoms.operaton.connector.odata.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The lifetime of the registry's HTTP clients (closed with the registry) and the lifetime of an OAuth token whose
 * answer has no {@code expires_in} or a huge one.
 */
class LifecycleAndTokenTest {

    static final WireMockServer SERVER = new WireMockServer(wireMockConfig().dynamicPort());
    static final String ORDER = ROOT_PATH + "/SalesOrders(1)";

    static {
        SERVER.start();
    }

    String base;

    @AfterAll
    static void stop() {
        SERVER.stop();
    }

    @BeforeEach
    void reset() {
        SERVER.resetAll();
        base = "http://localhost:" + SERVER.port();
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(200, "{\"Id\":1}")));
    }

    private static Map<String, Object> read() {
        return params("operation", "read", "entitySet", "SalesOrders", "key", 1);
    }

    private static Set<String> httpThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(Thread::isAlive)
                .map(Thread::getName)
                .filter(name -> name.startsWith("odata-lifecycle-http-"))
                .collect(Collectors.toSet());
    }

    private void stubTokenBody(String body) {
        SERVER.stubFor(post("/oauth/token")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)));
    }

    @Test
    void closingTheRegistryEndsTheClientThreadsAndLaterCallsFailLoudly() throws InterruptedException {
        ODataRegistry registry = new ODataRegistry(Map.of("lifecycle", Fixture.none(base)), null);
        ODataClient client = registry.service("lifecycle");
        client.execute(read(), true);
        assertThat(httpThreads()).isNotEmpty();

        registry.close();

        assertThatThrownBy(() -> client.execute(read(), true))
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("closed");
        assertThatThrownBy(() -> registry.service("lifecycle")).hasMessageContaining("closed");
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!httpThreads().isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(httpThreads()).isEmpty();
        registry.close(); // idempotent
    }

    @Test
    void aTokenAnswerWithoutExpiresInIsUsedForFiveMinutes() {
        stubTokenBody("{\"access_token\":\"tok-1\",\"token_type\":\"Bearer\"}");
        Fixture.MovableClock clock = new Fixture.MovableClock();
        ODataClient client = Fixture.client(Fixture.oauth(base), new Fixture.RecordingSleeper(), clock);

        client.execute(read(), true);
        clock.advance(Duration.ofMinutes(4));
        client.execute(read(), true);
        SERVER.verify(1, postRequestedFor(urlEqualTo("/oauth/token")));

        clock.advance(Duration.ofMinutes(2));
        client.execute(read(), true);
        SERVER.verify(2, postRequestedFor(urlEqualTo("/oauth/token")));
    }

    @Test
    void aHugeExpiresInIsCutToADayAndDoesNotOverflow() {
        stubTokenBody("{\"access_token\":\"tok-1\",\"token_type\":\"Bearer\",\"expires_in\":" + Long.MAX_VALUE + "}");
        Fixture.MovableClock clock = new Fixture.MovableClock();
        ODataClient client = Fixture.client(Fixture.oauth(base), new Fixture.RecordingSleeper(), clock);

        client.execute(read(), true);
        clock.advance(Duration.ofHours(23));
        client.execute(read(), true);
        SERVER.verify(1, postRequestedFor(urlEqualTo("/oauth/token")));

        clock.advance(Duration.ofHours(2));
        client.execute(read(), true);
        SERVER.verify(2, postRequestedFor(urlEqualTo("/oauth/token")));
    }

    @Test
    void aNonNumericExpiresInStillFails() {
        stubTokenBody("{\"access_token\":\"tok-1\",\"token_type\":\"Bearer\",\"expires_in\":\"soon\"}");
        ODataClient client = Fixture.client(Fixture.oauth(base), new Fixture.RecordingSleeper(), Clock.systemUTC());

        assertThatThrownBy(() -> client.execute(read(), true))
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("expires_in");
    }
}
