/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDMetadata;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;

/** PDFs built for the tests with PDFBox: a plain page, an attachment, a flate bomb. */
final class TestPdfs {

    private TestPdfs() {}

    /** A one page PDF; {@code shape} may add to the document before it is saved. */
    static byte[] pdf(IoConsumer<PDDocument> shape) {
        try (PDDocument document = new PDDocument();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            shape.accept(document);
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A PDF with the attachment {@code name} holding {@code content}, and no PDF/A identification. */
    static byte[] withAttachment(String name, byte[] content) {
        return pdf(document -> attach(document, name, new PDEmbeddedFile(document, new ByteArrayInputStream(content))));
    }

    /**
     * A PDF whose attachment {@code name} is a flate stream that inflates to {@code inflatedBytes} zeros: a few
     * hundred kilobytes in the file, a hundred megabytes when a reader decodes it.
     */
    static byte[] withFlateBomb(String name, long inflatedBytes) {
        return pdf(document -> attach(document, name, new PDEmbeddedFile(flateStreamOfZeros(document, inflatedBytes))));
    }

    /** A PDF whose XMP metadata stream is a flate bomb. */
    static byte[] withMetadataBomb(long inflatedBytes) {
        return pdf(document ->
                document.getDocumentCatalog().setMetadata(new PDMetadata(flateStreamOfZeros(document, inflatedBytes))));
    }

    private static final Map<Long, byte[]> DEFLATED = new java.util.concurrent.ConcurrentHashMap<>();

    /** {@code inflatedBytes} zeros as a zlib stream; computed once per size, it takes a second for a few hundred MB. */
    static byte[] deflatedZeros(long inflatedBytes) {
        return DEFLATED.computeIfAbsent(inflatedBytes, size -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] zeros = new byte[64 * 1024];
            try (DeflaterOutputStream deflater =
                    new DeflaterOutputStream(out, new Deflater(Deflater.BEST_COMPRESSION))) {
                for (long written = 0; written < size; written += zeros.length) {
                    deflater.write(zeros, 0, (int) Math.min(zeros.length, size - written));
                }
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            return out.toByteArray();
        });
    }

    private static COSStream flateStreamOfZeros(PDDocument document, long inflatedBytes) {
        try {
            COSStream stream = document.getDocument().createCOSStream();
            try (OutputStream raw = stream.createRawOutputStream()) {
                raw.write(deflatedZeros(inflatedBytes));
            }
            stream.setItem(COSName.FILTER, COSName.FLATE_DECODE);
            return stream;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static void attach(PDDocument document, String name, PDEmbeddedFile file) {
        PDComplexFileSpecification spec = new PDComplexFileSpecification();
        spec.setFile(name);
        spec.setEmbeddedFile(file);
        PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
        tree.setNames(Map.of(name, spec));
        PDDocumentNameDictionary names = new PDDocumentNameDictionary(document.getDocumentCatalog());
        names.setEmbeddedFiles(tree);
        document.getDocumentCatalog().setNames(names);
    }

    /** A PDF whose embedded file tree is shaped by {@code shaper}, to build structures PDFBox itself would not write. */
    static byte[] withRawEmbeddedFilesTree(Consumer<COSDictionary> shaper) {
        return pdf(document -> {
            COSDictionary tree = new COSDictionary();
            shaper.accept(tree);
            COSDictionary names = new COSDictionary();
            names.setItem(COSName.EMBEDDED_FILES, tree);
            document.getDocumentCatalog().getCOSObject().setItem(COSName.NAMES, names);
        });
    }

    /** {@link Consumer} that may throw {@link IOException}. */
    @FunctionalInterface
    interface IoConsumer<T> {
        void accept(T value) throws IOException;
    }
}
