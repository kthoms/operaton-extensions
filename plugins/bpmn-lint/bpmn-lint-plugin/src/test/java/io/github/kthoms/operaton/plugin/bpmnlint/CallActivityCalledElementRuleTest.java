/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.Models.model;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.only;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.parse;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.process;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.xml;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.CallActivityCalledElementRule;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

class CallActivityCalledElementRuleTest {

    private static final String ID = CallActivityCalledElementRule.ID;

    private static BpmnModelInstance caller(String callActivityAttributes) {
        return model("<bpmn:callActivity id=\"call\" name=\"Call\" " + callActivityAttributes + "/>");
    }

    private static List<String> flagged(BpmnModelInstance model) {
        return only(ID).lint("caller.bpmn", model).findings().stream()
                .map(Finding::elementId)
                .toList();
    }

    @Test
    void flagsAProcessThatIsNowhere() {
        LintReport report = only(ID).lint("caller.bpmn", caller("calledElement=\"billing\""));

        assertThat(report.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.elementId()).isEqualTo("call");
            assertThat(finding.severity()).isEqualTo(Severity.WARNING);
            assertThat(finding.message()).contains("'billing'");
        });
    }

    @Test
    void acceptsAProcessInTheSameDeployment() {
        Map<String, BpmnModelInstance> deployment = new LinkedHashMap<>();
        deployment.put("caller.bpmn", caller("calledElement=\"billing\""));
        deployment.put("billing.bpmn", parse(xml(process("billing", "isExecutable=\"true\"", ""))));

        assertThat(only(ID).lint(deployment).findings()).isEmpty();
    }

    @Test
    void acceptsAProcessKnownElsewhere() {
        assertThat(only(ID).lint(Map.of("caller.bpmn", caller("calledElement=\"billing\"")), "billing"::equals)
                        .findings())
                .isEmpty();
        assertThat(only(ID).lint(Map.of("caller.bpmn", caller("calledElement=\"billing\"")), "other"::equals)
                        .findings())
                .hasSize(1);
    }

    @Test
    void flagsAMissingCalledElementButSkipsExpressionsAndCaseCalls() {
        assertThat(flagged(caller(""))).containsExactly("call");
        assertThat(flagged(caller("calledElement=\"${process}\""))).isEmpty();
        assertThat(flagged(caller("operaton:caseRef=\"someCase\""))).isEmpty();
    }
}
