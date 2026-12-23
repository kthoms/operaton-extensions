// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.cmmn.behavior.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.FacadeConstruction;
import java.util.Objects;
import org.cibseven.bpm.engine.impl.cmmn.behavior.HumanTaskActivityBehavior;
import org.cibseven.bpm.engine.impl.task.TaskDefinition;

/**
 * The CIB seven view of an Operaton human task behaviour: its task definition. Every other member is inherited and
 * throws {@code NotImplemented}.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class HumanTaskActivityBehaviorFacade extends HumanTaskActivityBehavior
        implements Adapter<org.operaton.bpm.engine.impl.cmmn.behavior.HumanTaskActivityBehavior> {

    private final org.operaton.bpm.engine.impl.cmmn.behavior.HumanTaskActivityBehavior delegate;

    public HumanTaskActivityBehaviorFacade(
            org.operaton.bpm.engine.impl.cmmn.behavior.HumanTaskActivityBehavior delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.cmmn.behavior.HumanTaskActivityBehavior unwrap() {
        return delegate;
    }

    @Override
    public TaskDefinition getTaskDefinition() {
        try {
            return Bridge.toForeign(delegate.getTaskDefinition(), TaskDefinition.class);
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
