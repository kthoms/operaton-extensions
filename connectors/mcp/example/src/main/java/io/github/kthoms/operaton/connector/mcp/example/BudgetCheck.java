/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.example;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The finance logic behind the MCP tool {@code check_budget}: compares an amount with the budget that is
 * left. A real system would ask the ledger; the example keeps the remaining budget in a property.
 */
@Component("budgetCheck")
public class BudgetCheck implements JavaDelegate {

    private final double remainingBudget;

    public BudgetCheck(@Value("${example.budget.remaining:5000}") double remainingBudget) {
        this.remainingBudget = remainingBudget;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Object value = execution.getVariable("amount");
        if (!(value instanceof Number amount) || amount.doubleValue() <= 0) {
            // fails the start of the process: the MCP caller gets a tool error, the log has the reason
            throw new IllegalArgumentException("The amount must be a positive number, but is " + value);
        }
        double left = remainingBudget - amount.doubleValue();
        execution.setVariable("withinBudget", left >= 0);
        execution.setVariable("remaining", Math.max(left, 0));
    }
}
