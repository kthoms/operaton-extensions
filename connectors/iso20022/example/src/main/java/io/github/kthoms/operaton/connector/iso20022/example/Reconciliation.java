/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.example;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Matches the entries of the bank statement with the payments of the run by end-to-end id. A payment is matched when
 * a debit entry carries its end-to-end id and the same amount; a payment whose debit is missing, or booked with
 * another amount, is a difference, and so is an entry that belongs to no payment (a fee, an incoming payment).
 * Sets {@code matchedCount}, {@code unmatchedPayments} (end-to-end ids), {@code unmatchedEntries} (entry
 * references) and {@code differenceCount}. Stateless, so thread-safe.
 */
@Component("reconciliation")
public class Reconciliation implements JavaDelegate {

    @Override
    @SuppressWarnings("unchecked")
    public void execute(DelegateExecution execution) {
        List<Map<String, Object>> payments = (List<Map<String, Object>>) execution.getVariable("payments");
        List<Map<String, Object>> entries = (List<Map<String, Object>>) execution.getVariable("entries");

        Map<String, Map<String, Object>> debitsByEndToEndId = new HashMap<>();
        for (Map<String, Object> entry : entries) {
            Object endToEndId = entry.get("endToEndId");
            if ("DEBIT".equals(entry.get("creditDebit")) && endToEndId != null) {
                debitsByEndToEndId.put((String) endToEndId, entry);
            }
        }

        int matched = 0;
        List<String> unmatchedPayments = new ArrayList<>();
        List<String> matchedIds = new ArrayList<>();
        for (Map<String, Object> payment : payments) {
            String endToEndId = (String) payment.get("endToEndId");
            Map<String, Object> debit = debitsByEndToEndId.get(endToEndId);
            if (debit != null
                    && ((BigDecimal) payment.get("amount")).compareTo((BigDecimal) debit.get("amount")) == 0) {
                matched++;
                matchedIds.add(endToEndId);
            } else {
                unmatchedPayments.add(endToEndId);
            }
        }

        List<String> unmatchedEntries = new ArrayList<>();
        for (Map<String, Object> entry : entries) {
            if (!matchedIds.contains((String) entry.get("endToEndId"))) {
                unmatchedEntries.add((String) entry.get("entryReference"));
            }
        }

        execution.setVariable("matchedCount", matched);
        execution.setVariable("unmatchedPayments", unmatchedPayments);
        execution.setVariable("unmatchedEntries", unmatchedEntries);
        execution.setVariable("differenceCount", unmatchedPayments.size() + unmatchedEntries.size());
    }
}
