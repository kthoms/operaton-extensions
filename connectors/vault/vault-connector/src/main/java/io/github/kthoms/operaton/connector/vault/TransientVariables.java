/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.context.ExecutionContext;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Writes a transient variable on the execution that runs the current connector call, through the
 * engine's internal {@link Context} (CODE-10; {@code VaultRegistry.current()} uses it too). A transient variable is never
 * written to the runtime or history tables; it lives until the transaction ends (the next wait state
 * or asynchronous continuation). The Connect SPI hands a connector no execution, and its response
 * parameters reach process variables only through output mappings, which store them, so the
 * connector sets the variable itself. Stateless.
 */
final class TransientVariables {

    private TransientVariables() {}

    /**
     * Sets {@code name} to the transient {@code value} with {@link DelegateExecution#setVariable}
     * semantics (the scope that already has the name, else the process instance).
     *
     * @throws VaultConnectorException outside a BPMN activity of a process engine command, or when a persisted
     *     variable of that name exists (the engine refuses to turn it transient)
     */
    static void set(String operation, String name, TypedValue value) {
        ExecutionContext context;
        try {
            context = Context.getExecutionContext();
        } catch (RuntimeException e) {
            throw new VaultConnectorException(
                    operation + ": the connector writes the transient variable '" + name
                            + "' and must run inside a BPMN activity of a process engine",
                    e);
        }
        if (!(context instanceof BpmnExecutionContext bpmn) || bpmn.getExecution() == null) {
            throw new VaultConnectorException(operation + ": the connector writes the transient variable '" + name
                    + "' and must run inside a BPMN activity of a process engine");
        }
        try {
            bpmn.getExecution().setVariable(name, value);
        } catch (RuntimeException e) {
            // the engine's message names the variable only; a value is never part of it
            throw new VaultConnectorException(
                    operation + ": cannot set the transient variable '" + name
                            + "' (a persisted variable of that name in the scope cannot become transient): "
                            + e.getMessage(),
                    e);
        }
    }
}
