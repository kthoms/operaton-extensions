/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.Models.flagged;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.model;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.report;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.ServiceTaskImplementationRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ServiceTaskImplementationRuleTest {

    private static final String ID = ServiceTaskImplementationRule.ID;

    @Test
    void flagsAServiceTaskWithoutImplementation() {
        LintReport report = report(ID, model("<bpmn:serviceTask id=\"t1\" name=\"Do it\"/>"));

        assertThat(report.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.ruleId()).isEqualTo(ID);
            assertThat(finding.severity()).isEqualTo(Severity.ERROR);
            assertThat(finding.resource()).isEqualTo("test.bpmn");
            assertThat(finding.elementId()).isEqualTo("t1");
            assertThat(finding.message()).contains("no implementation");
        });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "operaton:class=\"com.acme.Delegate\"",
                "operaton:expression=\"${bean.run(execution)}\"",
                "operaton:delegateExpression=\"${delegate}\"",
                "operaton:type=\"external\" operaton:topic=\"charge\"",
                "operaton:type=\"mail\""
            })
    void acceptsEveryKindOfImplementation(String attributes) {
        assertThat(flagged(ID, model("<bpmn:serviceTask id=\"t1\" name=\"Do it\" " + attributes + "/>")))
                .isEmpty();
    }

    @Test
    void acceptsAConnector() {
        String task = """
                <bpmn:serviceTask id="t1" name="Call API">
                  <bpmn:extensionElements>
                    <operaton:connector><operaton:connectorId>http-connector</operaton:connectorId></operaton:connector>
                  </bpmn:extensionElements>
                </bpmn:serviceTask>""";

        assertThat(flagged(ID, model(task))).isEmpty();
    }

    @Test
    void flagsAnExternalTaskWithoutTopic() {
        LintReport report = report(ID, model("<bpmn:serviceTask id=\"t1\" operaton:type=\"external\"/>"));

        assertThat(report.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.elementId()).isEqualTo("t1");
            assertThat(finding.message()).contains("no operaton:topic");
        });
    }

    @Test
    void flagsEveryServiceTaskOfTheModel() {
        assertThat(flagged(
                        ID,
                        model("<bpmn:serviceTask id=\"a\"/><bpmn:serviceTask id=\"b\" operaton:class=\"X\"/>"
                                + "<bpmn:serviceTask id=\"c\"/>")))
                .containsExactly("a", "c");
    }
}
