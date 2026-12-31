/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import io.github.kthoms.operaton.connector.rss.internal.LongText;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * The validated limits and download settings of one {@link FeedService}. Immutable.
 *
 * @param maxFeedBytes the largest feed body that is read, in bytes; a larger one fails the call
 * @param maxEntries the largest number of entries a feed may have; a feed with more fails the call
 * @param connectTimeout the longest wait for a connection to a feed server
 * @param requestTimeout the longest a download takes, from the request to the last byte of the body, redirects
 *     included
 * @param allowedHosts exact host names or {@code *.suffix} patterns, each with an optional {@code :port}, a download
 *     may call; without a port only the default port of the scheme (443 for https, 80 for http) is allowed; empty
 *     switches downloads off
 * @param allowInsecureHttp whether {@code http} URLs are accepted next to {@code https}
 * @param stringVariableLimit the longest text stored as a string variable: the delegate stores a longer one as a
 *     JSON object value, the connector refuses it (see {@link #maxTokenLength()})
 */
public record Settings(
        long maxFeedBytes,
        int maxEntries,
        Duration connectTimeout,
        Duration requestTimeout,
        List<String> allowedHosts,
        boolean allowInsecureHttp,
        int stringVariableLimit) {

    /** Default {@link #maxFeedBytes()}: 5 MiB. */
    public static final long DEFAULT_MAX_FEED_BYTES = 5L * 1024 * 1024;
    /** Largest {@link #maxFeedBytes()}: 64 MiB. */
    public static final long MAX_FEED_BYTES = 64L * 1024 * 1024;
    /** Default {@link #maxEntries()}. */
    public static final int DEFAULT_MAX_ENTRIES = 1_000;
    /** Largest {@link #maxEntries()}. */
    public static final int MAX_ENTRIES = 10_000;
    /** Default {@link #connectTimeout()}. */
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    /** Default {@link #requestTimeout()}. */
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(30);
    /** Longest timeout. */
    public static final Duration MAX_TIMEOUT = Duration.ofMinutes(10);

    /**
     * Validates every value.
     *
     * @throws RssConnectorException naming the setting and the allowed range
     */
    public Settings {
        if (maxFeedBytes < 1 || maxFeedBytes > MAX_FEED_BYTES) {
            throw new RssConnectorException(
                    "maxFeedBytes must be between 1 and %d, was %d".formatted(MAX_FEED_BYTES, maxFeedBytes));
        }
        if (maxEntries < 1 || maxEntries > MAX_ENTRIES) {
            throw new RssConnectorException(
                    "maxEntries must be between 1 and %d, was %d".formatted(MAX_ENTRIES, maxEntries));
        }
        timeout("connectTimeout", connectTimeout);
        timeout("requestTimeout", requestTimeout);
        if (allowedHosts == null) {
            throw new RssConnectorException("allowedHosts must not be null");
        }
        allowedHosts = List.copyOf(allowedHosts.stream()
                .map(pattern -> pattern == null ? "" : pattern.trim().toLowerCase(Locale.ROOT))
                .toList());
        for (String pattern : allowedHosts) {
            HostPolicy.parsePattern(pattern);
        }
        LongText.checkLimit(stringVariableLimit);
    }

    /**
     * The default settings: no downloads, the documented limits.
     *
     * @return the defaults
     */
    public static Settings defaults() {
        return new Settings(
                DEFAULT_MAX_FEED_BYTES,
                DEFAULT_MAX_ENTRIES,
                DEFAULT_CONNECT_TIMEOUT,
                DEFAULT_REQUEST_TIMEOUT,
                List.of(),
                false,
                LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    private static void timeout(String name, Duration value) {
        if (value == null || value.isNegative() || value.isZero() || value.compareTo(MAX_TIMEOUT) > 0) {
            throw new RssConnectorException(
                    "%s must be a duration between 1 millisecond and %s, was %s".formatted(name, MAX_TIMEOUT, value));
        }
    }

    /**
     * The longest entry id, {@code ETag} and {@code Last-Modified} the connector accepts from a feed or a server: the
     * shorter of {@link FetchRequest#MAX_TOKEN_LENGTH} and {@link #stringVariableLimit()}. A longer one fails the call,
     * because it could neither be stored as a string variable nor be passed back as the marker of the next call.
     *
     * @return the length in characters
     */
    public int maxTokenLength() {
        return Math.min(FetchRequest.MAX_TOKEN_LENGTH, stringVariableLimit);
    }
}
