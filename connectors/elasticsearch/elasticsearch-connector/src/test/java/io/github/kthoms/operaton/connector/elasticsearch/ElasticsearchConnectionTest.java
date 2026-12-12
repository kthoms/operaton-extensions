/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.elastic.clients.json.JsonData;
import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.elasticsearch.internal.RawSearch;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The connection against a stub server: credentials, error mapping, product check, timeouts, endpoint failover. */
class ElasticsearchConnectionTest {

    private HttpServer server;
    private ElasticsearchConnection connection;
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final AtomicInteger hits = new AtomicInteger();

    /** A stub that answers like Elasticsearch does: with the product header. */
    private String start(int status, String body, boolean productHeader) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            if (productHeader) {
                exchange.getResponseHeaders().add("X-Elastic-Product", "Elasticsearch");
            }
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private String start(int status, String body) throws IOException {
        return start(status, body, true);
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
        if (connection != null) {
            connection.close();
        }
    }

    private ElasticsearchConnection connect(ElasticsearchConnectionProperties p) {
        connection = new ElasticsearchClientRegistry(Map.of("test", p)).connection("test");
        return connection;
    }

    private static ElasticsearchConnectionProperties props(String... uris) {
        ElasticsearchConnectionProperties p = new ElasticsearchConnectionProperties();
        p.setUris(List.of(uris));
        return p;
    }

    private static JsonData search(ElasticsearchConnection c) {
        return c.call(
                "POST /orders/_search",
                client -> RawSearch.execute(
                        client, new RawSearch.Request("/orders/_search", Map.of(), JsonData.fromJson("{}"))));
    }

    @Test
    void sendsBasicAuthAndReturnsTheAnswer() throws IOException {
        ElasticsearchConnectionProperties p = props(start(200, "{\"ok\": true}"));
        p.setUsername("alice");
        p.setPassword("secret");

        JsonData answer = search(connect(p));

        assertThat(answer.toJson().asJsonObject().getBoolean("ok")).isTrue();
        assertThat(authorizations).containsExactly("Basic YWxpY2U6c2VjcmV0");
    }

    @Test
    void changingTheCallersPropertiesAfterConstructionChangesNothing() throws IOException {
        ElasticsearchConnectionProperties p = props(start(200, "{}"));
        p.setUsername("alice");
        p.setPassword("secret");
        p.setDefaultIndex("orders");
        ElasticsearchConnection c = connect(p);

        // what a later setter, or a refresh of bound Spring properties, would do to the caller's object
        p.setUris(List.of(deadUri()));
        p.getUris().add(deadUri());
        p.setUsername("mallory");
        p.setPassword("other");
        p.setDefaultIndex("elsewhere");
        p.setMaxSize(1);
        p.setDefaultSize(1);
        p.setRefresh("true");

        search(c);

        assertThat(hits).hasValue(1);
        assertThat(authorizations).containsExactly("Basic YWxpY2U6c2VjcmV0");
        assertThat(c.defaultIndex()).isEqualTo("orders");
        assertThat(c.maxSize()).isEqualTo(10_000);
        assertThat(c.defaultSize()).isEqualTo(10);
        assertThat(c.refresh()).isEqualTo("false");
    }

    @Test
    void sendsAnApiKey() throws IOException {
        ElasticsearchConnectionProperties p = props(start(200, "{}"));
        p.setApiKey("  VnVhQ2ZHY0JDZGJrUW0tZTVhT3g6dWkybHAyYXhUTm1zeWFrdzl0dk5udw==  ");

        search(connect(p));

        assertThat(authorizations)
                .containsExactly("ApiKey VnVhQ2ZHY0JDZGJrUW0tZTVhT3g6dWkybHAyYXhUTm1zeWFrdzl0dk5udw==");
    }

    @Test
    void anApiKeyAndBasicCredentialsTogetherAreRefused() {
        ElasticsearchConnectionProperties p = props("http://127.0.0.1:9200");
        p.setApiKey("abc");
        p.setUsername("alice");
        p.setPassword("secret");

        assertThatThrownBy(() -> connect(p))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("either 'api-key' or 'username'");
    }

    @Test
    void withoutCredentialsNoAuthorizationIsSent() throws IOException {
        search(connect(props(start(200, "{}"))));

        assertThat(authorizations).containsExactly("null");
    }

    @Test
    void anErrorAnswerFailsWithTypeReasonAndStatusButNotTheQuery() throws IOException {
        String uri = start(
                400,
                "{\"error\": {\"type\": \"parsing_exception\", \"reason\": \"bad query\", \"root_cause\": []}, \"status\": 400}");

        assertThatThrownBy(() -> search(connect(props(uri))))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("parsing_exception: bad query")
                .hasMessageContaining("HTTP 400")
                .hasMessageContaining("connection 'test'")
                .satisfies(e -> assertThat(((ElasticsearchConnectorException) e).getStatus())
                        .isEqualTo(400));
    }

    @Test
    void anUnreadableErrorAnswerIsAFailureWithItsStatus() throws IOException {
        String uri = start(500, "internal server error");

        assertThatThrownBy(() -> search(connect(props(uri))))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("HTTP 500");
    }

    @Test
    void aServerThatIsNotElasticsearchIsRefused() throws IOException {
        // any proxy, an OpenSearch node or a wrong base path answers without the product header
        String uri = start(200, "{\"took\": 1}", false);

        assertThatThrownBy(() -> search(connect(props(uri))))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("connection 'test'");
    }

    @Test
    void anEmptyAnswerIsNotAnAnswerOfElasticsearch() throws IOException {
        String uri = start(200, "");

        assertThatThrownBy(() -> search(connect(props(uri)))).isInstanceOf(ElasticsearchConnectorException.class);
    }

    @Test
    void anUnreachableEndpointIsSkippedAndTheFailureOfTheOtherIsReported() throws IOException {
        String dead = deadUri();
        String live = start(200, "{}");
        ElasticsearchConnection failover = connect(props(dead, live));

        for (int i = 0; i < 4; i++) {
            search(failover);
        }

        assertThat(hits.get()).isEqualTo(4);
    }

    @Test
    void anAnswerWithAnErrorStatusOtherThanGatewayErrorsIsNotRetriedOnTheNextEndpoint() throws IOException {
        String failing = start(500, "{\"error\": {\"type\": \"x\", \"reason\": \"y\"}, \"status\": 500}");

        assertThatThrownBy(() -> search(connect(props(failing, failing))))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("HTTP 500");
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    void whenNoEndpointIsReachableTheFailureSaysSo() throws IOException {
        String dead = deadUri();

        assertThatThrownBy(() -> search(connect(props(dead))))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("cannot connect")
                .hasMessageContaining("connection 'test'");
    }

    @Test
    void aServerThatNeverAnswersFailsAtTheRequestTimeout() throws Exception {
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
        ElasticsearchConnectionProperties p =
                props("http://127.0.0.1:" + server.getAddress().getPort());
        p.setRequestTimeout(Duration.ofMillis(300));
        ElasticsearchConnection slow = connect(p);

        long start = System.nanoTime();
        try {
            assertThatThrownBy(() -> search(slow))
                    .isInstanceOf(ElasticsearchConnectorException.class)
                    .hasMessageContaining("timed out")
                    .hasMessageContaining("request-timeout")
                    .hasMessageContaining("connection 'test'");
        } finally {
            release.countDown();
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    void aServerThatStallsInTheBodyFailsAtTheRequestTimeoutToo() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            // promises 1000 bytes, sends 10, then stalls
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.getResponseHeaders().add("X-Elastic-Product", "Elasticsearch");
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
        ElasticsearchConnectionProperties p =
                props("http://127.0.0.1:" + server.getAddress().getPort());
        p.setRequestTimeout(Duration.ofMillis(500));
        ElasticsearchConnection stalling = connect(p);

        long start = System.nanoTime();
        try {
            assertThatThrownBy(() -> search(stalling))
                    .isInstanceOf(ElasticsearchConnectorException.class)
                    .hasMessageContaining("timed out");
        } finally {
            release.countDown();
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void closingTwiceIsHarmless() throws IOException {
        ElasticsearchConnection c = connect(props(start(200, "{}")));
        c.close();
        c.close();
    }

    private static String deadUri() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            return "http://127.0.0.1:" + socket.getLocalPort();
        }
    }
}
