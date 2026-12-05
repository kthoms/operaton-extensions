/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.example;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/** Pays out the claim; the payment reference ends up in the archived history. */
@Component("payOutClaim")
public class PayOutClaim implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        execution.setVariable("paymentReference", "PAY-" + execution.getProcessInstanceId());
    }
}
