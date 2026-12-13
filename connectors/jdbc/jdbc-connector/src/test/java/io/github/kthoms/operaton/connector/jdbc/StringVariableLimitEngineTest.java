/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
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
 * The string-variable-limit inside a real engine (H2, Spin JSON) against an H2 business database: the default 2000
 * (the width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). A {@code SINGLE_VALUE} text up
 * to the limit is a string variable, one character more is a JSON object value; a limit outside 1 to 4000 stops the
 * engine at startup; an update with a generated key that might not fit is refused before the statement when the
 * engine cannot store a JSON object value.
 */
class StringVariableLimitEngineTest {

    private static JdbcConnectorPlugin plugin(TestDatabase database, Integer limit) {
        JdbcConnectorPlugin plugin = new JdbcConnectorPlugin();
        plugin.setDataSources(Map.of(JdbcDataSourceRegistry.DEFAULT_NAME, database.properties));
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, JdbcConnectorPlugin plugin, boolean spin) {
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
                .addClasspathResource("bpmn/jdbc-limit.bpmn")
                .deploy();
        return engine;
    }

    private static TestDatabase database() {
        TestDatabase database = new TestDatabase();
        database.createSchema();
        return database;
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
        TestDatabase database = database();
        JdbcConnectorPlugin plugin = plugin(database, "raised".equals(engineName) ? 4000 : null);
        ProcessEngine engine = build("jdbc-limit-" + engineName + "-" + length, plugin, true);
        try {
            ProcessInstance instance =
                    engine.getRuntimeService().startProcessInstanceByKey("limit-query", Map.of("length", length));

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "text");
            if (string) {
                assertThat(stored).isInstanceOf(StringValue.class);
            } else {
                assertThat(stored).isInstanceOf(ObjectValue.class);
                assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
            }
            assertThat(stored.getValue()).isEqualTo("x".repeat(length));
            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("text")
                            .singleResult()
                            .getValue())
                    .isEqualTo("x".repeat(length));
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        JdbcConnectorPlugin plugin = plugin(new TestDatabase(), limit);

        assertThatThrownBy(() -> build("jdbc-limit-invalid-" + Math.abs(limit), plugin, true))
                .hasStackTraceContaining(JdbcConnectorException.class.getName())
                .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasStackTraceContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        JdbcConnectorPlugin plugin = plugin(database(), limit);
        ProcessEngine engine = build("jdbc-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getStringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void anUpdateWhoseKeyMightNotFitIsRefusedBeforeTheStatementWhenTheEngineHasNoJsonSerializer() throws SQLException {
        TestDatabase database = database();
        JdbcConnectorPlugin plugin = plugin(database, 100);
        ProcessEngine engine = build("jdbc-limit-nospin", plugin, false);
        String newId = "N-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey("limit-update", Map.of("newId", newId)))
                    .hasStackTraceContaining("Refused the JDBC operation 'jdbc-update' before the call")
                    .hasStackTraceContaining("the string-variable-limit is only 100")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(customerCount(database, newId))
                    .as("the statement did not run")
                    .isZero();
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void anUpdateRunsWhenTheEngineCanStoreAJsonObjectValue() throws SQLException {
        TestDatabase database = database();
        JdbcConnectorPlugin plugin = plugin(database, 1);
        ProcessEngine engine = build("jdbc-limit-write-spin", plugin, true);
        String newId = "N-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            ProcessInstance instance =
                    engine.getRuntimeService().startProcessInstanceByKey("limit-update", Map.of("newId", newId));

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "customerKey");
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(stored.getValue()).isEqualTo(newId);
            assertThat(customerCount(database, newId)).isEqualTo(1);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    private static int customerCount(TestDatabase database, String id) throws SQLException {
        try (Connection c = DriverManager.getConnection(database.url, "sa", "");
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM customer WHERE id = '" + id + "'")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    @Test
    void aQueryIsNeverRefusedAndAnUpdateWithoutAGeneratedKeyVariableRunsWithoutSpinAtALowLimit() {
        TestDatabase database = database();
        JdbcConnectorPlugin plugin = plugin(database, 100);
        ProcessEngine engine = build("jdbc-limit-read-nospin", plugin, false);
        try {
            // below the floor of the generated key and without Spin: the query runs, a short text is stored
            ProcessInstance instance =
                    engine.getRuntimeService().startProcessInstanceByKey("limit-query", Map.of("length", 100));
            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "text");
            assertThat(stored).isInstanceOf(StringValue.class);
            // only storing a result above the limit fails, loudly and without being refused
            assertThatThrownBy(() ->
                            engine.getRuntimeService().startProcessInstanceByKey("limit-query", Map.of("length", 101)))
                    .hasStackTraceContaining("Cannot store a text of 101 characters")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void theRefusalNamesTheRemedy() throws SQLException {
        TestDatabase database = database();
        JdbcConnectorPlugin plugin = plugin(database, 100);
        ProcessEngine engine = build("jdbc-limit-remedy", plugin, false);
        try {
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey("limit-update", Map.of("newId", "N-remedy")))
                    .hasStackTraceContaining("raise the string-variable-limit to at least 255 (at most 4000)");
        } finally {
            engine.close();
            plugin.close();
        }
    }
}
