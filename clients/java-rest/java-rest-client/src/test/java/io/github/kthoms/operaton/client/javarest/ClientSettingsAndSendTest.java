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
import io.github.kthoms.operaton.client.javarest.api.JobApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.VersionApi;
import io.github.kthoms.operaton.client.javarest.model.VariableValueDto;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Settings that take effect, interceptors, the low-level send, interrupts, dates of every type, empty files, text after the JSON, header
 * values, charsets and models that hold secrets.
 */
class ClientSettingsAndSendTest {

    private static final String SECRET = "s3cr3t-value-0815";

    private StubServer stub;
    private final List<ServerSocket> sockets = new ArrayList<>();

    @BeforeEach
    void start() {
        stub = new StubServer();
    }

    @AfterEach
    void stop() throws IOException {
        stub.close();
        for (ServerSocket socket : sockets) {
            socket.close();
        }
    }

    /** A server that announces 500 bytes after the given status line and headers, sends {@code body} and closes. */
    private ApiClient truncating(int status, String headers, String body) throws IOException {
        ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        sockets.add(socket);
        Thread thread = new Thread(() -> {
            try (Socket client = socket.accept()) {
                client.getInputStream().read(new byte[8192]);
                client.getOutputStream()
                        .write(("HTTP/1.1 " + status + " X\r\n" + headers + "Content-Length: 500\r\n\r\n" + body)
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                client.getOutputStream().flush();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        thread.setDaemon(true);
        thread.start();
        return OperatonClientConfig.builder()
                .baseUrl("http://127.0.0.1:" + socket.getLocalPort() + "/engine-rest")
                .build()
                .apiClient();
    }

    // ------------------------------------------------------------------------------------------------- empty file

    @Test
    void anEmptyFileAnswered200IsAnEmptyFileWithItsNameAndTypeAnd204IsNothing() throws Exception {
        stub.answering(new StubServer.Response(
                200,
                Map.of("Content-Type", "text/plain", "Content-Disposition", "attachment; filename=\"empty.txt\""),
                new byte[0],
                0));

        BinaryContent variable = new ProcessInstanceApi(stub.apiClient()).getProcessInstanceVariableBinary("p1", "v");
        BinaryContent resource = new DeploymentApi(stub.apiClient()).getDeploymentResourceData("d1", "r1");

        for (BinaryContent file : List.of(variable, resource)) {
            assertThat(file).isNotNull();
            assertThat(file.getBytes()).isEmpty();
            assertThat(file.size()).isZero();
            assertThat(file.getFileName()).isEqualTo("empty.txt");
            assertThat(file.getContentType()).startsWith("text/plain");
        }

        stub.answering(StubServer.Response.noContent());
        assertThat(new ProcessInstanceApi(stub.apiClient()).getProcessInstanceVariableBinary("p1", "v"))
                .isNull();
    }

    // ------------------------------------------------------------------------------------------------- text after the
    // JSON

    @Test
    void textAfterTheJsonMakesTheAnswerUnreadableForEveryShapeOfResult() {
        Map<String, Callable<?>> shapes = new LinkedHashMap<>();
        shapes.put("model", () -> new VersionApi(stub.apiClient()).getRestAPIVersion());
        shapes.put(
                "list",
                () -> new DeploymentApi(stub.apiClient())
                        .getDeployments(DeploymentApi.APIGetDeploymentsRequest.newBuilder()
                                .build()));
        shapes.put("map", () -> new ProcessInstanceApi(stub.apiClient()).getProcessInstanceVariables("p1", true));
        String[][] bodies = {{"[]<html>login", "list"}, {"{}garbage", "map"}, {"{\"version\":\"1\"} x", "model"}};
        for (String[] body : bodies) {
            stub.answering(StubServer.Response.json(200, body[0]));
            assertThatThrownBy(shapes.get(body[1])::call).as(body[0]).isInstanceOfSatisfying(ApiException.class, e -> {
                assertThat(e.getCode()).isEqualTo(200);
                assertThat(e.getResponseBody()).isEqualTo(body[0]);
                assertThat(e.getCause()).isNotNull();
            });
        }
    }

    @Test
    void anEmptyStringIsNotANumberInAnAnswer() {
        stub.answering(StubServer.Response.json(200, "{\"count\":\"\"}"));

        assertThatThrownBy(() -> new ProcessInstanceApi(stub.apiClient())
                        .getProcessInstancesCount(ProcessInstanceApi.APIGetProcessInstancesCountRequest.newBuilder()
                                .build()))
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getCode()).isEqualTo(200));
    }

    // ------------------------------------------------------------------------------------------------- dates of every
    // type

    @Test
    void everyDateTypeIsWrittenInTheEnginesFormInAQueryParameterAndInABodyAndAsAMapKey() throws Exception {
        Instant instant = Instant.parse("2031-02-03T08:12:42.123456Z");
        Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("America/New_York"));
        calendar.setTimeInMillis(instant.toEpochMilli());
        Map<String, Object> accepted = new LinkedHashMap<>();
        accepted.put("OffsetDateTime +05:30", instant.atOffset(ZoneOffset.ofHoursMinutes(5, 30)));
        accepted.put("ZonedDateTime", instant.atZone(ZoneId.of("Asia/Kolkata")));
        accepted.put("Instant", instant);
        accepted.put("Date", Date.from(instant));
        accepted.put("Timestamp", new java.sql.Timestamp(instant.toEpochMilli()));
        accepted.put("Calendar", calendar);
        accepted.put(
                "XMLGregorianCalendar",
                javax.xml.datatype.DatatypeFactory.newInstance()
                        .newXMLGregorianCalendar("2031-02-03T13:42:42.123+05:30"));
        Map<String, String> expected = Map.of(
                "OffsetDateTime +05:30", "2031-02-03T13:42:42.123+0530",
                "ZonedDateTime", "2031-02-03T13:42:42.123+0530",
                "Instant", "2031-02-03T08:12:42.123+0000",
                "Date", "2031-02-03T08:12:42.123+0000",
                "Timestamp", "2031-02-03T08:12:42.123+0000",
                "Calendar", "2031-02-03T03:12:42.123-0500",
                "XMLGregorianCalendar", "2031-02-03T13:42:42.123+0530");
        ObjectMapper mapper = StubServer.offlineClient().getObjectMapper();
        for (var entry : accepted.entrySet()) {
            String want = expected.get(entry.getKey());
            stub.answering(StubServer.Response.json(200, "[]"));
            new HistoricVariableInstanceApi(stub.apiClient())
                    .getHistoricVariableInstances(
                            HistoricVariableInstanceApi.APIGetHistoricVariableInstancesRequest.newBuilder()
                                    .variableName("d")
                                    .variableValue(entry.getValue())
                                    .build());
            assertThat(java.net.URLDecoder.decode(stub.last().rawQuery(), java.nio.charset.StandardCharsets.UTF_8))
                    .as("query " + entry.getKey())
                    .contains("variableValue=" + want);
            assertThat(mapper.readTree(mapper.writeValueAsString(
                                    new VariableValueDto().type("Date").value(entry.getValue())))
                            .get("value")
                            .asText())
                    .as("body " + entry.getKey())
                    .isEqualTo(want);
            assertThat(mapper.readTree(mapper.writeValueAsString(Map.of(entry.getValue(), 1)))
                            .fieldNames()
                            .next())
                    .as("map key " + entry.getKey())
                    .isEqualTo(want);
        }
    }

    @Test
    void aDateWithoutATimeZoneIsRefusedWithAClearMessageInAQueryParameterAndInABody() throws Exception {
        List<Object> refused = List.of(
                LocalDateTime.of(2031, 2, 3, 13, 42),
                LocalDate.of(2031, 2, 3),
                LocalTime.of(13, 42),
                OffsetTime.of(13, 42, 0, 0, ZoneOffset.UTC),
                javax.xml.datatype.DatatypeFactory.newInstance().newXMLGregorianCalendar("2031-02-03T13:42:42"),
                new java.sql.Date(0),
                new java.sql.Time(0));
        ObjectMapper mapper = StubServer.offlineClient().getObjectMapper();
        HistoricVariableInstanceApi api = new HistoricVariableInstanceApi(stub.apiClient());
        for (Object value : refused) {
            String name = value.getClass().getSimpleName();
            assertThatThrownBy(() -> api.getHistoricVariableInstances(
                            HistoricVariableInstanceApi.APIGetHistoricVariableInstancesRequest.newBuilder()
                                    .variableValue(value)
                                    .build()))
                    .as("query " + name)
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(400);
                        assertThat(e.getMessage()).contains("time zone");
                    });
            assertThatThrownBy(() -> HttpExchange.jsonBody(stub.apiClient(), new VariableValueDto().value(value)))
                    .as("body " + name)
                    .isInstanceOfSatisfying(
                            ApiException.class, e -> assertThat(e.getMessage()).contains("time zone"));
            assertThatThrownBy(() -> mapper.writeValueAsString(new VariableValueDto().value(value)))
                    .as("mapper " + name)
                    .hasMessageContaining("time zone");
        }
        assertThat(stub.requests).isEmpty();
    }

    @Test
    void theZoneOfTheMachineDoesNotChangeTheEnginesForm() {
        java.util.TimeZone before = java.util.TimeZone.getDefault();
        try {
            for (String zone : new String[] {"UTC", "Asia/Kolkata", "America/Los_Angeles", "Pacific/Kiritimati"}) {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zone));
                ZonedDateTime berlin = ZonedDateTime.of(2031, 7, 1, 12, 0, 0, 0, ZoneId.of("Europe/Berlin"));
                assertThat(OperatonDates.formatIfDate(berlin)).as(zone).isEqualTo("2031-07-01T12:00:00.000+0200");
                assertThat(OperatonDates.formatIfDate(new java.util.Date(0)))
                        .as(zone)
                        .isEqualTo("1970-01-01T00:00:00.000+0000");
                assertThat(OperatonDates.formatIfDate(java.time.Instant.parse("2031-07-01T10:00:00Z")))
                        .as(zone)
                        .isEqualTo("2031-07-01T10:00:00.000+0000");
            }
            assertThat(OperatonDates.formatIfDate("not a date")).isNull();
        } finally {
            java.util.TimeZone.setDefault(before);
        }
    }

    @Test
    void nanAndInfinityInAnArrayOrATreeNodeAreRefusedToo() {
        ObjectMapper mapper = StubServer.offlineClient().getObjectMapper();
        for (Object value : new Object[] {
            new double[] {1.0, Double.NaN},
            new float[] {Float.POSITIVE_INFINITY},
            com.fasterxml.jackson.databind.node.DoubleNode.valueOf(Double.NaN),
            com.fasterxml.jackson.databind.node.FloatNode.valueOf(Float.NEGATIVE_INFINITY)
        }) {
            assertThatThrownBy(() -> mapper.writeValueAsString(new VariableValueDto().value(value)))
                    .as(value.getClass().getSimpleName())
                    .hasMessageContaining("NaN and Infinity");
        }
        assertThat(mapper.valueToTree(new double[] {1.5, 2}).toString()).isEqualTo("[1.5,2.0]");
    }

    // ------------------------------------------------------------------------------------------------- header values

    @Test
    void aHeaderValueWithALineBreakOrAnotherBadCharacterIsRefusedWithoutShowingItAndNothingIsSent() {
        VersionApi api = new VersionApi(stub.apiClient());
        for (String value : List.of(SECRET + "\n", SECRET + "\r\nX: y", SECRET + "\u0000", SECRET + "€")) {
            assertThatThrownBy(() -> api.getRestAPIVersion(Map.of("X-Api-Key", value)))
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(400);
                        assertThat(e.getMessage()).contains("X-Api-Key").doesNotContain(SECRET);
                        assertThat(e.toString()).doesNotContain(SECRET);
                    });
        }
        // names that are not tokens, and headers the JDK keeps for itself: the value is never shown
        for (String name : List.of("bad name", "bad:name", "", "Host", "Content-Length", "Connection")) {
            assertThatThrownBy(() -> api.getRestAPIVersion(Map.of(name, SECRET)))
                    .as(name)
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(400);
                        assertThat(e.getMessage()).doesNotContain(SECRET);
                    });
        }
        assertThat(stub.requests).isEmpty();
    }

    // ------------------------------------------------------------------------------------------------- low-level send

    @Test
    void theLowLevelSendNeverSendsTheCredentialsToAnotherOriginPathOrDotSegments() throws Exception {
        try (StubServer other = new StubServer()) {
            ApiClient client = OperatonClientConfig.builder()
                    .baseUrl(stub.baseUrl())
                    .bearerToken(SECRET)
                    .build()
                    .apiClient();
            String base = stub.baseUrl();
            String host = base.substring(0, base.indexOf("/engine-rest"));
            for (String target : List.of(
                    other.baseUrl() + "/version", // another port
                    host.replace("http://", "https://") + "/engine-rest/version", // another scheme
                    host.replace("127.0.0.1", "localhost") + "/engine-rest/version", // another host
                    host + "/elsewhere", // another path
                    host + "/engine-rest-evil/version", // a path that only starts like the base path
                    host + "/engine-rest/../admin", // a dot segment
                    host + "/engine-rest/%2e%2e/admin",
                    host.replace("127.0.0.1", "user:pw@127.0.0.1") + "/engine-rest/version")) { // user info
                assertThatThrownBy(() -> HttpExchange.send(
                                client,
                                "probe",
                                HttpRequest.newBuilder(java.net.URI.create(target))
                                        .GET()))
                        .as(target)
                        .isInstanceOfSatisfying(ApiException.class, e -> {
                            assertThat(e.getCode()).isEqualTo(400);
                            assertThat(e.getMessage()).doesNotContain(SECRET);
                        });
            }
            assertThat(stub.requests).isEmpty();
            assertThat(other.requests).isEmpty();

            stub.answering(StubServer.Response.json(200, "{}"));
            HttpExchange.send(
                    client,
                    "probe",
                    HttpRequest.newBuilder(java.net.URI.create(base + "/deployment/create"))
                            .GET());
            assertThat(stub.last().header("Authorization")).isEqualTo("Bearer " + SECRET);
        }
    }

    // ------------------------------------------------------------------------------------------------- credentials

    @Test
    void aMissingPasswordAnEmptyUserAndAnEmptyTokenAreRefusedButAnEmptyPasswordIsSent() throws Exception {
        assertThatThrownBy(() -> OperatonClientConfig.builder().basicAuth("demo", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder().basicAuth(null, "pw"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder().basicAuth("", "pw"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder().bearerToken(""))
                .isInstanceOf(IllegalArgumentException.class);

        stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .basicAuth("demo", "")
                .build()
                .apiClient();
        new VersionApi(client).getRestAPIVersion();
        assertThat(stub.last().header("Authorization"))
                .isEqualTo("Basic " + java.util.Base64.getEncoder().encodeToString("demo:".getBytes()));
    }

    // ------------------------------------------------------------------------------------------------- settings

    @Test
    void theTimeoutSettersOfTheClientCheckLikeTheBuilder() {
        ApiClient client = stub.apiClient();
        for (Duration bad : List.of(Duration.ZERO, Duration.ofSeconds(-1), Duration.ofDays(365L * 400))) {
            assertThatThrownBy(() -> client.setReadTimeout(bad))
                    .as("read " + bad)
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> client.setConnectTimeout(bad))
                    .as("connect " + bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> client.setReadTimeout(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> client.setConnectTimeout(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void everySettingHasAnEffectOnARealRequestAlsoWhenItIsChangedLater() throws Exception {
        stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));
        ApiClient client = stub.apiClient();
        VersionApi api = new VersionApi(client); // created BEFORE the later changes below
        api.getRestAPIVersion();
        assertThat(stub.last().path()).isEqualTo("/engine-rest/version");

        // the read timeout, changed later, on an API object that already exists
        stub.answering(StubServer.Response.stalling(200, "{\"version\":\"1\"}".getBytes(), 3000));
        client.setReadTimeout(Duration.ofMillis(300));
        long start = System.nanoTime();
        assertThatThrownBy(api::getRestAPIVersion)
                .isInstanceOfSatisfying(
                        ApiException.class,
                        e -> assertThat(e.getCause()).isInstanceOf(java.net.http.HttpTimeoutException.class));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2500));

        // the connect timeout, changed later, reaches the HttpClient that is built next, also from a builder set later
        client.setConnectTimeout(Duration.ofSeconds(7));
        assertThat(client.getHttpClient().connectTimeout()).contains(Duration.ofSeconds(7));
        client.setHttpClientBuilder(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1));
        assertThat(client.getHttpClient().connectTimeout()).contains(Duration.ofSeconds(7));
        assertThat(client.getHttpClient().version()).isEqualTo(HttpClient.Version.HTTP_1_1);
        assertThat(client.getHttpClient().followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);

        // the object mapper, changed later: a mapper that refuses unknown fields turns one into an error
        stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\",\"unknown\":1}"));
        client.setReadTimeout(Duration.ofSeconds(30));
        assertThat(api.getRestAPIVersion().getVersion()).isEqualTo("2.2.3");
        client.setObjectMapper(new ObjectMapper()
                .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true));
        assertThatThrownBy(api::getRestAPIVersion)
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getCode()).isEqualTo(200));
    }

    @Test
    void theSettingsOfTheConfigurationReachTheRealRequest() throws Exception {
        stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));
        HttpClient.Builder custom = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1);
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl() + "///")
                .basicAuth("demo", "pw")
                .connectTimeout(Duration.ofSeconds(4))
                .readTimeout(Duration.ofSeconds(9))
                .httpClientBuilder(custom)
                .build()
                .apiClient();

        new VersionApi(client).getRestAPIVersion();

        assertThat(stub.last().path()).isEqualTo("/engine-rest/version");
        assertThat(stub.last().header("Authorization")).startsWith("Basic ");
        assertThat(client.getHttpClient().connectTimeout()).contains(Duration.ofSeconds(4));
        assertThat(client.getReadTimeout()).isEqualTo(Duration.ofSeconds(9));
        assertThat(client.getHttpClient().version()).isEqualTo(HttpClient.Version.HTTP_1_1);
    }

    @Test
    void twoConfigsThatShareOneBuilderEachKeepTheirOwnConnectTimeout() {
        HttpClient.Builder shared = HttpClient.newBuilder();
        ApiClient a = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .connectTimeout(Duration.ofSeconds(1))
                .httpClientBuilder(shared)
                .build()
                .apiClient();
        ApiClient b = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .connectTimeout(Duration.ofSeconds(2))
                .httpClientBuilder(shared)
                .build()
                .apiClient();

        assertThat(a.getHttpClient().connectTimeout()).contains(Duration.ofSeconds(1));
        assertThat(b.getHttpClient().connectTimeout()).contains(Duration.ofSeconds(2));
    }

    // ------------------------------------------------------------------------------------------------- interceptors

    @Test
    void anInterceptorOfTheCallerAndTheConfiguredAuthenticationBothApplyAndTheAuthenticationIsNeverRemoved()
            throws Exception {
        stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .bearerToken(SECRET)
                .build()
                .apiClient();
        VersionApi api = new VersionApi(client);

        client.setRequestInterceptor(
                request -> request.header("X-Trace", "abc").setHeader("Authorization", "Bearer other"));
        api.getRestAPIVersion();
        assertThat(stub.last().header("X-Trace")).isEqualTo("abc");
        assertThat(stub.last().header("Authorization")).isEqualTo("Bearer " + SECRET);

        client.setRequestInterceptor(null);
        api.getRestAPIVersion();
        assertThat(stub.last().header("Authorization")).isEqualTo("Bearer " + SECRET);
        assertThat(stub.last().header("X-Trace")).isNull();
    }

    @Test
    void aHeaderPassedToOneOperationCannotReplaceTheConfiguredAuthorization() throws Exception {
        stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .bearerToken(SECRET)
                .build()
                .apiClient();

        new VersionApi(client).getRestAPIVersion(Map.of("Authorization", "Bearer other", "X-Trace", "abc"));

        assertThat(stub.last().header("Authorization")).isEqualTo("Bearer " + SECRET);
        assertThat(stub.last().header("X-Trace")).isEqualTo("abc");
    }

    // ------------------------------------------------------------------------------------------------- interrupt

    @Test
    void anInterruptWhileTheBodyIsReadEndsTheCallKeepsTheStatusAndTheInterruptFlag() throws Exception {
        stub.answering(StubServer.Response.stalling(200, "{\"version\":\"1\"}".getBytes(), 4000));
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .readTimeout(Duration.ofSeconds(30))
                .build()
                .apiClient();
        Thread caller = Thread.currentThread();
        Thread interrupter = new Thread(() -> {
            try {
                Thread.sleep(500); // a deliberate delay: the interrupt must arrive while the body is awaited
            } catch (InterruptedException e) {
                return;
            }
            caller.interrupt();
        });
        interrupter.setDaemon(true);
        long start = System.nanoTime();
        interrupter.start();
        try {
            assertThatThrownBy(() -> new VersionApi(client).getRestAPIVersion())
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(200);
                        assertThat(e.getMessage()).contains("interrupted");
                        assertThat(e.getCause()).isInstanceOf(java.io.InterruptedIOException.class);
                    });
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(3000));
            assertThat(Thread.currentThread().isInterrupted())
                    .as("the interrupt flag is set again")
                    .isTrue();
        } finally {
            Thread.interrupted(); // clear the flag for the other tests
        }
    }

    // ------------------------------------------------------------------------------------------------- cut-short
    // answers

    @Test
    void aBodyThatEndsEarlyIsAnErrorWithTheStatusForBinaryTextAndVoidOperationsToo() throws Exception {
        ApiClient binary = truncating(200, "Content-Type: image/png\r\n", "PNG");
        assertThatThrownBy(() -> new ProcessDefinitionApi(binary).getProcessDefinitionDiagram("d1"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(200);
                    assertThat(e.getCause()).isInstanceOf(IOException.class);
                });
        ApiClient text = truncating(200, "Content-Type: text/plain\r\n", "java.lang.Exc");
        assertThatThrownBy(() -> new JobApi(text).getStacktrace("j1")).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getCode()).isEqualTo(200);
            assertThat(e.getResponseBody()).isEqualTo("java.lang.Exc");
        });
        ApiClient voids = truncating(200, "Content-Type: application/json\r\n", "{");
        assertThatThrownBy(() -> new ProcessInstanceApi(voids).deleteProcessInstance("p1", null, null, null, null))
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getCode()).isEqualTo(200));
    }

    // ------------------------------------------------------------------------------------------------- nested secrets

    @Test
    void aModelThatHoldsAModelWithAPasswordDoesNotShowItEitherDirectlyOrInAList() throws Exception {
        java.nio.file.Path classes = java.nio.file.Path.of(VariableValueDto.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());
        List<Class<?>> models = new ArrayList<>();
        try (var files = java.nio.file.Files.walk(classes.resolve("io/github/kthoms/operaton/client/javarest/model"))) {
            for (java.nio.file.Path file : files.filter(f -> f.toString().endsWith(".class"))
                    .filter(f -> !f.getFileName().toString().contains("$"))
                    .toList()) {
                models.add(Class.forName("io.github.kthoms.operaton.client.javarest.model."
                        + file.getFileName().toString().replace(".class", "")));
            }
        }
        List<Class<?>> secretModels = models.stream()
                .filter(m -> java.util.Arrays.stream(m.getDeclaredFields())
                        .anyMatch(f ->
                                f.getName().toLowerCase(java.util.Locale.ROOT).contains("password")
                                        && f.getType() == String.class))
                .toList();
        assertThat(secretModels).extracting(Class::getSimpleName).contains("UserCredentialsDto");
        List<String> checked = new ArrayList<>();
        for (Class<?> holder : models) {
            for (java.lang.reflect.Field field : holder.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                Class<?> inner = field.getType();
                boolean list = false;
                if (List.class.isAssignableFrom(inner)
                        && field.getGenericType() instanceof java.lang.reflect.ParameterizedType parameterized
                        && parameterized.getActualTypeArguments()[0] instanceof Class<?> element) {
                    inner = element;
                    list = true;
                }
                if (!secretModels.contains(inner)) {
                    continue;
                }
                Object secret = inner.getDeclaredConstructor().newInstance();
                for (java.lang.reflect.Field f : inner.getDeclaredFields()) {
                    if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())
                            && f.getName().toLowerCase(java.util.Locale.ROOT).contains("password")
                            && f.getType() == String.class) {
                        f.setAccessible(true);
                        f.set(secret, SECRET);
                    }
                }
                Object model = holder.getDeclaredConstructor().newInstance();
                field.setAccessible(true);
                field.set(model, list ? new ArrayList<>(List.of(secret)) : secret);
                assertThat(model.toString())
                        .as(holder.getSimpleName() + "." + field.getName())
                        .doesNotContain(SECRET);
                checked.add(holder.getSimpleName() + "." + field.getName());
            }
        }
        assertThat(checked)
                .as("models that hold a model with a password")
                .isNotEmpty()
                .anyMatch(c -> c.startsWith("UserDto"));
    }

    // ------------------------------------------------------------------------------------------------- charsets

    @Test
    void anUnusableCharsetNeverCostsTheStatusOfAnErrorOrOfAnUnreadableAnswer() {
        for (String charset :
                List.of("hex", "utf-7", "no-such-charset", "\"quoted", "ü", "UTF-8;x", "x-user-defined")) {
            String contentType = "text/plain; charset=" + charset;
            stub.answering(StubServer.Response.of(502, contentType, "gateway down".getBytes()));
            for (Callable<?> call : List.<Callable<?>>of(
                    () -> new VersionApi(stub.apiClient()).getRestAPIVersion(),
                    () -> new ProcessDefinitionApi(stub.apiClient()).getProcessDefinitionDiagram("d1"),
                    () -> new JobApi(stub.apiClient()).getStacktrace("j1"),
                    () -> {
                        new ProcessInstanceApi(stub.apiClient()).deleteProcessInstance("p1", null, null, null, null);
                        return null;
                    })) {
                assertThatThrownBy(call::call).as(charset).isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(502);
                    assertThat(e.getResponseBody()).isEqualTo("gateway down");
                });
            }
            stub.answering(StubServer.Response.of(200, contentType, "gateway down".getBytes()));
            assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                    .as("200 / " + charset)
                    .isInstanceOfSatisfying(
                            ApiException.class, e -> assertThat(e.getCode()).isEqualTo(200));
        }
    }

    // ------------------------------------------------------------------------------------------------- headers on the
    // wire

    /** Accepts one connection, reads the request head and answers 200 with an empty JSON object; null if nobody connects. */
    private static String headOfOneRequest(ServerSocket socket, Runnable call) throws Exception {
        socket.setSoTimeout(1500);
        java.util.concurrent.atomic.AtomicReference<String> head = new java.util.concurrent.atomic.AtomicReference<>();
        Thread server = new Thread(() -> {
            try (Socket client = socket.accept()) {
                byte[] buffer = new byte[8192];
                int n = client.getInputStream().read(buffer);
                head.set(new String(buffer, 0, Math.max(n, 0), java.nio.charset.StandardCharsets.ISO_8859_1));
                client.getOutputStream()
                        .write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}"
                                .getBytes());
                client.getOutputStream().flush();
            } catch (java.net.SocketTimeoutException e) {
                // nobody connected: head stays null
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        server.start();
        call.run();
        server.join();
        return head.get();
    }

    @Test
    void aHeaderSettingThatIsValidArrivesOnTheWireAndOneTheClientRefusesNeverReachesTheSocket() throws Exception {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            ApiClient client = OperatonClientConfig.builder()
                    .baseUrl("http://127.0.0.1:" + socket.getLocalPort() + "/engine-rest")
                    .build()
                    .apiClient();
            VersionApi api = new VersionApi(client);

            // the user agent is a header like the others: a valid one arrives and replaces the JDK's
            String head = headOfOneRequest(socket, () -> {
                try {
                    api.getRestAPIVersion(Map.of("User-Agent", "my-app/1.0", "X-Trace", "abc"));
                } catch (ApiException e) {
                    throw new IllegalStateException(e);
                }
            });
            assertThat(head).containsIgnoringCase("User-Agent: my-app/1.0").containsIgnoringCase("X-Trace: abc");
            assertThat(head.toLowerCase(java.util.Locale.ROOT).split("user-agent:", -1))
                    .hasSize(2);

            // refused: a name that is not a token, a value with a line break, a header the JDK would drop or refuse
            for (Map<String, String> bad : List.of(
                    Map.of("User Agent", "x"),
                    Map.of("User-Agent", "my-app\r\nX-Injected: 1"),
                    Map.of("User-Agent", "my-app\n"),
                    Map.of("Connection", "close"),
                    Map.of("Content-Length", "1"),
                    Map.of("Expect", "100-continue"),
                    Map.of("Host", "evil.example"),
                    Map.of("Upgrade", "websocket"))) {
                java.util.concurrent.atomic.AtomicReference<ApiException> raised =
                        new java.util.concurrent.atomic.AtomicReference<>();
                String seen = headOfOneRequest(socket, () -> {
                    try {
                        api.getRestAPIVersion(bad);
                    } catch (ApiException e) {
                        raised.set(e);
                    }
                });
                assertThat(seen).as(bad.toString()).isNull();
                assertThat(raised.get()).as(bad.toString()).isNotNull();
                assertThat(raised.get().getCode()).isEqualTo(400);
                assertThat(raised.get().getMessage()).doesNotContain("X-Injected");
            }
        }
    }

    // ------------------------------------------------------------------------------------------------- text that looks
    // like a date

    @Test
    void anEngineMessageThatLooksLikeADateStaysTextInTheErrorAndInAStringVariable() throws Exception {
        String date = "2030-01-23T13:42:42.000+0200";
        stub.answering(StubServer.Response.json(404, "{\"type\":\"RestException\",\"message\":\"" + date + "\"}"));
        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getEngineErrorMessage()).isEqualTo(date);
                    assertThat(e.getEngineErrorType()).isEqualTo("RestException");
                });

        stub.answering(StubServer.Response.json(200, "{\"type\":\"String\",\"value\":\"" + date + "\"}"));
        VariableValueDto variable =
                new ProcessInstanceApi(stub.apiClient()).getProcessInstanceVariable("p1", "v", null);
        assertThat(variable.getValue()).isEqualTo(date).isInstanceOf(String.class);
    }

    // ------------------------------------------------------------------------------------------------- exact doubles

    @Test
    void aDoubleIsWrittenAndReadBackAsTheSameValue() throws Exception {
        ObjectMapper mapper = StubServer.offlineClient().getObjectMapper();
        for (double value : new double[] {907.3038322028689, 0.9046212365765801, 1.0E-7, 1.7976931348623157E308}) {
            String json = mapper.writeValueAsString(
                    new VariableValueDto().type("Double").value(value));
            assertThat(mapper.readTree(json).get("value").doubleValue()).isEqualTo(value);
            VariableValueDto back = mapper.readValue(json, VariableValueDto.class);
            assertThat(((Number) back.getValue()).doubleValue()).isEqualTo(value);
        }
    }
}
