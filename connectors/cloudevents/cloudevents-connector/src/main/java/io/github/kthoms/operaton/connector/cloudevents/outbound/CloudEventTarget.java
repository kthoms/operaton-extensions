/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * An HTTP endpoint that receives CloudEvents: where to POST, how to authenticate and how patient to be. Immutable;
 * the bearer token and header values are secrets and never appear in {@link #toString()}, messages or logs.
 *
 * <p>Validated when built: the URL must be absolute {@code http} or {@code https} without user info; a bearer token or
 * an {@code Authorization} header is refused over plain {@code http} unless the host is a loopback address or
 * {@link Builder#allowInsecureHttp(boolean)} is set; configured headers must not collide with the headers the
 * CloudEvents binding writes ({@code ce-*}, {@code Content-Type}).
 */
public final class CloudEventTarget {

    private static final Logger LOG = LoggerFactory.getLogger(CloudEventTarget.class);

    /** The default time to establish a connection. */
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    /** The default time to wait for the receiver's answer. */
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(10);
    /** The longest accepted connect timeout, request timeout and back-off: one minute. */
    public static final Duration MAX_DURATION = Duration.ofMinutes(1);
    /** The largest accepted number of requests per event. */
    public static final int MAX_ATTEMPTS = 10;
    /** The default number of requests per event (the first plus retries). */
    public static final int DEFAULT_MAX_ATTEMPTS = 3;

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final Pattern IPV4_LITERAL = Pattern.compile(
            "((25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])");
    private static final Pattern HEADER_NAME = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");

    private final String name;
    private final URI uri;
    private final String bearerToken;
    private final Map<String, String> headers;
    private final Duration connectTimeout;
    private final Duration requestTimeout;
    private final String defaultSource;
    private final EncodingMode defaultMode;
    private final int maxAttempts;
    private final Duration initialBackoff;
    private final double backoffMultiplier;
    private final Duration maxBackoff;

    private CloudEventTarget(Builder b) {
        if (b.name == null || !NAME.matcher(b.name).matches()) {
            throw new IllegalArgumentException(
                    "invalid target name '%s': use 1-64 letters, digits, '.', '_' or '-'".formatted(b.name));
        }
        this.name = b.name;
        this.uri = parseUri(b.name, b.url);
        this.bearerToken = b.bearerToken == null || b.bearerToken.isEmpty() ? null : b.bearerToken;
        Map<String, String> copy = new LinkedHashMap<>();
        b.headers.forEach((header, value) -> {
            if (header == null || !HEADER_NAME.matcher(header).matches()) {
                throw new IllegalArgumentException(
                        "CloudEvents target '%s': '%s' is not a valid header name".formatted(b.name, header));
            }
            String lower = header.toLowerCase(Locale.ROOT);
            if (lower.startsWith("ce-") || lower.equals("content-type") || lower.equals("content-length")) {
                throw new IllegalArgumentException(
                        "CloudEvents target '%s': header '%s' is written by the CloudEvents binding and cannot be configured"
                                .formatted(b.name, header));
            }
            if (value == null || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
                throw new IllegalArgumentException(
                        "CloudEvents target '%s': the value of header '%s' is missing or contains a line break"
                                .formatted(b.name, header));
            }
            copy.put(header, value);
        });
        this.headers = Map.copyOf(copy);
        boolean authenticated =
                bearerToken != null || headers.keySet().stream().anyMatch(h -> h.equalsIgnoreCase("Authorization"));
        if (bearerToken != null && headers.keySet().stream().anyMatch(h -> h.equalsIgnoreCase("Authorization"))) {
            throw new IllegalArgumentException(
                    "CloudEvents target '%s': set either bearerToken or an Authorization header, not both"
                            .formatted(b.name));
        }
        if (bearerToken != null && (bearerToken.indexOf('\r') >= 0 || bearerToken.indexOf('\n') >= 0)) {
            throw new IllegalArgumentException(
                    "CloudEvents target '%s': the bearer token contains a line break".formatted(b.name));
        }
        if (authenticated && "http".equals(uri.getScheme()) && !b.allowInsecureHttp && !isLoopback(uri.getHost())) {
            throw new IllegalArgumentException(
                    "CloudEvents target '%s': credentials would be sent in clear text to %s; use https or set allow-insecure-http"
                            .formatted(b.name, uri.getHost()));
        }
        if ("http".equals(uri.getScheme()) && b.allowInsecureHttp && !isLoopback(uri.getHost())) {
            LOG.warn(
                    "CloudEvents target '{}': plain http to a non-loopback host ({}): allow-insecure-http is set, so"
                            + " events and credentials travel in clear text",
                    b.name,
                    uri.getHost());
        }
        this.connectTimeout = bounded(b.name, "connectTimeout", b.connectTimeout);
        this.requestTimeout = bounded(b.name, "requestTimeout", b.requestTimeout);
        if (b.maxAttempts < 1 || b.maxAttempts > MAX_ATTEMPTS) {
            throw new IllegalArgumentException(
                    "CloudEvents target '%s': maxAttempts must be between 1 and %d".formatted(b.name, MAX_ATTEMPTS));
        }
        this.maxAttempts = b.maxAttempts;
        this.initialBackoff = bounded(b.name, "initialBackoff", b.initialBackoff);
        this.maxBackoff = bounded(b.name, "maxBackoff", b.maxBackoff);
        if (b.backoffMultiplier < 1.0) {
            throw new IllegalArgumentException(
                    "CloudEvents target '%s': backoffMultiplier must be at least 1".formatted(b.name));
        }
        this.backoffMultiplier = b.backoffMultiplier;
        if (b.defaultSource != null && !b.defaultSource.isBlank()) {
            try {
                URI.create(b.defaultSource);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "CloudEvents target '%s': defaultSource '%s' is not a URI reference"
                                .formatted(b.name, b.defaultSource),
                        e);
            }
            this.defaultSource = b.defaultSource;
        } else {
            this.defaultSource = null;
        }
        this.defaultMode = Objects.requireNonNull(b.defaultMode, "defaultMode");
    }

    private static URI parseUri(String name, String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("CloudEvents target '%s': url is required".formatted(name));
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "CloudEvents target '%s': the url is not a valid URI".formatted(name), e);
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null) {
            throw new IllegalArgumentException(
                    "CloudEvents target '%s': the url must be absolute and use http or https".formatted(name));
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException(
                    "CloudEvents target '%s': credentials do not belong in the url, use bearerToken or headers"
                            .formatted(name));
        }
        return uri;
    }

    private static Duration positive(String name, String what, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(
                    "CloudEvents target '%s': %s must be a positive duration".formatted(name, what));
        }
        return value;
    }

    /** Positive and at most {@link #MAX_DURATION}: a send holds its sender thread for attempts x (timeout + back-off). */
    private static Duration bounded(String name, String what, Duration value) {
        positive(name, what, value);
        if (value.compareTo(MAX_DURATION) > 0) {
            throw new IllegalArgumentException("CloudEvents target '%s': %s must be at most %s, got %s"
                    .formatted(name, what, MAX_DURATION, value));
        }
        return value;
    }

    private static boolean isLoopback(String host) {
        if (host.equalsIgnoreCase("localhost")) {
            return true;
        }
        // only real address literals are parsed (no DNS lookup is ever made here): a dotted IPv4 address, or the
        // bracketed IPv6 form that URI.getHost() returns. Any other name, hex-only ones such as "cafe" included, is a
        // host name and not loopback.
        String literal;
        if (IPV4_LITERAL.matcher(host).matches()) {
            literal = host;
        } else if (host.length() > 2 && host.startsWith("[") && host.endsWith("]")) {
            literal = host.substring(1, host.length() - 1);
        } else {
            return false;
        }
        try {
            return InetAddress.getByName(literal).isLoopbackAddress();
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("cannot parse the address literal '" + literal + "'", e);
        }
    }

    /** Starts a target with this name (used in BPMN as the {@code target} parameter). */
    public static Builder builder(String name) {
        return new Builder(name);
    }

    /** The name. */
    public String name() {
        return name;
    }

    /** The URL events are POSTed to. */
    public URI uri() {
        return uri;
    }

    /** The bearer token, {@code null} for none. A secret. */
    public String bearerToken() {
        return bearerToken;
    }

    /** Extra request headers (secrets possible). */
    public Map<String, String> headers() {
        return headers;
    }

    /** The time to establish a connection. */
    public Duration connectTimeout() {
        return connectTimeout;
    }

    /** The time to wait for the answer to one request. */
    public Duration requestTimeout() {
        return requestTimeout;
    }

    /** The {@code source} of events that name none, {@code null} for none. */
    public String defaultSource() {
        return defaultSource;
    }

    /** The mode of events that name none. */
    public EncodingMode defaultMode() {
        return defaultMode;
    }

    /** The number of requests per event, the first included. */
    public int maxAttempts() {
        return maxAttempts;
    }

    /** The pause before the first retry. */
    public Duration initialBackoff() {
        return initialBackoff;
    }

    /** The factor the pause grows by per retry. */
    public double backoffMultiplier() {
        return backoffMultiplier;
    }

    /** The longest pause between attempts. */
    public Duration maxBackoff() {
        return maxBackoff;
    }

    @Override
    public String toString() {
        return "CloudEventTarget[" + name + " -> " + uri.getScheme() + "://" + uri.getAuthority() + "]";
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private final String name;
        private String url;
        private String bearerToken;
        private final Map<String, String> headers = new LinkedHashMap<>();
        private Duration connectTimeout = DEFAULT_CONNECT_TIMEOUT;
        private Duration requestTimeout = DEFAULT_REQUEST_TIMEOUT;
        private String defaultSource;
        private EncodingMode defaultMode = EncodingMode.BINARY;
        private int maxAttempts = DEFAULT_MAX_ATTEMPTS;
        private Duration initialBackoff = Duration.ofMillis(500);
        private double backoffMultiplier = 2.0;
        private Duration maxBackoff = Duration.ofSeconds(10);
        private boolean allowInsecureHttp;

        private Builder(String name) {
            this.name = name;
        }

        /** The URL events are POSTed to; required. */
        public Builder url(String url) {
            this.url = url;
            return this;
        }

        /** Sends {@code Authorization: Bearer <token>}. Never logged. */
        public Builder bearerToken(String bearerToken) {
            this.bearerToken = bearerToken;
            return this;
        }

        /** Adds a request header. Never logged. */
        public Builder header(String name, String value) {
            this.headers.put(name, value);
            return this;
        }

        /** Adds request headers. */
        public Builder headers(Map<String, String> headers) {
            this.headers.putAll(headers);
            return this;
        }

        /** The time to establish a connection; default 5 s, at most one minute. */
        public Builder connectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
            return this;
        }

        /** The time to wait for the answer to one request; default 10 s, at most one minute. */
        public Builder requestTimeout(Duration requestTimeout) {
            this.requestTimeout = requestTimeout;
            return this;
        }

        /** The {@code source} (URI reference) of events that name none. */
        public Builder defaultSource(String defaultSource) {
            this.defaultSource = defaultSource;
            return this;
        }

        /** The mode of events that name none; default {@link EncodingMode#BINARY}. */
        public Builder defaultMode(EncodingMode defaultMode) {
            this.defaultMode = defaultMode;
            return this;
        }

        /** Requests per event, the first included, 1-10; default 3. Retried: I/O errors, 408, 425, 429, 5xx. */
        public Builder maxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
            return this;
        }

        /** The pause before the first retry; default 500 ms, at most one minute. */
        public Builder initialBackoff(Duration initialBackoff) {
            this.initialBackoff = initialBackoff;
            return this;
        }

        /** The factor the pause grows by; default 2. */
        public Builder backoffMultiplier(double backoffMultiplier) {
            this.backoffMultiplier = backoffMultiplier;
            return this;
        }

        /** The longest pause between attempts; default 10 s, at most one minute. */
        public Builder maxBackoff(Duration maxBackoff) {
            this.maxBackoff = maxBackoff;
            return this;
        }

        /** Allows credentials over plain {@code http} to a host that is not a loopback address; default {@code false}. */
        public Builder allowInsecureHttp(boolean allowInsecureHttp) {
            this.allowInsecureHttp = allowInsecureHttp;
            return this;
        }

        /**
         * @throws IllegalArgumentException when the target is invalid
         */
        public CloudEventTarget build() {
            return new CloudEventTarget(this);
        }
    }
}
