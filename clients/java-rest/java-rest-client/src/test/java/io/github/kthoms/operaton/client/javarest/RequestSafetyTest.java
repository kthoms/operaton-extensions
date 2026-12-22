/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.client.javarest.api.DeploymentApi;
import io.github.kthoms.operaton.client.javarest.api.HistoricVariableInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.VersionApi;
import io.github.kthoms.operaton.client.javarest.model.PatchVariablesDto;
import io.github.kthoms.operaton.client.javarest.model.VariableValueDto;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What the client sends and shows: headers, URLs in messages, content types, unpaired surrogates, the order of interceptor and
 * authentication, and the answers of a server that does not behave (raw sockets, so the bytes are the ones written here).
 */
class RequestSafetyTest {

    private static final String SECRET = "s3cr3t-value-0815";

    /** A server that answers every connection with the same bytes and keeps the request heads it was sent. */
    private static final class RawServer implements AutoCloseable {
        final ServerSocket socket;
        final List<String> heads = new CopyOnWriteArrayList<>();
        private final byte[] answer;

        RawServer(String answer) throws IOException {
            this.answer = answer.getBytes(StandardCharsets.ISO_8859_1);
            socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            Thread thread = new Thread(() -> {
                while (!socket.isClosed()) {
                    try (Socket client = socket.accept()) {
                        client.setSoTimeout(2000);
                        InputStream in = client.getInputStream();
                        ByteArrayOutputStream head = new ByteArrayOutputStream();
                        int b;
                        while ((b = in.read()) != -1) {
                            head.write(b);
                            if (head.size() >= 4
                                    && head.toString(StandardCharsets.ISO_8859_1)
                                            .endsWith("\r\n\r\n")) {
                                break;
                            }
                        }
                        heads.add(head.toString(StandardCharsets.ISO_8859_1));
                        client.getOutputStream().write(this.answer);
                        client.getOutputStream().flush();
                    } catch (IOException e) {
                        // closed, or a client that went away: the tests look at what arrived
                    }
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        ApiClient client() {
            return OperatonClientConfig.builder()
                    .baseUrl("http://127.0.0.1:" + socket.getLocalPort() + "/engine-rest")
                    .build()
                    .apiClient();
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private StubServer stub;

    @BeforeEach
    void start() {
        stub = new StubServer();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    // ---------------------------------------------------------------------------------------------- header values

    @Test
    void aHeaderValueOutsideAsciiIsRefusedByNameBecauseTheJdkWouldSendItAltered() throws Exception {
        try (RawServer server =
                new RawServer("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}")) {
            VersionApi api = new VersionApi(server.client());
            for (String value : List.of("M\u00fcller", "caf\u00e9", "\u00ff", "\u65e5\u672c", "\ud83d\ude00")) {
                assertThatThrownBy(() -> api.getRestAPIVersion(Map.of("X-Name", value)))
                        .as(value)
                        .isInstanceOfSatisfying(ApiException.class, e -> {
                            assertThat(e.getCode()).isEqualTo(400);
                            assertThat(e.getMessage()).contains("X-Name").doesNotContain(value);
                        });
            }
            assertThat(server.heads).isEmpty();

            api.getRestAPIVersion(Map.of("X-Name", "Mueller ~!"));
            assertThat(server.heads).hasSize(1);
            assertThat(server.heads.get(0)).contains("X-Name: Mueller ~!");
        }
    }

    // ---------------------------------------------------------------------------------------------- messages with a
    // URL

    @Test
    void aRefusalOrAFailureNeverShowsTheUserInfoOrTheQueryOfAUrl() throws Exception {
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .bearerToken(SECRET)
                .build()
                .apiClient();
        String host = stub.baseUrl().substring(0, stub.baseUrl().indexOf("/engine-rest"));
        URI withUserInfo = URI.create(
                host.replace("127.0.0.1", "demo:pa55word@127.0.0.1") + "/engine-rest/version?filter=hunter2");

        assertThatThrownBy(() -> HttpExchange.send(client, "probe", HttpRequest.newBuilder(withUserInfo)))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        e -> assertThat(e.getMessage())
                                .doesNotContain("pa55word")
                                .doesNotContain("demo")
                                .doesNotContain("hunter2")
                                .doesNotContain(SECRET));

        // the failure of a connection that cannot be opened, for a URL the caller built for the low-level call
        URI unreachable = URI.create("http://demo:pa55word@127.0.0.1:1/engine-rest/version?filter=hunter2");
        assertThatThrownBy(() -> HttpExchange.execute(
                        client.getHttpClient(),
                        HttpRequest.newBuilder(unreachable).build(),
                        Duration.ofSeconds(5),
                        "probe"))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        e -> assertThat(e.getMessage())
                                .doesNotContain("pa55word")
                                .doesNotContain("hunter2"));
        assertThat(stub.requests).isEmpty();
    }

    // ---------------------------------------------------------------------------------------------- interceptors

    @Test
    void aHeaderOfAnInterceptorThatTheJdkRefusesNeverShowsItsValueOrReachesTheSocket() throws Exception {
        try (RawServer server =
                new RawServer("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}")) {
            ApiClient client = server.client();
            client.setRequestInterceptor(r -> r.setHeader("X-Api-Key", SECRET + "\n"));

            assertThatThrownBy(() -> new VersionApi(client).getRestAPIVersion())
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(400);
                        assertThat(e.getMessage()).doesNotContain(SECRET);
                        assertThat(e.getCause()).isNull();
                    });
            assertThatThrownBy(() -> HttpExchange.send(
                            client, "probe", HttpRequest.newBuilder(URI.create(client.getBaseUri() + "/version"))))
                    .isInstanceOfSatisfying(
                            ApiException.class, e -> assertThat(e.getMessage()).doesNotContain(SECRET));
            assertThat(server.heads).isEmpty();
        }
    }

    @Test
    void anInterceptorThatMovesTheRequestToAnotherOriginNeverGetsTheCredentialsThereOnEitherPath() throws Exception {
        try (StubServer other = new StubServer()) {
            ApiClient client = OperatonClientConfig.builder()
                    .baseUrl(stub.baseUrl())
                    .bearerToken(SECRET)
                    .build()
                    .apiClient();
            client.setRequestInterceptor(r -> r.uri(URI.create(other.baseUrl() + "/version")));

            assertThatThrownBy(() -> new VersionApi(client).getRestAPIVersion())
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(400);
                        assertThat(e.getMessage()).doesNotContain(SECRET);
                    });
            assertThatThrownBy(() -> HttpExchange.send(
                            client, "probe", HttpRequest.newBuilder(URI.create(client.getBaseUri() + "/version"))))
                    .isInstanceOf(ApiException.class);
            assertThat(other.requests).isEmpty();
            assertThat(stub.requests).isEmpty();
        }
    }

    @Test
    void anInterceptorThatLeavesTheRequestWhereItWasStillGetsItsHeaderAndTheAuthentication() throws Exception {
        stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .bearerToken(SECRET)
                .build()
                .apiClient();
        client.setRequestInterceptor(r -> r.header("X-Trace", "abc"));

        new VersionApi(client).getRestAPIVersion();

        assertThat(stub.last().header("X-Trace")).isEqualTo("abc");
        assertThat(stub.last().header("Authorization")).isEqualTo("Bearer " + SECRET);
    }

    // ---------------------------------------------------------------------------------------------- the mapper

    @Test
    void theMapperThatGetObjectMapperReturnsCannotSwitchOffTheChecksOfTheClient() throws Exception {
        ApiClient client = stub.apiClient();
        client.getObjectMapper()
                .disable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .registerModule(new com.fasterxml.jackson.databind.module.SimpleModule());
        stub.answering(StubServer.Response.json(200, "{\"version\":\"1\"} trailing"));

        assertThatThrownBy(() -> new VersionApi(client).getRestAPIVersion())
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getCode()).isEqualTo(200));
        assertThat(client.getObjectMapper()).isNotSameAs(client.getObjectMapper());
    }

    @Test
    void aMapperOfTheCallerStillWritesDatesInTheEnginesFormAndRefusesNaN() throws Exception {
        ApiClient client = stub.apiClient();
        client.setObjectMapper(new ObjectMapper()); // none of the client's modules

        byte[] body = HttpExchange.jsonBody(
                client,
                new VariableValueDto()
                        .type("Date")
                        .value(java.time.OffsetDateTime.parse("2031-02-03T13:42:42.123456+05:30")));
        assertThat(new String(body, StandardCharsets.UTF_8)).contains("2031-02-03T13:42:42.123+0530");
        assertThatThrownBy(() -> HttpExchange.jsonBody(client, new VariableValueDto().value(Double.NaN)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("NaN");
    }

    // ---------------------------------------------------------------------------------------------- the wait for the
    // headers

    @Test
    void theWaitForTheHeadersIsBoundedByTheTimeoutAlsoForARequestBuiltWithoutOne() throws Exception {
        stub.answering(new StubServer.Response(200, Map.of("Content-Type", "application/json"), "{}".getBytes(), 4000));
        ApiClient client = stub.apiClient();
        HttpRequest request =
                HttpRequest.newBuilder(URI.create(stub.baseUrl() + "/version")).build();
        assertThat(request.timeout()).isEmpty();

        long start = System.nanoTime();
        assertThatThrownBy(() -> HttpExchange.execute(client.getHttpClient(), request, Duration.ofMillis(400), "probe"))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        e -> assertThat(e.getCause()).isInstanceOf(java.net.http.HttpTimeoutException.class));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(3000));
    }

    // ---------------------------------------------------------------------------------------------- content type

    @Test
    void aContentTypeThatWouldDamageTheBodyIsRefusedByNameForACallAndForAnInterceptor() throws Exception {
        stub.answering(StubServer.Response.json(200, "{}"));
        ApiClient client = stub.apiClient();
        DeploymentApi deployments = new DeploymentApi(client);
        ProcessInstanceApi instances = new ProcessInstanceApi(client);
        BinaryContent file = BinaryContent.of("a.bpmn", new byte[] {1});

        // an upload (multipart with a boundary): any type of the caller, application/json included
        for (String type :
                List.of("application/json", "multipart/form-data", "multipart/form-data; boundary=x", "text/plain")) {
            assertThatThrownBy(() -> deployments.createDeployment(
                            null, null, null, null, "n", null, file, Map.of("Content-Type", type)))
                    .as(type)
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(400);
                        assertThat(e.getMessage()).contains("Content-Type");
                    });
        }
        // a JSON operation: a form or a text type
        for (String type : List.of("application/x-www-form-urlencoded", "text/plain", "multipart/form-data")) {
            assertThatThrownBy(() -> instances.modifyProcessInstanceVariables(
                            "p1", new PatchVariablesDto(), Map.of("content-type", type)))
                    .as(type)
                    .isInstanceOf(ApiException.class);
        }
        assertThat(stub.requests).isEmpty();

        // the same type with another parameter is harmless
        instances.modifyProcessInstanceVariables(
                "p1", new PatchVariablesDto(), Map.of("content-type", "application/json; charset=utf-8"));
        assertThat(stub.last().header("Content-Type")).isEqualTo("application/json; charset=utf-8");

        // an interceptor
        client.setRequestInterceptor(r -> r.setHeader("Content-Type", "multipart/form-data"));
        assertThatThrownBy(() -> instances.modifyProcessInstanceVariables("p1", new PatchVariablesDto()))
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getMessage()).contains("Content-Type"));
        client.setRequestInterceptor(r -> r.setHeader("Content-Type", "application/json"));
        assertThatThrownBy(() -> deployments.createDeployment(null, null, null, null, "n", null, file, Map.of()))
                .isInstanceOf(ApiException.class);
        assertThat(stub.requests).hasSize(1);
    }

    @Test
    void anUploadStillGoesOutAsMultipartWithItsBoundaryWhenTheCallerDoesNotTouchTheType() throws Exception {
        stub.answering(StubServer.Response.json(200, "{}"));

        new DeploymentApi(stub.apiClient())
                .createDeployment(null, null, null, null, "n", null, BinaryContent.of("a.bpmn", new byte[] {1}), null);

        assertThat(stub.last().header("Content-Type")).startsWith("multipart/form-data; boundary=");
    }

    // ---------------------------------------------------------------------------------------------- unpaired
    // surrogates

    @Test
    void anUnpairedSurrogateInAPathAQueryABodyAFormFieldOrAHeaderIsRefusedAndNeverSentAsAnotherCharacter()
            throws Exception {
        ApiClient client = stub.apiClient();
        String lone = "a\ud800";
        String loneLow = "\udc00b";

        // path
        assertThatThrownBy(() -> new ProcessInstanceApi(client).deleteProcessInstanceVariable("p1", lone))
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getCode()).isEqualTo(400));
        assertThatThrownBy(() -> new ProcessInstanceApi(client).getProcessInstanceVariable("p1", loneLow, null))
                .isInstanceOf(ApiException.class);
        // query
        assertThatThrownBy(() -> new HistoricVariableInstanceApi(client)
                        .getHistoricVariableInstances(
                                HistoricVariableInstanceApi.APIGetHistoricVariableInstancesRequest.newBuilder()
                                        .variableName(lone)
                                        .build()))
                .isInstanceOf(ApiException.class);
        // body: a value, a key, a nested text
        assertThatThrownBy(() -> new ProcessInstanceApi(client)
                        .setProcessInstanceVariable(
                                "p1", "v", new VariableValueDto().type("String").value(lone)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> HttpExchange.jsonBody(client, Map.of(lone, 1))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> HttpExchange.jsonBody(client, Map.of("k", List.of(Map.of("deep", loneLow)))))
                .isInstanceOf(ApiException.class);
        // form field of a multipart body
        assertThatThrownBy(() -> new DeploymentApi(client)
                        .createDeployment(
                                null, null, null, null, lone, null, BinaryContent.of("a.bpmn", new byte[] {1}), null))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> new MultipartFormData().addText("n", lone))
                .isInstanceOf(IllegalArgumentException.class);
        // header
        assertThatThrownBy(() -> new VersionApi(client).getRestAPIVersion(Map.of("X-Name", lone)))
                .isInstanceOf(ApiException.class);
        assertThat(stub.requests).isEmpty();

        // a pair is a character, not an unpaired surrogate
        stub.answering(StubServer.Response.json(200, "{}"));
        new ProcessInstanceApi(client).deleteProcessInstanceVariable("p1", "\ud83d\ude00");
        assertThat(stub.last().path()).endsWith("%F0%9F%98%80");
    }

    // ---------------------------------------------------------------------------------------------- values of a
    // parameter

    @Test
    void aCollectionOrANonFiniteNumberWhereOneValueIsDueIsRefusedAndDatesInACollectionAreInTheEnginesForm()
            throws Exception {
        for (Object bad :
                List.of(List.of("a"), new String[] {"a"}, Map.of("a", 1), Double.NaN, Float.POSITIVE_INFINITY)) {
            assertThatThrownBy(() -> ApiClient.valueToString(bad))
                    .as(String.valueOf(bad))
                    .isInstanceOfSatisfying(
                            ApiException.class, e -> assertThat(e.getCode()).isEqualTo(400));
        }
        assertThat(ApiClient.parameterToPairs(
                        "csv",
                        "d",
                        List.of(
                                java.time.OffsetDateTime.parse("2031-02-03T13:42:42.123456+05:30"),
                                new java.util.Date(0))))
                .extracting(Pair::getValue)
                .containsExactly("2031-02-03T13%3A42%3A42.123%2B0530%2C1970-01-01T00%3A00%3A00.000%2B0000");
        assertThat(ApiClient.valueToString(1.5)).isEqualTo("1.5");
    }

    // ---------------------------------------------------------------------------------------------- answers that
    // misbehave

    @Test
    void everyStatusOutsideTwoHundredIsAnErrorForOperationsWithAndWithoutAResult() throws Exception {
        for (int status : List.of(100, 101, 199, 300, 304, 399, 400, 500, 600, 999)) {
            try (RawServer server = new RawServer(
                    "HTTP/1.1 " + status + " X\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}")) {
                ApiClient client = server.client();
                assertThatThrownBy(() -> new VersionApi(client).getRestAPIVersion())
                        .as("result " + status)
                        .isInstanceOf(ApiException.class);
                assertThatThrownBy(() ->
                                new ProcessInstanceApi(client).deleteProcessInstance("p1", null, null, null, null))
                        .as("no result " + status)
                        .isInstanceOf(ApiException.class);
                assertThatThrownBy(() -> new ProcessDefinitionApi(client).getProcessDefinitionDiagram("d1"))
                        .as("file " + status)
                        .isInstanceOf(ApiException.class);
            }
        }
    }

    @Test
    void theHeadersOfAnAnswerAreFoundWhateverTheirCaseOnASuccessAndOnAnError() throws Exception {
        String file =
                "HTTP/1.1 200 OK\r\nCONTENT-TYPE: application/pdf\r\ncontent-disposition: attachment; filename=\"a.pdf\"\r\nContent-Length: 3\r\n\r\nabc";
        try (RawServer server = new RawServer(file)) {
            BinaryContent content = new ProcessDefinitionApi(server.client()).getProcessDefinitionDiagram("d1");
            assertThat(content.getFileName()).isEqualTo("a.pdf");
            assertThat(content.getContentType()).isEqualTo("application/pdf");
        }
        String error =
                "HTTP/1.1 404 Not Found\r\nCONTENT-TYPE: text/plain; charset=UTF-16BE\r\nx-Request-ID: r-1\r\nContent-Length: 4\r\n\r\n\u0000h\u0000i";
        try (RawServer server = new RawServer(error)) {
            assertThatThrownBy(() -> new VersionApi(server.client()).getRestAPIVersion())
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(404);
                        assertThat(e.getResponseHeaders().firstValue("X-REQUEST-id"))
                                .contains("r-1");
                        assertThat(e.getResponseHeaders().map().get("x-request-id"))
                                .containsExactly("r-1");
                        assertThat(e.getResponseBody())
                                .isEqualTo("hi"); // the charset of the answer was found in the upper-case name
                    });
        }
    }

    // ---------------------------------------------------------------------------------------------- shapes of answers
    // and requests

    @Test
    void anAnswerWhoseShapeDiffersFromTheDeclaredOneInsideAListOrAMapIsAnErrorNotAnEmptyResult() throws Exception {
        record Case(String body, java.util.concurrent.Callable<Object> call) {}
        ApiClient client = stub.apiClient();
        List<Case> cases = List.of(
                new Case(
                        "[[]]",
                        () -> new DeploymentApi(client)
                                .getDeployments(DeploymentApi.APIGetDeploymentsRequest.newBuilder()
                                        .build())),
                new Case(
                        "[[{}]]",
                        () -> new DeploymentApi(client)
                                .getDeployments(DeploymentApi.APIGetDeploymentsRequest.newBuilder()
                                        .build())),
                new Case(
                        "[1]",
                        () -> new DeploymentApi(client)
                                .getDeployments(DeploymentApi.APIGetDeploymentsRequest.newBuilder()
                                        .build())),
                new Case(
                        "{\"deployedProcessDefinitions\":[]}",
                        () -> new DeploymentApi(client)
                                .createDeployment(
                                        null,
                                        null,
                                        null,
                                        null,
                                        "n",
                                        null,
                                        BinaryContent.of("a.bpmn", new byte[] {1}),
                                        null)),
                new Case(
                        "{\"deployedProcessDefinitions\":{\"k\":[]}}",
                        () -> new DeploymentApi(client)
                                .createDeployment(
                                        null,
                                        null,
                                        null,
                                        null,
                                        "n",
                                        null,
                                        BinaryContent.of("a.bpmn", new byte[] {1}),
                                        null)),
                new Case(
                        "{\"links\":[[]]}",
                        () -> new DeploymentApi(client)
                                .createDeployment(
                                        null,
                                        null,
                                        null,
                                        null,
                                        "n",
                                        null,
                                        BinaryContent.of("a.bpmn", new byte[] {1}),
                                        null)));
        for (Case c : cases) {
            stub.answering(StubServer.Response.json(200, c.body()));
            assertThatThrownBy(c.call()::call).as(c.body()).isInstanceOf(ApiException.class);
        }
    }

    @Test
    void aFilterOfARequestIsNeverDroppedByTheClientBecauseTheRequestsAreTypedAndHaveNoBagOfUnknownFields()
            throws Exception {
        io.github.kthoms.operaton.client.javarest.model.DeleteHistoricProcessInstancesDto request =
                new io.github.kthoms.operaton.client.javarest.model.DeleteHistoricProcessInstancesDto()
                        .historicProcessInstanceQuery(
                                new io.github.kthoms.operaton.client.javarest.model.HistoricProcessInstanceQueryDto()
                                        .processDefinitionKey("order"));
        String json = new String(HttpExchange.jsonBody(stub.apiClient(), request), StandardCharsets.UTF_8);
        assertThat(json).contains("\"processDefinitionKey\":\"order\"");

        // there is no untyped way to add a field to a model, and no model keeps unknown fields of an answer for sending
        try (java.util.stream.Stream<Path> files = java.nio.file.Files.list(Path.of(
                "target/generated-sources/openapi/src/main/java/io/github/kthoms/operaton/client/javarest/model"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                assertThat(java.nio.file.Files.readString(file))
                        .as(file.getFileName().toString())
                        .doesNotContain("JsonAnySetter")
                        .doesNotContain("JsonAnyGetter");
            }
        }
    }
}
