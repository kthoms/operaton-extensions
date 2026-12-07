/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * Results longer than the string-variable-limit (default 2000 characters, the width of the engine's
 * text column ACT_RU_VARIABLE.TEXT_ on Oracle; raised to 4000, the width on the other databases) in a
 * real embedded engine: the delegate stores every such text result as a JSON object value that reads
 * back as the same string, keeps texts up to the limit as strings, and fails with an
 * explanation (instead of a database error at flush) when the engine has no JSON serializer. The
 * connector's response parameters are plain values: an output mapping of a long text fails when the
 * variable is stored, as the README states.
 */
class LongTextEngineTest {

    private static final WireMockServer WIREMOCK =
            new WireMockServer(wireMockConfig().dynamicPort());

    private static ProcessEngine withSpin;
    private static ProcessEngine withoutSpin;
    private static ProcessEngine raisedLimit;

    @BeforeAll
    static void startEngines() {
        WIREMOCK.start();
        withSpin = engine("gw-long-text-spin", true);
        withoutSpin = engine("gw-long-text-plain", false);
        raisedLimit = engine("gw-long-text-raised", true, 4000);
    }

    @AfterAll
    static void stopEngines() {
        withSpin.close();
        withoutSpin.close();
        raisedLimit.close();
        WIREMOCK.stop();
    }

    @BeforeEach
    void resetWireMock() {
        WIREMOCK.resetAll();
        Fixture.stubToken(WIREMOCK);
    }

    private static ProcessEngine engine(String name, boolean spin) {
        return engine(name, spin, null);
    }

    private static ProcessEngine engine(String name, boolean spin, Integer stringVariableLimit) {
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
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(google);
        configuration.setProcessEnginePlugins(plugins);
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/gw-long-text.bpmn")
                .deploy();
        return engine;
    }

    /** A sheet whose second column holds a text of the given length, so valuesJson and rowsJson are longer. */
    private static void stubSheet(int noteLength) {
        WIREMOCK.stubFor(get(urlPathMatching("/v4/spreadsheets/S1/values/.*"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody(Json.write(Map.of(
                                "range",
                                "Sheet1!A1:B2",
                                "values",
                                List.of(List.of("name", "note"), List.of("r1", "n".repeat(noteLength))))))));
    }

    /** A folder listing with one file whose description has the given length. */
    private static void stubFolder(int descriptionLength) {
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("id", "file-1");
        file.put("name", "report.pdf");
        file.put("mimeType", "application/pdf");
        file.put("description", "d".repeat(descriptionLength));
        WIREMOCK.stubFor(get(urlPathEqualTo("/drive/v3/files"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody(Json.write(Map.of("files", List.of(file))))));
    }

    /** The stored variable, serialized form (type and data format). */
    private static HistoricVariableInstance historic(ProcessEngine engine, ProcessInstance instance, String name) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .disableCustomObjectDeserialization()
                .singleResult();
    }

    /** The stored variable's value as a process reads it back. */
    private static Object readBack(ProcessEngine engine, ProcessInstance instance, String name) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult()
                .getValue();
    }

    /** Every result that carries external text of unbounded length: the class this test guards. */
    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({"sheets.read, gwValuesJson", "sheets.read, gwRowsJson", "drive.list, gwFilesJson"})
    void theDelegateStoresEveryLongTextResultAsAJsonObjectValue(String operation, String variable) {
        // 2500: longer than Oracle's 2000-character column, shorter than the 4000 of the other databases
        stubSheet(2500);
        stubFolder(2500);

        ProcessInstance instance = withSpin.getRuntimeService()
                .startProcessInstanceByKey("gw-long-delegate", Map.of("operation", operation));

        HistoricVariableInstance stored = historic(withSpin, instance, variable);
        assertThat(stored.getTypeName()).isEqualTo(ValueType.OBJECT.getName());
        ObjectValue value = (ObjectValue) stored.getTypedValue();
        assertThat(value.getSerializationDataFormat()).isEqualTo(Variables.SerializationDataFormats.JSON.getName());
        Object text = readBack(withSpin, instance, variable);
        assertThat(text).isInstanceOf(String.class);
        assertThat((String) text).hasSizeGreaterThan(2000).startsWith("[").endsWith("]");

        // the class: no result of the operation, named here or added later, is a string the column cannot hold
        for (HistoricVariableInstance any : withSpin.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .disableCustomObjectDeserialization()
                .list()) {
            if (ValueType.STRING.getName().equals(any.getTypeName())) {
                assertThat((String) any.getValue()).as(any.getName()).hasSizeLessThanOrEqualTo(2000);
            }
        }
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({"sheets.read, gwValuesJson", "sheets.read, gwRowsJson", "drive.list, gwFilesJson"})
    void theDelegateKeepsShortTextResultsAsStrings(String operation, String variable) {
        stubSheet(10);
        stubFolder(10);

        ProcessInstance instance = withSpin.getRuntimeService()
                .startProcessInstanceByKey("gw-long-delegate", Map.of("operation", operation));

        HistoricVariableInstance stored = historic(withSpin, instance, variable);
        assertThat(stored.getTypeName()).isEqualTo(ValueType.STRING.getName());
        assertThat((String) stored.getValue()).hasSizeLessThanOrEqualTo(2000);
    }

    /** The limit itself stays a string, one character more becomes a JSON object value. */
    @ParameterizedTest(name = "limit {0}: valuesJson of {1} characters is {2}")
    @CsvSource({"default, 2000, String", "default, 2001, Object", "raised, 4000, String", "raised, 4001, Object"})
    void theLimitItselfStaysAStringAndOneCharacterMoreIsAJsonObjectValue(
            String limit, int length, String expectedType) {
        // valuesJson = [["name","note"],["r1","<n>"]]: 28 characters around the note
        int noteLength = length
                - Json.write(List.of(List.of("name", "note"), List.of("r1", "")))
                        .length();
        stubSheet(noteLength);
        ProcessEngine engine = "default".equals(limit) ? withSpin : raisedLimit;

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("gw-long-delegate", Map.of("operation", "sheets.read"));

        HistoricVariableInstance stored = historic(engine, instance, "gwValuesJson");
        assertThat(stored.getTypeName()).isEqualToIgnoringCase(expectedType);
        assertThat((String) readBack(engine, instance, "gwValuesJson")).hasSize(length);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        assertThatThrownBy(() -> engine("gw-long-text-invalid-" + Math.abs(limit), true, limit))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @Test
    void withoutAJsonSerializerTheDelegateFailsWithAnExplanationAndWritesNothing() {
        stubSheet(5000);

        assertThatThrownBy(() -> withoutSpin
                        .getRuntimeService()
                        .startProcessInstanceByKey("gw-long-delegate", Map.of("operation", "sheets.read")))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("Cannot store the variable 'gwValuesJson'")
                .hasMessageContaining("operaton-engine-plugin-spin");
        assertThat(withoutSpin
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .variableName("gwOk")
                        .count())
                .isZero();
    }

    @Test
    void aPlainOutputMappingOfALongTextStillFailsWhenTheVariableIsStored() {
        // documented limit: an output mapping yields the plain text, which the string column cannot hold
        stubSheet(5000);

        assertThatThrownBy(() -> withSpin.getRuntimeService().startProcessInstanceByKey("gw-long-connector-plain"))
                .hasStackTraceContaining("Value too long for column \"TEXT_");
    }
}
