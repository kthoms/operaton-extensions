/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.example;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Collects the invoices that are due at month end and prepares the parameters of the payment file: the run id, the
 * paying account and the payments. A real application reads its accounts payable system here; the demo data are
 * fictitious parties with published test IBANs. Stateless, so thread-safe.
 */
@Component("openInvoices")
public class OpenInvoices implements JavaDelegate {

    static final String DEBTOR_IBAN = "DE89370400440532013000";

    @Override
    public void execute(DelegateExecution execution) {
        List<Object> payments = new ArrayList<>();
        payments.add(payment("INV-2026-1001", "1250.00", "Alpina Werkzeuge GmbH", "FR1420041010050500013M02606"));
        payments.add(payment("INV-2026-1002", "99.90", "Dijkstra Supplies B.V.", "NL91ABNA0417164300"));
        payments.add(payment("INV-2026-1003", "100.00", "Nordlicht Verpackung KG", "GB82WEST12345698765432"));
        payments.add(payment("INV-2026-1004", "200.00", "Sonnenfeld Logistik AG", "ES9121000418450200051332"));
        payments.add(payment("INV-2026-1005", "480.25", "Kleinschmidt Reinigung", "IT60X0542811101000000123456"));

        Map<String, Object> debtor = new LinkedHashMap<>();
        debtor.put("name", "Brandt Maschinenbau GmbH");
        debtor.put("iban", DEBTOR_IBAN);
        debtor.put("bic", "COBADEFFXXX");

        execution.setVariable("runId", "RUN-2026-12");
        execution.setVariable("debtor", debtor);
        execution.setVariable("executionDate", "2026-12-29");
        execution.setVariable("payments", payments);
    }

    private static Map<String, Object> payment(String endToEndId, String amount, String name, String iban) {
        Map<String, Object> payment = new LinkedHashMap<>();
        payment.put("endToEndId", endToEndId);
        payment.put("amount", new BigDecimal(amount));
        payment.put("creditorName", name);
        payment.put("creditorIban", iban);
        payment.put("remittanceInfo", "Invoice " + endToEndId.substring(endToEndId.lastIndexOf('-') + 1));
        return payment;
    }
}
