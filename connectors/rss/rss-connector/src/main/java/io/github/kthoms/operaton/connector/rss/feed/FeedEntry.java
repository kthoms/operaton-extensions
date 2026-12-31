/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One entry of a feed (an RSS {@code item} or an Atom {@code entry}), in the order of the feed. Immutable.
 *
 * @param position the 1-based position in the feed, for messages
 * @param id the RSS {@code guid} or Atom {@code id}; without one the link (ROME's rule for RSS); {@code null} when the
 *     entry has neither
 * @param title the title, or {@code null}
 * @param link the link, or {@code null}
 * @param published the publication date (RSS {@code pubDate}, Atom {@code published}), or {@code null}
 * @param updated the update date (Atom {@code updated}), or {@code null}
 * @param author the author, or {@code null}
 * @param summary the RSS {@code description} or Atom {@code summary} as the feed carries it (may contain HTML), or
 *     {@code null}
 * @param categories the category names, possibly empty
 */
public record FeedEntry(
        int position,
        String id,
        String title,
        String link,
        Instant published,
        Instant updated,
        String author,
        String summary,
        List<String> categories) {

    /** Copies the categories. */
    public FeedEntry {
        categories = List.copyOf(categories);
    }

    /**
     * The date that orders entries and is compared with {@code sinceDate}: the publication date, else the update date.
     *
     * @return the date, or {@code null} when the entry has neither
     */
    public Instant date() {
        return published != null ? published : updated;
    }

    /**
     * The entry as process data: a map with the keys {@code id}, {@code title}, {@code link}, {@code published},
     * {@code updated} (ISO-8601 instants in UTC), {@code author}, {@code summary} and {@code categories} (a list of
     * strings). A key the entry has no value for is absent; {@code categories} is always present.
     *
     * @return a new mutable map of {@code String} and {@code List<String>} values
     */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        put(map, "id", id);
        put(map, "title", title);
        put(map, "link", link);
        put(map, "published", published == null ? null : published.toString());
        put(map, "updated", updated == null ? null : updated.toString());
        put(map, "author", author);
        put(map, "summary", summary);
        map.put("categories", new ArrayList<>(categories));
        return map;
    }

    private static void put(Map<String, Object> map, String key, String value) {
        if (value != null) {
            map.put(key, value);
        }
    }
}
