/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A named calendar source of the configuration: the URL of an iCalendar file (downloaded with GET) or of a CalDAV
 * calendar collection (queried with REPORT), and optionally the credentials to send there. A process names a source
 * ({@code source} parameter); the URL and the secret never come from process data and never appear in a message, a
 * log line or {@link #toString()}. Immutable. A class and not a record because it keeps the host of the URL, parsed
 * once when the source is created.
 */
public final class CalendarSource {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final String name;
    private final String url;
    private final Auth auth;
    private final String username;
    private final String secret;
    private final String host;

    /** How a source authenticates. */
    public enum Auth {
        /** No {@code Authorization} header. */
        NONE,
        /** HTTP Basic (RFC 7617): user name and password. */
        BASIC,
        /** A bearer token (RFC 6750). */
        BEARER;

        /** Parses {@code none}, {@code basic} or {@code bearer}, case-insensitively; {@code null} is {@link #NONE}. */
        public static Auth parse(String text) {
            if (text == null || text.isBlank()) {
                return NONE;
            }
            try {
                return valueOf(text.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IcalOperationException(
                        "The auth of a calendar source must be none, basic or bearer",
                        new IcalOperationException.LibraryFailure(e));
            }
        }
    }

    /**
     * Validates the shape of the source (the host check needs the settings and is done there).
     *
     * @param name the name a process refers to: letters, digits, {@code -} and {@code _}, at most 64 characters
     * @param url the calendar URL; checked against the allowed hosts when the settings are created
     * @param auth how the credentials are sent
     * @param username the user name for {@link Auth#BASIC}, otherwise {@code null}
     * @param secret the password for {@link Auth#BASIC} or the token for {@link Auth#BEARER}, otherwise {@code null}
     * @throws IcalOperationException naming the source and the problem, never a URL or a secret
     */
    public CalendarSource(String name, String url, Auth auth, String username, String secret) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IcalOperationException(
                    "The name of a calendar source must be 1 to 64 letters, digits, '-' or '_'");
        }
        if (url == null || url.isBlank()) {
            throw new IcalOperationException("The calendar source '%s' needs a url".formatted(name));
        }
        auth = auth == null ? Auth.NONE : auth;
        try {
            this.host = Objects.requireNonNullElse(new URI(url.trim()).getHost(), "?");
        } catch (java.net.URISyntaxException e) {
            // the original message quotes the URL, which can carry a token
            throw new IcalOperationException(
                    "The url of the calendar source '%s' is not a valid URL".formatted(name),
                    new IcalOperationException.LibraryFailure(e));
        }
        this.name = name;
        this.url = url;
        this.auth = auth;
        this.username = username;
        this.secret = secret;
        switch (auth) {
            case NONE -> {
                if (username != null || secret != null) {
                    throw new IcalOperationException(
                            "The calendar source '%s' has credentials but no auth: set auth to basic or bearer"
                                    .formatted(name));
                }
            }
            case BASIC -> {
                if (username == null
                        || username.isEmpty()
                        || username.contains(":")
                        || username.chars().anyMatch(Character::isISOControl)) {
                    throw new IcalOperationException(
                            "The calendar source '%s' with basic auth needs a username without ':' or control characters"
                                    .formatted(name));
                }
                requireSecret(name, secret, "password");
            }
            case BEARER -> {
                if (username != null) {
                    throw new IcalOperationException(
                            "The calendar source '%s' with bearer auth takes no username".formatted(name));
                }
                requireSecret(name, secret, "token");
            }
        }
    }

    public String name() {
        return name;
    }

    /** The calendar URL; never put it into a message. */
    public String url() {
        return url;
    }

    public Auth auth() {
        return auth;
    }

    public String username() {
        return username;
    }

    /** The password or the token; never put it into a message. */
    public String secret() {
        return secret;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof CalendarSource that
                && name.equals(that.name)
                && url.equals(that.url)
                && auth == that.auth
                && Objects.equals(username, that.username)
                && Objects.equals(secret, that.secret);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, url, auth, username, secret);
    }

    private static void requireSecret(String name, String secret, String what) {
        if (secret == null || secret.isEmpty() || secret.chars().anyMatch(Character::isISOControl)) {
            throw new IcalOperationException(
                    "The calendar source '%s' needs a %s without control characters".formatted(name, what));
        }
    }

    /** The value of the {@code Authorization} header, or {@code null} for {@link Auth#NONE}. */
    String authorization() {
        return switch (auth) {
            case NONE -> null;
            case BASIC ->
                "Basic "
                        + Base64.getEncoder()
                                .encodeToString((username + ":" + secret).getBytes(StandardCharsets.UTF_8));
            case BEARER -> "Bearer " + secret;
        };
    }

    /** Names, auth and the host only: neither the URL (it can carry a token) nor the secret. */
    @Override
    public String toString() {
        return "CalendarSource[name=%s, host=%s, auth=%s, username=%s, secret=%s]"
                .formatted(name, host, auth, username == null ? "none" : "***", secret == null ? "none" : "***");
    }
}
