/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads feeds: downloads one (conditionally when validators are given), parses it and picks the entries newer than a
 * marker. The engine-independent API that the {@code rss-fetch} connector and the {@code rss} delegate use; usable
 * from plain Java too. Thread-safe and immutable: one instance serves every job executor thread.
 */
public final class FeedService implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(FeedService.class);

    private final Settings settings;
    private final FeedFetcher fetcher;
    private final FeedParser parser;

    /**
     * A service with the given settings.
     *
     * @param settings the validated settings
     */
    public FeedService(Settings settings) {
        this(settings, new FeedFetcher(Objects.requireNonNull(settings, "settings")));
    }

    FeedService(Settings settings, FeedFetcher fetcher) {
        this.settings = settings;
        this.fetcher = fetcher;
        this.parser = new FeedParser(settings.maxEntries());
    }

    /**
     * A service with the default settings, which allow no download.
     *
     * @return the service
     */
    public static FeedService withDefaults() {
        return new FeedService(Settings.defaults());
    }

    /**
     * The settings of this service.
     *
     * @return the settings
     */
    public Settings settings() {
        return settings;
    }

    /**
     * Reads the feed of {@code request} and returns its new entries.
     *
     * @param request what to read
     * @return the result
     * @throws RssConnectorException for a refused URL, a failed download, a feed that cannot be read or is over a
     *     limit, a {@code maxResults} over {@code maxEntries}, or a feed that the marker cannot be used with
     */
    public FetchResult fetch(FetchRequest request) {
        Objects.requireNonNull(request, "request");
        if (fetcher.isClosed()) {
            throw new IllegalStateException("The feed service is closed: its plugin or owner closed it");
        }
        if (request.maxResults() != null && request.maxResults() > settings.maxEntries()) {
            throw new RssConnectorException("Parameter 'maxResults' must be at most %d (maxEntries), was %d"
                    .formatted(settings.maxEntries(), request.maxResults()));
        }
        FeedFetcher.Download download = fetcher.fetch(request.url(), request.etag(), request.lastModified());
        if (download.notModified()) {
            LOG.debug("The feed from {} is not modified", download.host());
            return new FetchResult(
                    true,
                    List.of(),
                    false,
                    null,
                    request.sinceId(),
                    request.sinceDate(),
                    download.etag() != null ? download.etag() : request.etag(),
                    download.lastModified() != null ? download.lastModified() : request.lastModified(),
                    null,
                    null,
                    null);
        }
        FeedParser.Feed feed = parser.parse(download.body(), download.contentType(), download.host());
        EntrySelector.Selection selection = EntrySelector.select(feed.entries(), request, download.host());
        if (Boolean.FALSE.equals(selection.markerFound())) {
            LOG.warn(
                    "The entry of 'sinceId' is no longer in the feed from {}: all {} entries are returned as new",
                    download.host(),
                    feed.entries().size());
        }
        List<FeedEntry> entries = selection.entries();
        requireMarkerIds(entries, download.host());
        String nextSinceId = entries.isEmpty()
                ? request.sinceId()
                : entries.get(entries.size() - 1).id();
        Instant nextSinceDate = entries.stream()
                .map(FeedEntry::date)
                .filter(Objects::nonNull)
                .max(Instant::compareTo)
                .orElse(request.sinceDate());
        return new FetchResult(
                false,
                entries,
                selection.hasMore(),
                selection.markerFound(),
                nextSinceId,
                nextSinceDate,
                // a page that left entries out must not hand out validators: sent back, they would turn the next call
                // into a 304 from an unchanged feed and the left-out entries would never be read
                selection.hasMore() ? null : download.etag(),
                selection.hasMore() ? null : download.lastModified(),
                feed.title(),
                feed.link(),
                feed.type());
    }

    /**
     * Releases the HTTP client of this service (its executor threads); a download still running is aborted and a
     * later {@link #fetch} fails with an {@link IllegalStateException}. Idempotent.
     */
    @Override
    public void close() {
        fetcher.close();
    }

    /**
     * Whether {@link #close()} was called.
     *
     * @return {@code true} once closed
     */
    public boolean isClosed() {
        return fetcher.isClosed();
    }

    /**
     * Refuses a returned entry whose id is longer than {@link Settings#maxTokenLength()}: it would become {@code
     * nextSinceId}, which could neither be stored as a string variable nor be passed back as {@code sinceId}, so every
     * later poll would fail. The message names the entry's position in the feed, not the id.
     */
    private void requireMarkerIds(List<FeedEntry> entries, String host) {
        int max = settings.maxTokenLength();
        for (FeedEntry entry : entries) {
            if (entry.id() != null && entry.id().length() > max) {
                throw new RssConnectorException(
                        "Entry %d of the feed from %s has an id (guid, id or link) of %d characters, more than the limit of %d (the shorter of %d and string-variable-limit)"
                                .formatted(
                                        entry.position(),
                                        HostPolicy.clean(host),
                                        entry.id().length(),
                                        max,
                                        FetchRequest.MAX_TOKEN_LENGTH));
            }
        }
    }
}
