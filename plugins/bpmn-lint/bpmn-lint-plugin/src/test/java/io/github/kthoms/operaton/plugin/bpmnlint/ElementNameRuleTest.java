/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.Models.flagged;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.model;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.report;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.ElementNameRule;
import org.junit.jupiter.api.Test;

class ElementNameRuleTest {

    private static final String ID = ElementNameRule.ID;

    @Test
    void flagsUnnamedTasksEventsCallActivitiesAndSubProcesses() {
        String elements = """
                <bpmn:startEvent id="start"/>
                <bpmn:userTask id="user"/>
                <bpmn:scriptTask id="script"/>
                <bpmn:callActivity id="call" calledElement="x"/>
                <bpmn:subProcess id="sub"/>
                <bpmn:intermediateCatchEvent id="catch"/>
                <bpmn:endEvent id="end" name="   "/>
                """;

        assertThat(flagged(ID, model(elements)))
                .containsExactlyInAnyOrder("start", "user", "script", "call", "sub", "catch", "end");
    }

    @Test
    void acceptsNamedElements() {
        String elements = """
                <bpmn:startEvent id="start" name="Order received"/>
                <bpmn:serviceTask id="task" name="Charge card"/>
                <bpmn:endEvent id="end" name="Order done"/>
                """;

        assertThat(flagged(ID, model(elements))).isEmpty();
    }

    @Test
    void flagsADivergingGatewayButNotAJoin() {
        String elements = """
                <bpmn:exclusiveGateway id="split"><bpmn:outgoing>a</bpmn:outgoing><bpmn:outgoing>b</bpmn:outgoing></bpmn:exclusiveGateway>
                <bpmn:exclusiveGateway id="join"><bpmn:incoming>a</bpmn:incoming><bpmn:incoming>b</bpmn:incoming><bpmn:outgoing>c</bpmn:outgoing></bpmn:exclusiveGateway>
                <bpmn:sequenceFlow id="a" sourceRef="split" targetRef="join"/>
                <bpmn:sequenceFlow id="b" sourceRef="split" targetRef="join"/>
                <bpmn:sequenceFlow id="c" sourceRef="join" targetRef="join"/>
                """;

        LintReport report = report(ID, model(elements));

        assertThat(report.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.elementId()).isEqualTo("split");
            assertThat(finding.severity()).isEqualTo(Severity.WARNING);
            assertThat(finding.message()).contains("exclusiveGateway").contains("no name");
        });
    }
}
