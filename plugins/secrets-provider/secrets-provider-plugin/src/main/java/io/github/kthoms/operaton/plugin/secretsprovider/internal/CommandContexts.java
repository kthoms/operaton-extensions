/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * The one place that reads the engine's thread-bound contexts, because the accessors differ between the supported
 * minors: {@code Context.getCommandContext()} returns {@code null} outside a command in Operaton 2.0 and 2.1, and
 * throws an {@link IllegalStateException} (ENGINE-09025) in 2.2. {@code Context.getCoreExecutionContext()} returns
 * {@code null} when no execution context is active in all three ({@code Context.getBpmnExecutionContext()} would cast
 * a case execution context and fail).
 */
public final class CommandContexts {

    private CommandContexts() {}

    /**
     * The running command context.
     *
     * @return the context, or {@code null} when no command runs on this thread
     */
    public static CommandContext current() {
        return command();
    }

    /**
     * Whether a BPMN execution (a process instance of a deployed definition) is running on this thread: activity
     * behaviours, listeners, conditions, input and output mappings, delegates and decisions called from a business
     * rule task. Not active for queries (stored filter queries evaluate their expressions without any execution),
     * API calls such as {@code DecisionService.evaluateDecision...}, and case (CMMN) executions.
     *
     * @return {@code true} inside a BPMN execution
     */
    public static boolean bpmnExecutionActive() {
        return Context.getCoreExecutionContext() instanceof BpmnExecutionContext;
    }

    private static CommandContext command() {
        try {
            return Context.getCommandContext();
        } catch (IllegalStateException noActiveCommand) {
            // Operaton 2.2+: "requires active command context"; the absence is the expected answer here
            return null;
        }
    }
}
