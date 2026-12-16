/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.variableencryption;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Runs in a job and writes a designated variable. */
public class WriteIbanDelegate implements JavaDelegate {

    static final String IBAN = "DE02120300000000202051";

    @Override
    public void execute(DelegateExecution execution) {
        execution.setVariable("iban", IBAN);
    }
}
