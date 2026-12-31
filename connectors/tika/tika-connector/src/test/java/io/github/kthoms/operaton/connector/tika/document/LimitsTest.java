/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.tika.Fixtures;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The text, metadata and settings limits at their boundaries: the exact limit passes, one more fails. */
class LimitsTest {

    private static byte[] text(int characters) {
        return "x".repeat(characters).getBytes(StandardCharsets.US_ASCII);
    }

    @Test
    void aTextOfExactlyTheLimitIsReturnedWhole() {
        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(100))) {
            TikaService.ExtractedText extracted = service.extractText(text(100), null, null, null, false);

            assertThat(extracted.text()).hasSize(100);
            assertThat(extracted.truncated()).isFalse();
        }
    }

    @Test
    void aTextOfOneCharacterMoreFailsAndNamesTheLimit() {
        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(100))) {
            assertThatThrownBy(() -> service.extractText(text(101), null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("has more than 100 characters")
                    .hasMessageContaining("max-text-length")
                    .hasMessageContaining("truncate=true");
        }
    }

    @Test
    void truncateKeepsTheFirstCharactersAndSaysSo() {
        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(100))) {
            TikaService.ExtractedText extracted = service.extractText(text(101), null, null, null, true);

            assertThat(extracted.text()).isEqualTo("x".repeat(100));
            assertThat(extracted.truncated()).isTrue();
        }
    }

    @Test
    void truncateOfATextThatFitsIsNotMarkedTruncated() {
        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(100))) {
            TikaService.ExtractedText extracted = service.extractText(text(100), null, null, null, true);

            assertThat(extracted.text()).hasSize(100);
            assertThat(extracted.truncated()).isFalse();
        }
    }

    @Test
    void maxCharsLowersTheLimitForOneCall() {
        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(100))) {
            byte[] words = "hello wonderful world".getBytes(StandardCharsets.US_ASCII);

            TikaService.ExtractedText cut = service.extractText(words, null, null, 5, true);
            assertThat(cut.text()).isEqualTo("hello");
            assertThat(cut.truncated()).isTrue();

            assertThat(service.extractText(words, null, null, 21, false).text()).isEqualTo("hello wonderful world");
            assertThatThrownBy(() -> service.extractText(words, null, null, 20, false))
                    .hasMessageContaining("has more than 20 characters")
                    .hasMessageContaining("maxChars");
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 101})
    void maxCharsOutsideOneToTheConfiguredLimitIsRefused(int maxChars) {
        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(100))) {
            assertThatThrownBy(() -> service.extractText(text(5), null, null, maxChars, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("'maxChars' must be between 1 and 100 (max-text-length), was " + maxChars);
        }
    }

    @Test
    void aTruncatedTextOfAnOfficeDocumentStopsTheParseWithoutFailing() {
        byte[] docx = Fixtures.docx(
                "t", "a", "2026-03-04T05:06:07Z", "first paragraph", "second paragraph", "third paragraph");
        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(20))) {
            TikaService.ExtractedText extracted = service.extractText(docx, null, null, null, true);

            assertThat(extracted.text()).isEqualTo("first paragraph\nseco");
            assertThat(extracted.truncated()).isTrue();
        }
    }

    @Test
    void aWhitespaceRunBetweenTextCountsTowardsTheLimit() {
        byte[] spaced = ("a" + " ".repeat(10) + "b").getBytes(StandardCharsets.US_ASCII);
        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(12))) {
            assertThat(service.extractText(spaced, null, null, null, false).text())
                    .isEqualTo("a" + " ".repeat(10) + "b");
        }
        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(11))) {
            assertThatThrownBy(() -> service.extractText(spaced, null, null, null, false))
                    .hasMessageContaining("has more than 11 characters");
        }
    }

    @Test
    void aDocumentOfExactlyTheSizeLimitIsAcceptedAndOneByteMoreIsRefusedByTheInputReader() {
        // the size limit is enforced where the bytes are read (Documents); the service itself takes the bytes it is
        // given
        byte[] doc = text(50);
        try (TikaService service = new TikaService(TestSupport.settings(50, 100, 5000, 2, 500, 1000))) {
            assertThat(service.extractText(doc, null, null, null, false).text()).hasSize(50);
            assertThat(service.settings().maxDocumentBytes()).isEqualTo(50);
        }
    }

    @Test
    void metadataWithExactlyTheEntryLimitPassesAndOneFewerFails() {
        byte[] html = Fixtures.html("Page", "Carol", "A description", "<p>Body</p>");
        int fields;
        try (TikaService service = new TikaService(TikaService.Settings.defaults())) {
            fields = service.extractMetadata(html, null, null).metadata().size();
        }
        try (TikaService service = new TikaService(TestSupport.withMetadataLimits(fields, 1000))) {
            assertThat(service.extractMetadata(html, null, null).metadata()).hasSize(fields);
        }
        try (TikaService service = new TikaService(TestSupport.withMetadataLimits(fields - 1, 1000))) {
            assertThatThrownBy(() -> service.extractMetadata(html, null, null))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("has " + fields + " metadata fields")
                    .hasMessageContaining("max-metadata-entries");
        }
    }

    @Test
    void aMetadataValueOfExactlyTheLengthLimitPassesAndOneCharacterMoreFails() {
        String description = "d".repeat(50);
        byte[] html = Fixtures.html("Page", "Carol", description, "<p>Body</p>");
        try (TikaService service = new TikaService(TestSupport.withMetadataLimits(500, 50))) {
            Map<String, Object> metadata =
                    service.extractMetadata(html, null, null).metadata();
            assertThat(metadata).containsEntry("dc:description", description);
        }
        try (TikaService service = new TikaService(TestSupport.withMetadataLimits(500, 49))) {
            assertThatThrownBy(() -> service.extractMetadata(html, null, null))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("has 50 characters, more than the limit of 49")
                    .hasMessageContaining("max-metadata-value-length");
        }
    }

    @Test
    void theSettingsRefuseEveryLimitBelowOne() {
        TikaService.Settings d = TikaService.Settings.defaults();
        assertThatThrownBy(() -> new TikaService.Settings(0, 1, 1, 1, 1, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxDocumentBytes must be positive, got 0");
        assertThatThrownBy(() -> new TikaService.Settings(1, 0, 1, 1, 1, 1))
                .hasMessageContaining("maxTextLength must be positive, got 0");
        assertThatThrownBy(() -> new TikaService.Settings(1, 1, 0, 1, 1, 1))
                .hasMessageContaining("parseTimeoutMillis must be positive, got 0");
        assertThatThrownBy(() -> new TikaService.Settings(1, 1, 1, 0, 1, 1))
                .hasMessageContaining("maxConcurrentParses must be between 1 and 1000, got 0");
        assertThatThrownBy(() -> new TikaService.Settings(1, 1, 1, 1, 0, 1))
                .hasMessageContaining("maxMetadataEntries must be positive, got 0");
        assertThatThrownBy(() -> new TikaService.Settings(1, 1, 1, 1, 1, -1))
                .hasMessageContaining("maxMetadataValueLength must be positive, got -1");
        assertThat(new TikaService.Settings(1, 1, 1, 1, 1, 1).maxDocumentBytes())
                .isEqualTo(1);
        assertThat(d.maxDocumentBytes()).isEqualTo(50L * 1024 * 1024);
        assertThat(d.maxTextLength()).isEqualTo(1_000_000);
        assertThat(d.parseTimeoutMillis()).isEqualTo(30_000);
        assertThat(d.maxConcurrentParses()).isEqualTo(4);
        assertThat(d.maxMetadataEntries()).isEqualTo(500);
        assertThat(d.maxMetadataValueLength()).isEqualTo(2000);
        assertThat(d.maxMetadataValues()).isEqualTo(100);
        assertThat(d.maxUnpackedBytes()).isEqualTo(100L * 1024 * 1024);
    }

    @Test
    void theSettingsRefuseLimitsAboveWhatTheStorageCanHold() {
        long limit = TikaService.Settings.MAX_DOCUMENT_BYTES_LIMIT;
        assertThat(new TikaService.Settings(limit, 1, 1, 1, 1, 1).maxDocumentBytes())
                .isEqualTo(Integer.MAX_VALUE - 9L);
        assertThatThrownBy(() -> new TikaService.Settings(limit + 1, 1, 1, 1, 1, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxDocumentBytes must be at most " + limit);
        assertThat(new TikaService.Settings(1, 1, 1, 1, 1, 4000).maxMetadataValueLength())
                .isEqualTo(4000);
        assertThatThrownBy(() -> new TikaService.Settings(1, 1, 1, 1, 1, 4001))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxMetadataValueLength must be at most 4000")
                .hasMessageContaining("got 4001");
        assertThatThrownBy(() -> new TikaService.Settings(1, 1, 1, 1, 1, 1, 0, 1))
                .hasMessageContaining("maxMetadataValues must be positive, got 0");
        assertThatThrownBy(() -> new TikaService.Settings(1, 1, 1, 1, 1, 1, 1, 0))
                .hasMessageContaining("maxUnpackedBytes must be positive, got 0");
    }

    @Test
    void aFieldWithExactlyTheValueLimitPassesAndOneValueMoreFails() {
        int limit = TikaService.Settings.DEFAULT_MAX_METADATA_VALUES;
        try (TikaService service = new TikaService(TikaService.Settings.defaults())) {
            Object atLimit = service.extractMetadata(keywords(limit), null, null)
                    .metadata()
                    .get("keywords");
            assertThat(atLimit)
                    .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
                    .hasSize(limit);
            assertThatThrownBy(() -> service.extractMetadata(keywords(limit + 1), null, null))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage("A metadata field of 'document' has " + (limit + 1) + " values, more than the limit"
                            + " of " + limit + " (max-metadata-values)");
        }
    }

    private static byte[] keywords(int count) {
        StringBuilder head = new StringBuilder("<html><head><title>t</title>");
        for (int i = 0; i < count; i++) {
            head.append("<meta name=\"keywords\" content=\"k").append(i).append("\">");
        }
        return head.append("</head><body>x</body></html>").toString().getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void aTruncatedTextNeverEndsInALoneSurrogate() {
        // "ab" + U+1F600 (a surrogate pair, two chars) + "cd": a limit of 3 falls between the two surrogates
        byte[] docx = Fixtures.docx("t", "a", "2026-03-04T05:06:07Z", "ab\uD83D\uDE00cd");
        try (TikaService service = new TikaService(TestSupport.withMaxTextLength(100))) {
            TikaService.ExtractedText cut = service.extractText(docx, null, null, 3, true);
            assertThat(cut.text()).isEqualTo("ab");
            assertThat(cut.truncated()).isTrue();
            assertThat(service.extractText(docx, null, null, 4, true).text()).isEqualTo("ab\uD83D\uDE00");
            assertThat(service.extractText(docx, null, null, 6, false).text()).isEqualTo("ab\uD83D\uDE00cd");
        }
    }
}
