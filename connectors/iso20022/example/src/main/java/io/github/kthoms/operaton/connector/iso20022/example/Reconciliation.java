/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.example;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Matches the entries of the bank statement with the payments of the run by end-to-end id. A payment is matched when
 * as many entries carry its end-to-end id as there are payments with it (one for a unique id), that entry is a debit that is not a reversal, and it has the same
 * amount in EUR (the only currency of a SEPA payment). One entry settles at most one payment: payments that share an end-to-end id (such as
 * {@code NOTPROVIDED}) need one entry each, otherwise all of them are differences. Every other case is a difference: a payment without a debit, a debit with another amount, a duplicate
 * debit, a credit or a reversal with the id of a payment (all entries of such an id are unmatched), and an entry that
 * belongs to no payment (a fee, an incoming payment). Sets {@code matchedCount}, {@code unmatchedPayments}
 * (end-to-end ids), {@code unmatchedEntries} (entry references; an entry without one is named by its account servicer
 * reference, else by its position as {@code #<index>}, never null) and {@code differenceCount}. Stateless, so
 * thread-safe.
 */
@Component("reconciliation")
public class Reconciliation implements JavaDelegate {

    @Override
    @SuppressWarnings("unchecked")
    public void execute(DelegateExecution execution) {
        List<Map<String, Object>> payments = (List<Map<String, Object>>) execution.getVariable("payments");
        List<Map<String, Object>> entries = (List<Map<String, Object>>) execution.getVariable("entries");

        Result result = reconcile(payments, entries);

        execution.setVariable("matchedCount", result.matched());
        execution.setVariable("unmatchedPayments", result.unmatchedPayments());
        execution.setVariable("unmatchedEntries", result.unmatchedEntries());
        execution.setVariable(
                "differenceCount",
                result.unmatchedPayments().size() + result.unmatchedEntries().size());
    }

    /** The outcome of one reconciliation. */
    record Result(int matched, List<String> unmatchedPayments, List<String> unmatchedEntries) {}

    static Result reconcile(List<Map<String, Object>> payments, List<Map<String, Object>> entries) {
        Map<String, List<Integer>> indexesByEndToEndId = new LinkedHashMap<>();
        for (int i = 0; i < entries.size(); i++) {
            Object endToEndId = entries.get(i).get("endToEndId");
            if (endToEndId != null) {
                indexesByEndToEndId
                        .computeIfAbsent((String) endToEndId, k -> new ArrayList<>())
                        .add(i);
            }
        }

        Map<String, Integer> paymentsByEndToEndId = new LinkedHashMap<>();
        for (Map<String, Object> payment : payments) {
            paymentsByEndToEndId.merge((String) payment.get("endToEndId"), 1, Integer::sum);
        }

        int matched = 0;
        List<String> unmatchedPayments = new ArrayList<>();
        Set<Integer> matchedEntries = new HashSet<>();
        for (Map<String, Object> payment : payments) {
            String endToEndId = (String) payment.get("endToEndId");
            List<Integer> candidates = indexesByEndToEndId.getOrDefault(endToEndId, List.of());
            // an id is unambiguous only when payments and entries pair up one to one; one entry settles one payment
            if (candidates.size() == paymentsByEndToEndId.get(endToEndId)) {
                Integer index = candidates.stream()
                        .filter(i -> !matchedEntries.contains(i) && matches(payment, entries.get(i)))
                        .findFirst()
                        .orElse(null);
                if (index != null) {
                    matched++;
                    matchedEntries.add(index);
                    continue;
                }
            }
            unmatchedPayments.add(endToEndId);
        }

        List<String> unmatchedEntries = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            if (!matchedEntries.contains(i)) {
                unmatchedEntries.add(reference(entries.get(i), i));
            }
        }
        return new Result(matched, unmatchedPayments, unmatchedEntries);
    }

    private static boolean matches(Map<String, Object> payment, Map<String, Object> entry) {
        return "DEBIT".equals(entry.get("creditDebit"))
                && !Boolean.TRUE.equals(entry.get("reversal"))
                && "EUR".equals(entry.get("currency"))
                && ((BigDecimal) payment.get("amount")).compareTo((BigDecimal) entry.get("amount")) == 0;
    }

    private static String reference(Map<String, Object> entry, int index) {
        Object reference = entry.get("entryReference");
        if (reference == null) {
            reference = entry.get("accountServicerReference");
        }
        return reference == null ? "#" + index : (String) reference;
    }
}
