/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.filter.Filter;
import org.apache.pdfbox.filter.FilterFactory;
import org.apache.pdfbox.pdmodel.common.PDStream;

/**
 * Decompression that cannot fill the heap. PDFBox 3.0.8 decodes a compressed stream completely into memory before
 * {@code COSStream.createInputStream()} returns (see {@code COSInputStream.create}, which calls {@code Filter.decode}
 * into a {@code RandomAccessReadWriteBuffer}), and neither {@code Loader.loadPDF} nor its stream cache option limits
 * that: a flate stream of a few hundred kilobytes can inflate to gigabytes. So the connector never calls
 * {@code createInputStream()} on a stream of a document it did not write. It decodes with the filters of PDFBox into a
 * bounded output stream ({@link #decode}), and before PDFBox parses a PDF it checks the object streams and cross
 * reference streams, which the parser itself decodes, with a bounded inflater ({@link #checkParsedStreams}). Stateless
 * and thread-safe.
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

    private static final byte[] STREAM = "stream".getBytes(StandardCharsets.ISO_8859_1);
    private static final int DICTIONARY_WINDOW = 1024;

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
        COSStream cos = stream.getCOSObject();
        List<COSName> filters = stream.getFilters();
        byte[] current;
        try (InputStream raw = cos.createRawInputStream()) {
            current = raw.readNBytes((int) Math.min(limit + 1, Integer.MAX_VALUE - 8));
        }
        if (current.length > limit) {
            throw tooLarge(what, limit, limitName);
        }
        int index = 0;
        for (COSName name : filters) {
            if (!DECODABLE_FILTERS.contains(name.getName())) {
                throw new EInvoiceDataException(
                        "The %s uses a stream filter that is not supported: only uncompressed data and the filters FlateDecode, LZWDecode, ASCII85Decode, ASCIIHexDecode and RunLengthDecode are read"
                                .formatted(what));
            }
            Filter filter = FilterFactory.INSTANCE.getFilter(name);
            Limited out = new Limited(limit);
            try {
                filter.decode(new ByteArrayInputStream(current), out, cos, index++);
            } catch (UncheckedLimit e) {
                throw tooLarge(what, limit, limitName);
            }
            current = out.toByteArray();
        }
        return current;
    }

    private static EInvoiceDataException tooLarge(String what, long limit, String limitName) {
        return new EInvoiceDataException("The %s is larger than the limit of %d bytes (%s), counted after decompression"
                .formatted(what, limit, limitName));
    }

    /**
     * Refuses a PDF whose object streams or cross reference streams inflate to more than {@code limit} bytes each.
     * PDFBox decodes those while it parses, without a bound, so a flate bomb in one would fill the heap before any
     * other check runs. The scan reads the bytes of the PDF, finds every {@code stream} keyword whose dictionary names
     * {@code /ObjStm} or {@code /XRef} and inflates it with a bounded {@link Inflater}; a stream that is not flate or
     * that is damaged is left to PDFBox, which reports it. Other streams (page content, images, fonts) are never
     * decoded by the connector and are not inspected. A stream whose filter chain starts with another filter than
     * flate (an ASCII filter before flate, LZW) is not seen.
     *
     * @throws EInvoiceDataException when such a stream inflates beyond the limit
     */
    static void checkParsedStreams(byte[] pdf, long limit) {
        Inflater inflater = new Inflater();
        byte[] buffer = new byte[64 * 1024];
        try {
            int from = 0;
            while (true) {
                int at = indexOf(pdf, STREAM, from);
                if (at < 0) {
                    return;
                }
                from = at + STREAM.length;
                int data = dataStart(pdf, from);
                if (data < 0 || (at >= 3 && pdf[at - 3] == 'e' && pdf[at - 2] == 'n' && pdf[at - 1] == 'd')) {
                    continue;
                }
                if (!namesParsedStream(pdf, at) || !looksLikeZlib(pdf, data)) {
                    continue;
                }
                inflate(inflater, buffer, pdf, data, limit);
            }
        } finally {
            inflater.end();
        }
    }

    private static void inflate(Inflater inflater, byte[] buffer, byte[] pdf, int data, long limit) {
        inflater.reset();
        inflater.setInput(pdf, data, pdf.length - data);
        long total = 0;
        try {
            while (!inflater.finished() && !inflater.needsInput() && !inflater.needsDictionary()) {
                int n = inflater.inflate(buffer);
                total += n;
                if (total > limit) {
                    throw new EInvoiceDataException(
                            "The PDF has an object stream or cross reference stream that inflates beyond the limit of %d bytes derived from maxDocumentBytes"
                                    .formatted(limit));
                }
                if (n == 0 && !inflater.finished()) {
                    return;
                }
            }
        } catch (DataFormatException e) {
            // not (valid) flate data after all: PDFBox reports a damaged stream if it reads it
        }
    }

    /** The offset of the first byte after {@code stream} and its end of line, or -1 when no end of line follows. */
    private static int dataStart(byte[] pdf, int after) {
        if (after < pdf.length && pdf[after] == '\n') {
            return after + 1;
        }
        if (after + 1 < pdf.length && pdf[after] == '\r' && pdf[after + 1] == '\n') {
            return after + 2;
        }
        return -1;
    }

    /** Whether the dictionary in front of the {@code stream} keyword at {@code at} has the type ObjStm or XRef. */
    private static boolean namesParsedStream(byte[] pdf, int at) {
        int start = Math.max(0, at - DICTIONARY_WINDOW);
        String window = new String(pdf, start, at - start, StandardCharsets.ISO_8859_1);
        int object = window.lastIndexOf("obj");
        String dictionary = object < 0 ? window : window.substring(object);
        return dictionary.contains("/ObjStm") || dictionary.contains("/XRef");
    }

    private static boolean looksLikeZlib(byte[] pdf, int data) {
        if (data + 1 >= pdf.length) {
            return false;
        }
        int cmf = pdf[data] & 0xFF;
        int flg = pdf[data + 1] & 0xFF;
        return (cmf & 0x0F) == 8 && ((cmf << 8) | flg) % 31 == 0;
    }

    private static int indexOf(byte[] haystack, byte[] needle, int from) {
        outer:
        for (int i = from; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
