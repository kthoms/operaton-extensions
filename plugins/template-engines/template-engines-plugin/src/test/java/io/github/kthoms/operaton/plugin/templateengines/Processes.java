/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.provider.Arguments;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.variable.Variables;

/** Builds and deploys the small processes of the tests, and the variables they start with. */
final class Processes {

    /** Where the script of a task comes from. */
    enum Source {
        INLINE,
        DEPLOYMENT,
        CLASSPATH
    }

    static final String PROCESS_KEY = "render";

    private Processes() {}

    /** Every template language with every source of the script: the arguments of the parameterized tests. */
    static Stream<Arguments> matrix() {
        return Stream.of(TemplateCase.values())
                .flatMap(template -> Stream.of(Source.values()).map(source -> Arguments.of(template, source)));
    }

    /** The variables of the order confirmation: {@code customer}, {@code orderId} and the list {@code items}. */
    static Map<String, Object> orderVariables() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("customer", "Alice");
        variables.put("orderId", 4711L);
        variables.put(
                "items",
                Variables.objectValue(new ArrayList<>(List.of("Keyboard", "Mouse")))
                        .serializationDataFormat(Variables.SerializationDataFormats.JAVA)
                        .create());
        return variables;
    }

    /**
     * The resource attribute of a script element ({@code operaton:resource} on a script task, {@code resource} on an
     * {@code operaton:script}) with a {@code deployment://} or {@code classpath://} location; none for an inline script.
     */
    private static String scriptAttributes(String attribute, TemplateCase template, Source source) {
        return switch (source) {
            case INLINE -> "";
            case DEPLOYMENT -> " " + attribute + "=\"deployment://" + template.resourcePath() + "\"";
            case CLASSPATH -> " " + attribute + "=\"classpath://" + template.resourcePath() + "\"";
        };
    }

    private static String scriptBody(TemplateCase template, Source source) {
        return source == Source.INLINE ? "<![CDATA[" + template.templateText() + "]]>" : "";
    }

    /** start, script task {@code renderTask} (result variable {@code body}), user task {@code wait}, end. */
    static String scriptTaskProcess(TemplateCase template, Source source) {
        return scriptTask(
                template.language,
                scriptAttributes("operaton:resource", template, source),
                scriptBody(template, source));
    }

    /** The same process with the template text {@code inline} in the given script format. */
    static String scriptTaskProcess(String format, String inline) {
        return scriptTask(format, "", "<![CDATA[" + inline + "]]>");
    }

    private static String scriptTask(String format, String resourceAttribute, String body) {
        return wrap("""
                <bpmn:scriptTask id="renderTask" name="Render" scriptFormat="%s" operaton:resultVariable="body"%s>
                  <bpmn:script>%s</bpmn:script>
                </bpmn:scriptTask>
                <bpmn:sequenceFlow id="f2" sourceRef="renderTask" targetRef="wait"/>
                <bpmn:userTask id="wait" name="Wait"/>
                """.formatted(format, resourceAttribute, body), "renderTask");
    }

    private static String wrap(String tasks, String firstTask) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                  xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                                  id="defs" targetNamespace="http://operaton.org/extensions/test">
                  <bpmn:process id="%s" isExecutable="true" operaton:historyTimeToLive="P1D">
                    <bpmn:startEvent id="start"/>
                    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="%s"/>
                    %s
                    <bpmn:sequenceFlow id="f3" sourceRef="wait" targetRef="end"/>
                    <bpmn:endEvent id="end"/>
                  </bpmn:process>
                </bpmn:definitions>
                """.formatted(PROCESS_KEY, firstTask, tasks);
    }

    /**
     * start, user task {@code review} with the input parameter {@code mailIn} (rendered when the task starts) and
     * the output parameter {@code mailOut} (rendered when it completes), user task {@code wait}, end.
     */
    static String inputOutputProcess(TemplateCase template, Source source) {
        String resource = scriptAttributes("resource", template, source);
        String body = scriptBody(template, source);
        String script = "<operaton:script scriptFormat=\"%s\"%s>%s</operaton:script>"
                .formatted(template.language, resource, body);
        return wrap("""
                <bpmn:userTask id="review" name="Review">
                  <bpmn:extensionElements>
                    <operaton:inputOutput>
                      <operaton:inputParameter name="mailIn">%s</operaton:inputParameter>
                      <operaton:outputParameter name="mailOut">%s</operaton:outputParameter>
                    </operaton:inputOutput>
                  </bpmn:extensionElements>
                </bpmn:userTask>
                <bpmn:sequenceFlow id="f2" sourceRef="review" targetRef="wait"/>
                <bpmn:userTask id="wait" name="Wait"/>
                """.formatted(script, script), "review");
    }

    /** The same process with the input and the output script inline, each in the given script format. */
    static String inputOutputProcess(String format, String inputScript, String outputScript) {
        return wrap("""
                <bpmn:userTask id="review" name="Review">
                  <bpmn:extensionElements>
                    <operaton:inputOutput>
                      <operaton:inputParameter name="mailIn"><operaton:script scriptFormat="%1$s"><![CDATA[%2$s]]></operaton:script></operaton:inputParameter>
                      <operaton:outputParameter name="mailOut"><operaton:script scriptFormat="%1$s"><![CDATA[%3$s]]></operaton:script></operaton:outputParameter>
                    </operaton:inputOutput>
                  </bpmn:extensionElements>
                </bpmn:userTask>
                <bpmn:sequenceFlow id="f2" sourceRef="review" targetRef="wait"/>
                <bpmn:userTask id="wait" name="Wait"/>
                """.formatted(format, inputScript, outputScript), "review");
    }

    /**
     * start, service task {@code send} with the connector {@code echo} whose input parameter {@code body} is the
     * script and whose response parameter {@code received} becomes the process variable {@code received}, user task
     * {@code wait}, end.
     */
    static String connectorProcess(TemplateCase template, Source source) {
        String script = "<operaton:script scriptFormat=\"%s\"%s>%s</operaton:script>"
                .formatted(
                        template.language,
                        scriptAttributes("resource", template, source),
                        scriptBody(template, source));
        return wrap("""
                <bpmn:serviceTask id="send" name="Send">
                  <bpmn:extensionElements>
                    <operaton:connector>
                      <operaton:connectorId>echo</operaton:connectorId>
                      <operaton:inputOutput>
                        <operaton:inputParameter name="body">%s</operaton:inputParameter>
                        <operaton:outputParameter name="received">${received}</operaton:outputParameter>
                      </operaton:inputOutput>
                    </operaton:connector>
                  </bpmn:extensionElements>
                </bpmn:serviceTask>
                <bpmn:sequenceFlow id="f2" sourceRef="send" targetRef="wait"/>
                <bpmn:userTask id="wait" name="Wait"/>
                """.formatted(script), "send");
    }

    /** Deploys the process under {@code process.bpmn} together with every template of {@link TemplateCase}. */
    static Deployment deploy(RepositoryService repositoryService, String bpmnXml) {
        var deployment = repositoryService.createDeployment().name("template-engines-test");
        deployment.addString("process.bpmn", bpmnXml);
        for (TemplateCase template : TemplateCase.values()) {
            deployment.addString(template.resourcePath(), template.templateText());
        }
        return deployment.deploy();
    }
}
