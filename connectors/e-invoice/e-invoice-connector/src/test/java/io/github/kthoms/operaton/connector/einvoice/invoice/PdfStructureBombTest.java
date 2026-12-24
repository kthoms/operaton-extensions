/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.einvoice.Samples;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.stream.Stream;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.filter.FilterFactory;
import org.apache.pdfbox.pdmodel.common.PDMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The streams PDFBox decodes while it parses (object streams and cross reference streams) cannot fill the heap: every
 * bomb below is 256 MiB behind a file of a few hundred kilobytes, and the class runs in a fork with a heap of 256 MB
 * (see the surefire configuration of the module), where decoding one of them with PDFBox is an
 * {@link OutOfMemoryError}. The refusal is the exact, bounded one of {@link BoundedPdfParser}, whatever the dictionary
 * or the {@code stream} keyword says about the stream.
 */
class PdfStructureBombTest {

    private static final long BOMB = 256L * 1024 * 1024;
    private static final String TOTAL = "inflate to more than 3145728 bytes in total";
    private static final String NO_FILES =
            "The PDF has no embedded files, so it holds no ZUGFeRD, Factur-X or XRechnung invoice";

    /** One megabyte per document, so the total for the object and cross reference streams is 3 MiB. */
    private final EInvoiceService small = new EInvoiceService(new Settings(1024 * 1024, 32, 1_000_000, 100));

    private static byte[] hex(byte[] data) {
        return HexFormat.of().formatHex(data).getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] deflate(byte[] data) {
        java.util.zip.Deflater deflater = new java.util.zip.Deflater();
        deflater.setInput(data);
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        while (!deflater.finished()) {
            out.write(chunk, 0, deflater.deflate(chunk));
        }
        deflater.end();
        return out.toByteArray();
    }

    private static byte[] objectStreamHolding5(String entries, byte[] stored) {
        return new StructuredPdf()
                .objectStream(4, entries, stored, 5)
                .compressed(5, 4, 0)
                .build();
    }

    private void refusedByBoth(byte[] pdf, String message) {
        assertThat(pdf.length).as("the bomb is small in the file").isLessThan(1024 * 1024);
        assertThatThrownBy(() -> small.parse(pdf))
                .as("parse")
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining(message);
        assertThatThrownBy(() -> small.createPdf(Samples.invoice(), pdf, Profile.EN16931, "EN", true))
                .as("createPdf with the PDF as the base")
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining(message);
    }

    // ------------------------------------------------------------- the legal case

    @Test
    void aValidObjectStreamAndCrossReferenceStreamAreRead() {
        byte[] pdf = objectStreamHolding5(
                "/Filter /FlateDecode", deflate(StructuredPdf.objectStreamContent(5, "<< /Names [] >>", 200)));

        // the catalog's /Names (object 5) lives in the object stream: it is decoded, and the file has no attachment
        assertThatThrownBy(() -> small.parse(pdf))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessage(NO_FILES);
    }

    @Test
    void theMustangFixtureStillReadsAndValidates() {
        assertThat(small.parse(Samples.fixture("mustang-zugferd.pdf")).invoice().number())
                .isEqualTo("RE1001");
        assertThat(small.validate(Samples.fixture("mustang-zugferd.pdf")).valid())
                .isTrue();
    }

    // ----------------------------------------------------- object stream bombs

    static Stream<Arguments> objectStreamDictionaries() {
        String base = "/N 1 /First 4 /Filter /FlateDecode";
        return Stream.of(
                Arguments.of("plain", "/Type /ObjStm " + base),
                Arguments.of("a /obj token after the type", "/Type /ObjStm /Pad /obj " + base),
                Arguments.of("a string with obj", "/Type /ObjStm /Pad (obj obj obj) " + base),
                Arguments.of("more than 1 KiB of padding", "/Type /ObjStm /Pad (" + "x".repeat(3000) + ") " + base),
                Arguments.of("an escaped type name", "/Type /Obj#53tm " + base),
                Arguments.of("an escaped filter name", "/Type /ObjStm /N 1 /First 4 /Filter /Flate#44ecode"),
                Arguments.of("no type", base),
                Arguments.of("a wrong type", "/Type /Page " + base));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("objectStreamDictionaries")
    void aFlateBombInAnObjectStreamIsRefusedWhateverItsDictionarySays(String variant, String dictionary) {
        byte[] pdf = new StructuredPdf()
                .stream(4, dictionary, TestPdfs.deflatedZeros(BOMB))
                        .compressed(5, 4, 0)
                        .build();

        refusedByBoth(pdf, TOTAL);
    }

    @ParameterizedTest(name = "stream keyword {0}")
    @MethodSource("streamKeywords")
    void theBytesAfterTheStreamKeywordDoNotHideABomb(String name, String keyword) {
        byte[] pdf = new StructuredPdf()
                .streamKeyword(keyword).stream(
                                4, "/Type /ObjStm /N 1 /First 4 /Filter /FlateDecode", TestPdfs.deflatedZeros(BOMB))
                        .compressed(5, 4, 0)
                        .build();

        // PDFBox may accept the keyword or refuse the file; it never inflates, and the error is the connector's
        assertThat(pdf.length).isLessThan(1024 * 1024);
        assertThatThrownBy(() -> small.parse(pdf)).isInstanceOf(EInvoiceDataException.class);
        assertThatThrownBy(() -> small.createPdf(Samples.invoice(), pdf, Profile.EN16931, "EN", true))
                .isInstanceOf(EInvoiceDataException.class);
    }

    static Stream<Arguments> streamKeywords() {
        return Stream.of(
                Arguments.of("LF", "stream\n"),
                Arguments.of("CRLF", "stream\r\n"),
                Arguments.of("CR alone", "stream\r"),
                Arguments.of("space then LF", "stream \n"));
    }

    @Test
    void anLzwBombInAnObjectStreamIsRefused() {
        byte[] bomb = StructuredPdf.lzw(BOMB, i -> 0);
        assertThat(bomb.length).as("LZW of 256 MiB of zeros").isLessThan(1024 * 1024);

        refusedByBoth(objectStreamHolding5("/Filter /LZWDecode", bomb), TOTAL);
    }

    @Test
    void theLzwEncoderOfTheTestsIsRightSoTheLzwBombIsOne() throws IOException {
        byte[] data = new byte[300_000];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i % 7 == 0 ? 0 : i % 251);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FilterFactory.INSTANCE
                .getFilter(COSName.LZW_DECODE)
                .decode(new ByteArrayInputStream(StructuredPdf.lzw(data)), out, new COSDictionary(), 0);

        assertThat(out.toByteArray()).isEqualTo(data);
    }

    @Test
    void chainedFiltersAreDecodedStepByStepAndRefused() {
        byte[] chained = hex(TestPdfs.deflatedZeros(BOMB));

        refusedByBoth(objectStreamHolding5("/Filter [/ASCIIHexDecode /FlateDecode]", chained), TOTAL);
    }

    @Test
    void aDoubleFlateIsOneFlateLikeInPdfboxAndNeverInflatesTwice() {
        byte[] pdf = objectStreamHolding5("/Filter [/FlateDecode /FlateDecode]", deflate(TestPdfs.deflatedZeros(BOMB)));

        assertThatThrownBy(() -> small.parse(pdf)).isInstanceOf(EInvoiceDataException.class);
        assertThatThrownBy(() -> small.createPdf(Samples.invoice(), pdf, Profile.EN16931, "EN", true))
                .isInstanceOf(EInvoiceDataException.class);
    }

    @Test
    void aPredictorWithAHugeRowIsRefusedBeforeItAllocates() {
        byte[] pdf = objectStreamHolding5(
                "/Filter /FlateDecode /DecodeParms << /Predictor 12 /Columns 2000000000 >>",
                deflate(StructuredPdf.objectStreamContent(5, "<< >>", 100)));

        assertThatThrownBy(() -> small.parse(pdf))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("uses a predictor with a row longer than the limit");
    }

    // --------------------------------------------------------- cross reference

    static Stream<Arguments> crossReferenceTypes() {
        return Stream.of(
                Arguments.of("plain", "/Type /XRef"),
                Arguments.of("an escaped type name", "/Type /X#52ef"),
                Arguments.of("a /obj token", "/Pad /obj /Type /XRef"),
                Arguments.of("no type", ""));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("crossReferenceTypes")
    void aFlateBombAsTheCrossReferenceStreamIsRefused(String variant, String type) {
        byte[] pdf = new StructuredPdf()
                .xrefType(type)
                .xrefStored("/Filter /FlateDecode", TestPdfs.deflatedZeros(BOMB))
                .build();

        assertThat(pdf.length).isLessThan(1024 * 1024);
        assertThatThrownBy(() -> small.parse(pdf)).isInstanceOf(EInvoiceDataException.class);
        assertThatThrownBy(() -> small.createPdf(Samples.invoice(), pdf, Profile.EN16931, "EN", true))
                .isInstanceOf(EInvoiceDataException.class);
    }

    @Test
    void aBombAsTheCrossReferenceStreamIsRefusedByTheBoundNotByLuck() {
        byte[] pdf = new StructuredPdf()
                .xrefStored("/Filter /FlateDecode", TestPdfs.deflatedZeros(BOMB))
                .build();

        assertThatThrownBy(() -> small.parse(pdf)).hasMessageContaining(TOTAL);
    }

    // ------------------------------------------------------------------- total

    @Test
    void manyObjectStreamsThatAreEachSmallButTogetherTooBigAreRefused() {
        // twelve object streams of 600 KB each: 7 MB in total against 3 MiB, each of them valid and far below it
        StructuredPdf builder = new StructuredPdf();
        for (int i = 0; i < 12; i++) {
            builder.objectStream(
                            60 + i,
                            "/Filter /FlateDecode",
                            deflate(StructuredPdf.objectStreamContent(40 + i, "<< >>", 600_000)),
                            40 + i)
                    .compressed(40 + i, 60 + i, 0);
        }
        byte[] pdf = builder.build();

        assertThat(pdf.length).isLessThan(100_000);
        assertThatThrownBy(() -> small.createPdf(Samples.invoice(), pdf, Profile.EN16931, "EN", true))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining(TOTAL);
    }

    @Test
    void aChainOfObjectStreamsReachedWhileReadingIsCountedInTotalToo() {
        // the embedded file tree nests one level per object stream; each holds a node and decodes to 600 KB
        int levels = 10;
        StructuredPdf builder = new StructuredPdf();
        builder.objectStream(
                        4,
                        "/Filter /FlateDecode",
                        deflate(StructuredPdf.objectStreamContent(5, "<< /EmbeddedFiles 10 0 R >>", 100)),
                        5)
                .compressed(5, 4, 0);
        for (int i = 0; i < levels; i++) {
            int number = 10 + i;
            String body = i == levels - 1 ? "<< /Names [] >>" : "<< /Kids [" + (number + 1) + " 0 R] >>";
            builder.objectStream(
                            30 + i,
                            "/Filter /FlateDecode",
                            deflate(StructuredPdf.objectStreamContent(number, body, 600_000)),
                            number)
                    .compressed(number, 30 + i, 0);
        }
        byte[] pdf = builder.build();

        assertThatThrownBy(() -> small.parse(pdf))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining(TOTAL);
    }

    // ------------------------------------------------------ other hostile shapes

    @Test
    void deeplyNestedArraysAreAnErrorOfPdfboxAndNeverAStackOverflow() {
        // PDFBox stops its parser at a nesting of 500, so the recursion cannot be driven by the file
        byte[] pdf = new StructuredPdf()
                .catalog("/Names " + "[".repeat(200_000) + "]".repeat(200_000))
                .build();

        assertThatThrownBy(() -> small.parse(pdf))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("cannot be read");
    }

    @Test
    void aDocumentTypeDeclarationInTheXmpOfTheBaseIsRefused() {
        String xmp = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e \"v\">]><x:xmpmeta xmlns:x=\"adobe:ns:meta/\"/>";
        byte[] pdf = TestPdfs.pdf(document -> document.getDocumentCatalog()
                .setMetadata(new PDMetadata(document, new ByteArrayInputStream(xmp.getBytes(StandardCharsets.UTF_8)))));

        assertThatThrownBy(() -> small.createPdf(Samples.invoice(), pdf, Profile.EN16931, "EN", true))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("document type declaration");
    }
}
