/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.twilio.internal.TwilioAction;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** {@code request-timeout} bounds the whole exchange: a server that never answers, and one that stalls the body. */
class TwilioTimeoutTest {

    private static final Duration LIMIT = Duration.ofMillis(600);

    private HttpServer server;
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void stop() {
        release.countDown();
        if (server != null) {
            server.stop(0);
        }
    }

    private TwilioAccountRegistry registryFor(HttpHandler handler) throws IOException {
        return registryFor(handler, 0);
    }

    private TwilioAccountRegistry registryFor(HttpHandler handler, int maxRetries) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/", handler);
        server.start();
        String url = "http://localhost:" + server.getAddress().getPort();
        TwilioAccountConfig config = TwilioStub.main();
        config.setBaseUrl(url + "/2010-04-01");
        config.setVerifyBaseUrl(url + "/v2");
        config.setRequestTimeout(LIMIT);
        config.setMaxRetries(maxRetries);
        return new TwilioAccountRegistry(Map.of("main", config), null);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aServerThatNeverAnswersFailsWithinTheTimeout() throws IOException {
        TwilioAccountRegistry registry = registryFor(exchange -> await(release));

        long start = System.nanoTime();
        assertThatThrownBy(() -> TwilioAction.SEND_MESSAGE.execute(
                        registry, Map.of("to", TwilioStub.TO, "body", "x"), Set.of(), true, name -> null))
                .isInstanceOfSatisfying(TwilioTimeoutException.class, e -> {
                    assertThat(e.getTimeout()).isEqualTo(LIMIT);
                    assertThat(e.getMessage()).contains("timed out after").doesNotContain("5558675310");
                });
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT.multipliedBy(10));
    }

    @Test
    void aServerThatSendsHeadersAndThenStallsTheBodyFailsWithinTheTimeout() throws IOException {
        TwilioAccountRegistry registry = registryFor(exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 10_000);
            OutputStream out = exchange.getResponseBody();
            out.write("{\"sid\":".getBytes());
            out.flush();
            await(release);
        });

        long start = System.nanoTime();
        assertThatThrownBy(() -> TwilioAction.FETCH_MESSAGE.execute(
                        registry, Map.of("messageSid", TwilioStub.MESSAGE_SID), Set.of(), true, name -> null))
                .isInstanceOf(TwilioTimeoutException.class)
                .hasMessageContaining("whole exchange");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT.multipliedBy(10));
    }

    @Test
    void aTimeoutIsNotRetriedEvenWithRetriesConfigured() throws IOException {
        java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
        TwilioAccountRegistry registry = registryFor(
                exchange -> {
                    requests.incrementAndGet();
                    await(release);
                },
                3);

        assertThatThrownBy(() -> TwilioAction.FETCH_MESSAGE.execute(
                        registry, Map.of("messageSid", TwilioStub.MESSAGE_SID), Set.of(), true, name -> null))
                .isInstanceOf(TwilioTimeoutException.class);
        assertThat(requests.get()).isEqualTo(1);
    }
}
