/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.internal;

import io.github.kthoms.operaton.connector.gitlab.GitlabException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/** Percent-encoding of the path segments and query parts of GitLab URLs. Not API. */
public final class Uris {

    private static final String SEGMENT_SAFE = "-._~!$'()*@";
    private static final String QUERY_SAFE = "-._~,!$'()*;:@/";

    private static final Pattern PROJECT_PATH = Pattern.compile("[A-Za-z0-9_.-]{1,255}(/[A-Za-z0-9_.-]{1,255}){0,20}");

    private Uris() {}

    /**
     * The path segment that addresses a project: its numeric id, or its full path ({@code group/project}) with the
     * slashes encoded, as GitLab requires.
     *
     * @param what names the value in the failure message
     * @throws GitlabException when the value is neither
     */
    public static String requireProject(String what, String value) {
        boolean numeric = value.chars().allMatch(c -> c >= '0' && c <= '9');
        boolean path = PROJECT_PATH.matcher(value).matches();
        if (!path) {
            throw new GitlabException(what + " must be a numeric project id or a project path such as "
                    + "'group/project' (letters, digits, '-', '_', '.' and '/')");
        }
        if (!numeric) {
            for (String part : value.split("/")) {
                if (part.equals(".") || part.equals("..")) {
                    throw new GitlabException(what + " must not contain '.' or '..' path segments");
                }
            }
        }
        return segment(value);
    }

    /** One path segment; {@code /} is encoded. */
    public static String segment(String value) {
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
