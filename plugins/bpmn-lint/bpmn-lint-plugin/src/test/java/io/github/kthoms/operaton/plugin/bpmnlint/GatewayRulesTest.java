/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.Models.flagged;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.model;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.ExclusiveGatewayConditionsRule;
import io.github.kthoms.operaton.plugin.bpmnlint.rules.ExclusiveGatewayDefaultFlowRule;
import org.junit.jupiter.api.Test;

/** The two exclusive gateway rules, on the same models. */
class GatewayRulesTest {

    private static final String DEFAULT_FLOW = ExclusiveGatewayDefaultFlowRule.ID;
    private static final String CONDITIONS = ExclusiveGatewayConditionsRule.ID;

    private static String gateway(String attributes, String flows) {
        return "<bpmn:exclusiveGateway id=\"gw\" name=\"Approved?\" " + attributes + ">"
                + "<bpmn:outgoing>yes</bpmn:outgoing><bpmn:outgoing>no</bpmn:outgoing></bpmn:exclusiveGateway>"
                + "<bpmn:endEvent id=\"end\" name=\"End\"/>" + flows;
    }

    private static String flow(String id, String condition) {
        return "<bpmn:sequenceFlow id=\"" + id + "\" sourceRef=\"gw\" targetRef=\"end\">" + condition
                + "</bpmn:sequenceFlow>";
    }

    private static final String COND = "<bpmn:conditionExpression>${approved}</bpmn:conditionExpression>";

    @Test
    void defaultFlowRuleFlagsAGatewayWithoutDefault() {
        assertThat(flagged(DEFAULT_FLOW, model(gateway("", flow("yes", COND) + flow("no", COND)))))
                .containsExactly("gw");
    }

    @Test
    void defaultFlowRuleAcceptsADeclaredDefault() {
        assertThat(flagged(DEFAULT_FLOW, model(gateway("default=\"no\"", flow("yes", COND) + flow("no", "")))))
                .isEmpty();
    }

    @Test
    void defaultFlowRuleIgnoresGatewaysWithOneOutgoingFlowAndOtherGatewayTypes() {
        String single =
                "<bpmn:exclusiveGateway id=\"j\" name=\"Join\"><bpmn:outgoing>o</bpmn:outgoing></bpmn:exclusiveGateway>"
                        + "<bpmn:parallelGateway id=\"par\" name=\"Fork\"><bpmn:outgoing>a</bpmn:outgoing><bpmn:outgoing>b</bpmn:outgoing></bpmn:parallelGateway>"
                        + "<bpmn:sequenceFlow id=\"o\" sourceRef=\"j\" targetRef=\"par\"/>"
                        + "<bpmn:sequenceFlow id=\"a\" sourceRef=\"par\" targetRef=\"j\"/>"
                        + "<bpmn:sequenceFlow id=\"b\" sourceRef=\"par\" targetRef=\"j\"/>";

        assertThat(flagged(DEFAULT_FLOW, model(single))).isEmpty();
    }

    @Test
    void conditionsRuleFlagsAFlowWithoutConditionThatIsNotTheDefault() {
        assertThat(flagged(CONDITIONS, model(gateway("", flow("yes", COND) + flow("no", "")))))
                .containsExactly("no");
        assertThat(flagged(CONDITIONS, model(gateway("", flow("yes", "") + flow("no", "")))))
                .containsExactly("yes", "no");
    }

    @Test
    void conditionsRuleAcceptsTheDefaultFlowWithoutCondition() {
        assertThat(flagged(CONDITIONS, model(gateway("default=\"no\"", flow("yes", COND) + flow("no", "")))))
                .isEmpty();
    }

    @Test
    void conditionsRuleTreatsAnEmptyConditionAsMissingAndAScriptResourceAsPresent() {
        String empty = "<bpmn:conditionExpression/>";
        String resource = "<bpmn:conditionExpression operaton:resource=\"classpath://check.groovy\"/>";

        assertThat(flagged(CONDITIONS, model(gateway("", flow("yes", empty) + flow("no", resource)))))
                .containsExactly("yes");
    }
}
