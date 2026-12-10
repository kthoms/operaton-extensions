/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.example;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Splits the rows read from a supplier price list into the rows that can be imported and the rows that need a
 * human: a row is rejected when the item number is missing, the price is missing or not positive, or the valid-from
 * date is missing. The rejected rows carry a {@code reason}. Stateless, so thread-safe.
 */
@Component("priceListValidator")
public class PriceListValidator implements JavaDelegate {

    @Override
    @SuppressWarnings("unchecked")
    public void execute(DelegateExecution execution) {
        List<Map<String, Object>> prices = (List<Map<String, Object>>) execution.getVariable("prices");
        List<Map<String, Object>> accepted = new ArrayList<>();
        List<Map<String, Object>> rejected = new ArrayList<>();
        for (Map<String, Object> row : prices) {
            String reason = reason(row);
            if (reason == null) {
                accepted.add(row);
            } else {
                Map<String, Object> withReason = new LinkedHashMap<>(row);
                withReason.put("reason", reason);
                rejected.add(withReason);
            }
        }
        execution.setVariable("accepted", accepted);
        execution.setVariable("rejected", rejected);
        execution.setVariable("acceptedCount", accepted.size());
        execution.setVariable("rejectedCount", rejected.size());
    }

    private static String reason(Map<String, Object> row) {
        Object sku = row.get("sku");
        if (sku == null || sku.toString().isBlank()) {
            return "Item number is missing";
        }
        Object price = row.get("price");
        if (!(price instanceof BigDecimal amount)) {
            return "Unit price is missing";
        }
        if (amount.signum() <= 0) {
            return "Unit price must be positive";
        }
        if (!(row.get("validFrom") instanceof LocalDate)) {
            return "Valid-from date is missing";
        }
        return null;
    }
}
