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
 * Downloads a calendar over HTTP GET: allowed hosts only, a deadline for the whole download, a size cap, and
 * redirects only to the same host. Thread-safe.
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
        URI uri = policy.require(url);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        Instant deadline = Instant.now().plus(requestTimeout);
        for (int redirects = 0; ; redirects++) {
            Duration remaining = Duration.between(Instant.now(), deadline);
            if (remaining.isNegative() || remaining.isZero()) {
                throw new IcalOperationException(
                        "The download of the calendar from %s took longer than %s (requestTimeout)"
                                .formatted(HostPolicy.clean(host), requestTimeout));
            }
            java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder(uri)
                    .GET()
                    .timeout(remaining)
                    .header("Accept", "text/calendar, text/plain;q=0.5, */*;q=0.1")
                    .header("User-Agent", "operaton-ical-connector")
                    .build();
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

    private URI redirect(URI current, String location, String host) {
        if (location == null || location.isBlank()) {
            throw new IcalOperationException("The server %s redirected the calendar download without a Location"
                    .formatted(HostPolicy.clean(host)));
        }
        URI target;
        try {
            target = current.resolve(new URI(location.trim()));
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw new IcalOperationException("The server %s redirected the calendar download to an invalid location"
                    .formatted(HostPolicy.clean(host)));
        }
        if (target.getHost() == null || !target.getHost().equalsIgnoreCase(host)) {
            throw new IcalOperationException(
                    "The server %s redirected the calendar download to another host, which is refused"
                            .formatted(HostPolicy.clean(host)));
        }
        if ("https".equalsIgnoreCase(current.getScheme()) && !"https".equalsIgnoreCase(target.getScheme())) {
            throw new IcalOperationException(
                    "The server %s redirected the calendar download from https to http, which is refused"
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
