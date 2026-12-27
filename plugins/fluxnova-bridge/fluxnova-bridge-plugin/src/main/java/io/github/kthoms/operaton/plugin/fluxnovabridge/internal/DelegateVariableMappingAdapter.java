/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Values;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.DelegateVariableMapping;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.variable.VariableMap;

/**
 * An Operaton call-activity variable mapping over a Fluxnova 7 one. The sub-process variables are an in/out parameter:
 * the Fluxnova 7 mapping fills a Fluxnova 7 copy (variable maps convert by value), which is written back into Operaton's
 * map afterwards, entries removed by the mapping included.
 */
final class DelegateVariableMappingAdapter
        implements DelegateVariableMapping, Adapter<org.finos.fluxnova.bpm.engine.delegate.DelegateVariableMapping> {

    private final org.finos.fluxnova.bpm.engine.delegate.DelegateVariableMapping delegate;

    DelegateVariableMappingAdapter(org.finos.fluxnova.bpm.engine.delegate.DelegateVariableMapping delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.finos.fluxnova.bpm.engine.delegate.DelegateVariableMapping unwrap() {
        return delegate;
    }

    @Override
    public void mapInputVariables(DelegateExecution superExecution, VariableMap subVariables) {
        try {
            org.finos.fluxnova.bpm.engine.variable.VariableMap foreignVariables = Values.toForeign(subVariables);
            delegate.mapInputVariables(
                    Bridge.toForeign(superExecution, org.finos.fluxnova.bpm.engine.delegate.DelegateExecution.class),
                    foreignVariables);
            VariableMap mapped = Values.toOperaton(foreignVariables);
            subVariables.clear();
            subVariables.putAll(mapped);
        } catch (RuntimeException bridgeError) {
            throw (RuntimeException) Exceptions.toOperaton(bridgeError);
        }
    }

    @Override
    public void mapOutputVariables(DelegateExecution superExecution, VariableScope subInstance) {
        try {
            delegate.mapOutputVariables(
                    Bridge.toForeign(superExecution, org.finos.fluxnova.bpm.engine.delegate.DelegateExecution.class),
                    Bridge.toForeign(subInstance, org.finos.fluxnova.bpm.engine.delegate.VariableScope.class));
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
        return "DelegateVariableMapping[" + delegate + "]";
    }
}
