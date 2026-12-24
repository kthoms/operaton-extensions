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
import java.nio.charset.StandardCharsets;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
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

    /** 256 MiB of zeros: about 0.25 MB in the file, which is under every limit used below. */
    private static final long BOMB = 256L * 1024 * 1024;

    /** A service with a 1 MiB document limit: nothing of a PDF may inflate beyond that (or 3 MiB for object streams). */
    private final EInvoiceService small = new EInvoiceService(new Settings(1024 * 1024, 32, 1_000_000, 100));

    @Test
    void theBombFixtureReallyIsOne() {
        assertThat(TestPdfs.deflatedZeros(BOMB).length).as("compressed size").isLessThan(1024 * 1024);
        assertThat(TestPdfs.withFlateBomb("factur-x.xml", BOMB).length).isLessThan(1024 * 1024);
    }

    @Test
    void aFlateBombAsTheEmbeddedInvoiceFailsWithABoundedErrorInsteadOfFillingTheHeap() {
        byte[] bomb = TestPdfs.withFlateBomb("factur-x.xml", BOMB);

        assertThatThrownBy(() -> small.parse(bomb))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("embedded invoice XML is larger than the limit of 1048576 bytes")
                .hasMessageContaining("maxDocumentBytes")
                .hasMessageContaining("after decompression");
        EInvoiceService.Validation validation = small.validate(bomb);
        assertThat(validation.valid()).isFalse();
        assertThat(validation.findings())
                .singleElement()
                .satisfies(f -> assertThat(f.rule()).isEqualTo("SYNTAX-1"));
    }

    @Test
    void aFlateBombAsTheXmpMetadataOfTheBaseOfACreatedPdfIsRefusedBeforeMustangSeesIt() {
        byte[] bomb = TestPdfs.withMetadataBomb(BOMB);

        assertThatThrownBy(() -> small.createPdf(Samples.invoice(), bomb, Profile.EN16931, "EN", true))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("XMP metadata of the PDF is larger than the limit of 1048576 bytes");
    }

    @Test
    void aFlateBombAsAnObjectStreamIsRefusedBeforePdfboxParsesIt() {
        byte[] deflated = TestPdfs.deflatedZeros(BOMB);
        byte[] head = "%PDF-1.5\n1 0 obj\n<< /Type /ObjStm /N 1 /First 5 /Filter /FlateDecode /Length 0 >>\nstream\n"
                .getBytes(StandardCharsets.ISO_8859_1);
        byte[] tail = "\nendstream\nendobj\n%%EOF".getBytes(StandardCharsets.ISO_8859_1);
        byte[] pdf = new byte[head.length + deflated.length + tail.length];
        System.arraycopy(head, 0, pdf, 0, head.length);
        System.arraycopy(deflated, 0, pdf, head.length, deflated.length);
        System.arraycopy(tail, 0, pdf, head.length + deflated.length, tail.length);

        assertThat(pdf.length).isLessThan(1024 * 1024);
        assertThatThrownBy(() -> small.parse(pdf))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("object stream or cross reference stream that inflates beyond");
        assertThatThrownBy(() -> small.createPdf(Samples.invoice(), pdf, Profile.EN16931, "EN", true))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("object stream or cross reference stream that inflates beyond");
    }

    @Test
    void aFlateBombAsAnAttachmentWithAnotherNameIsNeverDecoded() {
        // only the invoice attachment is read: another file's stream is not decoded at all
        byte[] other = TestPdfs.withFlateBomb("notes.txt", BOMB);

        assertThatThrownBy(() -> small.parse(other))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("none is named");
    }

    @Test
    void aLargeLegitimateAttachmentStillReadsWithinTheBound() {
        byte[] xml = Samples.fixture("xrechnung-ubl.xml");
        byte[] pdf = TestPdfs.withAttachment("factur-x.xml", xml);

        EInvoiceService.Parsed parsed = small.parse(pdf);

        assertThat(parsed.invoice().number()).isEqualTo("RE-2026-0043");
        assertThat(parsed.pdfA3()).isFalse();
    }

    @Test
    void hostileEmbeddedFileTreesAreOneDataErrorEach() {
        java.util.List<byte[]> pdfs = new java.util.ArrayList<>();
        pdfs.add(TestPdfs.withRawEmbeddedFilesTree(tree -> {
            COSArray names = new COSArray();
            names.add(new COSString("factur-x.xml"));
            names.add(COSInteger.get(42));
            tree.setItem(COSName.NAMES, names);
        }));
        pdfs.add(TestPdfs.withRawEmbeddedFilesTree(tree -> {
            COSArray kids = new COSArray();
            kids.add(tree);
            tree.setItem(COSName.KIDS, kids);
        }));
        pdfs.add(TestPdfs.withRawEmbeddedFilesTree(tree -> {
            COSArray kids = new COSArray();
            kids.add(COSInteger.get(1));
            tree.setItem(COSName.KIDS, kids);
        }));
        pdfs.add("%PDF-1.7\nnot a pdf".getBytes(StandardCharsets.UTF_8));
        for (byte[] pdf : pdfs) {
            assertThatThrownBy(() -> small.parse(pdf)).isInstanceOf(EInvoiceDataException.class);
            assertThat(small.validate(pdf).findings())
                    .singleElement()
                    .satisfies(f -> assertThat(f.rule()).isEqualTo("SYNTAX-1"));
        }
    }

    @Test
    void aPdfThatIsNotPdfA3ButHoldsAnInvoiceIsReadWithAWarning() {
        byte[] pdf = TestPdfs.withAttachment("factur-x.xml", Samples.fixture("xrechnung-ubl.xml"));

        EInvoiceService.Validation validation = EInvoiceService.withDefaults().validate(pdf);

        assertThat(validation.valid()).isTrue();
        assertThat(validation.findings())
                .singleElement()
                .satisfies(f -> assertThat(f.rule()).isEqualTo("PDF-1"));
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
