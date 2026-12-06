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
import org.operaton.bpm.model.bpmn.instance.Process;

/**
 * An executable process ({@code isExecutable="true"}) sets {@code operaton:historyTimeToLive}. Without it history is kept forever, or the
 * deployment fails when the engine enforces a time to live. Warning by default because an engine can configure a
 * default ({@code historyTimeToLive} in the engine configuration); raise it to an error where that is not so.
 */
public final class HistoryTimeToLiveRule implements LintRule {

    public static final String ID = "history-time-to-live";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "An executable process sets operaton:historyTimeToLive.";
    }

    @Override
    public Severity defaultSeverity() {
        return Severity.WARNING;
    }

    @Override
    public void check(BpmnModelInstance model, LintContext context) {
        for (Process process : model.getModelElementsByType(Process.class)) {
            if (isExecutable(process) && !isSet(Attributes.operaton(process, "historyTimeToLive"))) {
                context.report(
                        process,
                        "Executable process has no operaton:historyTimeToLive; its history is kept forever or the"
                                + " deployment is refused by an engine that enforces a time to live.");
            }
        }
    }

    /**
     * As the engine does when a deployment is created ({@code BpmnParse#parseProcessDefinitions}, {@code isNew}): only
     * {@code isExecutable="true"} deploys a process; a process that omits the attribute is not deployed (the engine
     * logs "missing isExecutable attribute"), so there is nothing to check.
     */
    private static boolean isExecutable(Process process) {
        return Boolean.parseBoolean(process.getAttributeValue("isExecutable"));
    }
}
