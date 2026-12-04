/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.example;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/** The service task of the called process {@code risk-assessment}: LOW, MEDIUM or HIGH. */
@Component("riskClassifierDelegate")
public class RiskClassifierDelegate implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        int score = ((Number) execution.getVariable("creditScore")).intValue();
        long amount = ((Number) execution.getVariable("amount")).longValue();
        execution.setVariable("riskClass", classify(score, amount));
    }

    static String classify(int score, long amount) {
        if (score < 600) {
            return "HIGH";
        }
        return score >= 700 && amount <= 50_000 ? "LOW" : "MEDIUM";
    }
}
