/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.filter.Filter;
import org.apache.pdfbox.filter.FilterFactory;
import org.apache.pdfbox.pdmodel.common.PDStream;

/**
 * Decompression that cannot fill the heap. PDFBox 3.0.8 decodes a compressed stream completely into a heap buffer
 * ({@code Filter.decode} creates a {@code RandomAccessReadWriteBuffer}; the stream cache of {@code Loader.loadPDF} is
 * not used for decoding), so a flate stream of a few hundred kilobytes can inflate to gigabytes. The connector
 * therefore never calls {@code createInputStream()} or {@code createView()} on a stream of a document it did not
 * write. It decodes with the filters of PDFBox into a bounded output stream ({@link #decode}); {@link
 * BoundedPdfParser} does the same for every object stream and cross reference stream that the PDFBox parser would
 * decode. Stateless and thread-safe.
 */
final class BoundedStreams {

    /** The filters that expand data; an image or other filter on an invoice file is not supported. */
    private static final Set<String> DECODABLE_FILTERS = Set.of(
            "FlateDecode",
            "Fl",
            "LZWDecode",
            "LZW",
            "ASCII85Decode",
            "A85",
            "ASCIIHexDecode",
            "AHx",
            "RunLengthDecode",
            "RL");

    private BoundedStreams() {}

    /** An output stream that refuses to hold more than {@code limit} bytes. */
    private static final class Limited extends ByteArrayOutputStream {
        private final long limit;

        Limited(long limit) {
            this.limit = limit;
        }

        @Override
        public synchronized void write(int b) {
            check(1);
            super.write(b);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            check(len);
            super.write(b, off, len);
        }

        private void check(int more) {
            if ((long) count + more > limit) {
                throw new UncheckedLimit();
            }
        }
    }

    /** {@link Limited} cannot throw a checked exception from the {@code ByteArrayOutputStream} signatures. */
    private static final class UncheckedLimit extends RuntimeException {
        private static final long serialVersionUID = 1L;

        UncheckedLimit() {
            super("limit exceeded", null, false, false);
        }
    }

    /**
     * The decoded content of a stream, at most {@code limit} bytes at every step of its filter chain.
     *
     * @param what names the stream in the message, for example {@code embedded invoice XML}
     * @param limitName names the limit in the message, for example {@code maxDocumentBytes}
     * @return the decoded bytes
     * @throws EInvoiceDataException when a step would produce more than {@code limit} bytes, or a filter is not
     *     supported
     * @throws IOException when the stream or a filter is damaged
     */
    static byte[] decode(PDStream stream, long limit, String what, String limitName) throws IOException {
        return decodeWithMessage(stream, limit, tooLarge(what, limit, limitName).getMessage(), what);
    }

    /** As {@link #decode}, with the complete message for a stream over the limit. */
    static byte[] decodeWithMessage(PDStream stream, long limit, String tooLargeMessage, String what)
            throws IOException {
        COSStream cos = stream.getCOSObject();
        List<COSName> filters = new ArrayList<>(new LinkedHashSet<>(stream.getFilters()));
        byte[] current;
        try (InputStream raw = cos.createRawInputStream()) {
            current = raw.readNBytes((int) Math.min(limit + 1, Integer.MAX_VALUE - 8));
        }
        if (current.length > limit) {
            throw new EInvoiceDataException(tooLargeMessage);
        }
        int index = 0;
        for (COSName name : filters) {
            if (!DECODABLE_FILTERS.contains(name.getName())) {
                throw new EInvoiceDataException(
                        "The %s uses a stream filter that is not supported: only uncompressed data and the filters FlateDecode, LZWDecode, ASCII85Decode, ASCIIHexDecode and RunLengthDecode are read"
                                .formatted(what));
            }
            checkPredictor(cos, index, limit, what);
            Filter filter = FilterFactory.INSTANCE.getFilter(name);
            Limited out = new Limited(limit);
            try {
                filter.decode(new ByteArrayInputStream(current), out, cos, index++);
            } catch (UncheckedLimit e) {
                throw new EInvoiceDataException(tooLargeMessage);
            }
            current = out.toByteArray();
        }
        return current;
    }

    /**
     * PDFBox allocates two buffers of one predictor row each, sized from {@code /Colors}, {@code /BitsPerComponent}
     * and {@code /Columns} of the stream, before it decodes anything: refuses a row longer than the limit.
     */
    private static void checkPredictor(COSStream cos, int index, long limit, String what) {
        COSBase parameters = cos.getDictionaryObject(COSName.DP, COSName.DECODE_PARMS);
        COSDictionary dictionary = null;
        if (parameters instanceof COSDictionary direct) {
            dictionary = direct;
        } else if (parameters instanceof COSArray array && index < array.size()) {
            dictionary = array.getObject(index) instanceof COSDictionary entry ? entry : null;
        }
        if (dictionary == null || dictionary.getInt(COSName.PREDICTOR) <= 1) {
            return;
        }
        long colors = Math.min(Math.max(dictionary.getInt(COSName.COLORS, 1), 0), 32);
        long bits = Math.max(dictionary.getInt(COSName.BITS_PER_COMPONENT, 8), 0);
        long columns = Math.max(dictionary.getInt(COSName.COLUMNS, 1), 0);
        if ((colors * bits * columns + 7) / 8 > limit) {
            throw new EInvoiceDataException(
                    "The %s uses a predictor with a row longer than the limit of %d bytes".formatted(what, limit));
        }
    }

    static EInvoiceDataException tooLarge(String what, long limit, String limitName) {
        return new EInvoiceDataException("The %s is larger than the limit of %d bytes (%s), counted after decompression"
                .formatted(what, limit, limitName));
    }
}
