/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/**
 * A lint rule. Implement it and register it as a Spring bean (starter), with
 * {@link BpmnLinter.Builder#rule(LintRule)}, {@link BpmnLintPlugin#addRule(LintRule)}, or as a Java service
 * ({@code META-INF/services/io.github.kthoms.operaton.plugin.bpmnlint.LintRule}, needs a public no-argument
 * constructor). Implementations must be stateless and thread-safe: deployments run concurrently.
 */
public interface LintRule {

    /** Unique, kebab-case id; used in reports and in the severity configuration. */
    String id();

    /** One sentence: what the rule demands. */
    String description();

    /** Severity used unless the configuration overrides it. */
    Severity defaultSeverity();

    /**
     * Checks one model and reports every violation through {@link LintContext#report}. Throw to signal a defect of
     * the rule itself; the linter does not swallow it.
     */
    void check(BpmnModelInstance model, LintContext context);
}
