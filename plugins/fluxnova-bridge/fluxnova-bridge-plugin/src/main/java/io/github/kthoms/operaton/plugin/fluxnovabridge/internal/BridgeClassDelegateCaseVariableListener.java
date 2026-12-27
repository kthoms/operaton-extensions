/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import java.util.List;
import org.operaton.bpm.engine.delegate.CaseVariableListener;
import org.operaton.bpm.engine.impl.bpmn.parser.FieldDeclaration;
import org.operaton.bpm.engine.impl.util.ClassDelegateUtil;
import org.operaton.bpm.engine.impl.variable.listener.ClassDelegateCaseVariableListener;

/**
 * {@code fluxnova:class} on a CMMN variable listener naming a Fluxnova 7 {@code CaseVariableListener}: Operaton's
 * listener with only the instance hook replaced.
 */
public class BridgeClassDelegateCaseVariableListener extends ClassDelegateCaseVariableListener {

    public BridgeClassDelegateCaseVariableListener(String className, List<FieldDeclaration> fieldDeclarations) {
        super(className, fieldDeclarations);
    }

    @Override
    protected CaseVariableListener getVariableListenerInstance() {
        Object instance =
                ClassDelegateUtil.instantiateDelegate(className, ForeignCallbacks.foreignFields(fieldDeclarations));
        Object converted = ForeignCallbacks.toOperaton(instance, ForeignCallbacks.Kind.CASE_VARIABLE_LISTENER);
        if (converted instanceof CaseVariableListener listener) {
            return listener;
        }
        throw new IllegalStateException("Fluxnova 7 bridge: " + className + " was swapped in as a Fluxnova 7"
                + " CaseVariableListener at deployment, but its instance "
                + instance.getClass().getName()
                + " is none");
    }
}
