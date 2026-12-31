/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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
                case TAR -> readTar(raw);
                case TAR_GZ -> readTar(gunzip(raw));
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
        int central = ZipCentralDirectory.check(archive, settings.maxEntries());
        try (ZipArchiveInputStream zip = new ZipArchiveInputStream(raw, StandardCharsets.UTF_8.name(), true, true)) {
            ZipArchiveEntry entry;
            while ((entry = nextZipEntry(zip)) != null) {
                String label = label();
                if (entry.getGeneralPurposeBit().usesEncryption()
                        || entry.getGeneralPurposeBit().usesStrongEncryption()) {
                    throw new ArchiveConnectorException(
                            "%s is encrypted: encrypted archives are refused".formatted(label));
                }
                if (entry.isUnixSymlink()) {
                    throw new ArchiveConnectorException("%s is a symbolic link: links are refused".formatted(label));
                }
                if (!zip.canReadEntryData(entry)) {
                    ZipMethod method = ZipMethod.getMethodByCode(entry.getMethod());
                    throw new ArchiveConnectorException("%s uses the unsupported compression method %s"
                            .formatted(label, method == null ? "code " + entry.getMethod() : method.name()));
                }
                long time = entry.getTime();
                accept(entry.getName(), entry.isDirectory(), time < 0 ? null : Instant.ofEpochMilli(time), zip);
            }
        }
        if (count != central) {
            throw new ArchiveConnectorException(
                    "The ZIP archive has %d local entries but %d in its central directory: an entry is hidden from one"
                                    .formatted(count, central)
                            + " of them, which is refused");
        }
    }

    private ZipArchiveEntry nextZipEntry(ZipArchiveInputStream zip) throws IOException {
        cancellationCheck.run();
        ZipArchiveEntry entry = zip.getNextEntry();
        if (entry != null) {
            countEntry();
        }
        return entry;
    }

    private void readTar(InputStream in) throws IOException {
        try (TarArchiveInputStream tar = new TarArchiveInputStream(in, StandardCharsets.UTF_8.name())) {
            while (true) {
                cancellationCheck.run();
                TarArchiveEntry entry = tar.getNextEntry();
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
                accept(entry.getName(), entry.isDirectory(), modified, tar);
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
                    gzip);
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

    private void accept(String name, boolean directory, Instant modified, InputStream content) throws IOException {
        String label = label();
        String path = paths.check(name, label, directory);
        ByteArrayOutputStream kept = keepContent && !directory ? new ByteArrayOutputStream() : null;
        long size = expand(content, label, kept);
        if (path.isEmpty()) {
            // the root directory entry ("./"): counted against max-entries, not listed
            return;
        }
        ArchiveEntry entry = new ArchiveEntry(path, directory, size, modified);
        entries.add(entry);
        if (kept != null) {
            files.add(new ExtractedFile(entry, kept.toByteArray()));
        }
    }

    /** Reads one entry to its end, counting it against the limits; keeps the bytes when {@code kept} is given. */
    private long expand(InputStream content, String label, ByteArrayOutputStream kept) throws IOException {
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
                throw new ArchiveConnectorException("The archive expands to more than %d bytes (max-total-size)"
                        .formatted(settings.maxTotalBytes()));
            }
            if (total > ArchiveSettings.RATIO_CHECK_MIN_BYTES
                    && total > (long) settings.maxCompressionRatio() * Math.max(1, raw.count())) {
                throw new ArchiveConnectorException(
                        ("The archive expands to more than %d times its compressed size (max-compression-ratio):"
                                        + " a possible decompression bomb")
                                .formatted(settings.maxCompressionRatio()));
            }
            if (kept != null) {
                kept.write(buffer, 0, n);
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
