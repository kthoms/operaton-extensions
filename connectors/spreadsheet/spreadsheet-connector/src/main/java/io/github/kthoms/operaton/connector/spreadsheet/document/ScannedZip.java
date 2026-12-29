/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.poi.openxml4j.util.ZipEntrySource;

/**
 * The parts of a ZIP archive, inflated once into memory while the limits are enforced, and handed to POI as they are.
 * POI then parses exactly the bytes that were checked: there is no second ZIP parser (and no second view of the
 * archive, which could differ in the entries it sees or in their sizes) between the check and the parse. The
 * archive is read through its local file headers (the central directory is not consulted); sizes are counted from the
 * bytes inflated, never from the sizes the headers declare.
 */
final class ScannedZip implements ZipEntrySource {

    private final Map<String, byte[]> parts = new LinkedHashMap<>();
    private final Map<String, ZipArchiveEntry> entries = new LinkedHashMap<>();
    private boolean closed;

    private ScannedZip() {}

    /**
     * Inflates every part, failing as soon as a limit is exceeded.
     *
     * @throws SpreadsheetOperationException for too many parts, too many bytes after decompression, two parts of the
     *     same name, an empty archive or an archive that cannot be read
     */
    static ScannedZip scan(byte[] bytes, Settings settings) {
        ScannedZip zip = new ScannedZip();
        long total = 0;
        byte[] buffer = new byte[8192];
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (zip.parts.size() >= settings.maxZipEntries()) {
                    throw new SpreadsheetOperationException(
                            "The XLSX file has more than %d parts (maxZipEntries)".formatted(settings.maxZipEntries()));
                }
                String name = entry.getName();
                if (zip.parts.containsKey(name)) {
                    throw new SpreadsheetOperationException(
                            "The XLSX file has two parts of the same name, which is ambiguous");
                }
                ByteArrayOutputStream part = new ByteArrayOutputStream();
                int read;
                while ((read = in.read(buffer)) > 0) {
                    Cancellation.check(Cancellation.ZIP_CHUNKS);
                    total += read;
                    if (total > settings.maxUncompressedBytes()) {
                        throw new SpreadsheetOperationException(
                                "The XLSX file is larger than %d bytes after decompression (maxUncompressedBytes)"
                                        .formatted(settings.maxUncompressedBytes()));
                    }
                    part.write(buffer, 0, read);
                }
                byte[] content = part.toByteArray();
                ZipArchiveEntry described = new ZipArchiveEntry(name);
                described.setSize(content.length);
                zip.parts.put(name, content);
                zip.entries.put(name, described);
            }
        } catch (SpreadsheetOperationException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw SpreadsheetOperationException.libraryFailure("The document is not a readable ZIP archive", e);
        }
        if (zip.parts.isEmpty()) {
            throw new SpreadsheetOperationException("The document is not an XLSX file (the ZIP archive is empty)");
        }
        return zip;
    }

    @Override
    public Enumeration<? extends ZipArchiveEntry> getEntries() {
        return Collections.enumeration(entries.values());
    }

    @Override
    public ZipArchiveEntry getEntry(String path) {
        return entries.get(path);
    }

    @Override
    public InputStream getInputStream(ZipArchiveEntry entry) throws IOException {
        byte[] content = parts.get(entry.getName());
        if (content == null) {
            throw new IOException("no such part");
        }
        return new ByteArrayInputStream(content);
    }

    @Override
    public void close() {
        closed = true;
    }

    @Override
    public boolean isClosed() {
        return closed;
    }
}
