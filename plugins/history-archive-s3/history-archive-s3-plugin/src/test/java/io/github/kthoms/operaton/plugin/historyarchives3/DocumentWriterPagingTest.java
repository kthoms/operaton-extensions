/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.DocumentWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Date;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.externaltask.LockedExternalTask;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.model.bpmn.Bpmn;

/**
 * The document writer reads long histories in pages of 500 rows. These tests run it on a real
 * embedded engine around the page boundary (499, 500, 501 and exactly two full pages) and for the
 * external task log, which the fixture process does not produce. Needs no S3.
 */
class DocumentWriterPagingTest {

    private TestEngine testEngine;

    @AfterEach
    void tearDown() {
        if (testEngine != null) {
            testEngine.close();
        }
    }

    private JsonNode documentOf(String processInstanceId, Set<ArchivePart> parts) throws IOException {
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) testEngine.engine.getProcessEngineConfiguration();
        HistoricProcessInstance instance = testEngine
                .engine
                .getHistoryService()
                .createHistoricProcessInstanceQuery()
                .processInstanceId(processInstanceId)
                .singleResult();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new DocumentWriter(parts)
                .write(
                        testEngine.engine.getHistoryService(),
                        testEngine.engine.getTaskService(),
                        configuration.getProcessEngineName(),
                        new Date(),
                        instance,
                        out);
        return new ObjectMapper().readTree(out.toByteArray());
    }

    @ParameterizedTest
    @ValueSource(ints = {499, 500, 501, 1000, 1001})
    void everyVariableIsWrittenOnceAroundThePageBoundary(int total) throws IOException {
        testEngine = TestEngine.start(TestEngine.offlinePlugin());
        // the fixture's decision adds the variable "risk": start with one less than the total
        int extraVariables = total - 1;
        VariableMap variables = Variables.createVariables();
        for (int i = 0; i < extraVariables; i++) {
            variables.putValue("v" + i, i);
        }
        String id = testEngine.finishedInstance(variables);

        JsonNode document = documentOf(id, EnumSet.of(ArchivePart.VARIABLES));

        Set<String> names = new HashSet<>();
        document.get("variableInstances")
                .forEach(node -> assertThat(names.add(node.get("name").asText()))
                        .as("variable %s appears once", node.get("name").asText())
                        .isTrue());
        assertThat(names).hasSize(total);
        assertThat(names).contains("risk", "v0", "v" + (extraVariables - 1));
    }

    @Test
    void theExternalTaskLogCarriesEveryStateOfAnExternalTask() throws IOException {
        testEngine = TestEngine.start(TestEngine.offlinePlugin());
        testEngine
                .engine
                .getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "external.bpmn",
                        Bpmn.createExecutableProcess("external-work")
                                .startEvent()
                                .serviceTask("work")
                                .operatonExternalTask("archive-topic")
                                .endEvent()
                                .done())
                .deploy();
        String id = testEngine
                .engine
                .getRuntimeService()
                .startProcessInstanceByKey("external-work")
                .getId();
        List<LockedExternalTask> locked = testEngine
                .engine
                .getExternalTaskService()
                .fetchAndLock(1, "worker")
                .topic("archive-topic", 60_000L)
                .execute();
        assertThat(locked).hasSize(1);
        testEngine.engine.getExternalTaskService().handleFailure(locked.get(0).getId(), "worker", "boom", 1, 0L);
        String externalTaskId = locked.get(0).getId();
        locked = testEngine
                .engine
                .getExternalTaskService()
                .fetchAndLock(1, "worker")
                .topic("archive-topic", 60_000L)
                .execute();
        assertThat(locked).hasSize(1);
        testEngine.engine.getExternalTaskService().complete(externalTaskId, "worker");

        JsonNode document = documentOf(id, EnumSet.of(ArchivePart.EXTERNAL_TASK_LOGS));

        JsonNode logs = document.get("externalTaskLog");
        assertThat(logs)
                .as("created, failed, created again (retry), successful")
                .hasSizeGreaterThanOrEqualTo(3);
        assertThat(logs).anySatisfy(log -> {
            assertThat(log.get("topicName").asText()).isEqualTo("archive-topic");
            assertThat(log.get("errorMessage").asText()).isEqualTo("boom");
        });
        assertThat(logs)
                .allSatisfy(
                        log -> assertThat(log.get("externalTaskId").asText()).isEqualTo(externalTaskId));
    }
}
