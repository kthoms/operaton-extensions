/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.example;

import java.math.BigDecimal;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * "Summarize transactions": turns the transaction list into the two figures the clerk decides on, so that the list
 * itself is never stored. It runs in the transaction of "Read transactions" and reads the list from the transient
 * variable {@code transactions} (counterparty names, descriptions and references are personal data); it stores
 * {@code bookedIncoming} and {@code bookedOutgoing}: the sums of the booked credits and of the booked debits (as a
 * positive amount), exact decimal strings in the account's {@code currency}. A transaction in another currency fails
 * the task instead of being added to a wrong sum.
 */
@Component("transactionSummary")
public class TransactionSummary implements JavaDelegate {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public void execute(DelegateExecution execution) {
        if (!(execution.getVariable("transactions") instanceof String list)) {
            throw new IllegalStateException("no transaction list in this transaction: map the result 'transactions' of"
                    + " 'Read transactions' to the transient variable 'transactions'");
        }
        if (!(execution.getVariable("currency") instanceof String currency)) {
            throw new IllegalStateException("no account currency: 'Read balances' sets the variable 'currency'");
        }
        JsonNode transactions = JSON.readTree(list);
        if (!transactions.isArray()) {
            throw new IllegalStateException("the transaction list is not a JSON array");
        }
        BigDecimal incoming = BigDecimal.ZERO;
        BigDecimal outgoing = BigDecimal.ZERO;
        for (JsonNode transaction : transactions) {
            if (!"BOOKED".equals(text(transaction, "status"))) {
                continue; // a pending transaction can still change or disappear
            }
            if (!currency.equals(text(transaction, "currency"))) {
                // the values are not quoted: the message is stored with the incident
                throw new IllegalStateException(
                        "a booked transaction is not in the account currency; this summary adds one currency only");
            }
            BigDecimal amount = new BigDecimal(text(transaction, "amount"));
            if (amount.signum() >= 0) {
                incoming = incoming.add(amount);
            } else {
                outgoing = outgoing.add(amount.negate());
            }
        }
        execution.setVariable("bookedIncoming", incoming.toPlainString());
        execution.setVariable("bookedOutgoing", outgoing.toPlainString());
    }

    private static String text(JsonNode transaction, String field) {
        JsonNode value = transaction.get(field);
        if (value == null || value.isNull()) {
            throw new IllegalStateException("a transaction has no '" + field + "'");
        }
        return value.asString();
    }
}
