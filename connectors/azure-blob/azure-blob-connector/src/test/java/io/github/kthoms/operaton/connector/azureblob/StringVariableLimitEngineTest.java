/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON) against Azurite: the default 2000 (the width of
 * ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The listing's {@code azureBlobKeysJson} up to
 * the limit is a string variable, one character more is a JSON object value; a limit outside 1 to 4000 stops the
 * engine at startup; a change of Azure Blob Storage whose result might not fit is refused before the call when the engine cannot
 * store a JSON object value.
 */
class StringVariableLimitEngineTest {

    static {
        AzuriteSupport.ensureStarted();
    }

    private static AzureBlobConnectorPlugin plugin(String container, Integer limit) {
        AzureBlobConnectorPlugin plugin = new AzureBlobConnectorPlugin();
        plugin.setStores(Map.of("t", AzuriteSupport.storeConfig(container)));
        plugin.setDefaultStore("t");
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, AzureBlobConnectorPlugin plugin, boolean spin) {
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
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/azure-blob-limit-list.bpmn")
                .addClasspathResource("bpmn/azure-blob-limit-delete.bpmn")
                .deploy();
        return engine;
    }

    /**
     * Blob names whose JSON array {@code ["k1","k2",...]} has exactly {@code length} characters: the array has
     * 1 + sum(key lengths) + 3 * keys characters, and a key has at most 1024 characters.
     */
    private static List<String> keysForJsonLength(int length) {
        int count = (int) Math.ceil((length - 1) / 1027.0);
        int total = length - 1 - 3 * count;
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int keyLength = total / count + (i < total % count ? 1 : 0);
            keys.add(String.valueOf((char) ('a' + i)).repeat(keyLength));
        }
        return keys;
    }

    @ParameterizedTest(name = "limit {0}: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 100, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String engineName, int length, boolean string) {
        String container = AzuriteSupport.newContainer();
        List<String> keys = keysForJsonLength(length);
        keys.forEach(key -> putObjectTo(container, key));
        String expected = "[\"" + String.join("\",\"", keys) + "\"]";
        assertThat(expected).hasSize(length);
        ProcessEngine engine = build(
                "azure-blob-limit-" + engineName + "-" + length,
                plugin(container, "raised".equals(engineName) ? 4000 : null),
                true);
        try {
            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("azure-blob-limit-list");

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "azureBlobKeysJson");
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
                            .variableName("azureBlobKeysJson")
                            .singleResult()
                            .getValue())
                    .isEqualTo(expected);
        } finally {
            engine.close();
        }
    }

    private static void putObjectTo(String container, String key) {
        AzuriteSupport.adminContainer(container)
                .getBlobClient(key)
                .getBlockBlobClient()
                .upload(com.azure.core.util.BinaryData.fromBytes("x".getBytes(StandardCharsets.UTF_8)), true);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        AzureBlobConnectorPlugin plugin = plugin("unused", limit);

        assertThatThrownBy(() -> build("azure-blob-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        AzureBlobConnectorPlugin plugin = plugin("unused", limit);
        ProcessEngine engine = build("azure-blob-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aChangeThatMightNotFitIsRefusedBeforeTheCallWhenTheEngineHasNoJsonSerializer() {
        String container = AzuriteSupport.newContainer();
        String key = "doc-" + UUID.randomUUID();
        putObjectTo(container, key);
        AzureBlobConnectorPlugin plugin = plugin(container, 1000);
        ProcessEngine engine = build("azure-blob-limit-nospin", plugin, false);
        try {
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey("azure-blob-limit-delete", Map.of("objectKey", key)))
                    .hasStackTraceContaining("Refused the Azure Blob operation 'azure-blob-delete' before the call")
                    .hasStackTraceContaining("the string-variable-limit is only 1000")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(AzuriteSupport.adminContainer(container)
                            .getBlobClient(key)
                            .downloadContent()
                            .toBytes())
                    .as("the blob still exists: nothing was deleted")
                    .isNotEmpty();
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aChangeRunsWhenTheEngineCanStoreAJsonObjectValue() {
        String container = AzuriteSupport.newContainer();
        String key = "doc-" + UUID.randomUUID();
        putObjectTo(container, key);
        AzureBlobConnectorPlugin plugin = plugin(container, 1);
        ProcessEngine engine = build("azure-blob-limit-write-spin", plugin, true);
        try {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey("azure-blob-limit-delete", Map.of("objectKey", key));

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "azureBlobKey");
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(stored.getValue()).isEqualTo(key);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aWriteRunsWithoutSpinAtTheDefaultLimitBecauseTheResultIsShort() {
        String container = AzuriteSupport.newContainer();
        String key = "doc-" + UUID.randomUUID();
        putObjectTo(container, key);
        AzureBlobConnectorPlugin plugin = plugin(container, null);
        ProcessEngine engine = build("azure-blob-limit-default-nospin", plugin, false);
        try {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey("azure-blob-limit-delete", Map.of("objectKey", key));

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "azureBlobKey");
            assertThat(stored).isInstanceOf(StringValue.class);
            assertThat(stored.getValue()).isEqualTo(key);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aReadIsNeverRefusedEvenBelowTheFloorOfAWrite() {
        String container = AzuriteSupport.newContainer();
        keysForJsonLength(1100).forEach(key -> putObjectTo(container, key));
        AzureBlobConnectorPlugin plugin = plugin(container, 1000);
        ProcessEngine engine = build("azure-blob-limit-read-nospin", plugin, false);
        try {
            // a write is refused at this limit (see above); the read runs and only storing its long result fails
            assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("azure-blob-limit-list"))
                    .hasStackTraceContaining("Cannot store a text of 1100 characters")
                    .satisfies(e -> assertThat(stackText(e)).doesNotContain("Refused the Azure Blob operation"));
        } finally {
            engine.close();
            plugin.close();
        }
    }

    private static String stackText(Throwable e) {
        java.io.StringWriter text = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(text));
        return text.toString();
    }
}
