/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The rules for the addresses the payment provider sends the customer back to: the entries of {@code allowed-return-urls} and
 * how a redirect matches one. Not API.
 *
 * <p>An entry names a scheme, host, port and path prefix. A redirect matches when scheme and host are equal (case
 * insensitive), the ports are equal (the scheme's default port when none is given) and its path is the entry's path
 * or lies below it: {@code https://shop.example.com/checkout} matches {@code /checkout} and {@code /checkout/done}, not
 * {@code /checkout-other}; the host is compared whole, so {@code app.example.com.evil.test} never matches. The query
 * of a redirect is free (a provider appends its own).
 */
public final class Redirects {

    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    private Redirects() {}

    /**
     * Why {@code entry} is not a usable entry of {@code allowed-return-urls}, or {@code null} when it is. The message
     * never quotes the entry (its authority could hold a credential).
     */
    public static String entryProblem(String entry) {
        if (entry == null || entry.isBlank()) {
            return "is blank";
        }
        if (entry.length() > 1024) {
            return "is longer than 1024 characters";
        }
        URI uri;
        try {
            uri = new URI(entry.strip());
        } catch (URISyntaxException e) {
            return "is not a valid URL";
        }
        String scheme = uri.getScheme();
        if (scheme == null || uri.getHost() == null) {
            return "must be an absolute https URL with a host";
        }
        if (!scheme.equalsIgnoreCase("https") && !(scheme.equalsIgnoreCase("http") && loopbackName(uri.getHost()))) {
            return "must use https (http only for a loopback host)";
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            return "must not contain credentials, a query or a fragment";
        }
        if (hasDotSegment(uri.getRawPath())) {
            return "must not contain '.' or '..' path segments";
        }
        return null;
    }

    /** Whether {@code redirect} lies within the allowed {@code entry} (see the class comment). */
    public static boolean matches(URI entry, URI redirect) {
        if (!entry.getScheme().equalsIgnoreCase(redirect.getScheme())
                || !entry.getHost().equalsIgnoreCase(redirect.getHost())
                || port(entry) != port(redirect)) {
            return false;
        }
        String prefix = path(entry);
        String path = path(redirect);
        if (path.equals(prefix)) {
            return true;
        }
        return prefix.endsWith("/") ? path.startsWith(prefix) : path.startsWith(prefix + "/");
    }

    /**
     * Whether {@code host} is a loopback host as the end user's browser sees it: {@code localhost} or a loopback IP
     * literal. A name is never resolved here.
     */
    public static boolean loopbackName(String host) {
        if (host.equalsIgnoreCase("localhost")) {
            return true;
        }
        return loopbackLiteral(host);
    }

    /** Whether {@code host} is a loopback IPv4 or IPv6 literal (IPv6 with or without brackets); never resolved. */
    public static boolean loopbackLiteral(String host) {
        String literal = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        if (!IPV4.matcher(literal).matches() && !literal.contains(":")) {
            return false;
        }
        try {
            // an IP literal is parsed, not looked up
            return InetAddress.getByName(literal).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /** Whether a raw path has a {@code .} or {@code ..} segment, also percent encoded ({@code %2e}). */
    public static boolean hasDotSegment(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return false;
        }
        for (String segment : rawPath.split("/", -1)) {
            String decoded = segment.toLowerCase(Locale.ROOT).replace("%2e", ".");
            if (decoded.equals(".") || decoded.equals("..")) {
                return true;
            }
        }
        return false;
    }

    private static int port(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return uri.getScheme().equalsIgnoreCase("https") ? 443 : 80;
    }

    private static String path(URI uri) {
        String raw = uri.getRawPath();
        return raw == null || raw.isEmpty() ? "/" : raw;
    }
}
