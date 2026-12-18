/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;

/** Builds and deploys the test process: start, one external task on the connector's topic, two end events. */
final class Models {

    private Models() {}

    /** An input parameter with a text value. */
    static String text(String name, String value) {
        return "<operaton:inputParameter name=\"" + name + "\">" + escape(value) + "</operaton:inputParameter>";
    }

    /** An input parameter with a list of text values. */
    static String list(String name, String... values) {
        StringBuilder xml = new StringBuilder("<operaton:inputParameter name=\"" + name + "\"><operaton:list>");
        for (String value : values) {
            xml.append("<operaton:value>").append(escape(value)).append("</operaton:value>");
        }
        return xml.append("</operaton:list></operaton:inputParameter>").toString();
    }

    /** An input parameter with a map of text values. */
    static String map(String name, Map<String, String> values) {
        StringBuilder xml = new StringBuilder("<operaton:inputParameter name=\"" + name + "\"><operaton:map>");
        values.forEach((key, value) -> xml.append("<operaton:entry key=\"")
                .append(escape(key))
                .append("\">")
                .append(escape(value))
                .append("</operaton:entry>"));
        return xml.append("</operaton:map></operaton:inputParameter>").toString();
    }

    /**
     * Deploys {@code key}: {@code run} (external task, topic {@code kubernetes-job}) with the given input parameters;
     * normal completion ends at {@code done}; when {@code errorCode} is not null a boundary event that catches it ends
     * at {@code failed}.
     */
    static void deploy(ProcessEngine engine, String key, String errorCode, String... inputs) {
        deploy(engine, key, errorCode, "", inputs);
    }

    /** Like {@link #deploy}, with the step run {@code instances} times in parallel (a multi-instance service task). */
    static void deployMultiInstance(ProcessEngine engine, String key, int instances, String... inputs) {
        deploy(
                engine,
                key,
                null,
                "<bpmn:multiInstanceLoopCharacteristics isSequential=\"false\"><bpmn:loopCardinality>" + instances
                        + "</bpmn:loopCardinality></bpmn:multiInstanceLoopCharacteristics>",
                inputs);
    }

    /**
     * Like {@link #deploy}, with the step run once per element of the collection variable {@code collection}, the
     * element in {@code elementVariable} (a multi-instance service task over a collection).
     */
    static void deployMultiInstanceOver(
            ProcessEngine engine,
            String key,
            String collection,
            String elementVariable,
            boolean sequential,
            String... inputs) {
        deploy(
                engine,
                key,
                null,
                "<bpmn:multiInstanceLoopCharacteristics isSequential=\"" + sequential + "\" operaton:collection=\"${"
                        + collection + "}\" operaton:elementVariable=\"" + elementVariable
                        + "\"/>",
                inputs);
    }

    private static void deploy(ProcessEngine engine, String key, String errorCode, String loop, String... inputs) {
        String boundary = errorCode == null
                ? ""
                : "<bpmn:boundaryEvent id=\"jobFailed\" attachedToRef=\"run\"><bpmn:errorEventDefinition errorRef=\"batchFailed\"/>"
                        + "</bpmn:boundaryEvent><bpmn:sequenceFlow id=\"f3\" sourceRef=\"jobFailed\" targetRef=\"failed\"/>"
                        + "<bpmn:endEvent id=\"failed\"/>";
        String error = errorCode == null ? "" : "<bpmn:error id=\"batchFailed\" errorCode=\"" + errorCode + "\"/>";
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                  xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                                  targetNamespace="http://operaton.org/extensions/kubernetes-job/test">
                  %s
                  <bpmn:process id="%s" isExecutable="true" operaton:historyTimeToLive="P1D">
                    <bpmn:startEvent id="start"/>
                    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="run"/>
                    <bpmn:serviceTask id="run" name="Run Job" operaton:type="external" operaton:topic="kubernetes-job">
                      <bpmn:extensionElements><operaton:inputOutput>%s</operaton:inputOutput></bpmn:extensionElements>
                      %s
                    </bpmn:serviceTask>
                    <bpmn:sequenceFlow id="f2" sourceRef="run" targetRef="done"/>
                    <bpmn:endEvent id="done"/>
                    %s
                  </bpmn:process>
                </bpmn:definitions>
                """.formatted(error, key, String.join("", List.of(inputs)), loop, boundary);
        engine.getRepositoryService()
                .createDeployment()
                .name(key)
                .addString(key + ".bpmn", xml)
                .deploy();
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
