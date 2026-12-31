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
 * compares every streamed entry with its record (name, method, sizes, CRC-32), so an archive whose local entries and central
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
     * @param localOffset the offset of the entry's local header, likewise
     * @param crc the CRC-32 of the uncompressed data
     */
    record Record(byte[] rawName, int method, long compressedSize, long size, long localOffset, long crc) {}

    private static final int ZIP64_EXTRA = 0x0001;
    private static final int UNICODE_PATH_EXTRA = 0x7075;
    private static final long MAX_32 = 0xffffffffL;

    private static final long LOCAL_HEADER = 0x04034b50L;
    private static final long DATA_DESCRIPTOR = 0x08074b50L;
    private static final int LOCAL_HEADER_SIZE = 30;
    private static final long CENTRAL_HEADER = 0x02014b50L;
    private static final long END_RECORD = 0x06054b50L;
    private static final long ZIP64_END_RECORD = 0x06064b50L;
    private static final long ZIP64_LOCATOR = 0x07064b50L;
    private static final int END_RECORD_SIZE = 22;
    private static final int MAX_COMMENT = 0xffff;
    private static final int CENTRAL_HEADER_SIZE = 46;
    private static final int FILE_TYPE_MASK = 0xf000;
    private static final int FILE_TYPE_SYMLINK = 0xa000;
    private static final int FILE_TYPE_REGULAR = 0x8000;
    private static final int FILE_TYPE_DIRECTORY = 0x4000;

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
        long endRecordStart = end;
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
            endRecordStart = record;
            declared = u64(zip, (int) record + 32);
            size = u64(zip, (int) record + 40);
            offset = u64(zip, (int) record + 48);
        } else {
            // writers also emit zip64 end records whose 32-bit twins fit: the directory then ends at the zip64 record
            int locator = end - 20;
            if (locator >= 0 && u32(zip, locator) == ZIP64_LOCATOR) {
                long record = u64(zip, locator + 8);
                if (record >= 0 && record <= zip.length - 56L && u32(zip, (int) record) == ZIP64_END_RECORD) {
                    endRecordStart = record;
                }
            }
        }
        if (offset < 0 || size < 0 || end(offset, size) > zip.length) {
            throw inconsistent();
        }
        // the directory must end exactly where its end record starts: no bytes between them, so no second end record
        if (end(offset, size) != endRecordStart) {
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
            int flags = (int) u16(zip, position + 8);
            long attributes = u32(zip, position + 38);
            if ((flags & 0x01) != 0 || (flags & 0x40) != 0) {
                throw new ArchiveConnectorException(
                        "Entry %d is encrypted: encrypted archives are refused".formatted(count));
            }
            // the Unix file type sits in the high 16 bits of the external attributes; tools read it whatever host
            // the "made by" field names (Unix 3, macOS 19, ...), so it is checked for every host
            long type = (attributes >>> 16) & FILE_TYPE_MASK;
            if (type == FILE_TYPE_SYMLINK) {
                throw new ArchiveConnectorException("Entry %d is a symbolic link: links are refused".formatted(count));
            }
            if (type != 0 && type != FILE_TYPE_REGULAR && type != FILE_TYPE_DIRECTORY) {
                throw new ArchiveConnectorException(
                        "Entry %d is a device, FIFO or other special file: only files and directories are accepted"
                                .formatted(count));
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
            long local = u32(zip, position + 42);
            long[] sizes = extras(
                    zip,
                    extra,
                    extra + extraLength,
                    uncompressed == MAX_32,
                    compressed == MAX_32,
                    local == MAX_32,
                    count);
            uncompressed = sizes[0] < 0 ? uncompressed : sizes[0];
            compressed = sizes[1] < 0 ? compressed : sizes[1];
            local = sizes[2] < 0 ? local : sizes[2];
            records.add(new Record(
                    rawName, (int) u16(zip, position + 10), compressed, uncompressed, local, u32(zip, position + 16)));
            position = next;
        }
        if (count != declared || position != limit) {
            throw inconsistent();
        }
        checkLocalHeaders(zip, records, offset);
        return records;
    }

    /**
     * The local entries must be exactly the central directory's records, back to back from offset 0 to the start of
     * the central directory: every record's local header lies where the previous entry ends, so the streaming reader
     * and a tool that reads the central directory see the same bytes, and no second set of entries (with its own
     * central directory and end record) can hide in the file.
     */
    private static void checkLocalHeaders(byte[] zip, List<Record> records, long directoryOffset) {
        List<Long> allowed = List.of(0L);
        for (Record record : records) {
            long at = record.localOffset();
            if (!allowed.contains(at)
                    || at < 0
                    || at + LOCAL_HEADER_SIZE > zip.length
                    || u32(zip, (int) at) != LOCAL_HEADER) {
                throw inconsistent();
            }
            int base = (int) at;
            int flags = (int) u16(zip, base + 6);
            long data = at + LOCAL_HEADER_SIZE + u16(zip, base + 26) + u16(zip, base + 28);
            long after = data + record.compressedSize();
            if (data < 0 || after < data || after > directoryOffset) {
                throw inconsistent();
            }
            if ((flags & 0x08) == 0) {
                allowed = List.of(after);
            } else {
                // a data descriptor: crc and two sizes of 4 or 8 bytes, with or without the signature
                boolean signed = after + 4 <= zip.length && u32(zip, (int) after) == DATA_DESCRIPTOR;
                long start = signed ? after + 4 : after;
                allowed = List.of(start + 12, start + 20);
            }
        }
        if (!allowed.contains(directoryOffset)) {
            throw inconsistent();
        }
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
     * Walks the extra fields of a record: returns the values from the zip64 extended information field,
     * {uncompressed, compressed, local header offset}, -1 for a value the record does not defer to it (the field holds
     * only the values whose header field is 0xffffffff, in that order); checks the name of a Unicode path field (0x7075) like the record's
     * own name, because some tools unpack by that name.
     */
    private static long[] extras(
            byte[] zip, int from, int to, boolean uncompressed, boolean compressed, boolean offset, int entry) {
        long[] sizes = {-1, -1, -1};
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
                    field += 8;
                }
                if (offset) {
                    sizes[2] = zip64Value(zip, field, data + length);
                }
            } else if (id == UNICODE_PATH_EXTRA && length > 5) {
                String name = new String(zip, data + 5, length - 5, StandardCharsets.UTF_8);
                EntryPaths.normalize(name, "Entry %d (central directory)".formatted(entry), name.endsWith("/"));
            }
            at = data + length;
        }
        if ((uncompressed || compressed || offset) && !zip64) {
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
