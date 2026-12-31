/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Walks the central directory of a ZIP archive in memory before its entries are streamed. The streaming reader sees
 * only the local headers, but the Unix file type of an entry (a symbolic link) is recorded in the central directory
 * alone, so this walk refuses links and encrypted entries there, checks every name with {@link EntryPaths} (a tool
 * that reads the central directory unpacks by those names), and counts the entries against {@code max-entries}
 * before it keeps a record of each. The count must equal the count the end record declares; the reader later
 * compares every streamed entry with its record (name, method, sizes), so an archive whose local entries and central
 * directory disagree is refused. Format: PKWARE APPNOTE 6.3.10, sections 4.3.12 to 4.3.16 and 4.5.3. Stateless.
 */
final class ZipCentralDirectory {

    /**
     * One central directory record.
     *
     * @param rawName the name bytes as stored
     * @param method the compression method code
     * @param compressedSize the compressed size, from the zip64 extra field when the record defers to it
     * @param size the uncompressed size, likewise
     */
    record Record(byte[] rawName, int method, long compressedSize, long size) {}

    private static final int ZIP64_EXTRA = 0x0001;
    private static final int UNICODE_PATH_EXTRA = 0x7075;
    private static final long MAX_32 = 0xffffffffL;

    private static final long CENTRAL_HEADER = 0x02014b50L;
    private static final long END_RECORD = 0x06054b50L;
    private static final long ZIP64_END_RECORD = 0x06064b50L;
    private static final long ZIP64_LOCATOR = 0x07064b50L;
    private static final int END_RECORD_SIZE = 22;
    private static final int MAX_COMMENT = 0xffff;
    private static final int CENTRAL_HEADER_SIZE = 46;
    private static final int HOST_UNIX = 3;
    private static final int FILE_TYPE_MASK = 0xf000;
    private static final int FILE_TYPE_SYMLINK = 0xa000;

    private ZipCentralDirectory() {}

    /**
     * Checks the central directory.
     *
     * @return the records, in central directory order
     * @throws ArchiveConnectorException for a missing or inconsistent central directory, more than {@code maxEntries}
     *     entries, an encrypted entry, a symbolic link or a refused name
     */
    static List<Record> check(byte[] zip, int maxEntries) {
        int end = findEndRecord(zip);
        long declared = u16(zip, end + 10);
        long size = u32(zip, end + 12);
        long offset = u32(zip, end + 16);
        if (declared == 0xffff || size == 0xffffffffL || offset == 0xffffffffL) {
            int locator = end - 20;
            if (locator < 0 || u32(zip, locator) != ZIP64_LOCATOR) {
                throw inconsistent();
            }
            long record = u64(zip, locator + 8);
            if (record < 0 || record > zip.length - 56L || u32(zip, (int) record) != ZIP64_END_RECORD) {
                throw inconsistent();
            }
            declared = u64(zip, (int) record + 32);
            size = u64(zip, (int) record + 40);
            offset = u64(zip, (int) record + 48);
        }
        if (offset < 0 || size < 0 || end(offset, size) > zip.length) {
            throw inconsistent();
        }
        if (declared > maxEntries) {
            throw tooMany(maxEntries);
        }
        int position = (int) offset;
        int limit = (int) (offset + size);
        int count = 0;
        List<Record> records = new ArrayList<>();
        while (position + 4 <= limit && u32(zip, position) == CENTRAL_HEADER) {
            if (position + CENTRAL_HEADER_SIZE > limit) {
                throw inconsistent();
            }
            count++;
            if (count > maxEntries) {
                throw tooMany(maxEntries);
            }
            int host = zip[position + 5] & 0xff;
            int flags = (int) u16(zip, position + 8);
            long attributes = u32(zip, position + 38);
            if ((flags & 0x01) != 0 || (flags & 0x40) != 0) {
                throw new ArchiveConnectorException(
                        "Entry %d is encrypted: encrypted archives are refused".formatted(count));
            }
            if (host == HOST_UNIX && ((attributes >>> 16) & FILE_TYPE_MASK) == FILE_TYPE_SYMLINK) {
                throw new ArchiveConnectorException("Entry %d is a symbolic link: links are refused".formatted(count));
            }
            int nameLength = (int) u16(zip, position + 28);
            int extraLength = (int) u16(zip, position + 30);
            int commentLength = (int) u16(zip, position + 32);
            int name = position + CENTRAL_HEADER_SIZE;
            int extra = name + nameLength;
            int next = extra + extraLength + commentLength;
            if (next > limit) {
                throw inconsistent();
            }
            byte[] rawName = Arrays.copyOfRange(zip, name, extra);
            // names are decoded as the streaming reader decodes them (UTF-8) and checked like every entry path
            EntryPaths.normalize(
                    new String(rawName, StandardCharsets.UTF_8),
                    "Entry %d (central directory)".formatted(count),
                    nameLength > 0 && rawName[nameLength - 1] == '/');
            long compressed = u32(zip, position + 20);
            long uncompressed = u32(zip, position + 24);
            long[] sizes = extras(zip, extra, extra + extraLength, uncompressed == MAX_32, compressed == MAX_32, count);
            uncompressed = sizes[0] < 0 ? uncompressed : sizes[0];
            compressed = sizes[1] < 0 ? compressed : sizes[1];
            records.add(new Record(rawName, (int) u16(zip, position + 10), compressed, uncompressed));
            position = next;
        }
        if (count != declared) {
            throw inconsistent();
        }
        return records;
    }

    /** {@code offset + size}, refusing an overflow as an inconsistent archive. */
    private static long end(long offset, long size) {
        try {
            return Math.addExact(offset, size);
        } catch (ArithmeticException e) {
            throw inconsistent();
        }
    }

    /**
     * Walks the extra fields of a record: returns the sizes from the zip64 extended information field,
     * {uncompressed, compressed}, -1 for a size the record does not defer to it (the field holds only the values whose
     * header field is 0xffffffff, in that order); checks the name of a Unicode path field (0x7075) like the record's
     * own name, because some tools unpack by that name.
     */
    private static long[] extras(byte[] zip, int from, int to, boolean uncompressed, boolean compressed, int entry) {
        long[] sizes = {-1, -1};
        boolean zip64 = false;
        int at = from;
        while (at + 4 <= to) {
            int id = (int) u16(zip, at);
            int length = (int) u16(zip, at + 2);
            int data = at + 4;
            if (data + length > to) {
                throw inconsistent();
            }
            if (id == ZIP64_EXTRA) {
                zip64 = true;
                int field = data;
                if (uncompressed) {
                    sizes[0] = zip64Value(zip, field, data + length);
                    field += 8;
                }
                if (compressed) {
                    sizes[1] = zip64Value(zip, field, data + length);
                }
            } else if (id == UNICODE_PATH_EXTRA && length > 5) {
                String name = new String(zip, data + 5, length - 5, StandardCharsets.UTF_8);
                EntryPaths.normalize(name, "Entry %d (central directory)".formatted(entry), name.endsWith("/"));
            }
            at = data + length;
        }
        if ((uncompressed || compressed) && !zip64) {
            throw inconsistent();
        }
        return sizes;
    }

    private static long zip64Value(byte[] zip, int at, int to) {
        if (at + 8 > to) {
            throw inconsistent();
        }
        long value = u64(zip, at);
        if (value < 0) {
            throw inconsistent();
        }
        return value;
    }

    private static int findEndRecord(byte[] zip) {
        int last = zip.length - END_RECORD_SIZE;
        int first = Math.max(0, last - MAX_COMMENT);
        for (int i = last; i >= first; i--) {
            if (u32(zip, i) == END_RECORD) {
                return i;
            }
        }
        throw new ArchiveConnectorException(
                "The ZIP archive has no end of central directory record (truncated or not a ZIP archive)");
    }

    private static ArchiveConnectorException inconsistent() {
        return new ArchiveConnectorException(
                "The ZIP archive's central directory is inconsistent with its end record or its entries");
    }

    private static ArchiveConnectorException tooMany(int maxEntries) {
        return new ArchiveConnectorException(
                "The archive has more than %d entries (max-entries)".formatted(maxEntries));
    }

    private static long u16(byte[] data, int at) {
        return (data[at] & 0xffL) | (data[at + 1] & 0xffL) << 8;
    }

    private static long u32(byte[] data, int at) {
        return u16(data, at) | u16(data, at + 2) << 16;
    }

    /** An unsigned 64-bit value; above {@code Long.MAX_VALUE} it is negative, which the callers refuse. */
    private static long u64(byte[] data, int at) {
        return u32(data, at) | u32(data, at + 4) << 32;
    }
}
