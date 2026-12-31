/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.apache.commons.compress.archivers.zip.UnixStat;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;

/**
 * Crafted archives for the tests, written byte by byte with Commons Compress so that they can carry what the
 * connector must refuse: hostile paths, links, special files, the encryption flag, bombs.
 */
public final class Fixtures {

    private Fixtures() {}

    public static byte[] text(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** Bytes that do not compress (a seeded pseudo-random sequence). */
    public static byte[] random(int size, long seed) {
        byte[] bytes = new byte[size];
        new Random(seed).nextBytes(bytes);
        return bytes;
    }

    /** A ZIP with the given entries, names written as they are; a name ending in {@code /} is a directory. */
    public static byte[] zip(Map<String, byte[]> entries) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipArchiveOutputStream zip = new ZipArchiveOutputStream(out)) {
                for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                    zip.putArchiveEntry(new ZipArchiveEntry(entry.getKey()));
                    zip.write(entry.getValue());
                    zip.closeArchiveEntry();
                }
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static byte[] zip(String name, byte[] content) {
        return zip(Map.of(name, content));
    }

    /** A ZIP whose only entry is a Unix symbolic link to {@code target}. */
    public static byte[] zipWithSymlink(String name, String target) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipArchiveOutputStream zip = new ZipArchiveOutputStream(out)) {
                ZipArchiveEntry entry = new ZipArchiveEntry(name);
                entry.setUnixMode(UnixStat.LINK_FLAG | 0777);
                zip.putArchiveEntry(entry);
                zip.write(text(target));
                zip.closeArchiveEntry();
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * A ZIP whose first entry has the encryption flag set in its local and central header (bit 0 of the general
     * purpose flag), the mark of a ZipCrypto- or AES-encrypted entry.
     */
    public static byte[] zipWithEncryptionFlag() {
        byte[] zip = zip("secret.txt", text("not really encrypted"));
        zip[6] |= 1;
        int central = indexOf(zip, new byte[] {'P', 'K', 1, 2});
        zip[central + 8] |= 1;
        return zip;
    }

    /** A ZIP whose first entry claims the compression method {@code method} (local and central header). */
    public static byte[] zipWithMethod(int method) {
        byte[] zip = zip("data.bin", text("payload"));
        zip[8] = (byte) method;
        zip[9] = (byte) (method >> 8);
        int central = indexOf(zip, new byte[] {'P', 'K', 1, 2});
        zip[central + 10] = (byte) method;
        zip[central + 11] = (byte) (method >> 8);
        return zip;
    }

    /**
     * A ZIP of two local entries whose central directory lists only the first: the second entry is hidden from tools
     * that read the central directory, a known way to smuggle content past a check.
     */
    public static byte[] zipWithHiddenEntry() {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        // names long enough that the streaming reader, which skips the central directory by the number of local
        // entries it read, still finds the end record and ends normally
        entries.put("visible-" + "v".repeat(60) + ".txt", text("visible"));
        entries.put("hidden-" + "h".repeat(60) + ".txt", text("hidden"));
        byte[] zip = zip(entries);
        int first = indexOf(zip, new byte[] {'P', 'K', 1, 2});
        int length = 46 + u16(zip, first + 28) + u16(zip, first + 30) + u16(zip, first + 32);
        int second = first + length;
        int end = indexOf(zip, new byte[] {'P', 'K', 5, 6});
        int secondLength = end - second;
        byte[] patched = new byte[zip.length - secondLength];
        System.arraycopy(zip, 0, patched, 0, second);
        System.arraycopy(zip, end, patched, second, zip.length - end);
        int newEnd = second;
        patched[newEnd + 8] = 1;
        patched[newEnd + 9] = 0;
        patched[newEnd + 10] = 1;
        patched[newEnd + 11] = 0;
        patched[newEnd + 12] = (byte) length;
        patched[newEnd + 13] = (byte) (length >> 8);
        patched[newEnd + 14] = 0;
        patched[newEnd + 15] = 0;
        return patched;
    }

    /** A ZIP whose only entry has the given "made by" host and external attributes in its central directory record. */
    public static byte[] zipWithAttributes(String name, int host, long attributes) {
        byte[] zip = zip(name, text("x"));
        int central = indexOf(zip, new byte[] {'P', 'K', 1, 2});
        zip[central + 5] = (byte) host;
        for (int i = 0; i < 4; i++) {
            zip[central + 38 + i] = (byte) (attributes >>> (8 * i));
        }
        return zip;
    }

    /**
     * Two complete ZIP archives in one file, each with its own central directory and end record: the first entry
     * {@code a.txt} reads {@code GOOD} to a reader that stops at the first end record and {@code EVIL} to a tool that
     * reads the last one.
     */
    public static byte[] zipSmuggled() {
        byte[] good = zip("a.txt", text("GOOD"));
        byte[] evil = zip("a.txt", text("EVIL"));
        int central = indexOf(evil, new byte[] {'P', 'K', 1, 2});
        int end = indexOf(evil, new byte[] {'P', 'K', 5, 6});
        putU32(evil, central + 42, good.length);
        putU32(evil, end + 16, getU32(evil, end + 16) + good.length);
        byte[] both = new byte[good.length + evil.length];
        System.arraycopy(good, 0, both, 0, good.length);
        System.arraycopy(evil, 0, both, good.length, evil.length);
        return both;
    }

    /** A valid ZIP written with zip64 records for every entry, to a seekable target or a plain stream. */
    public static byte[] zip64(Map<String, byte[]> entries, boolean seekable) {
        try {
            if (seekable) {
                org.apache.commons.compress.utils.SeekableInMemoryByteChannel channel =
                        new org.apache.commons.compress.utils.SeekableInMemoryByteChannel();
                try (ZipArchiveOutputStream zip = new ZipArchiveOutputStream(channel)) {
                    writeZip64(zip, entries);
                }
                return java.util.Arrays.copyOf(channel.array(), (int) channel.size());
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipArchiveOutputStream zip = new ZipArchiveOutputStream(out)) {
                writeZip64(zip, entries);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void writeZip64(ZipArchiveOutputStream zip, Map<String, byte[]> entries) throws IOException {
        zip.setUseZip64(org.apache.commons.compress.archivers.zip.Zip64Mode.Always);
        for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
            zip.putArchiveEntry(new ZipArchiveEntry(entry.getKey()));
            zip.write(entry.getValue());
            zip.closeArchiveEntry();
        }
    }

    private static long getU32(byte[] data, int at) {
        return u16(data, at) | (long) u16(data, at + 2) << 16;
    }

    private static void putU32(byte[] data, int at, long value) {
        for (int i = 0; i < 4; i++) {
            data[at + i] = (byte) (value >>> (8 * i));
        }
    }

    /** A valid ZIP with bytes in front of it, so that the central directory offset of its end record is wrong. */
    public static byte[] zipWithPrefix() {
        byte[] zip = zip("a.txt", text("a"));
        byte[] prefixed = new byte[zip.length + 100];
        System.arraycopy(zip, 0, prefixed, 100, zip.length);
        System.arraycopy(zip, 0, prefixed, 0, 30);
        return prefixed;
    }

    private static int u16(byte[] data, int at) {
        return (data[at] & 0xff) | (data[at + 1] & 0xff) << 8;
    }

    /** A tar archive of plain files, names kept as they are (absolute paths included). */
    public static byte[] tar(Map<String, byte[]> entries) {
        return tar(entries, false);
    }

    public static byte[] tarGz(Map<String, byte[]> entries) {
        return tar(entries, true);
    }

    private static byte[] tar(Map<String, byte[]> entries, boolean gzip) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (TarArchiveOutputStream tar = new TarArchiveOutputStream(
                    gzip ? new GzipCompressorOutputStream(out) : out, StandardCharsets.UTF_8.name())) {
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
                for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                    TarArchiveEntry tarEntry = new TarArchiveEntry(entry.getKey(), true);
                    tarEntry.setSize(entry.getValue().length);
                    tar.putArchiveEntry(tarEntry);
                    tar.write(entry.getValue());
                    tar.closeArchiveEntry();
                }
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A gzipped tar whose one small file carries a PAX header record with a value of the given length. */
    public static byte[] tarGzWithPaxHeader(int valueLength) {
        return tarGzWithEntry(
                tar -> {
                    TarArchiveEntry entry = new TarArchiveEntry("small.txt", true);
                    entry.addPaxHeader("comment", "a".repeat(valueLength));
                    return entry;
                },
                TarArchiveOutputStream.LONGFILE_POSIX);
    }

    /** A gzipped tar whose one small file has a name of the given length, written as a GNU long-name record. */
    public static byte[] tarGzWithLongName(int nameLength) {
        // the GNU long-name record written by hand: the library's own writer encodes a long name in quadratic time
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (TarArchiveOutputStream tar =
                    new TarArchiveOutputStream(new GzipCompressorOutputStream(out), StandardCharsets.UTF_8.name())) {
                TarArchiveEntry longName = new TarArchiveEntry("././@LongLink", TarConstants.LF_GNUTYPE_LONGNAME);
                longName.setSize(nameLength + 1L);
                tar.putArchiveEntry(longName);
                byte[] chunk = new byte[64 * 1024];
                Arrays.fill(chunk, (byte) 'n');
                for (int left = nameLength; left > 0; left -= chunk.length) {
                    tar.write(chunk, 0, Math.min(left, chunk.length));
                }
                tar.write(0);
                tar.closeArchiveEntry();
                TarArchiveEntry entry = new TarArchiveEntry("short.txt", true);
                byte[] content = text("small");
                entry.setSize(content.length);
                tar.putArchiveEntry(entry);
                tar.write(content);
                tar.closeArchiveEntry();
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] tarGzWithEntry(
            java.util.function.Function<TarArchiveOutputStream, TarArchiveEntry> entryOf, int longFileMode) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (TarArchiveOutputStream tar =
                    new TarArchiveOutputStream(new GzipCompressorOutputStream(out), StandardCharsets.UTF_8.name())) {
                tar.setLongFileMode(longFileMode);
                TarArchiveEntry entry = entryOf.apply(tar);
                byte[] content = text("small");
                entry.setSize(content.length);
                tar.putArchiveEntry(entry);
                tar.write(content);
                tar.closeArchiveEntry();
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * A ZIP of one entry whose central directory record is patched: {@code centralName} replaces the name (same
     * length), {@code method} the compression method and {@code size} the uncompressed size, each when not null.
     */
    public static byte[] zipWithPatchedCentralDirectory(String name, String centralName, Integer method, Long size) {
        byte[] zip = zip(name, text("safe content"));
        int central = indexOf(zip, new byte[] {'P', 'K', 1, 2});
        if (centralName != null) {
            byte[] raw = centralName.getBytes(StandardCharsets.UTF_8);
            if (raw.length != u16(zip, central + 28)) {
                throw new IllegalArgumentException("the central name must have the length of the local name");
            }
            System.arraycopy(raw, 0, zip, central + 46, raw.length);
        }
        if (method != null) {
            zip[central + 10] = (byte) (int) method;
            zip[central + 11] = (byte) (method >> 8);
        }
        if (size != null) {
            for (int i = 0; i < 4; i++) {
                zip[central + 24 + i] = (byte) (size >> (8 * i));
            }
        }
        return zip;
    }

    /** A ZIP of one entry whose central directory record carries the CRC-32 {@code crc} instead of the real one. */
    public static byte[] zipWithPatchedCentralCrc(long crc) {
        byte[] zip = zip("safe.txt", text("safe content"));
        int central = indexOf(zip, new byte[] {'P', 'K', 1, 2});
        putU32(zip, central + 16, crc);
        return zip;
    }

    /** A ZIP of one stored (uncompressed) entry whose local header claims a data descriptor (flag bit 3). */
    public static byte[] zipStoredWithDataDescriptorFlag() {
        byte[] zip = zipWithMethod(ZipArchiveEntry.STORED);
        int local = indexOf(zip, new byte[] {'P', 'K', 3, 4});
        zip[local + 6] |= 0x08;
        int central = indexOf(zip, new byte[] {'P', 'K', 1, 2});
        zip[central + 8] |= 0x08;
        return zip;
    }

    /**
     * Only the zip64 end records: an end record deferring to zip64, a locator and a zip64 end record whose central
     * directory offset plus size overflows a long.
     */
    public static byte[] zip64WithOverflowingOffset() {
        java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocate(56 + 20 + 22).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(0x06064b50)
                .putLong(44)
                .putShort((short) 45)
                .putShort((short) 45)
                .putInt(0)
                .putInt(0);
        buffer.putLong(1).putLong(1).putLong(100).putLong(Long.MAX_VALUE - 10);
        buffer.putInt(0x07064b50).putInt(0).putLong(0).putInt(1);
        buffer.putInt(0x06054b50).putShort((short) 0).putShort((short) 0).putShort((short) 0xffff);
        buffer.putShort((short) 0xffff).putInt(0xffffffff).putInt(0xffffffff).putShort((short) 0);
        return buffer.array();
    }

    /** A tar archive with one entry of the given type flag ({@link TarConstants#LF_SYMLINK}, ...). */
    public static byte[] tarWithSpecialEntry(String name, byte linkFlag) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (TarArchiveOutputStream tar = new TarArchiveOutputStream(out)) {
                TarArchiveEntry entry = new TarArchiveEntry(name, linkFlag);
                if (linkFlag == TarConstants.LF_SYMLINK || linkFlag == TarConstants.LF_LINK) {
                    entry.setLinkName("../../etc/passwd");
                }
                tar.putArchiveEntry(entry);
                tar.closeArchiveEntry();
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {@code content} compressed with gzip; the header names {@code name} when it is not {@code null}. */
    public static byte[] gzip(String name, byte[] content) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            org.apache.commons.compress.compressors.gzip.GzipParameters parameters =
                    new org.apache.commons.compress.compressors.gzip.GzipParameters();
            if (name != null) {
                parameters.setFileName(name);
            }
            try (GzipCompressorOutputStream gzip = new GzipCompressorOutputStream(out, parameters)) {
                gzip.write(content);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {@code count} small files {@code file-<n>.txt}. */
    public static Map<String, byte[]> manyFiles(int count) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (int i = 1; i <= count; i++) {
            files.put("file-" + i + ".txt", text("file " + i));
        }
        return files;
    }

    /** {@code size} zero bytes: compresses about a thousand times. */
    public static byte[] zeros(int size) {
        return new byte[size];
    }

    private static int indexOf(byte[] data, byte[] pattern) {
        outer:
        for (int i = 0; i <= data.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) {
                    continue outer;
                }
            }
            return i;
        }
        throw new IllegalArgumentException("pattern not found in " + Arrays.toString(pattern));
    }
}
