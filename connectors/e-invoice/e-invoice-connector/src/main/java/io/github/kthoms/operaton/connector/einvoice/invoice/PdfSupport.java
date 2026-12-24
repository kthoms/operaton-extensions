/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.common.PDMetadata;
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.mustangproject.ZUGFeRD.IZUGFeRDExporter;
import org.mustangproject.ZUGFeRD.PDFAConformanceLevel;
import org.mustangproject.ZUGFeRD.Profiles;
import org.mustangproject.ZUGFeRD.ZUGFeRDExporterFromPDFA;
import org.mustangproject.ZUGFeRD.ZUGFeRDVisualizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The PDF side of ZUGFeRD and Factur-X: reads the embedded invoice XML out of a PDF with PDFBox, renders an invoice
 * as a PDF/A-3 document and embeds the XML in a PDF/A-1 or PDF/A-3 document with the Mustang library. Every failure
 * is an exception (the Mustang importer logs and swallows PDF errors; this class does not use it). Reading is bounded:
 * the embedded file is read through a bounded stream, so a compression bomb stops at {@code maxDocumentBytes}.
 * Stateless and thread-safe.
 */
final class PdfSupport {

    /** The attachment names of the standards: ZUGFeRD 1 and 2 (any case), Factur-X and XRechnung. */
    private static final Set<String> INVOICE_FILE_NAMES =
            Set.of("factur-x.xml", "zugferd-invoice.xml", "xrechnung.xml");

    private static final Logger LOG = LoggerFactory.getLogger(PdfSupport.class);

    private static final int MAX_XMP_BYTES = 1024 * 1024;
    private static final Pattern PDFA_PART_3 = Pattern.compile("pdfaid:part\\s*(=\\s*\"3\"|>\\s*3\\s*<)");
    private static final int MAX_TREE_DEPTH = 16;
    private static final int MAX_ATTACHMENTS = 1_000;

    private PdfSupport() {}

    /** Whether the bytes start with the PDF signature. */
    static boolean isPdf(byte[] bytes) {
        return bytes.length >= 5
                && bytes[0] == '%'
                && bytes[1] == 'P'
                && bytes[2] == 'D'
                && bytes[3] == 'F'
                && bytes[4] == '-';
    }

    /**
     * The invoice XML of a PDF and whether the PDF identifies itself as PDF/A-3.
     *
     * @param xml the embedded invoice XML
     * @param pdfA3 whether the XMP metadata of the PDF carries the PDF/A identification part 3
     */
    record Extracted(byte[] xml, boolean pdfA3) {}

    /**
     * The invoice XML embedded in a PDF.
     *
     * @throws EInvoiceDataException when the PDF cannot be read, is encrypted, has no invoice attachment, has more
     *     than one, or the attachment is over the limit
     */
    static Extracted extractXml(byte[] pdf, Settings settings) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(document.getDocumentCatalog());
            PDEmbeddedFilesNameTreeNode tree = names.getEmbeddedFiles();
            if (tree == null) {
                throw new EInvoiceDataException(
                        "The PDF has no embedded files, so it holds no ZUGFeRD, Factur-X or XRechnung invoice");
            }
            Found found = new Found();
            walk(tree, 0, found, settings);
            if (found.xml == null) {
                throw new EInvoiceDataException(
                        "The PDF has embedded files, but none is named factur-x.xml, zugferd-invoice.xml or xrechnung.xml");
            }
            return new Extracted(found.xml, identifiesAsPdfA3(document));
        } catch (InvalidPasswordException e) {
            throw new EInvoiceDataException("The PDF is encrypted and cannot be read");
        } catch (IOException e) {
            throw EInvoiceDataException.libraryFailure("The PDF cannot be read", e);
        }
    }

    private static boolean identifiesAsPdfA3(PDDocument document) throws IOException {
        PDMetadata metadata = document.getDocumentCatalog().getMetadata();
        if (metadata == null) {
            return false;
        }
        try (InputStream in = metadata.createInputStream()) {
            // the XMP packet of a PDF is small; a larger one is read only as far as the limit
            String xmp = new String(in.readNBytes(MAX_XMP_BYTES), StandardCharsets.UTF_8);
            return PDFA_PART_3.matcher(xmp).find();
        }
    }

    private static final class Found {
        byte[] xml;
        int attachments;
    }

    private static void walk(PDNameTreeNode<PDComplexFileSpecification> node, int depth, Found found, Settings settings)
            throws IOException {
        if (depth > MAX_TREE_DEPTH) {
            throw new EInvoiceDataException(
                    "The PDF nests its embedded file tree deeper than %d levels".formatted(MAX_TREE_DEPTH));
        }
        Map<String, PDComplexFileSpecification> files = node.getNames();
        if (files != null) {
            for (Map.Entry<String, PDComplexFileSpecification> entry : files.entrySet()) {
                if (++found.attachments > MAX_ATTACHMENTS) {
                    throw new EInvoiceDataException(
                            "The PDF has more than %d embedded files".formatted(MAX_ATTACHMENTS));
                }
                String name = entry.getValue().getFilename();
                if (name == null || !INVOICE_FILE_NAMES.contains(name.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                if (found.xml != null) {
                    throw new EInvoiceDataException("The PDF has more than one embedded invoice XML");
                }
                PDEmbeddedFile embedded = entry.getValue().getEmbeddedFile();
                if (embedded == null) {
                    throw new EInvoiceDataException("The embedded invoice file of the PDF has no content");
                }
                found.xml = readBounded(embedded, settings.maxDocumentBytes());
            }
        }
        List<PDNameTreeNode<PDComplexFileSpecification>> kids = node.getKids();
        if (kids != null) {
            for (PDNameTreeNode<PDComplexFileSpecification> kid : kids) {
                walk(kid, depth + 1, found, settings);
            }
        }
    }

    private static byte[] readBounded(PDEmbeddedFile file, long limit) throws IOException {
        try (InputStream in = file.createInputStream()) {
            byte[] bytes = in.readNBytes((int) Math.min(limit + 1, Integer.MAX_VALUE - 8));
            if (bytes.length > limit) {
                throw new EInvoiceDataException(
                        "The embedded invoice XML is larger than the limit of %d bytes (maxDocumentBytes)"
                                .formatted(limit));
            }
            return bytes;
        }
    }

    /**
     * Renders an invoice as a PDF/A-3 document with the layout of the Mustang visualizer.
     *
     * @param xml the invoice XML written or checked by this connector
     * @param language {@code EN}, {@code DE} or {@code FR}
     * @throws EInvoiceDataException when the library cannot render the invoice
     */
    static byte[] render(byte[] xml, String language) {
        ZUGFeRDVisualizer.Language lang;
        try {
            lang = ZUGFeRDVisualizer.Language.valueOf(language.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new EInvoiceOperationException("Unknown language '%s'; known: EN, DE, FR".formatted(language), e);
        }
        byte[] pdf;
        try {
            pdf = new ZUGFeRDVisualizer().toPDF(new String(xml, StandardCharsets.UTF_8), lang);
        } catch (RuntimeException e) {
            throw EInvoiceDataException.libraryFailure("The invoice cannot be rendered as a PDF", e);
        }
        if (pdf == null || pdf.length == 0) {
            // the visualizer logs its failure and returns null; the log names the cause
            throw new EInvoiceDataException(
                    "The invoice cannot be rendered as a PDF (the Mustang visualizer produced none; see its log)");
        }
        return pdf;
    }

    private static boolean hasInvoiceXml(byte[] pdf, Settings settings) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDEmbeddedFilesNameTreeNode tree =
                    new PDDocumentNameDictionary(document.getDocumentCatalog()).getEmbeddedFiles();
            if (tree == null) {
                return false;
            }
            Found found = new Found();
            walk(tree, 0, found, settings);
            return found.xml != null;
        } catch (InvalidPasswordException e) {
            throw new EInvoiceDataException("The base PDF is encrypted and cannot be read");
        } catch (IOException e) {
            throw EInvoiceDataException.libraryFailure("The base PDF cannot be read", e);
        }
    }

    /**
     * Embeds the invoice XML in a PDF/A-1 or PDF/A-3 document and marks it as ZUGFeRD / Factur-X (PDF/A-3 with the
     * XMP extension of the standard).
     *
     * @param pdf the PDF/A document
     * @param xml the invoice XML
     * @param profile the profile of the invoice, written to the metadata
     * @throws EInvoiceDataException when the document is no PDF/A-1 or PDF/A-3 document or the library cannot write it
     */
    static byte[] embed(byte[] pdf, byte[] xml, Profile profile, Settings settings) {
        if (!isPdf(pdf)) {
            throw new EInvoiceDataException("The base document is not a PDF");
        }
        if (hasInvoiceXml(pdf, settings)) {
            throw new EInvoiceDataException(
                    "The base PDF already holds an invoice (embedded XML); give a PDF/A without one");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        IZUGFeRDExporter loaded = null;
        try {
            try {
                loaded = new ZUGFeRDExporterFromPDFA().load(pdf);
            } catch (IllegalArgumentException e) {
                throw new EInvoiceDataException(
                        "The base PDF is neither PDF/A-1 nor PDF/A-3 (no PDF/A identification in its XMP metadata)");
            }
            loaded.setConformanceLevel(PDFAConformanceLevel.UNICODE);
            loaded.setProfile(Profiles.getByName(profile.name()));
            loaded.setXML(xml);
            loaded.export(out);
        } catch (EInvoiceOperationException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw EInvoiceDataException.libraryFailure("The invoice XML cannot be embedded in the PDF", e);
        } finally {
            if (loaded != null) {
                try {
                    loaded.close();
                } catch (IOException e) {
                    // the output is complete or the call already failed; a failing close loses nothing
                    LOG.debug("closing the PDF exporter failed", e);
                }
            }
        }
        if (out.size() > settings.maxDocumentBytes()) {
            throw new EInvoiceDataException("The PDF is larger than the limit of %d bytes (maxDocumentBytes)"
                    .formatted(settings.maxDocumentBytes()));
        }
        return out.toByteArray();
    }
}
