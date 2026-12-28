/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.example;

import org.finos.fluxnova.bpm.engine.delegate.DelegateExecution;
import org.finos.fluxnova.bpm.engine.delegate.JavaDelegate;

/**
 * A Fluxnova-typed {@code JavaDelegate}: the bridge's parse listener swaps it for an Operaton behaviour when the
 * process is deployed (same mechanism {@code DelegateAdaptersTest#fluxnovaTypedDelegateIsSwapped} proves; reused
 * here, not reimplemented).
 */
public class GreetingDelegate implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        String name = (String) execution.getVariable("name");
        execution.setVariable("greeting", "Hello " + name);
    }
}
