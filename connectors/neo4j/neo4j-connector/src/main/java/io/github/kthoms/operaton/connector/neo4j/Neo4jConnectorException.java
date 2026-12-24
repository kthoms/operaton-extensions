/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

/**
 * A Neo4j connector call or its configuration failed. The message names the connection and the operation and, for a
 * database error, the Neo4j status code ({@link #getCode()}); it never contains the URI, credentials, the query's
 * parameter values or the text of the database's own message, because those can quote data and the message lands in
 * the engine history. The database's message is logged at {@code DEBUG}.
 */
public class Neo4jConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String code;

    public Neo4jConnectorException(String message) {
        this(message, null, null);
    }

    public Neo4jConnectorException(String message, Throwable cause) {
        this(message, null, cause);
    }

    /**
     * @param code the Neo4j status code, for example {@code Neo.ClientError.Statement.SyntaxError}, or {@code null}
     */
    public Neo4jConnectorException(String message, String code, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    /** The Neo4j status code of a database error; {@code null} for every other failure. */
    public String getCode() {
        return code;
    }
}
