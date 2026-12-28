// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.camunda.bpm.engine.impl.pvm.delegate.bridge;

import io.github.kthoms.operaton.plugin.camundabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.camundabridge.core.NotImplemented;
import java.util.Objects;
import org.camunda.bpm.engine.impl.pvm.delegate.ActivityBehavior;
import org.camunda.bpm.engine.impl.pvm.delegate.ActivityExecution;

/**
 * The Camunda 7 view of an Operaton activity behaviour other than a user task's, as {@code ActivityImpl#getActivityBehavior}
 * returns it: it lets an extension test the behaviour's kind ({@code instanceof UserTaskActivityBehavior} is false for
 * it). Its {@code execute} is the engine's own entry point, which no extension calls: it throws {@code NotImplemented}.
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
    public void execute(ActivityExecution execution) {
        throw NotImplemented.of(ActivityBehaviorFacade.class, "execute");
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
