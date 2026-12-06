/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

/**
 * One problem found by a rule.
 *
 * @param ruleId id of the rule that reported it
 * @param severity {@link Severity#ERROR} or {@link Severity#WARNING}, never {@link Severity#OFF}
 * @param resource name of the resource (the deployment resource name, or the name given to the linter)
 * @param elementId id of the element, or of its nearest ancestor with an id; empty when none has one
 * @param message what is wrong and how to fix it
 */
public record Finding(String ruleId, Severity severity, String resource, String elementId, String message) {

    public Finding {
        if (ruleId == null || ruleId.isBlank()) {
            throw new IllegalArgumentException("ruleId must not be blank");
        }
        if (severity == null || severity == Severity.OFF) {
            throw new IllegalArgumentException("a finding has severity ERROR or WARNING, not " + severity);
        }
        if (resource == null || elementId == null || message == null) {
            throw new IllegalArgumentException("resource, elementId and message must not be null");
        }
    }

    /** {@code [ERROR] rule-id order.bpmn#Task_1: message}. */
    @Override
    public String toString() {
        return "[" + severity + "] " + ruleId + " " + resource + (elementId.isEmpty() ? "" : "#" + elementId) + ": "
                + message;
    }
}
