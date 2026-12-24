/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.einvoice.Samples;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CreateXmlTest {

    private final EInvoiceService service = EInvoiceService.withDefaults();

    @Test
    void anXRechnungIsWrittenAndReadsBackWithComputedTotals() {
        EInvoiceService.Created created = service.createXml(Samples.invoice(), Profile.XRECHNUNG, true);

        EInvoice invoice = created.invoice();
        assertThat(created.findings()).as("no error and no warning").isEmpty();
        assertThat(invoice.number()).isEqualTo("RE-2026-0042");
        assertThat(invoice.totals().lineTotal()).isEqualByComparingTo("8874.70");
        assertThat(invoice.totals().taxTotal()).isEqualByComparingTo("1671.19");
        assertThat(invoice.totals().grandTotal()).isEqualByComparingTo("10545.89");
        assertThat(invoice.vatBreakdown()).hasSize(2);
        assertThat(new String(created.xml(), StandardCharsets.UTF_8))
                .contains("urn:xeinkauf.de:kosit:xrechnung_3.0", "<ram:ID>RE-2026-0042</ram:ID>");
    }

    @Test
    void theWrittenXmlParsesAndValidatesAsXRechnung() {
        byte[] xml =
                service.createXml(Samples.invoice(), Profile.XRECHNUNG, true).xml();

        EInvoiceService.Parsed parsed = service.parse(xml);
        assertThat(parsed.format()).isEqualTo("XML");
        assertThat(parsed.syntax()).isEqualTo(Syntax.CII);
        assertThat(parsed.profile()).isEqualTo(Profile.XRECHNUNG);
        assertThat(service.validate(xml).valid()).isTrue();
    }

    @Test
    void everyCreatableProfileWritesItsOwnGuideline() {
        for (Profile profile : List.of(Profile.BASIC, Profile.EN16931, Profile.EXTENDED, Profile.XRECHNUNG)) {
            Map<String, Object> input = Samples.invoice();
            if (profile == Profile.BASIC) {
                // BASIC has no place for the BIC (see everyKeyOfTheInputIsWrittenOrTheCallFailsNamingTheKey...)
                ((Map<?, ?>) input.get("payment")).remove("bic");
            }
            byte[] xml = service.createXml(input, profile, true).xml();
            assertThat(service.parse(xml).profile()).as(profile.name()).isEqualTo(profile);
        }
    }

    @Test
    void profilesWithoutLinesCannotBeCreated() {
        for (Profile profile : List.of(Profile.MINIMUM, Profile.BASIC_WL, Profile.UNKNOWN)) {
            assertThatThrownBy(() -> service.createXml(Samples.invoice(), profile, true))
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessageContaining("cannot be created");
        }
    }

    @Test
    void amountsKeepTheirDecimalsAndNeverGoThroughDouble() {
        Map<String, Object> input = Samples.invoice();
        List<Object> lines = new ArrayList<>();
        lines.add(Samples.line("Fine thread", "1000", "C62", "0.0125", "19"));
        input.put("lines", lines);

        EInvoice invoice = service.createXml(input, Profile.EN16931, true).invoice();

        assertThat(invoice.lines().get(0).unitPrice()).isEqualByComparingTo("0.0125");
        assertThat(invoice.totals().lineTotal()).isEqualByComparingTo("12.50");
        assertThat(invoice.totals().taxTotal()).isEqualByComparingTo("2.38");
    }

    @Test
    void aDoubleAmountIsRejected() {
        Map<String, Object> input = Samples.invoice();
        Map<String, Object> line = new LinkedHashMap<>(Samples.line("Item", "1", "C62", "1", "19"));
        line.put("unitPrice", 0.1d);
        input.put("lines", List.of(line));

        assertThatThrownBy(() -> service.createXml(input, Profile.EN16931, true))
                .isInstanceOf(EInvoiceOperationException.class)
                .hasMessageContaining("unitPrice");
    }

    @Test
    void anUnknownOrDerivedKeyIsRejected() {
        Map<String, Object> input = Samples.invoice();
        input.put("totals", Map.of());
        assertThatThrownBy(() -> service.createXml(input, Profile.EN16931, true))
                .isInstanceOf(EInvoiceOperationException.class)
                .hasMessageContaining("totals");

        Map<String, Object> misspelled = Samples.invoice();
        misspelled.put("curency", "EUR");
        assertThatThrownBy(() -> service.createXml(misspelled, Profile.EN16931, true))
                .isInstanceOf(EInvoiceOperationException.class)
                .hasMessageContaining("curency");
    }

    @Test
    void aMissingMandatoryFieldIsADataErrorNamingTheRuleButNotTheValues() {
        Map<String, Object> input = Samples.invoice();
        Map<String, Object> buyer = new LinkedHashMap<>(Samples.buyer());
        buyer.remove("city");
        input.put("buyer", buyer);

        assertThatThrownBy(() -> service.createXml(input, Profile.XRECHNUNG, true))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("BR-DE-8")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("Rathausplatz"));
    }

    @Test
    void withValidateFalseABrokenInvoiceIsReturnedWithItsFindings() {
        Map<String, Object> input = Samples.invoice();
        input.remove("buyerReference");

        EInvoiceService.Created created = service.createXml(input, Profile.XRECHNUNG, false);

        assertThat(created.findings()).anyMatch(f -> f.isError() && f.rule().equals("BR-DE-15"));
    }

    @Test
    void theBuyerReferenceOrderOfLinesAndTheLineCountSurvive() {
        EInvoice invoice =
                service.createXml(Samples.invoice(), Profile.XRECHNUNG, true).invoice();
        assertThat(invoice.lines())
                .extracting(EInvoice.Line::name)
                .containsExactly("Consulting day", "Licence, annual", "Handbook");
        assertThat(invoice.buyerReference()).isEqualTo("04011000-12345-34");
        assertThat(invoice.lines().get(2).lineTotal()).isEqualByComparingTo(new BigDecimal("125.00"));
    }

    @Test
    void moreLinesThanTheLimitAreRefused() {
        EInvoiceService small =
                new EInvoiceService(new Settings(Settings.DEFAULT_MAX_DOCUMENT_BYTES, 32, 1_000_000, 2));
        assertThatThrownBy(() -> small.createXml(Samples.invoice(), Profile.EN16931, true))
                .hasMessageContaining("maxLines");
    }

    /** Every key the mapper accepts, set on seller and buyer, payment, lines and the invoice. */
    private static Map<String, Object> completeInput() {
        Map<String, Object> invoice = Samples.invoice();
        invoice.put("note", "Thank you for your order");
        invoice.put("paymentTerms", "Net 30 days");
        for (String role : List.of("seller", "buyer")) {
            Map<String, Object> party = new LinkedHashMap<>();
            party.put("name", role + " GmbH");
            party.put("street", "Weg 1");
            party.put("additionalStreet", "Hinterhaus");
            party.put("postalCode", "50667");
            party.put("city", "Koeln");
            party.put("country", "DE");
            party.put("vatId", "DE123456789");
            party.put("taxNumber", "12/345/67890");
            party.put("legalId", "HRB 12345");
            party.put("endpointId", role + "@example.org");
            party.put("endpointScheme", "EM");
            party.put("contactName", "Erika");
            party.put("contactPhone", "+49 221 1");
            party.put("contactEmail", role + "-contact@example.org");
            invoice.put(role, party);
        }
        Map<String, Object> payment = new LinkedHashMap<>();
        payment.put("meansCode", "58");
        payment.put("iban", "DE02120300000000202051");
        payment.put("bic", "BYLADEM1001");
        payment.put("accountName", "Muster Software GmbH");
        invoice.put("payment", payment);
        @SuppressWarnings("unchecked")
        Map<String, Object> firstLine = (Map<String, Object>) ((List<Object>) invoice.get("lines")).get(0);
        firstLine.put("description", "Two days on site");
        firstLine.put("id", "A-1");
        return invoice;
    }

    /** Removes the dotted key from the input. */
    @SuppressWarnings("unchecked")
    private static void remove(Map<String, Object> input, String key) {
        if (key.startsWith("lines[1].")) {
            ((Map<String, Object>) ((List<Object>) input.get("lines")).get(0)).remove(key.substring(9));
            return;
        }
        int dot = key.indexOf('.');
        if (dot < 0) {
            input.remove(key);
        } else {
            ((Map<String, Object>) input.get(key.substring(0, dot))).remove(key.substring(dot + 1));
        }
    }

    /**
     * What each profile cannot hold, found by writing the complete input again and again without the key the failure
     * names: the keys that fail are exactly the ones the profile drops, and every other key is written.
     */
    private Map<Profile, List<String>> failedKeys() {
        Map<Profile, List<String>> failed = new java.util.EnumMap<>(Profile.class);
        for (Profile profile : List.of(Profile.BASIC, Profile.EN16931, Profile.EXTENDED, Profile.XRECHNUNG)) {
            Map<String, Object> input = completeInput();
            List<String> keys = new ArrayList<>();
            while (true) {
                try {
                    service.createXml(input, profile, false);
                    break;
                } catch (EInvoiceDataException e) {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("cannot hold '([^']+)'")
                            .matcher(e.getMessage());
                    assertThat(m.find()).as(profile + ": " + e.getMessage()).isTrue();
                    keys.add(m.group(1).replace("lines[1].", "lines[1]."));
                    remove(input, m.group(1));
                }
            }
            failed.put(profile, keys);
        }
        return failed;
    }

    @Test
    void everyKeyOfTheInputIsWrittenOrTheCallFailsNamingTheKeyNeverTheValue() {
        assertThat(failedKeys())
                .containsEntry(
                        Profile.BASIC,
                        List.of("payment.bic", "buyer.contactName", "buyer.contactPhone", "buyer.contactEmail"))
                .containsEntry(Profile.EN16931, List.of())
                .containsEntry(Profile.EXTENDED, List.of())
                .containsEntry(Profile.XRECHNUNG, List.of());
    }

    @Test
    void theCompleteInputIsReadBackKeyForKeyFromTheProfilesThatHoldEverything() {
        for (Profile profile : List.of(Profile.EN16931, Profile.EXTENDED, Profile.XRECHNUNG)) {
            EInvoice written =
                    service.createXml(completeInput(), profile, false).invoice();
            assertThat(written.note()).as(profile.name()).isEqualTo("Thank you for your order");
            assertThat(written.paymentTerms()).isEqualTo("Net 30 days");
            assertThat(written.buyer().contactName()).isEqualTo("Erika");
            assertThat(written.buyer().contactPhone()).isEqualTo("+49 221 1");
            assertThat(written.buyer().contactEmail()).isEqualTo("buyer-contact@example.org");
            assertThat(written.buyer().taxNumber()).isEqualTo("12/345/67890");
            assertThat(written.buyer().additionalStreet()).isEqualTo("Hinterhaus");
            assertThat(written.payment().bic()).isEqualTo("BYLADEM1001");
            assertThat(written.payment().accountName()).isEqualTo("Muster Software GmbH");
            assertThat(written.lines().get(0).description()).isEqualTo("Two days on site");
        }
    }

    @Test
    void theFailureOfAProfileNamesTheKeyAndNotItsValue() {
        Map<String, Object> input = completeInput();
        assertThatThrownBy(() -> service.createXml(input, Profile.BASIC, false))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("The chosen profile cannot hold 'payment.bic'")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("BYLADEM1001"));
    }
}
