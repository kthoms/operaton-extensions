/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** How the connection treats a server that answers badly: slow, too much, not Solr, redirecting. */
class SolrTransportTest {

    private HttpServer server;
    private final CountDownLatch release = new CountDownLatch(1);

    private String start(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", handler);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/solr";
    }

    @AfterEach
    void stop() {
        release.countDown();
        if (server != null) {
            server.stop(0);
        }
    }

    private static Map<String, Object> query(String url, Consumer<SolrConnectionProperties> change) {
        SolrConnectionProperties p = new SolrConnectionProperties();
        p.setBaseUrl(url);
        p.setCollection("documents");
        change.accept(p);
        try (SolrClientRegistry registry = new SolrClientRegistry(Map.of("default", p))) {
            return new SolrOperations(registry).execute(SolrOperation.QUERY, Map.of("rows", 5));
        }
    }

    @Test
    void readsAJavabinAnswer() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        String url = start(exchange -> {
            path.set(
                    exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            FakeSolr.sendJavabin(exchange, FakeSolr.queryAnswer(List.of(Map.of("id", "1", "title_s", "a"))));
        });

        Map<String, Object> out = query(url, p -> {});

        assertThat(out).containsEntry("numFound", 1L).containsEntry("count", 1);
        assertThat(out.get("result")).isEqualTo(List.of(Map.of("id", "1", "title_s", "a")));
        assertThat(path.get()).isEqualTo("POST /solr/documents/select");
    }

    @Test
    void sendsBasicAuthenticationWithEveryRequest() throws IOException {
        AtomicReference<String> authorization = new AtomicReference<>();
        String url = start(exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            FakeSolr.sendJavabin(exchange, FakeSolr.queryAnswer(List.of()));
        });

        query(url, p -> {
            p.setUsername("app");
            p.setPassword("throwaway");
        });

        assertThat(authorization.get())
                .isEqualTo("Basic "
                        + Base64.getEncoder().encodeToString("app:throwaway".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void aStalledAnswerIsAbandonedAfterTheRequestTimeout() throws IOException {
        byte[] answer = FakeSolr.queryAnswer(List.of(Map.of("id", "1")));
        String url = start(exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
            exchange.sendResponseHeaders(200, answer.length);
            OutputStream body = exchange.getResponseBody();
            body.write(answer, 0, 4);
            body.flush();
            try {
                // the rest of the body never comes before the test ends
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });

        long started = System.nanoTime();
        assertThatThrownBy(() -> query(url, p -> p.setRequestTimeout(Duration.ofMillis(500))))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessage("solr-query on collection 'documents' (connection 'default') did not finish within the"
                        + " request-timeout of PT0.5S and was abandoned");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void anAnswerOverMaxResponseBytesFails() throws IOException {
        List<Map<String, Object>> documents = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            documents.add(Map.of("id", "doc-" + i, "text_t", "x".repeat(100)));
        }
        byte[] answer = FakeSolr.queryAnswer(documents);
        String url = start(exchange -> FakeSolr.sendJavabin(exchange, answer));

        assertThatThrownBy(() -> query(url, p -> p.setMaxResponseBytes(answer.length - 1)))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("solr-query on collection 'documents' (connection 'default') failed:")
                .hasMessageContaining("larger than max-response-bytes (" + (answer.length - 1) + " bytes)");
        assertThat(query(url, p -> p.setMaxResponseBytes(answer.length))).containsEntry("count", 100);
    }

    @Test
    void anHtmlErrorPageFailsWithTheStatus() throws IOException {
        String url = start(exchange -> FakeSolr.send(
                exchange, 502, "text/html", "<html><body>Bad gateway</body></html>".getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> query(url, p -> {}))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining(
                        "solr-query on collection 'documents' (connection 'default') failed with HTTP 502")
                .satisfies(e ->
                        assertThat(((SolrConnectorException) e).getStatus()).isEqualTo(502));
    }

    @Test
    void anAnswerThatIsNotJavabinFails() throws IOException {
        String url = start(exchange ->
                FakeSolr.send(exchange, 200, "application/json", "{\"response\":{}}".getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> query(url, p -> {}))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("solr-query on collection 'documents' (connection 'default') failed");
    }

    @Test
    void aRedirectIsNotFollowed() throws IOException {
        List<String> paths = new ArrayList<>();
        String url = start(exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            exchange.getResponseHeaders().add("Location", "http://169.254.169.254/latest/meta-data");
            FakeSolr.send(exchange, 302, "text/html", new byte[0]);
        });

        assertThatThrownBy(() -> query(url, p -> {}))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("sent back a redirect (302)");
        assertThat(paths).containsExactly("/solr/documents/select");
    }

    /** Documented behaviour: Solr resolves $name of a delete by query from the URL, so values land in access logs. */
    @Test
    void theParameterValuesOfADeleteByQueryTravelInTheUrlOfADeleteByQueryAndInTheBodyOfAQuery() throws IOException {
        List<String> seen = new ArrayList<>();
        String url = start(exchange -> {
            seen.add(
                    exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " ? "
                            + exchange.getRequestURI().getRawQuery() + " | "
                            + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
            FakeSolr.sendJavabin(exchange, FakeSolr.queryAnswer(List.of()));
        });
        SolrConnectionProperties p = new SolrConnectionProperties();
        p.setBaseUrl(url);
        p.setCollection("documents");
        try (SolrClientRegistry registry = new SolrClientRegistry(Map.of("default", p))) {
            SolrOperations operations = new SolrOperations(registry);
            operations.execute(
                    SolrOperation.DELETE,
                    Map.of("query", "{!term f=owner_s v=$p_owner}", "parameters", Map.of("p_owner", "value-1")));
            operations.execute(
                    SolrOperation.QUERY,
                    Map.of("query", "{!term f=owner_s v=$p_owner}", "parameters", Map.of("p_owner", "value-2")));
        }

        assertThat(seen).hasSize(2);
        assertThat(seen.get(0)).contains("/solr/documents/update ?").contains("p_owner=value-1");
        assertThat(seen.get(1)).contains("/solr/documents/select ? null").contains("p_owner=value-2");
    }

    @Test
    void anUnreachableServerFailsNamingTheConnection() {
        assertThatThrownBy(() -> query("http://127.0.0.1:1/solr", p -> {}))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageStartingWith(
                        "solr-query on collection 'documents' (connection 'default') failed: cannot connect");
    }
}
