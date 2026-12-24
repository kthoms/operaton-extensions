/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.example;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Builds the invoice data of an order for the {@code e-invoice} connector: the seller is the example company, the
 * buyer and the lines come from the process variables of the order. A real application reads them from its ERP.
 */
@Component("billingData")
public class BillingData implements JavaDelegate {

    @Override
    @SuppressWarnings("unchecked")
    public void execute(DelegateExecution execution) {
        String orderNumber = (String) execution.getVariable("orderNumber");
        Map<String, Object> customer = (Map<String, Object>) execution.getVariable("customer");
        List<Map<String, Object>> orderLines = (List<Map<String, Object>>) execution.getVariable("orderLines");
        if (orderNumber == null || customer == null || orderLines == null) {
            throw new IllegalStateException("The order needs the variables orderNumber, customer and orderLines");
        }
        List<Object> lines = new ArrayList<>();
        for (Map<String, Object> orderLine : orderLines) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("name", orderLine.get("product"));
            line.put("quantity", new BigDecimal(String.valueOf(orderLine.get("quantity"))));
            line.put("unitPrice", String.valueOf(orderLine.get("price")));
            line.put("vatRate", new BigDecimal(String.valueOf(orderLine.get("vatRate"))));
            lines.add(line);
        }
        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("number", "RE-" + orderNumber);
        invoice.put("issueDate", String.valueOf(execution.getVariable("invoiceDate")));
        invoice.put("dueDate", String.valueOf(execution.getVariable("dueDate")));
        invoice.put("currency", "EUR");
        Map<String, Object> buyer = new LinkedHashMap<>(customer);
        invoice.put("buyerReference", buyer.remove("buyerReference"));
        invoice.put("seller", seller());
        invoice.put("buyer", buyer);
        invoice.put("payment", Map.of("iban", "DE02120300000000202051", "accountName", "Muster Software GmbH"));
        invoice.put("lines", lines);
        execution.setVariable("invoiceData", invoice);
    }

    private static Map<String, Object> seller() {
        Map<String, Object> seller = new LinkedHashMap<>();
        seller.put("name", "Muster Software GmbH");
        seller.put("street", "Beispielweg 1");
        seller.put("postalCode", "50667");
        seller.put("city", "Köln");
        seller.put("country", "DE");
        seller.put("vatId", "DE123456789");
        seller.put("endpointId", "billing@muster-software.example");
        seller.put("contactName", "Erika Beispiel");
        seller.put("contactPhone", "+49 221 555 0100");
        seller.put("contactEmail", "billing@muster-software.example");
        return seller;
    }
}
