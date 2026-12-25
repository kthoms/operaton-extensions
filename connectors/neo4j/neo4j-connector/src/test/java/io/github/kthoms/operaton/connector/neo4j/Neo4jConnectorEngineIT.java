/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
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
import org.operaton.bpm.engine.runtime.Job;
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
                // nothing listens on port 1: a call fails fast, and the driver does not retry for long
                Neo4jConnectionProperties down = new Neo4jConnectionProperties();
                down.setUri("bolt://localhost:1");
                down.setConnectTimeout(Duration.ofSeconds(2));
                down.setConnectionAcquisitionTimeout(Duration.ofSeconds(2));
                down.setMaxTransactionRetryTime(Duration.ofSeconds(1));
                // the variable column of the test database is 4000 characters wide
                Neo4jConnectionProperties wide = AbstractNeo4jIT.properties(neo4j);
                wide.setStringVariableLimit(4000);
                plugin = new Neo4jPlugin();
                plugin.setConnections(Map.of("default", properties, "tight", tight, "down", down, "wide", wide));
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
                    assertThat(e.getCause()).isNotNull();
                    // the cause chain shows the status code and the driver's stack, never the driver's message
                    for (Throwable cause = e.getCause(); cause != null; cause = cause.getCause()) {
                        assertThat(String.valueOf(cause.getMessage())).doesNotContain("secretword");
                    }
                    assertThat(e.getCause().getMessage()).contains("Neo.ClientError.Statement.SyntaxError");
                });
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-connector.bpmn")
    void aStepAfterACommittedWriteThatFailsRollsTheEngineBackWhileNeo4jKeepsTheWrite() {
        assertThatThrownBy(() -> start("write-then-fail", Map.of("customerId", "kept")))
                .hasMessageContaining("the step after the Neo4j write fails");

        // the engine transaction is gone, the Neo4j transaction is not (README: Write semantics)
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
        assertThat(customers()).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-connector.bpmn")
    void anUnreachableNeo4jFailsTheJobAndDecrementsItsRetries() {
        ProcessInstance instance = start("graph-down", Map.of());
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(job.getRetries()).isEqualTo(3);

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .isInstanceOfSatisfying(Neo4jConnectorException.class, e -> {
                    assertThat(e.getMessage()).contains("neo4j-write on connection 'down'");
                    assertThat(e.getMessage()).contains("the write may or may not have been committed");
                });

        // the job is still there, with one retry less, and the process instance did not move on
        Job failed = engine.getManagementService()
                .createJobQuery()
                .jobId(job.getId())
                .singleResult();
        assertThat(failed.getRetries()).isEqualTo(2);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
        assertThat(customers()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-connector.bpmn")
    @SuppressWarnings("unchecked")
    void aTextOverTheLimitInARowIsAnObjectValueAndDoesNotFailAtFlushTime() {
        // result rows are a list of maps, stored as an object value (no 2000/4000 column limit applies)
        String text = "c".repeat(5000);

        // the text goes in a map variable: a plain string variable over the column width fails by itself
        ProcessInstance instance = start("long-cell", Map.of("params", Map.of("text", text)));

        List<Map<String, Object>> rows =
                (List<Map<String, Object>>) engine.getRuntimeService().getVariable(instance.getId(), "rows");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("t", text);
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-delegate.bpmn")
    @SuppressWarnings("unchecked")
    void aDelegateTextOverTheLimitInARowIsAnObjectValueAndDoesNotFailAtFlushTime() {
        String text = "d".repeat(5000);

        ProcessInstance instance = start("delegate-long-cell", Map.of("params", Map.of("text", text)));

        List<Map<String, Object>> rows =
                (List<Map<String, Object>>) engine.getRuntimeService().getVariable(instance.getId(), "rows");
        assertThat(rows.get(0)).containsEntry("t", text);
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-delegate.bpmn")
    void aWriteDelegateWithAnOutputVariableExpressionThatFailsDoesNotWrite() {
        assertThatThrownBy(() -> start("delegate-bad-target", Map.of()))
                .isInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class);

        // the target was resolved before the write: nothing was committed
        try (Session session = raw.session()) {
            assertThat(session.run("MATCH (c:Customer {id: 'bad-target'}) RETURN count(c)")
                            .single()
                            .get(0)
                            .asLong())
                    .isZero();
        }
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-delegate.bpmn")
    void aDelegateRefusesANonLiteralQueryWithoutEvaluatingIt() {
        int before = Marker.TOUCHED.get();

        assertThatThrownBy(() -> start("delegate-injection-side-effect", Map.of("marker", new Marker())))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("Field 'query' must be literal Cypher text");

        assertThat(Marker.TOUCHED.get()).isEqualTo(before);
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-connector.bpmn")
    void withTheLimitRaisedTo4000AConnectorTextOf4000IsAStringAndOneOf4001FailsClearly() {
        String atLimit = "w".repeat(4000);

        ProcessInstance a = start("wide-text", Map.of("params", Map.of("text", atLimit)));
        TypedValue stored = engine.getRuntimeService().getVariableTyped(a.getId(), "text2");
        assertThat(stored.getType().getName()).isEqualTo("string");
        assertThat(stored.getValue()).isEqualTo(atLimit);

        assertThatThrownBy(() -> start("wide-text", Map.of("params", Map.of("text", "w".repeat(4001)))))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("4001 characters")
                .hasMessageContaining("string-variable-limit (4000)");
    }

    @Test
    @Deployment(resources = "bpmn/neo4j-delegate.bpmn")
    void withTheLimitRaisedTo4000ADelegateTextOf3000IsAStringAndOneOf4001IsAJsonObjectValue() {
        String between = "x".repeat(3000);
        String over = "y".repeat(4001);

        ProcessInstance a = start("delegate-wide-text", Map.of("params", Map.of("text", between)));
        ProcessInstance b = start("delegate-wide-text", Map.of("params", Map.of("text", over)));

        TypedValue stored = engine.getRuntimeService().getVariableTyped(a.getId(), "text2");
        assertThat(stored.getType().getName()).isEqualTo("string");
        assertThat(stored.getValue()).isEqualTo(between);
        ObjectValue json = engine.getRuntimeService().getVariableTyped(b.getId(), "text2");
        assertThat(json.getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(json.getValue()).isEqualTo(over);
    }
}
