/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;

/** Builds request URLs: path segments are percent-encoded, identifiers validated. Not API. */
final class Urls {

    /** Drive file and folder ids and spreadsheet ids: letters, digits, '-' and '_'. */
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,200}");

    private Urls() {}

    /**
     * Checks an identifier before it goes into a URL path or a Drive query.
     *
     * @throws GoogleWorkspaceException when it is not a plausible Google id
     */
    static String id(String operation, String name, String value) {
        if (!ID.matcher(value).matches()) {
            throw new GoogleWorkspaceException(operation + ": parameter '" + name
                    + "' is not a valid Google id (letters, digits, '-' and '_' only)");
        }
        return value;
    }

    /** Percent-encodes a path segment but keeps the characters Sheets A1 notation uses ({@code Sheet1!A1:C3}). */
    static String segment(String operation, String name, String text) {
        if (text.isEmpty() || text.equals(".") || text.equals("..")) {
            // '.' is kept by the encoding below and would be normalised away (RFC 3986 section 5.2.4)
            throw new GoogleWorkspaceException(
                    operation + ": parameter '" + name + "' must not be empty, '.' or '..': it becomes a path segment");
        }
        StringBuilder out = new StringBuilder();
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            if ((c >= 'A' && c <= 'Z')
                    || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9')
                    || "-._~!$'()*,;:@=".indexOf(c) >= 0) {
                out.append((char) c);
            } else {
                out.append('%').append(String.format("%02X", c));
            }
        }
        return out.toString();
    }

    /** {@code base + path}, with the query parameters (null values are left out) appended in map order. */
    static URI build(String base, String path, Map<String, String> query) {
        StringBuilder url = new StringBuilder(base).append(path);
        char separator = '?';
        for (Map.Entry<String, String> parameter : query.entrySet()) {
            if (parameter.getValue() == null) {
                continue;
            }
            url.append(separator)
                    .append(URLEncoder.encode(parameter.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(parameter.getValue(), StandardCharsets.UTF_8));
            separator = '&';
        }
        return URI.create(url.toString());
    }
}
