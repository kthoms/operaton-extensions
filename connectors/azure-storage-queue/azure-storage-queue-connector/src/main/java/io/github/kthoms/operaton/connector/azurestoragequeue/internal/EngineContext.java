/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.internal;

import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * The one place that asks the engine for its current command. Operaton 2.2 throws an {@link IllegalStateException}
 * when no command is active, older minors return {@code null}; both become the same {@link AzureStorageQueueException}
 * (with the engine's exception as cause). Not API.
 */
public final class EngineContext {

    private EngineContext() {}

    /**
     * The current command context.
     *
     * @param message the failure message when no command is active
     * @throws AzureStorageQueueException when there is no active command
     */
    public static CommandContext commandContext(String message) {
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            throw new AzureStorageQueueException(message, e);
        }
        if (commandContext == null) {
            throw new AzureStorageQueueException(message);
        }
        return commandContext;
    }

    /**
     * The configuration of the engine that runs the current command.
     *
     * @param message the failure message when no command is active
     * @throws AzureStorageQueueException when there is no active command
     */
    public static ProcessEngineConfigurationImpl configuration(String message) {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new AzureStorageQueueException(message, e);
        }
        if (configuration == null) {
            throw new AzureStorageQueueException(message);
        }
        return configuration;
    }
}
