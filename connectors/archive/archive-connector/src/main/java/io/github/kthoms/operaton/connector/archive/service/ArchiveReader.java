/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipMethod;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

/**
 * Reads one archive from memory, streaming entry by entry, and stops at the first refused entry or exceeded limit:
 * the entry count, the size of each entry and of all entries, and the compression ratio are counted from the bytes
 * actually expanded, never taken from the headers, which an attacker writes. Not thread-safe: one instance per call.
 */
final class ArchiveReader {

    private static final int CHUNK = 8192;
    private static final int TAR_MAGIC_OFFSET = 257;

    /**
     * The most bytes of tar header records one entry may have: its 512-byte header plus PAX and GNU long-name or
     * long-link records. A legitimate entry needs a few KiB (names are refused above 1024 characters anyway); the
     * library reads these records into memory before it returns the entry, so they are bounded here.
     */
    static final int TAR_MAX_HEADER_BYTES = 1024 * 1024;

    /** Tar bytes per entry that are not content: header, PAX record and padding; they do not count against max-total-size. */
    static final int TAR_HEADER_ALLOWANCE = 4096;

    /** Tar bytes after the last entry: the end-of-archive blocks and the padding to a full record. */
    static final int TAR_END_ALLOWANCE = 20 * 1024;

    private final ArchiveSettings settings;
    private final Runnable cancellationCheck;
    private final EntryPaths paths = new EntryPaths();
    private final List<ArchiveEntry> entries = new ArrayList<>();
    private final List<ExtractedFile> files = new ArrayList<>();
    private final boolean keepContent;
    private CountingInputStream raw;
    private long total;
    private int count;

    /**
     * @param keepContent whether file contents are kept (extract) or only counted (list)
     * @param cancellationCheck called before each entry and each chunk; throws when the call was cancelled
     */
    ArchiveReader(ArchiveSettings settings, boolean keepContent, Runnable cancellationCheck) {
        this.settings = settings;
        this.keepContent = keepContent;
        this.cancellationCheck = cancellationCheck;
    }

    /**
     * The format of an archive from its first bytes: ZIP, gzip (a tar inside makes it {@link ArchiveFormat#TAR_GZ}) or
     * a POSIX tar (the {@code ustar} magic).
     *
     * @throws ArchiveConnectorException when the bytes match none of them
     */
    static ArchiveFormat detect(byte[] archive) {
        if (archive.length >= 4
                && archive[0] == 'P'
                && archive[1] == 'K'
                && ((archive[2] == 3 && archive[3] == 4) || (archive[2] == 5 && archive[3] == 6))) {
            return ArchiveFormat.ZIP;
        }
        if (archive.length >= 2 && (archive[0] & 0xff) == 0x1f && (archive[1] & 0xff) == 0x8b) {
            try (InputStream in = gunzip(new ByteArrayInputStream(archive))) {
                return isTar(in.readNBytes(TAR_MAGIC_OFFSET + 5)) ? ArchiveFormat.TAR_GZ : ArchiveFormat.GZIP;
            } catch (IOException | RuntimeException e) {
                throw ArchiveConnectorException.libraryFailure("The archive cannot be read as gzip", e);
            }
        }
        if (isTar(archive)) {
            return ArchiveFormat.TAR;
        }
        throw new ArchiveConnectorException(
                "The archive format cannot be detected (no ZIP, gzip or POSIX tar signature): pass 'format'");
    }

    private static boolean isTar(byte[] header) {
        byte[] magic = "ustar".getBytes(StandardCharsets.US_ASCII);
        if (header.length < TAR_MAGIC_OFFSET + magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (header[TAR_MAGIC_OFFSET + i] != magic[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Reads the archive.
     *
     * @param gzipFallbackName the entry name of a gzip file whose header names no file
     * @throws ArchiveConnectorException for a refused entry, an exceeded limit or an unreadable archive
     */
    Listing read(byte[] archive, ArchiveFormat format, String gzipFallbackName) {
        if (archive.length > settings.maxArchiveBytes()) {
            throw new ArchiveConnectorException("The archive is %d bytes, more than the limit of %d (max-archive-size)"
                    .formatted(archive.length, settings.maxArchiveBytes()));
        }
        raw = new CountingInputStream(new ByteArrayInputStream(archive));
        try {
            switch (format) {
                case ZIP -> readZip(archive);
                case TAR -> readTar(new TarBudget(raw));
                case TAR_GZ -> readTar(new TarBudget(gunzip(raw)));
                case GZIP -> readGzip(gzipFallbackName);
            }
        } catch (ArchiveConnectorException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw ArchiveConnectorException.libraryFailure(
                    "The archive cannot be read as %s".formatted(format.name()), e);
        }
        return new Listing(format, entries, files, total);
    }

    private void readZip(byte[] archive) throws IOException {
        // the central directory first: links are marked only there, and its entry count bounds what is streamed
        List<ZipCentralDirectory.Record> central = ZipCentralDirectory.check(archive, settings.maxEntries());
        // names exactly as stored (no Unicode extra field), so they can be compared with the central directory;
        // stored entries with a data descriptor are refused: their end can only be guessed from a signature
        try (ZipArchiveInputStream zip = new ZipArchiveInputStream(raw, StandardCharsets.UTF_8.name(), false, false)) {
            ZipArchiveEntry entry;
            Streamed previous = null;
            while (true) {
                entry = nextZipEntry(zip);
                // a data descriptor is read when the next entry is requested: only now are the previous sizes known
                if (previous != null) {
                    previous.verify();
                }
                if (entry == null) {
                    break;
                }
                String label = label();
                if (count > central.size()) {
                    throw hiddenEntry(count, central.size());
                }
                ZipCentralDirectory.Record record = central.get(count - 1);
                if (entry.getGeneralPurposeBit().usesEncryption()
                        || entry.getGeneralPurposeBit().usesStrongEncryption()) {
                    throw new ArchiveConnectorException(
                            "%s is encrypted: encrypted archives are refused".formatted(label));
                }
                if (entry.getMethod() == ZipEntry.STORED
                        && entry.getGeneralPurposeBit().usesDataDescriptor()) {
                    throw new ArchiveConnectorException(("%s is stored uncompressed with a data descriptor: such"
                                    + " entries are refused (their end can only be guessed)")
                            .formatted(label));
                }
                if (!zip.canReadEntryData(entry)) {
                    ZipMethod method = ZipMethod.getMethodByCode(entry.getMethod());
                    throw new ArchiveConnectorException("%s uses the unsupported compression method %s"
                            .formatted(label, method == null ? "code " + entry.getMethod() : method.name()));
                }
                if (!Arrays.equals(entry.getRawName(), record.rawName()) || entry.getMethod() != record.method()) {
                    throw mismatch(label, "name or compression method");
                }
                long time = entry.getTime();
                long size = accept(
                        entry.getName(),
                        entry.isDirectory(),
                        time < 0 ? null : Instant.ofEpochMilli(time),
                        zip,
                        record.size());
                previous = new Streamed(entry, record, size, label);
            }
        }
        if (count != central.size()) {
            throw hiddenEntry(count, central.size());
        }
    }

    private static ArchiveConnectorException hiddenEntry(int local, int central) {
        String counts = local > central
                ? "more local entries than the %d in its central directory".formatted(central)
                : "%d local entries but %d in its central directory".formatted(local, central);
        return new ArchiveConnectorException(
                "The ZIP archive has %s: an entry is hidden from one of them, which is refused".formatted(counts));
    }

    /** A streamed ZIP entry, compared with its central directory record once its sizes are known. */
    private record Streamed(ZipArchiveEntry entry, ZipCentralDirectory.Record record, long size, String label) {
        void verify() {
            if (size != record.size()
                    || entry.getSize() != record.size()
                    || entry.getCompressedSize() != record.compressedSize()) {
                throw mismatch(label, "size");
            }
            // the local header's CRC-32, or the data descriptor's when the entry has one (read by now)
            if (entry.getCrc() != record.crc()) {
                throw mismatch(label, "CRC-32");
            }
        }
    }

    private static ArchiveConnectorException mismatch(String label, String what) {
        return new ArchiveConnectorException(
                "%s differs between its local header and the central directory (%s): such archives are refused"
                        .formatted(label, what));
    }

    private ZipArchiveEntry nextZipEntry(ZipArchiveInputStream zip) throws IOException {
        cancellationCheck.run();
        ZipArchiveEntry entry = zip.getNextEntry();
        if (entry != null) {
            countEntry();
        }
        return entry;
    }

    private void readTar(TarBudget in) throws IOException {
        try (TarArchiveInputStream tar = new TarArchiveInputStream(in, StandardCharsets.UTF_8.name())) {
            while (true) {
                cancellationCheck.run();
                in.startHeaders(count + 1);
                TarArchiveEntry entry = tar.getNextEntry();
                in.endHeaders();
                if (entry == null) {
                    return;
                }
                countEntry();
                String label = label();
                if (entry.isSymbolicLink() || entry.isLink()) {
                    throw new ArchiveConnectorException("%s is a %s link: links are refused"
                            .formatted(label, entry.isSymbolicLink() ? "symbolic" : "hard"));
                }
                if (entry.isCharacterDevice()
                        || entry.isBlockDevice()
                        || entry.isFIFO()
                        || (!entry.isFile() && !entry.isDirectory())) {
                    throw new ArchiveConnectorException(
                            "%s is a device, FIFO or other special file: only files and directories are accepted"
                                    .formatted(label));
                }
                Instant modified = entry.getLastModifiedTime() == null
                        ? null
                        : entry.getLastModifiedTime().toInstant();
                accept(entry.getName(), entry.isDirectory(), modified, tar, entry.getSize());
            }
        }
    }

    private void readGzip(String fallbackName) throws IOException {
        try (GzipCompressorInputStream gzip = gunzip(raw)) {
            cancellationCheck.run();
            countEntry();
            String name = gzip.getMetaData().getFileName();
            long time = gzip.getMetaData().getModificationTime();
            accept(
                    name == null || name.isEmpty() ? fallbackName : name,
                    false,
                    time <= 0 ? null : Instant.ofEpochMilli(time),
                    gzip,
                    -1);
        }
    }

    /** A gzip stream that also reads concatenated members, as {@code gunzip} does. */
    private static GzipCompressorInputStream gunzip(InputStream in) throws IOException {
        return GzipCompressorInputStream.builder()
                .setInputStream(in)
                .setDecompressConcatenated(true)
                .get();
    }

    private void countEntry() {
        count++;
        if (count > settings.maxEntries()) {
            throw new ArchiveConnectorException(
                    "The archive has more than %d entries (max-entries)".formatted(settings.maxEntries()));
        }
    }

    private String label() {
        return "Entry " + count;
    }

    /**
     * Checks the path, expands the content against the limits and records the entry.
     *
     * @param sizeHint the size the archive declares, or -1; only sizes the buffer, never trusted for a limit
     * @return the expanded size
     */
    private long accept(String name, boolean directory, Instant modified, InputStream content, long sizeHint)
            throws IOException {
        String label = label();
        String path = paths.check(name, label, directory);
        Buffer kept = keepContent && !directory ? new Buffer(initialCapacity(sizeHint)) : null;
        long size = expand(content, label, kept);
        if (path.isEmpty()) {
            // the root directory entry ("./"): counted against max-entries, not listed
            return size;
        }
        ArchiveEntry entry = new ArchiveEntry(path, directory, size, modified);
        entries.add(entry);
        if (kept != null) {
            files.add(new ExtractedFile(entry, kept.toArray()));
        }
        return size;
    }

    private int initialCapacity(long sizeHint) {
        return initialCapacity(sizeHint, settings.maxEntryBytes(), settings.maxTotalBytes() - total);
    }

    /**
     * The first buffer size of an entry: the declared size, bounded by what the limits still allow, so a false header
     * cannot allocate more than a true one could fill; {@value #CHUNK} when no size is declared.
     */
    static int initialCapacity(long sizeHint, long maxEntryBytes, long remainingTotalBytes) {
        if (sizeHint < 0) {
            return CHUNK;
        }
        long allowed = Math.min(maxEntryBytes, Math.max(0, remainingTotalBytes));
        return (int) Math.min(Math.min(sizeHint, allowed), Buffer.MAX_CAPACITY);
    }

    /** Reads one entry to its end, counting it against the limits; keeps the bytes when {@code kept} is given. */
    private long expand(InputStream content, String label, Buffer kept) throws IOException {
        byte[] buffer = new byte[CHUNK];
        long size = 0;
        int n;
        while (true) {
            cancellationCheck.run();
            n = content.read(buffer);
            if (n < 0) {
                return size;
            }
            size += n;
            total += n;
            if (size > settings.maxEntryBytes()) {
                throw new ArchiveConnectorException(
                        "%s expands to more than %d bytes (max-entry-size)".formatted(label, settings.maxEntryBytes()));
            }
            if (total > settings.maxTotalBytes()) {
                throw tooLarge();
            }
            if (total > ArchiveSettings.RATIO_CHECK_MIN_BYTES
                    && total > (long) settings.maxCompressionRatio() * Math.max(1, raw.count())) {
                throw new ArchiveConnectorException(
                        ("The archive expands to more than %d times its compressed size (max-compression-ratio):"
                                        + " a possible decompression bomb")
                                .formatted(settings.maxCompressionRatio()));
            }
            if (kept != null) {
                kept.write(buffer, n);
            }
        }
    }

    private ArchiveConnectorException tooLarge() {
        return new ArchiveConnectorException(
                "The archive expands to more than %d bytes (max-total-size)".formatted(settings.maxTotalBytes()));
    }

    /**
     * The content of one entry: grows from its initial capacity and hands its array over without a copy when it is
     * full, so an entry of a correctly declared size needs its size once, not three times (doubling plus copy).
     */
    private static final class Buffer {
        static final int MAX_CAPACITY = Integer.MAX_VALUE - 8;
        private byte[] data;
        private int length;

        Buffer(int capacity) {
            data = new byte[capacity];
        }

        void write(byte[] bytes, int n) {
            if (length + n > data.length) {
                long grown = Math.max((long) length + n, Math.min((long) data.length * 2, MAX_CAPACITY));
                if (grown > MAX_CAPACITY) {
                    throw new ArchiveConnectorException("An entry is larger than a Java array can hold");
                }
                data = Arrays.copyOf(data, Math.max((int) grown, CHUNK));
            }
            System.arraycopy(bytes, 0, data, length, n);
            length += n;
        }

        byte[] toArray() {
            return length == data.length ? data : Arrays.copyOf(data, length);
        }
    }

    /**
     * Sits between the decompressor and the tar reader and counts every tar byte, so the records the library expands
     * on its own (PAX headers, GNU long names and links, sparse maps) are bounded too: the header records of one entry
     * by {@value #TAR_MAX_HEADER_BYTES} bytes, and the whole stream by {@code max-total-size} plus
     * {@value #TAR_HEADER_ALLOWANCE} bytes per entry and {@value #TAR_END_ALLOWANCE} bytes at the end. Checks for
     * cancellation on every read.
     */
    private final class TarBudget extends FilterInputStream {
        private long read;
        private long headersStart = -1;
        private int headerEntry;

        TarBudget(InputStream in) {
            super(in);
        }

        void startHeaders(int entry) {
            headersStart = read;
            headerEntry = entry;
        }

        void endHeaders() {
            headersStart = -1;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n <= 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            cancellationCheck.run();
            int n = super.read(b, off, len);
            if (n > 0) {
                count(n);
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            cancellationCheck.run();
            long skipped = super.skip(n);
            if (skipped > 0) {
                count(skipped);
            }
            return skipped;
        }

        private void count(long n) {
            read += n;
            if (headersStart >= 0 && read - headersStart > TAR_MAX_HEADER_BYTES) {
                throw new ArchiveConnectorException(("Entry %d has more than %d bytes of tar header records (PAX or"
                                + " GNU long name): refused as a possible decompression bomb")
                        .formatted(headerEntry, TAR_MAX_HEADER_BYTES));
            }
            // compared as a difference, so a max-total-size near Long.MAX_VALUE cannot overflow
            if (read - settings.maxTotalBytes() > (count + 1L) * TAR_HEADER_ALLOWANCE + TAR_END_ALLOWANCE) {
                throw tooLarge();
            }
        }
    }

    /** Counts the bytes taken from the archive, the compressed side of the ratio. */
    private static final class CountingInputStream extends FilterInputStream {
        private long count;

        CountingInputStream(InputStream in) {
            super(in);
        }

        long count() {
            return count;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                count += n;
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long skipped = super.skip(n);
            count += skipped;
            return skipped;
        }
    }
}
