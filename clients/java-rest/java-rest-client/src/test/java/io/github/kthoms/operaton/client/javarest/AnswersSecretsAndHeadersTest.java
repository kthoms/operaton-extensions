/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.client.javarest.api.ProcessInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.VersionApi;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Secrets never printed, answers that cannot be read, connection errors, base URL and header handling, charsets, models with passwords. */
class AnswersSecretsAndHeadersTest {

    private static final String SECRET = "s3cr3t-value-0815";

    private StubServer stub;

    @BeforeEach
    void start() {
        stub = new StubServer();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    // ----------------------------------------------------------------- printing

    @Test
    void printingTheConfigurationTheBuilderTheClientAndTheApiObjectsShowsNoSecret() throws Exception {
        for (OperatonClientConfig.Builder builder : List.of(
                OperatonClientConfig.builder().baseUrl(stub.baseUrl()).bearerToken(SECRET),
                OperatonClientConfig.builder().baseUrl(stub.baseUrl()).basicAuth("demo", SECRET))) {
            OperatonClientConfig config = builder.build();
            ApiClient client = config.apiClient();
            stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));
            VersionApi api = new VersionApi(client);
            api.getRestAPIVersion();

            List<Object> printed = List.of(builder, config, client, api);
            for (Object o : printed) {
                assertThat(String.valueOf(o))
                        .doesNotContain(SECRET)
                        .doesNotContain(java.util.Base64.getEncoder().encodeToString(("demo:" + SECRET).getBytes()));
            }
            assertThat(String.valueOf(client.getRequestInterceptor())).doesNotContain(SECRET);
        }
    }

    @Test
    void anApiExceptionPrintsNoRequestHeaderAndSoNoAuthorization() {
        stub.answering(StubServer.Response.json(500, "{\"type\":\"X\",\"message\":\"m\"}"));
        OperatonClientConfig config = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .bearerToken(SECRET)
                .build();

        assertThatThrownBy(() -> new VersionApi(config.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.toString()).doesNotContain(SECRET);
                    assertThat(e.getMessage()).doesNotContain(SECRET);
                });
    }

    // ----------------------------------------------------------------- wrong shape

    @Test
    void aValidJsonAnswerThatDoesNotFitTheTypeIsTheSameErrorAsBrokenJson() {
        for (String body : List.of("\"a string\"", "[1,2]", "{\"version\":{\"nested\":1}}")) {
            stub.answering(StubServer.Response.json(200, body));
            assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                    .as(body)
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(200);
                        assertThat(e.getResponseBody()).isEqualTo(body);
                        assertThat(e.getMessage()).contains("getRestAPIVersion").contains(body);
                        assertThat(e.getCause()).isNotNull();
                    });
        }
    }

    @Test
    void aBadDateInsideAnAnswerIsAnApiErrorWithStatusAndBody() {
        String body = "{\"id\":\"i1\",\"startTime\":\"yesterday around noon\"}";
        stub.answering(StubServer.Response.json(200, body));

        assertThatThrownBy(() -> new io.github.kthoms.operaton.client.javarest.api.HistoricProcessInstanceApi(
                                stub.apiClient())
                        .getHistoricProcessInstance("i1"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(200);
                    assertThat(e.getResponseBody()).isEqualTo(body);
                    assertThat(e.getCause()).isNotNull();
                });
    }

    // ----------------------------------------------------------------- connection
    // error

    @Test
    void aRefusedConnectionNamesItsReason() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        OperatonClientConfig config = OperatonClientConfig.builder()
                .baseUrl("http://localhost:" + port + "/engine-rest")
                .build();

        assertThatThrownBy(() -> new VersionApi(config.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isZero();
                    assertThat(e.getMessage())
                            .contains("refused or could not be opened")
                            .contains("ConnectException");
                    assertThat(e.getCause()).isInstanceOf(IOException.class);
                });
    }

    @Test
    void anUnknownHostNamesItsReason() {
        OperatonClientConfig config = OperatonClientConfig.builder()
                .baseUrl("https://no-such-host.invalid/engine-rest")
                .build();

        assertThatThrownBy(() -> new VersionApi(config.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getMessage()).contains("cannot be resolved");
                });
    }

    @Test
    void theReasonListsTheWholeCauseChain() {
        Throwable failure = new IOException("outer", new java.net.ConnectException("Connection refused"));

        assertThat(HttpExchange.reason(failure))
                .contains("IOException: outer")
                .contains("ConnectException: Connection refused")
                .contains("refused");
    }

    // ----------------------------------------------------------------- base URL,
    // headers

    @Test
    void aBaseUrlWithTrailingSlashesNeverGivesADoubleSlash() throws Exception {
        for (String suffix : List.of("/", "//", "/engine-rest/", "/engine-rest//")) {
            stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));
            String base = stub.baseUrl().replaceAll("/+$", "");
            String url =
                    suffix.startsWith("/engine-rest") ? base.replaceAll("/engine-rest$", "") + suffix : base + suffix;

            new VersionApi(OperatonClientConfig.builder().baseUrl(url).build().apiClient()).getRestAPIVersion();

            assertThat(stub.last().path()).as(url).doesNotContain("//").endsWith("/version");
        }
    }

    @Test
    void aHeaderOfACallThatTheClientAlsoSetsReplacesItAndIsNotSentTwice() throws Exception {
        stub.answering(StubServer.Response.json(200, "{\"id\":\"p1\"}"));

        new ProcessInstanceApi(stub.apiClient())
                .getProcessInstance(
                        "p1", Map.of("accept", "application/vnd.test+json", "AUTHORIZATION", "Bearer mine"));

        Map<String, List<String>> headers = stub.last().headers();
        assertThat(headers.entrySet().stream()
                        .filter(h -> h.getKey().equalsIgnoreCase("accept"))
                        .flatMap(h -> h.getValue().stream()))
                .containsExactly("application/vnd.test+json");
    }

    @Test
    void aContentTypeOfACallReplacesTheClientsAndIsNotSentTwice() throws Exception {
        stub.answering(StubServer.Response.json(200, "{}"));

        new ProcessInstanceApi(stub.apiClient())
                .modifyProcessInstanceVariables(
                        "p1",
                        new io.github.kthoms.operaton.client.javarest.model.PatchVariablesDto(),
                        Map.of("content-type", "application/json; charset=utf-8"));

        assertThat(stub.last().headers().entrySet().stream()
                        .filter(h -> h.getKey().equalsIgnoreCase("content-type"))
                        .flatMap(h -> h.getValue().stream()))
                .containsExactly("application/json; charset=utf-8");
    }

    // ----------------------------------------------------------------- credential
    // encoding

    @Test
    void basicCredentialsAreEncodedAsUtf8() throws Exception {
        stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));

        new VersionApi(OperatonClientConfig.builder()
                        .baseUrl(stub.baseUrl())
                        .basicAuth("demo", "päss€")
                        .build()
                        .apiClient())
                .getRestAPIVersion();

        String header = stub.last().header("Authorization");
        assertThat(new String(
                        java.util.Base64.getDecoder().decode(header.substring("Basic ".length())),
                        java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo("demo:päss€");
    }

    @Test
    void aBearerTokenThatIsNotPrintableAsciiIsRefusedWithoutRepeatingIt() {
        assertThatThrownBy(() -> OperatonClientConfig.builder().bearerToken("päss€"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("printable ASCII")
                .hasMessageNotContaining("päss")
                .hasMessageNotContaining("€");
    }

    // ----------------------------------------------------------------- headers in
    // errors

    @Test
    void responseHeadersAreReadableOnTheErrorButNotInItsText() {
        for (int status : new int[] {500, 302}) {
            stub.answering(new StubServer.Response(
                    status,
                    Map.of(
                            "Content-Type", "application/json",
                            "Set-Cookie", "session=" + SECRET,
                            "Location", "https://elsewhere.example/?token=" + SECRET),
                    "{\"type\":\"X\",\"message\":\"m\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    0));
            assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getMessage()).doesNotContain(SECRET);
                        assertThat(e.toString()).doesNotContain(SECRET);
                        assertThat(e.getResponseHeaders().firstValue("Set-Cookie"))
                                .contains("session=" + SECRET);
                        assertThat(e.getResponseHeaders().firstValue("Location"))
                                .isPresent();
                    });
        }
        // an unreadable 2xx
        stub.answering(new StubServer.Response(
                200, Map.of("Content-Type", "text/html", "Set-Cookie", "session=" + SECRET), "<html>".getBytes(), 0));
        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getMessage()).doesNotContain(SECRET);
                    assertThat(e.getResponseHeaders().firstValue("Set-Cookie")).isPresent();
                });
    }

    // ----------------------------------------------------------------- result
    // shapes

    private void assertUnreadable(StubServer.Response answer, java.util.concurrent.Callable<?> call, String what) {
        stub.answering(answer);
        assertThatThrownBy(call::call).as(what).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getCode()).as(what).isEqualTo(200);
            assertThat(e.getCause()).as(what + " cause").isNotNull();
        });
    }

    @Test
    void anUnreadable2xxIsNeverAnEmptyResultForAnyShapeOfResult() {
        io.github.kthoms.operaton.client.javarest.api.DeploymentApi deployments =
                new io.github.kthoms.operaton.client.javarest.api.DeploymentApi(stub.apiClient());
        ProcessInstanceApi instances = new ProcessInstanceApi(stub.apiClient());
        io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi definitions =
                new io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi(stub.apiClient());
        VersionApi version = new VersionApi(stub.apiClient());
        // model, list of models, list of strings (getDeploymentResources is a list of models: the strings come next),
        // map, untyped
        java.util.Map<String, java.util.concurrent.Callable<?>> shapes = new java.util.LinkedHashMap<>();
        shapes.put("model", () -> version.getRestAPIVersion());
        shapes.put(
                "list of models",
                () -> deployments.getDeployments(
                        io.github.kthoms.operaton.client.javarest.api.DeploymentApi.APIGetDeploymentsRequest
                                .newBuilder()
                                .build()));
        shapes.put("map", () -> instances.getProcessInstanceVariables("p1", true));
        shapes.put("model with a nested value", () -> definitions.getProcessDefinition("d1"));
        shapes.put(
                "untyped",
                () -> new io.github.kthoms.operaton.client.javarest.api.HistoricVariableInstanceApi(stub.apiClient())
                        .getHistoricVariableInstance("v1", true));

        record Bad(String name, byte[] body, String contentType) {}
        List<Bad> bads = List.of(
                new Bad("empty body", new byte[0], "application/json"),
                new Bad("null", "null".getBytes(), "application/json"),
                new Bad("html", "<html><body>Login</body></html>".getBytes(), "text/html"),
                new Bad("a string", "\"text\"".getBytes(), "application/json"),
                new Bad(
                        "bad UTF-8",
                        new byte[] {'{', '"', 'i', 'd', '"', ':', '"', (byte) 0xC3, (byte) 0x28, '"', '}'},
                        "application/json"),
                new Bad("unknown charset", "{}".getBytes(), "application/json; charset=no-such-charset"));
        for (var shape : shapes.entrySet()) {
            for (Bad bad : bads) {
                assertUnreadable(
                        StubServer.Response.of(200, bad.contentType(), bad.body()),
                        shape.getValue(),
                        shape.getKey() + " / " + bad.name());
            }
        }
        // the shapes that do not fit
        assertUnreadable(StubServer.Response.json(200, "[]"), shapes.get("map"), "map / []");
        assertUnreadable(StubServer.Response.json(200, "{}"), shapes.get("list of models"), "list / {}");
        assertUnreadable(StubServer.Response.json(200, "[1]"), shapes.get("list of models"), "list / [1]");
        assertUnreadable(StubServer.Response.json(200, "[]"), shapes.get("model"), "model / []");
    }

    @Test
    void anEmptyListAndAnEmptyMapThatAreAnswered200AreStillEmpty() throws Exception {
        stub.answering(StubServer.Response.json(200, "[]"));
        assertThat(
                        new io.github.kthoms.operaton.client.javarest.api.DeploymentApi(stub.apiClient())
                                .getDeployments(io.github.kthoms.operaton.client.javarest.api.DeploymentApi
                                        .APIGetDeploymentsRequest.newBuilder()
                                        .build()))
                .isEmpty();
        stub.answering(StubServer.Response.json(200, "{}"));
        assertThat(new ProcessInstanceApi(stub.apiClient()).getProcessInstanceVariables("p1", true))
                .isEmpty();
    }

    // ----------------------------------------------------------------- void and a
    // web page

    @Test
    void anOperationWithoutAReturnValueAnswered2xxWithAWebPageIsTheApiError() {
        stub.answering(StubServer.Response.of(200, "text/html;charset=utf-8", "<html>Login</html>".getBytes()));

        assertThatThrownBy(() ->
                        new ProcessInstanceApi(stub.apiClient()).deleteProcessInstance("p1", null, null, null, null))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(200);
                    assertThat(e.getResponseBody()).contains("Login");
                    assertThat(e.getMessage()).contains("web page");
                });
    }

    @Test
    void anOperationWithoutAReturnValueAnswered204StillWorks() throws Exception {
        stub.answering(StubServer.Response.noContent());

        new ProcessInstanceApi(stub.apiClient()).deleteProcessInstance("p1", null, null, null, null);

        assertThat(stub.last().method()).isEqualTo("DELETE");
    }

    // ----------------------------------------------------------------- raw variants

    @Test
    void theWithHttpInfoVariantsRaiseForEveryStatusOutside2xxLikeThePlainOnes() throws Exception {
        for (int status : new int[] {302, 400, 404, 500}) {
            stub.answering(StubServer.Response.json(status, "{\"type\":\"X\",\"message\":\"m\"}"));
            assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersionWithHttpInfo())
                    .as("status " + status)
                    .isInstanceOfSatisfying(
                            ApiException.class, e -> assertThat(e.getCode()).isEqualTo(status));
        }
        stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));
        ApiResponse<?> ok = new VersionApi(stub.apiClient()).getRestAPIVersionWithHttpInfo();
        assertThat(ok.getStatusCode()).isEqualTo(200);
    }

    // ----------------------------------------------------------------- timeouts

    @Test
    void aTimeoutThePlatformCannotRepresentIsRefused() {
        for (java.time.Duration tooLong :
                List.of(java.time.Duration.ofSeconds(Long.MAX_VALUE), java.time.Duration.ofDays(365L * 200))) {
            assertThatThrownBy(() -> OperatonClientConfig.builder()
                            .baseUrl(stub.baseUrl())
                            .readTimeout(tooLong)
                            .build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("readTimeout");
            assertThatThrownBy(() -> OperatonClientConfig.builder()
                            .baseUrl(stub.baseUrl())
                            .connectTimeout(tooLong)
                            .build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("connectTimeout");
        }
        // 100 years is accepted
        OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .readTimeout(java.time.Duration.ofDays(365L * 100))
                .build();
    }

    // ----------------------------------------------------------------- models with
    // a password

    @Test
    void everyModelFieldWhoseNameContainsPasswordIsMaskedInToString() throws Exception {
        java.nio.file.Path classes =
                java.nio.file.Path.of(io.github.kthoms.operaton.client.javarest.model.VariableValueDto.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI());
        List<String> checked = new java.util.ArrayList<>();
        try (var files = java.nio.file.Files.walk(classes.resolve("io/github/kthoms/operaton/client/javarest/model"))) {
            for (java.nio.file.Path file : files.filter(f -> f.toString().endsWith(".class"))
                    .filter(f -> !f.getFileName().toString().contains("$"))
                    .toList()) {
                String name = file.getFileName().toString().replace(".class", "");
                Class<?> type = Class.forName("io.github.kthoms.operaton.client.javarest.model." + name);
                for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                    if (!field.getName().toLowerCase(java.util.Locale.ROOT).contains("password")
                            || java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    Object model = type.getDeclaredConstructor().newInstance();
                    field.setAccessible(true);
                    if (field.getType() == String.class) {
                        field.set(model, SECRET);
                    }
                    String text = model.toString();
                    assertThat(text).as(name + "." + field.getName()).doesNotContain(SECRET);
                    assertThat(text).as(name + "." + field.getName()).contains("    " + field.getName() + ": *\n");
                    checked.add(name + "." + field.getName());
                }
            }
        }
        assertThat(checked).contains("UserCredentialsDto.password", "PasswordPolicyRequestDto.password");
        // a model that has no password prints its values as before
        assertThat(new io.github.kthoms.operaton.client.javarest.model.VariableValueDto()
                        .type("String")
                        .value("x")
                        .toString())
                .contains("type: JsonNullable[String]")
                .contains("value: JsonNullable[x]");
    }

    // ----------------------------------------------------------------- error body
    // charset

    @Test
    void theBodyOfAnErrorInLatin1IsReadInItsCharsetForAModelAndForABinaryOperation() {
        byte[] body = "Fehler: Größe überschritten".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        stub.answering(StubServer.Response.of(502, "text/plain; charset=ISO-8859-1", body));

        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(502);
                    assertThat(e.getResponseBody()).isEqualTo("Fehler: Größe überschritten");
                    assertThat(e.getMessage()).contains("Größe");
                });
        assertThatThrownBy(
                        () -> new io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi(stub.apiClient())
                                .getProcessDefinitionDiagram("d1"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(502);
                    assertThat(e.getResponseBody()).isEqualTo("Fehler: Größe überschritten");
                });
    }

    @Test
    void theBodyOfAnErrorThatIsNotValidUtf8IsNotDroppedAndAnUnknownCharsetFallsBackToUtf8() {
        stub.answering(StubServer.Response.of(502, "text/plain", new byte[] {'a', (byte) 0xE4, 'b'}));
        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getResponseBody()).isEqualTo("a\uFFFDb"));

        stub.answering(StubServer.Response.of(502, "text/plain; charset=no-such-charset", "grüße".getBytes()));
        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getResponseBody()).isEqualTo("grüße"));
    }

    // ----------------------------------------------------------------- redirects, base URL, default headers

    @Test
    void aBuilderSetLaterOrChangedLaterStillDoesNotFollowRedirects() throws Exception {
        ApiClient client = stub.apiClient();
        java.net.http.HttpClient.Builder later = java.net.http.HttpClient.newBuilder();
        client.setHttpClientBuilder(later);
        later.followRedirects(
                java.net.http.HttpClient.Redirect.ALWAYS); // changed after it was set, before the first call
        stub.answering(StubServer.Response.json(302, "{}").withLocation("http://127.0.0.1:1/elsewhere"));

        assertThatThrownBy(() -> new ProcessInstanceApi(client).deleteProcessInstance("p1", null, null, null, null))
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getCode()).isEqualTo(302));
        assertThat(client.getHttpClient().followRedirects()).isEqualTo(java.net.http.HttpClient.Redirect.NEVER);
        assertThat(stub.requests).hasSize(1);
    }

    @Test
    void anHttpClientThatFollowsRedirectsIsRefusedByTheLowLevelCall() {
        java.net.http.HttpClient following = java.net.http.HttpClient.newBuilder()
                .followRedirects(java.net.http.HttpClient.Redirect.ALWAYS)
                .build();
        java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder(
                        java.net.URI.create(stub.baseUrl() + "/version"))
                .build();

        assertThatThrownBy(() -> HttpExchange.execute(following, request, java.time.Duration.ofSeconds(5), "probe"))
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getMessage()).contains("follows redirects"));
        assertThat(stub.requests).isEmpty();
    }

    @Test
    void theStatusOfARedirectSurvivesABodyThatIsCutShort() throws Exception {
        java.net.ServerSocket socket = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
        Thread thread = new Thread(() -> {
            try (socket;
                    java.net.Socket client = socket.accept()) {
                client.getInputStream().read(new byte[8192]);
                client.getOutputStream()
                        .write(
                                ("HTTP/1.1 307 Temporary Redirect\r\nLocation: http://127.0.0.1:1/x\r\nContent-Length: 500\r\n\r\nmoved")
                                        .getBytes());
                client.getOutputStream().flush();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        thread.setDaemon(true);
        thread.start();
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl("http://127.0.0.1:" + socket.getLocalPort() + "/engine-rest")
                .build()
                .apiClient();

        assertThatThrownBy(() -> new ProcessInstanceApi(client).deleteProcessInstance("p1", null, null, null, null))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(307);
                    assertThat(e.getResponseBody()).isEqualTo("moved");
                    assertThat(e.getResponseHeaders().firstValue("Location")).isPresent();
                    assertThat(e.getCause()).isInstanceOf(IOException.class);
                });
    }

    @Test
    void theBaseUrlOfAClientCannotBeChangedAfterConstruction() {
        for (java.lang.reflect.Method method : ApiClient.class.getMethods()) {
            assertThat(method.getName())
                    .as("public method " + method)
                    .doesNotContainIgnoringCase("setBaseUri")
                    .doesNotContainIgnoringCase("setHost")
                    .doesNotContainIgnoringCase("setScheme")
                    .doesNotContainIgnoringCase("setPort")
                    .doesNotContainIgnoringCase("setBasePath")
                    .doesNotContainIgnoringCase("updateBaseUri");
        }
        assertThat(ApiClient.class.getConstructors()).isEmpty();
    }

    @Test
    void theClientHasNoDefaultHeadersSoNoTextFormShowsAny() {
        for (java.lang.reflect.Method method : ApiClient.class.getMethods()) {
            assertThat(method.getName()).as("public method " + method).doesNotContainIgnoringCase("defaultHeader");
        }
    }

    // ----------------------------------------------------------------- undocumented
    // 204

    @Test
    void aTextOperationAnswered204IsNothingNotAnErrorAndNotAnEmptyString() throws Exception {
        stub.answering(StubServer.Response.noContent());

        assertThat(new io.github.kthoms.operaton.client.javarest.api.JobApi(stub.apiClient()).getStacktrace("j1"))
                .isNull();
        assertThat(new io.github.kthoms.operaton.client.javarest.api.HistoricJobLogApi(stub.apiClient())
                        .getStacktraceHistoricJobLog("l1"))
                .isNull();
        assertThat(new io.github.kthoms.operaton.client.javarest.api.HistoricExternalTaskLogApi(stub.apiClient())
                        .getErrorDetailsHistoricExternalTaskLog("e1"))
                .isNull();

        stub.answering(StubServer.Response.of(200, "text/plain", "line 1\nline 2".getBytes()));
        assertThat(new io.github.kthoms.operaton.client.javarest.api.JobApi(stub.apiClient()).getStacktrace("j1"))
                .isEqualTo("line 1\nline 2");
    }
}
