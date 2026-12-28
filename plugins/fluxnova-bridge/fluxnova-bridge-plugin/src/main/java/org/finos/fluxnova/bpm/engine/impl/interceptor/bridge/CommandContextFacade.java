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
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.db.entitymanager.DbEntityManager;
import org.finos.fluxnova.bpm.engine.impl.identity.ReadOnlyIdentityProvider;
import org.finos.fluxnova.bpm.engine.impl.interceptor.CommandContext;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.AuthorizationManager;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.BatchManager;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.ByteArrayManager;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobManager;

/**
 * The Fluxnova 7 command context over Operaton's ({@code Bridge.toForeign(operatonContext, CommandContext.class)}).
 * Backed members: the authenticated user id, the database entity manager and the byte array, job and batch managers (what a custom batch handler uses), the authorization manager (the bridge's facade over Operaton's) and the
 * read-only identity provider: an identity provider a Fluxnova 7 plugin installed is handed back as itself, Operaton's
 * own provider as its Fluxnova 7 facade. Every other member is inherited and throws {@code NotImplemented}.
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
    public DbEntityManager getDbEntityManager() {
        try {
            return Bridge.toForeign(delegate.getDbEntityManager(), DbEntityManager.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public ByteArrayManager getByteArrayManager() {
        try {
            return Bridge.toForeign(delegate.getByteArrayManager(), ByteArrayManager.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public JobManager getJobManager() {
        try {
            return Bridge.toForeign(delegate.getJobManager(), JobManager.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public BatchManager getBatchManager() {
        try {
            return Bridge.toForeign(delegate.getBatchManager(), BatchManager.class);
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
