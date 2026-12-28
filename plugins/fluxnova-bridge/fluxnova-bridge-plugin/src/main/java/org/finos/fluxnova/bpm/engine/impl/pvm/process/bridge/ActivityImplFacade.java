// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.pvm.process.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.delegate.BaseDelegateExecution;
import org.finos.fluxnova.bpm.engine.delegate.DelegateListener;
import org.finos.fluxnova.bpm.engine.impl.pvm.delegate.ActivityBehavior;
import org.finos.fluxnova.bpm.engine.impl.pvm.process.ActivityImpl;
import org.finos.fluxnova.bpm.engine.impl.pvm.process.ProcessDefinitionImpl;

/**
 * The Fluxnova 7 view of an Operaton activity, as a parse listener receives it: its id, behaviour, process definition and
 * properties, its children, and making it asynchronous before or after, and adding a listener (a Fluxnova 7 listener is reverse-adapted onto the Operaton activity). Every other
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
    public String getId() {
        try {
            return delegate.getId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public java.util.List<ActivityImpl> getActivities() {
        try {
            return Bridge.toForeign(delegate.getActivities(), java.util.List.class, ActivityImpl.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public boolean isSubProcessScope() {
        try {
            return delegate.isSubProcessScope();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setAsyncBefore(boolean isAsyncBefore) {
        try {
            delegate.setAsyncBefore(isAsyncBefore);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setAsyncAfter(boolean isAsyncAfter) {
        try {
            delegate.setAsyncAfter(isAsyncAfter);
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
