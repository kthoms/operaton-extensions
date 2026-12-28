/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi;
import io.github.kthoms.operaton.client.javarest.api.TaskApi;
import io.github.kthoms.operaton.client.javarest.api.VersionApi;
import io.github.kthoms.operaton.client.javarest.model.ProcessInstanceQueryDtoSortingInner;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ErrorsAndRobustnessTest {

    private StubServer stub;

    @BeforeEach
    void start() {
        stub = new StubServer();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    // ------------------------------------------------------------------------------------------------- errors

    @Test
    void anEngineErrorCarriesStatusBodyTypeAndMessage() {
        String body =
                "{\"type\":\"InvalidRequestException\",\"message\":\"Process definition with id nope does not exist\"}";
        stub.answering(StubServer.Response.json(404, body));

        assertThatThrownBy(() -> new ProcessDefinitionApi(stub.apiClient()).getProcessDefinition("nope"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(404);
                    assertThat(e.getResponseBody()).isEqualTo(body);
                    assertThat(e.getEngineErrorType()).isEqualTo("InvalidRequestException");
                    assertThat(e.getEngineErrorMessage()).isEqualTo("Process definition with id nope does not exist");
                    assertThat(e.getResponseHeaders().firstValue("Content-Type"))
                            .contains("application/json");
                    assertThat(e).hasMessageContaining("404").hasMessageContaining("getProcessDefinition");
                });
    }

    @Test
    void aMessageWithNonAsciiTextIsDecodedAsUtf8() {
        stub.answering(StubServer.Response.json(
                400, "{\"type\":\"RestException\",\"message\":\"Prozessdefinition für Größe ✓\"}"));

        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(
                        ApiException.class,
                        e -> assertThat(e.getEngineErrorMessage()).isEqualTo("Prozessdefinition für Größe ✓"));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 409, 500, 503})
    void everyStatusOutsideTheSuccessRangeIsRaisedWithItsCode(int status) {
        stub.answering(StubServer.Response.json(status, "{\"type\":\"X\",\"message\":\"m\"}"));

        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getCode()).isEqualTo(status));
    }

    @Test
    void aBodyThatIsNotTheEnginesErrorKeepsStatusAndBodyAndHasNoTypeOrMessage() {
        stub.answering(
                StubServer.Response.of(502, "text/html", "<html>Bad Gateway</html>".getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(502);
                    assertThat(e.getResponseBody()).isEqualTo("<html>Bad Gateway</html>");
                    assertThat(e.getEngineErrorType()).isNull();
                    assertThat(e.getEngineErrorMessage()).isNull();
                });
    }

    @Test
    void anErrorWithoutABodyKeepsItsStatus() {
        stub.answering(new StubServer.Response(401, Map.of(), new byte[0], 0));

        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(401);
                    assertThat(e.getEngineErrorType()).isNull();
                });
    }

    @Test
    void aRefusedConnectionIsAnApiExceptionWithTheCauseAndNoStatus() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl("http://127.0.0.1:" + port + "/engine-rest")
                .build()
                .apiClient();

        assertThatThrownBy(() -> new VersionApi(client).getRestAPIVersion())
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isZero();
                    assertThat(e.getCause()).isInstanceOf(IOException.class);
                });
    }

    // ------------------------------------------------------------------------------------------------- timeouts

    @Test
    void anAnswerSlowerThanTheReadTimeoutFailsWithTheTimeoutAsCause() {
        stub.answering(new StubServer.Response(200, Map.of("Content-Type", "application/json"), "{}".getBytes(), 4000));
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .readTimeout(Duration.ofMillis(300))
                .build()
                .apiClient();

        long start = System.nanoTime();
        assertThatThrownBy(() -> new VersionApi(client).getRestAPIVersion())
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getCause()).isInstanceOf(HttpTimeoutException.class));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(3000));
    }

    @Test
    void anAnswerFasterThanTheReadTimeoutSucceeds() throws Exception {
        stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .readTimeout(Duration.ofSeconds(5))
                .build()
                .apiClient();

        assertThat(new VersionApi(client).getRestAPIVersion().getVersion()).isEqualTo("2.2.3");
    }

    @Test
    void aConfigurationWithoutTimeoutsHasTheDefaultTimeouts() {
        ApiClient client = StubServer.offlineClient();

        assertThat(client.getReadTimeout()).isEqualTo(OperatonRestApi.DEFAULT_READ_TIMEOUT);
        assertThat(client.getConnectTimeout()).isEqualTo(OperatonRestApi.DEFAULT_CONNECT_TIMEOUT);
        assertThat(client.getHttpClient().connectTimeout()).contains(OperatonRestApi.DEFAULT_CONNECT_TIMEOUT);
    }

    @Test
    void aConnectTimeoutIsConfiguredOnTheHttpClient() {
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl("http://127.0.0.1:1/engine-rest")
                .connectTimeout(Duration.ofMillis(1234))
                .build()
                .apiClient();

        assertThat(client.getHttpClient().connectTimeout()).contains(Duration.ofMillis(1234));
    }

    @Test
    void aFailedRequestIsNotRetried() {
        stub.answering(StubServer.Response.json(503, "{\"type\":\"X\",\"message\":\"down\"}"));

        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOf(ApiException.class);
        assertThat(stub.requests).hasSize(1);
    }

    // ------------------------------------------------------------------------------------------------- robustness

    @Test
    void anUnknownPropertyInAnAnswerDoesNotBreakReadingIt() throws Exception {
        stub.answering(StubServer.Response.json(
                200, "{\"version\":\"2.2.3\",\"aFieldOfALaterVersion\":{\"nested\":[1,2,3]},\"another\":\"x\"}"));

        assertThat(new VersionApi(stub.apiClient()).getRestAPIVersion().getVersion())
                .isEqualTo("2.2.3");
    }

    @Test
    void anUnknownPropertyInAListOfAnswersDoesNotBreakReadingThem() throws Exception {
        stub.answering(StubServer.Response.json(
                200, "[{\"id\":\"t1\",\"name\":\"a\",\"future\":true},{\"id\":\"t2\",\"future\":null}]"));

        assertThat(new TaskApi(stub.apiClient())
                        .getTasks(TaskApi.APIGetTasksRequest.newBuilder().build()))
                .extracting(t -> t.getId())
                .containsExactly("t1", "t2");
    }

    @Test
    void anUnknownEnumValueBecomesTheExplicitUnknownConstantNeverNullAndNeverAnError() throws Exception {
        ProcessInstanceQueryDtoSortingInner sorting = StubServer.offlineClient()
                .getObjectMapper()
                .readValue(
                        "{\"sortBy\":\"aCriterionOfALaterVersion\",\"sortOrder\":\"asc\"}",
                        ProcessInstanceQueryDtoSortingInner.class);

        assertThat(sorting.getSortBy())
                .isEqualTo(ProcessInstanceQueryDtoSortingInner.SortByEnum.UNKNOWN_DEFAULT_OPEN_API);
        assertThat(sorting.getSortOrder()).isEqualTo(ProcessInstanceQueryDtoSortingInner.SortOrderEnum.ASC);
    }

    @Test
    void aKnownEnumValueIsReadAndWrittenAsBefore() throws Exception {
        ApiClient client = StubServer.offlineClient();
        ProcessInstanceQueryDtoSortingInner sorting = client.getObjectMapper()
                .readValue("{\"sortBy\":\"businessKey\"}", ProcessInstanceQueryDtoSortingInner.class);

        assertThat(sorting.getSortBy()).isEqualTo(ProcessInstanceQueryDtoSortingInner.SortByEnum.BUSINESS_KEY);
        assertThat(client.getObjectMapper().writeValueAsString(sorting)).isEqualTo("{\"sortBy\":\"businessKey\"}");
    }

    @Test
    void anEmptySuccessfulAnswerToAnOperationThatReturnsAValueIsNull() throws Exception {
        stub.answering(StubServer.Response.noContent());

        assertThat(new VersionApi(stub.apiClient()).getRestAPIVersion()).isNull();
    }

    @Test
    void anAnswerThatIsNotJsonIsAnApiExceptionWithTheParseErrorAsCause() {
        stub.answering(StubServer.Response.json(200, "<html>not json</html>"));

        assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getCause()).isNotNull());
    }
}
