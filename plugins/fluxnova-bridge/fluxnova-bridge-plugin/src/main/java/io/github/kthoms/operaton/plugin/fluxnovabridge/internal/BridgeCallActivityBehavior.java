/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import org.operaton.bpm.engine.delegate.DelegateVariableMapping;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.impl.bpmn.behavior.CallActivityBehavior;

/**
 * A call activity with {@code fluxnova:variableMappingClass} or {@code fluxnova:variableMappingDelegateExpression}:
 * Operaton's behaviour, where a Fluxnova 7 {@code DelegateVariableMapping} (instantiated from the class, or the
 * expression's value) is adapted; any other mapping follows Operaton's own rules.
 */
public class BridgeCallActivityBehavior extends CallActivityBehavior {

    public BridgeCallActivityBehavior(String className) {
        super(className);
    }

    public BridgeCallActivityBehavior(Expression expression) {
        super(expression);
    }

    @Override
    protected DelegateVariableMapping getDelegateVariableMapping(Object instance) {
        return super.getDelegateVariableMapping(
                ForeignCallbacks.toOperaton(instance, ForeignCallbacks.Kind.VARIABLE_MAPPING));
    }
}
