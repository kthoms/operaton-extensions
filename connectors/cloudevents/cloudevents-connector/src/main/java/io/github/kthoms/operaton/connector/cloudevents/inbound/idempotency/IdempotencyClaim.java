/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency;

/**
 * The outcome of {@link IdempotencyStore#claim}.
 *
 * @param acquired whether the caller is the first and must process the delivery
 * @param result for a duplicate: what the first delivery produced, {@code null} while it is still being processed
 * @param token for the winner: proves ownership of the claim, to be passed to {@link IdempotencyStore#release}; {@code
 *     null} for a duplicate
 */
public record IdempotencyClaim(boolean acquired, String result, String token) {

    /** The caller is the first and owns the claim identified by {@code token}. */
    public static IdempotencyClaim won(String token) {
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException("a won claim needs a token");
        }
        return new IdempotencyClaim(true, null, token);
    }

    /** The key was seen before. */
    public static IdempotencyClaim duplicate(String result) {
        return new IdempotencyClaim(false, result, null);
    }

    /** Whether this is a duplicate whose first delivery has not finished yet. */
    public boolean inFlight() {
        return !acquired && result == null;
    }
}
