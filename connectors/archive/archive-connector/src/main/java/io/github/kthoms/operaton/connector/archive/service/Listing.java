/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import java.util.List;

/**
 * The result of reading an archive.
 *
 * @param format the format of the archive (detected or given)
 * @param entries every entry in archive order, directories included; the root directory entry ({@code ./}) is left out
 * @param files the file entries with their content in archive order; empty when the archive was only listed
 * @param totalSize the uncompressed size of all entries in bytes
 */
public record Listing(ArchiveFormat format, List<ArchiveEntry> entries, List<ExtractedFile> files, long totalSize) {

    public Listing {
        entries = List.copyOf(entries);
        files = List.copyOf(files);
    }

    /** The number of entries that are files. */
    public int fileCount() {
        return (int) entries.stream().filter(entry -> !entry.directory()).count();
    }
}
