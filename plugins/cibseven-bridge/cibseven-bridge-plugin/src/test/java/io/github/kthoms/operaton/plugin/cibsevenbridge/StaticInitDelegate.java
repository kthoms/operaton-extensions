/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** An Operaton delegate whose static initializer must not run when its process is deployed. Used by one test only. */
public class StaticInitDelegate implements JavaDelegate {

    static {
        StaticInitProbe.delegateInitialized = true;
    }

    @Override
    public void execute(DelegateExecution execution) {
        execution.setVariable("staticInitDelegateRan", true);
    }
}
