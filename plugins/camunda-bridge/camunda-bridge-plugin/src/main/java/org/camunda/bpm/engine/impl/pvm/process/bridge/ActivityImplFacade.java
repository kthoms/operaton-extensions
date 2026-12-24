// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.camunda.bpm.engine.impl.pvm.process.bridge;

import io.github.kthoms.operaton.plugin.camundabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.camundabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.camundabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.camundabridge.core.FacadeConstruction;
import java.util.Objects;
import org.camunda.bpm.engine.delegate.BaseDelegateExecution;
import org.camunda.bpm.engine.delegate.DelegateListener;
import org.camunda.bpm.engine.impl.pvm.delegate.ActivityBehavior;
import org.camunda.bpm.engine.impl.pvm.process.ActivityImpl;
import org.camunda.bpm.engine.impl.pvm.process.ProcessDefinitionImpl;

/**
 * The Camunda 7 view of an Operaton activity, as a parse listener receives it: its id, behaviour, process definition and
 * properties, and adding a listener (a Camunda 7 listener is reverse-adapted onto the Operaton activity). Every other
 * member is inherited and throws {@code NotImplemented}.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class ActivityImplFacade extends ActivityImpl
        implements Adapter<org.operaton.bpm.engine.impl.pvm.process.ActivityImpl> {

    private final org.operaton.bpm.engine.impl.pvm.process.ActivityImpl delegate;

    public ActivityImplFacade(org.operaton.bpm.engine.impl.pvm.process.ActivityImpl delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.pvm.process.ActivityImpl unwrap() {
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
    public ActivityBehavior getActivityBehavior() {
        try {
            return Bridge.toForeign(delegate.getActivityBehavior(), ActivityBehavior.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getActivityId() {
        try {
            return delegate.getActivityId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public ProcessDefinitionImpl getProcessDefinition() {
        try {
            return Bridge.toForeign(delegate.getProcessDefinition(), ProcessDefinitionImpl.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public Object getProperty(String name) {
        try {
            return Bridge.toForeign(delegate.getProperty(name), Object.class);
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
