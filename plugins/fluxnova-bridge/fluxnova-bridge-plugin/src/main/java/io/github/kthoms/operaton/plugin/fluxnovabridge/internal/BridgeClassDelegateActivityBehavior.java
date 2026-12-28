/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import java.util.List;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.bpmn.behavior.ClassDelegateActivityBehavior;
import org.operaton.bpm.engine.impl.bpmn.behavior.ServiceTaskJavaDelegateActivityBehavior;
import org.operaton.bpm.engine.impl.bpmn.parser.FieldDeclaration;
import org.operaton.bpm.engine.impl.pvm.delegate.ActivityBehavior;
import org.operaton.bpm.engine.impl.pvm.delegate.ActivityExecution;
import org.operaton.bpm.engine.impl.util.ClassDelegateUtil;

/**
 * {@code camunda:class} on a service-task-like element naming a Fluxnova 7 {@code JavaDelegate}: Operaton's behaviour
 * with only the instance hook replaced. The delegate is instantiated per execution with its fields injected (as
 * Fluxnova 7 expressions) and runs as Operaton runs a {@code JavaDelegate}; error propagation, signals and async
 * continuations stay Operaton's.
 */
public class BridgeClassDelegateActivityBehavior extends ClassDelegateActivityBehavior {

    public BridgeClassDelegateActivityBehavior(String className, List<FieldDeclaration> fieldDeclarations) {
        super(className, fieldDeclarations);
    }

    @Override
    protected ActivityBehavior getActivityBehaviorInstance(ActivityExecution execution) {
        Object instance =
                ClassDelegateUtil.instantiateDelegate(className, ForeignCallbacks.foreignFields(fieldDeclarations));
        Object converted = ForeignCallbacks.toOperaton(instance, ForeignCallbacks.Kind.ACTIVITY_BEHAVIOR);
        if (converted instanceof JavaDelegate javaDelegate) {
            return new ServiceTaskJavaDelegateActivityBehavior(javaDelegate);
        }
        throw new IllegalStateException("Fluxnova 7 bridge: " + className
                + " was swapped in as a Fluxnova 7 JavaDelegate" + " at deployment, but its instance "
                + instance.getClass().getName() + " is none");
    }
}
