/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.internal;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Checks a redirect URL (a Checkout {@code success_url}, a {@code return_url}) against the URL prefixes an account
 * allows. Not API.
 *
 * <p>A URL is allowed when it is {@code https}, carries no user info, has a plain ASCII host name (letters, digits,
 * dots and hyphens; no percent-encoding, no IDN, no IP-literal brackets), and its scheme, host, port and path start
 * with one allowed prefix: the host equal (ignoring case), the port equal (443 when none is given), and the path equal
 * to the prefix's path or below it at a {@code /} boundary ({@code /ok} allows {@code /ok} and {@code /ok/done}, not
 * {@code /okay}). The query and fragment are not compared, so Stripe's {@code {CHECKOUT_SESSION_ID}} template can sit
 * in the query. A URL whose path holds a dot segment, a {@code ;} (matrix parameter) or an encoded dot, slash or backslash is refused, as a browser
 * resolves those to another path. Nothing is matched by substring or pattern.
 */
public final class RedirectUrls {

    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?");
    private static final int HTTPS_PORT = 443;

    private RedirectUrls() {}

    /** The comparable parts of a URL. */
    private record Target(String host, int port, String path) {}

    /**
     * Whether an allowed prefix is well formed: an https URL with a host and without user info, query or fragment.
     */
    public static boolean isValidPrefix(String prefix) {
        return prefix != null && prefix.indexOf('?') < 0 && prefix.indexOf('#') < 0 && parse(prefix) != null;
    }

    /** Whether {@code url} lies under one of {@code prefixes}; never for an empty list. */
    public static boolean isAllowed(String url, List<String> prefixes) {
        Target target = url == null ? null : parse(url);
        if (target == null) {
            return false;
        }
        for (String prefix : prefixes) {
            Target allowed = parse(prefix);
            if (allowed != null
                    && allowed.host().equals(target.host())
                    && allowed.port() == target.port()
                    && underPath(target.path(), allowed.path())) {
                return true;
            }
        }
        return false;
    }

    private static boolean underPath(String path, String prefix) {
        if (prefix.endsWith("/")) {
            return path.startsWith(prefix);
        }
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    private static Target parse(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // a browser reads a backslash as a slash; whitespace and controls are never part of a valid URL
            if (c <= 0x20 || c >= 0x7F || c == '\\') {
                return null;
            }
        }
        int end = text.length();
        for (char c : new char[] {'?', '#'}) {
            int at = text.indexOf(c);
            if (at >= 0 && at < end) {
                end = at;
            }
        }
        URI uri;
        try {
            uri = new URI(text.substring(0, end));
        } catch (URISyntaxException e) {
            return null;
        }
        String authority = uri.getRawAuthority();
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || authority == null
                || authority.indexOf('@') >= 0
                || authority.indexOf('%') >= 0
                || uri.getRawUserInfo() != null
                || host == null
                || !HOST.matcher(host).matches()) {
            return null;
        }
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c") || lower.contains("%3b")) {
            return null;
        }
        for (String segment : path.split("/", -1)) {
            // ';' starts a matrix parameter a servlet container strips ("..;" is "..", "/ok;x/../" climbs out)
            if (segment.equals(".") || segment.equals("..") || segment.indexOf(';') >= 0) {
                return null;
            }
        }
        return new Target(host.toLowerCase(Locale.ROOT), uri.getPort() < 0 ? HTTPS_PORT : uri.getPort(), path);
    }
}
