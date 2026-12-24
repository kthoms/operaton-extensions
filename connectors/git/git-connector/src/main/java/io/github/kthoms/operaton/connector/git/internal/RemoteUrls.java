/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Validates the configured remote URL of a repository. The URL is configuration, never process
 * data, but it is still checked: a scheme allow-list, no credentials inside, plain HTTP only to a
 * loopback IP literal, and local remotes only on explicit opt-in. Messages never contain the URL
 * (it may carry credentials in a misconfiguration). Not API.
 */
public final class RemoteUrls {

    /** The transport of a validated remote. */
    public enum Kind {
        /** {@code https://}, or {@code http://} to a loopback IP literal. */
        HTTP,
        /** {@code ssh://}. */
        SSH,
        /** {@code file://} or an absolute local path, only with {@code allow-local-remote}. */
        LOCAL
    }

    /** A validated remote. */
    public record Remote(Kind kind, String url) {}

    static final int MAX_URL_LENGTH = 2048;

    private static final Pattern SCHEME = Pattern.compile("^([A-Za-z][A-Za-z0-9+.-]*)://.*$", Pattern.DOTALL);
    private static final Pattern HELPER = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*::");
    private static final Pattern LOOPBACK_V4 = Pattern.compile(
            "127\\.(?:(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])\\.){2}(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])");

    private RemoteUrls() {}

    /**
     * Validates {@code url}.
     *
     * @param repository the configured repository name, for the message
     * @param url the configured URL
     * @param allowLocal whether a local remote is accepted
     * @return the validated remote
     * @throws IllegalArgumentException with a message that names the property, never the URL
     */
    public static Remote validate(String repository, String url, boolean allowLocal) {
        String where = "repository '" + repository + "': property 'url'";
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException(where + " is required");
        }
        if (url.length() > MAX_URL_LENGTH) {
            throw new IllegalArgumentException(where + " is longer than " + MAX_URL_LENGTH + " characters");
        }
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c <= ' ' || c == 0x7f) {
                throw new IllegalArgumentException(where + " must not contain whitespace or control characters");
            }
        }
        if (HELPER.matcher(url).find()) {
            throw new IllegalArgumentException(where + " must not be a transport helper remote (ext::)");
        }
        var matcher = SCHEME.matcher(url);
        if (!matcher.matches()) {
            if (url.startsWith("/")) {
                return local(where, url, allowLocal);
            }
            throw new IllegalArgumentException(where
                    + " must start with https://, ssh:// or http:// (loopback only); scp-like 'user@host:path' and"
                    + " relative paths are not supported");
        }
        String scheme = matcher.group(1).toLowerCase(Locale.ROOT);
        switch (scheme) {
            case "file":
                return local(where, url, allowLocal);
            case "https":
                return new Remote(
                        Kind.HTTP, checkedUri(where, url, scheme, false).toString());
            case "http":
                URI uri = checkedUri(where, url, scheme, false);
                if (!isLoopbackLiteral(uri.getHost())) {
                    throw new IllegalArgumentException(
                            where + " uses http:// to a host that is not a loopback IP literal; use https://");
                }
                return new Remote(Kind.HTTP, uri.toString());
            case "ssh":
                return new Remote(Kind.SSH, checkedUri(where, url, scheme, true).toString());
            default:
                throw new IllegalArgumentException(where
                        + " must start with https://, ssh:// or http:// (loopback only); the scheme is not allowed");
        }
    }

    /** Whether {@code host} is an IPv4 address in 127.0.0.0/8 or the IPv6 loopback {@code [::1]}, as a literal. */
    public static boolean isLoopbackLiteral(String host) {
        return host != null && (LOOPBACK_V4.matcher(host).matches() || "[::1]".equals(host));
    }

    private static Remote local(String where, String url, boolean allowLocal) {
        if (!allowLocal) {
            throw new IllegalArgumentException(
                    where + " is a local remote (file:// or a path); set 'allow-local-remote' to accept it");
        }
        if (url.toLowerCase(Locale.ROOT).startsWith("file://")) {
            URI uri;
            try {
                uri = new URI(url);
            } catch (URISyntaxException e) {
                // not chained: the message of a URISyntaxException quotes the configured URL
                throw new IllegalArgumentException(where + " is not a valid file:// URL");
            }
            if (uri.getPath() == null
                    || uri.getPath().isEmpty()
                    || uri.getHost() != null && !uri.getHost().isEmpty()) {
                throw new IllegalArgumentException(where + " must be file:///absolute/path");
            }
        }
        return new Remote(Kind.LOCAL, url);
    }

    private static URI checkedUri(String where, String url, String scheme, boolean userAllowed) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            // not chained: the message of a URISyntaxException quotes the configured URL
            throw new IllegalArgumentException(where + " is not a valid " + scheme + ":// URL");
        }
        if (uri.getHost() == null || uri.getHost().isEmpty()) {
            throw new IllegalArgumentException(where + " has no host");
        }
        String userInfo = uri.getRawUserInfo();
        if (userInfo != null && (!userAllowed || userInfo.contains(":") || userInfo.isEmpty())) {
            throw new IllegalArgumentException(
                    where
                            + " must not contain credentials: set 'token' (https) or 'ssh-private-key' (ssh); an ssh:// URL may name the user only");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException(where + " must not have a query or a fragment");
        }
        if (uri.getRawPath() == null || uri.getRawPath().length() < 2) {
            throw new IllegalArgumentException(where + " has no repository path");
        }
        return uri;
    }
}
