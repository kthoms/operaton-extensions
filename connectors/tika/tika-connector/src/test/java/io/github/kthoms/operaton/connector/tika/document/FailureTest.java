/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.tika.Fixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Encrypted, malformed, unsupported, empty and hostile documents fail loudly, and the messages quote no content. */
class FailureTest {

    static final TikaService SERVICE = new TikaService(TikaService.Settings.defaults());

    /** A text that must never reach a message, a stack trace or a variable. */
    private static final String MARKER = "SENSITIVE-MARKER-9f3a";

    @AfterAll
    static void close() {
        SERVICE.close();
    }

    /** Runs every operation on the document and applies the assertions to each failure. */
    private static void everyOperationFails(byte[] document, String password, Consumer<TikaOperationException> check) {
        assertThatThrownBy(() -> SERVICE.extractText(document, null, password, null, false))
                .isInstanceOfSatisfying(TikaOperationException.class, check);
        assertThatThrownBy(() -> SERVICE.extractMetadata(document, null, password))
                .isInstanceOfSatisfying(TikaOperationException.class, check);
        assertThatThrownBy(() -> SERVICE.detectLanguage(document, null, password))
                .isInstanceOfSatisfying(TikaOperationException.class, check);
    }

    @Test
    void anEncryptedDocumentWithoutAPasswordFails() {
        byte[] encrypted = Fixtures.encryptedDocx(Fixtures.PASSWORD, "Top secret " + MARKER);

        everyOperationFails(encrypted, null, e -> {
            assertThat(e).hasMessage("'document' is encrypted and the 'password' parameter is missing or wrong");
            assertThat(TestSupport.stackTrace(e)).doesNotContain(MARKER);
        });
    }

    @Test
    void anEncryptedDocumentWithTheWrongPasswordFails() {
        byte[] encrypted = Fixtures.encryptedDocx(Fixtures.PASSWORD, "Top secret");

        everyOperationFails(
                encrypted,
                "not-the-password",
                e -> assertThat(e)
                        .hasMessage("'document' is encrypted and the 'password' parameter is missing or wrong"));
    }

    @Test
    void anEncryptedDocumentIsReadWithTheRightPassword() {
        byte[] encrypted = Fixtures.encryptedDocx(Fixtures.PASSWORD, "Top secret", "Second line");

        assertThat(SERVICE.extractText(encrypted, null, Fixtures.PASSWORD, null, false)
                        .text())
                .isEqualTo("Top secret\nSecond line");
        assertThat(SERVICE.extractMetadata(encrypted, null, Fixtures.PASSWORD).metadata())
                .containsEntry("dc:title", "Secret");
    }

    @Test
    void anEncryptedDocumentIsDetectedAsProtectedOoxmlAndSupported() {
        byte[] encrypted = Fixtures.encryptedDocx(Fixtures.PASSWORD, "x");

        assertThat(SERVICE.detect(encrypted, null)).isEqualTo("application/x-tika-ooxml-protected");
        assertThat(SERVICE.supports("application/x-tika-ooxml-protected")).isTrue();
    }

    @Test
    void aMalformedWordDocumentFailsInsteadOfYieldingAnEmptyText() {
        byte[] malformed = Fixtures.wordZip(
                "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p>"
                        + MARKER);

        everyOperationFails(malformed, null, e -> {
            assertThat(e)
                    .hasMessage("'document' is malformed or only partly readable: Tika reported a problem with it or"
                            + " with a part of it (an embedded document, a malformed part) in its metadata");
            assertThat(TestSupport.stackTrace(e)).doesNotContain(MARKER);
        });
    }

    @Test
    void aWordDocumentThatIsTruncatedInTheMiddleOfTheZipFails() {
        byte[] docx = Fixtures.docx("t", "a", "2026-03-04T05:06:07Z", "Hello " + MARKER);
        byte[] truncated = java.util.Arrays.copyOf(docx, docx.length / 2);

        assertThatThrownBy(() -> SERVICE.extractText(truncated, null, null, null, false))
                .isInstanceOf(TikaOperationException.class)
                .satisfies(e -> assertThat(TestSupport.stackTrace(e)).doesNotContain(MARKER));
    }

    @Test
    void aDocumentOfATypeWithoutAParserFailsAndNamesTheType() {
        everyOperationFails(
                Fixtures.pngHeader(),
                null,
                e -> assertThat(e)
                        .hasMessageContaining("No Tika parser for the media type image/png")
                        .hasMessageContaining("PDF has the pdf connector"));
        everyOperationFails(
                Fixtures.pdfHeader(),
                null,
                e -> assertThat(e).hasMessageContaining("No Tika parser for the media type application/pdf"));
    }

    @Test
    void randomBytesFailAsUnsupportedOctetStream() {
        everyOperationFails(
                new byte[] {1, 2, 3, 4, 5, (byte) 200, (byte) 201},
                null,
                e -> assertThat(e).hasMessageContaining("No Tika parser for the media type application/octet-stream"));
    }

    @Test
    void anEmptyDocumentFailsForEveryOperation() {
        assertThatThrownBy(() -> SERVICE.detect(new byte[0], null))
                .isInstanceOf(TikaOperationException.class)
                .hasMessage("'document' is empty");
        everyOperationFails(new byte[0], null, e -> assertThat(e).hasMessage("'document' is empty"));
    }

    @Test
    void aBlankTextHasAnUndeterminedLanguage() {
        assertThat(SERVICE.detectLanguage("   \n")).isEqualTo(new TikaService.Language("und", "NONE", 0));
    }

    @Test
    void aDocumentWithoutTextHasAnUndeterminedLanguage() {
        byte[] empty = Fixtures.docx("t", "a", "2026-03-04T05:06:07Z");

        assertThat(SERVICE.detectLanguage(empty, null, null)).isEqualTo(new TikaService.Language("und", "NONE", 0));
    }

    @Test
    void aHostileMetadataFieldNameNeverReachesAMessage() {
        // an HTML page names metadata fields itself (<meta name="...">): none of the names may be quoted
        byte[] warning = ("<html><head><meta name=\"X-TIKA:EXCEPTION:" + MARKER + "\" content=\"v\"></head>"
                        + "<body>x</body></html>")
                .getBytes(StandardCharsets.UTF_8);

        everyOperationFails(warning, null, e -> {
            assertThat(e.getMessage()).doesNotContain(MARKER);
            assertThat(TestSupport.stackTrace(e)).doesNotContain(MARKER);
        });
    }

    @Test
    void aMetadataFieldNameIsNotQuotedWhenItsValueIsTooLongOrHasTooManyValues() {
        String longValue = "v".repeat(60);
        String manyValues = "<meta name=\"f-" + MARKER + "\" content=\"1\">"
                + "<meta name=\"f-" + MARKER + "\" content=\"2\">"
                + "<meta name=\"f-" + MARKER + "\" content=\"3\">";
        byte[] longHtml = ("<html><head><meta name=\"f-" + MARKER + "\" content=\"" + longValue
                        + "\"></head><body>x</body></html>")
                .getBytes(StandardCharsets.UTF_8);
        byte[] manyHtml =
                ("<html><head>" + manyValues + "</head><body>x</body></html>").getBytes(StandardCharsets.UTF_8);

        try (TikaService service = new TikaService(new TikaService.Settings(
                1024 * 1024, 1000, 10_000, 2, 500, 50, 2, TikaService.Settings.DEFAULT_MAX_UNPACKED_BYTES))) {
            assertThatThrownBy(() -> service.extractMetadata(longHtml, null, null))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage("A metadata value of 'document' has 60 characters, more than the limit of 50"
                            + " (max-metadata-value-length)");
            assertThatThrownBy(() -> service.extractMetadata(manyHtml, null, null))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage("A metadata field of 'document' has 3 values, more than the limit of 2"
                            + " (max-metadata-values)");
        }
    }

    @Test
    void aZipBombIsRefusedByTheTextExtraction() {
        // 40 MiB of one character in a few kilobytes of zip; a high text limit lets the zip bomb check act first
        byte[] bomb = Fixtures.zipBombDocx(40);
        assertThat(bomb.length).isLessThan(200_000);
        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(100_000_000))) {
            assertThatThrownBy(() -> service.extractText(bomb, null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("suspected zip bomb");
        }
    }

    @Test
    void aZipBombIsRefusedByTheMetadataExtractionAndTheLanguageDetection() {
        byte[] bomb = Fixtures.zipBombDocx(40);

        assertThatThrownBy(() -> SERVICE.extractMetadata(bomb, null, null))
                .isInstanceOf(TikaOperationException.class)
                .hasMessageContaining("suspected zip bomb");
        assertThatThrownBy(() -> SERVICE.detectLanguage(bomb, null, null))
                .isInstanceOf(TikaOperationException.class)
                .hasMessageContaining("suspected zip bomb");
    }

    @Test
    void anExternalEntityInAnXmlDocumentIsNotResolved(@TempDir Path directory) throws IOException {
        Path secret = Files.writeString(directory.resolve("secret.txt"), MARKER);
        String xml = "<?xml version=\"1.0\"?><!DOCTYPE doc [<!ENTITY xxe SYSTEM \"" + secret.toUri() + "\">]>"
                + "<doc>before &xxe; after</doc>";

        TikaService.ExtractedText extracted =
                SERVICE.extractText(xml.getBytes(StandardCharsets.UTF_8), null, null, null, false);

        assertThat(extracted.text()).isEqualTo("before  after").doesNotContain(MARKER);
    }

    @Test
    void anExternalEntityInAWordDocumentIsNotResolved(@TempDir Path directory) throws IOException {
        Path secret = Files.writeString(directory.resolve("secret.txt"), MARKER);
        byte[] docx = Fixtures.wordZip("<?xml version=\"1.0\"?><!DOCTYPE w:document [<!ENTITY xxe SYSTEM \""
                + secret.toUri() + "\">]><w:document"
                + " xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r>"
                + "<w:t>before &xxe; after</w:t></w:r></w:p></w:body></w:document>");

        TikaService.ExtractedText extracted = SERVICE.extractText(docx, null, null, null, false);

        assertThat(extracted.text()).isEqualTo("before  after").doesNotContain(MARKER);
    }

    @Test
    void aRemoteExternalEntityIsNotFetched() {
        // an address nothing listens on: a fetch would fail or hang, an unresolved entity yields an empty text
        String xml = "<?xml version=\"1.0\"?><!DOCTYPE doc [<!ENTITY xxe SYSTEM \"http://127.0.0.1:9/never\">]>"
                + "<doc>before &xxe; after</doc>";

        assertThat(SERVICE.extractText(xml.getBytes(StandardCharsets.UTF_8), null, null, null, false)
                        .text())
                .isEqualTo("before  after");
    }

    @Test
    void anExponentialEntityExpansionEndsQuicklyWithinTheTextLimitOrFails() {
        // "billion laughs": nine levels of ten references each; an expanding parser would produce 10^9 characters
        StringBuilder dtd = new StringBuilder("<!ENTITY a0 \"lol\">");
        for (int i = 1; i <= 9; i++) {
            dtd.append("<!ENTITY a").append(i).append(" \"");
            dtd.append(("&a" + (i - 1) + ";").repeat(10)).append("\">");
        }
        byte[] xml =
                ("<?xml version=\"1.0\"?><!DOCTYPE doc [" + dtd + "]><doc>&a9;</doc>").getBytes(StandardCharsets.UTF_8);

        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(1000))) {
            Object outcome = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    java.time.Duration.ofSeconds(20),
                    () -> attempt(() -> service.extractText(xml, null, null, null, true)));

            if (outcome instanceof TikaService.ExtractedText extracted) {
                assertThat(extracted.text().length()).isLessThanOrEqualTo(1000);
            } else {
                assertThat(outcome).isInstanceOf(TikaOperationException.class);
            }
        }
    }

    /** Runs the call; a failure with the extension's exception is an acceptable outcome, a hang or an error is not. */
    private static Object attempt(java.util.concurrent.Callable<Object> call) {
        try {
            return call.call();
        } catch (TikaOperationException e) {
            return e;
        } catch (Exception e) {
            throw new AssertionError("unexpected failure", e);
        }
    }
}
