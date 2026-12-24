/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.example;

import com.fasterxml.jackson.core.JsonProcessingException;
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
        Map<String, Object> customer = map(execution.getVariable("customer"), "customer");
        List<Map<String, Object>> orderLines = listOfMaps(execution.getVariable("orderLines"), "orderLines");
        if (orderNumber == null || customer == null || orderLines == null) {
            throw new IllegalStateException("The order needs the variables orderNumber, customer and orderLines");
        }
        List<Object> lines = new ArrayList<>();
        int index = 0;
        for (Map<String, Object> orderLine : orderLines) {
            index++;
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("name", orderLine.get("product"));
            line.put("quantity", number(orderLine, "quantity", index));
            line.put("unitPrice", number(orderLine, "price", index).toPlainString());
            line.put("vatRate", number(orderLine, "vatRate", index));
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
     * An order variable as the value it is, or parsed when it is a JSON string: started over REST the variable is
     * easiest to give as a JSON string (type {@code String}), started from Java it is a map or a list.
     */
    private static Object parsed(Object value, String name) {
        if (value instanceof String text) {
            try {
                return JSON.readValue(text, Object.class);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(
                        "The order variable " + name + " is a string that is not JSON of the expected shape");
            }
        }
        return value;
    }

    /** A map, or JSON of a map; null stays null (the caller names the missing variable). Never quotes a value. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value, String name) {
        Object parsed = parsed(value, name);
        if (parsed == null || parsed instanceof Map<?, ?>) {
            return (Map<String, Object>) parsed;
        }
        throw wrongShape(name, "a map", parsed);
    }

    /** A list of maps, or JSON of one; null stays null. Never quotes a value. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOfMaps(Object value, String name) {
        Object parsed = parsed(value, name);
        if (parsed == null) {
            return null;
        }
        if (parsed instanceof List<?> list && list.stream().allMatch(Map.class::isInstance)) {
            return (List<Map<String, Object>>) parsed;
        }
        throw wrongShape(name, "a list of maps", parsed);
    }

    private static IllegalStateException wrongShape(String name, String expected, Object got) {
        return new IllegalStateException("The order variable " + name + " must be a JSON string or " + expected
                + ", got " + got.getClass().getSimpleName());
    }

    /** A number of an order line, given as a number or as text; the message names the key and the line, no value. */
    private static BigDecimal number(Map<String, Object> line, String key, int index) {
        Object value = line.get(key);
        if (value == null) {
            throw new IllegalStateException("Order line " + index + " has no '" + key + "'");
        }
        try {
            return new BigDecimal(value.toString().strip());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Order line " + index + " has a '" + key + "' that is not a number");
        }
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
