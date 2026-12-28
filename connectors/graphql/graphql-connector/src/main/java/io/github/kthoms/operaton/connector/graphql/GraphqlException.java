/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

/**
 * A GraphQL call cannot be made or its answer cannot be used: invalid configuration, invalid call
 * parameters, an answer that is not a GraphQL response, or a transport failure. Messages never
 * contain secrets, tokens, query text or data of the answer.
 */
public class GraphqlException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public GraphqlException(String message) {
        super(message);
    }

    public GraphqlException(String message, Throwable cause) {
        super(message, cause);
    }
}
