/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

/**
 * Walks the central directory of a ZIP archive in memory before its entries are streamed. The streaming reader sees
 * only the local headers, but the Unix file type of an entry (a symbolic link) is recorded in the central directory
 * alone, so this walk refuses links and encrypted entries there, and counts the entries against {@code max-entries}
 * without building an object per entry. The count must equal the count the end record declares, and later the count
 * of streamed entries: an archive whose local entries and central directory disagree (an entry hidden from one of
 * them) is refused. Format: PKWARE APPNOTE 6.3.10, sections 4.3.12 to 4.3.16. Stateless.
 */
final class ZipCentralDirectory {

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
     * @return the number of entries
     * @throws ArchiveConnectorException for a missing or inconsistent central directory, more than {@code maxEntries}
     *     entries, an encrypted entry or a symbolic link
     */
    static int check(byte[] zip, int maxEntries) {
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
        if (offset < 0 || size < 0 || offset + size > zip.length) {
            throw inconsistent();
        }
        if (declared > maxEntries) {
            throw tooMany(maxEntries);
        }
        int position = (int) offset;
        int limit = (int) (offset + size);
        int count = 0;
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
            position += CENTRAL_HEADER_SIZE
                    + (int) u16(zip, position + 28)
                    + (int) u16(zip, position + 30)
                    + (int) u16(zip, position + 32);
        }
        if (count != declared) {
            throw inconsistent();
        }
        return count;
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
