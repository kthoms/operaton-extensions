/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.operation;

/**
 * An {@code UNLOCK} found the lock not held with the given token: the lease expired (the protected section ran
 * longer than the lease) or another owner holds it now.
 */
public class LockNotHeldException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public LockNotHeldException(String message) {
        super(message);
    }
}
