/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.neo4j.Neo4jContainer;

/** The connectors and delegates run from BPMN in an embedded engine against a real Neo4j. */
@Testcontainers
class Neo4jConnectorEngineIT {

    @Container
    static Neo4jContainer neo4j = AbstractNeo4jIT.newContainer();

    static Neo4jPlugin plugin;
    static Driver raw;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                Neo4jConnectionProperties properties = AbstractNeo4jIT.properties(neo4j);
                // maps its rows into at most 3 values: a returned range of 10 cannot be mapped
                Neo4jConnectionProperties tight = AbstractNeo4jIT.properties(neo4j);
                tight.setMaxValues(3);
                plugin = new Neo4jPlugin();
                plugin.setConnections(Map.of("default", properties, "tight", tight));
                configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(plugin);
                raw = GraphDatabase.driver(neo4j.getBoltUrl(), AuthTokens.basic("neo4j", AbstractNeo4jIT.PASSWORD));
            })
            .build();

    @AfterAll
    static void close() {
        plugin.close();
        raw.close();
    }

    @BeforeEach
    void clean() {
        try (Session session = raw.session()) {
            session.run("MATCH (n) DETACH DELETE n").consume();
        }
    }

    private long customers() {
        try (Session session = raw.session()) {
            return session.run("MATCH (c:Customer) RETURN count(c)")
                    .single()
                    .get(0)
                    .asLong();
        }
    }

    private ProcessInstance start(String key, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(key, variables);
    }

    private Object historic(ProcessInstance instance, String name) {
        HistoricVariableInstance variable = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
        return variable == null ? NO_VARIABLE : variable.getValue();
    }

    private static final Object NO_VARIABLE = new Object() {
        @Override
        public String toString() {
            return "<no variable>";
        }
    };

    private void assertEnded(ProcessInstance instance) {
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    @Test
    void connectorsAreRegisteredThroughTheServiceLoader() {
        for (Neo4jOperation operation : Neo4jOperation.values()) {
            assertThat(Connectors.getConnector(operation.connectorId()).getId()).isEqualTo(operation.connectorId());
        }
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-connector.bpmn")
    @SuppressWarnings("unchecked")
    void everyConnectorRunsInAProcess() {
        ProcessInstance instance = start("graph-flow", Map.of("customerId", "c1", "name", "Ada"));

        assertEnded(instance);
        assertThat((Map<String, Object>) historic(instance, "written"))
                .containsEntry("nodesCreated", 1)
                .containsEntry("propertiesSet", 2)
                .containsEntry("containsUpdates", true);
        assertThat((List<Map<String, Object>>) historic(instance, "rows"))
                .containsExactly(Map.of("id", "c1", "name", "Ada"));
        assertThat(historic(instance, "rowCount")).isEqualTo(1);
        assertThat(historic(instance, "cut")).isEqualTo(false);
        assertThat(historic(instance, "cols")).isEqualTo(List.of("id", "name"));
        assertThat(historic(instance, "total")).isEqualTo(1L);
        assertThat(customers()).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-connector.bpmn")
    @SuppressWarnings("unchecked")
    void aConfirmedWriteWhoseRowsCannotBeMappedCompletesTheStepAndLeavesTheRowOutputsNull() {
        ProcessInstance instance = start("write-unreadable", Map.of("customerId", "c1"));

        // ERR-9: the write is committed and the job did not fail, so a retry cannot write twice
        assertEnded(instance);
        assertThat(customers()).isEqualTo(1);
        assertThat((Map<String, Object>) historic(instance, "written")).containsEntry("nodesCreated", 1);
        // the connector response carries the keys with null, so the output mappings resolve
        assertThat(historic(instance, "rows")).isNull();
        assertThat(historic(instance, "rowCount")).isNull();
        assertThat(historic(instance, "cut")).isNull();
        assertThat(historic(instance, "cols")).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-connector.bpmn")
    void aConnectorTextAtTheStringVariableLimitIsStoredAndALongerOneFailsClearly() {
        String atLimit = "a".repeat(2000);

        ProcessInstance a = start("long-text", Map.of("text", atLimit));
        TypedValue stored = engine.getRuntimeService().getVariableTyped(a.getId(), "text2");
        assertThat(stored.getType().getName()).isEqualTo("string");
        assertThat(stored.getValue()).isEqualTo(atLimit);

        // the connector's output mapping would hand the engine the plain text: refused with an explanation
        assertThatThrownBy(() -> start("long-text", Map.of("text", "b".repeat(2001))))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("2001 characters")
                .hasMessageContaining("string-variable-limit (2000)")
                .hasMessageContaining("Neo4jValueDelegate");
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-delegate.bpmn")
    void aDelegateStoresATextAtTheLimitAsStringAndALongerOneAsJsonObjectValue() {
        String atLimit = "a".repeat(2000);
        String overLimit = "b".repeat(2001);

        ProcessInstance a = start("delegate-long-text", Map.of("params", Map.of("text", atLimit)));
        ProcessInstance b = start("delegate-long-text", Map.of("params", Map.of("text", overLimit)));

        TypedValue stored = engine.getRuntimeService().getVariableTyped(a.getId(), "text2");
        assertThat(stored.getType().getName()).isEqualTo("string");
        assertThat(stored.getValue()).isEqualTo(atLimit);
        ObjectValue json = engine.getRuntimeService().getVariableTyped(b.getId(), "text2");
        assertThat(json.getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(json.getValue()).isEqualTo(overLimit);
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-connector.bpmn")
    void anEmptyResultCanRaiseABusinessErrorThatABoundaryEventCatches() {
        ProcessInstance missing = start("customer-lookup", Map.of("customerId", "nobody"));
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(missing.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("notFound");

        try (Session session = raw.session()) {
            session.run("CREATE (:Customer {id: 'c1', name: 'Ada'})").consume();
        }
        ProcessInstance found = start("customer-lookup", Map.of("customerId", "c1"));
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(found.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("found");
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-delegate.bpmn")
    @SuppressWarnings("unchecked")
    void everyDelegateRunsInAProcess() {
        try (Session session = raw.session()) {
            session.run("CREATE (:Customer {id: 'c0', score: 99})").consume();
        }
        ProcessInstance instance = start(
                "delegates",
                Map.of(
                        "customer", Map.of("id", "c1", "name", "Ada", "score", 70),
                        "filter", Map.of("min", 50)));

        assertEnded(instance);
        assertThat((Map<String, Object>) historic(instance, "written"))
                .containsEntry("nodesCreated", 1)
                .containsEntry("propertiesSet", 3);
        assertThat((List<Map<String, Object>>) historic(instance, "created")).containsExactly(Map.of("id", "c1"));
        assertThat((List<Map<String, Object>>) historic(instance, "rows"))
                .extracting(r -> r.get("id"))
                .containsExactly("c0", "c1");
        assertThat(historic(instance, "rowCount")).isEqualTo(2);
        assertThat(historic(instance, "cut")).isEqualTo(false);
        assertThat(historic(instance, "cols")).isEqualTo(List.of("id"));
        assertThat(historic(instance, "total")).isEqualTo(2L);
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-delegate.bpmn")
    @SuppressWarnings("unchecked")
    void aConfirmedWriteOfADelegateWhoseRowsCannotBeMappedLeavesThoseVariablesUnset() {
        ProcessInstance instance = start("delegate-unreadable", Map.of());

        assertEnded(instance);
        assertThat(customers()).isEqualTo(1);
        assertThat((Map<String, Object>) historic(instance, "written")).containsEntry("nodesCreated", 1);
        assertThat(historic(instance, "rows")).isSameAs(NO_VARIABLE);
        assertThat(historic(instance, "rowCount")).isSameAs(NO_VARIABLE);
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-delegate.bpmn")
    void aDelegateRefusesQueryTextBuiltFromProcessData() {
        assertThatThrownBy(() -> start("delegate-injection", Map.of("name", "x' OR 1=1 //")))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("Field 'query' must be literal Cypher text");
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-delegate.bpmn")
    void aDelegateNeedsItsResultVariableAndRejectsAnOutputItsOperationDoesNotHave() {
        assertThatThrownBy(() -> start("delegate-no-result-variable", Map.of()))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("Field 'resultVariable' is required");
        assertThatThrownBy(() -> start("delegate-wrong-output", Map.of()))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("neo4j-query has no output 'value'");
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-delegate.bpmn")
    void aFailureOfTheDatabaseReachesTheEngineWithItsStatusCode() {
        assertThatThrownBy(() -> start("delegate-failure", Map.of()))
                .isInstanceOfSatisfying(Neo4jConnectorException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("Neo.ClientError.Statement.SyntaxError");
                    assertThat(e.getMessage()).doesNotContain("secretword");
                });
    }
}
