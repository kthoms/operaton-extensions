/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.msgraph.internal.Json;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
 * Results longer than a string variable holds (4000 characters, the engine's VARCHAR(4000) text
 * column) in a real embedded engine: the delegates store every such text result as a JSON object
 * value that reads back as the same string, keep shorter ones as strings, and fail with an
 * explanation (instead of a database error at flush) when the engine has no JSON serializer. The
 * connectors' response parameters are plain values: an output mapping of a long text fails when the
 * variable is stored, as the README states.
 */
class LongTextEngineTest {

    private static final String DRIVE = "/v1.0/drives/b!defaultDrive";

    private static ProcessEngine withSpin;
    private static ProcessEngine withoutSpin;

    @BeforeAll
    static void startEngines() {
        withSpin = engine("msgraph-long-text-spin", true);
        withoutSpin = engine("msgraph-long-text-plain", false);
    }

    @AfterAll
    static void stopEngines() {
        withSpin.close();
        withoutSpin.close();
    }

    @BeforeEach
    void resetStubs() {
        GraphStub.reset();
    }

    private static ProcessEngine engine(String name, boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        GraphConnectorPlugin graph = new GraphConnectorPlugin();
        graph.setAccounts(Map.of("app", GraphStub.app()));
        graph.setDefaultAccount("app");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(graph);
        configuration.setProcessEnginePlugins(plugins);
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/msgraph-long-text.bpmn")
                .deploy();
        return engine;
    }

    /** A folder of {@code count} files with 100-character names; 30 of them make itemsJson longer than 4000. */
    private static void stubFolder(int count) {
        stubFolder(count, 96);
    }

    /** A folder of {@code count} files whose names are the 4-character index followed by {@code padding} characters. */
    private static void stubFolder(int count, int padding) {
        List<Map<String, Object>> value = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", "item-" + i);
            item.put("name", String.format("%03d-", i) + "x".repeat(padding));
            item.put("size", 1024);
            item.put("file", Map.of("mimeType", "application/pdf"));
            item.put("webUrl", "https://contoso.sharepoint.com/Contracts/" + i + ".pdf");
            value.add(item);
        }
        GraphStub.SERVER.stubFor(get(urlPathEqualTo(DRIVE + "/root:/Contracts:/children"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody(Json.write(Map.of("value", value)))));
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

    @Test
    void theDelegateStoresALongTextResultAsAJsonObjectValue() {
        stubFolder(30);

        ProcessInstance instance = withSpin.getRuntimeService().startProcessInstanceByKey("msgraph-long-delegate");

        HistoricVariableInstance stored = historic(withSpin, instance, "filesItemsJson");
        assertThat(stored.getTypeName()).isEqualTo(ValueType.OBJECT.getName());
        assertThat(((ObjectValue) stored.getTypedValue()).getSerializationDataFormat())
                .isEqualTo(Variables.SerializationDataFormats.JSON.getName());
        Object text = readBack(withSpin, instance, "filesItemsJson");
        assertThat(text).isInstanceOf(String.class);
        assertThat((String) text)
                .hasSizeGreaterThan(4000)
                .startsWith("[{\"id\":\"item-0\"")
                .endsWith("}]");
        assertThat(readBack(withSpin, instance, "filesCount")).isEqualTo(30);

        // the class: no result of the operation, named here or added later, is a string the column cannot hold
        for (HistoricVariableInstance any : withSpin.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .disableCustomObjectDeserialization()
                .list()) {
            if (ValueType.STRING.getName().equals(any.getTypeName())) {
                assertThat((String) any.getValue()).as(any.getName()).hasSizeLessThanOrEqualTo(4000);
            }
        }
    }

    @Test
    void theDelegateKeepsAShortTextResultAsAString() {
        stubFolder(1);

        ProcessInstance instance = withSpin.getRuntimeService().startProcessInstanceByKey("msgraph-long-delegate");

        HistoricVariableInstance stored = historic(withSpin, instance, "filesItemsJson");
        assertThat(stored.getTypeName()).isEqualTo(ValueType.STRING.getName());
        assertThat((String) stored.getValue()).contains("\"id\":\"item-0\"").hasSizeLessThanOrEqualTo(4000);
    }

    @Test
    void theStringLimitItselfStaysAString() {
        // measure itemsJson of a one-file folder, then pad the name so the text is exactly 4000 characters
        stubFolder(1, 0);
        ProcessInstance probe = withSpin.getRuntimeService().startProcessInstanceByKey("msgraph-long-delegate");
        int measured = ((String) readBack(withSpin, probe, "filesItemsJson")).length();
        stubFolder(1, 4000 - measured);

        ProcessInstance instance = withSpin.getRuntimeService().startProcessInstanceByKey("msgraph-long-delegate");

        HistoricVariableInstance stored = historic(withSpin, instance, "filesItemsJson");
        assertThat(stored.getTypeName()).isEqualTo(ValueType.STRING.getName());
        assertThat((String) stored.getValue()).hasSize(4000);
    }

    @Test
    void withoutAJsonSerializerTheDelegateFailsWithAnExplanationAndWritesNothing() {
        stubFolder(30);

        assertThatThrownBy(() -> withoutSpin.getRuntimeService().startProcessInstanceByKey("msgraph-long-delegate"))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("Cannot store the variable 'filesItemsJson'")
                .hasMessageContaining("operaton-engine-plugin-spin");
        assertThat(withoutSpin
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .variableName("filesCount")
                        .count())
                .isZero();
    }

    @Test
    void aPlainOutputMappingOfALongTextStillFailsWhenTheVariableIsStored() {
        // documented limit: an output mapping yields the plain text, which the string column cannot hold
        stubFolder(30);

        assertThatThrownBy(() -> withSpin.getRuntimeService().startProcessInstanceByKey("msgraph-long-connector"))
                .hasStackTraceContaining("Value too long for column \"TEXT_");
    }

    @Test
    void aPlainOutputMappingOfAShortTextStaysAString() {
        stubFolder(1);

        ProcessInstance instance = withSpin.getRuntimeService().startProcessInstanceByKey("msgraph-long-connector");

        assertThat(historic(withSpin, instance, "listJson").getTypeName()).isEqualTo(ValueType.STRING.getName());
    }
}
