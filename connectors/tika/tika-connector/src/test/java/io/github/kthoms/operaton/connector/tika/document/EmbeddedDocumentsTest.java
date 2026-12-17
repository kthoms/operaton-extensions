/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.tika.Fixtures;
import java.util.Arrays;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * Documents inside documents: the attachments of an e-mail. The text of a readable attachment is part of the text, an
 * attachment that Tika cannot read (encrypted, malformed) fails the whole call, and an attachment of a type without a
 * parser is left out without a warning (README, "Embedded documents").
 */
class EmbeddedDocumentsTest {

    static final TikaService SERVICE = new TikaService(TikaService.Settings.defaults());

    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    /** A text that must never reach a message or a stack trace. */
    private static final String MARKER = "SENSITIVE-MARKER-9f3a";

    @AfterAll
    static void close() {
        SERVICE.close();
    }

    private static byte[] docx(String text) {
        return Fixtures.docx("t", "a", "2026-03-04T05:06:07Z", text);
    }

    @Test
    void theTextOfAReadableAttachmentFollowsTheBodyAndTheParsersAreListed() {
        byte[] eml = Fixtures.emlWithAttachment("s", "Body words", "a.docx", DOCX, docx("Attached words"));

        TikaService.ExtractedText extracted = SERVICE.extractText(eml, null, null, null, false);

        assertThat(extracted.mediaType()).isEqualTo("message/rfc822");
        assertThat(extracted.text()).startsWith("Body words").endsWith("Attached words");
        assertThat(SERVICE.detectLanguage(eml, null, null).language()).isNotEmpty();
    }

    @Test
    void anAttachmentCountsAgainstTheTextLimitLikeTheBody() {
        byte[] eml = Fixtures.emlWithAttachment("s", "Body", "a.docx", DOCX, docx("A".repeat(300)));
        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(100))) {
            assertThatThrownBy(() -> service.extractText(eml, null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("more than 100 characters");
            TikaService.ExtractedText truncated = service.extractText(eml, null, null, null, true);
            assertThat(truncated.truncated()).isTrue();
            assertThat(truncated.text()).hasSize(100);
        }
    }

    @Test
    void nestedMessagesAreReadDownToTheInnermostAttachment() {
        byte[] inner = Fixtures.emlWithAttachment("inner", "Inner body", "a.docx", DOCX, docx("Attached words"));
        byte[] middle = Fixtures.emlWithAttachment("middle", "Middle body", "inner.eml", "message/rfc822", inner);
        byte[] outer = Fixtures.emlWithAttachment("outer", "Outer body", "middle.eml", "message/rfc822", middle);

        String text = SERVICE.extractText(outer, null, null, null, false).text();

        assertThat(text).contains("Outer body", "Middle body", "Inner body", "Attached words");
        assertThat(text.indexOf("Outer body")).isLessThan(text.indexOf("Middle body"));
        assertThat(text.indexOf("Inner body")).isLessThan(text.indexOf("Attached words"));
    }

    @Test
    void anEncryptedAttachmentFailsTheWholeCallAndTheMessageQuotesNothing() {
        byte[] encrypted = Fixtures.encryptedDocx(Fixtures.PASSWORD, "Secret " + MARKER);
        byte[] eml = Fixtures.emlWithAttachment("s", "Body words " + MARKER, "e.docx", DOCX, encrypted);

        assertEmbeddedFailure(eml, ENCRYPTED);
    }

    @Test
    void aMalformedAttachmentFailsTheWholeCallAndTheMessageQuotesNothing() {
        byte[] good = docx("Attached " + MARKER);
        byte[] truncated = Arrays.copyOf(good, good.length / 2);
        byte[] eml = Fixtures.emlWithAttachment("s", "Body words", "t.docx", DOCX, truncated);

        assertEmbeddedFailure(eml, CORRUPT);
    }

    @Test
    void aMalformedPartInsideAnAttachedContainerFailsTheWholeCall() {
        byte[] malformed = Fixtures.wordZip(
                "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p>"
                        + MARKER);
        byte[] eml = Fixtures.emlWithAttachment("s", "Body words", "m.docx", DOCX, malformed);

        assertEmbeddedFailure(eml, MALFORMED);
    }

    @Test
    void anEncryptedAttachmentInsideANestedMessageFailsTheWholeCall() {
        byte[] encrypted = Fixtures.encryptedDocx(Fixtures.PASSWORD, "Secret " + MARKER);
        byte[] inner = Fixtures.emlWithAttachment("inner", "Inner body", "e.docx", DOCX, encrypted);
        byte[] outer = Fixtures.emlWithAttachment("outer", "Outer body", "inner.eml", "message/rfc822", inner);

        assertEmbeddedFailure(outer, ENCRYPTED);
    }

    @Test
    void anAttachmentOfATypeWithoutAParserIsLeftOutAndReportedByTypeAndCount() {
        byte[] eml = Fixtures.emlWithAttachment("s", "Body words", "a.pdf", "application/pdf", Fixtures.pdfHeader());

        TikaService.ExtractedText extracted = SERVICE.extractText(eml, null, null, null, false);

        assertThat(extracted.text()).isEqualTo("Body words");
        assertThat(extracted.skippedEmbedded()).isEqualTo("application/pdf=1");
        assertThat(SERVICE.extractMetadata(eml, null, null).skippedEmbedded()).isEqualTo("application/pdf=1");
        // no file name and no content in the report
        assertThat(extracted.skippedEmbedded()).doesNotContain("a.pdf");
    }

    @Test
    void nothingIsReportedWhenEverythingWasRead() {
        byte[] eml = Fixtures.emlWithAttachment("s", "Body", "a.docx", DOCX, docx("Attached"));

        assertThat(SERVICE.extractText(eml, null, null, null, false).skippedEmbedded())
                .isEmpty();
        assertThat(SERVICE.extractText(docx("plain"), null, null, null, false).skippedEmbedded())
                .isEmpty();
    }

    @Test
    void skippedTypesAreCountedSortedAndBounded() {
        byte[] first = Fixtures.emlWithAttachment("s", "Body", "a.pdf", "application/pdf", Fixtures.pdfHeader());
        byte[] png = Fixtures.pngHeader();
        byte[] second = Fixtures.emlWithAttachment("s", "Body", "p.png", "image/png", png);
        byte[] wrapped = Fixtures.emlWithAttachment("o", "Outer", "first.eml", "message/rfc822", first);
        byte[] both = Fixtures.emlWithAttachment("o2", "Outer2", "wrapped.eml", "message/rfc822", wrapped);
        byte[] withPng = Fixtures.emlWithAttachment("o3", "Outer3", "second.eml", "message/rfc822", second);

        assertThat(SERVICE.extractText(both, null, null, null, false).skippedEmbedded())
                .isEqualTo("application/pdf=1");
        assertThat(SERVICE.extractText(withPng, null, null, null, false).skippedEmbedded())
                .isEqualTo("image/png=1");
    }

    @Test
    void anAttachmentIsParsedWithTheServicesOwnParserAndNeverReadsTheTikaConfigFile() {
        String previous = System.getProperty("tika.config");
        // a configuration that does not exist: a default parser for the attachment would try to read it and fail
        System.setProperty("tika.config", "/nonexistent/tika-config-" + MARKER + ".xml");
        try {
            byte[] eml = Fixtures.emlWithAttachment("s", "Body words", "a.docx", DOCX, docx("Attached words"));
            assertThat(SERVICE.extractText(eml, null, null, null, false).text()).endsWith("Attached words");
        } finally {
            if (previous == null) {
                System.clearProperty("tika.config");
            } else {
                System.setProperty("tika.config", previous);
            }
        }
    }

    @Test
    void aShortTextAttachmentIsDecodedByTheServicesCharsetDetectors() {
        // without the service's own detectors Tika's default ones guess an EBCDIC charset for short ASCII text
        byte[] eml = Fixtures.emlWithAttachment(
                "s", "Body words", "note.txt", "application/octet-stream", "See attached note".getBytes());

        assertThat(SERVICE.extractText(eml, null, null, null, false).text()).endsWith("See attached note");
    }

    private static final String MALFORMED = "'document' is malformed or only partly readable: Tika reported a problem"
            + " with it or with a part of it (an embedded document, a malformed part) in its metadata";
    private static final String ENCRYPTED = "'document' is encrypted and the 'password' parameter is missing or wrong";
    private static final String CORRUPT = "'document' is not a readable ZIP archive (EOFException)";

    private static void assertEmbeddedFailure(byte[] eml, String message) {
        for (Runnable call : new Runnable[] {
            () -> SERVICE.extractText(eml, null, null, null, false),
            () -> SERVICE.extractMetadata(eml, null, null),
            () -> SERVICE.detectLanguage(eml, null, null)
        }) {
            assertThatThrownBy(call::run)
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage(message)
                    .satisfies(e -> assertThat(TestSupport.stackTrace(e)).doesNotContain(MARKER));
        }
    }
}
