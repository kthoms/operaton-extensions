/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.example;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/** Registers a reported claim in the claim system (here: assigns the claim number from the process instance). */
@Component("registerClaim")
public class RegisterClaim implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        execution.setVariable("claimNumber", "CLM-" + execution.getProcessInstanceId());
    }
}
