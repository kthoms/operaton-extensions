/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;

/**
 * The allow-list for every host the connector calls (SSRF guard). A pattern is an exact host name ({@code
 * localhost}) or {@code *.suffix}, which matches any host name under that suffix but not the suffix itself. Plain
 * {@code http} is accepted only when explicitly allowed. Immutable and thread-safe.
 */
public final class HostPolicy {

    private final List<String> patterns;
    private final boolean allowInsecureHttp;

    /**
     * Builds the policy.
     *
     * @param patterns exact hosts or {@code *.suffix} patterns; at least one
     * @param allowInsecureHttp whether {@code http} URLs are accepted (tests and local stand-ins only)
     */
    public HostPolicy(List<String> patterns, boolean allowInsecureHttp) {
        if (patterns == null || patterns.isEmpty()) {
            throw new DocusignException("docusign: allowed-hosts must list at least one host pattern");
        }
        for (String pattern : patterns) {
            if (pattern == null || pattern.isBlank()) {
                throw new DocusignException("docusign: allowed-hosts must not contain an empty entry");
            }
            String p = pattern.trim();
            boolean wildcard = p.startsWith("*.");
            String rest = wildcard ? p.substring(2) : p;
            if (rest.isEmpty()
                    || rest.contains("*")
                    || rest.contains("/")
                    || rest.contains(":")
                    || rest.contains(" ")) {
                throw new DocusignException("docusign: allowed-hosts entry '" + pattern
                        + "' is neither a host name nor '*.suffix' (no scheme, port or path)");
            }
        }
        this.patterns =
                patterns.stream().map(p -> p.trim().toLowerCase(Locale.ROOT)).toList();
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /**
     * Parses {@code url} and checks it: https (http only when allowed), no user info, a host on the list.
     *
     * @param url the absolute URL
     * @param what what the URL is, for the message ("base_uri of the account")
     * @return the parsed URI
     * @throws DocusignException when the URL is not acceptable
     */
    public URI require(String url, String what) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new DocusignException("docusign: " + what + " is not a valid URL", e);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("https") || (allowInsecureHttp && scheme.equals("http")))) {
            throw new DocusignException("docusign: " + what + " must use https");
        }
        if (uri.getRawUserInfo() != null) {
            throw new DocusignException("docusign: " + what + " must not carry user info");
        }
        String host = uri.getHost();
        if (host == null || !isAllowed(host)) {
            throw new DocusignException("docusign: the host of " + what + " ('" + sanitise(host)
                    + "') is not in allowed-hosts " + patterns);
        }
        return uri;
    }

    /** Whether {@code host} matches a pattern. */
    public boolean isAllowed(String host) {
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

    static String sanitise(String value) {
        if (value == null) {
            return "none";
        }
        String clean = value.replaceAll("\\p{Cntrl}", "_");
        return clean.length() > 100 ? clean.substring(0, 100) : clean;
    }
}
