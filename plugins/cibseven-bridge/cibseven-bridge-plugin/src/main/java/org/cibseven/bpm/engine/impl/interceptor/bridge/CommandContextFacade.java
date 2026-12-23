// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.interceptor.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.FacadeConstruction;
import java.util.Objects;
import org.cibseven.bpm.engine.impl.identity.ReadOnlyIdentityProvider;
import org.cibseven.bpm.engine.impl.interceptor.CommandContext;
import org.cibseven.bpm.engine.impl.persistence.entity.AuthorizationManager;

/**
 * The CIB seven command context over Operaton's ({@code Bridge.toForeign(operatonContext, CommandContext.class)}).
 * Backed members: the authenticated user id, the authorization manager (the bridge's facade over Operaton's) and the
 * read-only identity provider: an identity provider a CIB seven plugin installed is handed back as itself, Operaton's
 * own provider as its CIB seven facade. Every other member is inherited and throws {@code NotImplemented}.
 */
public final class CommandContextFacade extends CommandContext
        implements Adapter<org.operaton.bpm.engine.impl.interceptor.CommandContext> {

    private final org.operaton.bpm.engine.impl.interceptor.CommandContext delegate;

    public CommandContextFacade(org.operaton.bpm.engine.impl.interceptor.CommandContext delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.interceptor.CommandContext unwrap() {
        return delegate;
    }

    @Override
    public String getAuthenticatedUserId() {
        try {
            return delegate.getAuthenticatedUserId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public AuthorizationManager getAuthorizationManager() {
        try {
            return Bridge.toForeign(delegate.getAuthorizationManager(), AuthorizationManager.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public ReadOnlyIdentityProvider getReadOnlyIdentityProvider() {
        try {
            return Bridge.toForeign(delegate.getReadOnlyIdentityProvider(), ReadOnlyIdentityProvider.class);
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
        return "CommandContext[" + delegate + "]";
    }
}
