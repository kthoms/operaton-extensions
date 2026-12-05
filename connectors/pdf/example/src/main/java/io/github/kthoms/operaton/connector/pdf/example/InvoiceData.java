/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.example;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Builds the template data of the invoice from the order variables. The PDF connector takes a plain map (strings,
 * numbers, lists, maps); a bean method keeps the BPMN free of expression gymnastics. Stateless and
 * thread-safe.
 */
@Component("invoiceData")
public class InvoiceData {

    static final BigDecimal VAT_RATE = new BigDecimal("0.19");

    /** The data of the {@code invoice} template for one order. */
    public Map<String, Object> forOrder(
            String orderId, String customer, String product, Number quantity, Number unitPrice) {
        BigDecimal price = new BigDecimal(unitPrice.toString());
        BigDecimal net = price.multiply(new BigDecimal(quantity.toString()));
        BigDecimal vat = net.multiply(VAT_RATE).setScale(2, RoundingMode.HALF_UP);

        Map<String, Object> data = new HashMap<>();
        data.put("orderId", orderId);
        data.put("customer", customer);
        data.put("date", LocalDate.now().toString());
        data.put(
                "lines",
                List.of(Map.of(
                        "description", product,
                        "quantity", quantity.toString(),
                        "unitPrice", money(price),
                        "amount", money(net))));
        data.put("net", money(net));
        data.put("vat", money(vat));
        data.put("total", money(net.add(vat)));
        return data;
    }

    private static String money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString() + " EUR";
    }
}
