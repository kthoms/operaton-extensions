/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.internal;

import io.github.kthoms.operaton.connector.twilio.TwilioException;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** Reads a variable of the execution that runs a connector. Not API. */
final class Executions {

    private Executions() {}

    /**
     * The variable named {@code name} of the execution that runs the connector, or {@code null}. Operaton 2.0 and
     * 2.1 return {@code null} from {@code Context.getBpmnExecutionContext()} outside an activity, 2.2 may throw
     * {@link IllegalStateException}; both end in a {@link TwilioException}.
     */
    static TypedValue currentVariable(String name) {
        BpmnExecutionContext context;
        try {
            context = Context.getBpmnExecutionContext();
        } catch (IllegalStateException e) {
            throw new TwilioException("A 'codeVariable' needs a running process execution", e);
        }
        if (context == null || context.getExecution() == null) {
            throw new TwilioException("A 'codeVariable' needs a running process execution");
        }
        return context.getExecution().getVariableTyped(name);
    }
}
