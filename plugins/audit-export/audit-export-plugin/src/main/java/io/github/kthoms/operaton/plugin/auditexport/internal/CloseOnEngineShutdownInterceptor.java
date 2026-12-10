/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.internal;

import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;

/**
 * Runs an action just before the engine's own shutdown command (the package-private
 * {@code SchemaOperationProcessEngineClose}, matched by class name), so a plain (non-Spring) engine stops the plugin's
 * exporter thread while the database is still open. Stateless apart from the action; thread-safe if the action is.
 */
public final class CloseOnEngineShutdownInterceptor extends CommandInterceptor {

    private final Runnable onClose;

    public CloseOnEngineShutdownInterceptor(Runnable onClose) {
        this.onClose = onClose;
    }

    @Override
    public <T> T execute(Command<T> command) {
        if (command.getClass().getSimpleName().equals("SchemaOperationProcessEngineClose")) {
            onClose.run();
        }
        return next.execute(command);
    }
}
