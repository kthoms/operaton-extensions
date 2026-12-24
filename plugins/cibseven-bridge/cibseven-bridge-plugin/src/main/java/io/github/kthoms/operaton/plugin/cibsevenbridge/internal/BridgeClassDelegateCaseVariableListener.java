/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.internal;

import java.util.List;
import org.operaton.bpm.engine.delegate.CaseVariableListener;
import org.operaton.bpm.engine.impl.bpmn.parser.FieldDeclaration;
import org.operaton.bpm.engine.impl.util.ClassDelegateUtil;
import org.operaton.bpm.engine.impl.variable.listener.ClassDelegateCaseVariableListener;

/**
 * {@code camunda:class} on a CMMN variable listener naming a CIB seven {@code CaseVariableListener}: Operaton's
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
        throw new IllegalStateException("CIB seven bridge: " + className + " was swapped in as a CIB seven"
                + " CaseVariableListener at deployment, but its instance "
                + instance.getClass().getName()
                + " is none");
    }
}
