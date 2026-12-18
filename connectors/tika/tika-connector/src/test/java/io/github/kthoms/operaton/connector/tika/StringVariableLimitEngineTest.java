/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.tika.connector.TikaConnector;
import io.github.kthoms.operaton.connector.tika.connector.TikaDelegate;
import io.github.kthoms.operaton.connector.tika.document.TikaOperationException;
import io.github.kthoms.operaton.connector.tika.document.TikaService;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON): the default 2000 (the width of
 * ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The delegate's {@code tikaText} up to the
 * limit is a string variable, one character more is a JSON object value that reads back as the same text; a limit
 * outside 1 to 4000 stops the engine at startup. The text is written by the delegate to the process and flushed to
 * the database at the user task, where an over-long string variable would fail.
 */
class StringVariableLimitEngineTest {

    static final ProcessEngine DEFAULT_LIMIT = engine("tika-limit-default", null, true);
    static final ProcessEngine RAISED_LIMIT = engine("tika-limit-raised", 4000, true);
    static final ProcessEngine NO_SPIN = engine("tika-limit-nospin", null, false);

    private static TikaConnectorPlugin plugin(Integer limit) {
        TikaConnectorPlugin plugin = new TikaConnectorPlugin();
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
            // a metadata value is mapped to a string variable: its limit may not be above the string-variable-limit
            plugin.setMaxMetadataValueLength(Math.max(1, Math.min(2000, limit)));
        }
        return plugin;
    }

    private static ProcessEngine build(String name, TikaConnectorPlugin plugin, boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        configuration.setBeans(new HashMap<>());
        return configuration.buildProcessEngine();
    }

    private static ProcessEngine engine(String name, Integer limit, boolean spin) {
        ProcessEngine engine = build(name, plugin(limit), spin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/delegate-plain.bpmn")
                .addClasspathResource("bpmn/delegate-mapped.bpmn")
                .addClasspathResource("bpmn/delegate-mapped-plain.bpmn")
                .deploy();
        return engine;
    }

    @AfterAll
    static void stop() {
        DEFAULT_LIMIT.close();
        RAISED_LIMIT.close();
        NO_SPIN.close();
    }

    /** A plain text document whose extracted text is exactly {@code length} characters. */
    private static byte[] textOfLength(int length) {
        return "x".repeat(length).getBytes(StandardCharsets.US_ASCII);
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String engineName, int length, boolean string) {
        ProcessEngine engine = "default".equals(engineName) ? DEFAULT_LIMIT : RAISED_LIMIT;
        String expected = "x".repeat(length);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "delegate-plain",
                        Variables.putValue("operation", "EXTRACT_TEXT").putValue("document", textOfLength(length)));

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "tikaText");
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo(expected);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("tikaText")
                        .singleResult()
                        .getValue())
                .isEqualTo(expected);
    }

    @Test
    void anOutputMappingOfTheTypedValueKeepsTheJsonObjectValue() {
        ProcessInstance instance = DEFAULT_LIMIT
                .getRuntimeService()
                .startProcessInstanceByKey("delegate-mapped", Variables.putValue("doc", textOfLength(4001)));

        TypedValue stored = DEFAULT_LIMIT.getRuntimeService().getVariableTyped(instance.getId(), "typedText");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(stored.getValue()).isEqualTo("x".repeat(4001));
    }

    @Test
    void anOutputMappingOfThePlainVariableIsUnwrappedToAStringAndFailsAtTheStringColumn() {
        assertThatThrownBy(() -> DEFAULT_LIMIT
                        .getRuntimeService()
                        .startProcessInstanceByKey(
                                "delegate-mapped-plain", Variables.putValue("doc", textOfLength(4001))))
                .hasStackTraceContaining("4000");
    }

    @Test
    void textWithQuotesBackslashesAndNonAsciiCharactersSurvivesTheConversion() {
        String line = "say \"hi\" \\ café € 100% {x} ü ".repeat(4).substring(0, 100);
        String text = (line + "\n").repeat(25).strip();
        assertThat(text.length()).isGreaterThan(2000);

        ProcessInstance instance = DEFAULT_LIMIT
                .getRuntimeService()
                .startProcessInstanceByKey(
                        "delegate-plain",
                        Variables.putValue("operation", "EXTRACT_TEXT")
                                .putValue("document", text.getBytes(StandardCharsets.UTF_8)));

        TypedValue stored = DEFAULT_LIMIT.getRuntimeService().getVariableTyped(instance.getId(), "tikaText");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(stored.getValue()).isEqualTo(text);
    }

    @Test
    void aTextOverTheLimitOnAnEngineWithoutAJsonSerializerFailsWithAnExplanation() {
        assertThatThrownBy(() -> NO_SPIN.getRuntimeService()
                        .startProcessInstanceByKey(
                                "delegate-plain",
                                Variables.putValue("operation", "EXTRACT_TEXT")
                                        .putValue("document", textOfLength(2001))))
                .hasStackTraceContaining("Cannot store a text of 2001 characters (more than 2000")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
    }

    @Test
    void aTextWithinTheLimitRunsWithoutAJsonSerializer() {
        ProcessInstance instance = NO_SPIN.getRuntimeService()
                .startProcessInstanceByKey(
                        "delegate-plain",
                        Variables.putValue("operation", "EXTRACT_TEXT").putValue("document", textOfLength(2000)));

        TypedValue stored = NO_SPIN.getRuntimeService().getVariableTyped(instance.getId(), "tikaText");
        assertThat(stored).isInstanceOf(StringValue.class);
    }

    @Test
    void theMetadataMapIsStoredAsAJsonObjectValue() {
        ProcessInstance instance = DEFAULT_LIMIT
                .getRuntimeService()
                .startProcessInstanceByKey(
                        "delegate-plain",
                        Variables.putValue("operation", "EXTRACT_METADATA")
                                .putValue("document", Fixtures.eml("Invoice 4711", "Please find the invoice.")));

        TypedValue stored = DEFAULT_LIMIT.getRuntimeService().getVariableTyped(instance.getId(), "tikaMetadata");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(stored.getValue()).isInstanceOf(java.util.TreeMap.class);
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> metadata = (java.util.Map<String, Object>) stored.getValue();
        assertThat(metadata).containsEntry("dc:title", "Invoice 4711");
    }

    @Test
    void theMetadataMapOnAnEngineWithoutAJsonSerializerFailsWithAnExplanation() {
        assertThatThrownBy(() -> NO_SPIN.getRuntimeService()
                        .startProcessInstanceByKey(
                                "delegate-plain",
                                Variables.putValue("operation", "EXTRACT_METADATA")
                                        .putValue("document", Fixtures.eml("Invoice 4711", "Body"))))
                .hasStackTraceContaining("Cannot store a map of")
                .hasStackTraceContaining("metadata fields")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
    }

    @Test
    void theDefaultLimitConstructorUsesTheDocumentedDefault() {
        assertThat((Object) new TikaDelegate(new TikaService(TikaService.Settings.defaults())))
                .isNotNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        TikaConnectorPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("tika-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(TikaOperationException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        TikaConnectorPlugin plugin = plugin(limit);
        ProcessEngine engine = build("tika-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getStringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void theDelegateRefusesALimitOutsideOneTo4000(int limit) {
        TikaService service = new TikaService(TikaService.Settings.defaults());
        assertThatThrownBy(() -> new TikaDelegate(service, limit))
                .isInstanceOf(TikaOperationException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
        service.close();
    }

    @Test
    void theLimitCannotChangeAfterTheEngineStarted() {
        TikaConnectorPlugin plugin = plugin(null);
        plugin.getService();
        assertThatThrownBy(() -> plugin.setStringVariableLimit(4000)).isInstanceOf(IllegalStateException.class);
        plugin.close();
    }

    @Test
    void theConnectorUsesTheLimitOfThePluginAndLetsGoOfItWhenThePluginIsClosed() {
        TikaConnectorPlugin plugin = plugin(10);
        ProcessEngine engine = build("tika-limit-unwire", plugin, true);
        try {
            TikaConnector connector = (TikaConnector) Connectors.getConnector(TikaConnector.ID);
            byte[] text = "x".repeat(11).getBytes(StandardCharsets.UTF_8);
            assertThatThrownBy(() -> connector
                            .createRequest()
                            .operation("EXTRACT_TEXT")
                            .with("document", text)
                            .execute())
                    .hasMessageContaining("has 11 characters, more than the string-variable-limit of 10");
        } finally {
            engine.close();
            plugin.close();
        }

        // another engine of the JVM that has no plugin must not meet the closed service of this one
        TikaConnector connector = (TikaConnector) Connectors.getConnector(TikaConnector.ID);
        Object text = connector
                .createRequest()
                .operation("EXTRACT_TEXT")
                .with("document", "x".repeat(11).getBytes(StandardCharsets.UTF_8))
                .execute()
                .getResponseParameters()
                .get("text");
        assertThat(text).isEqualTo("x".repeat(11));
    }
}
