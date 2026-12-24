/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.internal;

import io.github.kthoms.operaton.plugin.camundabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.camundabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.camundabridge.core.Exceptions;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.CaseVariableListener;
import org.operaton.bpm.engine.delegate.DelegateCaseVariableInstance;

/** An Operaton case variable listener over a Camunda 7 one. */
final class CaseVariableListenerAdapter
        implements CaseVariableListener, Adapter<org.camunda.bpm.engine.delegate.CaseVariableListener> {

    private final org.camunda.bpm.engine.delegate.CaseVariableListener delegate;

    CaseVariableListenerAdapter(org.camunda.bpm.engine.delegate.CaseVariableListener delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.camunda.bpm.engine.delegate.CaseVariableListener unwrap() {
        return delegate;
    }

    @Override
    public void notify(DelegateCaseVariableInstance variableInstance) throws Exception {
        try {
            delegate.notify(Bridge.toForeign(
                    variableInstance, org.camunda.bpm.engine.delegate.DelegateCaseVariableInstance.class));
        } catch (RuntimeException bridgeError) {
            throw (RuntimeException) Exceptions.toOperaton(bridgeError);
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
        return "CaseVariableListener[" + delegate + "]";
    }
}
