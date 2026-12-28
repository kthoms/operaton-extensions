/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.einvoice.Samples;
import io.github.kthoms.operaton.connector.einvoice.internal.Documents;
import io.github.kthoms.operaton.connector.einvoice.operation.EInvoiceAction;
import io.github.kthoms.operaton.connector.einvoice.operation.EInvoiceOperation;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * The class "a value of the document or of the caller is echoed into a message". Messages are stored with the job,
 * shown in Cockpit, written to the log and (as the message of a BPMN error) stored in a string variable that has a
 * length limit, so no message, finding location or error may carry a value, and none may be long. The test poisons
 * every text and every attribute of three invoices (a UBL and two CII, one of them from another producer) one at a
 * time with a long multi-line value, and sends every key and parameter of the create path through the same check, so a
 * rule or reader path that is added later and echoes a value is caught without a test of its own.
 */
class HostileValuesTest {

    private static final String MARKER = "HOSTILE-7f3a-VALUE";
    private static final String HOSTILE = MARKER + "\nforged log line\r\n" + "x".repeat(3000);
    private static final int MAX_MESSAGE_LENGTH = 1500;

    private final EInvoiceService service = EInvoiceService.withDefaults();

    // ---------------------------------------------------------------- what counts as clean

    private static void assertClean(String text, String where) {
        assertThat(text).as(where).isNotNull().doesNotContain(MARKER).doesNotContain("forged log line");
        assertThat(text.length()).as(where + " length").isLessThanOrEqualTo(MAX_MESSAGE_LENGTH);
        assertThat(text).as(where + " has no line break").doesNotContain("\n").doesNotContain("\r");
    }

    private static void assertClean(Throwable thrown, String where) {
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            assertClean(
                    t.getMessage() == null ? "" : t.getMessage(),
                    where + " " + t.getClass().getSimpleName());
        }
    }

    private static void assertClean(List<Finding> findings, String where) {
        for (Finding f : findings) {
            assertClean(f.message(), where + " message of " + f.rule());
            assertClean(f.location(), where + " location of " + f.rule());
            assertClean(f.rule(), where + " rule");
        }
    }

    // ---------------------------------------------------------------- poisoning a document

    private static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    /** Every attribute (but namespace declarations) and every leaf element with text, in document order. */
    private static List<Node> targets(Document document) {
        List<Node> targets = new ArrayList<>();
        collect(document.getDocumentElement(), targets);
        return targets;
    }

    private static void collect(Element element, List<Node> targets) {
        NamedNodeMap attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Attr attribute = (Attr) attributes.item(i);
            if (!attribute.getName().startsWith("xmlns")) {
                targets.add(attribute);
            }
        }
        boolean leaf = true;
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element nested) {
                leaf = false;
                collect(nested, targets);
            }
        }
        if (leaf && !element.getTextContent().isBlank()) {
            targets.add(element);
        }
    }

    /** The document with the target at {@code index} set to the hostile value, or emptied (removed) when {@code value} is null. */
    private static byte[] mutated(byte[] xml, int index, String value) throws Exception {
        Document document = parse(xml);
        Node target = targets(document).get(index);
        if (target instanceof Attr attribute) {
            if (value == null) {
                attribute.getOwnerElement().removeAttributeNode(attribute);
            } else {
                attribute.setValue(value);
            }
        } else {
            target.setTextContent(value == null ? "" : value);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TransformerFactory.newInstance().newTransformer().transform(new DOMSource(document), new StreamResult(out));
        return out.toByteArray();
    }

    private static byte[] poisoned(byte[] xml, int index) throws Exception {
        return mutated(xml, index, HOSTILE);
    }

    private void everyPathIsClean(String name, byte[] xml) throws Exception {
        int count = targets(parse(xml)).size();
        assertThat(count).as("the %s has values to poison", name).isGreaterThan(20);
        for (int i = 0; i < count; i++) {
            byte[] hostile = poisoned(xml, i);
            String where = name + " target " + i;

            // a value that is missing is a finding (or a data error), never a crash of the reader or a rule
            byte[] emptied = mutated(xml, i, null);
            try {
                assertClean(service.validate(emptied).findings(), where + " emptied");
                service.parse(emptied);
            } catch (EInvoiceOperationException e) {
                assertClean(e, where + " emptied parse");
            }

            // VALIDATE: findings (and the SYNTAX-1 of an unreadable document)
            assertClean(service.validate(hostile).findings(), where + " validate");

            // PARSE: the exception of a value that cannot be read
            try {
                service.parse(hostile);
            } catch (EInvoiceOperationException e) {
                assertClean(e, where + " parse");
            }

            // VALIDATE with failOnInvalid, with and without a BPMN error code: the summary and the error message
            Map<String, Object> parameters = new LinkedHashMap<>();
            parameters.put("operation", "VALIDATE");
            parameters.put("document", hostile);
            parameters.put("failOnInvalid", true);
            try {
                EInvoiceAction.execute(service, parameters, null);
            } catch (EInvoiceOperationException e) {
                assertClean(e, where + " failOnInvalid");
            }
            parameters.put("bpmnErrorCode", "INVOICE_INVALID");
            try {
                EInvoiceAction.execute(service, parameters, null);
            } catch (BpmnError e) {
                assertClean(e, where + " BpmnError");
            }
        }
    }

    @Test
    void everyTextAndAttributeOfAUblInvoiceIsKeptOutOfEveryMessage() throws Exception {
        everyPathIsClean("UBL invoice", Samples.fixture("xrechnung-ubl.xml"));
    }

    @Test
    void everyTextAndAttributeOfACiiInvoiceFromAnotherProducerIsKeptOutOfEveryMessage() throws Exception {
        everyPathIsClean("Mustang CII invoice", Samples.fixture("mustang-cii-en16931.xml"));
    }

    @Test
    void everyTextAndAttributeOfTheXmlInsideAZugferdPdfWithAChargeIsKeptOutOfEveryMessage() throws Exception {
        // a document level charge (SpecifiedTradeAllowanceCharge with its reason) in CII
        everyPathIsClean(
                "ZUGFeRD XML with a charge",
                service.parse(Samples.fixture("mustang-zugferd.pdf")).xml());
    }

    /**
     * A UBL credit note (CreditedQuantity, the due date under PaymentMeans) with a document level allowance and
     * charge and a tax category that carries an exemption reason and its code: the paths of the reader that the other
     * fixtures do not reach.
     */
    private static byte[] ublCreditNoteWithAllowanceChargeAndExemption() {
        String xml = new String(Samples.fixture("xrechnung-ubl.xml"), StandardCharsets.UTF_8)
                .replace(
                        "urn:oasis:names:specification:ubl:schema:xsd:Invoice-2",
                        "urn:oasis:names:specification:ubl:schema:xsd:CreditNote-2")
                .replace("ubl:Invoice", "ubl:CreditNote")
                .replace("<cbc:DueDate>2026-04-15</cbc:DueDate>\n", "")
                .replace(
                        "<cbc:InvoiceTypeCode>380</cbc:InvoiceTypeCode>",
                        "<cbc:CreditNoteTypeCode>381</cbc:CreditNoteTypeCode>")
                .replace(
                        "<cbc:PaymentMeansCode>58</cbc:PaymentMeansCode>",
                        "<cbc:PaymentMeansCode>58</cbc:PaymentMeansCode><cbc:PaymentDueDate>2026-04-15</cbc:PaymentDueDate>")
                .replace("cac:InvoiceLine", "cac:CreditNoteLine")
                .replace("cbc:InvoicedQuantity", "cbc:CreditedQuantity")
                .replace(
                        "  <cac:TaxTotal>",
                        "  <cac:AllowanceCharge><cbc:ChargeIndicator>false</cbc:ChargeIndicator>"
                                + "<cbc:AllowanceChargeReason>Discount</cbc:AllowanceChargeReason>"
                                + "<cbc:Amount currencyID=\"EUR\">10.00</cbc:Amount>"
                                + "<cac:TaxCategory><cbc:ID>S</cbc:ID><cbc:Percent>19</cbc:Percent><cac:TaxScheme><cbc:ID>VAT</cbc:ID></cac:TaxScheme></cac:TaxCategory></cac:AllowanceCharge>\n"
                                + "  <cac:AllowanceCharge><cbc:ChargeIndicator>true</cbc:ChargeIndicator>"
                                + "<cbc:AllowanceChargeReason>Freight</cbc:AllowanceChargeReason>"
                                + "<cbc:Amount currencyID=\"EUR\">5.00</cbc:Amount>"
                                + "<cac:TaxCategory><cbc:ID>S</cbc:ID><cbc:Percent>19</cbc:Percent><cac:TaxScheme><cbc:ID>VAT</cbc:ID></cac:TaxScheme></cac:TaxCategory></cac:AllowanceCharge>\n"
                                + "  <cac:TaxTotal>")
                .replace(
                        "<cac:TaxCategory>\n        <cbc:ID>S</cbc:ID>\n        <cbc:Percent>19</cbc:Percent>\n        <cac:TaxScheme>",
                        "<cac:TaxCategory>\n        <cbc:ID>E</cbc:ID>\n        <cbc:Percent>0</cbc:Percent>\n"
                                + "        <cbc:TaxExemptionReasonCode>VATEX-EU-132</cbc:TaxExemptionReasonCode>\n"
                                + "        <cbc:TaxExemptionReason>Exempt for a hostile reason</cbc:TaxExemptionReason>\n        <cac:TaxScheme>");
        return xml.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void theCreditNoteFixtureReallyHasTheShapesItIsMeantToReach() {
        EInvoice invoice =
                service.parse(ublCreditNoteWithAllowanceChargeAndExemption()).invoice();

        assertThat(invoice.typeCode()).isEqualTo("381");
        assertThat(invoice.allowancesCharges()).hasSize(2);
        assertThat(invoice.allowancesCharges().get(0).reason()).isEqualTo("Discount");
        assertThat(invoice.vatBreakdown().get(0).exemptionReason()).isEqualTo("Exempt for a hostile reason");
        assertThat(invoice.vatBreakdown().get(0).exemptionReasonCode()).isEqualTo("VATEX-EU-132");
        assertThat(invoice.dueDate()).isEqualTo(java.time.LocalDate.of(2026, 4, 15));
    }

    @Test
    void everyTextAndAttributeOfAUblCreditNoteWithAllowancesChargesAndExemptionReasonsIsKeptOutOfEveryMessage()
            throws Exception {
        everyPathIsClean("UBL credit note", ublCreditNoteWithAllowanceChargeAndExemption());
    }

    @Test
    void everyTextAndAttributeOfACiiInvoiceWrittenByTheConnectorIsKeptOutOfEveryMessage() throws Exception {
        everyPathIsClean(
                "XRechnung CII invoice",
                service.createXml(Samples.invoice(), Profile.XRECHNUNG, true).xml());
    }

    // ---------------------------------------------------------------- the create path

    @SuppressWarnings("unchecked")
    private static void leafPaths(Object node, List<Object> path, List<List<Object>> out) {
        if (node instanceof Map<?, ?> map) {
            for (Object key : map.keySet()) {
                List<Object> next = new ArrayList<>(path);
                next.add(key);
                leafPaths(map.get(key), next, out);
            }
        } else if (node instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) {
                List<Object> next = new ArrayList<>(path);
                next.add(i);
                leafPaths(list.get(i), next, out);
            }
        } else {
            out.add(path);
        }
    }

    /** A deep copy of the sample with the value at {@code path} replaced by {@code value}. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> withValueAt(Map<String, Object> sample, List<Object> path, Object value) {
        Map<String, Object> copy = (Map<String, Object>) copyOf(sample);
        Object parent = copy;
        for (int i = 0; i < path.size() - 1; i++) {
            Object key = path.get(i);
            parent = parent instanceof Map<?, ?> map
                    ? ((Map<Object, Object>) map).get(key)
                    : ((List<Object>) parent).get((Integer) key);
        }
        Object last = path.get(path.size() - 1);
        if (parent instanceof Map<?, ?> map) {
            ((Map<Object, Object>) map).put(last, value);
        } else {
            ((List<Object>) parent).set((Integer) last, value);
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static Object copyOf(Object node) {
        if (node instanceof Map<?, ?> map) {
            Map<Object, Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put(k, copyOf(v)));
            return copy;
        }
        if (node instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            list.forEach(v -> copy.add(copyOf(v)));
            return copy;
        }
        return node;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> mapsOf(Map<String, Object> sample) {
        List<Map<String, Object>> maps = new ArrayList<>();
        maps.add(sample);
        maps.add((Map<String, Object>) sample.get("seller"));
        maps.add((Map<String, Object>) sample.get("buyer"));
        maps.add((Map<String, Object>) sample.get("payment"));
        maps.add(((List<Map<String, Object>>) sample.get("lines")).get(0));
        return maps;
    }

    @Test
    void everyValueOfTheCreateInputIsKeptOutOfEveryMessage() {
        Map<String, Object> sample = Samples.invoice();
        List<List<Object>> paths = new ArrayList<>();
        leafPaths(sample, new ArrayList<>(), paths);
        assertThat(paths).hasSizeGreaterThan(30);
        for (List<Object> path : paths) {
            Map<String, Object> input = withValueAt(sample, path, HOSTILE);
            try {
                EInvoiceService.Created created = service.createXml(input, Profile.XRECHNUNG, true);
                assertClean(created.findings(), "create " + path);
            } catch (EInvoiceOperationException e) {
                assertClean(e, "create " + path);
            }
        }
    }

    @Test
    void everyUnknownKeyOfTheCreateInputIsNamedOnlyWhenItIsAShortIdentifier() {
        Map<String, Object> sample = Samples.invoice();
        for (int level = 0; level < mapsOf(sample).size(); level++) {
            Map<String, Object> input = (Map<String, Object>) copyOf(sample);
            mapsOf(input).get(level).put(HOSTILE, "x");
            try {
                service.createXml(input, Profile.XRECHNUNG, true);
                throw new AssertionError("an unknown key must be refused, level " + level);
            } catch (EInvoiceOperationException e) {
                assertClean(e, "unknown key at level " + level);
            }
        }
    }

    // ---------------------------------------------------------------- parameters

    @Test
    void everyParameterValueAndNameIsKeptOutOfEveryMessage() {
        String ubl = new String(Samples.fixture("xrechnung-ubl.xml"), java.nio.charset.StandardCharsets.UTF_8);
        List<Map<String, Object>> calls = new ArrayList<>();
        calls.add(Map.of("operation", HOSTILE));
        calls.add(Map.of(HOSTILE, "x", "operation", "PARSE"));
        calls.add(Map.of("operation", "PARSE", "document", ubl.getBytes(), HOSTILE, "x"));
        calls.add(Map.of("operation", "CREATE_XML", "invoice", Samples.invoice(), "profile", HOSTILE));
        calls.add(Map.of(
                "operation", "CREATE_XML", "invoice", Samples.invoice(), "profile", "XRECHNUNG", "version", HOSTILE));
        calls.add(Map.of(
                "operation", "CREATE_XML", "invoice", Samples.invoice(), "profile", "EN16931", "version", "3.0"));
        calls.add(Map.of("operation", "CREATE_XML", "invoice", Samples.invoice(), "fileName", HOSTILE));
        calls.add(Map.of("operation", "CREATE_XML", "invoice", Samples.invoice(), "validate", HOSTILE));
        calls.add(Map.of("operation", "VALIDATE", "document", ubl.getBytes(), "failOnInvalid", HOSTILE));
        calls.add(Map.of("operation", "PARSE", "documentVariable", HOSTILE));
        calls.add(Map.of("operation", "PARSE", "document", HOSTILE));
        calls.add(Map.of("operation", "CREATE_PDF", "invoice", Samples.invoice(), "language", HOSTILE));
        calls.add(Map.of("operation", "CREATE_PDF", "invoice", Samples.invoice(), "pdf", HOSTILE.getBytes()));
        calls.add(Map.of("operation", "CREATE_XML", "invoice", HOSTILE));
        calls.add(Map.of("operation", "CREATE_XML", "invoice", Map.of("number", HOSTILE)));
        for (Map<String, Object> call : calls) {
            try {
                EInvoiceAction.execute(service, new LinkedHashMap<>(call), null);
            } catch (EInvoiceOperationException e) {
                assertClean(e, "call " + call.keySet());
            }
        }
        for (Runnable parse : List.<Runnable>of(
                () -> EInvoiceOperation.parse(HOSTILE),
                () -> Profile.parse(HOSTILE),
                () -> Documents.bytes(HOSTILE, null, 10),
                () -> Documents.bytes(HOSTILE, "a string", 10),
                () -> Documents.bytes(HOSTILE, new byte[11], 10))) {
            try {
                parse.run();
                throw new AssertionError("must be refused");
            } catch (EInvoiceOperationException e) {
                assertClean(e, "helper");
            }
        }
    }

    @Test
    void aNameThatIsAShortIdentifierIsStillNamedSoTheMessageHelps() {
        assertThat(EInvoiceOperationException.name("documentVariable")).isEqualTo("documentVariable");
        assertThat(EInvoiceOperationException.name("a b")).doesNotContain("a b");
        assertThat(EInvoiceOperationException.name("x".repeat(101))).doesNotContain("xxxxx");
        assertThat(EInvoiceOperationException.name("")).doesNotContain("''");
        assertThat(EInvoiceOperationException.name(null)).isEqualTo("(null)");
    }
}
