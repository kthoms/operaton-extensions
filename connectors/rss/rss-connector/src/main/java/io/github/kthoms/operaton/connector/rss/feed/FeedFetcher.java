/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import io.github.kthoms.operaton.connector.rss.internal.BoundedHttp;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Downloads a feed over HTTP GET: allowed hosts and ports only (every redirect target is checked again), internal
 * addresses refused, a deadline for the whole exchange, a size cap, a conditional GET with {@code If-None-Match} and
 * {@code If-Modified-Since}. Thread-safe.
 */
final class FeedFetcher implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(FeedFetcher.class);

    /** The most redirects one download follows. */
    static final int MAX_REDIRECTS = 3;

    private static final String ACCEPT =
            "application/rss+xml, application/atom+xml, application/xml;q=0.9, text/xml;q=0.9, */*;q=0.1";

    /**
     * A finished download.
     *
     * @param notModified whether the server answered {@code 304}
     * @param host the host that answered, lower case, for messages
     * @param contentType the {@code Content-Type} of the answer, or {@code null}
     * @param etag the {@code ETag} of the answer, or {@code null}
     * @param lastModified the {@code Last-Modified} of the answer, or {@code null}
     * @param body the body ({@code 200}), empty for {@code 304}
     */
    record Download(
            boolean notModified, String host, String contentType, String etag, String lastModified, byte[] body) {}

    private final HostPolicy policy;
    private final BoundedHttp http;
    private final long maxBytes;
    private final Duration requestTimeout;
    private final int maxTokenLength;

    FeedFetcher(Settings settings) {
        this(settings, new HostPolicy(settings.allowedHosts(), settings.allowInsecureHttp()));
    }

    FeedFetcher(Settings settings, HostPolicy policy) {
        this.policy = policy;
        this.http = new BoundedHttp(settings.connectTimeout(), policy::resolveChecked);
        this.maxTokenLength = settings.maxTokenLength();
        this.maxBytes = settings.maxFeedBytes();
        this.requestTimeout = settings.requestTimeout();
    }

    static boolean sameOrigin(URI a, URI b) {
        return a.getScheme().equalsIgnoreCase(b.getScheme())
                && a.getHost().equalsIgnoreCase(b.getHost())
                && port(a) == port(b);
    }

    /** The port of the URI, the default of its scheme when it names none (so https://h/ and https://h:443/ match). */
    private static int port(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    /**
     * Downloads the feed at {@code url}, conditionally when a validator is given.
     *
     * @throws RssConnectorException for a URL or redirect target that is not allowed, a status other than 200 (or 304
     *     after a conditional request), a timeout or a body over the cap
     */
    Download fetch(String url, String etag, String lastModified) {
        URI uri = policy.require(url);
        URI origin = uri;
        Instant deadline = Instant.now().plus(requestTimeout);
        for (int redirects = 0; ; redirects++) {
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            Duration remaining = Duration.between(Instant.now(), deadline);
            if (remaining.isNegative() || remaining.isZero()) {
                throw new RssConnectorException("The download of the feed from %s took longer than %s (requestTimeout)"
                        .formatted(HostPolicy.clean(host), requestTimeout));
            }
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Accept", ACCEPT);
            headers.put("User-Agent", "operaton-rss-connector");
            // validators belong to the server that handed them out: never sent to a redirect target of another origin
            boolean sameOrigin = sameOrigin(origin, uri);
            if (etag != null && sameOrigin) {
                headers.put("If-None-Match", etag);
            }
            if (lastModified != null && sameOrigin) {
                headers.put("If-Modified-Since", lastModified);
            }
            // a 304 is only meaningful for a request that carried a validator: decided per hop, not per call
            boolean conditional = sameOrigin && (etag != null || lastModified != null);
            BoundedHttp.Response response =
                    http.exchange(uri, headers, HostPolicy.clean(host), maxBytes, remaining, requestTimeout);
            if (response.status() == 200 || response.status() == 304) {
                validator(host, "ETag", response.etag());
                validator(host, "Last-Modified", response.lastModified());
            }
            int status = response.status();
            if (status == 200) {
                return new Download(
                        false, host, response.contentType(), response.etag(), response.lastModified(), response.body());
            }
            if (status == 304) {
                if (!conditional) {
                    throw new RssConnectorException(
                            "The server %s answered 304 Not Modified to a request without etag or lastModified"
                                    .formatted(HostPolicy.clean(host)));
                }
                return new Download(true, host, null, response.etag(), response.lastModified(), new byte[0]);
            }
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                if (redirects >= MAX_REDIRECTS) {
                    throw new RssConnectorException("The feed from %s redirects more than %d times"
                            .formatted(HostPolicy.clean(host), MAX_REDIRECTS));
                }
                uri = redirect(uri, response.location(), host);
                LOG.debug("Following a redirect of the feed download from {} to {}", host, uri.getHost());
                continue;
            }
            throw new RssConnectorException("The server %s answered the feed download with the HTTP status %d"
                    .formatted(HostPolicy.clean(host), status));
        }
    }

    /**
     * Refuses an {@code ETag} or {@code Last-Modified} of the answer that could not be passed back as a validator of
     * the next call (too long for {@code maxTokenLength}, or not visible ASCII): failing now is better than every
     * later poll failing on its input.
     */
    private void validator(String host, String header, String value) {
        if (value == null) {
            return;
        }
        if (value.length() > maxTokenLength) {
            throw new RssConnectorException(
                    "The server %s sent the %s header with %d characters, more than the limit of %d (the shorter of %d and string-variable-limit)"
                            .formatted(
                                    HostPolicy.clean(host),
                                    header,
                                    value.length(),
                                    maxTokenLength,
                                    FetchRequest.MAX_TOKEN_LENGTH));
        }
        if (!FetchRequest.isHeaderSafe(value)) {
            throw new RssConnectorException(
                    "The server %s sent the %s header with characters outside visible ASCII, which cannot be sent back"
                            .formatted(HostPolicy.clean(host), header));
        }
    }

    /**
     * The target of a redirect, checked like the original URL: on the allow-list (host and port), never from https to
     * http, no user info.
     */
    URI redirect(URI current, String location, String host) {
        if (location == null || location.isBlank()) {
            throw new RssConnectorException(
                    "The server %s redirected the feed download without a Location".formatted(HostPolicy.clean(host)));
        }
        URI target;
        try {
            target = current.resolve(new URI(location.trim()));
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw new RssConnectorException(
                    "The server %s redirected the feed download to an invalid location"
                            .formatted(HostPolicy.clean(host)),
                    // the original message quotes the Location, which may carry a token
                    new RssConnectorException.LibraryFailure(e));
        }
        if ("https".equalsIgnoreCase(current.getScheme()) && !"https".equalsIgnoreCase(target.getScheme())) {
            throw new RssConnectorException(
                    "The server %s redirected the feed download from https to another scheme, which is refused"
                            .formatted(HostPolicy.clean(host)));
        }
        try {
            return policy.require(target.toString());
        } catch (RssConnectorException e) {
            throw new RssConnectorException(
                    "The server %s redirected the feed download to a target that is refused: %s"
                            .formatted(HostPolicy.clean(host), e.getMessage()),
                    e);
        }
    }

    @Override
    public void close() {
        http.close();
    }

    boolean isClosed() {
        return http.isClosed();
    }
}
