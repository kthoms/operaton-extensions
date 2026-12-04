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
package io.github.kthoms.operaton.connector.mongodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.json.SpinJsonNode;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;

/** The connectors and delegates run from BPMN in an embedded engine against a real MongoDB. */
@Testcontainers
class MongoConnectorEngineIT {

    @Container
    static MongoDBContainer mongo = new MongoDBContainer("mongo:8");

    static MongoConnectorPlugin plugin;
    static MongoClient raw;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                MongoConnectionProperties properties = new MongoConnectionProperties();
                properties.setUri(mongo.getConnectionString());
                properties.setDatabase("shop");
                plugin = new MongoConnectorPlugin();
                plugin.setConnections(Map.of("default", properties));
                configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(plugin);
                raw = MongoClients.create(mongo.getConnectionString());
            })
            .build();

    @AfterAll
    static void close() {
        plugin.close();
        raw.close();
    }

    @BeforeEach
    void clean() {
        raw.getDatabase("shop").drop();
    }

    private ProcessInstance start(String key, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(key, variables);
    }

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    @Test
    void connectorsAreRegisteredThroughTheServiceLoader() {
        for (MongoOperation operation : MongoOperation.values()) {
            assertThat(Connectors.getConnector(operation.connectorId()).getId()).isEqualTo(operation.connectorId());
        }
    }

    @Test
    @Deployment(resources = "bpmn/mongodb-connector.bpmn")
    @SuppressWarnings("unchecked")
    void everyConnectorRunsInAProcess() {
        ProcessInstance instance = start(
                "orders-crud",
                Map.of(
                        "customerId",
                        "C-1",
                        "total",
                        new BigDecimal("99.90"),
                        "items",
                        List.of(Map.of("sku", "A-1", "qty", 2), Map.of("sku", "B-7", "qty", 1))));

        assertThat(variable(instance, "orderId")).isInstanceOf(String.class);
        Map<String, Object> order = (Map<String, Object>) variable(instance, "order");
        assertThat(order)
                .containsEntry("customerId", "C-1")
                .containsEntry("status", "NEW")
                .containsEntry("total", new BigDecimal("99.90"));
        assertThat((List<Map<String, Object>>) order.get("items")).hasSize(2);
        assertThat(variable(instance, "modified")).isEqualTo(1L);
        assertThat(variable(instance, "shipped")).isEqualTo(1L);
        SpinJsonNode totals = (SpinJsonNode) variable(instance, "totals");
        assertThat(totals.prop("_id").stringValue()).isEqualTo("C-1");
        assertThat(totals.prop("sum").stringValue()).isEqualTo("99.90");
        assertThat(variable(instance, "deleted")).isEqualTo(1L);
        assertThat(raw.getDatabase("shop").getCollection("orders").countDocuments())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/mongodb-connector.bpmn")
    void aConnectorRejectsServerSideJavaScriptInJsonTextBuiltFromProcessData() {
        // the connector cannot tell literal text from expression text: the policy check is what stops this
        assertThatThrownBy(() -> start("connector-injection", Map.of("name", "x\", \"$where\": \"sleep(1) || true")))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("'filter' uses '$where'");

        ProcessInstance benign = start("connector-injection", Map.of("name", "x"));
        assertThat(variable(benign, "total")).isEqualTo(0L);
    }

    @Test
    @Deployment(resources = "bpmn/mongodb-connector.bpmn")
    void aConnectorFilterThatEvaluatesToNullFailsInsteadOfCountingEverything() {
        raw.getDatabase("shop").getCollection("orders").insertOne(new Document("_id", "o-1"));
        Map<String, Object> variables = new HashMap<>();
        variables.put("filterVar", null);

        assertThatThrownBy(() -> start("connector-null-filter", variables))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("'filter' is set but null");
    }

    @Test
    @Deployment(resources = "bpmn/mongodb-delegate.bpmn")
    void aDelegateFilterThatEvaluatesToNullFails() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("filterVar", null);

        assertThatThrownBy(() -> start("delegate-null-filter", variables))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("Field 'filter' evaluated to null");
    }

    @Test
    @Deployment(resources = "bpmn/mongodb-connector.bpmn")
    void anEmptyResultCanRaiseABusinessErrorThatABoundaryEventCatches() {
        ProcessInstance missing = start("order-lookup", Map.of("orderId", "does-not-exist"));
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(missing.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("notFound");

        raw.getDatabase("shop").getCollection("orders").insertOne(new Document("_id", "o-1").append("n", 1));
        ProcessInstance found = start("order-lookup", Map.of("orderId", "o-1"));
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(found.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("found");
    }

    @Test
    @Deployment(resources = "bpmn/mongodb-delegate.bpmn")
    @SuppressWarnings("unchecked")
    void everyDelegateRunsInAProcess() {
        ProcessInstance instance = start(
                "delegates",
                Map.of(
                        "people",
                        List.of(
                                Map.of("_id", "p1", "name", "Ann", "age", 40),
                                Map.of("_id", "p2", "name", "Ben", "age", 17),
                                Map.of("_id", "p3", "name", "Cy", "age", 22)),
                        "minAge",
                        18,
                        "renames",
                        Map.of("newName", "Anna")));

        assertThat(variable(instance, "inserted")).isEqualTo(3);
        List<Map<String, Object>> adults = (List<Map<String, Object>>) variable(instance, "adults");
        assertThat(adults).extracting(a -> a.get("_id")).containsExactly("p1", "p3");
        assertThat(variable(instance, "adultCount")).isEqualTo(2);
        assertThat(variable(instance, "modified")).isEqualTo(1L);
        assertThat(variable(instance, "total")).isEqualTo(3L);
        assertThat(((Map<String, Object>) variable(instance, "stats")).get("avg"))
                .isEqualTo((40 + 17 + 22) / 3.0);
        assertThat(variable(instance, "deleted")).isEqualTo(1L);
        assertThat(raw.getDatabase("shop")
                        .getCollection("people")
                        .find(new Document("_id", "p1"))
                        .first()
                        .getString("name"))
                .isEqualTo("Anna");
    }

    @Test
    @Deployment(resources = "bpmn/mongodb-delegate.bpmn")
    void aDelegateRefusesJsonTextBuiltFromProcessData() {
        assertThatThrownBy(() -> start("delegate-injection", Map.of("name", "x\", \"$where\": \"1")))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("Field 'filter' must be literal JSON text");
    }

    @Test
    @Deployment(resources = "bpmn/mongodb-delegate.bpmn")
    void aFailureOfTheDatabaseReachesTheEngine() {
        Map<String, Object> variables = Map.of(
                "people", List.of(Map.of("_id", "p1", "age", 1), Map.of("_id", "p1", "age", 2)),
                "minAge", 1,
                "renames", Map.of("newName", "x"));

        assertThatThrownBy(() -> start("delegates", variables))
                .isInstanceOf(MongoConnectorException.class)
                .hasCauseInstanceOf(com.mongodb.MongoException.class)
                .hasMessageContaining("E11000");
    }
}
