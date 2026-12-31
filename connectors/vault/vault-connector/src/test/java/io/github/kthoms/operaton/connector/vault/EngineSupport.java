/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** Shared steps of the engine tests: deploy, run one connector call, read history. */
final class EngineSupport {

    private static final AtomicInteger CALLS = new AtomicInteger();

    private final ProcessEngineExtension engine;

    EngineSupport(ProcessEngineExtension engine) {
        this.engine = engine;
    }

    static Map<String, Object> inputs(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], pairs[i + 1]);
        }
        return map;
    }

    static Map<String, String> outputs(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    void deploy(Processes process) {
        engine.manageDeployment(engine.getRepositoryService()
                .createDeploymentQuery()
                .deploymentId(process.deploy(engine.getProcessEngine()))
                .singleResult());
    }

    Object historic(ProcessInstance instance, String name) {
        HistoricVariableInstance variable = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
        return variable == null ? null : variable.getValue();
    }

    List<String> endedActivities(ProcessInstance instance) {
        return engine
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }

    void assertEnded(ProcessInstance instance) {
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    /**
     * Runs one connector call in a new process and returns the named response parameters, read from
     * the history (each mapped to the variable {@code r_<name>}). A failure propagates.
     */
    Map<String, Object> call(VaultOperation operation, Map<String, Object> callInputs, String... results) {
        String id = "call-" + CALLS.incrementAndGet();
        Map<String, String> mapped = new LinkedHashMap<>();
        for (String result : results) {
            mapped.put("r_" + result, "${" + result + "}");
        }
        deploy(Processes.process(id).connector(operation.connectorId(), callInputs, mapped));
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey(id);
        Map<String, Object> values = new LinkedHashMap<>();
        for (String result : results) {
            values.put(result, historic(instance, "r_" + result));
        }
        return values;
    }
}
