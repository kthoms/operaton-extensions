/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Invoice data and fixtures of the tests; everything here is made up for this repository. */
public final class Samples {

    private Samples() {}

    /** The bytes of a test resource under {@code fixtures/}. */
    public static byte[] fixture(String name) {
        try (InputStream in = Samples.class.getResourceAsStream("/fixtures/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing test fixture " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("cannot read test fixture " + name, e);
        }
    }

    /** A complete invoice for a public sector customer: two lines at 19 % and one at 7 %, a payment account. */
    public static Map<String, Object> invoice() {
        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("number", "RE-2026-0042");
        invoice.put("issueDate", "2026-03-15");
        invoice.put("dueDate", "2026-04-14");
        invoice.put("deliveryDate", "2026-03-10");
        invoice.put("currency", "EUR");
        invoice.put("buyerReference", "04011000-12345-34");
        invoice.put("seller", seller());
        invoice.put("buyer", buyer());
        Map<String, Object> payment = new LinkedHashMap<>();
        payment.put("iban", "DE02120300000000202051");
        payment.put("bic", "BYLADEM1001");
        payment.put("accountName", "Muster Software GmbH");
        invoice.put("payment", payment);
        List<Object> lines = new ArrayList<>();
        lines.add(line("Consulting day", "8", "C62", "1000.00", "19"));
        lines.add(line("Licence, annual", "3", "C62", "249.90", "19"));
        lines.add(line("Handbook", "10", "C62", "12.50", "7"));
        invoice.put("lines", lines);
        return invoice;
    }

    public static Map<String, Object> seller() {
        Map<String, Object> seller = new LinkedHashMap<>();
        seller.put("name", "Muster Software GmbH");
        seller.put("street", "Beispielweg 1");
        seller.put("postalCode", "50667");
        seller.put("city", "Köln");
        seller.put("country", "DE");
        seller.put("vatId", "DE123456789");
        seller.put("legalId", "HRB 12345");
        seller.put("endpointId", "billing@muster-software.example");
        seller.put("contactName", "Erika Beispiel");
        seller.put("contactPhone", "+49 221 555 0100");
        seller.put("contactEmail", "billing@muster-software.example");
        return seller;
    }

    public static Map<String, Object> buyer() {
        Map<String, Object> buyer = new LinkedHashMap<>();
        buyer.put("name", "Stadtverwaltung Beispielstadt");
        buyer.put("street", "Rathausplatz 2");
        buyer.put("postalCode", "10115");
        buyer.put("city", "Berlin");
        buyer.put("country", "DE");
        buyer.put("endpointId", "rechnung@beispielstadt.example");
        return buyer;
    }

    public static Map<String, Object> line(String name, String quantity, String unit, String price, String vatRate) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("name", name);
        line.put("quantity", new BigDecimal(quantity));
        line.put("unit", unit);
        line.put("unitPrice", price);
        line.put("vatRate", new BigDecimal(vatRate));
        return line;
    }
}
