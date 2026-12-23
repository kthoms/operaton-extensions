// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.interceptor.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import java.util.Objects;
import org.cibseven.bpm.engine.impl.interceptor.Command;
import org.cibseven.bpm.engine.impl.interceptor.CommandContext;
import org.cibseven.bpm.engine.impl.interceptor.CommandExecutor;

/**
 * Runs CIB seven commands on an Operaton command executor ({@code Bridge.toForeign(operatonExecutor,
 * CommandExecutor.class)}): each command runs as an Operaton command and gets the CIB seven view of Operaton's
 * command context; an exception the command throws reaches Operaton's interceptors (transaction rollback) as its
 * Operaton counterpart and the caller as the CIB seven exception again.
 */
public final class CommandExecutorFacade
        implements CommandExecutor, Adapter<org.operaton.bpm.engine.impl.interceptor.CommandExecutor> {

    private final org.operaton.bpm.engine.impl.interceptor.CommandExecutor delegate;

    public CommandExecutorFacade(org.operaton.bpm.engine.impl.interceptor.CommandExecutor delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.interceptor.CommandExecutor unwrap() {
        return delegate;
    }

    @Override
    public <T> T execute(Command<T> command) {
        Objects.requireNonNull(command, "command");
        try {
            return delegate.execute(commandContext -> {
                try {
                    return command.execute(Bridge.toForeign(commandContext, CommandContext.class));
                } catch (RuntimeException foreignError) {
                    throw (RuntimeException) Exceptions.toOperaton(foreignError);
                }
            });
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Adapter<?> adapter && delegate.equals(adapter.unwrap());
    }

    @Override
    public int hashCode() {
        return delegate.hashCode();
    }

    @Override
    public String toString() {
        return "CommandExecutor[" + delegate + "]";
    }
}
