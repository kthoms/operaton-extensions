// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.cmmn.model.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.FacadeConstruction;
import java.util.Objects;
import org.cibseven.bpm.engine.impl.cmmn.model.CmmnSentryDeclaration;

/**
 * The CIB seven view of an Operaton sentry declaration: its id, read and written through.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class CmmnSentryDeclarationFacade extends CmmnSentryDeclaration
        implements Adapter<org.operaton.bpm.engine.impl.cmmn.model.CmmnSentryDeclaration> {

    private final org.operaton.bpm.engine.impl.cmmn.model.CmmnSentryDeclaration delegate;

    public CmmnSentryDeclarationFacade(org.operaton.bpm.engine.impl.cmmn.model.CmmnSentryDeclaration delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.cmmn.model.CmmnSentryDeclaration unwrap() {
        return delegate;
    }

    @Override
    public String getId() {
        try {
            return delegate.getId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setId(String id) {
        try {
            delegate.setId(id);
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
        return delegate.toString();
    }
}
