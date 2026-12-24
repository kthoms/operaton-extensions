/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import org.neo4j.driver.exceptions.Neo4jException;

/**
 * The cause of a {@link Neo4jConnectorException} that stands for a driver exception: it keeps the stack trace of the
 * original, so an incident shows where the failure came from, and replaces its message with the class name and the
 * status code, because the driver's message can quote property values, query text or the URI and lands in the engine
 * history. The causes of the original are copied the same way.
 */
final class Neo4jDriverFailure extends RuntimeException {

    private static final long serialVersionUID = 1L;
    private static final int MAX_DEPTH = 10;

    Neo4jDriverFailure(Throwable original) {
        this(original, 0);
    }

    private Neo4jDriverFailure(Throwable original, int depth) {
        super(describe(original), cause(original, depth));
        setStackTrace(original.getStackTrace());
    }

    private static Throwable cause(Throwable original, int depth) {
        Throwable cause = original.getCause();
        return cause == null || cause == original || depth >= MAX_DEPTH
                ? null
                : new Neo4jDriverFailure(cause, depth + 1);
    }

    private static String describe(Throwable original) {
        String code = original instanceof Neo4jException neo4j ? neo4j.code() : null;
        return original.getClass().getName() + (code == null ? "" : " (" + code + ")");
    }
}
