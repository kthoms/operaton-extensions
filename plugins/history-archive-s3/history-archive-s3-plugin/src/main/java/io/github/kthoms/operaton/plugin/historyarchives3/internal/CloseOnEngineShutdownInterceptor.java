/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;

/**
 * Runs an action after the engine's own shutdown command (the package-private {@code SchemaOperationProcessEngineClose}, matched by class name),
 * so a plain (non-Spring) engine releases the plugin's S3 client when it is closed. Stateless apart
 * from the action; thread-safe if the action is.
 */
public final class CloseOnEngineShutdownInterceptor extends CommandInterceptor {

    /**
     * The engine's (package-private) shutdown command; a test checks on every supported engine version
     * that it still exists, since a rename would leave the S3 client of a plain engine open.
     */
    public static final String ENGINE_CLOSE_COMMAND = "org.operaton.bpm.engine.impl.SchemaOperationProcessEngineClose";

    private final Runnable onClose;

    public CloseOnEngineShutdownInterceptor(Runnable onClose) {
        this.onClose = onClose;
    }

    @Override
    public <T> T execute(Command<T> command) {
        try {
            return next.execute(command);
        } finally {
            if (command.getClass().getName().equals(ENGINE_CLOSE_COMMAND)) {
                onClose.run();
            }
        }
    }
}
