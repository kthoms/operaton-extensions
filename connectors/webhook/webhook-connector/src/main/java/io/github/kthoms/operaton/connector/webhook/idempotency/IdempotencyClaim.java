/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.idempotency;

/**
 * The outcome of {@link IdempotencyStore#claim}.
 *
 * @param acquired whether the caller is the first and must process the delivery
 * @param result for a duplicate: what the first delivery produced, {@code null} while it is still being processed
 */
public record IdempotencyClaim(boolean acquired, String result) {

    /** The caller is the first. */
    public static IdempotencyClaim won() {
        return new IdempotencyClaim(true, null);
    }

    /** The key was seen before. */
    public static IdempotencyClaim duplicate(String result) {
        return new IdempotencyClaim(false, result);
    }
}
