/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.client.javarest.api.JobApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.TaskApi;
import io.github.kthoms.operaton.client.javarest.api.VersionApi;
import io.github.kthoms.operaton.client.javarest.model.CompleteTaskDto;
import io.github.kthoms.operaton.client.javarest.model.VariableValueDto;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What the client guarantees at its one chokepoint: path parameters, redirects, answers that cannot be
 * read, the timeout of the whole exchange, numbers, and one {@code HttpClient} per {@code ApiClient}.
 */
class RequestAndAnswerHandlingTest {

    private static final Path DOCUMENT = Path.of("target/openapi/openapi.json");
    private static final Path API_CLASSES = Path.of("target/classes/io/github/kthoms/operaton/client/javarest/api");
    private static final String API_PACKAGE = "io.github.kthoms.operaton.client.javarest.api.";

    private StubServer stub;

    @BeforeEach
    void start() {
        stub = new StubServer();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    // ------------------------------------------------------------------------------------------------- path parameters

    /** An operation of the document with path parameters: its operationId, path template and the Java names of the parameters. */
    record PathOperation(String operationId, String path, List<String> pathParameters) {}

    private static String camel(String name) {
        StringBuilder out = new StringBuilder();
        boolean upper = false;
        for (char c : name.toCharArray()) {
            if (c == '-' || c == '_') {
                upper = true;
            } else {
                out.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return out.toString();
    }

    private static List<PathOperation> operationsWithPathParameters() throws Exception {
        JsonNode document = new ObjectMapper().readTree(DOCUMENT.toFile());
        List<PathOperation> operations = new ArrayList<>();
        document.get("paths").fields().forEachRemaining(path -> {
            List<String> names = new ArrayList<>();
            java.util.regex.Matcher matcher =
                    java.util.regex.Pattern.compile("\\{([^}]+)}").matcher(path.getKey());
            while (matcher.find()) {
                names.add(matcher.group(1));
            }
            if (names.isEmpty()) {
                return;
            }
            path.getValue().fields().forEachRemaining(method -> {
                if (method.getValue().has("operationId")) {
                    operations.add(new PathOperation(
                            method.getValue().get("operationId").asText(),
                            path.getKey(),
                            names.stream()
                                    .map(RequestAndAnswerHandlingTest::camel)
                                    .toList()));
                }
            });
        });
        return operations;
    }

    private static Method requestMethod(String operationId) throws Exception {
        List<Method> found = new ArrayList<>();
        try (Stream<Path> files = Files.list(API_CLASSES)) {
            for (Path file : (Iterable<Path>) files.sorted()::iterator) {
                String name = file.getFileName().toString();
                if (!name.endsWith("Api.class")) {
                    continue;
                }
                for (Method m : Class.forName(API_PACKAGE + name.substring(0, name.length() - 6))
                        .getMethods()) {
                    if (m.getName().equals(operationId)
                            && m.getParameterCount() == 1
                            && m.getParameterTypes()[0].getSimpleName().startsWith("API")) {
                        found.add(m);
                    }
                }
            }
        }
        assertThat(found).as("the request-object method of " + operationId).hasSize(1);
        return found.get(0);
    }

    @Test
    void everyOperationWithAPathParameterRefusesEmptyDotAndDotDotBeforeSendingAnything() throws Exception {
        List<PathOperation> operations = operationsWithPathParameters();
        assertThat(operations)
                .as("operations with a path parameter in the document")
                .hasSizeGreaterThan(200);
        ApiClient client = stub.apiClient();

        List<String> problems = new ArrayList<>();
        int checked = 0;
        for (PathOperation operation : operations) {
            Method method = requestMethod(operation.operationId());
            for (String value : new String[] {"", ".", ".."}) {
                for (String parameter : operation.pathParameters()) {
                    // only this parameter gets the bad value; the others are fine
                    List<String> bad = List.of(parameter);
                    int before = stub.requests.size();
                    try {
                        callWithOthersFine(method, client, operation.pathParameters(), bad, value);
                        problems.add(operation.operationId() + " accepted '" + value + "' for " + parameter);
                    } catch (ApiException e) {
                        if (e.getCode() != 400 || !e.getMessage().contains("path parameter '")) {
                            problems.add(operation.operationId() + ", '" + value + "' for " + parameter + ": " + e);
                        }
                    }
                    if (stub.requests.size() != before) {
                        problems.add(operation.operationId() + " sent a request for '" + value + "' in " + parameter);
                    }
                    checked++;
                }
            }
        }
        assertThat(problems).isEmpty();
        assertThat(checked).isGreaterThan(operations.size() * 3 - 1);
    }

    private static void callWithOthersFine(
            Method method, ApiClient client, List<String> allPathParameters, List<String> bad, String badValue)
            throws Exception {
        // every path parameter except the bad one gets a good value: call() sets a single value for a list of names, so
        // the bad one is
        // set by name afterwards
        Object builder = method.getParameterTypes()[0].getMethod("newBuilder").invoke(null);
        callBuilder(builder, allPathParameters, bad, badValue);
        Object request = builder.getClass().getMethod("build").invoke(builder);
        Object api = method.getDeclaringClass().getConstructor(ApiClient.class).newInstance(client);
        try {
            method.invoke(api, request);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof ApiException apiException) {
                throw apiException;
            }
            throw e;
        }
    }

    private static void callBuilder(Object builder, List<String> pathParameters, List<String> bad, String badValue)
            throws Exception {
        for (Method setter : builder.getClass().getMethods()) {
            if (setter.getParameterCount() != 1 || setter.getDeclaringClass() == Object.class) {
                continue;
            }
            Class<?> type = setter.getParameterTypes()[0];
            Object value;
            if (bad.contains(setter.getName())) {
                value = badValue;
            } else if (pathParameters.contains(setter.getName())) {
                value = "fine";
            } else if (type == String.class) {
                value = "x";
            } else if (type == Integer.class) {
                value = 1;
            } else if (type == Long.class) {
                value = 1L;
            } else if (type == Boolean.class) {
                value = true;
            } else if (type == Double.class) {
                value = 1.0;
            } else if (type == java.math.BigDecimal.class) {
                value = java.math.BigDecimal.ONE;
            } else if (type == List.class) {
                value = new ArrayList<>(List.of("x"));
            } else if (type == Map.class) {
                value = new java.util.HashMap<>();
            } else if (type == BinaryContent.class) {
                value = BinaryContent.of("f.bin", new byte[] {1});
            } else if (type == java.time.OffsetDateTime.class || type == Object.class) {
                continue;
            } else if (type.isEnum()) {
                value = type.getEnumConstants()[0];
            } else {
                value = type.getConstructor().newInstance();
            }
            setter.invoke(builder, value);
        }
    }

    @Test
    void everyOtherCharacterOfAPathParameterStaysInItsOneSegment() throws Exception {
        String value = "a b/c?d#e%f+g\u00e4\\h;i%2E%2E";
        String encoded = "a%20b%2Fc%3Fd%23e%25f%2Bg%C3%A4%5Ch%3Bi%252E%252E";
        List<PathOperation> operations = operationsWithPathParameters();
        List<String> problems = new ArrayList<>();
        for (PathOperation operation : operations) {
            stub.requests.clear();
            Method method = requestMethod(operation.operationId());
            try {
                callWithOthersFine(
                        method, stub.apiClient(), operation.pathParameters(), operation.pathParameters(), value);
            } catch (ApiException e) {
                // the stub's {} may not be the answer the operation reads; the request is what counts
                if (e.getCode() == 400 && e.getMessage().contains("path parameter")) {
                    problems.add(operation.operationId() + ": " + e.getMessage());
                }
            }
            if (stub.requests.size() != 1) {
                problems.add(operation.operationId() + " sent " + stub.requests.size() + " requests");
                continue;
            }
            String expected = "/engine-rest" + operation.path();
            for (String parameter : operation
                    .path()
                    .replaceAll("[^{}]*\\{([^}]+)}[^{}]*", "$1,")
                    .split(",")) {
                expected = expected.replace("{" + parameter + "}", encoded);
            }
            assertThat(stub.last().path()).as(operation.operationId()).isEqualTo(expected);
        }
        assertThat(problems).isEmpty();
    }

    // ------------------------------------------------------------------------------------------------- redirects

    @Test
    void aRedirectIsAnApiExceptionAndNothingArrivesAtTheTarget() throws Exception {
        try (StubServer target = new StubServer()) {
            for (int status : new int[] {301, 302, 303, 307, 308}) {
                stub.requests.clear();
                target.requests.clear();
                stub.answering(
                        StubServer.Response.of(status, "text/html", new byte[0]).withLocation(target.baseUrl()));

                // a void operation that answers 302 to a login page is not a success
                assertThatThrownBy(() -> new TaskApi(stub.apiClient()).unclaim("t1"))
                        .as("void operation, " + status)
                        .isInstanceOfSatisfying(ApiException.class, e -> {
                            assertThat(e.getCode()).isEqualTo(status);
                            assertThat(e.getResponseHeaders().firstValue("Location"))
                                    .isPresent();
                        });
                // a POST is not turned into a GET, and its body does not go to another host
                assertThatThrownBy(() -> new TaskApi(stub.apiClient())
                                .complete(
                                        "t1",
                                        new CompleteTaskDto()
                                                .putVariablesItem(
                                                        "secret",
                                                        new VariableValueDto()
                                                                .type("String")
                                                                .value("s3cr3t"))))
                        .as("POST, " + status)
                        .isInstanceOfSatisfying(
                                ApiException.class, e -> assertThat(e.getCode()).isEqualTo(status));
                assertThat(stub.requests).as("one request each, " + status).hasSize(2);
                assertThat(target.requests)
                        .as("nothing at the target, " + status)
                        .isEmpty();
            }
        }
    }

    @Test
    void aCustomHttpClientBuilderThatFollowsRedirectsDoesNotInTheClientsOfAConfig() throws Exception {
        try (StubServer target = new StubServer()) {
            stub.answering(StubServer.Response.of(307, "text/html", new byte[0]).withLocation(target.baseUrl()));
            ApiClient client = OperatonClientConfig.builder()
                    .baseUrl(stub.baseUrl())
                    .httpClientBuilder(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.ALWAYS))
                    .build()
                    .apiClient();

            assertThatThrownBy(() -> new TaskApi(client).unclaim("t1"))
                    .isInstanceOfSatisfying(
                            ApiException.class, e -> assertThat(e.getCode()).isEqualTo(307));
            assertThat(target.requests).isEmpty();
        }
    }

    // ------------------------------------------------------------------------------------------------- answers that
    // cannot be read

    @Test
    void anErrorBodyThatIsNotValidGzipKeepsStatusHeadersAndBody() {
        stub.answering(new StubServer.Response(
                503,
                Map.of("Content-Type", "text/plain", "Content-Encoding", "gzip"),
                "plain text, not gzip".getBytes(StandardCharsets.UTF_8),
                0));

        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(503);
                    assertThat(e.getResponseHeaders().firstValue("Content-Encoding"))
                            .contains("gzip");
                    assertThat(e.getResponseBody()).isEqualTo("plain text, not gzip");
                    assertThat(e.getCause()).isNotNull();
                });
    }

    @Test
    void aGzipAnswerIsDecoded() throws Exception {
        ByteArrayOutputStream gzipped = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(gzipped)) {
            out.write("{\"version\":\"2.2.3\"}".getBytes(StandardCharsets.UTF_8));
        }
        stub.answering(new StubServer.Response(
                200, Map.of("Content-Type", "application/json", "Content-Encoding", "gzip"), gzipped.toByteArray(), 0));

        assertThat(new VersionApi(stub.apiClient()).getRestAPIVersion().getVersion())
                .isEqualTo("2.2.3");
    }

    private final List<java.net.ServerSocket> sockets = new ArrayList<>();

    /** A server that announces 500 bytes, sends the given text and closes the connection. */
    private int truncatingServer(int status, String body) throws java.io.IOException {
        java.net.ServerSocket socket = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
        sockets.add(socket);
        Thread thread = new Thread(() -> {
            try (java.net.Socket client = socket.accept()) {
                java.io.InputStream in = client.getInputStream();
                byte[] buffer = new byte[8192];
                in.read(buffer); // the request
                String head =
                        "HTTP/1.1 " + status + " X\r\nContent-Type: application/json\r\nContent-Length: 500\r\n\r\n";
                client.getOutputStream().write((head + body).getBytes(StandardCharsets.UTF_8));
                client.getOutputStream().flush();
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        thread.setDaemon(true);
        thread.start();
        return socket.getLocalPort();
    }

    private static ApiClient clientOn(int port) {
        return OperatonClientConfig.builder()
                .baseUrl("http://127.0.0.1:" + port + "/engine-rest")
                .build()
                .apiClient();
    }

    @AfterEach
    void closeSockets() throws java.io.IOException {
        for (java.net.ServerSocket socket : sockets) {
            socket.close();
        }
    }

    @Test
    void aTruncatedErrorBodyKeepsTheStatusAndWhatWasRead() throws Exception {
        int port = truncatingServer(503, "{\"type\":\"X\",\"mess");

        assertThatThrownBy(() -> new VersionApi(clientOn(port)).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(503);
                    assertThat(e.getResponseHeaders()).isNotNull();
                    assertThat(e.getResponseBody()).isEqualTo("{\"type\":\"X\",\"mess");
                    assertThat(e.getCause()).isInstanceOf(java.io.IOException.class);
                    assertThat(e.getCause()).isNotInstanceOf(HttpTimeoutException.class);
                });
    }

    @Test
    void aTruncatedSuccessBodyKeepsTheStatus() throws Exception {
        int port = truncatingServer(200, "{\"version\":");

        assertThatThrownBy(() -> new VersionApi(clientOn(port)).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(200);
                    assertThat(e.getResponseHeaders()).isNotNull();
                    assertThat(e.getResponseBody()).isEqualTo("{\"version\":");
                });
    }

    @Test
    void a200WithAnHtmlPageKeepsStatusHeadersAndBodyAndTheParserErrorAsCause() {
        String page = "<html><body>Please sign in</body></html>";
        stub.answering(StubServer.Response.of(200, "text/html", page.getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(200);
                    assertThat(e.getResponseHeaders().firstValue("Content-Type"))
                            .contains("text/html");
                    assertThat(e.getResponseBody()).isEqualTo(page);
                    assertThat(e.getCause()).isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
                    assertThat(e)
                            .hasMessageContaining("getRestAPIVersion")
                            .hasMessageContaining("/engine-rest/version");
                });
    }

    @Test
    void anUnknownCharsetOfATextAnswerIsAnApiExceptionWithStatusAndHeaders() {
        stub.answering(
                StubServer.Response.of(200, "text/plain;charset=nope-1", "trace".getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> new JobApi(stub.apiClient()).getStacktrace("j1"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(200);
                    assertThat(e.getResponseHeaders().firstValue("Content-Type"))
                            .contains("text/plain;charset=nope-1");
                    assertThat(e.getResponseBody()).isEqualTo("trace");
                    assertThat(e.getCause()).isInstanceOf(IllegalArgumentException.class);
                });
    }

    @Test
    void aMalformedFileNameHeaderDoesNotMakeTheAnswerUnreadable() throws Exception {
        for (String disposition : new String[] {
            "attachment; filename=\"x.png\"; filename*=UTF-8''100%.png",
            "attachment; filename*=nope-1''a.png; filename=\"x.png\"",
            "attachment; filename*=UTF-8''%ZZ; filename=\"x.png\""
        }) {
            stub.answering(new StubServer.Response(
                    200,
                    Map.of("Content-Type", "application/octet-stream", "Content-Disposition", disposition),
                    new byte[] {1, 2, 3},
                    0));

            BinaryContent content = new ProcessInstanceApi(stub.apiClient()).getProcessInstanceVariableBinary("p", "v");

            assertThat(content.getBytes()).as(disposition).containsExactly(1, 2, 3);
            assertThat(content.getFileName()).as(disposition).isEqualTo("x.png");
        }
    }

    @Test
    void aMalformedFileNameHeaderWithoutAPlainNameGivesNoName() {
        BinaryContent content = BinaryContent.fromResponse(
                java.net.http.HttpHeaders.of(
                        Map.of("Content-Disposition", List.of("attachment; filename*=UTF-8''100%.png")),
                        (a, b) -> true),
                new byte[] {1});

        assertThat(content.getFileName()).isNull();
    }

    @Test
    void aContentTypeWithAControlCharacterIsRefused() {
        assertThatThrownBy(() -> BinaryContent.of("a.bin", "text/plain\r\nX-Evil: 1", new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------------------------------------------- timeout of the
    // whole exchange

    @Test
    void theReadTimeoutBoundsTheBodyToo() {
        // the headers arrive at once, the body only after 3 s
        stub.answering(
                StubServer.Response.stalling(200, "{\"version\":\"2.2.3\"}".getBytes(StandardCharsets.UTF_8), 3000));
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .readTimeout(Duration.ofMillis(500))
                .build()
                .apiClient();

        long start = System.nanoTime();
        assertThatThrownBy(() -> new VersionApi(client).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCause()).isInstanceOf(HttpTimeoutException.class);
                    assertThat(e.getCode()).as("the status that had arrived").isEqualTo(200);
                });
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2500));
    }

    // ------------------------------------------------------------------------------------------------- one HttpClient
    // per ApiClient

    @Test
    void manyApiObjectsOfOneApiClientShareOneHttpClient() {
        ApiClient client = stub.apiClient();

        HttpClient first = client.getHttpClient();
        for (int i = 0; i < 50; i++) {
            new VersionApi(client);
            new TaskApi(client);
            assertThat(client.getHttpClient()).isSameAs(first);
        }
    }

    @Test
    void theHttpClientIsRebuiltOnlyWhenTheBuilderOrTheConnectTimeoutChange() {
        ApiClient client = stub.apiClient();
        HttpClient first = client.getHttpClient();

        client.setReadTimeout(Duration.ofSeconds(5));
        assertThat(client.getHttpClient()).isSameAs(first);

        client.setConnectTimeout(Duration.ofSeconds(7));
        HttpClient second = client.getHttpClient();
        assertThat(second).isNotSameAs(first);
        assertThat(second.connectTimeout()).contains(Duration.ofSeconds(7));

        client.setHttpClientBuilder(HttpClient.newBuilder());
        assertThat(client.getHttpClient()).isNotSameAs(second);
    }

    @Test
    void theClientsOfOneConfigAreIndependentWithoutACustomBuilder() {
        OperatonClientConfig config =
                OperatonClientConfig.builder().baseUrl(stub.baseUrl()).build();
        ApiClient c1 = config.apiClient();
        ApiClient c2 = config.apiClient();

        c1.setConnectTimeout(Duration.ofMillis(5));

        assertThat(c1.getHttpClient()).isNotSameAs(c2.getHttpClient());
        assertThat(c2.getHttpClient().connectTimeout()).contains(OperatonRestApi.DEFAULT_CONNECT_TIMEOUT);
    }

    // ------------------------------------------------------------------------------------------------- numbers

    @Test
    void nanAndInfinityInABodyAreRefusedAndNeverSent() {
        for (double bad : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThatThrownBy(() -> new TaskApi(stub.apiClient())
                            .complete(
                                    "t1",
                                    new CompleteTaskDto()
                                            .putVariablesItem(
                                                    "x",
                                                    new VariableValueDto()
                                                            .type("Double")
                                                            .value(bad))))
                    .as("double " + bad)
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("not JSON numbers");
            assertThatThrownBy(() -> new TaskApi(stub.apiClient())
                            .complete(
                                    "t1",
                                    new CompleteTaskDto()
                                            .putVariablesItem(
                                                    "x",
                                                    new VariableValueDto()
                                                            .type("Double")
                                                            .value((float) bad))))
                    .as("float " + bad)
                    .isInstanceOf(ApiException.class);
        }
        assertThat(stub.requests).isEmpty();
    }

    @Test
    void finiteDoublesAndFloatsAreWrittenAsNumbers() throws Exception {
        Map<String, Object> values = new TreeMap<>();
        values.put("d", 1.5d);
        values.put("f", 2.25f);
        values.put("big", 1e300);
        values.put("negative", -0.0d);

        assertThat(StubServer.offlineClient().getObjectMapper().writeValueAsString(values))
                .isEqualTo("{\"big\":1.0E300,\"d\":1.5,\"f\":2.25,\"negative\":-0.0}");
    }
}
