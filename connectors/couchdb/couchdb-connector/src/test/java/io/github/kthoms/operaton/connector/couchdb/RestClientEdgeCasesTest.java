/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.couchdb.internal.RestClient;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Failure shapes of the HTTP client that {@link RestClientTest} does not cover, against a stub server. */
class RestClientEdgeCasesTest {

    private HttpServer server;
    private final CountDownLatch release = new CountDownLatch(1);

    interface Handler {
        void handle(HttpExchange exchange) throws IOException, InterruptedException;
    }

    private RestClient start(Handler handler, long maxResponseBytes, Duration timeout) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                handler.handle(exchange);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        CouchDbConnectionProperties p = new CouchDbConnectionProperties();
        p.setUrl("http://127.0.0.1:" + server.getAddress().getPort());
        p.setMaxResponseBytes(maxResponseBytes);
        p.setRequestTimeout(timeout);
        return new RestClient("stub", p, new ObjectMapper());
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
    }

    @AfterEach
    void stop() {
        release.countDown();
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void aJsonScalarOrNullAnswerIsNotACouchDbAnswer() throws Exception {
        RestClient client = start(
                exchange -> {
                    String name = exchange.getRequestURI().getPath().substring(1);
                    reply(exchange, 200, name.equals("text") ? "\"text\"" : name);
                },
                1_000_000,
                Duration.ofSeconds(10));

        for (String scalar : new String[] {"42", "null", "true", "text"}) {
            assertThatThrownBy(() -> client.execute("GET", "/" + scalar, null, Set.of()))
                    .isInstanceOf(CouchDbConnectorException.class)
                    .hasMessageContaining("returned HTTP 200 without a JSON object or array");
        }
    }

    @Test
    void anAnswerThatNeverStartsFailsWithinTheRequestTimeoutAndSaysAWriteMayHaveBeenApplied() throws Exception {
        RestClient client = start(exchange -> release.await(30, TimeUnit.SECONDS), 1_000_000, Duration.ofMillis(500));
        long start = System.nanoTime();

        assertThatThrownBy(() -> client.execute("POST", "/db", "{}", Set.of()))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isZero())
                .hasMessageContaining("timed out after PT0.5S (request-timeout)")
                .hasMessageContaining("a write may still have been applied");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    }

    @Test
    void anOversizedErrorAnswerFailsWithItsStatusAndTheCapNotWithItsText() throws Exception {
        RestClient client = start(
                exchange -> reply(exchange, 503, "{\"error\": \"" + "x".repeat(500) + "\"}"),
                100,
                Duration.ofSeconds(10));

        assertThatThrownBy(() -> client.execute("GET", "/db", null, Set.of()))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(503))
                .hasMessageContaining("returned HTTP 503 and its answer")
                .hasMessageContaining("max-response-bytes")
                .hasMessageNotContaining("xxxxxxxx");
    }

    @Test
    void anAcceptedStatusWithAForeignBodyAndAnErrorWithABrokenJsonBodyBothKeepTheirStatus() throws Exception {
        RestClient client = start(
                exchange -> {
                    if (exchange.getRequestURI().getPath().equals("/accepted")) {
                        reply(exchange, 404, "<html>gateway</html>");
                    } else {
                        reply(exchange, 500, "{\"error\": ");
                    }
                },
                1_000_000,
                Duration.ofSeconds(10));

        assertThatThrownBy(() -> client.execute("GET", "/accepted", null, Set.of(404)))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(404))
                .hasMessageContaining("returned HTTP 404 with unreadable JSON");
        assertThatThrownBy(() -> client.execute("GET", "/broken", null, Set.of()))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(500))
                .hasMessageContaining("returned HTTP 500: {\"error\":");
    }

    @Test
    void aConnectionClosedMidAnswerFailsLoudlyWithoutAStatus() throws Exception {
        RestClient client = start(
                exchange -> {
                    exchange.sendResponseHeaders(200, 1000);
                    exchange.getResponseBody().write("{\"a\":".getBytes(StandardCharsets.UTF_8));
                    exchange.getResponseBody().flush();
                    // closing with fewer bytes than announced resets the connection
                },
                1_000_000,
                Duration.ofSeconds(10));

        assertThatThrownBy(() -> client.execute("GET", "/db", null, Set.of()))
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageContaining("connection 'stub'");
    }
}
