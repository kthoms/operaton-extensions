/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.tika.Fixtures;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * The per-call limit on the size of a zip based document after decompression: a bomb that stays under the compression
 * ratio that POI and Tika treat as hostile is caught by the absolute size, for every operation, at the boundary.
 */
class UnpackedSizeTest {

    private static TikaService service(long maxUnpackedBytes) {
        TikaService.Settings d = TikaService.Settings.defaults();
        return new TikaService(new TikaService.Settings(
                d.maxDocumentBytes(),
                100_000_000,
                d.parseTimeoutMillis(),
                d.maxConcurrentParses(),
                d.maxMetadataEntries(),
                d.maxMetadataValueLength(),
                d.maxMetadataValues(),
                maxUnpackedBytes));
    }

    @Test
    void aDocumentOfExactlyTheUnpackedLimitIsReadAndOneByteLessFailsForEveryOperation() {
        byte[] docx = Fixtures.docx("t", "a", "2026-03-04T05:06:07Z", "Hello Tika");
        long unpacked = Fixtures.unpackedSize(docx);

        try (TikaService atLimit = service(unpacked)) {
            assertThat(atLimit.extractText(docx, null, null, null, false).text())
                    .isEqualTo("Hello Tika");
            assertThat(atLimit.extractMetadata(docx, null, null).metadata()).containsEntry("dc:title", "t");
            assertThat(atLimit.detectLanguage(docx, null, null)).isNotNull();
        }
        try (TikaService below = service(unpacked - 1)) {
            Runnable[] calls = {
                () -> below.extractText(docx, null, null, null, false),
                () -> below.extractMetadata(docx, null, null),
                () -> below.detectLanguage(docx, null, null)
            };
            for (Runnable call : calls) {
                assertThatThrownBy(call::run)
                        .isInstanceOf(TikaOperationException.class)
                        .hasMessage("'document' is larger than " + (unpacked - 1) + " bytes after decompression, with"
                                + " every document inside it: it was refused as a suspected zip bomb"
                                + " (max-unpacked-size)");
            }
        }
    }

    @Test
    void aBombUnderTheCompressionRatioIsRefusedByTheAbsoluteSize() {
        byte[] bomb = Fixtures.lowRatioDocx(3 * 1024 * 1024);
        // the ratio of the bomb is far above the 1:100 that makes POI and Tika refuse a part
        assertThat(Fixtures.unpackedSize(bomb) / (double) bomb.length).isLessThan(10);

        try (TikaService service = service(1024 * 1024)) {
            assertThatThrownBy(() -> service.extractText(bomb, null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("larger than 1048576 bytes after decompression")
                    .hasMessageContaining("max-unpacked-size");
        }
        try (TikaService roomy = service(8 * 1024 * 1024)) {
            assertThat(roomy.extractText(bomb, null, null, null, false).text()).hasSize(3 * 1024 * 1024);
        }
    }

    @Test
    void anOpenDocumentFileIsBoundedLikeAnOfficeOpenXmlFile() {
        byte[] odt = Fixtures.odt("t", "a", "Hello ODF");
        long unpacked = Fixtures.unpackedSize(odt);

        try (TikaService atLimit = service(unpacked)) {
            assertThat(atLimit.extractText(odt, null, null, null, false).text()).isEqualTo("Hello ODF");
        }
        try (TikaService below = service(unpacked - 1)) {
            assertThatThrownBy(() -> below.extractText(odt, null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("max-unpacked-size");
        }
    }

    @Test
    void aWorkbookAndAPresentationAreBoundedToo() {
        byte[] xlsx = Fixtures.xlsx("S", new String[] {"a", "b"});
        byte[] pptx = Fixtures.pptx("Slide");
        for (byte[] document : new byte[][] {xlsx, pptx}) {
            try (TikaService below = service(Fixtures.unpackedSize(document) - 1)) {
                assertThatThrownBy(() -> below.extractText(document, null, null, null, false))
                        .hasMessageContaining("max-unpacked-size");
            }
        }
    }

    @Test
    void aDocumentThatIsNotAZipArchiveIsNotScanned() {
        byte[] html = Fixtures.html("Page", "Carol", "d", "<p>Body text of the page</p>");
        try (TikaService tiny = service(1)) {
            assertThat(tiny.extractText(html, null, null, null, false).text()).isEqualTo("Body text of the page");
        }
    }

    @Test
    void aZipThatCannotBeReadFailsWithoutQuotingItsContent() {
        byte[] docx = Fixtures.docx("t", "a", "2026-03-04T05:06:07Z", "SENSITIVE-MARKER-9f3a");
        byte[] broken = Arrays.copyOf(docx, docx.length / 2);
        try (TikaService service = service(TikaService.Settings.DEFAULT_MAX_UNPACKED_BYTES)) {
            assertThatThrownBy(() -> service.extractText(broken, null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .satisfies(e -> assertThat(TestSupport.stackTrace(e)).doesNotContain("SENSITIVE-MARKER-9f3a"));
        }
    }

    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final int MIB = 1024 * 1024;

    @Test
    void anAttachedBombUnderTheCompressionRatioIsRefusedByTheAbsoluteSize() {
        byte[] eml = Fixtures.emlWithAttachment("s", "Body", "b.docx", DOCX, Fixtures.lowRatioDocx(3 * MIB));

        try (TikaService service = service(MIB)) {
            assertThatThrownBy(() -> service.extractText(eml, null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("1048576 bytes")
                    .hasMessageContaining("max-unpacked-size");
            assertThatThrownBy(() -> service.extractMetadata(eml, null, null))
                    .hasMessageContaining("max-unpacked-size");
        }
        try (TikaService roomy = service(8 * MIB)) {
            assertThat(roomy.extractText(eml, null, null, null, false).text()).startsWith("Body");
        }
    }

    @Test
    void attachmentsThatAreEachUnderTheLimitButTogetherOverItAreRefused() {
        byte[] one = Fixtures.lowRatioDocx(400 * 1024);
        byte[] single = Fixtures.emlWithAttachment("s", "Body", "a.docx", DOCX, one);
        byte[] two = twoAttachments(one, one);

        // one attachment costs its bytes and its inflated parts (about 0.65 MiB): it fits 1 MiB, two do not
        try (TikaService service = service(MIB)) {
            assertThat(service.extractText(single, null, null, null, false).text())
                    .startsWith("Body");
            assertThatThrownBy(() -> service.extractText(two, null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("max-unpacked-size");
        }
        try (TikaService roomy = service(2 * MIB)) {
            assertThat(roomy.extractText(two, null, null, null, false).text()).startsWith("Body");
        }
    }

    /** One message with two base64 attachments. */
    private static byte[] twoAttachments(byte[] first, byte[] second) {
        String boundary = "----=_Part_4711";
        java.util.Base64.Encoder encoder =
                java.util.Base64.getMimeEncoder(76, "\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        StringBuilder eml = new StringBuilder("From: a@example.org\r\nTo: b@example.org\r\nSubject: two\r\n"
                + "MIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=\"" + boundary + "\"\r\n\r\n");
        eml.append("--").append(boundary).append("\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\nBody\r\n");
        for (byte[] attachment : new byte[][] {first, second}) {
            eml.append("--")
                    .append(boundary)
                    .append("\r\nContent-Type: ")
                    .append(DOCX)
                    .append("; name=\"a.docx\"\r\n")
                    .append(
                            "Content-Transfer-Encoding: base64\r\nContent-Disposition: attachment; filename=\"a.docx\"\r\n\r\n")
                    .append(encoder.encodeToString(attachment))
                    .append("\r\n");
        }
        eml.append("--").append(boundary).append("--\r\n");
        return eml.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    void theDocumentAndItsAttachmentsShareOneBudget() {
        byte[] attached = Fixtures.lowRatioDocx(600 * 1024);
        byte[] eml = twoAttachments(attached, attached);
        // the budget of one call is spent by every document in it, not once per document
        try (TikaService service = service(MIB + 100 * 1024)) {
            assertThatThrownBy(() -> service.extractText(eml, null, null, null, false))
                    .hasMessageContaining("max-unpacked-size");
        }
        try (TikaService service = service(2 * MIB)) {
            assertThat(service.extractText(eml, null, null, null, false).text()).startsWith("Body");
        }
    }

    @Test
    void anArchiveWithTwoEntriesOfTheSameNameIsRefused() {
        byte[] duplicate = Fixtures.docxWithDuplicateEntry();
        try (TikaService service = service(TikaService.Settings.DEFAULT_MAX_UNPACKED_BYTES)) {
            assertThatThrownBy(() -> service.extractText(duplicate, null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("two zip entries of the same name");
            assertThatThrownBy(() -> service.extractText(
                            Fixtures.emlWithAttachment("s", "Body", "d.docx", DOCX, duplicate),
                            null,
                            null,
                            null,
                            false))
                    .hasMessageContaining("two zip entries of the same name");
        }
    }

    @Test
    void anEntryThatOnlyTheCentralDirectoryListsIsNeitherCountedNorParsed() {
        byte[] hidden = Fixtures.docxWithHiddenPart(3 * MIB);
        // 3 MiB in the central directory, 1 MiB budget: the parser is handed the entries that were counted only
        try (TikaService service = service(MIB)) {
            assertThat(service.extractText(hidden, null, null, null, false).text())
                    .isEqualTo("Visible");
        }
    }

    @Test
    void theNumberOfEntriesOfAllArchivesOfACallIsBounded() throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(out)) {
            for (int i = 0; i <= TikaService.MAX_ZIP_ENTRIES; i++) {
                zip.putNextEntry(new java.util.zip.ZipEntry("e" + i));
                zip.closeEntry();
            }
        }
        UnpackedSize budget = new UnpackedSize(MIB);
        assertThatThrownBy(() -> budget.check(out.toByteArray()))
                .isInstanceOf(TikaOperationException.class)
                .hasMessageContaining("more than 10000 zip entries");
    }

    @Test
    void anEncryptedPackageIsDecryptedAndBoundedByTheSameLimit() {
        byte[] encrypted = Fixtures.encrypt(Fixtures.lowRatioDocx(3 * MIB), Fixtures.PASSWORD);
        try (TikaService small = service(MIB)) {
            assertThatThrownBy(() -> small.extractText(encrypted, null, Fixtures.PASSWORD, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("max-unpacked-size");
        }
        try (TikaService roomy = service(8 * MIB)) {
            assertThat(roomy.extractText(encrypted, null, Fixtures.PASSWORD, null, false)
                            .text())
                    .hasSize(3 * MIB);
            assertThatThrownBy(() -> roomy.extractText(encrypted, null, "wrong", null, false))
                    .hasMessage("'document' is encrypted and the 'password' parameter is missing or wrong");
        }
    }

    @Test
    void anEncryptedAttachmentIsOpenedWithThePasswordAndBoundedLikeAnyOther() {
        byte[] eml = Fixtures.emlWithAttachment(
                "s", "Body", "e.docx", DOCX, Fixtures.encryptedDocx(Fixtures.PASSWORD, "Secret words"));
        byte[] bomb = Fixtures.emlWithAttachment(
                "s", "Body", "e.docx", DOCX, Fixtures.encrypt(Fixtures.lowRatioDocx(3 * MIB), Fixtures.PASSWORD));
        try (TikaService service = service(MIB)) {
            assertThat(service.extractText(eml, null, Fixtures.PASSWORD, null, false)
                            .text())
                    .endsWith("Secret words");
            assertThatThrownBy(() -> service.extractText(eml, null, null, null, false))
                    .hasMessage("'document' is encrypted and the 'password' parameter is missing or wrong");
            assertThatThrownBy(() -> service.extractText(bomb, null, Fixtures.PASSWORD, null, false))
                    .hasMessageContaining("max-unpacked-size");
        }
    }

    @Test
    void embeddedDocumentsNestedTooDeeplyAreRefusedAtTheDepthBoundary() {
        byte[] message = Fixtures.eml("s", "Innermost");
        int deepest = 0;
        String failure = null;
        try (TikaService service = service(TikaService.Settings.DEFAULT_MAX_UNPACKED_BYTES)) {
            for (int levels = 1; levels <= 40 && failure == null; levels++) {
                message = Fixtures.emlWithAttachment("s", "Level " + levels, "m.eml", "message/rfc822", message);
                try {
                    service.extractText(message, null, null, null, false);
                    deepest = levels;
                } catch (TikaOperationException e) {
                    failure = e.getMessage();
                }
            }
        }
        assertThat(failure)
                .isEqualTo("'document' has embedded documents nested more than " + TikaService.MAX_EMBEDDED_DEPTH
                        + " levels deep (suspected bomb)");
        // every attached message is one level: the last one that fits is the limit itself
        assertThat(deepest).isEqualTo(TikaService.MAX_EMBEDDED_DEPTH);
    }

    private static byte[] mail(String firstPartHeaders, byte[] firstPart, String text) {
        String boundary = "----=_Part_4711";
        String encoded = java.util.Base64.getMimeEncoder(
                        76, "\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII))
                .encodeToString(firstPart);
        return ("From: a@example.org\r\nTo: b@example.org\r\nSubject: s\r\nMIME-Version: 1.0\r\n"
                        + "Content-Type: multipart/mixed; boundary=\"" + boundary + "\"\r\n\r\n"
                        + "--" + boundary + "\r\n" + firstPartHeaders
                        + "Content-Transfer-Encoding: base64\r\n\r\n" + encoded + "\r\n"
                        + "--" + boundary + "\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\n" + text + "\r\n"
                        + "--" + boundary + "--\r\n")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    void aRefusedAttachmentStillFailsTheCallWhenTheTextIsTruncatedAfterIt() {
        byte[] eml = mail(
                "Content-Type: " + DOCX
                        + "; name=\"b.docx\"\r\nContent-Disposition: attachment; filename=\"b.docx\"\r\n",
                Fixtures.lowRatioDocx(3 * MIB),
                "y".repeat(500));
        try (TikaService service = service(MIB)) {
            assertThatThrownBy(() -> service.extractText(eml, null, null, 50, true))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("max-unpacked-size");
        }
    }

    @Test
    void everyEmbeddedByteReadIsChargedToTheBudgetEvenWhenItIsNotAZip() {
        byte[] text = "z".repeat(600 * 1024).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] one = Fixtures.emlWithAttachment("s", "Body", "a.bin", "application/octet-stream", text);
        byte[] two = Fixtures.emlWithAttachment("s", "Body", "inner.eml", "message/rfc822", one);
        try (TikaService service = service(MIB)) {
            // one attachment of 600 KiB (800 KiB as base64 in the mail) fits; the same bytes in two levels do not
            assertThat(service.extractText(one, null, null, null, false).skippedEmbedded())
                    .isNotNull();
            assertThatThrownBy(() -> service.extractText(two, null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("max-unpacked-size");
        }
    }

    @Test
    void theDetectorNeverOpensAnArchiveBeforeItWasChecked() {
        // a [Content_Types].xml of 400 MiB (a few hundred KiB zipped): the detector reads entries
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(out)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("[Content_Types].xml"));
            zip.write("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">".getBytes());
            byte[] chunk = new byte[MIB];
            java.util.Arrays.fill(chunk, (byte) ' ');
            for (int i = 0; i < 400; i++) {
                zip.write(chunk);
            }
            zip.write("</Types>".getBytes());
            zip.closeEntry();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        byte[] bomb = out.toByteArray();
        try (TikaService service = service(8 * MIB)) {
            for (Runnable call : new Runnable[] {
                () -> service.detect(bomb, null),
                () -> service.extractText(bomb, null, null, null, false),
                () -> service.extractText(
                        Fixtures.emlWithAttachment("s", "B", "b.docx", DOCX, bomb), null, null, null, false)
            }) {
                long start = System.nanoTime();
                assertThatThrownBy(call::run)
                        .isInstanceOf(TikaOperationException.class)
                        .hasMessageContaining("max-unpacked-size");
                // refused by the budget while inflating 8 MiB, not after reading 400
                assertThat(java.time.Duration.ofNanos(System.nanoTime() - start))
                        .isLessThan(java.time.Duration.ofSeconds(5));
            }
        }
    }

    @Test
    void aFileProtectedOnlyAgainstWritingOpensWithTheDefaultPasswordWhenNoneIsGiven() {
        byte[] readOnly = Fixtures.encrypt(
                Fixtures.docx("t", "a", "2026-03-04T05:06:07Z", "Open for reading"),
                org.apache.poi.poifs.crypt.Decryptor.DEFAULT_PASSWORD);
        try (TikaService service = service(8 * MIB)) {
            assertThat(service.extractText(readOnly, null, null, null, false).text())
                    .isEqualTo("Open for reading");
            assertThatThrownBy(() -> service.extractText(
                            Fixtures.encryptedDocx(Fixtures.PASSWORD, "x"), null, null, null, false))
                    .hasMessage("'document' is encrypted and the 'password' parameter is missing or wrong");
        }
    }

    /** A parser that hands a bomb to the embedded document extractor and swallows the failure, as Tika's can. */
    static final class SwallowingParser extends org.apache.tika.parser.AbstractParser {
        private static final long serialVersionUID = 1L;

        @Override
        public java.util.Set<org.apache.tika.mime.MediaType> getSupportedTypes(
                org.apache.tika.parser.ParseContext context) {
            return java.util.Set.of(org.apache.tika.mime.MediaType.TEXT_PLAIN);
        }

        @Override
        public void parse(
                java.io.InputStream stream,
                org.xml.sax.ContentHandler handler,
                org.apache.tika.metadata.Metadata metadata,
                org.apache.tika.parser.ParseContext context)
                throws java.io.IOException, org.xml.sax.SAXException {
            org.apache.tika.extractor.EmbeddedDocumentExtractor extractor =
                    context.get(org.apache.tika.extractor.EmbeddedDocumentExtractor.class);
            try {
                extractor.parseEmbedded(
                        new java.io.ByteArrayInputStream(Fixtures.lowRatioDocx(3 * MIB)),
                        new org.xml.sax.helpers.DefaultHandler(),
                        new org.apache.tika.metadata.Metadata(),
                        false);
            } catch (RuntimeException | org.xml.sax.SAXException e) {
                // swallowed, as a parser that tolerates broken parts does
            }
            org.apache.tika.sax.XHTMLContentHandler xhtml =
                    new org.apache.tika.sax.XHTMLContentHandler(handler, metadata);
            xhtml.startDocument();
            xhtml.element("p", "y".repeat(500));
            xhtml.endDocument();
        }
    }

    @Test
    void aFailureThatTheParserSwallowedStillFailsTheCallWhenTheTextOverflowsAfterIt() {
        TikaService.Settings d = TikaService.Settings.defaults();
        TikaService.Settings settings =
                new TikaService.Settings(d.maxDocumentBytes(), 1000, 10_000, 2, 500, 1000, 100, MIB);
        try (TikaService service = new TikaService(
                settings, new SwallowingParser(), (in, metadata) -> org.apache.tika.mime.MediaType.TEXT_PLAIN)) {
            assertThatThrownBy(() -> service.extractText("x".getBytes(), null, null, 50, true))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("max-unpacked-size");
            assertThatThrownBy(() -> service.extractText("x".getBytes(), null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("max-unpacked-size");
        }
    }
}
