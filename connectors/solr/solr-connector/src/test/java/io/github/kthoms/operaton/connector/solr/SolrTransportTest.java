/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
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

    // ---- what the stub saw

    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile Supplier<byte[]> answer = () -> FakeSolr.queryAnswer(List.of());

    /** One request as the stub received it; a body is read as text (ISO-8859-1), a javabin body is not meant to be parsed. */
    private record Seen(String method, String path, String rawQuery, String body) {

        /** Every request parameter, from the URL and, for a select, from the form encoded body. */
        Map<String, List<String>> parameters() {
            Map<String, List<String>> all = new LinkedHashMap<>();
            addForm(all, rawQuery);
            if (path.endsWith("/select")) {
                addForm(all, body);
            }
            return all;
        }

        private static void addForm(Map<String, List<String>> all, String form) {
            if (form == null || form.isEmpty()) {
                return;
            }
            for (String pair : form.split("&")) {
                int eq = pair.indexOf('=');
                String name = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
                String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                all.computeIfAbsent(name, k -> new ArrayList<>()).add(value);
            }
        }
    }

    /** A stub that records every request and answers with {@link #status} and {@link #answer}. */
    private String recording() throws IOException {
        return start(exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            seen.add(new Seen(
                    exchange.getRequestMethod(),
                    exchange.getRequestURI().getPath(),
                    exchange.getRequestURI().getRawQuery(),
                    new String(body, StandardCharsets.ISO_8859_1)));
            FakeSolr.sendJavabin(exchange, status, answer.get());
        });
    }

    private static SolrConnectionProperties properties(String url, Consumer<SolrConnectionProperties> change) {
        SolrConnectionProperties p = new SolrConnectionProperties();
        p.setBaseUrl(url);
        p.setCollection("documents");
        change.accept(p);
        return p;
    }

    private static Map<String, Object> execute(
            String url,
            Consumer<SolrConnectionProperties> change,
            SolrOperation operation,
            Map<String, Object> inputs) {
        try (SolrClientRegistry registry = new SolrClientRegistry(Map.of("default", properties(url, change)))) {
            return new SolrOperations(registry).execute(operation, inputs);
        }
    }

    private static Map<String, Object> inputs(Object... keysAndValues) {
        return SolrSupport.in(keysAndValues);
    }

    private static void assertNoneOf(Throwable failure, String... secrets) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage()))
                    .as(t.getClass().getName())
                    .doesNotContain(secrets);
        }
    }

    // ---- what the connector sends

    @Test
    void everyQueryRequestSwitchesMacroExpansionOff() throws IOException {
        String url = recording();

        execute(url, p -> {}, SolrOperation.QUERY, inputs());
        execute(
                url,
                p -> {},
                SolrOperation.QUERY,
                inputs(
                        "query",
                        "{!term f=owner_s v=$p_owner}",
                        "filterQueries",
                        List.of("kind_s:invoice"),
                        "parameters",
                        Map.of("p_owner", "alice")));
        answer = () -> FakeSolr.queryAnswer(
                List.of(), Map.of(), Map.of("kind_s", Map.of("invoice", 1)), Map.of("amount_i:[1 TO 5]", 1));
        execute(
                url,
                p -> {},
                SolrOperation.QUERY,
                inputs("facetFields", "kind_s", "facetQueries", "amount_i:[1 TO 5]"));

        assertThat(seen).hasSize(3);
        for (Seen request : seen) {
            assertThat(request.parameters().get("expandMacros"))
                    .as("expandMacros of %s", request.path())
                    .containsExactly("false");
        }
    }

    @Test
    void aDeleteByQueryRequestSwitchesMacroExpansionOffToo() throws IOException {
        String url = recording();

        execute(url, p -> {}, SolrOperation.DELETE, inputs("query", "kind_s:invoice"));

        assertThat(seen).hasSize(1);
        assertThat(seen.get(0).parameters().get("expandMacros")).containsExactly("false");
    }

    @Test
    void aBigDecimalParameterIsSentAsPlainText() throws IOException {
        String url = recording();
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("1E+3", "1000");
        expected.put("1.5E-3", "0.0015");
        expected.put("2.50", "2.50");
        expected.put("-1E+2", "-100");

        for (Map.Entry<String, String> e : expected.entrySet()) {
            seen.clear();
            execute(
                    url,
                    p -> {},
                    SolrOperation.QUERY,
                    inputs(
                            "query",
                            "{!term f=amount_d v=$p_amount}",
                            "parameters",
                            Map.of("p_amount", new BigDecimal(e.getKey()))));

            assertThat(seen).hasSize(1);
            assertThat(seen.get(0).parameters().get("p_amount")).as(e.getKey()).containsExactly(e.getValue());
        }
    }

    @Test
    void aListParameterIsSentAsOneMultiValuedParameter() throws IOException {
        String url = recording();

        execute(
                url,
                p -> {},
                SolrOperation.QUERY,
                inputs(
                        "query",
                        "{!terms f=kind_s v=$p_kinds}",
                        "filterQueries",
                        "{!term f=owner_s v=$p_owner}",
                        "parameters",
                        Map.of("p_kinds", List.of("invoice", "receipt"), "p_owner", "alice")));

        assertThat(seen).hasSize(1);
        Map<String, List<String>> parameters = seen.get(0).parameters();
        assertThat(parameters.get("p_kinds")).containsExactly("invoice", "receipt");
        assertThat(parameters.get("p_owner")).containsExactly("alice");
    }

    @Test
    void anAtomicUpdateUsesTheIdFieldOfTheConnection() throws IOException {
        String url = recording();

        execute(
                url,
                p -> p.setIdField("doc_key"),
                SolrOperation.ATOMIC_UPDATE,
                inputs("id", "42", "version", 7, "update", Map.of("status_s", Map.of("set", "done"))));

        assertThat(seen).hasSize(1);
        assertThat(seen.get(0).path()).isEqualTo("/solr/documents/update");
        assertThat(seen.get(0).body()).contains("doc_key", "42", "status_s", "set", "done", "_version_");
    }

    // ---- allowed-collections and join

    private record Call(String label, SolrOperation operation, Map<String, Object> inputs) {}

    private static List<Call> callsWithQueryText(String text) {
        return List.of(
                new Call("query", SolrOperation.QUERY, inputs("query", text)),
                new Call("filter query", SolrOperation.QUERY, inputs("filterQueries", List.of("kind_s:a", text))),
                new Call("facet query", SolrOperation.QUERY, inputs("facetQueries", text)),
                new Call("delete query", SolrOperation.DELETE, inputs("query", text)));
    }

    private static final Consumer<SolrConnectionProperties> RESTRICTED =
            p -> p.setAllowedCollections(new LinkedHashSet<>(List.of("documents", "archive")));

    @Test
    void aJoinWithAnIndexOutsideAllowedCollectionsIsRefusedBeforeSolrIsCalled() throws IOException {
        String url = recording();
        String needle = "needle-" + UUID.randomUUID();
        List<Call> calls = new ArrayList<>();
        calls.addAll(callsWithQueryText("{!join from=id to=id fromIndex=other}" + needle));
        calls.addAll(callsWithQueryText("{!join fromIndex=other from=id to=id}" + needle));
        // escapes that Solr removes inside a nested query before it reads the local parameters
        calls.addAll(callsWithQueryText("_query_:\"{!join from=id to=id f\\romIndex=other}" + needle + "\""));
        calls.addAll(callsWithQueryText("_query_:\"{!join from=id to=id \\u0066romIndex=other}" + needle + "\""));
        calls.addAll(callsWithQueryText("_query_:\"{!join from=id to=id \\\\u0066romIndex=other}" + needle + "\""));
        // a parameter reference could name any collection at all
        calls.add(new Call(
                "query",
                SolrOperation.QUERY,
                inputs(
                        "query",
                        "{!join from=id to=id fromIndex=$p_index}" + needle,
                        "parameters",
                        Map.of("p_index", "archive"))));
        calls.add(new Call(
                "delete query",
                SolrOperation.DELETE,
                inputs(
                        "query",
                        "{!join from=id to=id fromIndex=$p_index}" + needle,
                        "parameters",
                        Map.of("p_index", "archive"))));

        for (Call call : calls) {
            assertThatThrownBy(() -> execute(url, RESTRICTED, call.operation(), call.inputs()))
                    .as(call.label() + " " + call.inputs())
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageContaining("fromIndex")
                    .hasMessageContaining("allowed-collections")
                    .hasMessageNotContaining(needle)
                    .hasMessageNotContaining("{!join");
        }
        assertThat(seen).isEmpty();
    }

    @Test
    void aJoinWithAnAllowedIndexReachesSolr() throws IOException {
        String url = recording();
        String text = "{!join from=id to=id fromIndex=archive}id:1";
        answer = () -> FakeSolr.queryAnswer(List.of(), Map.of(), null, Map.of(text, 0));

        for (Call call : callsWithQueryText(text)) {
            seen.clear();
            execute(url, RESTRICTED, call.operation(), call.inputs());

            assertThat(seen).as(call.label()).hasSize(1);
            // the text arrives unchanged: in the select parameters, in the javabin body of a delete
            assertThat(seen.get(0).parameters().toString() + seen.get(0).body())
                    .as(call.label())
                    .contains(text);
        }
    }

    @Test
    void withoutAllowedCollectionsAJoinIsNotChecked() throws IOException {
        String url = recording();
        String text = "{!join from=id to=id fromIndex=other}id:1";
        answer = () -> FakeSolr.queryAnswer(List.of(), Map.of(), null, Map.of(text, 0));

        for (Call call : callsWithQueryText(text)) {
            seen.clear();
            execute(url, p -> {}, call.operation(), call.inputs());

            assertThat(seen).as(call.label()).hasSize(1);
        }
    }

    // ---- what Solr's refusals look like to the caller

    @Test
    void anUnquotedReasonThatEchoesAValueIsInNeitherTheMessageNorTheCauses() throws IOException {
        String url = start(
                exchange -> FakeSolr.sendJavabin(exchange, 400, FakeSolr.errorAnswer(400, "Invalid Number: 12abc")));

        assertThatThrownBy(() -> execute(
                        url,
                        p -> {},
                        SolrOperation.QUERY,
                        inputs("query", "{!field f=amount_i v=$p_amount}", "parameters", Map.of("p_amount", "12abc"))))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining(
                        "solr-query on collection 'documents' (connection 'default') failed with HTTP 400")
                .satisfies(e -> assertNoneOf(e, "12abc", "Invalid Number: 12abc"))
                .satisfies(e ->
                        assertThat(((SolrConnectorException) e).getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> execute(
                        url, p -> {}, SolrOperation.ADD, inputs("document", Map.of("id", "1", "amount_i", "12abc"))))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("solr-add on collection 'documents' (connection 'default') failed with HTTP 400")
                .satisfies(e -> assertNoneOf(e, "12abc", "Invalid Number: 12abc"));
    }

    @Test
    void aRefusalWithAJavabinErrorBodyKeepsItsStatusAndIsNeverRetried() throws IOException {
        String url = recording();
        Map<Integer, String> refusals = new LinkedHashMap<>();
        refusals.put(403, "forbidden for this user");
        refusals.put(500, "internal server error");
        refusals.put(503, "no server is available");

        for (Map.Entry<Integer, String> refusal : refusals.entrySet()) {
            int code = refusal.getKey();
            status = code;
            answer = () -> FakeSolr.errorAnswer(code, refusal.getValue());
            seen.clear();

            assertThatThrownBy(() -> execute(url, p -> {}, SolrOperation.ADD, inputs("document", Map.of("id", "1"))))
                    .as("add " + code)
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageStartingWith(
                            "solr-add on collection 'documents' (connection 'default') failed with HTTP " + code + ": ")
                    .satisfies(e ->
                            assertThat(((SolrConnectorException) e).getStatus()).isEqualTo(code));
            assertThat(seen).as("a refused write is sent once").hasSize(1);

            assertThatThrownBy(() -> execute(url, p -> {}, SolrOperation.QUERY, inputs()))
                    .as("query " + code)
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageContaining(
                            "solr-query on collection 'documents' (connection 'default') failed with HTTP " + code)
                    .satisfies(e ->
                            assertThat(((SolrConnectorException) e).getStatus()).isEqualTo(code));
            assertThat(seen).as("a refused query is sent once").hasSize(2);
        }
    }

    @Test
    void aConnectionResetInTheMiddleOfTheAnswerFails() throws IOException {
        byte[] full = FakeSolr.queryAnswer(List.of(Map.of("id", "1", "title_s", "a".repeat(200))));
        String url = start(exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
            exchange.sendResponseHeaders(200, full.length);
            exchange.getResponseBody().write(full, 0, 4);
            exchange.getResponseBody().flush();
            // fewer bytes than announced: the server drops the connection
            exchange.close();
        });

        for (SolrOperation operation : List.of(SolrOperation.QUERY, SolrOperation.ADD)) {
            Map<String, Object> in =
                    operation == SolrOperation.QUERY ? inputs() : inputs("document", Map.of("id", "1"));
            assertThatThrownBy(() -> execute(url, p -> {}, operation, in))
                    .as(operation.connectorId())
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageStartingWith(
                            operation.connectorId() + " on collection 'documents' (connection 'default') failed")
                    .hasMessageNotContaining("did not finish");
        }
    }

    @Test
    void aTruncatedJavabinAnswerAfterA200Fails() throws IOException {
        byte[] full = FakeSolr.queryAnswer(
                List.of(Map.of("id", "1", "title_s", "a".repeat(200)), Map.of("id", "2", "title_s", "b".repeat(200))));
        byte[] truncated = Arrays.copyOf(full, full.length / 2);
        String url = start(exchange -> FakeSolr.sendJavabin(exchange, truncated));

        for (SolrOperation operation : List.of(SolrOperation.QUERY, SolrOperation.ADD)) {
            Map<String, Object> in =
                    operation == SolrOperation.QUERY ? inputs() : inputs("document", Map.of("id", "1"));
            assertThatThrownBy(() -> execute(url, p -> {}, operation, in))
                    .as(operation.connectorId())
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageStartingWith(
                            operation.connectorId() + " on collection 'documents' (connection 'default') failed")
                    .hasMessageNotContaining("did not finish");
        }
    }

    // ---- facet answers that do not have the shape that was asked for

    @Test
    void anAnswerWithoutTheFacetCountsOfAFieldFailsInsteadOfReturningAPartialMap() throws IOException {
        String url = recording();

        // no facet_counts at all
        assertThatThrownBy(() -> execute(url, p -> {}, SolrOperation.QUERY, inputs("facetFields", "kind_s")))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("solr-query on collection 'documents'")
                .hasMessageContaining("returned no facet counts for field 'kind_s'");

        // counts for one of the two fields
        answer = () -> FakeSolr.queryAnswer(List.of(), Map.of(), Map.of("kind_s", Map.of("invoice", 2)), null);
        assertThatThrownBy(() -> execute(url, p -> {}, SolrOperation.QUERY, inputs("facetFields", "kind_s,owner_s")))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("returned no facet counts for field 'owner_s'");

        // the complete answer works, so the failures above are about the shape
        assertThat(execute(url, p -> {}, SolrOperation.QUERY, inputs("facetFields", "kind_s")))
                .containsEntry("facets", Map.of("kind_s", Map.of("invoice", 2L)));
    }

    @Test
    void anAnswerWithoutTheCountOfAFacetQueryFailsInsteadOfReturningAPartialMap() throws IOException {
        String url = recording();

        assertThatThrownBy(
                        () -> execute(url, p -> {}, SolrOperation.QUERY, inputs("facetQueries", "amount_i:[1 TO 5]")))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("returned no count for facet query 1");

        answer = () -> FakeSolr.queryAnswer(List.of(), Map.of(), null, Map.of("amount_i:[1 TO 5]", 4));
        assertThatThrownBy(() -> execute(
                        url,
                        p -> {},
                        SolrOperation.QUERY,
                        inputs("facetQueries", List.of("amount_i:[1 TO 5]", "amount_i:[6 TO 9]"))))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("returned no count for facet query 2");

        assertThat(execute(url, p -> {}, SolrOperation.QUERY, inputs("facetQueries", "amount_i:[1 TO 5]")))
                .containsEntry("facetQueryCounts", Map.of("amount_i:[1 TO 5]", 4L));
    }

    // ---- writes that stall, callers that are interrupted

    /** Answers with the headers and four bytes of the body, then never before the test ends. */
    private HttpHandler stalled(CountDownLatch received) {
        byte[] full = FakeSolr.queryAnswer(List.of(Map.of("id", "1")));
        return exchange -> {
            exchange.getRequestBody().readAllBytes();
            received.countDown();
            exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
            exchange.sendResponseHeaders(200, full.length);
            OutputStream body = exchange.getResponseBody();
            body.write(full, 0, 4);
            body.flush();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        };
    }

    @Test
    void aStalledWriteIsAbandonedAndSaysThatSolrMayHaveAppliedIt() throws IOException {
        String url = start(stalled(new CountDownLatch(3)));
        Map<SolrOperation, Map<String, Object>> writes = new LinkedHashMap<>();
        writes.put(SolrOperation.ADD, inputs("document", Map.of("id", "1")));
        writes.put(SolrOperation.DELETE, inputs("ids", List.of("1")));
        writes.put(SolrOperation.ATOMIC_UPDATE, inputs("id", "1", "update", Map.of("status_s", Map.of("set", "done"))));

        for (Map.Entry<SolrOperation, Map<String, Object>> write : writes.entrySet()) {
            String id = write.getKey().connectorId();
            assertThatThrownBy(() -> execute(
                            url, p -> p.setRequestTimeout(Duration.ofMillis(500)), write.getKey(), write.getValue()))
                    .as(id)
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessage(id + " on collection 'documents' (connection 'default') did not finish within the"
                            + " request-timeout of PT0.5S and was abandoned; Solr may or may not have applied the"
                            + " write");
        }
    }

    private record Interrupted(Throwable failure, boolean interruptFlag) {}

    /** Calls from a thread that is interrupted once the stub has the request; returns what the thread saw. */
    private Interrupted interruptedCall(SolrOperation operation, Map<String, Object> inputs) throws Exception {
        CountDownLatch received = new CountDownLatch(1);
        String url = start(stalled(received));
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicBoolean flag = new AtomicBoolean();
        try (SolrClientRegistry registry = new SolrClientRegistry(Map.of("default", properties(url, p -> {})))) {
            SolrOperations operations = new SolrOperations(registry);
            Thread caller = new Thread(
                    () -> {
                        try {
                            operations.execute(operation, inputs);
                        } catch (SolrConnectorException e) {
                            failure.set(e);
                            flag.set(Thread.currentThread().isInterrupted());
                        }
                    },
                    "interrupted-caller");
            caller.start();
            assertThat(received.await(10, TimeUnit.SECONDS)).isTrue();
            caller.interrupt();
            caller.join(10_000);
            assertThat(caller.isAlive()).isFalse();
        }
        return new Interrupted(failure.get(), flag.get());
    }

    @Test
    void anInterruptedQueryFailsAndKeepsTheInterruptFlag() throws Exception {
        Interrupted result = interruptedCall(SolrOperation.QUERY, inputs());

        assertThat(result.failure())
                .isInstanceOf(SolrConnectorException.class)
                .hasMessage("solr-query on collection 'documents' (connection 'default') was interrupted")
                .hasCauseInstanceOf(InterruptedException.class);
        assertThat(result.interruptFlag()).isTrue();
    }

    @Test
    void anInterruptedWriteFailsKeepsTheInterruptFlagAndSaysThatSolrMayHaveAppliedIt() throws Exception {
        Interrupted result = interruptedCall(SolrOperation.ADD, inputs("document", Map.of("id", "1")));

        assertThat(result.failure())
                .isInstanceOf(SolrConnectorException.class)
                .hasMessage("solr-add on collection 'documents' (connection 'default') was interrupted; Solr may or may"
                        + " not have applied the write")
                .hasCauseInstanceOf(InterruptedException.class);
        assertThat(result.interruptFlag()).isTrue();
    }

    // ---- parallel calls on one connection

    @Test
    void fortyParallelQueriesOnOneConnectionAllSucceed() throws Exception {
        int calls = 40;
        CountDownLatch allInside = new CountDownLatch(calls);
        String url = start(exchange -> {
            allInside.countDown();
            try {
                // answers only when every call is in the server at once: proves that none waits for another
                allInside.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            FakeSolr.sendJavabin(exchange, FakeSolr.queryAnswer(List.of(Map.of("id", "1"))));
        });
        ExecutorService callers = Executors.newFixedThreadPool(calls);
        try (SolrClientRegistry registry = new SolrClientRegistry(Map.of("default", properties(url, p -> {})))) {
            SolrOperations operations = new SolrOperations(registry);
            List<Future<Map<String, Object>>> futures = new ArrayList<>();
            for (int i = 0; i < calls; i++) {
                futures.add(callers.submit(() -> operations.execute(SolrOperation.QUERY, inputs("rows", 5))));
            }
            for (Future<Map<String, Object>> future : futures) {
                assertThat(future.get(30, TimeUnit.SECONDS))
                        .containsEntry("count", 1)
                        .containsEntry("numFound", 1L);
            }
        } finally {
            callers.shutdownNow();
        }
        assertThat(allInside.getCount()).isZero();
    }

    private static List<Thread> threadsOf(String connection) {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().startsWith("solr-connector-" + connection + "-") && t.isAlive())
                .toList();
    }

    @Test
    void closingTheConnectionEndsTheThreadsOfStalledCalls() throws Exception {
        int calls = 3;
        CountDownLatch received = new CountDownLatch(calls);
        String url = start(stalled(received));
        String name = "stall-" + UUID.randomUUID().toString().substring(0, 8);
        SolrClientRegistry registry = new SolrClientRegistry(Map.of(name, properties(url, p -> {})));
        SolrOperations operations = new SolrOperations(registry);
        ExecutorService callers = Executors.newFixedThreadPool(calls);
        try {
            List<Future<Map<String, Object>>> stalledCalls = new ArrayList<>();
            for (int i = 0; i < calls; i++) {
                stalledCalls.add(
                        callers.submit(() -> operations.execute(SolrOperation.QUERY, inputs("connection", name))));
            }
            assertThat(received.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(threadsOf(name)).hasSize(calls);

            registry.close();

            for (Future<Map<String, Object>> stalledCall : stalledCalls) {
                assertThatThrownBy(() -> stalledCall.get(10, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .satisfies(e -> assertThat(e.getCause())
                                .isInstanceOf(SolrConnectorException.class)
                                .hasMessageContaining(
                                        "solr-query on collection 'documents' (connection '" + name + "') failed"));
            }
            await().atMost(Duration.ofSeconds(10)).until(() -> threadsOf(name).isEmpty());
        } finally {
            callers.shutdownNow();
            registry.close();
        }
    }
}
