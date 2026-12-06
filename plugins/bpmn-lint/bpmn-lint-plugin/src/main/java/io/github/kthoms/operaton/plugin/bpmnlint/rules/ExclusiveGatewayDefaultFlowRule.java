/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.rules;

import io.github.kthoms.operaton.plugin.bpmnlint.LintContext;
import io.github.kthoms.operaton.plugin.bpmnlint.LintRule;
import io.github.kthoms.operaton.plugin.bpmnlint.Severity;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.bpmn.instance.ExclusiveGateway;

/** A diverging exclusive gateway has a default flow, so that an instance never gets stuck when no condition holds. */
public final class ExclusiveGatewayDefaultFlowRule implements LintRule {

    public static final String ID = "exclusive-gateway-default-flow";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "An exclusive gateway with several outgoing flows declares a default flow.";
    }

    @Override
    public Severity defaultSeverity() {
        return Severity.WARNING;
    }

    @Override
    public void check(BpmnModelInstance model, LintContext context) {
        for (ExclusiveGateway gateway : model.getModelElementsByType(ExclusiveGateway.class)) {
            if (gateway.getOutgoing().size() > 1 && gateway.getDefault() == null) {
                context.report(
                        gateway,
                        "Exclusive gateway has " + gateway.getOutgoing().size()
                                + " outgoing flows but no default flow; if no condition holds the instance fails"
                                + " with 'No outgoing sequence flow ... could be selected'.");
            }
        }
    }
}
