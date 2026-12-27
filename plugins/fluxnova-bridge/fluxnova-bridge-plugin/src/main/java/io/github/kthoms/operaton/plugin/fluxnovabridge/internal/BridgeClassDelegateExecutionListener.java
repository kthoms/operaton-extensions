/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import java.util.List;
import org.operaton.bpm.engine.delegate.ExecutionListener;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.bpmn.behavior.ServiceTaskJavaDelegateActivityBehavior;
import org.operaton.bpm.engine.impl.bpmn.listener.ClassDelegateExecutionListener;
import org.operaton.bpm.engine.impl.bpmn.parser.FieldDeclaration;
import org.operaton.bpm.engine.impl.util.ClassDelegateUtil;

/**
 * {@code fluxnova:class} on an execution listener naming a Fluxnova 7 {@code ExecutionListener} or {@code JavaDelegate}:
 * Operaton's listener with only the instance hook replaced (a {@code JavaDelegate} runs as Operaton runs one there).
 */
public class BridgeClassDelegateExecutionListener extends ClassDelegateExecutionListener {

    public BridgeClassDelegateExecutionListener(String className, List<FieldDeclaration> fieldDeclarations) {
        super(className, fieldDeclarations);
    }

    @Override
    protected ExecutionListener getExecutionListenerInstance() {
        Object instance =
                ClassDelegateUtil.instantiateDelegate(className, ForeignCallbacks.foreignFields(fieldDeclarations));
        Object converted = ForeignCallbacks.toOperaton(instance, ForeignCallbacks.Kind.EXECUTION_LISTENER);
        if (converted instanceof ExecutionListener listener) {
            return listener;
        }
        if (converted instanceof JavaDelegate javaDelegate) {
            return new ServiceTaskJavaDelegateActivityBehavior(javaDelegate);
        }
        throw new IllegalStateException("Fluxnova 7 bridge: " + className + " was swapped in as a Fluxnova 7"
                + " ExecutionListener or JavaDelegate at deployment, but its instance "
                + instance.getClass().getName()
                + " is neither");
    }
}
