/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import java.util.List;
import org.operaton.bpm.engine.delegate.TaskListener;
import org.operaton.bpm.engine.impl.bpmn.parser.FieldDeclaration;
import org.operaton.bpm.engine.impl.task.listener.ClassDelegateTaskListener;
import org.operaton.bpm.engine.impl.util.ClassDelegateUtil;

/**
 * {@code camunda:class} on a task listener (BPMN user task or CMMN human task, timeout listeners included) naming a
 * Fluxnova 7 {@code TaskListener}: Operaton's listener with only the instance hook replaced.
 */
public class BridgeClassDelegateTaskListener extends ClassDelegateTaskListener {

    public BridgeClassDelegateTaskListener(String className, List<FieldDeclaration> fieldDeclarations) {
        super(className, fieldDeclarations);
    }

    @Override
    protected TaskListener getTaskListenerInstance() {
        Object instance =
                ClassDelegateUtil.instantiateDelegate(className, ForeignCallbacks.foreignFields(fieldDeclarations));
        Object converted = ForeignCallbacks.toOperaton(instance, ForeignCallbacks.Kind.TASK_LISTENER);
        if (converted instanceof TaskListener listener) {
            return listener;
        }
        throw new IllegalStateException("Fluxnova 7 bridge: " + className
                + " was swapped in as a Fluxnova 7 TaskListener" + " at deployment, but its instance "
                + instance.getClass().getName() + " is none");
    }
}
