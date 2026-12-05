/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.document;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

/** Helpers to read generated PDFs back. */
public final class PdfTestSupport {

    private PdfTestSupport() {}

    public static String text(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setLineSeparator("\n");
            return stripper.getText(document).replaceAll("[ \\t]+", " ");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static int pages(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return document.getNumberOfPages();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The DejaVu Sans TrueType file from the test WebJar, copied to a temporary file. */
    public static Path dejaVu(Path directory) throws IOException {
        Path file = directory.resolve("DejaVuSans.ttf");
        try (InputStream in = PdfTestSupport.class
                .getClassLoader()
                .getResourceAsStream("META-INF/resources/webjars/dejavu-sans/1.0.0/fonts/dejavu-sans-webfont.ttf")) {
            if (in == null) {
                throw new IllegalStateException("the DejaVu WebJar is not on the test class path");
            }
            Files.write(file, in.readAllBytes());
        }
        return file;
    }

    /** A marker that PDFBox quotes from a document into its parser message (the filter name of /Encrypt). */
    public static final String MARKER = "SECRETMARKER9f3a";

    /** A corrupt PDF whose parser error message quotes {@link #MARKER}. */
    public static byte[] corruptPdf() {
        String header = "%PDF-1.4\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n"
                + "2 0 obj\n<< /Type /Pages /Kids [ ] /Count 0 >>\nendobj\n";
        String xref = "xref\n0 3\n0000000000 65535 f \n0000000009 00000 n \n0000000058 00000 n \n";
        String pdf = header
                + xref
                + "trailer\n<< /Root 1 0 R /Size 3 /Encrypt << /Filter /" + MARKER + " >> >>\nstartxref\n"
                + header.length() + "\n%%EOF";
        return pdf.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
    }
}
