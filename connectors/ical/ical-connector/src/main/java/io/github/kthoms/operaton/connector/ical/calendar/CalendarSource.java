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
 * log line or {@link #toString()}. Immutable.
 *
 * @param name the name a process refers to: letters, digits, {@code -} and {@code _}, at most 64 characters
 * @param url the calendar URL; checked against the allowed hosts when the settings are created
 * @param auth how the credentials are sent
 * @param username the user name for {@link Auth#BASIC}, otherwise {@code null}
 * @param secret the password for {@link Auth#BASIC} or the token for {@link Auth#BEARER}, otherwise {@code null}
 */
public record CalendarSource(String name, String url, Auth auth, String username, String secret) {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}");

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
                throw new IcalOperationException("The auth of a calendar source must be none, basic or bearer", e);
            }
        }
    }

    /**
     * Validates the shape of the source (the host check needs the settings and is done there).
     *
     * @throws IcalOperationException naming the source and the problem, never a URL or a secret
     */
    public CalendarSource {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IcalOperationException(
                    "The name of a calendar source must be 1 to 64 letters, digits, '-' or '_'");
        }
        if (url == null || url.isBlank()) {
            throw new IcalOperationException("The calendar source '%s' needs a url".formatted(name));
        }
        auth = auth == null ? Auth.NONE : auth;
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
        String host;
        try {
            host = Objects.requireNonNullElse(new URI(url.trim()).getHost(), "?");
        } catch (java.net.URISyntaxException e) {
            host = "?";
        }
        return "CalendarSource[name=%s, host=%s, auth=%s, username=%s, secret=%s]"
                .formatted(name, host, auth, username == null ? "none" : "***", secret == null ? "none" : "***");
    }
}
