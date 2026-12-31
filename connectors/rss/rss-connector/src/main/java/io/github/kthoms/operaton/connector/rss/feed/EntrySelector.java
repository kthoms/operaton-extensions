/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Picks the new entries of a feed for a marker and orders them oldest first. Stateless.
 *
 * <ul>
 *   <li>No marker: every entry, in reverse feed order (feeds list the newest entry first).
 *   <li>{@code sinceId}: the entries above the entry with that id, in reverse feed order; when the feed no longer
 *       contains it, every entry ({@code markerFound=false}).
 *   <li>{@code sinceDate}: the entries whose date (published, else updated) is after it, by date ascending (entries of
 *       the same date in reverse feed order); an entry without a date fails the call.
 * </ul>
 *
 * <p>{@code maxResults} keeps the oldest new entries. In date mode the cut never splits entries of the same date, so
 * that the next read by date (strictly after the last date returned) loses none of them: the entries that share the
 * date of the first one left out are left out too.
 */
final class EntrySelector {

    private EntrySelector() {}

    /**
     * The selection.
     *
     * @param entries the new entries, oldest first, at most {@code maxResults}
     * @param hasMore whether {@code maxResults} left new entries out
     * @param markerFound whether the {@code sinceId} entry is in the feed; {@code null} without {@code sinceId}
     */
    record Selection(List<FeedEntry> entries, boolean hasMore, Boolean markerFound) {}

    static Selection select(List<FeedEntry> feed, FetchRequest request, String host) {
        List<FeedEntry> fresh;
        Boolean markerFound = null;
        boolean byDate = request.sinceDate() != null;
        if (request.sinceId() != null) {
            int marker = -1;
            for (FeedEntry entry : feed) {
                if (entry.id() == null) {
                    throw new RssConnectorException(
                            "Entry %d of the feed from %s has neither an id (guid) nor a link, so 'sinceId' cannot be used with this feed: use 'sinceDate'"
                                    .formatted(entry.position(), HostPolicy.clean(host)));
                }
                if (marker < 0 && entry.id().equals(request.sinceId())) {
                    marker = entry.position() - 1;
                }
            }
            markerFound = marker >= 0;
            fresh = reversed(marker >= 0 ? feed.subList(0, marker) : feed);
        } else if (byDate) {
            fresh = new ArrayList<>();
            for (FeedEntry entry : reversed(feed)) {
                Instant date = entry.date();
                if (date == null) {
                    throw new RssConnectorException(
                            "Entry %d of the feed from %s has no date (published or updated), so 'sinceDate' cannot be used with this feed: use 'sinceId'"
                                    .formatted(entry.position(), HostPolicy.clean(host)));
                }
                if (date.isAfter(request.sinceDate())) {
                    fresh.add(entry);
                }
            }
            // stable: entries of the same date keep the reverse feed order
            fresh.sort(Comparator.comparing(FeedEntry::date));
        } else {
            fresh = reversed(feed);
        }
        Integer max = request.maxResults();
        if (max == null || fresh.size() <= max) {
            return new Selection(fresh, false, markerFound);
        }
        int cut = max;
        if (byDate) {
            Instant firstLeftOut = fresh.get(cut).date();
            while (cut > 0 && Objects.equals(fresh.get(cut - 1).date(), firstLeftOut)) {
                cut--;
            }
            if (cut == 0) {
                throw new RssConnectorException(
                        "More than %d new entries of the feed from %s share the date %s: 'maxResults' would split them and the next read by date would lose some; raise 'maxResults'"
                                .formatted(max, HostPolicy.clean(host), firstLeftOut));
            }
        }
        return new Selection(List.copyOf(fresh.subList(0, cut)), true, markerFound);
    }

    private static List<FeedEntry> reversed(List<FeedEntry> entries) {
        List<FeedEntry> copy = new ArrayList<>(entries);
        Collections.reverse(copy);
        return copy;
    }
}
