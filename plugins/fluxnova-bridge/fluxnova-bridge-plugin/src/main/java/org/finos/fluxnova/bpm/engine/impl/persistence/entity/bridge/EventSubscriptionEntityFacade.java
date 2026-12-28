// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.EventSubscriptionEntity;
import org.finos.fluxnova.bpm.engine.impl.pvm.process.ActivityImpl;

/**
 * The Fluxnova 7 view of an Operaton event subscription entity, as a Fluxnova 7 {@code EventHandler} receives it in
 * {@code handleEvent}: {@code getActivity} (the facade of the subscription's activity). It serves only a slot of the
 * entity type itself: a subscription in an {@code EventSubscription} slot keeps the facade of that interface. Every
 * other member is inherited and throws {@code NotImplemented}.
 */
public final class EventSubscriptionEntityFacade extends EventSubscriptionEntity
        implements Adapter<org.operaton.bpm.engine.impl.persistence.entity.EventSubscriptionEntity> {

    private final org.operaton.bpm.engine.impl.persistence.entity.EventSubscriptionEntity delegate;

    public EventSubscriptionEntityFacade(
            org.operaton.bpm.engine.impl.persistence.entity.EventSubscriptionEntity delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.persistence.entity.EventSubscriptionEntity unwrap() {
        return delegate;
    }

    @Override
    public ActivityImpl getActivity() {
        try {
            return Bridge.toForeign(delegate.getActivity(), ActivityImpl.class);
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
        return "EventSubscriptionEntity[" + delegate + "]";
    }
}
