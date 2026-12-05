/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import io.grpc.Metadata;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Authenticates the {@code authorization: Bearer <token>} header against a fixed table of tokens, each
 * belonging to one engine user. Tokens are compared in constant time over the table (SHA-256 digests,
 * every entry compared); a token that matches none fails the call, it never falls through to anonymous
 * access. The tokens are kept as digests and never logged.
 */
public final class BearerTokenAuthenticator implements GrpcAuthenticator {

    /** The metadata key of the {@code authorization} header. */
    public static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private static final String PREFIX = "bearer ";

    private record Entry(String userId, byte[] digest) {}

    private final List<Entry> entries = new ArrayList<>();
    private final Function<String, AuthenticatedUser> userResolver;

    /**
     * @param tokensByUser bearer token by engine user id
     * @param userResolver builds the {@link AuthenticatedUser} of a configured user, normally
     *     {@code userId -> AuthenticatedUser.forUser(engine, userId)}
     */
    public BearerTokenAuthenticator(
            Map<String, String> tokensByUser, Function<String, AuthenticatedUser> userResolver) {
        tokensByUser.forEach((user, token) -> entries.add(new Entry(user, sha256(token))));
        this.userResolver = userResolver;
    }

    @Override
    public Optional<AuthenticatedUser> authenticate(AuthenticationRequest request) throws GrpcAuthenticationException {
        String header = request.headers().get(AUTHORIZATION);
        if (header == null) {
            return Optional.empty();
        }
        if (header.length() <= PREFIX.length()
                || !header.toLowerCase(Locale.ROOT).startsWith(PREFIX)) {
            throw new GrpcAuthenticationException("invalid credentials");
        }
        byte[] presented = sha256(header.substring(PREFIX.length()).trim());
        String matched = null;
        for (Entry entry : entries) {
            if (MessageDigest.isEqual(entry.digest(), presented)) {
                matched = entry.userId();
            }
        }
        if (matched == null) {
            throw new GrpcAuthenticationException("invalid credentials");
        }
        return Optional.of(userResolver.apply(matched));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
