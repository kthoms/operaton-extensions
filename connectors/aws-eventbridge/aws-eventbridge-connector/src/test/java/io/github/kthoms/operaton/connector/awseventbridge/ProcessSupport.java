/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** Deploys a process model given as text under a fresh id and starts it. */
public final class ProcessSupport {

    private ProcessSupport() {}

    /** A model id that is unique per call. */
    public static String id(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    public static void deploy(ProcessEngine engine, String id, String xml) {
        engine.getRepositoryService()
                .createDeployment()
                .addString(id + ".bpmn", xml)
                .deploy();
    }

    public static ProcessInstance start(ProcessEngine engine, String id, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(id, variables);
    }

    /** The value of a historic variable of the instance, {@code null} when it was never set. */
    public static Object variable(ProcessEngine engine, ProcessInstance instance, String name) {
        List<HistoricVariableInstance> found = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .list();
        return found.isEmpty() ? null : found.get(0).getValue();
    }
}
