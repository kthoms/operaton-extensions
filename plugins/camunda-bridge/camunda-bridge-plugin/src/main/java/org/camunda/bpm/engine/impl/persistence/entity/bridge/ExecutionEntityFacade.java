// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.camunda.bpm.engine.impl.persistence.entity.bridge;

import io.github.kthoms.operaton.plugin.camundabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.camundabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.camundabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.camundabridge.core.FacadeConstruction;
import java.util.Objects;
import org.camunda.bpm.engine.ProcessEngineServices;
import org.camunda.bpm.engine.impl.persistence.entity.ExecutionEntity;

/**
 * The Camunda 7 view of an Operaton execution entity, as {@code Context.getBpmnExecutionContext().getExecution()}
 * returns it: {@code getProcessEngineServices} (the Camunda 7 services of the execution's engine). It serves only a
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
