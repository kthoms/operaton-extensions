/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.example;

import java.math.BigDecimal;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Decides who approves an incoming invoice from its gross total (a {@link BigDecimal} read from the parsed invoice,
 * never a {@code double}): up to the limit the accounting group, above it the management group.
 */
@Component("approvalRouting")
public class ApprovalRouting implements JavaDelegate {

    /** Gross totals above this amount, in the invoice currency, need the management's approval. */
    static final BigDecimal MANAGEMENT_LIMIT = new BigDecimal("5000.00");

    @Override
    @SuppressWarnings("unchecked")
    public void execute(DelegateExecution execution) {
        Map<String, Object> invoice = (Map<String, Object>) execution.getVariable("invoice");
        if (invoice == null) {
            throw new IllegalStateException("The process variable 'invoice' is missing: read the invoice first");
        }
        Map<String, Object> totals = (Map<String, Object>) invoice.get("totals");
        BigDecimal gross = (BigDecimal) totals.get("grandTotal");
        boolean management = gross.compareTo(MANAGEMENT_LIMIT) > 0;
        execution.setVariable("approvalGroup", management ? SeedUsers.MANAGEMENT : SeedUsers.ACCOUNTING);
        execution.setVariable("grossTotal", gross);
    }
}
