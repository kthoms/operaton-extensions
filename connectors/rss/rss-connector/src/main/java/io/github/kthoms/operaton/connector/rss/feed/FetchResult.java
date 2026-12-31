/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import java.time.Instant;
import java.util.List;

/**
 * The result of one feed read. Immutable.
 *
 * @param notModified whether the server answered {@code 304 Not Modified} to the conditional GET (then
 *     {@code entries} is empty and the feed fields are {@code null})
 * @param entries the new entries, the oldest first
 * @param hasMore whether {@code maxResults} left new entries out (the next read with {@code nextSinceId} or
 *     {@code nextSinceDate} returns them)
 * @param markerFound for a read with {@code sinceId}: whether the feed still contains that entry ({@code false}: all
 *     entries were returned); {@code null} without {@code sinceId} and for {@code 304}
 * @param nextSinceId the marker for the next read by id: the id of the newest returned entry, or the given
 *     {@code sinceId} when nothing was returned; can be {@code null}
 * @param nextSinceDate the marker for the next read by date: the latest date of the returned entries, or the given
 *     {@code sinceDate} when none of them has a date; can be {@code null}
 * @param etag the {@code ETag} of the answer; on a {@code 304} without one the one that was sent; {@code null} when
 *     the server sent none
 * @param lastModified the {@code Last-Modified} of the answer; on a {@code 304} without one the one that was sent;
 *     {@code null} when the server sent none
 * @param feedTitle the title of the feed, or {@code null}
 * @param feedLink the link of the feed, or {@code null}
 * @param feedType ROME's name of the format, such as {@code rss_2.0} or {@code atom_1.0}; {@code null} on
 *     {@code 304}
 */
public record FetchResult(
        boolean notModified,
        List<FeedEntry> entries,
        boolean hasMore,
        Boolean markerFound,
        String nextSinceId,
        Instant nextSinceDate,
        String etag,
        String lastModified,
        String feedTitle,
        String feedLink,
        String feedType) {

    /** Copies the entries. */
    public FetchResult {
        entries = List.copyOf(entries);
    }
}
