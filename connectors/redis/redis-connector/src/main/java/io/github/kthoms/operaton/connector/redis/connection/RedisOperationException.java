/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.connection;

/**
 * A Redis command failed: the server is unreachable, the command timed out, or the server rejected it (for example
 * {@code WRONGTYPE}). The message names the connection and never contains credentials.
 */
public class RedisOperationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public RedisOperationException(String message, Throwable cause) {
        super(message, cause);
    }
}
