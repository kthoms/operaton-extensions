/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import java.time.Instant;

/**
 * One feed read: the URL, at most one marker and the validators of a conditional GET. Immutable.
 *
 * @param url the address of the feed, on the allowed hosts; required
 * @param sinceId the id of the newest entry seen before: only entries above it in the feed are new; {@code null} for
 *     none
 * @param sinceDate the newest entry date seen before: only entries dated after it are new; {@code null} for none
 * @param etag the {@code ETag} of the previous answer, sent as {@code If-None-Match}; {@code null} for none
 * @param lastModified the {@code Last-Modified} of the previous answer, sent as {@code If-Modified-Since};
 *     {@code null} for none
 * @param maxResults the most entries returned, the oldest new ones first; {@code null} for all new entries
 */
public record FetchRequest(
        String url, String sinceId, Instant sinceDate, String etag, String lastModified, Integer maxResults) {

    /** The longest {@code sinceId}, {@code etag} and {@code lastModified} accepted, in characters. */
    public static final int MAX_TOKEN_LENGTH = 2048;

    /**
     * Validates the combination.
     *
     * @throws RssConnectorException for a missing URL, both markers, a non-positive {@code maxResults}, a marker or
     *     validator with control characters, or a validator with characters outside visible ASCII
     */
    public FetchRequest {
        if (url == null || url.isBlank()) {
            throw new RssConnectorException("Parameter 'url' is required");
        }
        if (sinceId != null && sinceDate != null) {
            throw new RssConnectorException(
                    "Parameters 'sinceId' and 'sinceDate' exclude each other: give at most one marker");
        }
        token("sinceId", sinceId);
        token("etag", etag);
        validator("etag", etag);
        token("lastModified", lastModified);
        validator("lastModified", lastModified);
        if (maxResults != null && maxResults < 1) {
            throw new RssConnectorException("Parameter 'maxResults' must be at least 1, was %d".formatted(maxResults));
        }
    }

    /**
     * A request for the whole feed, without marker and validators.
     *
     * @param url the address of the feed
     * @return the request
     */
    public static FetchRequest of(String url) {
        return new FetchRequest(url, null, null, null, null, null);
    }

    /**
     * Whether {@code value} may be sent as an HTTP header value: visible ASCII and spaces only (0x20 to 0x7E). An
     * {@code ETag} or {@code Last-Modified} of a well-behaved server always is.
     *
     * @param value the value
     * @return {@code true} if it is
     */
    public static boolean isHeaderSafe(String value) {
        return value.chars().allMatch(c -> c >= 0x20 && c <= 0x7e);
    }

    private static void validator(String name, String value) {
        if (value != null && !isHeaderSafe(value)) {
            throw new RssConnectorException(
                    "Parameter '%s' must contain only visible ASCII characters and spaces (it is sent as an HTTP header)"
                            .formatted(name));
        }
    }

    private static void token(String name, String value) {
        if (value == null) {
            return;
        }
        if (value.isBlank()) {
            throw new RssConnectorException("Parameter '%s' must not be blank".formatted(name));
        }
        if (value.length() > MAX_TOKEN_LENGTH) {
            throw new RssConnectorException("Parameter '%s' is longer than %d characters, was %d"
                    .formatted(name, MAX_TOKEN_LENGTH, value.length()));
        }
        if (value.chars().anyMatch(Character::isISOControl)) {
            // a line break in a header value would add a header to the request
            throw new RssConnectorException("Parameter '%s' must not contain control characters".formatted(name));
        }
    }
}
