/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Small BPMN models for the engine tests: one service task, using the connector or the delegate, followed by a user
 * task so that the variables can be read from the waiting instance.
 */
public final class Models {

    private Models() {}

    /** A literal parameter value: the text, XML-escaped. */
    public static String literal(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** A map parameter value. */
    public static String map(String... keysAndValues) {
        StringBuilder xml = new StringBuilder("<operaton:map>");
        for (int i = 0; i < keysAndValues.length; i += 2) {
            xml.append("<operaton:entry key=\"")
                    .append(keysAndValues[i])
                    .append("\">")
                    .append(literal(keysAndValues[i + 1]))
                    .append("</operaton:entry>");
        }
        return xml.append("</operaton:map>").toString();
    }

    /** Input parameters by name, in order; the value is the XML inside the parameter element. */
    public static Map<String, String> inputs(String... namesAndValues) {
        Map<String, String> inputs = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            inputs.put(namesAndValues[i], namesAndValues[i + 1]);
        }
        return inputs;
    }

    /** A process {@code key} whose service task calls the {@code data-transform} connector. */
    public static String connector(String key, Map<String, String> inputs, Map<String, String> outputs) {
        return process(
                key,
                "",
                "<operaton:connector>" + inputOutput(inputs, outputs)
                        + "<operaton:connectorId>data-transform</operaton:connectorId></operaton:connector>");
    }

    /** As {@link #connector}, with the service task asynchronous before, so that a failure is a failed job. */
    public static String asyncConnector(String key, Map<String, String> inputs, Map<String, String> outputs) {
        return process(
                key,
                "operaton:asyncBefore=\"true\"",
                "<operaton:connector>" + inputOutput(inputs, outputs)
                        + "<operaton:connectorId>data-transform</operaton:connectorId></operaton:connector>");
    }

    /** A process {@code key} whose service task runs the {@code dataTransform} delegate. */
    public static String delegate(String key, Map<String, String> inputs, Map<String, String> outputs) {
        return process(key, "operaton:delegateExpression=\"${dataTransform}\"", inputOutput(inputs, outputs));
    }

    private static String inputOutput(Map<String, String> inputs, Map<String, String> outputs) {
        StringBuilder xml = new StringBuilder("<operaton:inputOutput>");
        inputs.forEach((name, value) -> xml.append("<operaton:inputParameter name=\"")
                .append(name)
                .append("\">")
                .append(value)
                .append("</operaton:inputParameter>"));
        outputs.forEach((name, expression) -> xml.append("<operaton:outputParameter name=\"")
                .append(name)
                .append("\">")
                .append(literal(expression))
                .append("</operaton:outputParameter>"));
        return xml.append("</operaton:inputOutput>").toString();
    }

    private static String process(String key, String taskAttributes, String extension) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:operaton="http://operaton.org/schema/1.0/bpmn" targetNamespace="http://operaton.org/extensions/test">
                  <process id="%s" isExecutable="true" operaton:historyTimeToLive="1">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="task"/>
                    <serviceTask id="task" name="Transform" %s>
                      <extensionElements>%s</extensionElements>
                    </serviceTask>
                    <sequenceFlow id="f2" sourceRef="task" targetRef="wait"/>
                    <userTask id="wait" name="Wait"/>
                    <sequenceFlow id="f3" sourceRef="wait" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(key, taskAttributes, extension);
    }
}
