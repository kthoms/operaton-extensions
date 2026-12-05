/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.operation;

import static io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport.pages;
import static io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.document.FontConfig;
import io.github.kthoms.operaton.connector.pdf.document.PageSize;
import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import io.github.kthoms.operaton.connector.pdf.template.TemplateRegistry;
import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.variable.value.FileValue;

/** Boundary inputs of the operations (margins, page ranges, limits), without an engine. */
class PdfBoundaryTest {

    private final PdfService service = PdfService.withDefaults();

    private static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private byte[] generate(String body, Object... extra) {
        Map<String, Object> parameters = params("operation", "GENERATE", "template", body);
        parameters.putAll(params(extra));
        try {
            return ((FileValue) PdfAction.execute(service, parameters, null).get("document"))
                    .getValue()
                    .readAllBytes();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"10", "10.0", "60", "35.5"})
    void marginsInsideTheClosedRangeAreAccepted(String margin) {
        assertThat(pages(generate("<p>x</p>", "margin", margin))).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"9.99", "60.01", "0", "-5"})
    void marginsOutsideTheRangeFail(String margin) {
        assertThatThrownBy(() -> generate("<p>x</p>", "margin", margin))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("between 10 and 60");
    }

    @ParameterizedTest
    @ValueSource(strings = {"NaN", "Infinity", "-Infinity", "1e999"})
    void nonFiniteMarginParametersFailNamingTheParameter(String margin) {
        assertThatThrownBy(() -> generate("<p>x</p>", "margin", margin))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("'margin' must be a finite number");
        assertThatThrownBy(() -> generate("<p>x</p>", "margin", Double.valueOf(margin)))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("'margin' must be a finite number");
    }

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void nonFiniteMarginsFailInTheServiceAndTheSettings(double margin) {
        assertThatThrownBy(() -> service.generate("<p>x</p>", null, Map.of(), null, null, margin, null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("between 10 and 60");
        assertThatThrownBy(() -> new PdfService.Settings(PageSize.A4, margin, false, FontConfig.builtIn(), 1, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("between 10 and 60");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\nb.pdf", "a\u0000b.pdf", "a\tb.pdf", "\u007f.pdf", "..", ".", "a/b.pdf", "a\\b.pdf"})
    void fileNamesWithControlCharactersOrPathsFail(String fileName) {
        assertThatThrownBy(() -> generate("<p>x</p>", "fileName", fileName))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("'fileName' must");
    }

    @Test
    void anOrdinaryFileNameIsAccepted() {
        assertThat(PdfAction.execute(
                                service,
                                params(
                                        "operation",
                                        "GENERATE",
                                        "template",
                                        "<p>x</p>",
                                        "fileName",
                                        "Rechnung 2026 (1).pdf"),
                                null)
                        .get("document"))
                .isInstanceOfSatisfying(
                        FileValue.class, file -> assertThat(file.getFilename()).isEqualTo("Rechnung 2026 (1).pdf"));
    }

    @Test
    void settingsRejectInvalidLimitsAndMargins() {
        assertThatThrownBy(() -> new PdfService.Settings(PageSize.A4, 9.99, false, FontConfig.builtIn(), 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PdfService.Settings(PageSize.A4, 60.01, false, FontConfig.builtIn(), 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PdfService.Settings(PageSize.A4, 20, false, FontConfig.builtIn(), 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PdfService.Settings(PageSize.A4, 20, false, FontConfig.builtIn(), 1, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void extractPageRangeBoundaries() {
        byte[] two = mergeBytes(generate("<p>first</p>"), generate("<p>second</p>"));

        assertThat(extract(two, "startPage", 2, "endPage", 2))
                .contains("second")
                .doesNotContain("first");
        assertThat(extract(two, "startPage", 1, "endPage", 1)).contains("first").doesNotContain("second");
        assertThat(extract(two, "endPage", 2)).contains("first").contains("second");
        for (Object[] range : new Object[][] {{0, 1}, {1, 3}, {2, 1}, {-1, 1}, {3, 3}}) {
            assertThatThrownBy(() -> extract(two, "startPage", range[0], "endPage", range[1]))
                    .as("range %s-%s", range[0], range[1])
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessageContaining("Invalid page range");
        }
    }

    @Test
    void integerParametersRejectFractionsAndOverflow() {
        byte[] pdf = generate("<p>x</p>");
        assertThatThrownBy(() -> extract(pdf, "startPage", 1.5))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("'startPage' must be an integer");
        assertThatThrownBy(() -> extract(pdf, "endPage", 3_000_000_000L))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("'endPage' must be an integer");
        assertThatThrownBy(() -> extract(pdf, "endPage", "1.0"))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("'endPage' must be an integer");
    }

    @Test
    void documentSizeLimitIsExactlyInclusive() {
        byte[] pdf = generate("<p>x</p>");
        PdfService exact = limited(pdf.length, 10);
        PdfService oneLess = limited(pdf.length - 1, 10);

        assertThat((String) PdfAction.execute(exact, params("operation", "EXTRACT_TEXT", "document", pdf), null)
                        .get("text"))
                .contains("x");
        assertThatThrownBy(() -> PdfAction.execute(oneLess, params("operation", "EXTRACT_TEXT", "document", pdf), null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("maxDocumentBytes");
        assertThatThrownBy(() -> PdfAction.execute(
                        oneLess, params("operation", "EXTRACT_TEXT", "document", new ByteArrayInputStream(pdf)), null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("maxDocumentBytes");
        assertThat((String) PdfAction.execute(
                                exact,
                                params("operation", "EXTRACT_TEXT", "document", new ByteArrayInputStream(pdf)),
                                null)
                        .get("text"))
                .contains("x");
    }

    @Test
    void mergePageLimitIsExactlyInclusive() {
        byte[] pdf = generate("<p>x</p>");
        assertThat(PdfAction.execute(
                        limited(50L * 1024 * 1024, 2),
                        params("operation", "MERGE", "documents", List.of(pdf, pdf)),
                        null))
                .containsEntry("pages", 2);
        assertThatThrownBy(() -> PdfAction.execute(
                        limited(50L * 1024 * 1024, 1),
                        params("operation", "MERGE", "documents", List.of(pdf, pdf)),
                        null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("maxPages");
    }

    @Test
    void mergedOutputKeepsOrderOfManyDocuments() {
        List<byte[]> parts = List.of(generate("<p>one</p>"), generate("<p>two</p>"), generate("<p>three</p>"));
        byte[] merged = mergeBytes(parts.toArray(new byte[0][]));
        assertThat(pages(merged)).isEqualTo(3);
        assertThat(text(merged)).containsSubsequence("one", "two", "three");
    }

    @Test
    void generateNeverProducesAnEmptyOutputForEmptyData() {
        assertThat(pages(generate("<p>static</p>", "data", Map.of()))).isEqualTo(1);
        assertThatCode(() -> generate("<p>static</p>", "data", null)).doesNotThrowAnyException();
    }

    @Test
    void nullOperationAndMissingBlankValuesFail() {
        assertThatThrownBy(() -> PdfAction.execute(service, params("operation", null), null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("'operation' is required");
        assertThatThrownBy(() -> PdfAction.execute(service, params("operation", ""), null))
                .isInstanceOf(PdfOperationException.class);
        assertThatThrownBy(() -> PdfAction.execute(service, params("operation", "generate"), null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Exactly one of 'template' and 'templateName'");
        assertThatThrownBy(() -> generate("<p>x</p>", "templateName", "n"))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Exactly one of 'template' and 'templateName'");
    }

    private PdfService limited(long maxBytes, int maxPages) {
        return new PdfService(
                new PdfService.Settings(PageSize.A4, 20, false, FontConfig.builtIn(), maxBytes, maxPages),
                TemplateRegistry.empty());
    }

    private byte[] mergeBytes(byte[]... documents) {
        try {
            return ((FileValue) PdfAction.execute(
                                    service, params("operation", "MERGE", "documents", List.of(documents)), null)
                            .get("document"))
                    .getValue()
                    .readAllBytes();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private String extract(byte[] pdf, Object... extra) {
        Map<String, Object> parameters = params("operation", "EXTRACT_TEXT", "document", pdf);
        parameters.putAll(params(extra));
        return (String) PdfAction.execute(service, parameters, null).get("text");
    }
}
