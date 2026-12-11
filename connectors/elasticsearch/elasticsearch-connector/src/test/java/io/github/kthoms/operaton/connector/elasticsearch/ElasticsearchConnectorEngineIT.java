/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/** The connectors run from BPMN in an embedded engine against a real Elasticsearch. */
class ElasticsearchConnectorEngineIT {

    static ElasticsearchConnectorPlugin plugin;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                plugin = new ElasticsearchConnectorPlugin();
                ElasticsearchConnectionProperties dead = new ElasticsearchConnectionProperties();
                dead.setUris(List.of("http://127.0.0.1:1"));
                plugin.setConnections(Map.of("default", ElasticsearchSupport.properties(), "dead", dead));
                configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(plugin);
            })
            .build();

    @AfterAll
    static void close() {
        plugin.close();
    }

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    @Test
    @Deployment(resources = "bpmn/elasticsearch-connector.bpmn")
    @SuppressWarnings("unchecked")
    void everyConnectorRunsInAProcess() {
        String index = ElasticsearchSupport.uniqueIndex();
        Map<String, Object> variables = new HashMap<>();
        variables.put("index", index);
        variables.put("orderId", "o-1");
        variables.put("customerId", "C-1");
        variables.put("total", new BigDecimal("99.90"));
        variables.put("items", List.of(Map.of("sku", "A-1", "qty", 2), Map.of("sku", "B-7", "qty", 1)));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("orders-crud", variables);

        assertThat(variable(instance, "indexResult")).isEqualTo("created");
        assertThat(variable(instance, "version")).isEqualTo(1L);
        Map<String, Object> order = (Map<String, Object>) variable(instance, "order");
        assertThat(order).containsEntry("customerId", "C-1").containsEntry("status", "NEW");
        assertThat(order.get("total")).isEqualTo(99.9);
        assertThat((List<?>) order.get("items")).hasSize(2);
        assertThat(variable(instance, "updateResult")).isEqualTo("updated");
        assertThat(variable(instance, "bulkIndexed")).isEqualTo(2L);
        assertThat(variable(instance, "orderCount")).isEqualTo(2L);
        List<Map<String, Object>> orders = (List<Map<String, Object>>) variable(instance, "orders");
        assertThat(orders).extracting(o -> o.get("_id")).containsExactly("b-1", "o-1");
        assertThat(orders).extracting(o -> o.get("status")).containsExactly("NEW", "SHIPPED");
        assertThat(variable(instance, "deletedCount")).isEqualTo(1L);

        assertThat(ElasticsearchSupport.count(index)).isEqualTo(2);
        assertThat(ElasticsearchSupport.source(index, "b-2")).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/elasticsearch-connector.bpmn")
    void aFailingCallFailsTheTaskWithElasticsearchsReason() {
        // the index name is invalid for Elasticsearch (upper case)
        Map<String, Object> variables =
                Map.of("index", "INVALID_Index", "orderId", "o-1", "customerId", "C", "total", 1, "items", List.of());

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("orders-crud", variables))
                .hasStackTraceContaining("invalid_index_name_exception");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/elasticsearch-unreachable.bpmn")
    void anUnreachableElasticsearchFailsTheTaskAndRollsBackTheInstance() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("unreachable"))
                .hasStackTraceContaining("elasticsearch-get")
                .hasStackTraceContaining("cannot connect")
                .hasStackTraceContaining("connection 'dead'");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }
}
