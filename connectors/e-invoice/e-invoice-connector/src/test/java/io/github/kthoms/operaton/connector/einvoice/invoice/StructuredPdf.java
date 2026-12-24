/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongToIntFunction;

/**
 * Writes the PDF 1.5 structure that PDFBox would not write for the tests: object streams and a cross reference
 * stream with whatever dictionary and data the test wants. Object 1 is the catalog, object 2 the (empty) page tree and
 * the highest object number plus one the cross reference stream.
 */
final class StructuredPdf {

    private final Map<Integer, byte[]> fileObjects = new TreeMap<>();
    private final Map<Integer, int[]> compressed = new TreeMap<>();
    private String xrefType = "/Type /XRef";
    private String xrefFilter = "";
    private byte[] xrefData;
    private String stream = "stream\n";

    StructuredPdf() {
        fileObjects.put(2, "<< /Type /Pages /Kids [] /Count 0 >>".getBytes(StandardCharsets.ISO_8859_1));
        catalog("/Names 5 0 R");
    }

    /** The catalog with {@code entries} besides the type and the page tree. */
    StructuredPdf catalog(String entries) {
        fileObjects.put(1, ("<< /Type /Catalog /Pages 2 0 R " + entries + " >>").getBytes(StandardCharsets.ISO_8859_1));
        return this;
    }

    /** The bytes after the {@code stream} keyword of every stream written from now on: {@code \n}, {@code \r\n}, {@code \r}. */
    StructuredPdf streamKeyword(String keywordAndEol) {
        this.stream = keywordAndEol;
        return this;
    }

    /** A plain object, written to the file as {@code body} (a dictionary, an array). */
    StructuredPdf object(int number, String body) {
        fileObjects.put(number, body.getBytes(StandardCharsets.ISO_8859_1));
        return this;
    }

    /** A stream object with the dictionary entries {@code dictionary} and the stored bytes {@code data}. */
    StructuredPdf stream(int number, String dictionary, byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, "<< " + dictionary + " /Length " + data.length + " >>\n" + stream);
        out.writeBytes(data);
        write(out, "\nendstream");
        fileObjects.put(number, out.toByteArray());
        return this;
    }

    /** An object stream with {@code /N} and {@code /First} for the object that {@link #objectStreamContent} writes. */
    StructuredPdf objectStream(int number, String extraEntries, byte[] data, int objectNumber) {
        return stream(number, "/Type /ObjStm /N 1 /First " + first(objectNumber) + " " + extraEntries, data);
    }

    /** Object {@code number} is stored in the object stream {@code stream} at {@code index}. */
    StructuredPdf compressed(int number, int stream, int index) {
        compressed.put(number, new int[] {stream, index});
        return this;
    }

    /** The cross reference stream gets this type entry (for example {@code /Type /X#52ef}, or empty for none). */
    StructuredPdf xrefType(String entry) {
        this.xrefType = entry;
        return this;
    }

    /** The cross reference stream stores {@code data} with the filter entry {@code filterEntries} instead of the table. */
    StructuredPdf xrefStored(String filterEntries, byte[] data) {
        this.xrefFilter = filterEntries;
        this.xrefData = data;
        return this;
    }

    byte[] build() {
        int xrefObject = Math.max(
                        fileObjects.keySet().stream()
                                .mapToInt(Integer::intValue)
                                .max()
                                .orElse(0),
                        compressed.keySet().stream()
                                .mapToInt(Integer::intValue)
                                .max()
                                .orElse(0))
                + 1;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, "%PDF-1.5\n%\u00e2\u00e3\u00cf\u00d3\n");
        Map<Integer, Integer> offsets = new HashMap<>();
        for (Map.Entry<Integer, byte[]> object : fileObjects.entrySet()) {
            offsets.put(object.getKey(), out.size());
            write(out, object.getKey() + " 0 obj\n");
            out.writeBytes(object.getValue());
            write(out, "\nendobj\n");
        }
        int xrefOffset = out.size();
        offsets.put(xrefObject, xrefOffset);
        byte[] table;
        if (xrefData != null) {
            table = xrefData;
        } else {
            ByteArrayOutputStream rows = new ByteArrayOutputStream();
            for (int number = 0; number <= xrefObject; number++) {
                int[] inStream = compressed.get(number);
                if (inStream != null) {
                    row(rows, 2, inStream[0], inStream[1]);
                } else if (offsets.containsKey(number)) {
                    row(rows, 1, offsets.get(number), 0);
                } else {
                    row(rows, 0, 0, 65535);
                }
            }
            table = rows.toByteArray();
        }
        write(
                out,
                xrefObject + " 0 obj\n<< " + xrefType + " /Size " + (xrefObject + 1) + " /W [1 4 2] /Root 1 0 R "
                        + xrefFilter + " /Length " + table.length + " >>\n" + stream);
        out.writeBytes(table);
        write(out, "\nendstream\nendobj\nstartxref\n" + xrefOffset + "\n%%EOF\n");
        return out.toByteArray();
    }

    private static void row(ByteArrayOutputStream rows, int type, int second, int third) {
        rows.write(type);
        rows.write(second >>> 24);
        rows.write(second >>> 16);
        rows.write(second >>> 8);
        rows.write(second);
        rows.write(third >>> 8);
        rows.write(third);
    }

    private static void write(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.ISO_8859_1));
    }

    /** The offset of the object text in {@link #objectStreamContent}. */
    static int first(int objectNumber) {
        return (objectNumber + " 0 ").length();
    }

    /** The content of an object stream that holds object {@code number} as {@code body}, padded to {@code size} bytes. */
    static byte[] objectStreamContent(int number, String body, int size) {
        StringBuilder content = new StringBuilder(number + " 0 ").append(body);
        while (content.length() < size) {
            content.append(' ');
        }
        return content.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    /** PDF LZW (early change 1) of {@code data}. */
    static byte[] lzw(byte[] data) {
        return lzw(data.length, i -> data[(int) i] & 0xff);
    }

    /** PDF LZW (early change 1) of {@code length} bytes, produced by {@code source}: nothing is held but the output. */
    static byte[] lzw(long length, LongToIntFunction source) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long[] buffer = {0, 0}; // bit buffer, bit count
        int[] table = new int[4096 * 256];
        Arrays.fill(table, -1);
        int bits = 9;
        int next = 258;
        emit(out, buffer, 256, bits);
        int w = -1;
        for (long i = 0; i < length; i++) {
            int c = source.applyAsInt(i);
            if (w < 0) {
                w = c;
                continue;
            }
            int known = table[(w << 8) | c];
            if (known >= 0) {
                w = known;
                continue;
            }
            emit(out, buffer, w, bits);
            table[(w << 8) | c] = next++;
            if (next + 1 > (1 << bits) && bits < 12) {
                bits++;
            }
            if (next >= 4094) {
                emit(out, buffer, 256, bits);
                Arrays.fill(table, -1);
                next = 258;
                bits = 9;
            }
            w = c;
        }
        if (w >= 0) {
            emit(out, buffer, w, bits);
        }
        emit(out, buffer, 257, bits);
        if (buffer[1] > 0) {
            out.write((int) (buffer[0] << (8 - buffer[1])) & 0xff);
        }
        return out.toByteArray();
    }

    private static void emit(ByteArrayOutputStream out, long[] buffer, int code, int bits) {
        buffer[0] = (buffer[0] << bits) | code;
        buffer[1] += bits;
        while (buffer[1] >= 8) {
            out.write((int) (buffer[0] >>> (buffer[1] - 8)) & 0xff);
            buffer[1] -= 8;
        }
        buffer[0] &= (1L << buffer[1]) - 1;
    }
}
