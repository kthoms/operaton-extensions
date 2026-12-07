/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.rules;

import io.github.kthoms.operaton.plugin.bpmnlint.LintRule;
import java.util.List;

/** The rules that ship with the plugin. */
public final class BuiltInRules {

    private BuiltInRules() {}

    /** A fresh list of the built-in rules, in the order they run. */
    public static List<LintRule> all() {
        return List.of(
                new ServiceTaskImplementationRule(),
                new ElementNameRule(),
                new ExclusiveGatewayDefaultFlowRule(),
                new ExclusiveGatewayConditionsRule(),
                new AsyncBeforeExternalCallRule(),
                new TimerIso8601Rule(),
                new UserTaskAssignmentRule(),
                new CallActivityCalledElementRule(),
                new HistoryTimeToLiveRule());
    }
}
