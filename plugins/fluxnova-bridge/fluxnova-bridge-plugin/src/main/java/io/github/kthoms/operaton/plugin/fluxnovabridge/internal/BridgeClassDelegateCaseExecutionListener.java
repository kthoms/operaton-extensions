/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import java.util.List;
import org.operaton.bpm.engine.delegate.CaseExecutionListener;
import org.operaton.bpm.engine.impl.bpmn.parser.FieldDeclaration;
import org.operaton.bpm.engine.impl.cmmn.listener.ClassDelegateCaseExecutionListener;
import org.operaton.bpm.engine.impl.util.ClassDelegateUtil;

/**
 * {@code fluxnova:class} on a CMMN case execution listener naming a Fluxnova 7 {@code CaseExecutionListener}: Operaton's
 * listener with only the instance hook replaced.
 */
public class BridgeClassDelegateCaseExecutionListener extends ClassDelegateCaseExecutionListener {

    public BridgeClassDelegateCaseExecutionListener(String className, List<FieldDeclaration> fieldDeclarations) {
        super(className, fieldDeclarations);
    }

    @Override
    protected CaseExecutionListener getListenerInstance() {
        Object instance =
                ClassDelegateUtil.instantiateDelegate(className, ForeignCallbacks.foreignFields(fieldDeclarations));
        Object converted = ForeignCallbacks.toOperaton(instance, ForeignCallbacks.Kind.CASE_EXECUTION_LISTENER);
        if (converted instanceof CaseExecutionListener listener) {
            return listener;
        }
        throw new IllegalStateException("Fluxnova 7 bridge: " + className + " was swapped in as a Fluxnova 7"
                + " CaseExecutionListener at deployment, but its instance "
                + instance.getClass().getName()
                + " is none");
    }
}
