/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.rules;

import static io.github.kthoms.operaton.plugin.bpmnlint.rules.Attributes.isExpression;
import static io.github.kthoms.operaton.plugin.bpmnlint.rules.Attributes.isSet;

import io.github.kthoms.operaton.plugin.bpmnlint.LintContext;
import io.github.kthoms.operaton.plugin.bpmnlint.LintRule;
import io.github.kthoms.operaton.plugin.bpmnlint.Severity;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.bpmn.instance.CallActivity;

/**
 * A call activity names a process that exists: in the same deployment or, in the engine plugin, already deployed
 * (latest version, same tenant or no tenant). A called element given as expression, and a call of a case
 * ({@code operaton:caseRef}), are skipped. A warning only, because the called process may be deployed later.
 */
public final class CallActivityCalledElementRule implements LintRule {

    public static final String ID = "call-activity-called-element";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "A call activity calls a process that is in the same deployment (or already deployed).";
    }

    @Override
    public Severity defaultSeverity() {
        return Severity.WARNING;
    }

    @Override
    public void check(BpmnModelInstance model, LintContext context) {
        for (CallActivity call : model.getModelElementsByType(CallActivity.class)) {
            String called = call.getCalledElement();
            if (!isSet(called)) {
                if (!isSet(Attributes.operaton(call, "caseRef"))) {
                    context.report(call, "Call activity has no calledElement.");
                }
            } else if (!isExpression(called) && !context.isProcessKnown(called.trim())) {
                context.report(
                        call,
                        "Call activity calls process '" + called.trim()
                                + "', which is neither in this deployment nor deployed yet.");
            }
        }
    }
}
