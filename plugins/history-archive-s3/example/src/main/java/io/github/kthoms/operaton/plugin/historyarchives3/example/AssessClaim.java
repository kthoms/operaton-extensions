/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.example;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/** Rates a claim: amounts above the limit are high risk and need a review. */
@Component("assessClaim")
public class AssessClaim implements JavaDelegate {

    /** Claims above this amount (in cents) go to a claims handler. */
    public static final long REVIEW_LIMIT = 10_000_00L;

    @Override
    public void execute(DelegateExecution execution) {
        Object amount = execution.getVariable("amount");
        if (!(amount instanceof Long cents)) {
            throw new IllegalArgumentException("The claim " + execution.getProcessInstanceId()
                    + " needs the Long variable 'amount' (cents), but has " + amount);
        }
        execution.setVariable("risk", cents > REVIEW_LIMIT ? "high" : "low");
    }
}
