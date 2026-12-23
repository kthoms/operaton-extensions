// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.persistence.entity.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.FacadeConstruction;
import java.util.Objects;
import org.cibseven.bpm.engine.authorization.Permission;
import org.cibseven.bpm.engine.authorization.Resource;
import org.cibseven.bpm.engine.impl.persistence.entity.AuthorizationManager;

/**
 * The CIB seven authorization manager over Operaton's: {@code isAuthorized(Permission, Resource, String)} asks Operaton
 * whether the authenticated user of the running command has the permission (always {@code true} while authorization
 * checks are off, as in CIB seven). Every other member is inherited and throws {@code NotImplemented}.
 */
public final class AuthorizationManagerFacade extends AuthorizationManager
        implements Adapter<org.operaton.bpm.engine.impl.persistence.entity.AuthorizationManager> {

    private final org.operaton.bpm.engine.impl.persistence.entity.AuthorizationManager delegate;

    public AuthorizationManagerFacade(org.operaton.bpm.engine.impl.persistence.entity.AuthorizationManager delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.persistence.entity.AuthorizationManager unwrap() {
        return delegate;
    }

    @Override
    public boolean isAuthorized(Permission permission, Resource resource, String resourceId) {
        try {
            return delegate.isAuthorized(
                    Bridge.toOperaton(permission, org.operaton.bpm.engine.authorization.Permission.class),
                    Bridge.toOperaton(resource, org.operaton.bpm.engine.authorization.Resource.class),
                    resourceId);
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
        return "AuthorizationManager[" + delegate + "]";
    }
}
