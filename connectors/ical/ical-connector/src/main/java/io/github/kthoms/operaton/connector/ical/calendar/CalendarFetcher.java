/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import io.github.kthoms.operaton.connector.ical.internal.BoundedHttp;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Downloads a calendar over HTTP GET, or queries a CalDAV collection with REPORT: allowed hosts and ports only, a
 * deadline for the whole exchange, a size cap, redirects of a download only to the same host and port. Credentials
 * of a configured {@link CalendarSource} go only to that source's own host. Thread-safe.
 */
final class CalendarFetcher {

    private static final Logger LOG = LoggerFactory.getLogger(CalendarFetcher.class);
    private static final int MAX_REDIRECTS = 3;
    private static final String BEGIN = "BEGIN:VCALENDAR";

    private final HostPolicy policy;
    private final BoundedHttp http;
    private final long maxBytes;
    private final Duration requestTimeout;

    CalendarFetcher(Settings settings) {
        this.policy = new HostPolicy(settings.allowedHosts(), settings.allowInsecureHttp());
        this.http = new BoundedHttp(settings.connectTimeout());
        this.maxBytes = settings.maxDocumentBytes();
        this.requestTimeout = settings.requestTimeout();
    }

    /**
     * Downloads the calendar at {@code url}.
     *
     * @return the body, which starts with {@code BEGIN:VCALENDAR}
     * @throws IcalOperationException for a URL that is not allowed, a status other than 200, a redirect to another
     *     host, a timeout, a body over the cap or a body that is not a calendar
     */
    byte[] fetch(String url) {
        return download(policy.require(url), null);
    }

    /**
     * Downloads the calendar of a configured source, sending its credentials.
     *
     * @throws IcalOperationException as {@link #fetch(String)}
     */
    byte[] fetch(CalendarSource source) {
        return download(policy.require(source.url()), source.authorization());
    }

    private byte[] download(URI start, String authorization) {
        URI uri = start;
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        Instant deadline = Instant.now().plus(requestTimeout);
        for (int redirects = 0; ; redirects++) {
            policy.requireRoutable(uri);
            Duration remaining = Duration.between(Instant.now(), deadline);
            if (remaining.isNegative() || remaining.isZero()) {
                throw new IcalOperationException(
                        "The download of the calendar from %s took longer than %s (requestTimeout)"
                                .formatted(HostPolicy.clean(host), requestTimeout));
            }
            java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest.newBuilder(uri)
                    .GET()
                    .timeout(remaining)
                    .header("Accept", "text/calendar, text/plain;q=0.5, */*;q=0.1")
                    .header("User-Agent", "operaton-ical-connector");
            if (authorization != null) {
                builder.header("Authorization", authorization);
            }
            java.net.http.HttpRequest request = builder.build();
            BoundedHttp.Response response =
                    http.exchange(request, HostPolicy.clean(host), maxBytes, remaining, requestTimeout);
            int status = response.status();
            if (status == 200) {
                return requireCalendar(response.body(), host);
            }
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                if (redirects >= MAX_REDIRECTS) {
                    throw new IcalOperationException("The calendar from %s redirects more than %d times"
                            .formatted(HostPolicy.clean(host), MAX_REDIRECTS));
                }
                uri = redirect(uri, response.location(), host);
                LOG.debug("Following a redirect of the calendar download on {}", host);
                continue;
            }
            throw new IcalOperationException("The server %s answered the calendar download with the HTTP status %d"
                    .formatted(HostPolicy.clean(host), status));
        }
    }

    /**
     * Sends a calendar-query REPORT (RFC 4791, section 7.8) for the events that overlap {@code [from, to)} to the
     * CalDAV collection of a configured source and returns the multistatus body. Redirects are refused: a REPORT
     * is not repeated on another URL.
     *
     * @throws IcalOperationException for a host that is not allowed, a status other than 207, a redirect, a timeout
     *     or a body over the cap
     */
    byte[] report(CalendarSource source, Instant from, Instant to) {
        URI uri = policy.require(source.url());
        policy.requireRoutable(uri);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest.newBuilder(uri)
                .method("REPORT", java.net.http.HttpRequest.BodyPublishers.ofString(CalDav.query(from, to)))
                .timeout(requestTimeout)
                .header("Depth", "1")
                .header("Content-Type", "application/xml; charset=utf-8")
                .header("Accept", "application/xml, text/xml;q=0.9")
                .header("User-Agent", "operaton-ical-connector");
        String authorization = source.authorization();
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        BoundedHttp.Response response =
                http.exchange(builder.build(), HostPolicy.clean(host), maxBytes, requestTimeout, requestTimeout);
        int status = response.status();
        if (status == 207) {
            return response.body();
        }
        if (status >= 300 && status < 400) {
            throw new IcalOperationException(
                    "The CalDAV server %s answered the REPORT with a redirect (HTTP status %d), which is refused: configure the final URL of the collection"
                            .formatted(HostPolicy.clean(host), status));
        }
        throw new IcalOperationException(
                "The CalDAV server %s answered the REPORT with the HTTP status %d (207 expected)"
                        .formatted(HostPolicy.clean(host), status));
    }

    URI redirect(URI current, String location, String host) {
        if (location == null || location.isBlank()) {
            throw new IcalOperationException("The server %s redirected the calendar download without a Location"
                    .formatted(HostPolicy.clean(host)));
        }
        URI target;
        try {
            target = current.resolve(new URI(location.trim()));
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw new IcalOperationException(
                    "The server %s redirected the calendar download to an invalid location"
                            .formatted(HostPolicy.clean(host)),
                    // the original message quotes the Location, which may carry a token
                    new IcalOperationException.LibraryFailure(e));
        }
        if ("https".equalsIgnoreCase(current.getScheme()) && !"https".equalsIgnoreCase(target.getScheme())) {
            throw new IcalOperationException(
                    "The server %s redirected the calendar download from https to http, which is refused"
                            .formatted(HostPolicy.clean(host)));
        }
        if (target.getHost() == null
                || !target.getHost().equalsIgnoreCase(host)
                || target.getScheme() == null
                || HostPolicy.effectivePort(target) != HostPolicy.effectivePort(current)) {
            throw new IcalOperationException(
                    "The server %s redirected the calendar download to another host or port, which is refused"
                            .formatted(HostPolicy.clean(host)));
        }
        return policy.require(target.toString());
    }

    private static byte[] requireCalendar(byte[] body, String host) {
        int offset =
                body.length >= 3 && (body[0] & 0xFF) == 0xEF && (body[1] & 0xFF) == 0xBB && (body[2] & 0xFF) == 0xBF
                        ? 3
                        : 0;
        while (offset < body.length && Character.isWhitespace(body[offset])) {
            offset++;
        }
        String head =
                new String(body, offset, Math.min(BEGIN.length(), body.length - offset), StandardCharsets.US_ASCII);
        if (!head.equalsIgnoreCase(BEGIN)) {
            throw new IcalOperationException(
                    "The answer of %s is not an iCalendar document (it does not start with BEGIN:VCALENDAR)"
                            .formatted(HostPolicy.clean(host)));
        }
        return body;
    }
}
