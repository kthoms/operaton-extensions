// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.cmmn.behavior.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.cmmn.behavior.HumanTaskActivityBehavior;
import org.finos.fluxnova.bpm.engine.impl.task.TaskDefinition;

/**
 * The Fluxnova 7 view of an Operaton human task behaviour: its task definition. Every other member is inherited and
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
