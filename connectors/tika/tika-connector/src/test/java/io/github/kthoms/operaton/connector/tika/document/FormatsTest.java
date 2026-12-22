/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.tika.Fixtures;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/** Detection, text, metadata and language of the formats the connector bundles, with exact expectations. */
class FormatsTest {

    static final TikaService SERVICE = new TikaService(TikaService.Settings.defaults());

    @AfterAll
    static void close() {
        SERVICE.close();
    }

    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String ODT = "application/vnd.oasis.opendocument.text";

    private static String text(byte[] document, String fileName) {
        return SERVICE.extractText(document, fileName, null, null, false).text();
    }

    @Test
    void detectsTheMediaTypeFromTheContentWithoutAFileName() {
        assertThat(SERVICE.detect(Fixtures.docx("t", "a", "2026-03-04T05:06:07Z", "x"), null))
                .isEqualTo(DOCX);
        assertThat(SERVICE.detect(Fixtures.xlsx("S", new String[] {"a"}), null)).isEqualTo(XLSX);
        assertThat(SERVICE.detect(Fixtures.odt("t", "a", "x"), null)).isEqualTo(ODT);
        assertThat(SERVICE.detect(Fixtures.html("t", "a", "d", "<p>x</p>"), null))
                .isEqualTo("text/html");
        assertThat(SERVICE.detect(Fixtures.eml("s", "b"), null)).isEqualTo("message/rfc822");
        assertThat(SERVICE.detect("plain text\n".getBytes(StandardCharsets.UTF_8), null))
                .isEqualTo("text/plain");
        assertThat(SERVICE.detect(Fixtures.pdfHeader(), null)).isEqualTo("application/pdf");
        assertThat(SERVICE.detect(Fixtures.pngHeader(), null)).isEqualTo("image/png");
        assertThat(SERVICE.detect(new byte[] {1, 2, 3, 4, 5, (byte) 200, (byte) 201}, null))
                .isEqualTo("application/octet-stream");
    }

    @Test
    void theFileNameIsAHintThatRefinesTheDetection() {
        byte[] csv = "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8);

        assertThat(SERVICE.detect(csv, null)).isEqualTo("text/plain");
        assertThat(SERVICE.detect(csv, "data.csv")).isEqualTo("text/csv");
    }

    @Test
    void supportsExactlyTheTypesWithAParserOnTheClassPath() {
        assertThat(SERVICE.supports(DOCX)).isTrue();
        assertThat(SERVICE.supports("text/html")).isTrue();
        assertThat(SERVICE.supports("message/rfc822")).isTrue();
        assertThat(SERVICE.supports("application/pdf")).isFalse();
        assertThat(SERVICE.supports("image/png")).isFalse();
        assertThat(SERVICE.supports("application/octet-stream")).isFalse();
    }

    private static final String PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation";

    @Test
    void readsPresentationsRichTextAndBinaryWorkbooks() {
        byte[] pptx = Fixtures.pptx("Slide one", "Slide two");
        byte[] rtf = Fixtures.rtf("Hello RTF", "Second paragraph");
        byte[] xls = Fixtures.xls("Invoices", new String[] {"No", "Amount"}, new String[] {"4711", "99.50"});

        assertThat(SERVICE.detect(pptx, null)).isEqualTo(PPTX);
        assertThat(SERVICE.detect(rtf, null)).isEqualTo("application/rtf");
        assertThat(SERVICE.detect(xls, null)).isEqualTo("application/vnd.ms-excel");
        assertThat(SERVICE.supports(PPTX)).isTrue();
        assertThat(SERVICE.supports("application/rtf")).isTrue();
        assertThat(SERVICE.supports("application/vnd.ms-excel")).isTrue();

        assertThat(text(pptx, null)).isEqualTo("Slide one\n\nSlide two");
        assertThat(text(rtf, null)).isEqualTo("Hello RTF\nSecond paragraph");
        assertThat(text(xls, null)).isEqualTo("Invoices\n\tNo\tAmount\n\t4711\t99.50");
    }

    @Test
    void extractsTheTextOfEveryBundledFormat() {
        assertThat(text(Fixtures.docx("Invoice 4711", "Alice", "2026-03-04T05:06:07Z", "Hello Tika", "Second"), null))
                .isEqualTo("Hello Tika\nSecond");
        assertThat(text(Fixtures.xlsx("Invoices", new String[] {"No", "Amount"}, new String[] {"4711", "99.50"}), null))
                .isEqualTo("Invoices\n\tNo\tAmount\n\t4711\t99.50");
        assertThat(text(Fixtures.odt("Contract", "Bob", "Hello ODF", "Second"), null))
                .isEqualTo("Hello ODF\nSecond");
        assertThat(text(Fixtures.html("Page", "Carol", "A description", "<h1>Heading</h1><p>Body text</p>"), null))
                .isEqualTo("Heading\nBody text");
        assertThat(text(Fixtures.eml("Invoice 4711", "Please find the invoice."), null))
                .isEqualTo("Please find the invoice.");
        assertThat(text("Just some text\n".getBytes(StandardCharsets.UTF_8), null))
                .isEqualTo("Just some text");
    }

    @Test
    void theTextIsTheBodyOnlyNotTheTitleOfTheHead() {
        String text = text(Fixtures.html("The Title", "Carol", "A description", "<p>Body</p>"), null);

        assertThat(text).isEqualTo("Body").doesNotContain("The Title");
    }

    @Test
    void returnsTheDetectedMediaTypeWithTheText() {
        TikaService.ExtractedText extracted = SERVICE.extractText(Fixtures.eml("s", "body"), null, null, null, false);

        assertThat(extracted.mediaType()).isEqualTo("message/rfc822");
        assertThat(extracted.truncated()).isFalse();
    }

    @Test
    void decodesTextInTheCharsetOfTheDocument() {
        String greeting = "Grüße aus München, wir wünschen Ihnen schöne Feiertage und viele Grüße";

        assertThat(text(greeting.getBytes(StandardCharsets.UTF_8), null)).isEqualTo(greeting);
        assertThat(text(greeting.getBytes(StandardCharsets.ISO_8859_1), "letter.txt"))
                .isEqualTo(greeting);
        assertThat(text(Fixtures.html("Seite", "Carol", "Beschreibung", "<p>Grüße aus München</p>"), null))
                .isEqualTo("Grüße aus München");
    }

    @Test
    void legacyEightBitTextWithoutAFileNameIsNotRecognisedAsTextAndFailsLoudly() {
        byte[] latin1 = "Grüße aus München, wir wünschen Ihnen schöne Feiertage und viele Grüße"
                .getBytes(StandardCharsets.ISO_8859_1);

        assertThat(SERVICE.detect(latin1, null)).isEqualTo("application/octet-stream");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> text(latin1, null))
                .isInstanceOf(TikaOperationException.class)
                .hasMessageContaining("No Tika parser for the media type application/octet-stream");
    }

    @Test
    void stripsLeadingAndTrailingWhitespaceButKeepsTheWhitespaceInside() {
        assertThat(text("   hello  world \t\n\n".getBytes(StandardCharsets.UTF_8), null))
                .isEqualTo("hello  world");
    }

    @Test
    void extractsTheMetadataOfAWordDocument() {
        Map<String, Object> metadata = SERVICE.extractMetadata(
                        Fixtures.docx("Invoice 4711", "Alice", "2026-03-04T05:06:07Z", "Hello"), null, null)
                .metadata();

        assertThat(metadata)
                .containsEntry("Content-Type", DOCX)
                .containsEntry("dc:title", "Invoice 4711")
                .containsEntry("dc:creator", "Alice")
                .containsEntry("dcterms:created", "2026-03-04T05:06:07Z");
    }

    @Test
    void extractsTheMetadataOfAnOpenDocumentText() {
        Map<String, Object> metadata = SERVICE.extractMetadata(Fixtures.odt("Contract", "Bob", "Hello"), null, null)
                .metadata();

        assertThat(metadata)
                .containsEntry("Content-Type", ODT)
                .containsEntry("dc:title", "Contract")
                .containsEntry("dc:creator", "Bob");
    }

    @Test
    void extractsTheMetadataOfAnHtmlPage() {
        Map<String, Object> metadata = SERVICE.extractMetadata(
                        Fixtures.html("Page", "Carol", "A description", "<p>Body</p>"), null, null)
                .metadata();

        assertThat(metadata)
                .containsEntry("dc:title", "Page")
                .containsEntry("dc:creator", "Carol")
                .containsEntry("dc:description", "A description")
                .containsEntry("Content-Language", "en");
    }

    @Test
    void extractsTheMetadataOfAnEmailWithMultipleValuesAsAList() {
        Map<String, Object> metadata = SERVICE.extractMetadata(Fixtures.eml("Invoice 4711", "Body"), null, null)
                .metadata();

        assertThat(metadata)
                .containsEntry("Content-Type", "message/rfc822")
                .containsEntry("dc:title", "Invoice 4711")
                .containsEntry("Message:From-Email", "alice@example.org")
                .containsEntry("Message:From-Name", "Alice Example")
                .containsEntry("Message-To", List.of("bob@example.org", "carol@example.org"))
                .containsEntry("dcterms:created", "2026-03-04T05:06:07Z");
    }

    @Test
    void theMetadataIsSortedByFieldNameAndSerializable() throws Exception {
        Map<String, Object> metadata =
                SERVICE.extractMetadata(Fixtures.eml("s", "b"), null, null).metadata();

        assertThat(new java.util.ArrayList<>(metadata.keySet())).isSorted();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream stream = new java.io.ObjectOutputStream(out)) {
            stream.writeObject(metadata);
        }
        assertThat(out.size()).isPositive();
    }

    @Test
    void detectsTheLanguageOfTextInSeveralLanguages() {
        assertThat(SERVICE.detectLanguage("The quick brown fox jumps over the lazy dog and runs through the forest."))
                .satisfies(language -> {
                    assertThat(language.language()).isEqualTo("en");
                    assertThat(language.confidence()).isEqualTo("HIGH");
                    assertThat(language.score()).isGreaterThan(0.9);
                });
        assertThat(SERVICE.detectLanguage(
                                "Der schnelle braune Fuchs springt über den faulen Hund und läuft durch den" + " Wald.")
                        .language())
                .isEqualTo("de");
        assertThat(SERVICE.detectLanguage(
                                "Le renard brun rapide saute par-dessus le chien paresseux et court dans la forêt.")
                        .language())
                .isEqualTo("fr");
    }

    @Test
    void detectsTheLanguageOfADocumentFromItsText() {
        byte[] docx = Fixtures.docx(
                "t",
                "a",
                "2026-03-04T05:06:07Z",
                "Ceci est un document en français qui parle de factures et de paiements.");

        assertThat(SERVICE.detectLanguage(docx, null, null).language()).isEqualTo("fr");
    }

    @Test
    void reportsUndeterminedWhenThereIsNoLanguageToFind() {
        TikaService.Language language = SERVICE.detectLanguage("1234 5678 9012");

        assertThat(language.language()).isEqualTo("und");
        assertThat(language.confidence()).isEqualTo("NONE");
        assertThat(language.score()).isZero();
    }

    @Test
    void onlyTheFirstCharactersOfALongTextAreExamined() {
        String english = "The quick brown fox jumps over the lazy dog and runs through the forest. ";
        String german = "Der schnelle braune Fuchs springt über den faulen Hund und läuft durch den Wald. ";
        int sample = TikaService.LANGUAGE_SAMPLE_CHARS;

        String text = english.repeat(sample / english.length() + 1).substring(0, sample) + german.repeat(2000);

        assertThat(SERVICE.detectLanguage(text).language()).isEqualTo("en");
    }
}
