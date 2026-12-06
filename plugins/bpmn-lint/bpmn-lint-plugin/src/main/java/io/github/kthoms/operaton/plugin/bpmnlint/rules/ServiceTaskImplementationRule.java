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
import org.operaton.bpm.model.bpmn.instance.ServiceTask;
import org.operaton.bpm.model.bpmn.instance.operaton.OperatonConnector;

/** A service task must say what it runs: class, expression, delegate expression, external topic or connector. */
public final class ServiceTaskImplementationRule implements LintRule {

    public static final String ID = "service-task-implementation";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "A service task has an implementation: operaton:class, expression, delegateExpression, an external"
                + " topic or a connector.";
    }

    @Override
    public Severity defaultSeverity() {
        return Severity.ERROR;
    }

    @Override
    public void check(BpmnModelInstance model, LintContext context) {
        for (ServiceTask task : model.getModelElementsByType(ServiceTask.class)) {
            if (isSet(task.getOperatonType())
                    && "external".equals(task.getOperatonType().trim())) {
                if (!isSet(task.getOperatonTopic())) {
                    context.report(
                            task, "Service task is external (operaton:type=\"external\") but has no operaton:topic.");
                }
            } else if (!hasImplementation(task)) {
                context.report(
                        task,
                        "Service task has no implementation: set operaton:class, operaton:expression,"
                                + " operaton:delegateExpression, operaton:type=\"external\" with operaton:topic, or a"
                                + " connector.");
            }
        }
    }

    /** Whether a non-external service task runs something; shared with the async rule. */
    static boolean hasImplementation(ServiceTask task) {
        return isSet(task.getOperatonClass())
                || isSet(task.getOperatonExpression())
                || isSet(task.getOperatonDelegateExpression())
                || isSet(task.getOperatonType())
                || hasConnector(task);
    }

    static boolean hasConnector(org.operaton.bpm.model.bpmn.instance.BaseElement task) {
        return task.getExtensionElements() != null
                && !task.getExtensionElements()
                        .getChildElementsByType(OperatonConnector.class)
                        .isEmpty();
    }
}
