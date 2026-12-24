/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.example;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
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
    public void execute(DelegateExecution execution) {
        String orderNumber = (String) execution.getVariable("orderNumber");
        Map<String, Object> customer = json(execution.getVariable("customer"), new TypeReference<>() {}, "customer");
        List<Map<String, Object>> orderLines =
                json(execution.getVariable("orderLines"), new TypeReference<>() {}, "orderLines");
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
        invoice.put("issueDate", requiredDate(execution, "invoiceDate"));
        // the due date is optional: without one the key is absent (a null would be the text "null")
        Object dueDate = execution.getVariable("dueDate");
        if (dueDate != null) {
            invoice.put("dueDate", String.valueOf(dueDate));
        }
        invoice.put("currency", "EUR");
        Map<String, Object> buyer = new LinkedHashMap<>(customer);
        // a public sector customer has a buyer reference (the Leitweg-ID); the process routes on its presence
        Object buyerReference = buyer.remove("buyerReference");
        if (buyerReference != null) {
            invoice.put("buyerReference", buyerReference);
        }
        invoice.put("seller", seller());
        invoice.put("buyer", buyer);
        invoice.put("payment", Map.of("iban", "DE02120300000000202051", "accountName", "Muster Software GmbH"));
        invoice.put("lines", lines);
        execution.setVariable("invoiceData", invoice);
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * An order variable as a map or list, or as a JSON string: started over REST the variable is easiest to give as
     * a JSON string (type {@code String}), started from Java it is a map or a list. Anything else, or JSON that does
     * not have the shape, fails naming the variable and never quoting its value.
     */
    @SuppressWarnings("unchecked")
    private static <T> T json(Object value, TypeReference<T> type, String name) {
        if (value instanceof String text) {
            try {
                return JSON.readValue(text, type);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(
                        "The order variable " + name + " is a string that is not JSON of the expected shape");
            }
        }
        return (T) value;
    }

    private static String requiredDate(DelegateExecution execution, String name) {
        Object value = execution.getVariable(name);
        if (value == null) {
            throw new IllegalStateException("The order needs the variable " + name + " (a date such as 2026-03-15)");
        }
        return String.valueOf(value);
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
