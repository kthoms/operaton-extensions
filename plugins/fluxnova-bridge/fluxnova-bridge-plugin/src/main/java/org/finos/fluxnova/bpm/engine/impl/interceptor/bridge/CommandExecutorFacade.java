// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.interceptor.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.interceptor.Command;
import org.finos.fluxnova.bpm.engine.impl.interceptor.CommandContext;
import org.finos.fluxnova.bpm.engine.impl.interceptor.CommandExecutor;

/**
 * Runs Fluxnova 7 commands on an Operaton command executor ({@code Bridge.toForeign(operatonExecutor,
 * CommandExecutor.class)}): each command runs as an Operaton command and gets the Fluxnova 7 view of Operaton's
 * command context; an exception the command throws reaches Operaton's interceptors (transaction rollback) as its
 * Operaton counterpart and the caller as the Fluxnova 7 exception again.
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
