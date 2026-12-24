/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** The results of the {@link WebdavSession} operations. */
public final class WebdavResults {

    private WebdavResults() {}

    /** The kind of a remote entry. */
    public enum EntryType {
        FILE,
        DIRECTORY;

        /** The lower-case name used in listings and parameters ({@code file}, {@code directory}). */
        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * One entry of a listing or the result of a {@code stat}.
     *
     * @param name the file or directory name
     * @param path the path as used in calls: relative to the base URL, starting with {@code /}, no
     *     trailing {@code /}
     * @param relativePath the path relative to the listed directory ({@code name} for a stat)
     * @param type the kind of entry
     * @param size the size in bytes, 0 for a directory, {@code null} for a file when the server reports none
     * @param modifiedTime the last modification time, {@code null} if the server reports none
     * @param etag the entity tag, {@code null} if the server reports none
     * @param contentType the media type the server reports, {@code null} if none
     */
    public record Entry(
            String name,
            String path,
            String relativePath,
            EntryType type,
            Long size,
            Instant modifiedTime,
            String etag,
            String contentType) {}

    /**
     * Result of an upload.
     *
     * @param path the normalized path
     * @param size the number of bytes uploaded
     * @param created {@code true} if the server created the file, {@code false} if it replaced one,
     *     {@code null} if its status did not say (see the README)
     * @param etag the entity tag the server returned, {@code null} if it returned none or one that
     *     could not be read
     */
    public record PutResult(String path, long size, Boolean created, String etag) {}

    /**
     * A downloaded file; {@code content} is never larger than the limit of the call.
     *
     * @param path the normalized path
     * @param content the bytes
     * @param modifiedTime the {@code Last-Modified} the server returned, {@code null} if none
     * @param etag the {@code ETag} the server returned, {@code null} if none
     * @param deleted whether the file was deleted after the download
     */
    public record GetResult(String path, byte[] content, Instant modifiedTime, String etag, boolean deleted) {}

    /** Result of a listing; {@code truncated} is set when more entries matched than were returned. */
    public record ListResult(String path, List<Entry> entries, boolean truncated, int skipped) {}

    /**
     * Result of a move or a copy.
     *
     * @param created {@code true} if the target did not exist, {@code false} if it was replaced,
     *     {@code null} if the server's status did not say
     * @param etag the entity tag the server returned for the target, {@code null} if none or unreadable
     */
    public record TransferResult(String source, String target, Boolean created, String etag) {}
}
