/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.example;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The matching rules of the example's reconciliation. */
class ReconciliationTest {

    @Test
    void aSingleDebitWithTheSameAmountMatches() {
        Reconciliation.Result result = Reconciliation.reconcile(
                List.of(payment("A", "10.00")), List.of(entry("DEBIT", false, "A", "10.00", "0001", null)));

        assertThat(result.matched()).isEqualTo(1);
        assertThat(result.unmatchedPayments()).isEmpty();
        assertThat(result.unmatchedEntries()).isEmpty();
    }

    @Test
    void anotherAmountIsADifference() {
        Reconciliation.Result result = Reconciliation.reconcile(
                List.of(payment("A", "10.00")), List.of(entry("DEBIT", false, "A", "10.01", "0001", null)));

        assertThat(result.matched()).isZero();
        assertThat(result.unmatchedPayments()).containsExactly("A");
        assertThat(result.unmatchedEntries()).containsExactly("0001");
    }

    @Test
    void aDuplicateDebitIsADifference() {
        Reconciliation.Result result = Reconciliation.reconcile(
                List.of(payment("A", "10.00")),
                List.of(
                        entry("DEBIT", false, "A", "10.00", "0001", null),
                        entry("DEBIT", false, "A", "10.00", "0002", null)));

        assertThat(result.matched()).isZero();
        assertThat(result.unmatchedPayments()).containsExactly("A");
        assertThat(result.unmatchedEntries()).containsExactly("0001", "0002");
    }

    @Test
    void aCreditWithTheIdOfAPaymentIsADifferenceNotAMatch() {
        Reconciliation.Result result = Reconciliation.reconcile(
                List.of(payment("A", "10.00")), List.of(entry("CREDIT", false, "A", "10.00", "0001", null)));

        assertThat(result.matched()).isZero();
        assertThat(result.unmatchedPayments()).containsExactly("A");
        assertThat(result.unmatchedEntries()).containsExactly("0001");
    }

    @Test
    void aReversedDebitIsADifferenceNotAMatch() {
        Reconciliation.Result result = Reconciliation.reconcile(
                List.of(payment("A", "10.00")), List.of(entry("DEBIT", true, "A", "10.00", "0001", null)));

        assertThat(result.matched()).isZero();
        assertThat(result.unmatchedPayments()).containsExactly("A");
        assertThat(result.unmatchedEntries()).containsExactly("0001");
    }

    @Test
    void anEntryWithoutAnEntryReferenceIsNamedByItsServicerReferenceElseByItsPosition() {
        Reconciliation.Result result = Reconciliation.reconcile(
                List.of(),
                List.of(
                        entry("DEBIT", false, null, "4.50", null, "SVC-1"),
                        entry("CREDIT", false, null, "750.00", null, null)));

        assertThat(result.unmatchedEntries()).containsExactly("SVC-1", "#1");
    }

    @Test
    void twoNotProvidedPaymentsAndOneDebitLeaveADifference() {
        Reconciliation.Result result = Reconciliation.reconcile(
                List.of(payment("NOTPROVIDED", "10.00"), payment("NOTPROVIDED", "10.00")),
                List.of(entry("DEBIT", false, "NOTPROVIDED", "10.00", "0001", null)));

        assertThat(result.matched()).isZero();
        assertThat(result.unmatchedPayments()).containsExactly("NOTPROVIDED", "NOTPROVIDED");
        assertThat(result.unmatchedEntries()).containsExactly("0001");
    }

    @Test
    void twoEqualPaymentsAreMatchedByTwoEntries() {
        Reconciliation.Result result = Reconciliation.reconcile(
                List.of(payment("NOTPROVIDED", "10.00"), payment("NOTPROVIDED", "10.00")),
                List.of(
                        entry("DEBIT", false, "NOTPROVIDED", "10.00", "0001", null),
                        entry("DEBIT", false, "NOTPROVIDED", "10.00", "0002", null)));

        assertThat(result.matched()).isEqualTo(2);
        assertThat(result.unmatchedPayments()).isEmpty();
        assertThat(result.unmatchedEntries()).isEmpty();
    }

    @Test
    void aDebitInAnotherCurrencyIsADifference() {
        Map<String, Object> usd = entry("DEBIT", false, "A", "10.00", "0001", null);
        usd.put("currency", "USD");
        Reconciliation.Result result = Reconciliation.reconcile(List.of(payment("A", "10.00")), List.of(usd));

        assertThat(result.matched()).isZero();
        assertThat(result.unmatchedPayments()).containsExactly("A");
        assertThat(result.unmatchedEntries()).containsExactly("0001");
    }

    private static Map<String, Object> payment(String endToEndId, String amount) {
        Map<String, Object> payment = new HashMap<>();
        payment.put("endToEndId", endToEndId);
        payment.put("amount", new BigDecimal(amount));
        return payment;
    }

    private static Map<String, Object> entry(
            String direction,
            boolean reversal,
            String endToEndId,
            String amount,
            String entryReference,
            String servicerReference) {
        Map<String, Object> entry = new HashMap<>();
        entry.put("creditDebit", direction);
        entry.put("reversal", reversal);
        entry.put("amount", new BigDecimal(amount));
        entry.put("currency", "EUR");
        if (endToEndId != null) {
            entry.put("endToEndId", endToEndId);
        }
        if (entryReference != null) {
            entry.put("entryReference", entryReference);
        }
        if (servicerReference != null) {
            entry.put("accountServicerReference", servicerReference);
        }
        return entry;
    }
}
