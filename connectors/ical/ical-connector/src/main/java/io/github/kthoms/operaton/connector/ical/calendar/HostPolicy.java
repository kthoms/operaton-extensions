/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;

/**
 * The allow-list for every host a download may call (SSRF guard). A pattern is an exact host name or {@code *.suffix},
 * which matches any host name under that suffix but not the suffix itself. Plain {@code http} is accepted only when
 * explicitly allowed. Adapted from the host policy of the DocuSign connector of this repository. Immutable and
 * thread-safe.
 */
final class HostPolicy {

    private final List<String> patterns;
    private final boolean allowInsecureHttp;

    /** @param patterns the validated, lower-case patterns of {@link Settings#allowedHosts()} */
    HostPolicy(List<String> patterns, boolean allowInsecureHttp) {
        this.patterns = List.copyOf(patterns);
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /**
     * Parses {@code url} and checks it: https (http only when allowed, {@code webcal} is read as https), no user
     * info, a host on the list.
     *
     * @return the URI with the scheme {@code https} or {@code http}
     * @throws IcalOperationException when the URL is not acceptable; the message never contains the URL, because a
     *     calendar URL can carry a secret token
     */
    URI require(String url) {
        if (patterns.isEmpty()) {
            throw new IcalOperationException(
                    "Downloads are switched off: configure allowedHosts (allowed-hosts) with the hosts the connector may call");
        }
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (URISyntaxException e) {
            throw new IcalOperationException("The URL is not valid", new IcalOperationException.LibraryFailure(e));
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (scheme.equals("webcal")) {
            try {
                uri = new URI("https", uri.getRawAuthority(), uri.getRawPath(), uri.getRawQuery(), null);
            } catch (URISyntaxException e) {
                throw new IcalOperationException("The URL is not valid", new IcalOperationException.LibraryFailure(e));
            }
            scheme = "https";
        }
        if (!(scheme.equals("https") || (allowInsecureHttp && scheme.equals("http")))) {
            throw new IcalOperationException(
                    "The URL must use https%s (or webcal)".formatted(allowInsecureHttp ? " or http" : ""));
        }
        if (uri.getRawUserInfo() != null) {
            throw new IcalOperationException("The URL must not carry user info (user:password@)");
        }
        String host = uri.getHost();
        if (host == null || !isAllowed(host)) {
            throw new IcalOperationException(
                    "The host '%s' is not in allowedHosts".formatted(host == null ? "none" : clean(host)));
        }
        return uri;
    }

    /** Whether {@code host} matches a pattern. */
    boolean isAllowed(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        for (String pattern : patterns) {
            if (pattern.startsWith("*.")) {
                String suffix = pattern.substring(1);
                if (h.length() > suffix.length() && h.endsWith(suffix)) {
                    return true;
                }
            } else if (h.equals(pattern)) {
                return true;
            }
        }
        return false;
    }

    /** A host for a message: cut and without control characters. */
    static String clean(String host) {
        String text = host.replaceAll("\\p{Cntrl}", "?");
        return text.length() <= 100 ? text : text.substring(0, 97) + "...";
    }
}
