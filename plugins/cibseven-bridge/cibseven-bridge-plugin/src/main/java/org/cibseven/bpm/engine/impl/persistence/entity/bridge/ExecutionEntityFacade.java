// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.persistence.entity.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.FacadeConstruction;
import java.util.Objects;
import org.cibseven.bpm.engine.ProcessEngineServices;
import org.cibseven.bpm.engine.impl.persistence.entity.ExecutionEntity;

/**
 * The CIB seven view of an Operaton execution entity, as {@code Context.getBpmnExecutionContext().getExecution()}
 * returns it: {@code getProcessEngineServices} (the CIB seven services of the execution's engine). It serves only a
 * slot of the entity type itself: an execution in a {@code DelegateExecution}, {@code ProcessInstance} or
 * {@code Execution} slot keeps the facade of that interface. Every other member is inherited and throws
 * {@code NotImplemented}.
 */
public final class ExecutionEntityFacade extends ExecutionEntity
        implements Adapter<org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity> {

    private final org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity delegate;

    public ExecutionEntityFacade(org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity unwrap() {
        return delegate;
    }

    @Override
    public ProcessEngineServices getProcessEngineServices() {
        try {
            return Bridge.toForeign(delegate.getProcessEngineServices(), ProcessEngineServices.class);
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
        return "ExecutionEntity[" + delegate + "]";
    }
}
