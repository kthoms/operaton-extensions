// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.pvm.delegate.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import java.util.Objects;
import org.cibseven.bpm.engine.impl.pvm.delegate.ActivityBehavior;

/**
 * The CIB seven view of an Operaton activity behaviour other than a user task's, as {@code ActivityImpl#getActivityBehavior}
 * returns it: it lets an extension test the behaviour's kind ({@code instanceof UserTaskActivityBehavior} is false for
 * it). The bridged {@code ActivityBehavior} declares no member, as no extension calls one.
 */
public final class ActivityBehaviorFacade
        implements ActivityBehavior, Adapter<org.operaton.bpm.engine.impl.pvm.delegate.ActivityBehavior> {

    private final org.operaton.bpm.engine.impl.pvm.delegate.ActivityBehavior delegate;

    public ActivityBehaviorFacade(org.operaton.bpm.engine.impl.pvm.delegate.ActivityBehavior delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.pvm.delegate.ActivityBehavior unwrap() {
        return delegate;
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
