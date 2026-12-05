/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.scenariotesting;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** Base of the engine tests: an embedded engine (H2) and deployments that are removed after each test. */
abstract class ScenarioFixtures {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private final List<String> deployments = new ArrayList<>();

    ProcessEngine processEngine() {
        return engine.getProcessEngine();
    }

    void deploy(BpmnModelInstance... models) {
        for (BpmnModelInstance model : models) {
            deployments.add(processEngine()
                    .getRepositoryService()
                    .createDeployment()
                    .addModelInstance("model-" + deployments.size() + ".bpmn", model)
                    .deploy()
                    .getId());
        }
    }

    @AfterEach
    void removeDeployments() {
        for (String id : deployments) {
            processEngine().getRepositoryService().deleteDeployment(id, true);
        }
        deployments.clear();
    }

    /** True when the process instance is no longer running. */
    boolean isEnded(String processInstanceId) {
        return processEngine()
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .count()
                == 0;
    }
}
