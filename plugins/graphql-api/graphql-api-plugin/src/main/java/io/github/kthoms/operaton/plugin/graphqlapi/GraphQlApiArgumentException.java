/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

/** Thrown when a caller's argument is invalid (paging, a variable value, an unknown or invisible id). */
public class GraphQlApiArgumentException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public GraphQlApiArgumentException(String message) {
        super(message);
    }

    public GraphQlApiArgumentException(String message, Throwable cause) {
        super(message, cause);
    }
}
