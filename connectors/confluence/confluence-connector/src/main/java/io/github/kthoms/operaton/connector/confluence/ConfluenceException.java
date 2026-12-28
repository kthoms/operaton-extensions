/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

/**
 * A Confluence call cannot be made or its answer cannot be used: invalid configuration, invalid call
 * parameters, an answer that lacks what the operation needs, or a transport failure. Messages
 * never contain credentials or data of the pages (titles, bodies, comments, file names).
 */
public class ConfluenceException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ConfluenceException(String message) {
        super(message);
    }

    public ConfluenceException(String message, Throwable cause) {
        super(message, cause);
    }
}
