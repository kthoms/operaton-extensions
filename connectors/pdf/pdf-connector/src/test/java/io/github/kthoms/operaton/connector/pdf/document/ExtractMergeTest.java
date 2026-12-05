/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.document;

import static io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport.pages;
import static io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.template.TemplateRegistry;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;

class ExtractMergeTest {

    private final PdfService service = PdfService.withDefaults();

    private byte[] document(String... paragraphs) {
        StringBuilder html = new StringBuilder();
        for (String paragraph : paragraphs) {
            html.append("<p>").append(paragraph).append("</p>");
        }
        return service.generate(html.toString(), null, Map.of(), null, null, null, null)
                .bytes();
    }

    /** Three pages with a marker on each, forced by page-sized filler. */
    private byte[] threePages() {
        List<Map<String, String>> rows = IntStream.range(0, 200)
                .mapToObj(i -> Map.of("line", "Marker " + i))
                .toList();
        PdfService.Document document = service.generate(
                "{{#rows}}<p>{{line}}</p>{{/rows}}", null, Map.of("rows", rows), null, null, null, null);
        assertThat(document.pages()).isGreaterThanOrEqualTo(3);
        return document.bytes();
    }

    @Test
    void extractsTheTextOfAllPages() {
        byte[] pdf = threePages();

        PdfService.ExtractedText extracted = service.extractText(pdf, null, null, null, false);

        assertThat(extracted.pages()).isEqualTo(pages(pdf));
        assertThat(extracted.text()).contains("Marker 0").contains("Marker 199");
        assertThat(extracted.text()).doesNotContain("\r");
    }

    @Test
    void extractsAPageRange() {
        byte[] pdf = threePages();
        String first = service.extractText(pdf, null, 1, 1, false).text();
        String second = service.extractText(pdf, null, 2, 2, false).text();

        assertThat(first).contains("Marker 0").doesNotContain("Marker 199");
        assertThat(second).doesNotContain("Marker 0 ").doesNotContain("Marker 199");
        assertThat(first + second).doesNotContain("Marker 199");
    }

    @Test
    void invalidPageRangesFail() {
        byte[] pdf = document("one page");

        assertThatThrownBy(() -> service.extractText(pdf, null, 2, null, false))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Invalid page range for a document of 1 pages");
        assertThatThrownBy(() -> service.extractText(pdf, null, 0, 1, false))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Invalid page range");
        assertThatThrownBy(() -> service.extractText(pdf, null, 1, 5, false))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Invalid page range for a document of 1 pages");
    }

    @Test
    void sortByPositionReadsTheSameContent() {
        byte[] pdf = document("alpha beta", "gamma");

        assertThat(service.extractText(pdf, null, null, null, true).text())
                .contains("alpha beta")
                .contains("gamma");
    }

    @Test
    void notAPdfFails() {
        assertThatThrownBy(() -> service.extractText("not a pdf".getBytes(), null, null, null, false))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("cannot be read as a PDF");
        assertThatThrownBy(() -> service.merge(List.of(document("a"), "garbage".getBytes())))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("documents[1] cannot be read as a PDF");
    }

    @Test
    void encryptedDocumentNeedsThePassword() throws IOException {
        byte[] encrypted = encrypt(document("secret contents"), "s3cret");

        assertThatThrownBy(() -> service.extractText(encrypted, null, null, null, false))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("cannot be read as a PDF");
        assertThatThrownBy(() -> service.extractText(encrypted, "wrong", null, null, false))
                .isInstanceOf(PdfOperationException.class);
        assertThat(service.extractText(encrypted, "s3cret", null, null, false).text())
                .contains("secret contents");
        assertThatThrownBy(() -> service.merge(List.of(document("a"), encrypted)))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("documents[1]");
    }

    private static byte[] encrypt(byte[] pdf, String userPassword) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            StandardProtectionPolicy policy =
                    new StandardProtectionPolicy("owner-" + userPassword, userPassword, new AccessPermission());
            policy.setEncryptionKeyLength(128);
            document.protect(policy);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void mergesInOrderAndCountsPages() {
        byte[] first = document("FIRST-DOCUMENT");
        byte[] second = threePages();
        byte[] third = document("THIRD-DOCUMENT");

        PdfService.Document merged = service.merge(List.of(first, second, third));

        assertThat(merged.pages()).isEqualTo(pages(first) + pages(second) + pages(third));
        assertThat(pages(merged.bytes())).isEqualTo(merged.pages());
        String text = text(merged.bytes());
        assertThat(text.indexOf("FIRST-DOCUMENT")).isGreaterThanOrEqualTo(0).isLessThan(text.indexOf("Marker 0"));
        assertThat(text.indexOf("Marker 199")).isLessThan(text.indexOf("THIRD-DOCUMENT"));
    }

    @Test
    void mergeNeedsAtLeastTwoDocuments() {
        assertThatThrownBy(() -> service.merge(List.of(document("a"))))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("at least two documents, got 1");
        assertThatThrownBy(() -> service.merge(List.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("got 0");
    }

    @Test
    void mergePageLimitIsEnforcedBeforeMerging() {
        PdfService limited = new PdfService(
                new PdfService.Settings(PageSize.A4, 20, false, FontConfig.builtIn(), 10 * 1024 * 1024, 3),
                TemplateRegistry.empty());
        byte[] three = threePages();

        assertThatThrownBy(() -> limited.merge(List.of(three, three)))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("limit of 3 (maxPages)");
    }

    @Test
    void inputSizeLimitIsEnforced() {
        byte[] pdf = document("a");
        PdfService tiny = new PdfService(
                new PdfService.Settings(PageSize.A4, 20, false, FontConfig.builtIn(), 100, 10),
                TemplateRegistry.empty());

        assertThatThrownBy(() -> tiny.extractText(pdf, null, null, null, false))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("maxDocumentBytes");
        assertThatThrownBy(() -> tiny.merge(List.of(pdf, pdf)))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("maxDocumentBytes");
    }

    @Test
    void concurrentCallsDoNotInterfere() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<String>> calls = new ArrayList<>();
            for (int i = 0; i < 32; i++) {
                String marker = "MARKER-" + i;
                calls.add(() -> {
                    byte[] pdf = service.generate(
                                    "<h1>{{m}}</h1><p>{{m}}</p>", null, Map.of("m", marker), null, null, null, null)
                            .bytes();
                    return service.extractText(pdf, null, null, null, false).text() + "|" + marker;
                });
            }
            for (Future<String> result : executor.invokeAll(calls)) {
                String[] parts = result.get().split("\\|");
                assertThat(parts[0]).contains(parts[1]);
                assertThat(parts[0].split(parts[1], -1)).hasSize(3);
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
