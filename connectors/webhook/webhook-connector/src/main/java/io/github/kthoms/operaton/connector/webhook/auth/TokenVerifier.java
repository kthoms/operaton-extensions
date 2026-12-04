/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.auth;

import io.github.kthoms.operaton.connector.webhook.RequestRejectedException;
import io.github.kthoms.operaton.connector.webhook.WebhookRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Shared-secret check: a header must carry the expected token, optionally behind a prefix ({@code Authorization:
 * Bearer <token>} by default, or for example {@code X-Gitlab-Token: <token>} with an empty prefix). A missing header is
 * a 401, a wrong token a 403. Several tokens may be accepted at once to rotate secrets. The comparison runs in
 * constant time over digests, so neither the content nor the length of the token leaks. Immutable and thread-safe.
 */
public final class TokenVerifier implements RequestVerifier {

    private final String header;
    private final String prefix;
    private final List<byte[]> tokenDigests;

    private TokenVerifier(Builder b) {
        this.header = b.header;
        this.prefix = b.prefix;
        if (b.tokens.isEmpty()) {
            throw new IllegalArgumentException("token verification needs at least one token");
        }
        List<byte[]> digests = new ArrayList<>();
        for (String token : b.tokens) {
            if (token == null || token.isEmpty()) {
                throw new IllegalArgumentException("token must not be empty");
            }
            digests.add(digest(token));
        }
        this.tokenDigests = List.copyOf(digests);
    }

    /** Starts a verifier: header {@code Authorization}, prefix {@code Bearer }. */
    public static Builder builder() {
        return new Builder();
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }

    @Override
    public void verify(WebhookRequest request, Instant now) {
        String value = request.header(header);
        if (value == null || value.isBlank()) {
            throw new RequestRejectedException(
                    401,
                    "missing_token",
                    "header '%s' with the shared token is required".formatted(header),
                    challenge(),
                    null);
        }
        value = value.trim();
        if (!prefix.isEmpty() && !value.regionMatches(true, 0, prefix, 0, prefix.length())) {
            throw new RequestRejectedException(
                    401,
                    "missing_token",
                    "header '%s' must start with '%s'".formatted(header, prefix),
                    challenge(),
                    null);
        }
        byte[] actual = digest(value.substring(prefix.length()).trim());
        boolean match = false;
        for (byte[] expected : tokenDigests) {
            match |= MessageDigest.isEqual(expected, actual);
        }
        if (!match) {
            throw RequestRejectedException.forbidden(
                    "invalid_token", "the token in header '%s' is wrong".formatted(header));
        }
    }

    private Map<String, String> challenge() {
        return header.equalsIgnoreCase("Authorization") ? Map.of("WWW-Authenticate", "Bearer") : Map.of();
    }

    @Override
    public String toString() {
        return "TokenVerifier[header=" + header + ", tokens=" + tokenDigests.size() + "]";
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private String header = "Authorization";
        private String prefix = "Bearer ";
        private final List<String> tokens = new ArrayList<>();

        private Builder() {}

        /** The header that carries the token. */
        public Builder header(String header) {
            if (header == null || header.isBlank()) {
                throw new IllegalArgumentException("token header must not be blank");
            }
            this.header = header.trim();
            return this;
        }

        /** What precedes the token in the header value; empty for none. Matched case-insensitively. */
        public Builder prefix(String prefix) {
            this.prefix = Objects.requireNonNull(prefix, "prefix");
            return this;
        }

        /** Accepts this token; call again to accept several. */
        public Builder token(String token) {
            this.tokens.add(token);
            return this;
        }

        /** Builds the verifier. */
        public TokenVerifier build() {
            return new TokenVerifier(this);
        }
    }
}
