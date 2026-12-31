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
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The HTTP client against a stub server: what it sends, how it reads answers, its bounds and its failures. */
class RestClientTest {

    private HttpServer server;
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final List<String> targets = new CopyOnWriteArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);

    interface Handler {
        void handle(HttpExchange exchange) throws IOException, InterruptedException;
    }

    private String start(Handler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            targets.add(
                    exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath());
            try {
                handler.handle(exchange);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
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

    private static CouchDbConnectionProperties props(String url) {
        CouchDbConnectionProperties p = new CouchDbConnectionProperties();
        p.setUrl(url);
        return p;
    }

    private static RestClient client(CouchDbConnectionProperties p) {
        return new RestClient("stub", p, new ObjectMapper());
    }

    @Test
    void sendsBasicAuthenticationOnlyWhenConfigured() throws Exception {
        String url = start(exchange -> reply(exchange, 200, "{\"ok\": true}"));
        CouchDbConnectionProperties p = props(url);
        p.setUsername("app");
        p.setPassword("throwaway");

        assertThat(client(p)
                        .execute("GET", "/db/doc", null, Set.of())
                        .body()
                        .path("ok")
                        .asBoolean())
                .isTrue();
        client(props(url)).execute("GET", "/db/doc", null, Set.of());

        assertThat(authorizations).containsExactly("Basic YXBwOnRocm93YXdheQ==", "null");
        assertThat(targets).containsExactly("GET /db/doc", "GET /db/doc");
    }

    @Test
    void aCouchDbErrorCarriesItsStatusErrorAndReasonButNoQuery() throws Exception {
        String url = start(
                exchange -> reply(exchange, 500, "{\"error\": \"unknown_error\", \"reason\": \"function_clause\"}"));

        assertThatThrownBy(() -> client(props(url)).execute("GET", "/db/doc?rev=1-secretish", null, Set.of()))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(500))
                .hasMessage("GET http://127.0.0.1:" + server.getAddress().getPort()
                        + "/db/doc (connection 'stub') returned HTTP 500: unknown_error: function_clause");
    }

    @Test
    void couchDbsErrorAndReasonAreShortenedInTheMessage() throws Exception {
        String url = start(exchange -> reply(
                exchange, 400, "{\"error\": \"" + "e".repeat(1000) + "\", \"reason\": \"" + "r".repeat(1000) + "\"}"));

        assertThatThrownBy(() -> client(props(url)).execute("GET", "/db/doc", null, Set.of()))
                .hasMessageContaining("e".repeat(299) + "\u2026: " + "r".repeat(299) + "\u2026")
                .hasMessageNotContaining("e".repeat(300))
                .hasMessageNotContaining("r".repeat(300));
    }

    @Test
    void aForeignErrorPageIsAbbreviatedAndAForeignSuccessIsRefused() throws Exception {
        String url = start(exchange -> {
            if (exchange.getRequestURI().getPath().equals("/error")) {
                reply(exchange, 502, "<html>" + "x".repeat(2000) + "</html>");
            } else if (exchange.getRequestURI().getPath().equals("/html")) {
                reply(exchange, 200, "<html>ok</html>");
            } else {
                reply(exchange, 200, "");
            }
        });
        RestClient client = client(props(url));

        assertThatThrownBy(() -> client.execute("GET", "/error", null, Set.of()))
                .hasMessageContaining("returned HTTP 502: <html>xxx")
                .hasMessageEndingWith("\u2026");
        assertThatThrownBy(() -> client.execute("GET", "/html", null, Set.of()))
                .hasMessageContaining("returned HTTP 200 with unreadable JSON");
        assertThatThrownBy(() -> client.execute("GET", "/empty", null, Set.of()))
                .hasMessageContaining("returned HTTP 200 without a JSON object or array");
    }

    @Test
    void anAcceptedStatusIsReturnedAndRedirectsAreNotFollowed() throws Exception {
        String url = start(exchange -> {
            if (exchange.getRequestURI().getPath().equals("/missing")) {
                reply(exchange, 404, "{\"error\": \"not_found\", \"reason\": \"missing\"}");
            } else {
                exchange.getResponseHeaders().add("Location", "http://example.org/elsewhere");
                reply(exchange, 302, "{}");
            }
        });
        RestClient client = client(props(url));

        RestClient.Response missing = client.execute("GET", "/missing", null, Set.of(404));
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.body().path("reason").asText()).isEqualTo("missing");
        assertThatThrownBy(() -> client.execute("GET", "/moved", null, Set.of()))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(302));
        assertThat(targets).containsExactly("GET /missing", "GET /moved");
    }

    @Test
    void anAnswerOverMaxResponseBytesFailsAndOneAtTheCapPasses() throws Exception {
        String body = "{\"v\": \"" + "a".repeat(100) + "\"}";
        String url = start(exchange -> reply(exchange, 200, body));
        CouchDbConnectionProperties atCap = props(url);
        atCap.setMaxResponseBytes(body.length());
        CouchDbConnectionProperties below = props(url);
        below.setMaxResponseBytes(body.length() - 1);

        assertThat(client(atCap)
                        .execute("GET", "/d", null, Set.of())
                        .body()
                        .path("v")
                        .asText())
                .hasSize(100);
        assertThatThrownBy(() -> client(below).execute("GET", "/d", null, Set.of()))
                .hasMessageContaining("answer is larger than the allowed " + (body.length() - 1) + " bytes")
                .hasMessageContaining("max-response-bytes");
    }

    @Test
    void aStalledBodyFailsWithinRequestTimeout() throws Exception {
        String url = start(exchange -> {
            exchange.sendResponseHeaders(200, 100);
            OutputStream out = exchange.getResponseBody();
            out.write("{\"v\":".getBytes(StandardCharsets.UTF_8));
            out.flush();
            // the rest of the body never comes; released when the test ends
            release.await(30, TimeUnit.SECONDS);
        });
        CouchDbConnectionProperties p = props(url);
        p.setRequestTimeout(Duration.ofMillis(500));
        long start = System.nanoTime();

        assertThatThrownBy(() -> client(p).execute("GET", "/slow", null, Set.of()))
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageContaining("timed out after PT0.5S (request-timeout)");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    }

    @Test
    void anUnreachableServerFailsWithCannotConnect() {
        assertThatThrownBy(() -> client(props("http://127.0.0.1:1")).execute("GET", "/x", null, Set.of()))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isZero())
                .hasMessageContaining("cannot connect")
                .hasMessageContaining("connection 'stub'");
    }
}
