/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import java.time.Instant;
import java.util.List;

/** The results of the {@link SmbSession} operations. */
public final class SmbResults {

    private SmbResults() {}

    /** The kind of a file system entry on the share. */
    public enum EntryType {
        FILE,
        DIRECTORY,
        SYMLINK,
        OTHER;

        /** The lower-case name used in listings and parameters ({@code file}, {@code directory}, ...). */
        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * One entry of a listing or the result of a {@code stat}.
     *
     * @param name the file name
     * @param path the path inside the share, normalised (no leading slash, {@code /} separators)
     * @param relativePath the path relative to the listed directory ({@code name} for a stat)
     * @param type the kind of entry; symbolic links are reported as such and never followed
     * @param size the size in bytes
     * @param modifiedTime the last modification time, {@code null} if the server reports none
     * @param attributes the DOS attributes as comma-separated lower-case words ({@code readonly}, {@code hidden},
     *     {@code system}, {@code archive}); empty if none is set
     */
    public record Entry(
            String name,
            String path,
            String relativePath,
            EntryType type,
            long size,
            Instant modifiedTime,
            String attributes) {}

    /** Result of an upload. {@code atomic} tells whether the temp-name-and-rename way was used. */
    public record PutResult(String path, long size, boolean atomic) {}

    /** A downloaded file; {@code content} is never larger than the limit of the call. */
    public record GetResult(String path, byte[] content, Instant modifiedTime, boolean deleted) {}

    /** Result of a listing; {@code truncated} is set when more entries matched than were returned. */
    public record ListResult(String path, List<Entry> entries, boolean truncated) {}
}
