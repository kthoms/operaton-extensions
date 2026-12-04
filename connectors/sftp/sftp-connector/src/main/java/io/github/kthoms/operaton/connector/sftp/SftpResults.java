/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import java.time.Instant;
import java.util.List;

/** The results of the {@link SftpSession} operations. */
public final class SftpResults {

    private SftpResults() {}

    /** The kind of a remote file system entry. */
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
     * @param path the remote path as used in calls
     * @param relativePath the path relative to the listed directory ({@code name} for a stat)
     * @param type the kind of entry; symbolic links are reported as such and never followed
     * @param size the size in bytes
     * @param modifiedTime the last modification time, {@code null} if the server reports none
     * @param permissions the permission bits as octal text such as {@code 644}, {@code null} if unknown
     */
    public record Entry(
            String name,
            String path,
            String relativePath,
            EntryType type,
            long size,
            Instant modifiedTime,
            String permissions) {}

    /** Result of an upload. {@code atomic} tells whether the temp-name-and-rename way was used. */
    public record PutResult(String path, long size, boolean atomic) {}

    /** A downloaded file; {@code content} is never larger than the limit of the call. */
    public record GetResult(String path, byte[] content, Instant modifiedTime, boolean deleted) {}

    /** Result of a listing; {@code truncated} is set when more entries matched than were returned. */
    public record ListResult(String path, List<Entry> entries, boolean truncated) {}
}
