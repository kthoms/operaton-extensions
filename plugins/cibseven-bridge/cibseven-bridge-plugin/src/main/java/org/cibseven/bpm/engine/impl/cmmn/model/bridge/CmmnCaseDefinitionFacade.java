// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.cmmn.model.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.FacadeConstruction;
import java.util.Objects;
import org.cibseven.bpm.engine.delegate.BaseDelegateExecution;
import org.cibseven.bpm.engine.delegate.DelegateListener;
import org.cibseven.bpm.engine.impl.cmmn.behavior.CmmnActivityBehavior;
import org.cibseven.bpm.engine.impl.cmmn.model.CmmnCaseDefinition;

/**
 * The CIB seven view of an Operaton case definition, as a transform listener receives it ({@code transformCase},
 * {@code transformRootElement}): its behaviour and adding a
 * listener (a CIB seven listener is reverse-adapted onto the Operaton activity). Every other member is inherited and
 * throws {@code NotImplemented}.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class CmmnCaseDefinitionFacade extends CmmnCaseDefinition
        implements Adapter<org.operaton.bpm.engine.impl.cmmn.model.CmmnCaseDefinition> {

    private final org.operaton.bpm.engine.impl.cmmn.model.CmmnCaseDefinition delegate;

    public CmmnCaseDefinitionFacade(org.operaton.bpm.engine.impl.cmmn.model.CmmnCaseDefinition delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.cmmn.model.CmmnCaseDefinition unwrap() {
        return delegate;
    }

    @Override
    public void addListener(String eventName, DelegateListener<? extends BaseDelegateExecution> listener) {
        try {
            delegate.addListener(
                    eventName, Bridge.toOperaton(listener, org.operaton.bpm.engine.delegate.DelegateListener.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public CmmnActivityBehavior getActivityBehavior() {
        try {
            return Bridge.toForeign(delegate.getActivityBehavior(), CmmnActivityBehavior.class);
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
