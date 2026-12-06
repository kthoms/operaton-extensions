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
import org.operaton.bpm.model.bpmn.instance.HumanPerformer;
import org.operaton.bpm.model.bpmn.instance.PotentialOwner;
import org.operaton.bpm.model.bpmn.instance.UserTask;

/**
 * A user task has an assignee, candidate users or candidate groups (attributes, or the BPMN human performer and
 * potential owner elements); otherwise nobody sees it in a task list. Assignment done only by a task listener is
 * not detected: turn the rule off for such models, or assign statically as well.
 */
public final class UserTaskAssignmentRule implements LintRule {

    public static final String ID = "user-task-assignment";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "A user task has an assignee, candidate users or candidate groups.";
    }

    @Override
    public Severity defaultSeverity() {
        return Severity.WARNING;
    }

    @Override
    public void check(BpmnModelInstance model, LintContext context) {
        for (UserTask task : model.getModelElementsByType(UserTask.class)) {
            boolean assigned = isSet(task.getOperatonAssignee())
                    || isSet(task.getOperatonCandidateUsers())
                    || isSet(task.getOperatonCandidateGroups())
                    || !task.getChildElementsByType(HumanPerformer.class).isEmpty()
                    || !task.getChildElementsByType(PotentialOwner.class).isEmpty();
            if (!assigned) {
                context.report(
                        task,
                        "User task has no assignee, candidate users or candidate groups; nobody will find it in a"
                                + " task list.");
            }
        }
    }
}
