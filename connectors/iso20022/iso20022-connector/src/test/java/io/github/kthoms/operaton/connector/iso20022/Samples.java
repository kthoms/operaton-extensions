/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/** Fixtures and valid inputs shared by the tests (fictitious parties; the IBANs are published test numbers). */
public final class Samples {

    public static final String DEBTOR_IBAN = "DE89370400440532013000";

    private Samples() {}

    public static byte[] fixture(String name) {
        try (InputStream in = Samples.class.getResourceAsStream("/fixtures/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing fixture " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    public static Map<String, Object> payment(String endToEndId, String amount, String name, String iban) {
        return map(
                "endToEndId",
                endToEndId,
                "amount",
                new BigDecimal(amount),
                "creditorName",
                name,
                "creditorIban",
                iban,
                "remittanceInfo",
                "Invoice " + endToEndId);
    }

    /** A valid payment run of the month-end example: four payments to four creditors. */
    public static Map<String, Object> creditTransfer() {
        List<Object> payments = new ArrayList<>();
        payments.add(payment("INV-2026-1001", "1250.00", "Alpina Werkzeuge GmbH", "FR1420041010050500013M02606"));
        payments.add(payment("INV-2026-1002", "99.90", "Dijkstra Supplies B.V.", "NL91ABNA0417164300"));
        payments.add(payment("INV-2026-1003", "100", "Nordlicht Verpackung KG", "GB82WEST12345698765432"));
        payments.add(payment("INV-2026-1004", "200.00", "Sonnenfeld Logistik AG", "ES9121000418450200051332"));
        return map(
                "messageId", "RUN-2026-12",
                "creationDateTime", "2026-12-28T09:30:00",
                "debtor", map("name", "Brandt Maschinenbau GmbH", "iban", DEBTOR_IBAN, "bic", "COBADEFFXXX"),
                "requestedExecutionDate", "2026-12-29",
                "payments", payments);
    }

    /** A valid direct debit collection with one collection. */
    public static Map<String, Object> directDebit() {
        List<Object> collections = new ArrayList<>();
        collections.add(map(
                "endToEndId", "DD-2026-0042",
                "amount", "180.00",
                "debtorName", "Lena Hofmann",
                "debtorIban", "NL91ABNA0417164300",
                "mandateId", "MANDATE-0042",
                "mandateSignatureDate", "2025-11-03",
                "remittanceInfo", "Membership 2027"));
        return map(
                "messageId", "DD-RUN-2027-01",
                "creationDateTime", "2026-12-28T09:30:00",
                "creditor",
                        map(
                                "name",
                                "Sportverein Elbe e.V.",
                                "iban",
                                DEBTOR_IBAN,
                                "bic",
                                "COBADEFFXXX",
                                "creditorId",
                                "DE98ZZZ09999999999"),
                "requestedCollectionDate", "2027-01-04",
                "sequenceType", "RCUR",
                "collections", collections);
    }

    public static Document xml(byte[] bytes) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return factory.newDocumentBuilder()
                    .parse(new InputSource(new StringReader(new String(bytes, StandardCharsets.UTF_8))));
        } catch (Exception e) {
            throw new IllegalStateException("not well-formed: " + e.getMessage(), e);
        }
    }

    /** The text of the nodes an XPath selects, with namespaces ignored: write {@code //*[local-name()='MsgId']} as {@code //MsgId}. */
    public static List<String> texts(Document document, String path) {
        try {
            String expression = path.replaceAll("(?<=/)([A-Za-z]+)(?=/|\\[|$|@)", "*[local-name()='$1']");
            NodeList nodes = (NodeList)
                    XPathFactory.newInstance().newXPath().evaluate(expression, document, XPathConstants.NODESET);
            List<String> result = new ArrayList<>();
            for (int i = 0; i < nodes.getLength(); i++) {
                result.add(nodes.item(i).getTextContent());
            }
            return result;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String text(Document document, String path) {
        List<String> texts = texts(document, path);
        if (texts.size() != 1) {
            throw new IllegalStateException("%s selects %d nodes".formatted(path, texts.size()));
        }
        return texts.get(0);
    }
}
