/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.internal;

import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Percent-encoding of process values for URL paths and query strings, so a value never changes the URL's structure. */
public final class Uris {

    private Uris() {}

    /**
     * One path segment: every character outside the unreserved set is encoded, '/' included. The segments
     * {@code .} and {@code ..} stay as they are under percent-encoding and a server or proxy resolves them as
     * dot segments, which would move the request to another resource; they are refused.
     *
     * @throws KeycloakAdminException for {@code .} and {@code ..}
     */
    public static String segment(String value) {
        if (isDotSegment(value)) {
            throw new KeycloakAdminException(
                    "a value that goes into a URL path is '.' or '..', which would change the request's target");
        }
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** Whether {@code value} is {@code .} or {@code ..}. */
    public static boolean isDotSegment(String value) {
        return ".".equals(value) || "..".equals(value);
    }

    /** A query name or value, or a value of an {@code application/x-www-form-urlencoded} body. */
    public static String query(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
