/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.kthoms.operaton.connector.pdf.document.PageSize;
import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport;
import io.github.kthoms.operaton.connector.pdf.internal.Documents;
import io.github.kthoms.operaton.connector.pdf.internal.Values;
import io.github.kthoms.operaton.connector.pdf.template.TemplateEngine;
import io.github.kthoms.operaton.connector.pdf.template.TemplateRegistry;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Class: process data or document content reaching an exception message (incident messages are stored in the
 * database and shown in Cockpit). One table over every message-building site of the main code that can see a
 * parameter value, template data or document content: a marker fed through it must never appear in the message of
 * the exception or of any cause that the connector itself created.
 */
class MessageHygieneTest {

    static final String MARKER = PdfTestSupport.MARKER;

    private record Site(String name, Runnable trigger) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private static void action(Object... keysAndValues) {
        PdfAction.execute(PdfService.withDefaults(), params(keysAndValues), null);
    }

    private static void generate(String template, Map<String, Object> data) {
        PdfService.withDefaults().generate(template, null, data, null, null, null, null);
    }

    private static InputStream failingStream() {
        return new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException(MARKER);
            }
        };
    }

    static Stream<Site> sites() {
        byte[] corrupt = PdfTestSupport.corruptPdf();
        Map<Object, Object> nonStringKey = new LinkedHashMap<>();
        nonStringKey.put(MARKER, "x");
        nonStringKey.put(7, "y");
        return Stream.of(
                // Values: one site per typed accessor
                new Site("Values.bool", () -> Values.bool(params("p", MARKER), "p")),
                new Site("Values.integer", () -> Values.integer(params("p", MARKER), "p")),
                new Site("Values.decimal (not a number)", () -> Values.decimal(params("p", MARKER), "p")),
                new Site("Values.decimal (not finite)", () -> Values.decimal(params("p", "Infinity"), "p")),
                // PdfAction / PdfOperation / PageSize: values of parameters
                new Site("PdfOperation.parse", () -> action("operation", MARKER)),
                new Site("PageSize.parse", () -> PageSize.parse(MARKER)),
                new Site(
                        "pageSize parameter",
                        () -> action("operation", "GENERATE", "template", "<p>x</p>", "pageSize", MARKER)),
                new Site(
                        "margin parameter",
                        () -> action("operation", "GENERATE", "template", "<p>x</p>", "margin", MARKER)),
                new Site(
                        "fileName path",
                        () -> action("operation", "GENERATE", "template", "<p>x</p>", "fileName", MARKER + "/x")),
                new Site(
                        "fileName control character",
                        () -> action("operation", "GENERATE", "template", "<p>x</p>", "fileName", MARKER + "\n")),
                new Site(
                        "data of the wrong type",
                        () -> action("operation", "GENERATE", "template", "<p>x</p>", "data", MARKER)),
                new Site(
                        "startPage parameter",
                        () -> action("operation", "EXTRACT_TEXT", "document", corrupt, "startPage", MARKER)),
                // PdfService
                new Site(
                        "PdfService.generate templateName",
                        () -> PdfService.withDefaults().generate(null, MARKER, Map.of(), null, null, null, null)),
                new Site("TemplateRegistry.get", () -> TemplateRegistry.empty().get(MARKER)),
                new Site(
                        "PdfService.extractText (corrupt document)",
                        () -> PdfService.withDefaults().extractText(corrupt, null, null, null, false)),
                new Site(
                        "PdfService.merge (corrupt document)",
                        () -> PdfService.withDefaults().merge(List.of(corrupt, corrupt))),
                new Site(
                        "PdfAction MERGE (corrupt document)",
                        () -> action("operation", "MERGE", "documents", List.of(corrupt, corrupt))),
                // Documents
                new Site("Documents.bytes (stream failure)", () -> Documents.bytes("document", failingStream(), 100)),
                new Site("Documents.bytes (wrong type)", () -> Documents.bytes("document", new MarkerNamed(), 100)),
                new Site(
                        "Documents.allBytes (wrong type)",
                        () -> Documents.allBytes("documents", new MarkerNamed(), PdfService.withDefaults())),
                // HtmlPdfRenderer: values inside the rendered HTML
                new Site("align attribute", () -> generate("<p align=\"{{v}}\">x</p>", Map.of("v", MARKER))),
                new Site("text the font cannot show", () -> generate("<p>{{v}}</p>", Map.of("v", MARKER + "中"))),
                // TemplateEngine: data values
                new Site(
                        "TemplateEngine non-string key",
                        () -> TemplateEngine.compile("x").render(Map.of("m", nonStringKey), 100)),
                new Site(
                        "TemplateEngine unsupported value",
                        () -> TemplateEngine.compile("x").render(Map.of("v", new MarkerNamed()), 100)),
                new Site(
                        "TemplateEngine value over the output limit",
                        () -> TemplateEngine.compile("{{v}}").render(Map.of("v", MARKER), 3)),
                new Site(
                        "TemplateEngine missing section value",
                        () -> TemplateEngine.compile("{{#s}}x{{/s}}").render(Map.of("v", MARKER), 100)));
    }

    /** A data value of an unsupported type; only its class name may be reported. */
    static final class MarkerNamed {}

    @ParameterizedTest(name = "{0}")
    @MethodSource("sites")
    void aMarkerNeverReachesTheMessage(Site site) {
        Throwable thrown = null;
        try {
            site.trigger().run();
        } catch (RuntimeException e) {
            thrown = e;
        }
        assertThat(thrown).as("%s must fail", site.name()).isNotNull();
        assertThat(stackTrace(thrown)).as("%s: full stack trace", site.name()).doesNotContain(MARKER);
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            if (t == thrown || t instanceof PdfOperationException) {
                assertThat(String.valueOf(t.getMessage())).as(site.name()).doesNotContain(MARKER);
            }
        }
    }

    @Test
    void theCorruptDocumentReallyMakesPdfBoxQuoteItsContent() {
        // guards the fixture: if PDFBox stops quoting the marker the table above would pass vacuously
        assertThatThrownBy(() -> org.apache.pdfbox.Loader.loadPDF(PdfTestSupport.corruptPdf()))
                .hasMessageContaining(MARKER);
    }

    static String stackTrace(Throwable thrown) {
        java.io.StringWriter out = new java.io.StringWriter();
        thrown.printStackTrace(new java.io.PrintWriter(out));
        return out.toString();
    }

    @Test
    void mapKeysThatAreNotIdentifiersAreHiddenInDataPaths() {
        Map<String, Object> byEmail = new LinkedHashMap<>();
        byEmail.put("alice@example.com", new MarkerNamed());
        assertThatThrownBy(() -> TemplateEngine.compile("x").render(Map.of("byEmail", byEmail), 100))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("'data.byEmail[key-0]'")
                .hasMessageNotContaining("alice");

        Map<String, Object> mixed = new LinkedHashMap<>();
        mixed.put("name_1", "ok");
        mixed.put("DE89 3704 0044", new MarkerNamed());
        assertThatThrownBy(() -> TemplateEngine.compile("x").render(mixed, 100))
                .hasMessageContaining("'data[key-1]'")
                .hasMessageNotContaining("DE89");
        assertThatThrownBy(() -> TemplateEngine.compile("x").render(Map.of("name_1", new MarkerNamed()), 100))
                .hasMessageContaining("'data.name_1'");
    }

    @Test
    void theChainedCauseKeepsClassAndFramesButNotTheMessage() {
        PdfOperationException thrown = (PdfOperationException) catchThrowable(
                () -> PdfService.withDefaults().extractText(PdfTestSupport.corruptPdf(), null, null, null, false));
        Throwable cause = thrown.getCause();
        assertThat(cause).isInstanceOf(PdfOperationException.LibraryFailure.class);
        assertThat(cause.getMessage()).isEqualTo("java.io.IOException");
        assertThat(cause.getCause()).isNull();
        assertThat(cause.getStackTrace()).isNotEmpty();
        assertThat(cause.getStackTrace()[0].getClassName()).startsWith("org.apache.pdfbox");
        assertThat(stackTrace(thrown)).contains("java.io.IOException").doesNotContain(MARKER);
    }

    @Test
    void theCauseIsStillChainedForTheLogs() {
        assertThatThrownBy(() ->
                        PdfService.withDefaults().extractText(PdfTestSupport.corruptPdf(), null, null, null, false))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("cannot be read as a PDF (IOException)")
                .hasCauseInstanceOf(PdfOperationException.LibraryFailure.class);
    }
}
