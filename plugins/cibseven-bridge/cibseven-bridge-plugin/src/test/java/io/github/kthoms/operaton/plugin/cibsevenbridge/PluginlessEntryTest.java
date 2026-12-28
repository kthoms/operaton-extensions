/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.cibseven.bpm.engine.ProcessEngines;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.engine.task.Task;
import org.cibseven.bpm.model.bpmn.Bpmn;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/** The foreign API works on an Operaton engine built without the bridge plugin: lookup through ProcessEngines. */
class PluginlessEntryTest {

    @Test
    void processEnginesLookupWithoutPlugin() {
        ProcessEngine operaton = TestEngines.inMemory("pluginless");
        try {
            org.cibseven.bpm.engine.ProcessEngine engine = ProcessEngines.getProcessEngine(operaton.getName());
            assertThat(engine).isNotNull();
            assertThat(engine.getName()).isEqualTo(operaton.getName());
            assertThat(ProcessEngines.getProcessEngines()).containsKey(operaton.getName());
            assertThat(ProcessEngines.getProcessEngines().get(operaton.getName()))
                    .isSameAs(engine);

            engine.getRepositoryService()
                    .createDeployment()
                    .addModelInstance(
                            "pluginless.bpmn",
                            Bpmn.createExecutableProcess("pluginless")
                                    .startEvent()
                                    .userTask("approve")
                                    .camundaAssignee("ada")
                                    .endEvent()
                                    .done())
                    .deploy();
            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("pluginless");
            List<Task> tasks = engine.getTaskService()
                    .createTaskQuery()
                    .taskAssignee("ada")
                    .list();
            assertThat(tasks).extracting(Task::getProcessInstanceId).containsExactly(instance.getId());
            engine.getTaskService().complete(tasks.get(0).getId());
            assertThat(operaton.getHistoryService()
                            .createHistoricProcessInstanceQuery()
                            .processInstanceId(instance.getId())
                            .singleResult()
                            .getEndTime())
                    .isNotNull();
        } finally {
            operaton.close();
        }
        assertThat(ProcessEngines.getProcessEngine(operaton.getName())).isNull();
    }
}
