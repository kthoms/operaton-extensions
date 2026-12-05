/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.operation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.document.FontConfig;
import io.github.kthoms.operaton.connector.pdf.document.PageSize;
import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import io.github.kthoms.operaton.connector.pdf.template.TemplateRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * Class: work driven by process data has a bound. One table over every limit of the three operations: the limit
 * itself passes, one more fails loudly.
 */
class LimitsTest {

    private static final PdfService UNLIMITED = service(10, 1L << 30, 1 << 30, 1 << 30, 10_000, 1L << 30);

    private static PdfService service(
            int maxMergeDocuments,
            long maxMergeBytes,
            int maxTextLength,
            int maxHtmlLength,
            int maxPages,
            long maxBytes) {
        return new PdfService(
                new PdfService.Settings(
                        PageSize.A4,
                        20,
                        false,
                        FontConfig.builtIn(),
                        maxBytes,
                        maxPages,
                        maxMergeDocuments,
                        maxMergeBytes,
                        maxTextLength,
                        maxHtmlLength),
                TemplateRegistry.empty());
    }

    private static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private static byte[] generate(String template, Map<String, Object> data) {
        try {
            return ((FileValue) PdfAction.execute(
                                    PdfService.withDefaults(),
                                    params("operation", "GENERATE", "template", template, "data", data),
                                    null)
                            .get("document"))
                    .getValue()
                    .readAllBytes();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] merged(byte[] pdf, int copies) {
        try {
            return ((FileValue) PdfAction.execute(
                                    UNLIMITED,
                                    params(
                                            "operation",
                                            "MERGE",
                                            "documents",
                                            java.util.Collections.nCopies(copies, pdf)),
                                    null)
                            .get("document"))
                    .getValue()
                    .readAllBytes();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One limit: the service for a limit value, the operation that sits exactly at the limit, the message. */
    private record Limit(
            String name,
            long limit,
            Function<Long, PdfService> serviceFor,
            BiConsumer<PdfService, Void> operation,
            String message) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Limit> limits() {
        byte[] one = generate("<p>x</p>", Map.of());
        byte[] three = merged(one, 3);
        String text =
                (String) PdfAction.execute(UNLIMITED, params("operation", "EXTRACT_TEXT", "document", three), null)
                        .get("text");
        String longHtml = "<p>{{v}}</p>";
        Map<String, Object> longData = Map.of("v", "x".repeat(20));
        int renderedLength = "<p>".length() + 20 + "</p>".length();

        return Stream.of(
                new Limit(
                        "MERGE maxMergeDocuments",
                        3,
                        l -> service(l.intValue(), 1L << 30, 1 << 30, 1 << 30, 10_000, 1L << 30),
                        (s, v) -> PdfAction.execute(
                                s, params("operation", "MERGE", "documents", List.of(one, one, one)), null),
                        "maxMergeDocuments"),
                new Limit(
                        "MERGE maxMergeBytes",
                        2L * one.length,
                        l -> service(2, l, 1 << 30, 1 << 30, 10_000, 1L << 30),
                        (s, v) -> PdfAction.execute(
                                s, params("operation", "MERGE", "documents", List.of(one, one)), null),
                        "maxMergeBytes"),
                new Limit(
                        "EXTRACT_TEXT maxPages (whole document)",
                        3,
                        l -> service(2, 1L << 30, 1 << 30, 1 << 30, l.intValue(), 1L << 30),
                        (s, v) -> PdfAction.execute(s, params("operation", "EXTRACT_TEXT", "document", three), null),
                        "maxPages"),
                new Limit(
                        "EXTRACT_TEXT maxPages (page range)",
                        2,
                        l -> service(2, 1L << 30, 1 << 30, 1 << 30, l.intValue(), 1L << 30),
                        (s, v) -> PdfAction.execute(
                                s,
                                params("operation", "EXTRACT_TEXT", "document", three, "startPage", 2, "endPage", 3),
                                null),
                        "maxPages"),
                new Limit(
                        "EXTRACT_TEXT maxTextLength",
                        text.length(),
                        l -> service(2, 1L << 30, l.intValue(), 1 << 30, 10_000, 1L << 30),
                        (s, v) -> PdfAction.execute(s, params("operation", "EXTRACT_TEXT", "document", three), null),
                        "maxTextLength"),
                new Limit(
                        "GENERATE maxHtmlLength (inline template)",
                        "<p>x</p>".length(),
                        l -> service(2, 1L << 30, 1 << 30, l.intValue(), 10_000, 1L << 30),
                        (s, v) -> PdfAction.execute(s, params("operation", "GENERATE", "template", "<p>x</p>"), null),
                        "maxHtmlLength"),
                new Limit(
                        "GENERATE maxHtmlLength (rendered output)",
                        renderedLength,
                        l -> service(2, 1L << 30, 1 << 30, l.intValue(), 10_000, 1L << 30),
                        (s, v) -> PdfAction.execute(
                                s, params("operation", "GENERATE", "template", longHtml, "data", longData), null),
                        "maxHtmlLength"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("limits")
    void theLimitPassesAndOneLessFailsLoudly(Limit limit) {
        limit.operation().accept(limit.serviceFor().apply(limit.limit()), null);

        assertThatThrownBy(() -> limit.operation().accept(limit.serviceFor().apply(limit.limit() - 1), null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining(limit.message());
    }

    @Test
    void extractedTextIsNeverTruncatedSilently() {
        byte[] one = generate("<p>some words on the page</p>", Map.of());
        PdfService tiny = service(2, 1L << 30, 5, 1 << 30, 10_000, 1L << 30);

        assertThatThrownBy(() -> PdfAction.execute(tiny, params("operation", "EXTRACT_TEXT", "document", one), null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("maxTextLength");
    }

    @Test
    void settingsRejectInvalidNewLimits() {
        assertThatThrownBy(() -> service(1, 1, 1, 1, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service(2, 0, 1, 1, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service(2, 1, 0, 1, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service(2, 1, 1, 0, 1, 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
