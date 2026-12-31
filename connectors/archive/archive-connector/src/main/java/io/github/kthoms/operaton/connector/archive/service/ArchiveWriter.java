/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipParameters;

/**
 * Writes an archive into memory from files the caller gives. The entry paths pass the same checks as the paths of an
 * archive that is read, so a created archive never carries a path that leaves its directory, and the count and sizes
 * are bounded by the same limits, the size of the created archive by {@code max-archive-size}, which stops the
 * writing at the first byte beyond it. Not thread-safe: one instance per call.
 */
final class ArchiveWriter {

    private final ArchiveSettings settings;
    private final Runnable cancellationCheck;

    ArchiveWriter(ArchiveSettings settings, Runnable cancellationCheck) {
        this.settings = settings;
        this.cancellationCheck = cancellationCheck;
    }

    /**
     * Checks the files and their paths against the limits; the paths come back normalized.
     *
     * @throws ArchiveConnectorException for no file, more than one file for gzip, a refused or repeated path, or an
     *     exceeded limit
     */
    List<NamedContent> check(ArchiveFormat format, List<NamedContent> files) {
        if (files.isEmpty()) {
            throw new ArchiveConnectorException("Creating an archive needs at least one file");
        }
        if (format == ArchiveFormat.GZIP && files.size() != 1) {
            throw new ArchiveConnectorException(
                    "GZIP compresses exactly one file, got %d: use TAR_GZ for several".formatted(files.size()));
        }
        if (files.size() > settings.maxEntries()) {
            throw new ArchiveConnectorException("Creating an archive of %d files is more than the limit of %d"
                            .formatted(files.size(), settings.maxEntries())
                    + " (max-entries)");
        }
        EntryPaths paths = new EntryPaths();
        List<NamedContent> checked = new ArrayList<>();
        long total = 0;
        for (int i = 0; i < files.size(); i++) {
            NamedContent file = files.get(i);
            String label = "File " + (i + 1);
            String path = paths.check(file.path(), label, false);
            if (file.content().length > settings.maxEntryBytes()) {
                throw new ArchiveConnectorException("%s is %d bytes, more than the limit of %d (max-entry-size)"
                        .formatted(label, file.content().length, settings.maxEntryBytes()));
            }
            total += file.content().length;
            if (total > settings.maxTotalBytes()) {
                throw new ArchiveConnectorException(
                        "The files total more than %d bytes (max-total-size)".formatted(settings.maxTotalBytes()));
            }
            checked.add(new NamedContent(path, file.content()));
        }
        return checked;
    }

    /** Writes checked files (see {@link #check}); every entry gets the modification time {@code now}. */
    CreatedArchive write(ArchiveFormat format, List<NamedContent> files, Instant now) {
        BoundedBuffer out = new BoundedBuffer(settings.maxArchiveBytes());
        try {
            switch (format) {
                case ZIP -> writeZip(out, files, now);
                case TAR -> writeTar(out, files, now);
                case TAR_GZ -> {
                    try (GzipCompressorOutputStream gzip =
                            new GzipCompressorOutputStream(out, gzipParameters(null, now))) {
                        writeTar(gzip, files, now);
                    }
                }
                case GZIP -> writeGzip(out, files.get(0), now);
            }
        } catch (ArchiveConnectorException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw ArchiveConnectorException.libraryFailure("Writing the %s archive failed".formatted(format.name()), e);
        }
        return new CreatedArchive(out.toByteArray(), files.size());
    }

    /** The in-memory result: it fails at the first byte beyond {@code max-archive-size}, so the buffer never outgrows it. */
    private static final class BoundedBuffer extends ByteArrayOutputStream {
        private final long limit;

        BoundedBuffer(long limit) {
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
                throw new ArchiveConnectorException(
                        "The created archive is more than the limit of %d bytes (max-archive-size)".formatted(limit));
            }
        }
    }

    private void writeZip(OutputStream out, List<NamedContent> files, Instant now) throws IOException {
        try (ZipArchiveOutputStream zip = new ZipArchiveOutputStream(out)) {
            zip.setEncoding(StandardCharsets.UTF_8.name());
            for (NamedContent file : files) {
                cancellationCheck.run();
                ZipArchiveEntry entry = new ZipArchiveEntry(file.path());
                entry.setSize(file.content().length);
                entry.setTime(now.toEpochMilli());
                zip.putArchiveEntry(entry);
                zip.write(file.content());
                zip.closeArchiveEntry();
            }
            zip.finish();
        }
    }

    private void writeTar(OutputStream out, List<NamedContent> files, Instant now) throws IOException {
        // does not close 'out': the caller closes a wrapping gzip stream, a ByteArrayOutputStream needs no close
        TarArchiveOutputStream tar = new TarArchiveOutputStream(out, StandardCharsets.UTF_8.name());
        tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
        tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
        tar.setAddPaxHeadersForNonAsciiNames(true);
        for (NamedContent file : files) {
            cancellationCheck.run();
            TarArchiveEntry entry = new TarArchiveEntry(file.path());
            entry.setSize(file.content().length);
            entry.setLastModifiedTime(FileTime.from(now));
            tar.putArchiveEntry(entry);
            tar.write(file.content());
            tar.closeArchiveEntry();
        }
        tar.finish();
    }

    private void writeGzip(OutputStream out, NamedContent file, Instant now) throws IOException {
        cancellationCheck.run();
        String name = file.path().substring(file.path().lastIndexOf('/') + 1);
        try (GzipCompressorOutputStream gzip = new GzipCompressorOutputStream(out, gzipParameters(name, now))) {
            gzip.write(file.content());
        }
    }

    /**
     * The gzip header: the file name only when ISO-8859-1 can encode it (the header's charset; another name is left
     * out rather than written garbled, the archive's own file name then carries it), and the modification time.
     */
    private static GzipParameters gzipParameters(String name, Instant now) {
        GzipParameters parameters = new GzipParameters();
        if (name != null && StandardCharsets.ISO_8859_1.newEncoder().canEncode(name)) {
            parameters.setFileName(name);
        }
        parameters.setModificationTime(now.toEpochMilli());
        return parameters;
    }
}
