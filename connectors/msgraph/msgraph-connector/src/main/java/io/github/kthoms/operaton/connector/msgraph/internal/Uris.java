/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.internal;

import io.github.kthoms.operaton.connector.msgraph.GraphException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Percent-encoding of the path segments and query parts of Graph URLs. Not API. */
public final class Uris {

    private static final String SEGMENT_SAFE = "-._~,!$'()*=@";
    private static final String QUERY_SAFE = "-._~,!$'()*;:@/";

    private Uris() {}

    /**
     * One path segment; {@code /} and {@code :} are encoded, because Graph's path syntax uses them. A value of
     * {@code .} or {@code ..} is refused, because the encoding keeps the dot and proxies and servers would normalise
     * the segment away (RFC 3986 section 5.2.4), addressing a parent resource.
     *
     * @param parameter the name of the parameter the value comes from, for the error message
     * @throws GraphException when the value is empty, {@code .} or {@code ..}
     */
    public static String segment(String parameter, String value) {
        if (value.isEmpty() || value.equals(".") || value.equals("..")) {
            throw new GraphException(
                    "The parameter '" + parameter + "' must not be empty, '.' or '..': it becomes a path segment");
        }
        return encode(value, SEGMENT_SAFE);
    }

    public static String query(String value) {
        return encode(value, QUERY_SAFE);
    }

    /** Whether {@code uri} is https, or http to a loopback host (local stubs and tests). */
    public static boolean isSecure(URI uri) {
        String scheme = uri.getScheme();
        if ("https".equalsIgnoreCase(scheme)) {
            return true;
        }
        if (!"http".equalsIgnoreCase(scheme) || uri.getHost() == null) {
            return false;
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        return host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]") || host.equals("::1");
    }

    private static String encode(String value, String safe) {
        StringBuilder out = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xff);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || safe.indexOf(c) >= 0) {
                out.append(c);
            } else {
                out.append('%').append(String.format("%02X", b & 0xff));
            }
        }
        return out.toString();
    }
}
