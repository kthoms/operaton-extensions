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
import org.operaton.bpm.model.bpmn.instance.CallActivity;
import org.operaton.bpm.model.bpmn.instance.Event;
import org.operaton.bpm.model.bpmn.instance.FlowNode;
import org.operaton.bpm.model.bpmn.instance.Gateway;
import org.operaton.bpm.model.bpmn.instance.SubProcess;
import org.operaton.bpm.model.bpmn.instance.Task;

/**
 * Tasks, call activities, sub processes, events and diverging gateways have a name, so that Cockpit, history and
 * incidents show something readable. A converging gateway (at most one outgoing flow) is a join and needs none.
 */
public final class ElementNameRule implements LintRule {

    public static final String ID = "element-name";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "Tasks, call activities, sub processes, events and diverging gateways have a name.";
    }

    @Override
    public Severity defaultSeverity() {
        return Severity.WARNING;
    }

    @Override
    public void check(BpmnModelInstance model, LintContext context) {
        for (FlowNode node : model.getModelElementsByType(FlowNode.class)) {
            if (isSet(node.getName()) || !needsName(node)) {
                continue;
            }
            context.report(node, kind(node) + " has no name.");
        }
    }

    private static boolean needsName(FlowNode node) {
        if (node instanceof Gateway) {
            return node.getOutgoing().size() > 1;
        }
        return node instanceof Task
                || node instanceof Event
                || node instanceof CallActivity
                || node instanceof SubProcess;
    }

    private static String kind(FlowNode node) {
        return node.getElementType().getTypeName();
    }
}
