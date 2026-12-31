/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.internal;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Percent-encoding of process values for URL paths and query strings, so a value never changes the URL's structure. */
public final class Uris {

    private Uris() {}

    /** One path segment: every character outside the unreserved set is encoded, '/' included. */
    public static String segment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** A query name or value, or a value of an {@code application/x-www-form-urlencoded} body. */
    public static String query(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
