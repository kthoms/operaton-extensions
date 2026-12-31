/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.identityscim.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.plugin.identityscim.ScimAuthenticationType;
import io.github.kthoms.operaton.plugin.identityscim.ScimSettings;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.operaton.bpm.engine.impl.identity.IdentityProviderException;

/**
 * The OAuth 2.0 token request under concurrency, against a local token endpoint (JDK HTTP server) that answers the
 * client credentials grant after a delay (https://datatracker.ietf.org/doc/html/rfc6749#section-4.4.3): concurrent
 * callers share one request, a caller that waits for another caller's request waits a bounded time, and
 * {@link ScimOAuthTokens#invalidate()} never waits for the network.
 */
@Timeout(60)
class ScimOAuthTokensConcurrencyTest {

    private static final String SECRET = "client-secret-not-real";
    private static final String TOKEN = "scim-access-token-not-real";

    private HttpServer server;
    private ExecutorService serverThreads;
    private final AtomicInteger requests = new AtomicInteger();
    private final List<Throwable> errors = new CopyOnWriteArrayList<>();
    private volatile long delayMillis;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/token", exchange -> {
            requests.incrementAndGet();
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                errors.add(e);
            }
            byte[] body = ("{\"access_token\":\"" + TOKEN + "\",\"token_type\":\"Bearer\",\"expires_in\":3600}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        serverThreads = Executors.newCachedThreadPool();
        server.setExecutor(serverThreads);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        serverThreads.shutdownNow();
        assertThat(errors).as("failures inside the stub server").isEmpty();
    }

    private ScimOAuthTokens tokens(Duration fetchWait) {
        ScimSettings.Credentials credentials = new ScimSettings.Credentials(
                ScimAuthenticationType.OAUTH2,
                null,
                null,
                null,
                "http://" + server.getAddress().getHostString() + ":"
                        + server.getAddress().getPort() + "/token",
                "operaton",
                SECRET,
                "scim");
        return new ScimOAuthTokens(
                credentials, HttpClient.newHttpClient(), Duration.ofSeconds(10), System::nanoTime, fetchWait);
    }

    private void awaitRequestInFlight() throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (requests.get() == 0) {
            assertThat(System.nanoTime() - until).as("token request in flight").isNegative();
            Thread.sleep(10);
        }
    }

    @Test
    void concurrentCallersShareOneTokenRequest() throws Exception {
        delayMillis = 300; // every thread arrives while the first token request is in flight
        ScimOAuthTokens tokens = tokens(Duration.ofSeconds(10));
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return tokens.authorizationHeader();
                }));
            }
            start.countDown();
            for (Future<String> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo("Bearer " + TOKEN);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(requests).hasValue(1);
    }

    @Test
    void aCallerWaitingForAnotherCallersTokenRequestIsBoundedAndInvalidateNeverWaits() throws Exception {
        delayMillis = 2500;
        // production waits the request timeout; a shorter wait keeps the test fast and shows that it is a bound
        ScimOAuthTokens tokens = tokens(Duration.ofMillis(400));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> holder = pool.submit(tokens::authorizationHeader);
            awaitRequestInFlight();

            long invalidateStarted = System.nanoTime();
            tokens.invalidate();
            assertThat(Duration.ofNanos(System.nanoTime() - invalidateStarted)).isLessThan(Duration.ofSeconds(1));

            long started = System.nanoTime();
            assertThatThrownBy(tokens::authorizationHeader)
                    .isInstanceOf(IdentityProviderException.class)
                    .hasMessageContaining("Waiting for the OAuth2 token request of another thread")
                    .hasMessageContaining("took longer than PT0.4S")
                    .hasMessageNotContaining(SECRET)
                    .hasMessageNotContaining(TOKEN);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo("Bearer " + TOKEN);
            assertThat(tokens.authorizationHeader()).isEqualTo("Bearer " + TOKEN);
            assertThat(requests).hasValue(1);
        } finally {
            pool.shutdownNow();
        }
    }
}
