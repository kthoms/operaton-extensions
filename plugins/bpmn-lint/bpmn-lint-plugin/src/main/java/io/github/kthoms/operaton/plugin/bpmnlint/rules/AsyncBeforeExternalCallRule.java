/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.rules;

import static io.github.kthoms.operaton.plugin.bpmnlint.rules.Attributes.isSet;

import io.github.kthoms.operaton.plugin.bpmnlint.LintContext;
import io.github.kthoms.operaton.plugin.bpmnlint.LintRule;
import io.github.kthoms.operaton.plugin.bpmnlint.Severity;
import java.util.Collection;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.bpmn.instance.FlowNode;
import org.operaton.bpm.model.bpmn.instance.MultiInstanceLoopCharacteristics;
import org.operaton.bpm.model.bpmn.instance.SendTask;
import org.operaton.bpm.model.bpmn.instance.SequenceFlow;
import org.operaton.bpm.model.bpmn.instance.ServiceTask;

/**
 * Service and send tasks that call out from the engine's transaction (connector, class, expression, delegate
 * expression) have an asynchronous continuation before them: {@code operaton:asyncBefore} on the task (or on its
 * multi-instance body), or {@code operaton:asyncAfter} on every element that leads into it. Without it, a failing
 * call rolls back the work before it, and a slow one holds the caller's transaction and locks. External task
 * implementations are asynchronous by nature and are not checked.
 */
public final class AsyncBeforeExternalCallRule implements LintRule {

    public static final String ID = "async-before-external-call";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "A service or send task that calls out from the engine transaction has an async continuation before it.";
    }

    @Override
    public Severity defaultSeverity() {
        return Severity.WARNING;
    }

    @Override
    public void check(BpmnModelInstance model, LintContext context) {
        for (ServiceTask task : model.getModelElementsByType(ServiceTask.class)) {
            if (!"external".equals(task.getOperatonType()) && ServiceTaskImplementationRule.hasImplementation(task)) {
                checkTask(task, context);
            }
        }
        for (SendTask task : model.getModelElementsByType(SendTask.class)) {
            if (!"external".equals(task.getOperatonType())
                    && (isSet(task.getOperatonClass())
                            || isSet(task.getOperatonExpression())
                            || isSet(task.getOperatonDelegateExpression())
                            || isSet(task.getOperatonType())
                            || ServiceTaskImplementationRule.hasConnector(task))) {
                checkTask(task, context);
            }
        }
    }

    private static void checkTask(FlowNode task, LintContext context) {
        if (!hasAsyncBefore(task)) {
            context.report(
                    task,
                    "Task calls out inside the engine transaction without an async continuation before it: set"
                            + " operaton:asyncBefore=\"true\" on it (or operaton:asyncAfter on the element before it).");
        }
    }

    private static boolean hasAsyncBefore(FlowNode task) {
        if (task.isOperatonAsyncBefore()) {
            return true;
        }
        if (task instanceof org.operaton.bpm.model.bpmn.instance.Activity activity
                && activity.getLoopCharacteristics() instanceof MultiInstanceLoopCharacteristics multiInstance
                && multiInstance.isOperatonAsyncBefore()) {
            return true;
        }
        Collection<SequenceFlow> incoming = task.getIncoming();
        return !incoming.isEmpty()
                && incoming.stream()
                        .allMatch(flow ->
                                flow.getSource() != null && flow.getSource().isOperatonAsyncAfter());
    }
}
