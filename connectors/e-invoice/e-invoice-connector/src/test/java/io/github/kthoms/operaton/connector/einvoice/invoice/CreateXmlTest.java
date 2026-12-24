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
            byte[] xml = service.createXml(Samples.invoice(), profile, true).xml();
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
}
