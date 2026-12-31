/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.LinkedHashMap;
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

/** The connectors and the delegates run from BPMN in an embedded engine against a real Solr. */
class SolrConnectorEngineIT {

    static SolrPlugin plugin;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                plugin = new SolrPlugin();
                SolrConnectionProperties dead = new SolrConnectionProperties();
                dead.setBaseUrl("http://127.0.0.1:1/solr");
                dead.setCollection(SolrSupport.COLLECTION);
                plugin.setConnections(Map.of("default", SolrSupport.properties(), "dead", dead));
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
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult()
                .getValue();
    }

    @Test
    @Deployment(resources = "bpmn/solr-connector.bpmn")
    @SuppressWarnings("unchecked")
    void everyConnectorRunsInAProcess() {
        String p = SolrSupport.uniquePrefix();
        Map<String, Object> variables = new HashMap<>();
        variables.put("docId", p + "doc");
        variables.put("checksum", p + "sha256");
        variables.put("title", "Invoice 4711");
        variables.put("pages", 3);

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("solr-crud", variables);

        assertThat(instance.isEnded()).isTrue();
        assertThat(variable(instance, "duplicatesBefore")).isEqualTo(0L);
        assertThat(variable(instance, "indexed")).isEqualTo(2);
        assertThat(variable(instance, "duplicatesAfter")).isEqualTo(2L);
        assertThat((List<Map<String, Object>>) variable(instance, "hits"))
                .containsExactly(
                        Map.of("id", p + "doc", "status_s", "approved"),
                        Map.of("id", p + "doc-copy", "status_s", "received"));
        assertThat((Map<String, Long>) variable(instance, "statusCounts"))
                .containsExactly(Map.entry("approved", 1L), Map.entry("received", 1L));
        assertThat(variable(instance, "document"))
                .isEqualTo(Map.of("id", p + "doc", "title_s", "Invoice 4711", "pages_i", 3, "status_s", "approved"));
        assertThat(SolrSupport.count(SolrSupport.COLLECTION, "checksum_s:" + p + "sha256"))
                .isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/solr-connector.bpmn")
    void aFailingCallFailsTheTaskWithSolrsReasonAndRollsBack() {
        String p = SolrSupport.uniquePrefix();
        // pages_i is an int field: Solr refuses the text, the whole instance rolls back
        Map<String, Object> variables =
                Map.of("docId", p + "doc", "checksum", p + "sha", "title", "x", "pages", "many");

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("solr-crud", variables))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("solr-add on collection 'documents' (connection 'default') failed with HTTP 400");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
        assertThat(SolrSupport.count(SolrSupport.COLLECTION, "id:" + p + "*")).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/solr-unreachable.bpmn")
    void anUnreachableSolrFailsTheTaskAndRollsBackTheInstance() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("unreachable"))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("solr-query on collection 'documents' (connection 'dead')")
                .hasMessageContaining("cannot connect");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/solr-delegates.bpmn")
    @SuppressWarnings("unchecked")
    void theDelegatesRunInAProcess() {
        String p = SolrSupport.uniquePrefix();
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("id", p + "doc");
        document.put("checksum_s", p + "sha");
        document.put("status_s", "received");
        Map<String, Object> variables = new HashMap<>();
        variables.put("document", document);
        variables.put("update", Map.of("status_s", Map.of("set", "approved")));
        variables.put("parameters", Map.of("p_checksum", p + "sha"));
        variables.put("prefix", "match");

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("solr-delegates", variables);

        assertThat(instance.isEnded()).isTrue();
        assertThat(variable(instance, "indexed")).isEqualTo(1);
        assertThat((Map<String, Object>) variable(instance, "found"))
                .isEqualTo(Map.of("id", p + "doc", "status_s", "approved"));
        assertThat(variable(instance, "matchCount")).isEqualTo(1L);
        assertThat(SolrSupport.visibleCount(SolrSupport.COLLECTION, "id:" + p + "*"))
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/solr-delegates.bpmn")
    void aQueryFromAnExpressionIsRefusedBeforeSolrIsCalled() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("query-from-expression", Map.of("userQuery", "*:*")))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("Field 'query' must be literal query text, not an expression");
    }

    @Test
    @Deployment(resources = "bpmn/solr-delegates.bpmn")
    void fieldsTheOperationDoesNotReadAreRefused() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("unused-output"))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("solr-delete has no output 'count'; remove the field 'countVariable'");
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("unused-input"))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("Input 'rows' is not used by solr-delete");
    }

    @Test
    @Deployment(resources = "bpmn/solr-delegates.bpmn")
    void anOutputVariableWithoutItsInputIsRefusedBeforeSolrIsCalled() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("facets-without-input"))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("'facetsVariable' needs the field 'facetFields'");
    }
}
