/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.opensearch.internal.RestClient;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The REST client against a stub server: headers, error mapping, endpoint failover. */
class RestClientTest {

    private HttpServer server;
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final AtomicInteger hits = new AtomicInteger();

    private String start(int status, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static RestClient client(OpenSearchConnectionProperties p) {
        return new RestClient("test", p, new ObjectMapper());
    }

    private static OpenSearchConnectionProperties props(String... uris) {
        OpenSearchConnectionProperties p = new OpenSearchConnectionProperties();
        p.setUris(List.of(uris));
        return p;
    }

    @Test
    void sendsBasicAuthAndParsesTheAnswer() throws IOException {
        OpenSearchConnectionProperties p = props(start(200, "{\"ok\": true}"));
        p.setUsername("alice");
        p.setPassword("secret");

        RestClient.Response response = client(p).execute("GET", "/x", null, null, Set.of());

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().get("ok").asBoolean()).isTrue();
        assertThat(authorizations).containsExactly("Basic YWxpY2U6c2VjcmV0");
    }

    @Test
    void changingTheCallersPropertiesAfterConstructionChangesNothing() throws IOException {
        String dead;
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            dead = "http://127.0.0.1:" + socket.getLocalPort();
        }
        OpenSearchConnectionProperties p = props(start(200, "{}"));
        p.setUsername("alice");
        p.setPassword("secret");
        p.setDefaultIndex("orders");
        OpenSearchConnection c = new OpenSearchClientRegistry(java.util.Map.of("c", p)).connection("c");

        // what a later setter, or a refresh of bound Spring properties, would do to the caller's object
        p.setUris(List.of(dead));
        p.getUris().add(dead);
        p.setUsername("mallory");
        p.setPassword("other");
        p.setDefaultIndex("elsewhere");
        p.setMaxSize(1);
        p.setDefaultSize(1);
        p.setRefresh("true");

        assertThat(c.rest().execute("GET", "/x", null, null, Set.of()).status()).isEqualTo(200);

        assertThat(hits.get()).isEqualTo(1);
        assertThat(authorizations).containsExactly("Basic YWxpY2U6c2VjcmV0");
        assertThat(c.defaultIndex()).isEqualTo("orders");
        assertThat(c.maxSize()).isEqualTo(10_000);
        assertThat(c.defaultSize()).isEqualTo(10);
        assertThat(c.refresh()).isEqualTo("false");
    }

    @Test
    void anErrorAnswerFailsWithTypeAndReasonAndStatus() throws IOException {
        String uri = start(
                400, "{\"error\": {\"type\": \"parsing_exception\", \"reason\": \"bad query\"}, \"status\": 400}");

        assertThatThrownBy(() -> client(props(uri))
                        .execute("POST", "/orders/_search?secret=1", "{}", "application/json", Set.of()))
                .isInstanceOf(OpenSearchConnectorException.class)
                .hasMessageContaining("parsing_exception: bad query")
                .hasMessageContaining("HTTP 400")
                .hasMessageContaining("connection 'test'")
                .hasMessageNotContaining("secret=1")
                .satisfies(e -> assertThat(((OpenSearchConnectorException) e).getStatus())
                        .isEqualTo(400));
    }

    @Test
    void anAcceptedStatusIsReturnedButNotWhenTheAnswerIsAnError() throws IOException {
        String uri = start(404, "{\"_id\": \"1\", \"found\": false}");
        assertThat(client(props(uri))
                        .execute("GET", "/i/_doc/1", null, null, Set.of(404))
                        .status())
                .isEqualTo(404);
        stop();

        String missingIndex = start(
                404,
                "{\"error\": {\"type\": \"index_not_found_exception\", \"reason\": \"no such index [i]\"}, \"status\": 404}");
        assertThatThrownBy(() -> client(props(missingIndex)).execute("GET", "/i/_doc/1", null, null, Set.of(404)))
                .hasMessageContaining("index_not_found_exception");
    }

    @Test
    void anUnacceptedNonJsonErrorShowsTheBody() throws IOException {
        String uri = start(502, "bad gateway");

        assertThatThrownBy(() -> client(props(uri)).execute("GET", "/x", null, null, Set.of()))
                .hasMessageContaining("HTTP 502: bad gateway");
    }

    @Test
    void anEmptyOrForeignAnswerIsNotAnAnswerOfOpenSearch() throws IOException {
        String empty = start(200, "");
        assertThatThrownBy(() -> client(props(empty)).execute("GET", "/x", null, null, Set.of()))
                .hasMessageContaining("returned HTTP 200");
        stop();

        // a proxy's own 404 must not become "document not found"
        String proxy404 = start(404, "<html>not found</html>");
        assertThatThrownBy(() -> client(props(proxy404)).execute("GET", "/i/_doc/1", null, null, Set.of(404)))
                .hasMessageContaining("HTTP 404");
        stop();
        String empty404 = start(404, "");
        assertThatThrownBy(() -> client(props(empty404)).execute("GET", "/i/_doc/1", null, null, Set.of(404)))
                .hasMessageContaining("HTTP 404");
    }

    @Test
    void anUnreachableEndpointIsSkippedButAFailedRequestIsNeverRetried() throws IOException {
        String dead;
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            dead = "http://127.0.0.1:" + socket.getLocalPort();
        }
        String live = start(200, "{}");
        RestClient failover = client(props(dead, live));

        for (int i = 0; i < 4; i++) {
            assertThat(failover.execute("GET", "/x", null, null, Set.of()).status())
                    .isEqualTo(200);
        }
        assertThat(hits.get()).isEqualTo(4);
        stop();

        hits.set(0);
        String failing = start(500, "{\"error\": {\"type\": \"x\", \"reason\": \"y\"}}");
        RestClient single = client(props(failing, failing));
        assertThatThrownBy(() -> single.execute("POST", "/x", "{}", "application/json", Set.of()))
                .hasMessageContaining("HTTP 500");
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    void whenNoEndpointIsReachableTheFailureSaysSo() throws IOException {
        String dead;
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            dead = "http://127.0.0.1:" + socket.getLocalPort();
        }

        assertThatThrownBy(() -> client(props(dead)).execute("GET", "/x", null, null, Set.of()))
                .isInstanceOf(OpenSearchConnectorException.class)
                .hasMessageContaining("cannot connect");
    }

    @Test
    void aServerThatNeverAnswersFailsAtTheRequestTimeoutAndIsNotRetried() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        String uri = "http://127.0.0.1:" + server.getAddress().getPort();
        OpenSearchConnectionProperties p = props(uri, uri);
        p.setRequestTimeout(Duration.ofMillis(300));

        long start = System.nanoTime();
        try {
            assertThatThrownBy(() -> client(p).execute("POST", "/x", "{}", "application/json", Set.of()))
                    .isInstanceOf(OpenSearchConnectorException.class)
                    .hasMessageContaining("timed out after PT0.3S")
                    .hasMessageContaining("connection 'test'");
        } finally {
            release.countDown();
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    void theDeadlineCoversTheBodyNotOnlyTheHeaders() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            // promises 1000 bytes, sends 10, then stalls
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write("{\"took\": 1,".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        OpenSearchConnectionProperties p =
                props("http://127.0.0.1:" + server.getAddress().getPort());
        p.setRequestTimeout(Duration.ofMillis(500));

        long start = System.nanoTime();
        try {
            assertThatThrownBy(() -> client(p).execute("GET", "/x", null, null, Set.of()))
                    .isInstanceOf(OpenSearchConnectorException.class)
                    .hasMessageContaining("timed out")
                    .hasMessageContaining("answer was not complete");
        } finally {
            release.countDown();
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void everyUnreachableEndpointIsInTheFailure() throws IOException {
        String a;
        String b;
        try (ServerSocket one = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
                ServerSocket two = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            a = "http://127.0.0.1:" + one.getLocalPort();
            b = "http://127.0.0.1:" + two.getLocalPort();
        }

        assertThatThrownBy(() -> client(props(a, b)).execute("GET", "/x", null, null, Set.of()))
                .isInstanceOf(OpenSearchConnectorException.class)
                .satisfies(e -> assertThat(e.getSuppressed()).hasSize(1));
    }

    private static final int CAP = 1_000;

    private static String jsonOfSize(int size) {
        // {"pad":"xxx"} is 10 bytes of framing around the padding
        return "{\"pad\":\"" + "x".repeat(size - 10) + "\"}";
    }

    @Test
    void maxResponseBytesAcceptsItsBounds() {
        for (long ok : new long[] {1, OpenSearchConnectionProperties.MAX_RESPONSE_BYTES_LIMIT}) {
            OpenSearchConnectionProperties p = props("http://127.0.0.1:9200");
            p.setMaxResponseBytes(ok);
            assertThat(client(p)).isNotNull();
        }
    }

    @Test
    void maxResponseBytesOutOfRangeFailsNamingTheProperty() {
        for (long bad : new long[] {0, -1, OpenSearchConnectionProperties.MAX_RESPONSE_BYTES_LIMIT + 1}) {
            OpenSearchConnectionProperties p = props("http://127.0.0.1:9200");
            p.setMaxResponseBytes(bad);
            assertThatThrownBy(() -> client(p))
                    .isInstanceOf(OpenSearchConnectorException.class)
                    .hasMessageContaining("max-response-bytes")
                    .hasMessageContaining("but is " + bad);
        }
    }

    @Test
    void anAnswerOfExactlyTheCapIsAccepted() throws IOException {
        OpenSearchConnectionProperties p = props(start(200, jsonOfSize(CAP)));
        p.setMaxResponseBytes(CAP);

        RestClient.Response response = client(p).execute("GET", "/x", null, null, Set.of());

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().get("pad").asText()).hasSize(CAP - 10);
    }

    @Test
    void anAnswerOneByteOverTheCapFailsNamingTheCap() throws IOException {
        OpenSearchConnectionProperties p = props(start(200, jsonOfSize(CAP + 1)));
        p.setMaxResponseBytes(CAP);

        assertThatThrownBy(() -> client(p).execute("GET", "/x", null, null, Set.of()))
                .isInstanceOf(OpenSearchConnectorException.class)
                .hasMessageContaining("GET http://127.0.0.1:")
                .hasMessageContaining("larger than the allowed " + CAP + " bytes")
                .hasMessageContaining("announced: " + (CAP + 1) + " bytes")
                .hasMessageContaining("max-response-bytes");
    }

    @Test
    void anAnnouncedLengthOverTheCapFailsWithoutTheBody() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            // promises 1 MiB, sends one byte and stalls: the announced size alone fails the call
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 1024 * 1024);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        OpenSearchConnectionProperties p =
                props("http://127.0.0.1:" + server.getAddress().getPort());
        p.setMaxResponseBytes(CAP);

        try {
            assertThatThrownBy(() -> client(p).execute("GET", "/x", null, null, Set.of()))
                    .isInstanceOf(OpenSearchConnectorException.class)
                    .hasMessageContaining("larger than the allowed " + CAP + " bytes")
                    .hasMessageContaining("announced: " + 1024 * 1024 + " bytes");
        } finally {
            release.countDown();
        }
    }

    @Test
    void aChunkedAnswerOverTheCapFailsNamingTheCap() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] bytes = jsonOfSize(CAP * 3).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            // length 0 means chunked transfer encoding: no Content-Length is announced
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        OpenSearchConnectionProperties p =
                props("http://127.0.0.1:" + server.getAddress().getPort());
        p.setMaxResponseBytes(CAP);

        assertThatThrownBy(() -> client(p).execute("GET", "/x", null, null, Set.of()))
                .isInstanceOf(OpenSearchConnectorException.class)
                .hasMessageContaining("larger than the allowed " + CAP + " bytes")
                .hasMessageContaining("max-response-bytes");
    }

    @Test
    void anOversizedErrorAnswerKeepsItsStatus() throws IOException {
        OpenSearchConnectionProperties p = props(start(503, jsonOfSize(CAP + 1)));
        p.setMaxResponseBytes(CAP);

        assertThatThrownBy(() -> client(p).execute("GET", "/x", null, null, Set.of()))
                .isInstanceOfSatisfying(
                        OpenSearchConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(503))
                .hasMessageContaining("returned HTTP 503")
                .hasMessageContaining("max-response-bytes");
    }

    @Test
    void aChunkedAnswerOfExactlyTheCapIsAccepted() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] bytes = jsonOfSize(CAP).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        OpenSearchConnectionProperties p =
                props("http://127.0.0.1:" + server.getAddress().getPort());
        p.setMaxResponseBytes(CAP);

        assertThat(client(p).execute("GET", "/x", null, null, Set.of()).status())
                .isEqualTo(200);
    }

    @Test
    void aMalformedContentLengthFailsTheCallBecauseTheJdkClientRejectsIt() throws Exception {
        AtomicReference<Throwable> serverFailure = new AtomicReference<>();
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            Thread thread = new Thread(() -> {
                try (java.net.Socket connection = socket.accept()) {
                    java.io.InputStream in = connection.getInputStream();
                    // read the request head up to the blank line
                    int run = 0;
                    while (run < 4) {
                        int b = in.read();
                        if (b < 0) {
                            break;
                        }
                        run = (b == '\r' || b == '\n') ? run + 1 : 0;
                    }
                    String head = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                            + "Content-Length: abc\r\nConnection: close\r\n\r\n{}";
                    connection.getOutputStream().write(head.getBytes(StandardCharsets.UTF_8));
                    connection.getOutputStream().flush();
                } catch (IOException e) {
                    serverFailure.set(e);
                }
            });
            thread.start();
            OpenSearchConnectionProperties p = props("http://127.0.0.1:" + socket.getLocalPort());
            p.setMaxResponseBytes(CAP);

            // CappedBody treats the header as not announced (see CappedBodyTest); the JDK client itself refuses it,
            // so the call fails loudly and never returns a value
            assertThatThrownBy(() -> client(p).execute("GET", "/x", null, null, Set.of()))
                    .isInstanceOf(OpenSearchConnectorException.class)
                    .hasMessageContaining("failed:");
            thread.join(10_000);
        }
        assertThat(serverFailure.get()).isNull();
    }
}
