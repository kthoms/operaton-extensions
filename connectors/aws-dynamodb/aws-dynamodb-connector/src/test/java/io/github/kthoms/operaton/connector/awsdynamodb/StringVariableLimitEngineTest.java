/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awsdynamodb.internal.Json;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
 * The string-variable-limit inside a real engine (H2, Spin JSON) against LocalStack: the default 2000 (the width of
 * ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The item JSON of {@code dynamodb-get} up
 * to the limit is a string variable, one character more is a JSON object value; a limit outside 1 to 4000 stops the
 * engine at startup; a change of DynamoDB that returns an item is refused before the call when the engine cannot
 * store a JSON object value.
 */
class StringVariableLimitEngineTest {

    static {
        LocalStackSupport.ensureStarted();
    }

    private static DynamoDbConnectorPlugin plugin(Integer limit) {
        DynamoDbConnectorPlugin plugin = new DynamoDbConnectorPlugin();
        plugin.setConnections(Map.of("t", LocalStackSupport.connectionConfig()));
        plugin.setDefaultConnection("t");
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, DynamoDbConnectorPlugin plugin, boolean spin) {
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
                .addClasspathResource("bpmn/dynamodb-limit-get.bpmn")
                .addClasspathResource("bpmn/dynamodb-limit-put.bpmn")
                .deploy();
        return engine;
    }

    /** An item whose JSON text has exactly {@code length} characters. */
    private static Map<String, Object> itemWithJsonLength(String id, int length) {
        int base = Json.write(Map.of("note", "", "shipmentId", id)).length();
        return Map.of("shipmentId", id, "note", "n".repeat(length - base));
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
        String table = LocalStackSupport.newTable(false);
        String id = "L-" + length;
        Map<String, Object> item = itemWithJsonLength(id, length);
        String expected = Json.write(new java.util.TreeMap<>(item));
        assertThat(expected).hasSize(length);
        ProcessEngine engine = build(
                "dynamodb-limit-" + engineName + "-" + length, plugin("raised".equals(engineName) ? 4000 : null), true);
        try {
            try (var admin = LocalStackSupport.admin()) {
                admin.putItem(b -> b.tableName(table)
                        .item(io.github.kthoms.operaton.connector.awsdynamodb.internal.ItemCodec.toItem(item, "item")));
            }
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey("dynamodb-limit-get", Map.of("tracking", table, "shipmentId", id));

            TypedValue stored = engine.getHistoryService()
                    .createHistoricVariableInstanceQuery()
                    .processInstanceId(instance.getId())
                    .variableName("dynamodbItemJson")
                    .singleResult()
                    .getTypedValue();
            if (string) {
                assertThat(stored).isInstanceOf(StringValue.class);
            } else {
                assertThat(stored).isInstanceOf(ObjectValue.class);
                assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
            }
            assertThat(stored.getValue()).isEqualTo(expected);
        } finally {
            engine.close();
        }
    }

    @Test
    void aLimitOutsideTheBoundsStopsTheEngineAtStartup() {
        for (int limit : new int[] {0, 4001}) {
            assertThatThrownBy(() -> build("dynamodb-limit-bad-" + limit, plugin(limit), true))
                    .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit);
        }
    }

    @Test
    void aChangeThatReturnsAnItemIsRefusedBeforeTheCallWithoutAJsonSerializer() {
        String table = LocalStackSupport.newTable(false);
        ProcessEngine engine = build("dynamodb-limit-nospin", plugin(null), false);
        try {
            Map<String, Object> variables = Map.of("tracking", table, "item", Map.of("shipmentId", "R-1"));

            assertThatThrownBy(
                            () -> engine.getRuntimeService().startProcessInstanceByKey("dynamodb-limit-put", variables))
                    .hasStackTraceContaining("Refused the DynamoDB operation 'aws-dynamodb-put' before the call")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            try (var admin = LocalStackSupport.admin()) {
                assertThat(admin.scan(b -> b.tableName(table)).items()).isEmpty();
            }
        } finally {
            engine.close();
        }
    }
}
