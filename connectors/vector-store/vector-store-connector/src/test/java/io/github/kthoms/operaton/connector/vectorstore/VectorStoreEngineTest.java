/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/** The connectors and delegates inside a real engine (H2) with Connect and Spin, against a real embeddings endpoint. */
class VectorStoreEngineTest {

    static final String MARKER = "SECRET-MARKER-9f3a";
    static final FakeEmbeddingsServer FAKE = new FakeEmbeddingsServer();

    // not final: ProcessEngineExtension injects the engine into ProcessEngine fields
    static ProcessEngine ENGINE;

    static {
        VectorStorePlugin plugin = TestEngines.plugin(FAKE).addStore("kb", pgOrMemory());
        plugin.setMaxDocumentBytes(200);
        ENGINE = TestEngines.build("vector-store-engine-test", plugin);
    }

    @RegisterExtension
    static ProcessEngineExtension extension =
            ProcessEngineExtension.builder().useProcessEngine(ENGINE).build();

    RuntimeService runtimeService;
    TaskService taskService;

    private static StoreConfig pgOrMemory() {
        return PgVectorServer.store("fake", FakeEmbeddingsServer.DIMENSIONS);
    }

    @AfterAll
    static void stop() {
        FAKE.close();
        ENGINE.close();
    }

    @BeforeEach
    void setUp() {
        FAKE.reset();
        runtimeService = ENGINE.getRuntimeService();
        taskService = ENGINE.getTaskService();
    }

    private Job runAsyncJob(ProcessInstance instance) {
        return ENGINE.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    private String failedJobMessage(String processKey, Map<String, Object> variables) {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(processKey, variables);
        Job job = runAsyncJob(instance);
        assertThatThrownBy(() -> ENGINE.getManagementService().executeJob(job.getId()))
                .isInstanceOf(VectorStoreException.class);
        return ENGINE.getManagementService()
                .createJobQuery()
                .jobId(job.getId())
                .singleResult()
                .getExceptionMessage();
    }

    @Test
    @Deployment(resources = "bpmn/knowledge-connectors.bpmn")
    void ingestSearchAndDeleteRunAsServiceTasks() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "knowledge-connectors",
                Variables.putValue("docId", "refund-policy")
                        .putValue(
                                "docText",
                                "Damaged goods are refunded within 14 days. Shipping is free for orders above 50 euro.")
                        .putValue("chunkSize", 60)
                        .putValue("category", "billing")
                        .putValue("question", "refund for damaged goods"));

        assertThat(runtimeService.getVariable(instance.getId(), "chunks")).isEqualTo(2);
        assertThat(runtimeService.getVariable(instance.getId(), "ingestModel")).isEqualTo("fake");
        assertThat(runtimeService.getVariable(instance.getId(), "hitCount")).isEqualTo(2);
        Object texts = runtimeService.getVariable(instance.getId(), "hitTexts");
        assertThat(texts).isInstanceOf(List.class);
        assertThat((List<?>) texts).hasSize(2);
        assertThat(((List<?>) texts).get(0)).asString().contains("Damaged goods");

        ObjectValue hits = runtimeService.getVariableTyped(instance.getId(), "hits");
        assertThat(hits.getSerializationDataFormat()).isEqualTo("application/json");
        List<?> matches = (List<?>) hits.getValue();
        Map<?, ?> best = (Map<?, ?>) matches.get(0);
        assertThat(best.get("documentId")).isEqualTo("refund-policy");
        assertThat(best.get("chunkIndex")).isEqualTo(0);
        assertThat(((Map<?, ?>) best.get("metadata")).get("category")).isEqualTo("billing");
        assertThat(((Map<?, ?>) best.get("metadata")).get("revision")).isEqualTo("3");
        assertThat((Double) best.get("score")).isBetween(0.0, 1.0);

        taskService.complete(taskService.createTaskQuery().singleResult().getId());

        assertThat(runtimeService.createProcessInstanceQuery().count()).isZero();
        // the document is gone: the same search in a second run finds nothing
        ProcessInstance second = runtimeService.startProcessInstanceByKey(
                "knowledge-connectors",
                Variables.putValue("docId", "other")
                        .putValue("docText", "Unrelated pelican facts.")
                        .putValue("chunkSize", 100)
                        .putValue("category", "billing")
                        .putValue("question", "refund for damaged goods"));
        assertThat(runtimeService.getVariable(second.getId(), "hitTexts")).isInstanceOf(List.class);
        assertThat((List<?>) runtimeService.getVariable(second.getId(), "hitTexts"))
                .isEqualTo(List.of("Unrelated pelican facts."));
        taskService.complete(taskService.createTaskQuery().singleResult().getId());
    }

    @Test
    @Deployment(resources = "bpmn/knowledge-delegates.bpmn")
    void delegatesTakeFileVariablesAndWriteResultVariables() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "knowledge-delegates",
                Variables.putValue("docId", "kb-file")
                        .putValue(
                                "kbFile",
                                Variables.fileValue("kb.txt")
                                        .file("Pelicans eat fish. Cats eat mice.".getBytes(StandardCharsets.UTF_8))
                                        .mimeType("text/plain")
                                        .create())
                        .putValue("question", "what do pelicans eat"));

        assertThat(runtimeService.createProcessInstanceQuery().count()).isZero();
        assertThat(ENGINE.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("ingestedChunks")
                        .singleResult()
                        .getValue())
                .isEqualTo(1);
        Object found = ENGINE.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("found")
                .singleResult()
                .getValue();
        assertThat((List<?>) found).hasSize(1);
        assertThat(((Map<?, ?>) ((List<?>) found).get(0)).get("text")).isEqualTo("Pelicans eat fish. Cats eat mice.");
    }

    @Test
    @Deployment(resources = "bpmn/ingest-oversize.bpmn")
    void anIncidentMessageNamesTheLimitAndNeverTheDocumentText() {
        String message = failedJobMessage("ingest-oversize", Map.of("docText", MARKER + " " + "x".repeat(300)));

        assertThat(message).contains("'text'").contains("max-document-bytes").doesNotContain(MARKER);
    }

    @Test
    @Deployment(resources = "bpmn/ingest-credential.bpmn")
    void credentialsAreNeverAcceptedAsProcessData() {
        String message = failedJobMessage("ingest-credential", Map.of());

        assertThat(message).contains("'password' is not accepted").doesNotContain("hunter2");
    }

    @Test
    @Deployment(resources = "bpmn/ingest-unknown-input.bpmn")
    void unknownInputsFailAndNameTheAcceptedOnes() {
        String message = failedJobMessage("ingest-unknown-input", Map.of());

        assertThat(message).contains("Unknown input parameter 'query'").contains("documentId");
    }

    @Test
    @Deployment(resources = {"bpmn/ingest-to-store.bpmn", "bpmn/search-in-store.bpmn"})
    void aCallNamesItsStoreAndStoresAreIsolated() {
        ProcessInstance ingest = runtimeService.startProcessInstanceByKey(
                "ingest-to-store", Map.of("store", "kb", "docText", "Isolated pelican knowledge."));
        ENGINE.getManagementService().executeJob(runAsyncJob(ingest).getId());

        ProcessInstance inKb = runtimeService.startProcessInstanceByKey(
                "search-in-store", Map.of("store", "kb", "question", "pelican"));
        ENGINE.getManagementService().executeJob(runAsyncJob(inKb).getId());
        ProcessInstance inDefault = runtimeService.startProcessInstanceByKey(
                "search-in-store", Map.of("store", "default", "question", "pelican"));
        ENGINE.getManagementService().executeJob(runAsyncJob(inDefault).getId());

        assertThat(ENGINE.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(inKb.getId())
                        .variableName("hitCount")
                        .singleResult()
                        .getValue())
                .isEqualTo(1);
        assertThat(ENGINE.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(inDefault.getId())
                        .variableName("hitCount")
                        .singleResult()
                        .getValue())
                .isEqualTo(0);
        String unknown = failedJobMessage("search-in-store", Map.of("store", MARKER, "question", "x"));
        assertThat(unknown).contains("Unknown store").contains("kb").doesNotContain(MARKER);
    }

    @Test
    @Deployment(resources = "bpmn/delegate-unknown-field.bpmn")
    void aDelegateFieldItDoesNotHaveFailsInsteadOfBeingIgnored() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("delegate-unknown-field");
        Job job = runAsyncJob(instance);

        assertThatThrownBy(() -> ENGINE.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("query");
        assertThat(runtimeService.createProcessInstanceQuery().count()).isEqualTo(1);
    }
}
