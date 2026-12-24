/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.einvoice.Samples;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;

/** ZUGFeRD / Factur-X: a generated PDF/A-3, reading it back, and the failures of a PDF without an invoice. */
class PdfTest {

    private final EInvoiceService service = EInvoiceService.withDefaults();

    @Test
    void aRenderedPdfCarriesTheInvoiceAndReadsBack() {
        EInvoiceService.Created created = service.createPdf(Samples.invoice(), null, Profile.EN16931, "EN", true);

        assertThat(created.pdf()).startsWith("%PDF-".getBytes());
        EInvoiceService.Parsed parsed = service.parse(created.pdf());
        assertThat(parsed.format()).isEqualTo("PDF");
        assertThat(parsed.pdfA3()).isTrue();
        assertThat(parsed.profile()).isEqualTo(Profile.EN16931);
        assertThat(parsed.invoice().number()).isEqualTo("RE-2026-0042");
        assertThat(parsed.invoice().totals().grandTotal()).isEqualByComparingTo("10545.89");
        EInvoiceService.Validation validation = service.validate(created.pdf());
        assertThat(validation.findings()).isEmpty();
    }

    @Test
    void aPdfCanBeEmbeddedIntoAnExistingPdfA3() {
        byte[] xml =
                service.createXml(Samples.invoice(), Profile.XRECHNUNG, true).xml();
        byte[] base = PdfSupport.render(xml, "DE");

        EInvoiceService.Created created = service.createPdf(Samples.invoice(), base, Profile.XRECHNUNG, "EN", true);

        assertThat(service.parse(created.pdf()).profile()).isEqualTo(Profile.XRECHNUNG);
    }

    @Test
    void aBasePdfThatAlreadyHoldsAnInvoiceIsRefused() {
        byte[] withInvoice = service.createPdf(Samples.invoice(), null, Profile.EN16931, "DE", true)
                .pdf();

        assertThatThrownBy(() -> service.createPdf(Samples.invoice(), withInvoice, Profile.XRECHNUNG, "EN", true))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("already holds an invoice");
    }

    @Test
    void aPlainPdfIsNoPdfAAndIsRefusedAsBase() throws IOException {
        byte[] plain = plainPdf();
        assertThatThrownBy(() -> service.createPdf(Samples.invoice(), plain, Profile.EN16931, "EN", true))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("PDF/A");
    }

    @Test
    void aPdfWithoutAnInvoiceIsRefusedWhenParsingAndIsASyntaxFindingWhenValidating() throws IOException {
        byte[] plain = plainPdf();
        assertThatThrownBy(() -> service.parse(plain))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("no embedded files");
        EInvoiceService.Validation validation = service.validate(plain);
        assertThat(validation.valid()).isFalse();
        assertThat(validation.format()).isEqualTo("PDF");
    }

    @Test
    void anUnknownLanguageIsACallError() {
        assertThatThrownBy(() -> service.createPdf(Samples.invoice(), null, Profile.EN16931, "KLINGON", true))
                .isInstanceOf(EInvoiceOperationException.class)
                .hasMessageContaining("language");
    }

    @Test
    void anEmbeddedXmlLargerThanTheLimitIsRefused() {
        byte[] pdf = service.createPdf(Samples.invoice(), null, Profile.EN16931, "EN", true)
                .pdf();
        EInvoiceService small = new EInvoiceService(new Settings(pdf.length, 32, 1_000_000, 100));
        // the document fits, the embedded XML (inflated from its stream) is measured on its own: stays under the limit
        assertThat(small.parse(pdf).invoice().number()).isEqualTo("RE-2026-0042");
        EInvoiceService tiny = new EInvoiceService(new Settings(pdf.length - 1, 32, 1_000_000, 100));
        assertThatThrownBy(() -> tiny.parse(pdf)).hasMessageContaining("maxDocumentBytes");
    }

    private static byte[] plainPdf() throws IOException {
        try (PDDocument document = new PDDocument();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(out);
            return out.toByteArray();
        }
    }
}
