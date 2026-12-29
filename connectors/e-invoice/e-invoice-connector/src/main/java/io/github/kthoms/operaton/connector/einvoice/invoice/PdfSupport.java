/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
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
 * is an exception (the Mustang importer logs and swallows PDF errors; this class does not use it). PDFBox decodes a
 * compressed stream completely into memory, whatever the stream cache, so reading is bounded here instead: the
 * embedded file and the XMP metadata are decoded by {@link BoundedStreams#decode} (a bomb fails with an
 * {@link EInvoiceDataException} at {@code maxDocumentBytes} after decompression), and the object streams and cross
 * reference streams that the PDFBox parser itself decodes are decoded by {@link BoundedPdfParser} against one budget
 * for the whole document. An unchecked exception of PDFBox on a hostile file is reported like an
 * unreadable one. Stateless and thread-safe.
 */
final class PdfSupport {

    /** The attachment names of the standards: ZUGFeRD 1 and 2 (any case), Factur-X and XRechnung. */
    private static final Set<String> INVOICE_FILE_NAMES =
            Set.of("factur-x.xml", "zugferd-invoice.xml", "xrechnung.xml");

    private static final Logger LOG = LoggerFactory.getLogger(PdfSupport.class);

    private static final String UNREADABLE = "The PDF cannot be read (it is damaged or not a supported PDF)";
    private static final String UNREADABLE_BASE = "The base PDF cannot be read (it is damaged or not a supported PDF)";

    private static final int MAX_XMP_BYTES = 1024 * 1024;
    private static final Pattern PDFA_PART_3 = Pattern.compile("pdfaid:part\\s*(=\\s*\"3\"|>\\s*3\\s*<)");
    private static final int MAX_TREE_DEPTH = 16;
    private static final int MAX_ATTACHMENTS = 1_000;
    private static final int MAX_TREE_NODES = 1_000;

    /**
     * The most bytes all object streams and cross reference streams of one PDF may inflate to together: twice
     * {@code maxDocumentBytes} plus a megabyte, which no real document comes near.
     */
    static long parsedStreamLimit(Settings settings) {
        return 2 * settings.maxDocumentBytes() + 1024 * 1024;
    }

    /** Loads a PDF with the bounded parser; the caller closes it and calls {@code parser().verify()} when done. */
    private static BoundedPdfParser.Loaded load(byte[] pdf, Settings settings) throws IOException {
        return BoundedPdfParser.load(pdf, parsedStreamLimit(settings));
    }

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
        BoundedPdfParser.Loaded loaded = null;
        try {
            loaded = load(pdf, settings);
            Extracted extracted = readInvoice(loaded.document(), settings);
            loaded.parser().verify();
            return extracted;
        } catch (InvalidPasswordException e) {
            throw new EInvoiceDataException("The PDF is encrypted and cannot be read");
        } catch (EInvoiceOperationException e) {
            throw refusalOr(loaded, e);
        } catch (IOException | RuntimeException e) {
            throw refusalOr(loaded, EInvoiceDataException.libraryFailure(UNREADABLE, e));
        } finally {
            close(loaded);
        }
    }

    private static Extracted readInvoice(PDDocument document, Settings settings) throws IOException {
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
    }

    /** The bound that was exceeded while PDFBox read the file wins over whatever error its swallowing caused. */
    private static EInvoiceOperationException refusalOr(BoundedPdfParser.Loaded loaded, EInvoiceOperationException e) {
        if (loaded != null) {
            try {
                loaded.parser().verify();
            } catch (EInvoiceDataException refusal) {
                return refusal;
            }
        }
        return e;
    }

    private static void close(BoundedPdfParser.Loaded loaded) {
        if (loaded != null) {
            try {
                loaded.close();
            } catch (IOException | RuntimeException e) {
                // the result is complete or the call already failed; a failing close loses nothing
                LOG.debug("closing the PDF failed: {}", e.getClass().getName());
            }
        }
    }

    private static boolean identifiesAsPdfA3(PDDocument document) throws IOException {
        PDMetadata metadata = document.getDocumentCatalog().getMetadata();
        if (metadata == null) {
            return false;
        }
        byte[] xmp = BoundedStreams.decode(metadata, MAX_XMP_BYTES, "XMP metadata of the PDF", "1 MiB");
        // Mustang and xmpbox parse this XMP as XML: a document type declaration (entities) has no place in it
        String text = new String(xmp, StandardCharsets.UTF_8);
        if (text.contains("<!DOCTYPE") || text.contains("<!ENTITY")) {
            throw new EInvoiceDataException(
                    "The XMP metadata of the PDF has a document type declaration, which is not accepted");
        }
        return PDFA_PART_3.matcher(text).find();
    }

    private static final class Found {
        byte[] xml;
        int attachments;
        /** The nodes of the embedded file tree seen so far, by identity of their dictionary. */
        final Set<Object> nodes = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    }

    private static void walk(PDNameTreeNode<PDComplexFileSpecification> node, int depth, Found found, Settings settings)
            throws IOException {
        EInvoiceService.checkInterrupted();
        if (depth > MAX_TREE_DEPTH) {
            throw new EInvoiceDataException(
                    "The PDF nests its embedded file tree deeper than %d levels".formatted(MAX_TREE_DEPTH));
        }
        // a node that lists itself, or a node several parents list, would be visited again and again: a few
        // kilobytes of /Kids that repeat the next node k times make k^16 visits
        if (!found.nodes.add(node.getCOSObject())) {
            throw new EInvoiceDataException("The PDF lists a node of its embedded file tree more than once");
        }
        if (found.nodes.size() > MAX_TREE_NODES) {
            throw new EInvoiceDataException(
                    "The PDF has more than %d nodes in its embedded file tree".formatted(MAX_TREE_NODES));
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
        return BoundedStreams.decode(file, limit, "embedded invoice XML", "maxDocumentBytes");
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
            // no cause: the message of Enum.valueOf quotes the value, and a cause ends up in the stored stack trace
            throw new EInvoiceOperationException(
                    "Unknown language '%s'; known: EN, DE, FR".formatted(EInvoiceOperationException.name(language)));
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

    /**
     * Whether the base PDF already holds an invoice. Also reads its XMP metadata through the bounded cache: Mustang
     * parses that stream with an unbounded loader of its own, so a bomb there must fail here, before Mustang sees it.
     */
    private static boolean hasInvoiceXml(byte[] pdf, Settings settings) {
        BoundedPdfParser.Loaded loaded = null;
        try {
            loaded = load(pdf, settings);
            // Mustang reads the whole base PDF with a loader of its own: decode all object streams here, in the bound
            loaded.parser().loadAllObjectStreams();
            PDDocument document = loaded.document();
            identifiesAsPdfA3(document);
            PDEmbeddedFilesNameTreeNode tree =
                    new PDDocumentNameDictionary(document.getDocumentCatalog()).getEmbeddedFiles();
            boolean has = false;
            if (tree != null) {
                Found found = new Found();
                walk(tree, 0, found, settings);
                has = found.xml != null;
            }
            loaded.parser().verify();
            return has;
        } catch (InvalidPasswordException e) {
            throw new EInvoiceDataException("The base PDF is encrypted and cannot be read");
        } catch (EInvoiceOperationException e) {
            throw refusalOr(loaded, e);
        } catch (IOException | RuntimeException e) {
            throw refusalOr(loaded, EInvoiceDataException.libraryFailure(UNREADABLE_BASE, e));
        } finally {
            close(loaded);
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
                    // the output is complete or the call already failed; a failing close loses nothing, and the
                    // exception may carry document content, so only its class is logged
                    LOG.debug(
                            "closing the PDF exporter failed: {}", e.getClass().getName());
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
