/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.internal;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The only place that touches the engine-internal {@link Context}: the connector, the operations and the delegates
 * go through these two accessors, so an engine change to them is one file to adapt. The engine tests exercise both on
 * every verified Operaton minor.
 */
public final class EngineAccess {

    private EngineAccess() {}

    /**
     * The execution of the BPMN activity the current command runs, for the variable parameters of a connector.
     *
     * @return the execution, or {@code null} outside an activity (a connector called directly, not from a process)
     */
    public static DelegateExecution currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    /**
     * The configuration of the engine that runs the current command, to check for a JSON serializer before a list
     * is stored.
     *
     * @return the configuration, or {@code null} outside an engine command
     */
    public static ProcessEngineConfigurationImpl processEngineConfiguration() {
        return Context.getProcessEngineConfiguration();
    }
}
