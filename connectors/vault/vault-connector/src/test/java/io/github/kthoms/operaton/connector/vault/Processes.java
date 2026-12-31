/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.repository.Deployment;

/**
 * Builds and deploys small BPMN processes for the engine tests: a chain of steps (a {@code vault-*}
 * connector task with inputs and output mappings, an expression task, a user task) between a start
 * and an end event, optionally with an error boundary event on the connector task.
 */
final class Processes {

    private final String id;
    private final List<String> steps = new ArrayList<>();
    private final List<String> extra = new ArrayList<>();
    private int counter;

    private Processes(String id) {
        this.id = id;
    }

    static Processes process(String id) {
        return new Processes(id);
    }

    /** A connector task; a {@link Map} input becomes {@code operaton:map}, a {@link List} {@code operaton:list}. */
    Processes connector(String connectorId, Map<String, Object> inputs, Map<String, String> outputs) {
        return connector(connectorId, inputs, outputs, false, null);
    }

    /**
     * A connector task.
     *
     * @param async whether the task is {@code asyncBefore} (a job, so a failure becomes a failed job)
     * @param errorCode when not {@code null}, an error boundary event catches this code and leads to
     *     the end event {@code caught}
     */
    Processes connector(
            String connectorId,
            Map<String, Object> inputs,
            Map<String, String> outputs,
            boolean async,
            String errorCode) {
        String task = "task" + ++counter;
        StringBuilder xml = new StringBuilder();
        xml.append("<bpmn:serviceTask id=\"")
                .append(task)
                .append('"')
                .append(async ? " operaton:asyncBefore=\"true\"" : "")
                .append("><bpmn:extensionElements><operaton:connector><operaton:inputOutput>");
        inputs.forEach((name, value) -> xml.append("<operaton:inputParameter name=\"")
                .append(escape(name))
                .append("\">")
                .append(value(value))
                .append("</operaton:inputParameter>"));
        outputs.forEach((name, value) -> xml.append("<operaton:outputParameter name=\"")
                .append(escape(name))
                .append("\">")
                .append(escape(value))
                .append("</operaton:outputParameter>"));
        xml.append("</operaton:inputOutput><operaton:connectorId>")
                .append(connectorId)
                .append("</operaton:connectorId></operaton:connector></bpmn:extensionElements></bpmn:serviceTask>");
        steps.add(task + "|" + xml);
        if (errorCode != null) {
            extra.add("<bpmn:error id=\"error-" + task + "\" errorCode=\"" + escape(errorCode) + "\"/>");
            steps.add("boundary|<bpmn:boundaryEvent id=\"catch-" + task + "\" attachedToRef=\"" + task
                    + "\"><bpmn:errorEventDefinition errorRef=\"error-" + task
                    + "\"/></bpmn:boundaryEvent><bpmn:endEvent id=\"caught\"/>"
                    + "<bpmn:sequenceFlow id=\"flow-catch-" + task + "\" sourceRef=\"catch-" + task
                    + "\" targetRef=\"caught\"/>");
        }
        return this;
    }

    /** A service task that evaluates {@code expression}. */
    Processes expression(String expression) {
        String task = "task" + ++counter;
        steps.add(task + "|<bpmn:serviceTask id=\"" + task + "\" operaton:expression=\"" + escape(expression) + "\"/>");
        return this;
    }

    /** A user task: a wait state that ends the transaction. */
    Processes userTask(String taskId) {
        steps.add(taskId + "|<bpmn:userTask id=\"" + taskId + "\"/>");
        return this;
    }

    String xml() {
        StringBuilder flow = new StringBuilder();
        String previous = "start";
        int flows = 0;
        StringBuilder elements = new StringBuilder("<bpmn:startEvent id=\"start\"/>");
        for (String step : steps) {
            String name = step.substring(0, step.indexOf('|'));
            String xml = step.substring(step.indexOf('|') + 1);
            elements.append(xml);
            if (name.equals("boundary")) {
                continue;
            }
            flow.append("<bpmn:sequenceFlow id=\"flow")
                    .append(++flows)
                    .append("\" sourceRef=\"")
                    .append(previous)
                    .append("\" targetRef=\"")
                    .append(name)
                    .append("\"/>");
            previous = name;
        }
        elements.append("<bpmn:endEvent id=\"end\"/>");
        flow.append("<bpmn:sequenceFlow id=\"flow")
                .append(++flows)
                .append("\" sourceRef=\"")
                .append(previous)
                .append("\" targetRef=\"end\"/>");
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
                + " xmlns:operaton=\"http://operaton.org/schema/1.0/bpmn\" id=\"definitions-" + id + "\""
                + " targetNamespace=\"http://operaton.org/extensions/vault/test\">"
                + String.join("", extra)
                + "<bpmn:process id=\"" + id + "\" isExecutable=\"true\" operaton:historyTimeToLive=\"P1D\">"
                + elements + flow + "</bpmn:process></bpmn:definitions>";
    }

    /** Deploys the process; the deployment is removed with the engine's managed deployments. */
    String deploy(ProcessEngine engine) {
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .name(id)
                .addString(id + ".bpmn", xml())
                .deploy();
        return deployment.getId();
    }

    private static String value(Object value) {
        if (value instanceof Map<?, ?> map) {
            StringBuilder xml = new StringBuilder("<operaton:map>");
            new LinkedHashMap<>(map)
                    .forEach((key, entry) -> xml.append("<operaton:entry key=\"")
                            .append(escape(key.toString()))
                            .append("\">")
                            .append(escape(entry.toString()))
                            .append("</operaton:entry>"));
            return xml.append("</operaton:map>").toString();
        }
        if (value instanceof List<?> list) {
            StringBuilder xml = new StringBuilder("<operaton:list>");
            for (Object entry : list) {
                xml.append("<operaton:value>").append(escape(entry.toString())).append("</operaton:value>");
            }
            return xml.append("</operaton:list>").toString();
        }
        return escape(value.toString());
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
