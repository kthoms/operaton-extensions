/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.rules;

import static io.github.kthoms.operaton.plugin.bpmnlint.rules.Attributes.isSet;

import io.github.kthoms.operaton.plugin.bpmnlint.LintContext;
import io.github.kthoms.operaton.plugin.bpmnlint.LintRule;
import io.github.kthoms.operaton.plugin.bpmnlint.Severity;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.bpmn.instance.ConditionExpression;
import org.operaton.bpm.model.bpmn.instance.ExclusiveGateway;
import org.operaton.bpm.model.bpmn.instance.SequenceFlow;

/**
 * Every outgoing flow of a diverging exclusive gateway except the default flow has a condition. The engine refuses
 * such a model as well ("outgoing sequence flow ... without condition which is not the default flow"), but as one
 * parse error for the whole deployment; the lint reports every flow, together with the other findings, before that.
 */
public final class ExclusiveGatewayConditionsRule implements LintRule {

    public static final String ID = "exclusive-gateway-conditions";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "Every outgoing flow of an exclusive gateway with several outgoing flows, except its default flow, has"
                + " a condition.";
    }

    @Override
    public Severity defaultSeverity() {
        return Severity.ERROR;
    }

    @Override
    public void check(BpmnModelInstance model, LintContext context) {
        for (ExclusiveGateway gateway : model.getModelElementsByType(ExclusiveGateway.class)) {
            if (gateway.getOutgoing().size() < 2) {
                continue;
            }
            for (SequenceFlow flow : gateway.getOutgoing()) {
                if (flow.equals(gateway.getDefault())) {
                    continue;
                }
                if (!hasCondition(flow)) {
                    context.report(
                            flow,
                            "Outgoing flow of exclusive gateway '" + gateway.getId()
                                    + "' has no condition and is not the default flow.");
                }
            }
        }
    }

    private static boolean hasCondition(SequenceFlow flow) {
        ConditionExpression condition = flow.getConditionExpression();
        return condition != null
                && (isSet(condition.getTextContent()) || isSet(Attributes.operaton(condition, "resource")));
    }
}
