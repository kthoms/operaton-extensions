/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

/**
 * Thrown when a vector store operation cannot be made or its result cannot be used: invalid
 * configuration or input, a failed embedding call, a failed store call, a limit that is exceeded.
 * Inside a service task it reaches the engine, so the job fails, is retried and finally creates an
 * incident.
 *
 * <p>Messages name the operation, the store or model and the parameter or field concerned; they never
 * contain document text, queries, metadata values or a library's own message (incident messages are
 * stored in the engine database and shown in Cockpit). The cause stays chained.
 */
public class VectorStoreException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public VectorStoreException(String message) {
        super(message);
    }

    public VectorStoreException(String message, Throwable cause) {
        super(message, cause);
    }
}
