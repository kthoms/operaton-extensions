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

/** Deploys the test process models of {@code src/test/resources/bpmn} and starts them. */
public final class ProcessSupport {

    private ProcessSupport() {}

    /** A model id that is unique per call. */
    public static String id(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * Deploys the model {@code bpmn/<key>.bpmn} of the test resources, whose process id is its file name.
     *
     * @return the process definition key, to start it by
     */
    public static String deploy(ProcessEngine engine, String key) {
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/" + key + ".bpmn")
                .deploy();
        return key;
    }

    /**
     * Deploys the model {@code bpmn/<key>.bpmn} with the comment {@code <!--EXTRA_INPUT-->} replaced by one more input
     * parameter named {@code name} that reads the process variable of the same name.
     */
    public static String deployWithExtraInput(ProcessEngine engine, String key, String name) {
        String resource = "bpmn/" + key + ".bpmn";
        String xml;
        try (java.io.InputStream in = ProcessSupport.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("test resource " + resource + " is missing");
            }
            xml = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("cannot read " + resource, e);
        }
        engine.getRepositoryService()
                .createDeployment()
                .addString(
                        key + ".bpmn",
                        xml.replace(
                                "<!--EXTRA_INPUT-->",
                                "<operaton:inputParameter name=\"" + name + "\">${" + name
                                        + "}</operaton:inputParameter>"))
                .deploy();
        return key;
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
