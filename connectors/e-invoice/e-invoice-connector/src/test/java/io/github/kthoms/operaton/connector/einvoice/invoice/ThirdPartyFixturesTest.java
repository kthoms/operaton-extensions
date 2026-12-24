/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.einvoice.Samples;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/**
 * Documents that another tool produced, not this connector: a CII invoice and a ZUGFeRD PDF from the Mustang project
 * (Apache-2.0, see the NOTICE of the extension), so that what the reader assumes about CII is checked against a
 * producer it does not share code with.
 */
class ThirdPartyFixturesTest {

    private final EInvoiceService service = EInvoiceService.withDefaults();

    @Test
    void aCiiInvoiceOfAnotherProducerIsReadWithItsLinesPartiesAndTotals() {
        EInvoiceService.Parsed parsed = service.parse(Samples.fixture("mustang-cii-en16931.xml"));

        assertThat(parsed.format()).isEqualTo("XML");
        assertThat(parsed.syntax()).isEqualTo(Syntax.CII);
        assertThat(parsed.profile()).isEqualTo(Profile.EN16931);
        EInvoice invoice = parsed.invoice();
        assertThat(invoice.number()).isEqualTo("RE-20201121/508");
        assertThat(invoice.typeCode()).isEqualTo("380");
        assertThat(invoice.issueDate()).isEqualTo(LocalDate.of(2020, 11, 21));
        assertThat(invoice.deliveryDate()).isEqualTo(LocalDate.of(2020, 11, 10));
        assertThat(invoice.currency()).isEqualTo("EUR");
        assertThat(invoice.buyerReference()).isEqualTo("AB321");
        assertThat(invoice.seller().name()).isEqualTo("Bei Spiel GmbH");
        assertThat(invoice.seller().vatId()).isEqualTo("DE136695976");
        assertThat(invoice.seller().city()).isEqualTo("Stadthausen");
        assertThat(invoice.buyer().name()).isEqualTo("Theodor Est");
        assertThat(invoice.payment().iban()).isEqualTo("DE88200800000970375700");
        assertThat(invoice.lines()).hasSize(3);
        assertThat(invoice.lines().get(0).unitCode()).isEqualTo("HUR");
        assertThat(invoice.lines().get(0).vatRate()).isEqualByComparingTo("7");
        assertThat(invoice.lines().get(1).quantity()).isEqualByComparingTo("400");
        assertThat(invoice.lines().get(1).unitPrice()).isEqualByComparingTo("0.79");
        assertThat(invoice.lines().get(2).lineTotal()).isEqualByComparingTo("20.00");
        assertThat(invoice.vatBreakdown()).hasSize(2);
        assertThat(invoice.totals().lineTotal()).isEqualByComparingTo("496.00");
        assertThat(invoice.totals().taxTotal()).isEqualByComparingTo("75.04");
        assertThat(invoice.totals().grandTotal()).isEqualByComparingTo("571.04");
        assertThat(invoice.totals().duePayable()).isEqualByComparingTo("571.04");
    }

    @Test
    void aCiiInvoiceOfAnotherProducerValidatesWithoutAnyFinding() {
        EInvoiceService.Validation validation = service.validate(Samples.fixture("mustang-cii-en16931.xml"));

        assertThat(validation.valid()).isTrue();
        assertThat(validation.findings()).isEmpty();
    }

    @Test
    void aZugferdPdfOfAnotherProducerIsReadWithItsDocumentLevelCharge() {
        EInvoiceService.Parsed parsed = service.parse(Samples.fixture("mustang-zugferd.pdf"));

        assertThat(parsed.format()).isEqualTo("PDF");
        assertThat(parsed.pdfA3()).isTrue();
        assertThat(parsed.syntax()).isEqualTo(Syntax.CII);
        assertThat(parsed.profile()).isEqualTo(Profile.EN16931);
        EInvoice invoice = parsed.invoice();
        assertThat(invoice.number()).isEqualTo("RE1001");
        assertThat(invoice.lines()).hasSize(2);
        assertThat(invoice.allowancesCharges()).singleElement().satisfies(item -> {
            assertThat(item.charge()).isTrue();
            assertThat(item.amount()).isEqualByComparingTo("4.99");
            assertThat(item.vatCategory()).isEqualTo("S");
        });
        assertThat(invoice.totals().chargeTotal()).isEqualByComparingTo("4.99");
        assertThat(invoice.totals().taxBasisTotal()).isEqualByComparingTo("809.34");
        assertThat(invoice.totals().grandTotal()).isEqualByComparingTo("963.11");
    }

    @Test
    void aZugferdPdfOfAnotherProducerValidatesWithoutAnyFinding() {
        EInvoiceService.Validation validation = service.validate(Samples.fixture("mustang-zugferd.pdf"));

        assertThat(validation.valid()).isTrue();
        assertThat(validation.findings()).isEmpty();
    }

    @Test
    void theChargeOfThatPdfIsCheckedAgainstItsTotals() {
        // the same PDF's XML with the charge total changed: BR-CO-12 and BR-CO-13 (and the totals that follow) break
        byte[] xml = service.parse(Samples.fixture("mustang-zugferd.pdf")).xml();
        String text = new String(xml, StandardCharsets.UTF_8);
        assertThat(text).contains("<ram:ChargeTotalAmount>4.99</ram:ChargeTotalAmount>");

        String broken = text.replace(
                "<ram:ChargeTotalAmount>4.99</ram:ChargeTotalAmount>",
                "<ram:ChargeTotalAmount>5.99</ram:ChargeTotalAmount>");

        assertThat(service.validate(broken.getBytes(StandardCharsets.UTF_8)).findings())
                .extracting(Finding::rule)
                .contains("BR-CO-12", "BR-CO-13");
    }

    @Test
    void aMinimumAndABasicWlDocumentAreReadAndValidatedAsProfilesWithoutLines() {
        String text = new String(Samples.fixture("mustang-cii-en16931.xml"), StandardCharsets.UTF_8);
        String noLines = text.replaceAll(
                "(?s)<ram:IncludedSupplyChainTradeLineItem>.*?</ram:IncludedSupplyChainTradeLineItem>\\s*", "");
        assertThat(noLines).doesNotContain("IncludedSupplyChainTradeLineItem");
        for (String[] profile :
                new String[][] {{"urn:factur-x.eu:1p0:minimum", "MINIMUM"}, {"urn:factur-x.eu:1p0:basicwl", "BASIC_WL"}
                }) {
            byte[] xml = noLines.replace("urn:cen.eu:en16931:2017", profile[0]).getBytes(StandardCharsets.UTF_8);

            EInvoiceService.Validation validation = service.validate(xml);

            assertThat(validation.profile().name()).isEqualTo(profile[1]);
            assertThat(validation.invoice().lines()).isEmpty();
            assertThat(validation.valid())
                    .as(profile[1] + " has no lines and none is demanded")
                    .isTrue();
            assertThat(validation.findings())
                    .singleElement()
                    .satisfies(f -> assertThat(f.rule()).isEqualTo("PROFILE-1"));
            assertThat(service.parse(xml).invoice().totals().grandTotal()).isEqualByComparingTo("571.04");
        }
    }
}
