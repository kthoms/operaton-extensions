/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import java.io.IOException;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdfparser.PDFObjectStreamParser;
import org.apache.pdfbox.pdfparser.PDFParser;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDStream;

/**
 * A PDFBox parser that cannot be made to inflate more than a fixed total. PDFBox decodes the two kinds of stream that
 * the parser itself reads, the cross reference streams and the object streams, with {@code stream.createView()}, which
 * inflates the whole stream into a heap buffer (the stream cache of {@code Loader.loadPDF} plays no part). This
 * parser overrides the two places where PDFBox reaches such a stream and decodes it itself, with
 * {@link BoundedStreams#decode}, against one budget for the whole document:
 *
 * <ul>
 *   <li>{@code parseCOSStream}, called outside {@code parseObjectDynamically} only for a cross reference stream: the
 *       stream is decoded within the budget and replaced by an unfiltered copy, which PDFBox then reads without
 *       decoding;
 *   <li>{@code parseObjectStreamObject}, the only caller of the object stream parser: the object stream is decoded
 *       within the budget once, handed to PDFBox unfiltered, and its objects are kept.
 * </ul>
 *
 * It parses strictly, because the repair of a damaged file ({@code BruteForceParser}) is private to PDFBox and decodes
 * object streams without any bound. A damaged PDF is refused instead. A refusal is also recorded, so that
 * {@link #verify()} fails even if PDFBox swallowed the exception on its way. Not thread-safe beyond what PDFBox
 * offers; one instance per document.
 */
final class BoundedPdfParser extends PDFParser {

    private static final String XREF = "cross reference stream of the PDF";
    private static final String OBJSTM = "object stream of the PDF";

    private final long total;
    private long remaining;
    private boolean inObject;
    private final Map<Long, Map<COSObjectKey, COSBase>> objectStreams = new HashMap<>();
    private EInvoiceDataException refusal;

    private BoundedPdfParser(byte[] pdf, long total) throws IOException {
        super(new RandomAccessReadBuffer(pdf));
        this.total = total;
        this.remaining = total;
    }

    /** The parsed document and the parser that reads it lazily; the parser must be asked {@link #verify()} at the end. */
    record Loaded(PDDocument document, BoundedPdfParser parser) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            document.close();
        }
    }

    /**
     * Parses a PDF strictly.
     *
     * @param total the most bytes all object streams and cross reference streams of the document may inflate to
     */
    static Loaded load(byte[] pdf, long total) throws IOException {
        BoundedPdfParser parser = new BoundedPdfParser(pdf, total);
        return new Loaded(parser.parse(false), parser);
    }

    /** Fails with the refusal, if any object stream or cross reference stream was refused while reading. */
    void verify() {
        if (refusal != null) {
            throw refusal;
        }
    }

    /**
     * Decodes every object stream the cross reference lists, within the budget. For a PDF that another library
     * (which has its own, unbounded PDFBox loader) reads completely afterwards.
     */
    void loadAllObjectStreams() throws IOException {
        TreeSet<Long> numbers = new TreeSet<>();
        for (Long value : document.getXrefTable().values()) {
            if (value != null && value < 0) {
                numbers.add(-value);
            }
        }
        for (Long number : numbers) {
            EInvoiceService.checkInterrupted();
            objectStreams.computeIfAbsent(number, this::parseObjectStreamUnchecked);
        }
        verify();
    }

    private Map<COSObjectKey, COSBase> parseObjectStreamUnchecked(long number) {
        try {
            return parseObjectStream(number);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Override
    protected synchronized COSBase parseObjectDynamically(COSObjectKey objKey, boolean requireExistingNotCompressedObj)
            throws IOException {
        EInvoiceService.checkInterrupted();
        boolean outer = inObject;
        inObject = true;
        try {
            return super.parseObjectDynamically(objKey, requireExistingNotCompressedObj);
        } finally {
            inObject = outer;
        }
    }

    @Override
    protected COSStream parseCOSStream(COSDictionary dic) throws IOException {
        COSStream stream = super.parseCOSStream(dic);
        if (inObject) {
            return stream;
        }
        // not parsed as an object of the file: this is a cross reference stream, decoded by PDFBox right after
        return unfiltered(stream, XREF);
    }

    @Override
    protected synchronized COSBase parseObjectStreamObject(long objstmObjNr, COSObjectKey key) throws IOException {
        Map<COSObjectKey, COSBase> objects = objectStreams.get(objstmObjNr);
        if (objects == null) {
            objects = parseObjectStream(objstmObjNr);
            objectStreams.put(objstmObjNr, objects);
        }
        return objects.get(key);
    }

    private Map<COSObjectKey, COSBase> parseObjectStream(long number) throws IOException {
        COSBase base = document.getObjectFromPool(getObjectKey(number, 0)).getObject();
        if (!(base instanceof COSStream stream)) {
            return Map.of();
        }
        return new PDFObjectStreamParser(unfiltered(stream, OBJSTM), document).parseAllObjects();
    }

    /** A copy of the stream that holds its decoded content and no filter, after charging the content to the budget. */
    private COSStream unfiltered(COSStream original, String what) throws IOException {
        String message =
                "The object streams and cross reference streams of the PDF inflate to more than %d bytes in total (the limit is derived from maxDocumentBytes), counted after decompression"
                        .formatted(total);
        BoundedStreams.Decoded result;
        try {
            result = BoundedStreams.decodeWithMessage(new PDStream(original), remaining, message, what);
        } catch (EInvoiceDataException e) {
            refusal = e;
            throw e;
        }
        byte[] decoded = result.bytes();
        remaining -= result.charged();
        COSStream plain = new COSStream();
        plain.addAll(original);
        plain.removeItem(COSName.FILTER);
        plain.removeItem(COSName.DECODE_PARMS);
        plain.removeItem(COSName.DP);
        plain.setInt(COSName.LENGTH, decoded.length);
        try (OutputStream out = plain.createOutputStream()) {
            out.write(decoded);
        }
        original.close();
        return plain;
    }
}
