/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A model that declares an SLA the plugin cannot honour fails the deployment with a message naming the element: an SLA
 * is never dropped silently.
 */
class DeploymentValidationTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .configurator(cfg -> cfg.getProcessEnginePlugins().add(new SlaDeadlinesPlugin()))
            .closeEngineAfterAllTests()
            .build();

    @AfterEach
    void tearDown() {
        EngineFixtures.cleanUp(engine.getProcessEngine());
    }

    private static String properties(String... namesAndValues) {
        StringBuilder xml = new StringBuilder("<extensionElements><operaton:properties>");
        for (int i = 0; i < namesAndValues.length; i += 2) {
            xml.append("<operaton:property name=\"")
                    .append(namesAndValues[i])
                    .append("\" value=\"")
                    .append(namesAndValues[i + 1])
                    .append("\"/>");
        }
        return xml.append("</operaton:properties></extensionElements>").toString();
    }

    private static final String ONE_HOUR = properties("sla.duration", "PT1H");

    private static String model(String processExtensions, String body) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                             targetNamespace="http://sla-deadlines.test">
                  <process id="p" isExecutable="true" operaton:historyTimeToLive="1">
                    %s
                    %s
                  </process>
                </definitions>
                """.formatted(processExtensions, body);
    }

    private static String taskModel(String taskExtensions) {
        return model("", """
                <startEvent id="s"/>
                <sequenceFlow id="f1" sourceRef="s" targetRef="n"/>
                <userTask id="n">%s</userTask>
                <sequenceFlow id="f2" sourceRef="n" targetRef="e"/>
                <endEvent id="e"/>
                """.formatted(taskExtensions));
    }

    private static String nodeModel(String node) {
        return model("", """
                <startEvent id="s"/>
                <sequenceFlow id="f1" sourceRef="s" targetRef="n"/>
                %s
                <sequenceFlow id="f2" sourceRef="n" targetRef="e"/>
                <endEvent id="e"/>
                """.formatted(node));
    }

    private void deploy(String xml) {
        engine.getProcessEngine()
                .getRepositoryService()
                .createDeployment()
                .addString("p.bpmn20.xml", xml)
                .deploy();
    }

    static Stream<Arguments> invalidDeclarations() {
        return Stream.of(
                Arguments.of(
                        "unknown property on a task",
                        taskModel(properties("sla.durtion", "PT1H")),
                        "userTask 'n' of process 'p': unknown property 'sla.durtion', supported are sla.duration and sla.name"),
                Arguments.of(
                        "unknown property on the process",
                        model(
                                properties("sla.duration", "PT1H", "sla.severity", "high"),
                                "<startEvent id=\"s\"/><sequenceFlow id=\"f\" sourceRef=\"s\" targetRef=\"e\"/><endEvent id=\"e\"/>"),
                        "process 'p': unknown property 'sla.severity'"),
                Arguments.of(
                        "name without duration",
                        taskModel(properties("sla.name", "first-response")),
                        "'sla.name' is set but 'sla.duration' is missing"),
                Arguments.of(
                        "text instead of a duration",
                        taskModel(properties("sla.duration", "4h")),
                        "'4h' is not an ISO 8601 duration with whole numbers"),
                Arguments.of(
                        "time designator without a time",
                        taskModel(properties("sla.duration", "P1DT")),
                        "'P1DT' is not an ISO 8601 duration"),
                Arguments.of(
                        "period designator alone",
                        taskModel(properties("sla.duration", "PT")),
                        "'PT' is not an ISO 8601 duration"),
                Arguments.of(
                        "fractional hours",
                        taskModel(properties("sla.duration", "PT1.5H")),
                        "'PT1.5H' is not an ISO 8601 duration"),
                Arguments.of(
                        "repeating interval",
                        taskModel(properties("sla.duration", "R3/PT1H")),
                        "'R3/PT1H' is not an ISO 8601 duration"),
                Arguments.of(
                        "negative duration",
                        taskModel(properties("sla.duration", "-PT1H")),
                        "'-PT1H' is not an ISO 8601 duration"),
                Arguments.of(
                        "empty duration",
                        taskModel(properties("sla.duration", "")),
                        "property 'sla.duration' has no value"),
                Arguments.of(
                        "name with a blank",
                        taskModel(properties("sla.duration", "PT1H", "sla.name", "first response")),
                        "'sla.name' must match [A-Za-z0-9][A-Za-z0-9._-]{0,99}"),
                Arguments.of(
                        "name too long",
                        taskModel(properties("sla.duration", "PT1H", "sla.name", "n".repeat(101))),
                        "'sla.name' must match"),
                Arguments.of(
                        "duration declared twice",
                        taskModel(properties("sla.duration", "PT1H", "sla.duration", "PT2H")),
                        "property 'sla.duration' is declared twice"),
                Arguments.of(
                        "calendar the engine does not know",
                        taskModel(properties("sla.duration", "@nowhere:PT1H")),
                        "cannot resolve duration '@nowhere:PT1H'"),
                Arguments.of(
                        "text on the process",
                        model(
                                properties("sla.duration", "tomorrow"),
                                "<startEvent id=\"s\"/><sequenceFlow id=\"f\" sourceRef=\"s\" targetRef=\"e\"/><endEvent id=\"e\"/>"),
                        "'tomorrow' is not an ISO 8601 duration"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidDeclarations")
    void aNotSupportedDeclarationFailsTheDeployment(String label, String xml, String expectedMessage) {
        assertThatThrownBy(() -> deploy(xml)).hasStackTraceContaining(expectedMessage);

        assertThat(engine.getProcessEngine()
                        .getRepositoryService()
                        .createProcessDefinitionQuery()
                        .count())
                .as("nothing was deployed")
                .isZero();
    }

    static Stream<Arguments> flowNodesThatCannotCarryAnSla() {
        String t = "<timerEventDefinition><timeDuration>PT1H</timeDuration></timerEventDefinition>";
        return Stream.of(
                Arguments.of(
                        "serviceTask",
                        nodeModel("<serviceTask id=\"n\" operaton:expression=\"${true}\">" + ONE_HOUR
                                + "</serviceTask>")),
                Arguments.of(
                        "scriptTask",
                        nodeModel("<scriptTask id=\"n\" scriptFormat=\"groovy\">" + ONE_HOUR
                                + "<script>1</script></scriptTask>")),
                Arguments.of(
                        "businessRuleTask",
                        nodeModel("<businessRuleTask id=\"n\" operaton:expression=\"${true}\">" + ONE_HOUR
                                + "</businessRuleTask>")),
                Arguments.of(
                        "sendTask",
                        nodeModel("<sendTask id=\"n\" operaton:expression=\"${true}\">" + ONE_HOUR + "</sendTask>")),
                Arguments.of("manualTask", nodeModel("<manualTask id=\"n\">" + ONE_HOUR + "</manualTask>")),
                Arguments.of("task", nodeModel("<task id=\"n\">" + ONE_HOUR + "</task>")),
                Arguments.of("receiveTask", nodeModel("<receiveTask id=\"n\">" + ONE_HOUR + "</receiveTask>")),
                Arguments.of(
                        "exclusiveGateway",
                        nodeModel("<exclusiveGateway id=\"n\">" + ONE_HOUR + "</exclusiveGateway>")),
                Arguments.of(
                        "parallelGateway", nodeModel("<parallelGateway id=\"n\">" + ONE_HOUR + "</parallelGateway>")),
                Arguments.of(
                        "inclusiveGateway",
                        nodeModel("<inclusiveGateway id=\"n\">" + ONE_HOUR + "</inclusiveGateway>")),
                Arguments.of(
                        "subProcess",
                        nodeModel(
                                "<subProcess id=\"n\">" + ONE_HOUR
                                        + "<startEvent id=\"ss\"/><sequenceFlow id=\"sf\" sourceRef=\"ss\" targetRef=\"se\"/><endEvent id=\"se\"/></subProcess>")),
                Arguments.of(
                        "callActivity",
                        nodeModel("<callActivity id=\"n\" calledElement=\"other\">" + ONE_HOUR + "</callActivity>")),
                Arguments.of(
                        "intermediateThrowEvent",
                        nodeModel("<intermediateThrowEvent id=\"n\">" + ONE_HOUR + "</intermediateThrowEvent>")),
                Arguments.of(
                        "intermediateCatchEvent",
                        nodeModel("<intermediateCatchEvent id=\"n\">" + ONE_HOUR + t + "</intermediateCatchEvent>")),
                Arguments.of(
                        "startEvent",
                        model(
                                "",
                                "<startEvent id=\"n\">" + ONE_HOUR
                                        + "</startEvent><sequenceFlow id=\"f\" sourceRef=\"n\" targetRef=\"e\"/><endEvent id=\"e\"/>")),
                Arguments.of(
                        "endEvent",
                        model(
                                "",
                                "<startEvent id=\"s\"/><sequenceFlow id=\"f\" sourceRef=\"s\" targetRef=\"n\"/><endEvent id=\"n\">"
                                        + ONE_HOUR + "</endEvent>")),
                Arguments.of(
                        "boundaryEvent",
                        model(
                                "",
                                "<startEvent id=\"s\"/><sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"u\"/><userTask id=\"u\"/>"
                                        + "<boundaryEvent id=\"n\" attachedToRef=\"u\">" + ONE_HOUR + t
                                        + "</boundaryEvent>"
                                        + "<sequenceFlow id=\"f2\" sourceRef=\"u\" targetRef=\"e\"/><endEvent id=\"e\"/>")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("flowNodesThatCannotCarryAnSla")
    void anSlaOnAFlowNodeOtherThanAUserTaskFailsTheDeployment(String kind, String xml) {
        assertThatThrownBy(() -> deploy(xml))
                .hasStackTraceContaining(
                        "'n' of process 'p': 'sla.*' properties are supported on the process and on user tasks only");
    }

    @Test
    void aTaskWithoutSlaPropertiesAndOtherOperatonPropertiesIsLeftAlone() {
        deploy(taskModel(properties("team", "support", "slack", "channel")));

        assertThat(engine.getProcessEngine()
                        .getRepositoryService()
                        .createProcessDefinitionQuery()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void validDeclarationsOnTheProcessAndOnAUserTaskDeploy() {
        deploy(model(properties("sla.duration", "P1DT12H", "sla.name", "resolution_2"), """
                <startEvent id="s"/>
                <sequenceFlow id="f1" sourceRef="s" targetRef="n"/>
                <userTask id="n">%s</userTask>
                <sequenceFlow id="f2" sourceRef="n" targetRef="e"/>
                <endEvent id="e"/>
                """.formatted(
                        properties("sla.duration", "${slaDuration}"))));

        assertThat(engine.getProcessEngine()
                        .getRepositoryService()
                        .createProcessDefinitionQuery()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aTaskListenerWithTheIdOfTheSlaListenerFailsTheDeployment() {
        String xml = taskModel(
                properties("sla.duration", "PT1H")
                        .replace(
                                "</extensionElements>",
                                "<operaton:taskListener event=\"timeout\" id=\"sla-n\" expression=\"${true}\"><timerEventDefinition><timeDuration>PT2H</timeDuration></timerEventDefinition></operaton:taskListener></extensionElements>"));

        assertThatThrownBy(() -> deploy(xml))
                .hasStackTraceContaining("already has a task listener with the id 'sla-n'");
    }
}
