/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The class "a remote side effect first, the conversion of the result after it": the delegate converts
 * the result of an operation after Google applied it, so a text that cannot be stored on an engine
 * without a JSON serializer (no Spin JSON) fails after the write, and the job retry repeats it (a
 * second mail, a second row, a second folder). Every writing operation is therefore refused before any
 * request reaches Google (not even the token request) when its result may hold a text over the
 * string-variable-limit: a limit below {@link GoogleWorkspaceClient#SERVER_TEXT_FLOOR}, or a caller
 * parameter that the result echoes and that is longer than the limit. A read still works, and a
 * short write works at the default limit, without Spin.
 */
class EngineWithoutJsonSerializerTest {

    private static final WireMockServer WIREMOCK =
            new WireMockServer(wireMockConfig().dynamicPort());

    private static ProcessEngine defaultLimit;
    private static ProcessEngine tinyLimit;
    private static ProcessEngine belowFloor;
    private static ProcessEngine atFloor;
    private static ProcessEngine limit500;

    @BeforeAll
    static void startEngines() {
        WIREMOCK.start();
        defaultLimit = engine("gw-no-spin-default", null);
        tinyLimit = engine("gw-no-spin-tiny", 10);
        belowFloor = engine("gw-no-spin-255", 255);
        atFloor = engine("gw-no-spin-256", 256);
        limit500 = engine("gw-no-spin-500", 500);
    }

    @AfterAll
    static void stopEngines() {
        defaultLimit.close();
        tinyLimit.close();
        belowFloor.close();
        atFloor.close();
        limit500.close();
        WIREMOCK.stop();
    }

    @BeforeEach
    void reset() {
        WIREMOCK.resetAll();
        Fixture.stubToken(WIREMOCK);
        stubEveryOperation();
        WIREMOCK.resetRequests();
    }

    private static ProcessEngine engine(String name, Integer stringVariableLimit) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        GoogleWorkspacePlugin google = new GoogleWorkspacePlugin();
        google.setAccounts(Map.of("main", Fixture.account("http://localhost:" + WIREMOCK.port())));
        google.setDefaultAccount("main");
        if (stringVariableLimit != null) {
            google.setStringVariableLimit(stringVariableLimit);
        }
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), google)); // no Spin
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/gw-no-spin.bpmn")
                .deploy();
        return engine;
    }

    /** One answer per Google endpoint, short like the documented ones. */
    private static void stubEveryOperation() {
        String file = "{\"id\":\"F1\",\"name\":\"report\",\"mimeType\":\"text/plain\",\"size\":\"5\","
                + "\"webViewLink\":\"https://drive.google.com/file/d/F1/view\"}";
        WIREMOCK.stubFor(get(urlPathMatching("/v4/spreadsheets/S1/values/.*"))
                .willReturn(json("{\"range\":\"Sheet1!A1:B2\",\"values\":[[\"a\",\"b\"]]}")));
        WIREMOCK.stubFor(post(urlPathMatching("/v4/spreadsheets/S1/values/.*:append"))
                .willReturn(json("{\"tableRange\":\"Sheet1!A1:B2\",\"updates\":{\"updatedRange\":\"Sheet1!A3:B3\","
                        + "\"updatedRows\":1,\"updatedColumns\":2,\"updatedCells\":2}}")));
        WIREMOCK.stubFor(put(urlPathMatching("/v4/spreadsheets/S1/values/.*"))
                .willReturn(json("{\"updatedRange\":\"Sheet1!A1:B1\",\"updatedRows\":1,\"updatedColumns\":2,"
                        + "\"updatedCells\":2}")));
        WIREMOCK.stubFor(post(urlPathMatching("/upload/drive/v3/files")).willReturn(json(file)));
        WIREMOCK.stubFor(get(urlPathMatching("/drive/v3/files/F1")).willReturn(json(file)));
        WIREMOCK.stubFor(get(urlPathMatching("/drive/v3/files")).willReturn(json("{\"files\":[" + file + "]}")));
        WIREMOCK.stubFor(post(urlPathMatching("/drive/v3/files")).willReturn(json(file)));
        WIREMOCK.stubFor(post(urlPathMatching("/drive/v3/files/F1/permissions"))
                .willReturn(json("{\"id\":\"P1\",\"type\":\"user\",\"role\":\"reader\","
                        + "\"emailAddress\":\"a@example.com\"}")));
        WIREMOCK.stubFor(post(urlPathMatching("/gmail/v1/users/me/messages/send"))
                .willReturn(json("{\"id\":\"M1\",\"threadId\":\"T1\"}")));
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(String body) {
        return aResponse().withHeader("Content-Type", "application/json").withBody(body);
    }

    /** The variables of a call: one set that makes every operation a valid call. */
    private static Map<String, Object> variables(String operation) {
        Map<String, Object> variables = new java.util.HashMap<>();
        variables.put("operation", operation);
        variables.put("spreadsheetId", "S1");
        variables.put("range", "Sheet1!A1:B2");
        variables.put("values", "[[\"a\",\"b\"]]");
        variables.put("name", "report");
        variables.put("mimeType", "text/plain");
        variables.put("content", "hello");
        variables.put("fileId", "F1");
        variables.put("folderId", "F1");
        variables.put("emailAddress", "a@example.com");
        variables.put("to", "a@example.com");
        variables.put("subject", "Hello");
        variables.put("body", "Hi");
        return variables;
    }

    private static void start(ProcessEngine engine, Map<String, Object> variables) {
        engine.getRuntimeService().startProcessInstanceByKey("gw-no-spin", variables);
    }

    /**
     * The class table, over every operation of the client: on an engine without Spin and with a limit
     * below the floor every write is refused before any request; a read is executed (on the default
     * limit, as a read is not guarded and a tiny limit would fail its conversion after the call). A new operation is
     * picked up by {@code Operation.values()}, so it cannot be forgotten here.
     */
    @ParameterizedTest
    @EnumSource(GoogleWorkspaceClient.Operation.class)
    void everyWritingOperationIsRefusedAndEveryReadingOneExecuted(GoogleWorkspaceClient.Operation operation) {
        String id = operation.id();
        if (operation.writes()) {
            assertThatThrownBy(() -> start(tinyLimit, variables(id)))
                    .hasStackTraceContaining("Refused the Google Workspace operation '" + id + "' before the call")
                    .hasStackTraceContaining("the string-variable-limit is only 10")
                    .hasStackTraceContaining(", or raise the string-variable-limit to at least 256 (at most 4000).")
                    .hasStackTraceContaining("needs the Spin JSON serializer in the engine")
                    .hasStackTraceContaining("operaton-engine-plugin-spin")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
        } else {
            // a read is not guarded (repeating it harms nothing): at limit 255, below the floor, it still runs
            // on an engine without Spin, and it sends nothing but GET requests, so a write that is
            // mis-declared as a read would show up as a POST/PUT here
            start(belowFloor, variables(id));
            var requests = WIREMOCK.getAllServeEvents().stream()
                    .map(event -> event.getRequest())
                    .filter(request -> !request.getUrl().equals("/token"))
                    .toList();
            assertThat(requests).isNotEmpty();
            assertThat(requests)
                    .allSatisfy(
                            request -> assertThat(request.getMethod().getName()).isEqualTo("GET"));
        }
    }

    /** At the default limit every write with short parameters is executed, with no Spin in the engine. */
    @ParameterizedTest
    @EnumSource(GoogleWorkspaceClient.Operation.class)
    void everyOperationWithShortParametersIsExecutedAtTheDefaultLimit(GoogleWorkspaceClient.Operation operation) {
        start(defaultLimit, variables(operation.id()));
        assertThat(WIREMOCK.getAllServeEvents()).isNotEmpty();
    }

    /** A caller text that the result echoes and that is over the limit is refused before the call. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "drive.create-folder:name",
                "drive.upload:name",
                "drive.upload:mimeType",
                "drive.share:emailAddress",
                "sheets.append:range",
                "sheets.update:range"
            })
    void aLongEchoedParameterIsRefusedAtTheDefaultLimit(String operationAndParameter) {
        String[] parts = operationAndParameter.split(":");
        Map<String, Object> variables = variables(parts[0]);
        String text = parts[1].equals("emailAddress")
                ? "x".repeat(2990) + "@example.com"
                : parts[1].equals("range") ? "x".repeat(1500) + "!A1" : "x".repeat(3000);
        variables.put(parts[1], text);
        assertThatThrownBy(() -> start(defaultLimit, variables))
                .hasStackTraceContaining("Refused the Google Workspace operation '" + parts[0] + "' before the call")
                .hasStackTraceContaining("the string-variable-limit is only 2000");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    /** A text exactly as long as the limit fits a string variable; one more does not. */
    @Test
    void anEchoOfExactlyTheLimitIsExecutedAndOneMoreIsRefused() {
        Map<String, Object> atLimit = variables("drive.create-folder");
        atLimit.put("name", "n".repeat(2000));
        start(defaultLimit, atLimit);
        assertThat(WIREMOCK.getAllServeEvents()).isNotEmpty();

        WIREMOCK.resetRequests();
        Map<String, Object> over = variables("drive.create-folder");
        over.put("name", "n".repeat(2001));
        assertThatThrownBy(() -> start(defaultLimit, over))
                .hasStackTraceContaining("a text of 2001 characters and the string-variable-limit is only 2000");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    /** The floor is exact: a result of 256 characters fits a limit of 256, not one of 255. */
    @Test
    void theFloorBoundaryIsExact() {
        start(atFloor, variables("gmail.send"));
        assertThat(WIREMOCK.getAllServeEvents()).isNotEmpty();

        WIREMOCK.resetRequests();
        assertThatThrownBy(() -> start(belowFloor, variables("gmail.send")))
                .hasStackTraceContaining("Refused the Google Workspace operation 'gmail.send' before the call")
                .hasStackTraceContaining("a text of 256 characters and the string-variable-limit is only 255")
                .hasStackTraceContaining(", or raise the string-variable-limit to at least 256 (at most 4000).");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    /**
     * The range rule is exact: a range naming a sheet counts at 2 * length + 34; at limit 500 a range of
     * 233 characters (500) is executed, one of 234 (502) is refused.
     */
    @ParameterizedTest
    @ValueSource(strings = {"sheets.append", "sheets.update"})
    void theRangeBoundaryIsExact(String id) {
        Map<String, Object> exact = variables(id);
        exact.put("range", "x".repeat(230) + "!A1");
        assertThat(GoogleWorkspaceClient.writeResultLength(exact)).isEqualTo(500);
        start(limit500, exact);
        assertThat(WIREMOCK.getAllServeEvents()).isNotEmpty();

        WIREMOCK.resetRequests();
        Map<String, Object> over = variables(id);
        over.put("range", "x".repeat(231) + "!A1");
        assertThat(GoogleWorkspaceClient.writeResultLength(over)).isEqualTo(502);
        assertThatThrownBy(() -> start(limit500, over))
                .hasStackTraceContaining("a text of 502 characters and the string-variable-limit is only 500")
                .hasStackTraceContaining(", or raise the string-variable-limit to at least 502 (at most 4000).");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    /** The arithmetic runs in long and saturates: a range of Integer.MAX_VALUE characters cannot wrap negative. */
    @Test
    void theRangeArithmeticSaturatesInsteadOfOverflowing() {
        assertThat(GoogleWorkspaceClient.rangeEchoLength(0)).isEqualTo(34);
        assertThat(GoogleWorkspaceClient.rangeEchoLength(233)).isEqualTo(500);
        assertThat(GoogleWorkspaceClient.rangeEchoLength(Integer.MAX_VALUE / 2))
                .isEqualTo(GoogleWorkspaceClient.UNBOUNDED);
        assertThat(GoogleWorkspaceClient.rangeEchoLength(Integer.MAX_VALUE / 2 + 1))
                .isEqualTo(GoogleWorkspaceClient.UNBOUNDED);
        assertThat(GoogleWorkspaceClient.rangeEchoLength(Integer.MAX_VALUE)).isEqualTo(GoogleWorkspaceClient.UNBOUNDED);
    }

    /** Over 4000 characters no limit can hold the result: the refusal offers Spin only, no raised limit. */
    @Test
    void aResultOverTheLargestLimitOffersNoRaisedLimitAsRemedy() {
        Map<String, Object> variables = variables("drive.create-folder");
        variables.put("name", "n".repeat(5000));
        assertThatThrownBy(() -> start(defaultLimit, variables))
                .hasStackTraceContaining("a text of 5000 characters")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson.")
                .satisfies(e -> assertThat(String.valueOf(e)).doesNotContain("raise the string-variable-limit"));
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    /** The client does not trim or fold the operation, so what it rejects is no write: it fails, with no request. */
    @ParameterizedTest
    @ValueSource(strings = {" sheets.append", "gmail.send ", "\tdrive.share\n", "Gmail.Send", "gmail.sendall"})
    void anOperationThatIsNotExactlyAnIdIsRejectedWithoutARequest(String padded) {
        assertThatThrownBy(() -> start(tinyLimit, variables(padded))).hasStackTraceContaining("Unknown operation");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    /** The rule itself, as a table: reads 0, writes the floor or the longest echo (the range at twice its length). */
    @Test
    void writeResultLengthFollowsTheRule() {
        assertThat(GoogleWorkspaceClient.writeResultLength(variables("sheets.read")))
                .isZero();
        assertThat(GoogleWorkspaceClient.writeResultLength(variables("drive.download")))
                .isZero();
        assertThat(GoogleWorkspaceClient.writeResultLength(variables("drive.list")))
                .isZero();
        assertThat(GoogleWorkspaceClient.writeResultLength(variables("gmail.send")))
                .isEqualTo(GoogleWorkspaceClient.SERVER_TEXT_FLOOR);
        assertThat(GoogleWorkspaceClient.writeResultLength(variables("drive.share")))
                .isEqualTo(GoogleWorkspaceClient.SERVER_TEXT_FLOOR);
        Map<String, Object> folder = variables("drive.create-folder");
        folder.put("name", "n".repeat(300));
        assertThat(GoogleWorkspaceClient.writeResultLength(folder)).isEqualTo(300);
        Map<String, Object> append = variables("sheets.append");
        append.put("range", "r".repeat(197) + "!A1");
        assertThat(GoogleWorkspaceClient.writeResultLength(append)).isEqualTo(2 * 200 + 2 + 32);
        for (String sheetless : new String[] {"A1:B2", "Sheet1", "MyNamedRange"}) {
            Map<String, Object> update = variables("sheets.update");
            update.put("range", sheetless);
            assertThat(GoogleWorkspaceClient.writeResultLength(update)).isEqualTo(GoogleWorkspaceClient.UNBOUNDED);
        }
        Map<String, Object> upload = variables("drive.upload");
        upload.put("name", "n".repeat(10));
        upload.put("mimeType", "m".repeat(400));
        assertThat(GoogleWorkspaceClient.writeResultLength(upload)).isEqualTo(400);
        Map<String, Object> share = variables("drive.share");
        share.put("domain", "d".repeat(500));
        assertThat(GoogleWorkspaceClient.writeResultLength(share)).isEqualTo(500);
    }

    /**
     * A range that names no sheet lets Google choose the sheet title in the answer, of unknown length: the
     * write is refused at any limit without Spin; the same write with the sheet named is executed.
     */
    @ParameterizedTest
    @ValueSource(strings = {"sheets.append", "sheets.update"})
    void aSheetsWriteWhoseRangeNamesNoSheetIsRefusedAndWithTheSheetExecuted(String id) {
        Map<String, Object> sheetless = variables(id);
        sheetless.put("range", "A1:B2");
        assertThatThrownBy(() -> start(defaultLimit, sheetless))
                .hasStackTraceContaining("Refused the Google Workspace operation '" + id + "' before the call")
                .hasStackTraceContaining("whose length is unknown before the call");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();

        Map<String, Object> named = variables(id);
        named.put("range", "Sheet1!A1:B2");
        start(defaultLimit, named);
        assertThat(WIREMOCK.getAllServeEvents()).isNotEmpty();
    }
}
