/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.operation;

/** A {@code LOCK} could not be acquired within {@code waitSeconds} (or the wait was interrupted). */
public class LockNotAcquiredException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public LockNotAcquiredException(String message, Throwable cause) {
        super(message, cause);
    }
}
