/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.Models.flagged;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.model;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.report;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.AsyncBeforeExternalCallRule;
import org.junit.jupiter.api.Test;

class AsyncBeforeExternalCallRuleTest {

    private static final String ID = AsyncBeforeExternalCallRule.ID;

    private static String chain(String previousAttributes, String taskElement) {
        return "<bpmn:startEvent id=\"s\" name=\"S\" " + previousAttributes
                + "><bpmn:outgoing>f1</bpmn:outgoing></bpmn:startEvent>"
                + "<bpmn:sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"t\"/>" + taskElement;
    }

    @Test
    void flagsATaskThatCallsOutWithoutAsyncContinuation() {
        LintReport report = report(
                ID,
                model(
                        chain(
                                "",
                                "<bpmn:serviceTask id=\"t\" name=\"Call\" operaton:class=\"X\"><bpmn:incoming>f1</bpmn:incoming></bpmn:serviceTask>")));

        assertThat(report.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.elementId()).isEqualTo("t");
            assertThat(finding.severity()).isEqualTo(Severity.WARNING);
            assertThat(finding.message()).contains("operaton:asyncBefore");
        });
    }

    @Test
    void flagsExpressionDelegateExpressionConnectorAndSendTasks() {
        String elements = """
                <bpmn:serviceTask id="expr" operaton:expression="${a.b()}"/>
                <bpmn:serviceTask id="deleg" operaton:delegateExpression="${d}"/>
                <bpmn:serviceTask id="conn"><bpmn:extensionElements><operaton:connector><operaton:connectorId>c</operaton:connectorId></operaton:connector></bpmn:extensionElements></bpmn:serviceTask>
                <bpmn:sendTask id="send" operaton:class="X"/>
                <bpmn:sendTask id="mail" operaton:type="mail"/>
                <bpmn:sendTask id="sendConn"><bpmn:extensionElements><operaton:connector><operaton:connectorId>c</operaton:connectorId></operaton:connector></bpmn:extensionElements></bpmn:sendTask>
                """;

        assertThat(flagged(ID, model(elements)))
                .containsExactlyInAnyOrder("expr", "deleg", "conn", "send", "mail", "sendConn");
    }

    @Test
    void acceptsAsyncBeforeOnTheTask() {
        assertThat(flagged(
                        ID, model("<bpmn:serviceTask id=\"t\" operaton:class=\"X\" operaton:asyncBefore=\"true\"/>")))
                .isEmpty();
    }

    @Test
    void acceptsAsyncBeforeOnTheMultiInstanceBody() {
        String task = """
                <bpmn:serviceTask id="t" operaton:class="X">
                  <bpmn:multiInstanceLoopCharacteristics operaton:asyncBefore="true"/>
                </bpmn:serviceTask>""";

        assertThat(flagged(ID, model(task))).isEmpty();
    }

    @Test
    void acceptsAsyncAfterOnEveryElementBeforeTheTask() {
        String task =
                "<bpmn:serviceTask id=\"t\" operaton:class=\"X\"><bpmn:incoming>f1</bpmn:incoming></bpmn:serviceTask>";

        assertThat(flagged(ID, model(chain("operaton:asyncAfter=\"true\"", task))))
                .isEmpty();
    }

    @Test
    void doesNotCheckExternalTasksOrServiceTasksWithoutImplementation() {
        String elements = """
                <bpmn:serviceTask id="ext" operaton:type="external" operaton:topic="x"/>
                <bpmn:serviceTask id="none"/>
                """;

        assertThat(flagged(ID, model(elements))).isEmpty();
    }
}
