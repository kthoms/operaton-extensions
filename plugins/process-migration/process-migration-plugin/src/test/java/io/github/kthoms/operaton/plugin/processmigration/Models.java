/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processmigration;

import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** Two versions of the "order" process and a helper to deploy them. */
final class Models {

    static final String KEY = "order";

    private Models() {}

    /** Version 1: start, user task "approve", end. */
    static BpmnModelInstance orderV1(String versionTag) {
        return Bpmn.createExecutableProcess(KEY)
                .operatonHistoryTimeToLive(1)
                .operatonVersionTag(versionTag)
                .startEvent()
                .userTask("approve")
                .endEvent()
                .done();
    }

    /** Version 2: start, user task "approve", new user task "ship", end. */
    static BpmnModelInstance orderV2(String versionTag) {
        return Bpmn.createExecutableProcess(KEY)
                .operatonHistoryTimeToLive(1)
                .operatonVersionTag(versionTag)
                .startEvent()
                .userTask("approve")
                .userTask("ship")
                .endEvent()
                .done();
    }

    /** Version 1 with a task that version 2 does not have: instances waiting there cannot be migrated. */
    static BpmnModelInstance orderV1WithLegacyBranch() {
        return Bpmn.createExecutableProcess(KEY)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .exclusiveGateway("split")
                .condition("modern", "${legacy == false}")
                .userTask("approve")
                .endEvent("end-modern")
                .moveToLastGateway()
                .condition("legacy", "${legacy == true}")
                .userTask("legacy-review")
                .endEvent("end-legacy")
                .done();
    }

    static Deployment deploy(ProcessEngineExtension extension, String name, BpmnModelInstance model) {
        ProcessEngine engine = extension.getProcessEngine();
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .name(name)
                .source("test")
                .addModelInstance(name + ".bpmn", model)
                .deploy();
        extension.manageDeployment(deployment);
        return deployment;
    }
}
